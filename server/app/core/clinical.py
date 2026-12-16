import re
from datetime import date, datetime, timedelta
from pathlib import Path
from zoneinfo import ZoneInfo

from app.core.config import get_settings

BOOSTER_CUSTOM = "custom"
DAYS_BY_FREQUENCY: dict[str, int] = {"15d": 15, "30d": 30, "daily": 1}
MAX_ATTACHMENT_BYTES = 5 * 1024 * 1024
ALLOWED_ATTACHMENT_EXTENSIONS: tuple[str, ...] = ("pdf", "jpg", "jpeg", "png", "webp")
FREE_EXAM_TYPES: tuple[str, ...] = ("request", "annex")

_UNSAFE = re.compile(r"[^A-Za-z0-9._-]+")


def next_booster_date(
    application_date: date,
    frequency: str,
    custom_date: date | None = None,
) -> date | None:
    """Paridad con `services/boosters.py`: 29-feb cae al 28-feb del año siguiente."""
    if frequency == BOOSTER_CUSTOM:
        return custom_date
    if frequency == "1y":
        try:
            return application_date.replace(year=application_date.year + 1)
        except ValueError:
            return application_date.replace(year=application_date.year + 1, day=28)
    return application_date + timedelta(days=DAYS_BY_FREQUENCY[frequency])


def today_local() -> date:
    return datetime.now(ZoneInfo(get_settings().timezone)).date()


def attachment_extension(filename: str) -> str:
    nombre = Path(filename).name
    return nombre.rsplit(".", 1)[-1].lower() if "." in nombre else ""


def safe_attachment_name(filename: str) -> str:
    original = Path(filename).name
    extension = attachment_extension(original)
    limpio = _UNSAFE.sub("_", original).strip("._")
    if not extension:
        return limpio[:120] or "adjunto"
    sufijo = f".{extension}"
    if limpio.lower() == extension:
        # why: `.pdf` pierde el punto al limpiar bordes y quedaba como `pdf`
        # sin extensión pese a ser aceptado; sin tallo se usa `archivo` — #109
        base = "archivo"
    elif limpio.lower().endswith(sufijo):
        base = limpio[: -len(sufijo)].strip("._")
    else:
        base = limpio
    base = base[: max(1, 120 - len(sufijo))] or "archivo"
    return f"{base}{sufijo}"


def media_root() -> Path:
    return Path(get_settings().media_root)
