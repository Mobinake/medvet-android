import re
from datetime import date
from pathlib import Path
from typing import Any

from app.core.clinical import attachment_extension, media_root
from app.core.errors import DocumentTooLargeError, DocumentValidationError
from app.models.animal import Animal
from app.models.client import Client

MAX_DOCUMENT_BYTES = 10 * 1024 * 1024
ALLOWED_DOCUMENT_EXTENSIONS: tuple[str, ...] = ("pdf", "jpg", "jpeg", "png")
ALLOWED_DOCUMENT_MIME_TYPES: tuple[str, ...] = (
    "application/pdf",
    "image/jpeg",
    "image/png",
)
_MIME_ALIASES = {"image/jpg": "image/jpeg", "image/pjpeg": "image/jpeg"}
_MIME_BY_EXTENSION = {
    "pdf": "application/pdf",
    "jpg": "image/jpeg",
    "jpeg": "image/jpeg",
    "png": "image/png",
}
_EXTENSION_BY_MIME = {
    "application/pdf": "pdf",
    "image/jpeg": "jpg",
    "image/png": "png",
}

_UNSAFE_NAME = re.compile(r"[^A-Za-z0-9._-]+")
_PLACEHOLDER = re.compile(r"\{\{\s*([A-Za-z0-9_.]+)\s*\}\}")


def documents_dir() -> Path:
    return media_root() / "documents"


def normalize_mime(value: str | None) -> str:
    clean = (value or "").split(";", 1)[0].strip().lower()
    return _MIME_ALIASES.get(clean, clean)


def detect_mime(content: bytes) -> str | None:
    if content.startswith(b"%PDF-"):
        return "application/pdf"
    if content.startswith(b"\x89PNG\r\n\x1a\n"):
        return "image/png"
    if content.startswith(b"\xff\xd8\xff"):
        return "image/jpeg"
    return None


def validate_document_upload(
    filename: str,
    content_type: str | None,
    content: bytes,
) -> tuple[str, str]:
    """Valida tamaño real, extensión, MIME declarado y firma mágica del contenido."""
    if len(content) > MAX_DOCUMENT_BYTES:
        raise DocumentTooLargeError("El documento supera el máximo de 10 MB.")
    if not content:
        raise DocumentValidationError("El archivo está vacío.")

    extension = attachment_extension(filename or "")
    if extension not in ALLOWED_DOCUMENT_EXTENSIONS:
        raise DocumentValidationError("Extensión no permitida: usar pdf, jpg o png.")

    declared = normalize_mime(content_type)
    if declared not in ALLOWED_DOCUMENT_MIME_TYPES:
        raise DocumentValidationError(
            "Tipo MIME no permitido: usar application/pdf, image/jpeg o image/png.",
        )
    if _MIME_BY_EXTENSION[extension] != declared:
        raise DocumentValidationError("La extensión no coincide con el tipo MIME del archivo.")

    detected = detect_mime(content)
    if detected is None or detected != declared:
        raise DocumentValidationError("El contenido del archivo no coincide con su tipo MIME.")
    return detected, _EXTENSION_BY_MIME[detected]


def safe_download_name(name: str, extension: str) -> str:
    base = _UNSAFE_NAME.sub("_", (name or "").strip()).strip("._")
    suffix = f".{extension}"
    if base.lower().endswith(suffix):
        base = base[: -len(suffix)].strip("._")
    base = base[: max(1, 120 - len(suffix))] or "documento"
    return f"{base}{suffix}"


def _text(value: Any) -> str:
    return "" if value is None else str(value)


def _client_values(client: Client) -> dict[str, str]:
    address = ", ".join(
        part
        for part in (
            client.street,
            str(client.number) if client.number is not None else "",
            client.district,
            client.city,
            client.state,
            client.country,
        )
        if part
    )
    return {
        "client.id": _text(client.id),
        "client.name": _text(client.name),
        "client.cedula": _text(client.cedula),
        "client.email": _text(client.email),
        "client.phone": _text(client.phone),
        "client.cellphone": _text(client.cellphone),
        "client.zipcode": _text(client.zipcode),
        "client.street": _text(client.street),
        "client.number": _text(client.number),
        "client.district": _text(client.district),
        "client.city": _text(client.city),
        "client.state": _text(client.state),
        "client.country": _text(client.country),
        "client.note": _text(client.note),
        "client.address": address,
    }


def _animal_values(animal: Animal) -> dict[str, str]:
    return {
        "animal.id": _text(animal.id),
        "animal.name": _text(animal.name),
        "animal.specie": _text(animal.specie_name),
        "animal.breed": _text(animal.breed_name),
        "animal.color": _text(animal.color_name),
        "animal.sex": _text(animal.sex),
        "animal.fur": _text(animal.fur),
        "animal.birthdate": animal.birthdate.isoformat() if animal.birthdate else "",
        "animal.microchip": _text(animal.microchip),
        "animal.note": _text(animal.note),
    }


def render_template_text(
    text: str,
    *,
    client: Client | None = None,
    animal: Animal | None = None,
    fecha: date,
) -> tuple[str, list[str]]:
    """Resuelve placeholders conocidos; los desconocidos se conservan literales."""
    values: dict[str, str] = {"date": fecha.isoformat(), "today": fecha.isoformat()}
    if client is not None:
        values.update(_client_values(client))
    if animal is not None:
        values.update(_animal_values(animal))

    unresolved: list[str] = []

    def _replace(match: re.Match[str]) -> str:
        key = match.group(1)
        if key in values:
            return values[key]
        if key not in unresolved:
            unresolved.append(key)
        return match.group(0)

    return _PLACEHOLDER.sub(_replace, text), unresolved
