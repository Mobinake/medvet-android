import re
from datetime import datetime

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

_PHONE_PATTERN = re.compile(r"^[0-9+()\-\s]*$")

_NOT_NULL_FIELDS = frozenset(
    {
        "name",
        "phone",
        "cellphone",
        "zipcode",
        "street",
        "street_complement",
        "district",
        "city",
        "state",
        "country",
        "note",
    },
)


def clean_phone(value: str | None) -> str:
    clean = (value or "").strip()
    if clean and not _PHONE_PATTERN.match(clean):
        raise ValueError("Solo números, espacios, +, - y paréntesis.")
    return clean


def clean_cedula(value: str | None) -> str:
    clean = (value or "").strip()
    if not clean:
        return ""
    digits = clean.replace("-", "")
    if not digits.isdigit() or not 6 <= len(digits) <= 10:
        raise ValueError("La cédula debe tener entre 6 y 10 dígitos (guión opcional).")
    return clean


def clean_email(value: str | None) -> str | None:
    clean = (value or "").strip().lower()
    if not clean:
        return None
    local, _, domain = clean.partition("@")
    if not local or "." not in domain:
        raise ValueError("Email inválido.")
    return clean


class ContactIn(BaseModel):
    name: str = Field(default="", max_length=255)
    phone: str = Field(default="", max_length=40)
    cellphone: str = Field(default="", max_length=40)

    @field_validator("phone", "cellphone")
    @classmethod
    def _phone(cls, value: str) -> str:
        return clean_phone(value)

    @field_validator("name")
    @classmethod
    def _name(cls, value: str) -> str:
        return value.strip()


class ContactOut(ContactIn):
    model_config = ConfigDict(from_attributes=True)

    id: int


class ClientIn(BaseModel):
    name: str = Field(min_length=1, max_length=255)
    cedula: str | None = None
    email: str | None = None
    phone: str = Field(default="", max_length=40)
    cellphone: str = Field(default="", max_length=40)
    zipcode: str = Field(default="", max_length=9)
    street: str = Field(default="", max_length=255)
    street_complement: str = Field(default="", max_length=255)
    number: int | None = Field(default=None, ge=0)
    district: str = Field(default="", max_length=255)
    city: str = Field(default="", max_length=255)
    state: str = Field(default="", max_length=255)
    country: str = Field(default="PY", min_length=2, max_length=2)
    note: str = ""
    contacts: list[ContactIn] = Field(default_factory=list)

    @field_validator("name")
    @classmethod
    def _name(cls, value: str) -> str:
        clean = value.strip()
        if not clean:
            raise ValueError("El nombre es obligatorio.")
        return clean

    @field_validator("cedula")
    @classmethod
    def _cedula(cls, value: str | None) -> str:
        return clean_cedula(value)

    @field_validator("email")
    @classmethod
    def _email(cls, value: str | None) -> str | None:
        return clean_email(value)

    @field_validator("phone", "cellphone")
    @classmethod
    def _phone(cls, value: str) -> str:
        return clean_phone(value)


class ClientUpdate(BaseModel):
    name: str | None = Field(default=None, min_length=1, max_length=255)
    cedula: str | None = None
    email: str | None = None
    phone: str | None = Field(default=None, max_length=40)
    cellphone: str | None = Field(default=None, max_length=40)
    zipcode: str | None = Field(default=None, max_length=9)
    street: str | None = Field(default=None, max_length=255)
    street_complement: str | None = Field(default=None, max_length=255)
    number: int | None = Field(default=None, ge=0)
    district: str | None = Field(default=None, max_length=255)
    city: str | None = Field(default=None, max_length=255)
    state: str | None = Field(default=None, max_length=255)
    country: str | None = Field(default=None, min_length=2, max_length=2)
    note: str | None = None
    contacts: list[ContactIn] | None = None

    @field_validator("name")
    @classmethod
    def _name(cls, value: str | None) -> str | None:
        if value is None:
            return None
        clean = value.strip()
        if not clean:
            raise ValueError("El nombre es obligatorio.")
        return clean

    @field_validator("cedula")
    @classmethod
    def _cedula(cls, value: str | None) -> str:
        return clean_cedula(value)

    @field_validator("email")
    @classmethod
    def _email(cls, value: str | None) -> str | None:
        return clean_email(value)

    @field_validator("phone", "cellphone")
    @classmethod
    def _phone(cls, value: str | None) -> str | None:
        return None if value is None else clean_phone(value)

    @model_validator(mode="after")
    def _reject_null_on_required(self) -> "ClientUpdate":
        nulls = sorted(
            field
            for field in self.model_fields_set
            if field in _NOT_NULL_FIELDS and getattr(self, field) is None
        )
        if nulls:
            raise ValueError(
                f"Estos campos no admiten null: {', '.join(nulls)}; enviá el valor vacío.",
            )
        return self


class ClientOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    name: str
    cedula: str
    email: str | None
    phone: str
    cellphone: str
    zipcode: str
    street: str
    street_complement: str
    number: int | None
    district: str
    city: str
    state: str
    country: str
    note: str
    contacts: list[ContactOut] = Field(default_factory=list)
    created_at: datetime
    updated_at: datetime


class ClientWriteOut(ClientOut):
    warnings: list[str] = Field(default_factory=list)


class ClientListOut(BaseModel):
    items: list[ClientOut]
    total: int
    limit: int
    offset: int
