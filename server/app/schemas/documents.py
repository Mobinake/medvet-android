from datetime import date, datetime
from typing import Literal

from pydantic import (
    BaseModel,
    ConfigDict,
    Field,
    field_serializer,
    field_validator,
    model_validator,
)

from app.core.datetimes import iso_utc
from app.models.documents import TEMPLATE_TEXT

TemplateKind = Literal["text", "file_descriptor"]


class _TimestampOut(BaseModel):
    @field_serializer("created_at", "updated_at", when_used="always", check_fields=False)
    def _serialize_timestamp(self, value: datetime) -> str:
        return iso_utc(value)


class TemplateIn(BaseModel):
    name: str = Field(min_length=1, max_length=180)
    description: str | None = Field(default=None, max_length=2000)
    kind: TemplateKind = TEMPLATE_TEXT
    text: str | None = None
    required: bool = False
    has_expiry_date: bool = False

    @field_validator("name", mode="before")
    @classmethod
    def _strip_name(cls, value: object) -> object:
        return value.strip() if isinstance(value, str) else value

    @field_validator("description", mode="before")
    @classmethod
    def _strip_description(cls, value: object) -> object:
        if not isinstance(value, str):
            return value
        return value.strip() or None

    @model_validator(mode="after")
    def _validate_kind(self) -> "TemplateIn":
        if self.kind == "text":
            if not (self.text and self.text.strip()):
                raise ValueError("text es obligatorio cuando kind=text.")
        else:
            self.text = None
            self.required = bool(self.required)
            self.has_expiry_date = bool(self.has_expiry_date)
        return self


class TemplateUpdate(BaseModel):
    name: str | None = Field(default=None, min_length=1, max_length=180)
    description: str | None = Field(default=None, max_length=2000)
    kind: TemplateKind | None = None
    text: str | None = None
    required: bool | None = None
    has_expiry_date: bool | None = None

    @field_validator("name", "description", mode="before")
    @classmethod
    def _strip_text(cls, value: object) -> object:
        if not isinstance(value, str):
            return value
        clean = value.strip()
        return clean or None

    @model_validator(mode="after")
    def _validate_patch(self) -> "TemplateUpdate":
        for field in ("name", "kind", "required", "has_expiry_date"):
            if field in self.model_fields_set and getattr(self, field) is None:
                raise ValueError(f"{field} no puede ser nulo.")
        if self.kind == "text" and "text" in self.model_fields_set:
            if not (self.text and self.text.strip()):
                raise ValueError("text es obligatorio cuando kind=text.")
        return self


class TemplateOut(_TimestampOut):
    model_config = ConfigDict(from_attributes=True)

    id: int
    name: str
    description: str | None
    kind: TemplateKind
    text: str | None
    required: bool
    has_expiry_date: bool
    created_at: datetime
    updated_at: datetime


class TemplateListOut(BaseModel):
    items: list[TemplateOut]
    total: int
    limit: int
    offset: int


class TemplateRenderOut(BaseModel):
    template_id: int
    name: str
    rendered: str
    unresolved: list[str]


class DocumentUpdate(BaseModel):
    name: str | None = Field(default=None, min_length=1, max_length=255)
    expiry_date: date | None = None
    template_id: int | None = Field(default=None, ge=1)

    @field_validator("name", mode="before")
    @classmethod
    def _strip_name(cls, value: object) -> object:
        if not isinstance(value, str):
            return value
        clean = value.strip()
        return clean or None

    @model_validator(mode="after")
    def _reject_null_name(self) -> "DocumentUpdate":
        if "name" in self.model_fields_set and self.name is None:
            raise ValueError("name no puede ser nulo.")
        return self


class DocumentOut(_TimestampOut):
    model_config = ConfigDict(from_attributes=True)

    id: int
    animal_id: int | None
    client_id: int | None
    template_id: int | None
    name: str
    mime_type: str
    file_size: int
    expiry_date: date | None
    download_url: str
    created_at: datetime
    updated_at: datetime


class DocumentListOut(BaseModel):
    items: list[DocumentOut]
    total: int
    limit: int
    offset: int
