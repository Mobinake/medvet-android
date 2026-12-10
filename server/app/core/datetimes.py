from datetime import UTC, date, datetime
from zoneinfo import ZoneInfo


def naive_utc(value: datetime) -> datetime:
    """Normaliza a UTC naive: SQLite guarda DateTime(timezone=True) sin tzinfo."""
    if value.tzinfo is None:
        return value
    return value.astimezone(UTC).replace(tzinfo=None)


def as_local(value: datetime, tz: ZoneInfo) -> datetime:
    """Timestamp de la base (UTC naive) a la hora de la clínica."""
    return naive_utc(value).replace(tzinfo=UTC).astimezone(tz)


def local_date(value: datetime, tz: ZoneInfo) -> date:
    """Día de la clínica al que cae un timestamp guardado en UTC."""
    return as_local(value, tz).date()


def query_date(value: datetime, tz: ZoneInfo) -> date:
    """Día local de un parámetro `date=`: un valor suelto ya es hora local."""
    if value.tzinfo is None:
        return value.date()
    return as_local(value, tz).date()


def iso_utc(value: datetime) -> str:
    """ISO-8601 UTC con sufijo Z, la marca de versión que usa el delta sync."""
    return f"{naive_utc(value).isoformat(timespec='microseconds')}Z"
