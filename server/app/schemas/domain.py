from datetime import datetime

from pydantic import BaseModel, ConfigDict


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
