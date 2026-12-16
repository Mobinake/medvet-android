from datetime import date, datetime

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

SEXES = ("male", "female")
FURS = ("long", "short")

_NOT_NULL_FIELDS = frozenset(
    {"owner_id", "specie_id", "breed_id", "name", "spay_neuter", "is_deceased", "note"},
)


def _not_future(value: date | None, field: str) -> date | None:
    if value is not None and value > date.today():
        raise ValueError(f"{field} no puede ser mayor a la fecha actual.")
    return value


def clean_microchip(value: str | None) -> str:
    return (value or "").strip()


class AnimalIn(BaseModel):
    owner_id: int = Field(ge=1)
    specie_id: int = Field(ge=1)
    breed_id: int = Field(ge=1)
    color_id: int | None = Field(default=None, ge=1)
    name: str = Field(min_length=1, max_length=120)
    sex: str | None = None
    fur: str | None = None
    birthdate: date | None = None
    spay_neuter: bool = False
    spay_neuter_date: date | None = None
    microchip: str | None = None
    is_deceased: bool = False
    note: str = ""

    @field_validator("name")
    @classmethod
    def _name(cls, value: str) -> str:
        clean = value.strip()
        if not clean:
            raise ValueError("El nombre del animal es obligatorio.")
        return clean

    @field_validator("sex")
    @classmethod
    def _sex(cls, value: str | None) -> str | None:
        if value is not None and value not in SEXES:
            raise ValueError(f"Sexo inválido: usar {SEXES}.")
        return value

    @field_validator("fur")
    @classmethod
    def _fur(cls, value: str | None) -> str | None:
        if value is not None and value not in FURS:
            raise ValueError(f"Pelaje inválido: usar {FURS}.")
        return value

    @field_validator("birthdate")
    @classmethod
    def _birthdate(cls, value: date | None) -> date | None:
        return _not_future(value, "La fecha de nacimiento")

    @field_validator("spay_neuter_date")
    @classmethod
    def _spay_date(cls, value: date | None) -> date | None:
        return _not_future(value, "La fecha de castración")

    @field_validator("microchip")
    @classmethod
    def _microchip(cls, value: str | None) -> str:
        return clean_microchip(value)


class AnimalUpdate(BaseModel):
    owner_id: int | None = Field(default=None, ge=1)
    specie_id: int | None = Field(default=None, ge=1)
    breed_id: int | None = Field(default=None, ge=1)
    color_id: int | None = Field(default=None, ge=1)
    name: str | None = Field(default=None, min_length=1, max_length=120)
    sex: str | None = None
    fur: str | None = None
    birthdate: date | None = None
    spay_neuter: bool | None = None
    spay_neuter_date: date | None = None
    microchip: str | None = None
    is_deceased: bool | None = None
    note: str | None = None

    @field_validator("name")
    @classmethod
    def _name(cls, value: str | None) -> str | None:
        if value is None:
            return None
        clean = value.strip()
        if not clean:
            raise ValueError("El nombre del animal es obligatorio.")
        return clean

    @field_validator("sex")
    @classmethod
    def _sex(cls, value: str | None) -> str | None:
        if value is not None and value not in SEXES:
            raise ValueError(f"Sexo inválido: usar {SEXES}.")
        return value

    @field_validator("fur")
    @classmethod
    def _fur(cls, value: str | None) -> str | None:
        if value is not None and value not in FURS:
            raise ValueError(f"Pelaje inválido: usar {FURS}.")
        return value

    @field_validator("birthdate")
    @classmethod
    def _birthdate(cls, value: date | None) -> date | None:
        return _not_future(value, "La fecha de nacimiento")

    @field_validator("spay_neuter_date")
    @classmethod
    def _spay_date(cls, value: date | None) -> date | None:
        return _not_future(value, "La fecha de castración")

    @field_validator("microchip")
    @classmethod
    def _microchip(cls, value: str | None) -> str:
        return clean_microchip(value)

    @model_validator(mode="after")
    def _reject_null_on_required(self) -> "AnimalUpdate":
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


class AnimalOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    owner_id: int
    specie_id: int
    breed_id: int
    color_id: int | None
    specie_name: str
    breed_name: str
    color_name: str | None
    name: str
    sex: str | None
    fur: str | None
    birthdate: date | None
    spay_neuter: bool
    spay_neuter_date: date | None
    microchip: str
    is_deceased: bool
    note: str
    created_at: datetime
    updated_at: datetime


class AnimalListOut(BaseModel):
    items: list[AnimalOut]
    total: int
    limit: int
    offset: int


class DeleteDetailOut(BaseModel):
    citas: int
    servicios: int = 0
    total: int
