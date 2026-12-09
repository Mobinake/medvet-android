from datetime import datetime

from pydantic import BaseModel, Field, field_validator

from app.models.user import UserRole
from app.schemas.auth import UserOut


def clean_email(value: str | None) -> str | None:
    if value is None:
        return None
    clean = value.strip().lower()
    if not clean:
        return None
    local, _, domain = clean.partition("@")
    if not local or "." not in domain:
        raise ValueError("Email inválido.")
    return clean


def clean_username(value: str) -> str:
    clean = value.strip()
    if not clean:
        raise ValueError("El nombre de usuario es obligatorio.")
    return clean


def clean_password(value: str) -> str:
    clean = value.strip()
    if len(clean) < 8:
        raise ValueError("La contraseña debe tener al menos 8 caracteres.")
    return clean


class UserCreate(BaseModel):
    username: str = Field(min_length=1, max_length=150)
    password: str = Field(min_length=8, max_length=128)
    email: str | None = None
    full_name: str = Field(default="", max_length=150)
    role: UserRole

    @field_validator("username")
    @classmethod
    def _username(cls, value: str) -> str:
        return clean_username(value)

    @field_validator("email")
    @classmethod
    def _email(cls, value: str | None) -> str | None:
        return clean_email(value)

    @field_validator("password")
    @classmethod
    def _password(cls, value: str) -> str:
        return clean_password(value)


class UserUpdate(BaseModel):
    username: str | None = Field(default=None, min_length=1, max_length=150)
    email: str | None = None
    full_name: str | None = Field(default=None, max_length=150)
    role: UserRole | None = None

    @field_validator("username")
    @classmethod
    def _username(cls, value: str | None) -> str | None:
        return None if value is None else clean_username(value)

    @field_validator("email")
    @classmethod
    def _email(cls, value: str | None) -> str | None:
        return clean_email(value)


class AdminPasswordChange(BaseModel):
    new_password: str = Field(min_length=8, max_length=128)

    @field_validator("new_password")
    @classmethod
    def _password(cls, value: str) -> str:
        return clean_password(value)


class UserAdminOut(UserOut):
    inactive_username: str
    created_at: datetime
    updated_at: datetime


class UserListOut(BaseModel):
    items: list[UserAdminOut]
    total: int
    limit: int
    offset: int
