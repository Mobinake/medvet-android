from datetime import datetime, time, timedelta
from typing import Annotated
from zoneinfo import ZoneInfo

from fastapi import APIRouter, Depends, Query
from sqlalchemy import func, select
from sqlalchemy.orm import Session

from app.api.deps import require_permission
from app.core.appointment_access import filtro_visible_para
from app.core.config import get_settings
from app.core.database import get_db
from app.core.datetimes import naive_utc, query_date
from app.models.appointment import (
    BLOCKING_STATUSES,
    CLOSED_STATUSES,
    Appointment,
    AppointmentStatus,
)
from app.models.user import User
from app.schemas.appointments import DashboardSummaryOut

router = APIRouter(prefix="/dashboard", tags=["dashboard"])

READ = "appointment.view_appointment"


@router.get("/summary", response_model=DashboardSummaryOut)
def dashboard_summary(
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(READ))],
    day: Annotated[datetime | None, Query(alias="date")] = None,
) -> DashboardSummaryOut:
    tz: ZoneInfo = ZoneInfo(get_settings().timezone)
    target = query_date(day, tz) if day else datetime.now(tz).date()
    start_local = datetime.combine(target, time.min, tzinfo=tz)
    start = naive_utc(start_local)
    end = naive_utc(start_local + timedelta(days=1))

    stmt = select(Appointment.status, func.count()).where(
        Appointment.start_at < end,
        Appointment.end_at > start,
    )
    filtro = filtro_visible_para(user)
    if filtro is not None:
        stmt = stmt.where(filtro)
    rows = db.execute(stmt.group_by(Appointment.status)).all()

    counts = {item.value: 0 for item in AppointmentStatus}
    for estado, cantidad in rows:
        counts[estado] = cantidad
    total = sum(counts.values())
    blocking = sum(counts[estado] for estado in BLOCKING_STATUSES)
    closed = sum(counts[estado] for estado in CLOSED_STATUSES)

    return DashboardSummaryOut(
        date=target,
        counts=counts,
        total=total,
        blocking=blocking,
        closed=closed,
    )
