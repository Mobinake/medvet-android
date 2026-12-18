from datetime import datetime
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_serializer, field_validator

from app.core.datetimes import iso_utc
from app.schemas.users import clean_email

EmailKind = Literal["document", "notice"]
EmailLogKind = Literal["document", "notice", "test"]
EmailStatus = Literal["sent", "failed"]


class EmailSendIn(BaseModel):
    to_email: str = Field(max_length=320)
    subject: str = Field(min_length=1, max_length=255)
    body: str = Field(default="", max_length=20000)
    kind: EmailKind = "notice"

    @field_validator("to_email")
    @classmethod
    def _email(cls, value: str) -> str:
        limpio = clean_email(value)
        if limpio is None:
            raise ValueError("El destinatario es obligatorio.")
        return limpio

    @field_validator("subject")
    @classmethod
    def _subject(cls, value: str) -> str:
        limpio = value.strip()
        if not limpio:
            raise ValueError("El asunto es obligatorio.")
        return limpio


class SmtpTestIn(BaseModel):
    to_email: str | None = Field(default=None, max_length=320)

    @field_validator("to_email", mode="before")
    @classmethod
    def _email(cls, value: object) -> object:
        if value is None:
            return None
        if isinstance(value, str):
            return clean_email(value)
        return value


class SmtpTestOut(BaseModel):
    status: Literal["sent"] = "sent"


class EmailLogOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    created_by_id: int | None
    to_email: str
    subject: str
    body: str
    kind: EmailLogKind
    status: EmailStatus
    error: str | None
    attachment_name: str | None
    sent_at: datetime | None
    created_at: datetime

    @field_serializer("created_at")
    def _serialize_created_at(self, value: datetime) -> str:
        return iso_utc(value)

    @field_serializer("sent_at")
    def _serialize_sent_at(self, value: datetime | None) -> str | None:
        return iso_utc(value) if value is not None else None


class EmailLogListOut(BaseModel):
    items: list[EmailLogOut]
    total: int
    limit: int
    offset: int
