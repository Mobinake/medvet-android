from datetime import UTC, datetime


def naive_utc(value: datetime) -> datetime:
    """Normaliza a UTC naive: SQLite guarda DateTime(timezone=True) sin tzinfo."""
    if value.tzinfo is None:
        return value
    return value.astimezone(UTC).replace(tzinfo=None)
