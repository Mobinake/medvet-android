from typing import Annotated

from fastapi import APIRouter, Depends, Query
from sqlalchemy.orm import Session

from app.api.deps import require_any_permission
from app.core.database import get_db
from app.core.permissions import has_permission
from app.core.whatsapp import build_reminders
from app.models.user import User
from app.schemas.reminders import WhatsAppRemindersOut

router = APIRouter(prefix="/reminders", tags=["reminders"])

VACUNAS = "services.view_vaccinetype"
CONSULTAS = "appointment.view_appointment"
IMPAGOS = "payment.view_paymentregister"
MAX_DIAS = 3650


@router.get("/whatsapp", response_model=WhatsAppRemindersOut)
def whatsapp_reminders(
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_any_permission(VACUNAS, CONSULTAS))],
    booster_days: int = Query(default=0, ge=0, le=MAX_DIAS),
    unpaid_days: int = Query(default=30, ge=0, le=MAX_DIAS),
) -> WhatsAppRemindersOut:
    registros, resumen = build_reminders(
        db,
        booster_days=booster_days,
        unpaid_days=unpaid_days,
        include_boosters=has_permission(user.role, VACUNAS),
        include_unpaid=has_permission(user.role, IMPAGOS),
    )
    return WhatsAppRemindersOut(
        booster_days=booster_days,
        unpaid_days=unpaid_days,
        items=registros,
        **resumen,
    )
