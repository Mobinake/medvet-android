from pydantic import BaseModel, ConfigDict, Field, field_validator


class SignupStatusOut(BaseModel):
    signup_open: bool


class SignupRequest(BaseModel):
    username: str = Field(min_length=1, max_length=150)
    password: str = Field(min_length=8, max_length=128)
    email: str | None = None
    full_name: str = Field(default="", max_length=150)
    clinic_name: str = Field(min_length=1, max_length=150)

    @field_validator("username")
    @classmethod
    def _username(cls, value: str) -> str:
        clean = value.strip()
        if not clean:
            raise ValueError("El nombre de usuario es obligatorio.")
        return clean

    @field_validator("password")
    @classmethod
    def _password_value(cls, value: str) -> str:
        clean = value.strip()
        if len(clean) < 8:
            raise ValueError("La contraseña debe tener al menos 8 caracteres.")
        return clean

    @field_validator("email")
    @classmethod
    def _email(cls, value: str | None) -> str | None:
        if value is None:
            return None
        clean = value.strip().lower()
        if not clean:
            return None
        local, _, domain = clean.partition("@")
        if not local or "." not in domain:
            raise ValueError("Email inválido.")
        return clean

    @field_validator("clinic_name")
    @classmethod
    def _clinic_name(cls, value: str) -> str:
        clean = value.strip()
        if not clean:
            raise ValueError("El nombre de la clínica es obligatorio.")
        return clean

    @field_validator("full_name")
    @classmethod
    def _full_name(cls, value: str) -> str:
        return value.strip()


class LoginRequest(BaseModel):
    username: str
    password: str


class RefreshRequest(BaseModel):
    refresh_token: str


class LogoutRequest(BaseModel):
    refresh_token: str


class ChangePasswordRequest(BaseModel):
    current_password: str
    new_password: str = Field(min_length=8, max_length=128)

    @field_validator("new_password")
    @classmethod
    def _password(cls, value: str) -> str:
        clean = value.strip()
        if len(clean) < 8:
            raise ValueError("La contraseña debe tener al menos 8 caracteres.")
        return clean


class UserOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    username: str
    email: str | None
    full_name: str
    role: str
    is_active: bool


class MeOut(UserOut):
    permissions: list[str]


class TokenResponse(BaseModel):
    access_token: str
    refresh_token: str
    token_type: str = "bearer"
    expires_in: int
    user: UserOut
