import math
from datetime import UTC, datetime, timedelta
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Request, Response, status
from jwt import InvalidTokenError
from sqlalchemy import delete, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session
from sqlalchemy.orm.exc import StaleDataError

from app.api.deps import get_current_user
from app.core.config import get_settings
from app.core.database import get_db
from app.core.errors import SignupClosedError
from app.core.permissions import permissions_for_role
from app.core.security import (
    create_access_token,
    create_refresh_token,
    decode_token,
    hash_password,
    verify_password,
)
from app.models.clinic_config import ClinicConfig
from app.models.security import LoginAttempt, RefreshToken
from app.models.user import User, UserRole
from app.schemas.auth import (
    ChangePasswordRequest,
    LoginRequest,
    LogoutRequest,
    MeOut,
    RefreshRequest,
    SignupRequest,
    SignupStatusOut,
    TokenResponse,
    UserOut,
)

router = APIRouter(prefix="/auth", tags=["auth"])

LOCKOUT_FAILURE_LIMIT = 5
LOCKOUT_WINDOW = timedelta(minutes=30)
CLINIC_CONFIG_ID = 1


def _as_utc(value: datetime) -> datetime:
    # why: SQLite descarta tzinfo aunque la columna sea DateTime(timezone=True) — #4
    if value.tzinfo is None:
        return value.replace(tzinfo=UTC)
    return value.astimezone(UTC)


def _client_ip(request: Request) -> str:
    host = request.client.host if request.client else "unknown"
    trusted = get_settings().trusted_proxy_list
    if trusted and host in trusted:
        forwarded = request.headers.get("x-forwarded-for", "")
        hops = [hop.strip() for hop in forwarded.split(",") if hop.strip()]
        for hop in reversed(hops):
            if hop not in trusted:
                return hop[:64]
    return host[:64]


def _issue_tokens(db: Session, user: User) -> TokenResponse:
    settings = get_settings()
    refresh = create_refresh_token(user.id, user.role)
    db.add(RefreshToken(jti=refresh.jti, user_id=user.id, expires_at=refresh.expires_at))
    db.commit()
    return TokenResponse(
        access_token=create_access_token(user.id, user.role, user.token_version),
        refresh_token=refresh.token,
        expires_in=settings.access_token_expire_minutes * 60,
        user=UserOut.model_validate(user),
    )


def _signup_open(db: Session) -> bool:
    return db.scalar(select(User.id).limit(1)) is None


def _lock_clinic_config(db: Session) -> ClinicConfig:
    config = db.scalar(
        select(ClinicConfig).where(ClinicConfig.id == CLINIC_CONFIG_ID).with_for_update()
    )
    if config is not None:
        return config
    db.add(ClinicConfig(id=CLINIC_CONFIG_ID))
    try:
        db.commit()
    except IntegrityError:
        db.rollback()
    config = db.scalar(
        select(ClinicConfig).where(ClinicConfig.id == CLINIC_CONFIG_ID).with_for_update()
    )
    if config is None:
        raise RuntimeError("No se pudo provisionar clinic_config.")
    return config


def _lockout_record(db: Session, username: str, ip_address: str) -> LoginAttempt | None:
    return db.scalar(
        select(LoginAttempt)
        .where(
            LoginAttempt.username == username,
            LoginAttempt.ip_address == ip_address,
        )
        .with_for_update()
    )


def _retry_after(attempt: LoginAttempt, now: datetime) -> int:
    elapsed = now - _as_utc(attempt.window_started_at)
    remaining = max(timedelta(0), LOCKOUT_WINDOW - elapsed)
    return max(1, math.ceil(remaining.total_seconds()))


def _register_failure(
    db: Session,
    attempt: LoginAttempt | None,
    username: str,
    ip_address: str,
    now: datetime,
) -> LoginAttempt:
    if attempt is None:
        attempt = LoginAttempt(
            username=username,
            ip_address=ip_address,
            failures=0,
            window_started_at=now,
            last_failure_at=now,
        )
        db.add(attempt)
    elif now - _as_utc(attempt.window_started_at) >= LOCKOUT_WINDOW:
        attempt.failures = 0
        attempt.window_started_at = now
    attempt.failures += 1
    attempt.last_failure_at = now
    try:
        db.commit()
    except IntegrityError:
        db.rollback()
        concurrent = _lockout_record(db, username, ip_address)
        if concurrent is None:
            raise
        if now - _as_utc(concurrent.window_started_at) >= LOCKOUT_WINDOW:
            concurrent.failures = 0
            concurrent.window_started_at = now
        if concurrent.failures < LOCKOUT_FAILURE_LIMIT:
            concurrent.failures += 1
        concurrent.last_failure_at = now
        db.commit()
        return concurrent
    return attempt


@router.get("/signup/status", response_model=SignupStatusOut)
def signup_status(db: Annotated[Session, Depends(get_db)]) -> SignupStatusOut:
    return SignupStatusOut(signup_open=_signup_open(db))


@router.post("/signup", response_model=TokenResponse, status_code=status.HTTP_201_CREATED)
def signup(
    payload: SignupRequest,
    db: Annotated[Session, Depends(get_db)],
) -> TokenResponse:
    config = _lock_clinic_config(db)
    if not _signup_open(db):
        db.rollback()
        raise SignupClosedError("El registro público está cerrado: ya existe un usuario.")

    user = User(
        username=payload.username,
        email=payload.email,
        full_name=payload.full_name,
        hashed_password=hash_password(payload.password),
        role=UserRole.ADMIN.value,
        is_active=True,
    )
    try:
        db.add(user)
        db.flush()
        config.clinic_name = payload.clinic_name
        refresh = create_refresh_token(user.id, user.role)
        db.add(RefreshToken(jti=refresh.jti, user_id=user.id, expires_at=refresh.expires_at))
        db.commit()
    except IntegrityError as exc:
        db.rollback()
        raise SignupClosedError("El registro público está cerrado: ya existe un usuario.") from exc

    settings = get_settings()
    return TokenResponse(
        access_token=create_access_token(user.id, user.role, user.token_version),
        refresh_token=refresh.token,
        expires_in=settings.access_token_expire_minutes * 60,
        user=UserOut.model_validate(user),
    )


@router.post("/login", response_model=TokenResponse)
def login(
    payload: LoginRequest,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
) -> TokenResponse:
    username = payload.username.strip()
    ip_address = _client_ip(request)
    now = datetime.now(UTC)

    attempt = _lockout_record(db, username, ip_address)
    locked = (
        attempt is not None
        and attempt.failures >= LOCKOUT_FAILURE_LIMIT
        and now - _as_utc(attempt.window_started_at) < LOCKOUT_WINDOW
    )
    if locked:
        raise HTTPException(
            status_code=status.HTTP_429_TOO_MANY_REQUESTS,
            detail="Demasiados intentos fallidos. Reintentá más tarde.",
            headers={"Retry-After": str(_retry_after(attempt, now))},
        )

    user = db.scalar(select(User).where(User.username == username))
    if (
        user is None
        or not user.is_active
        or not verify_password(payload.password, user.hashed_password)
    ):
        attempt = _register_failure(db, attempt, username, ip_address, now)
        if attempt.failures >= LOCKOUT_FAILURE_LIMIT:
            raise HTTPException(
                status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                detail="Demasiados intentos fallidos. Reintentá más tarde.",
                headers={"Retry-After": str(_retry_after(attempt, now))},
            )
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Credenciales inválidas.",
        )

    if attempt is not None:
        db.delete(attempt)
        db.commit()
    return _issue_tokens(db, user)


@router.post("/refresh", response_model=TokenResponse)
def refresh_tokens(
    payload: RefreshRequest,
    db: Annotated[Session, Depends(get_db)],
) -> TokenResponse:
    try:
        decoded = decode_token(payload.refresh_token, expected_type="refresh")
        user_id = int(decoded["sub"])
        jti = str(decoded["jti"])
    except (InvalidTokenError, KeyError, TypeError, ValueError) as exc:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Refresh token inválido o expirado.",
        ) from exc

    stored = db.scalar(
        select(RefreshToken).where(RefreshToken.jti == jti).with_for_update()
    )
    if (
        stored is None
        or stored.user_id != user_id
        or _as_utc(stored.expires_at) <= datetime.now(UTC)
    ):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Refresh token revocado o expirado.",
        )

    user = db.get(User, user_id)
    if user is None or not user.is_active:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Usuario inactivo o inexistente.",
        )

    try:
        result = db.execute(
            delete(RefreshToken).where(
                RefreshToken.jti == jti,
                RefreshToken.user_id == user_id,
            )
        )
        if getattr(result, "rowcount", 0) != 1:
            db.rollback()
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Refresh token revocado o expirado.",
            )
        db.commit()
    except StaleDataError as exc:
        db.rollback()
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Refresh token revocado o expirado.",
        ) from exc
    return _issue_tokens(db, user)


@router.post("/logout", status_code=status.HTTP_204_NO_CONTENT)
def logout(
    payload: LogoutRequest,
    current_user: Annotated[User, Depends(get_current_user)],
    db: Annotated[Session, Depends(get_db)],
) -> Response:
    jti: str | None = None
    try:
        decoded = decode_token(payload.refresh_token, expected_type="refresh")
        jti = str(decoded["jti"])
    except (InvalidTokenError, KeyError, TypeError, ValueError):
        jti = None

    if jti is not None:
        stored = db.get(RefreshToken, jti)
        if stored is not None and stored.user_id == current_user.id:
            db.delete(stored)

    current_user.token_version += 1
    db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.post("/change-password", status_code=status.HTTP_204_NO_CONTENT)
def change_password(
    payload: ChangePasswordRequest,
    current_user: Annotated[User, Depends(get_current_user)],
    db: Annotated[Session, Depends(get_db)],
) -> Response:
    if not verify_password(payload.current_password, current_user.hashed_password):
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="La contraseña actual no coincide.",
        )
    if payload.current_password == payload.new_password:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="La nueva contraseña debe ser distinta de la actual.",
        )

    current_user.hashed_password = hash_password(payload.new_password)
    current_user.token_version += 1
    db.execute(delete(RefreshToken).where(RefreshToken.user_id == current_user.id))
    db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.get("/me", response_model=MeOut)
def read_me(current_user: Annotated[User, Depends(get_current_user)]) -> MeOut:
    base = UserOut.model_validate(current_user)
    return MeOut(
        **base.model_dump(),
        permissions=permissions_for_role(current_user.role),
    )
