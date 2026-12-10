import datetime as dt
from datetime import datetime
from decimal import Decimal
from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field, field_serializer, field_validator

from app.core.clinical import BOOSTER_CUSTOM
from app.core.datetimes import iso_utc
from app.models.service import BOOSTER_FREQUENCIES, EXAM_TYPES
from app.schemas.appointments import AppointmentOut

BODY_CONDITIONS: tuple[str, ...] = ("", "0", "1", "2", "3", "4")


def money(value: Decimal | None) -> str | None:
    return None if value is None else f"{Decimal(value):.2f}"


class MoneyOut(BaseModel):
    @field_serializer("price", when_used="always", check_fields=False)
    def _serialize_price(self, value: Decimal) -> str:
        return money(value) or "0.00"

    @field_serializer("service_cost", when_used="always", check_fields=False)
    def _serialize_cost(self, value: Decimal | None) -> str | None:
        return money(value)


class ConsultationTypeIn(BaseModel):
    name: str = Field(min_length=1, max_length=100)
    price: Decimal = Field(ge=0, max_digits=10, decimal_places=2)

    @field_validator("name", mode="before")
    @classmethod
    def _strip_name(cls, value: str) -> str:
        return value.strip() if isinstance(value, str) else value


class ConsultationTypeOut(MoneyOut):
    model_config = ConfigDict(from_attributes=True)

    id: int
    name: str
    price: Decimal


class VaccineTypeIn(BaseModel):
    name: str = Field(min_length=1, max_length=100)
    price: Decimal = Field(ge=0, max_digits=10, decimal_places=2)
    vaccine_for_id: int | None = Field(default=None, ge=1)
    booster_frequency: str = BOOSTER_CUSTOM

    @field_validator("name", mode="before")
    @classmethod
    def _strip_name(cls, value: str) -> str:
        return value.strip() if isinstance(value, str) else value

    @field_validator("booster_frequency")
    @classmethod
    def _frequency(cls, value: str) -> str:
        if value not in BOOSTER_FREQUENCIES:
            raise ValueError(f"Frecuencia de refuerzo inválida: usar {BOOSTER_FREQUENCIES}.")
        return value


class VaccineTypeOut(MoneyOut):
    model_config = ConfigDict(from_attributes=True)

    id: int
    name: str
    price: Decimal
    vaccine_for_id: int | None
    booster_frequency: str


class ExamCategoryIn(BaseModel):
    name: str = Field(min_length=1, max_length=100)

    @field_validator("name", mode="before")
    @classmethod
    def _strip_name(cls, value: str) -> str:
        return value.strip() if isinstance(value, str) else value


class ExamCategoryOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    name: str


class ExamNameIn(BaseModel):
    name: str = Field(min_length=1, max_length=100)
    price: Decimal = Field(ge=0, max_digits=10, decimal_places=2)
    category_id: int = Field(ge=1)

    @field_validator("name", mode="before")
    @classmethod
    def _strip_name(cls, value: str) -> str:
        return value.strip() if isinstance(value, str) else value


class ExamNameOut(MoneyOut):
    model_config = ConfigDict(from_attributes=True)

    id: int
    name: str
    price: Decimal
    category_id: int


class ExamNameItemOut(MoneyOut):
    model_config = ConfigDict(from_attributes=True)

    id: int
    name: str
    price: Decimal


class ServiceOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    animal_id: int
    service_type: str
    date: dt.date
    service_cost: Decimal | None
    paid: bool
    created_at: datetime
    updated_at: datetime

    @field_serializer("service_cost")
    def _serialize_cost(self, value: Decimal | None) -> str | None:
        return money(value)

    @field_serializer("created_at", "updated_at")
    def _serialize_timestamp(self, value: datetime) -> str:
        return iso_utc(value)


class ConsultationIn(BaseModel):
    consultation_type_id: int = Field(ge=1)
    date: dt.date | None = None
    appointment_id: int | None = Field(default=None, ge=1)
    title: str = Field(default="", max_length=255)
    temperature: Decimal | None = None
    bodyweight: Decimal | None = None
    body_condition: str = ""
    hydration: str = Field(default="", max_length=25)
    mucous_membrane: str = Field(default="", max_length=10)
    palpable_thyroid: str = Field(default="", max_length=10)
    palpable_thyroid_note: str = Field(default="", max_length=255)
    auscultation: str = Field(default="", max_length=10)
    auscultation_note: str = Field(default="", max_length=255)
    abdominal_palpation: str = Field(default="", max_length=10)
    abdominal_palpation_note: str = Field(default="", max_length=255)
    additional_findings: str = ""
    indications: str = ""

    @field_validator("temperature")
    @classmethod
    def _temperature(cls, value: Decimal | None) -> Decimal | None:
        if value is None:
            return None
        if value < Decimal("20.0") or value > Decimal("45.0"):
            raise ValueError("La temperatura debe estar entre 20.0 y 45.0 °C.")
        return value.quantize(Decimal("0.1"))

    @field_validator("bodyweight")
    @classmethod
    def _bodyweight(cls, value: Decimal | None) -> Decimal | None:
        if value is None:
            return None
        if value < Decimal("0.01") or value > Decimal("999.00"):
            raise ValueError("El peso debe estar entre 0.01 y 999.00 kg.")
        return value.quantize(Decimal("0.01"))

    @field_validator("body_condition")
    @classmethod
    def _body_condition(cls, value: str) -> str:
        limpio = value.strip()
        if limpio not in BODY_CONDITIONS:
            raise ValueError("La condición corporal debe ser un valor entre 0 y 4.")
        return limpio


class ConsultationOut(ServiceOut):
    consultation_type_id: int
    consultation_type_name: str
    appointment_id: int | None
    title: str
    temperature: Decimal | None
    bodyweight: Decimal | None
    body_condition: str
    hydration: str
    mucous_membrane: str
    palpable_thyroid: str
    palpable_thyroid_note: str
    auscultation: str
    auscultation_note: str
    abdominal_palpation: str
    abdominal_palpation_note: str
    additional_findings: str
    indications: str

    @field_serializer("temperature")
    def _serialize_temperature(self, value: Decimal | None) -> str | None:
        return None if value is None else f"{Decimal(value):.1f}"

    @field_serializer("bodyweight")
    def _serialize_bodyweight(self, value: Decimal | None) -> str | None:
        return None if value is None else f"{Decimal(value):.2f}"


class VaccineIn(BaseModel):
    vaccine_type_id: int = Field(ge=1)
    date: dt.date | None = None
    vaccine_in_consultation_id: int | None = Field(default=None, ge=1)
    lot: str = Field(default="", max_length=255)
    booster: dt.date | None = None
    booster_frequency: str | None = None
    note: str = ""

    @field_validator("booster_frequency")
    @classmethod
    def _frequency(cls, value: str | None) -> str | None:
        if value is not None and value not in BOOSTER_FREQUENCIES:
            raise ValueError(f"Frecuencia de refuerzo inválida: usar {BOOSTER_FREQUENCIES}.")
        return value


class VaccineOut(ServiceOut):
    vaccine_type_id: int
    vaccine_type_name: str
    vaccine_in_consultation_id: int | None
    lot: str
    booster: dt.date | None
    booster_frequency: str
    note: str


class ExamIn(BaseModel):
    exam_name_ids: list[int] = Field(min_length=1)
    exam_type: str = "collect"
    exam_in_consultation_id: int | None = Field(default=None, ge=1)
    date: dt.date | None = None
    note: str = ""

    @field_validator("exam_type")
    @classmethod
    def _exam_type(cls, value: str) -> str:
        if value not in EXAM_TYPES:
            raise ValueError(f"Tipo de examen inválido: usar {EXAM_TYPES}.")
        return value

    @field_validator("exam_name_ids")
    @classmethod
    def _exam_names(cls, value: list[int]) -> list[int]:
        if not value:
            raise ValueError("El examen necesita al menos un nombre de examen.")
        if any(item < 1 for item in value):
            raise ValueError("Los identificadores de examen deben ser positivos.")
        return list(dict.fromkeys(value))


class ExamOut(ServiceOut):
    exam_names: list[ExamNameItemOut]
    exam_in_consultation_id: int | None
    exam_type: str
    note: str
    attachment_name: str | None
    attachment_url: str | None

    @field_validator("attachment_name", mode="before")
    @classmethod
    def _attachment_name(cls, value: str | None) -> str | None:
        return value or None


class TimelineItemOut(BaseModel):
    kind: Literal["consultation", "vaccine", "exam"]
    id: int
    date: dt.date
    title: str
    detail: str
    service_cost: Decimal | None
    paid: bool

    @field_serializer("service_cost")
    def _serialize_cost(self, value: Decimal | None) -> str | None:
        return money(value)


class BoosterOut(BaseModel):
    vaccine_id: int
    animal_id: int
    animal_name: str
    client_id: int
    client_name: str
    vaccine_type_name: str
    booster: dt.date
    days_left: int


class AttachmentOut(BaseModel):
    attachment_name: str
    attachment_url: str


class AttendOut(BaseModel):
    appointment: AppointmentOut
    consultation: ConsultationOut


class SyncPullIn(BaseModel):
    since: datetime | None = None
    animal_id: int | None = Field(default=None, ge=1)
    # Opcionales: el cliente viejo que no los envía recibe el volcado completo.
    limit: int | None = Field(default=None, ge=1, le=1000)
    cursor: str | None = None


class SyncPullOut(BaseModel):
    server_time: datetime
    consultations: list[ConsultationOut]
    vaccines: list[VaccineOut]
    exams: list[ExamOut]
    next_cursor: str | None = None

    @field_serializer("server_time")
    def _serialize_server_time(self, value: datetime) -> str:
        return iso_utc(value)


class SyncOperationIn(BaseModel):
    local_id: str = Field(min_length=1, max_length=120)
    entity: Literal["consultation", "vaccine", "exam"]
    op: Literal["create", "update"]
    animal_id: int = Field(ge=1)
    server_id: int | None = Field(default=None, ge=1)
    payload: dict[str, Any] = Field(default_factory=dict)


class SyncPushIn(BaseModel):
    operations: list[SyncOperationIn] = Field(min_length=1, max_length=200)


class SyncResultOut(BaseModel):
    local_id: str
    status: Literal["applied", "conflict", "rejected"]
    server_id: int | None = None
    detail: str | None = None


class SyncPushOut(BaseModel):
    results: list[SyncResultOut]