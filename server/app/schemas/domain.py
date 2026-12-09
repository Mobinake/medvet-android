from datetime import date, datetime

from pydantic import BaseModel, ConfigDict


class ClientOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    name: str
    cedula: str | None
    email: str | None
    phone: str | None
    cellphone: str | None
    city: str | None
    country: str
    note: str | None
    created_at: datetime
    updated_at: datetime


class AnimalOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    owner_id: int
    name: str
    specie: str
    breed: str | None
    color: str | None
    sex: str | None
    birthdate: date | None
    microchip: str | None
    is_deceased: bool
    note: str | None
    created_at: datetime
    updated_at: datetime


class AppointmentOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    animal_id: int
    professional_id: int | None
    consultation_type_name: str
    start_at: datetime
    end_at: datetime
    status: str
    notes: str | None
    created_at: datetime
    updated_at: datetime
