from datetime import UTC, date, datetime, timedelta

from sqlalchemy import select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.core.datetimes import naive_utc
from app.models.appointment import AppointmentDayLock


def local_days(start: datetime, end: datetime, timezone_name: str) -> list[date]:
    """Días locales que toca [start, end); el fin exclusivo no cuenta como día nuevo."""
    from zoneinfo import ZoneInfo

    tz = ZoneInfo(timezone_name)
    start_local = naive_utc(start).replace(tzinfo=UTC).astimezone(tz).date()
    last_instant = naive_utc(end) - timedelta(microseconds=1)
    end_local = last_instant.replace(tzinfo=UTC).astimezone(tz).date()
    days: list[date] = []
    current = start_local
    while current <= end_local:
        days.append(current)
        current += timedelta(days=1)
    return days


def lock_days(db: Session, days: list[date]) -> None:
    """Serializa escrituras del día: upsert del lock + FOR UPDATE en PostgreSQL."""
    for day in days:
        existing = db.scalar(select(AppointmentDayLock).where(AppointmentDayLock.day == day))
        if existing is not None:
            continue
        try:
            with db.begin_nested():
                db.add(AppointmentDayLock(day=day))
        except IntegrityError:
            # why: otra transacción insertó el lock del día; la fila ya existe — #29
            continue
    if db.bind is not None and db.bind.dialect.name == "postgresql":
        db.scalars(
            select(AppointmentDayLock).where(AppointmentDayLock.day.in_(days)).with_for_update(),
        ).all()
