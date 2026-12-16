from datetime import date, datetime
from typing import Any, Literal

from pydantic import (
    BaseModel,
    ConfigDict,
    Field,
    field_serializer,
    field_validator,
    model_validator,
)

from app.core.datetimes import iso_utc
from app.models.appointment import MAX_APPOINTMENT_SPAN_HOURS, AppointmentStatus

MAX_SPAN_SECONDS = MAX_APPOINTMENT_SPAN_HOURS * 3600

# Columnas NOT NULL de `appointments` que el PATCH no puede vaciar con `null`.
_NOT_NULL_FIELDS: tuple[str, ...] = (
    "animal_id",
    "consultation_type_name",
    "start_at",
    "end_at",
    "notes",
)


def _validate_span(start_at: datetime, end_at: datetime) -> None:
    if end_at <= start_at:
        raise ValueError("La hora de fin debe ser posterior a la de inicio.")
    if (end_at - start_at).total_seconds() > MAX_SPAN_SECONDS:
        raise ValueError("Una cita no puede durar más de 24 horas.")


def _clean_consultation_type_name(value: str) -> str:
    clean = value.strip()
    if not clean:
        raise ValueError("consultation_type_name no puede ser vacío.")
    return clean


class AppointmentIn(BaseModel):
    animal_id: int = Field(ge=1)
    professional_id: int | None = Field(default=None, ge=1)
    consultation_type_name: str = Field(default="Consulta general", min_length=1, max_length=120)
    start_at: datetime
    end_at: datetime
    notes: str = ""

    @field_validator("consultation_type_name")
    @classmethod
    def _nombre_tipo(cls, value: str) -> str:
        return _clean_consultation_type_name(value)

    @field_validator("end_at")
    @classmethod
    def _span(cls, value: datetime, info) -> datetime:
        start = info.data.get("start_at")
        if start is not None:
            _validate_span(start, value)
        return value


class AppointmentUpdate(BaseModel):
    animal_id: int | None = Field(default=None, ge=1)
    professional_id: int | None = Field(default=None, ge=1)
    consultation_type_name: str | None = Field(default=None, min_length=1, max_length=120)
    start_at: datetime | None = None
    end_at: datetime | None = None
    notes: str | None = None

    @model_validator(mode="before")
    @classmethod
    def _sin_nulos_en_columnas_not_null(cls, data: Any) -> Any:
        """`null` en una columna NOT NULL es un 422, no un IntegrityError (#47).

        `professional_id` sí admite `null` (cita sin profesional asignado).
        """
        if isinstance(data, dict):
            nulos = [campo for campo in _NOT_NULL_FIELDS if campo in data and data[campo] is None]
            if nulos:
                raise ValueError(
                    "Estos campos no admiten null: " + ", ".join(nulos) + ".",
                )
        return data

    @field_validator("consultation_type_name")
    @classmethod
    def _nombre_tipo(cls, value: str | None) -> str | None:
        return None if value is None else _clean_consultation_type_name(value)


class AppointmentOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    animal_id: int
    professional_id: int | None
    consultation_type_name: str
    start_at: datetime
    end_at: datetime
    status: str
    notes: str
    consultation_id: int | None

    @field_serializer("start_at", "end_at")
    def _serialize_timestamp(self, value: datetime) -> str:
        return iso_utc(value)


class AppointmentListOut(BaseModel):
    items: list[AppointmentOut]
    total: int
    limit: int
    offset: int


class TransitionIn(BaseModel):
    status: Literal[
        "pending",
        "confirmed",
        "in_consultation",
        "attended",
        "cancelled",
        "no_show",
    ]


class PulseOut(BaseModel):
    date: date
    counts: dict[str, int]
    next: list[AppointmentOut]


class DashboardSummaryOut(BaseModel):
    date: date
    counts: dict[str, int]
    total: int
    blocking: int
    closed: int


class DeleteResultOut(BaseModel):
    result: Literal["deleted", "cancelled"]
    appointment: AppointmentOut | None = None


__all__ = [
    "AppointmentIn",
    "AppointmentListOut",
    "AppointmentOut",
    "AppointmentStatus",
    "AppointmentUpdate",
    "DashboardSummaryOut",
    "DeleteResultOut",
    "PulseOut",
    "TransitionIn",
]
