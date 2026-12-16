import logging
from contextlib import asynccontextmanager
from typing import Annotated

from fastapi import Depends, FastAPI, Request, status
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse
from sqlalchemy import or_, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.api.v1.router import api_v1_router
from app.core.config import get_settings
from app.core.database import SessionLocal, check_db_health, get_db
from app.core.errors import DomainError
from app.core.security import hash_password
from app.models.user import User, UserRole
from app.schemas.health import HealthOut

logger = logging.getLogger(__name__)


def _normalized_email(value: str | None) -> str | None:
    clean = (value or "").strip().lower()
    return clean or None


def _admin_already_exists(db: Session, admin_username: str) -> bool:
    return (
        db.scalar(
            select(User.id).where(
                or_(
                    User.username == admin_username,
                    User.inactive_username == admin_username,
                )
            )
        )
        is not None
    )


def _bootstrap_admin_if_configured() -> None:
    settings = get_settings()
    admin_username = (settings.medvet_admin_user or "").strip()
    if not admin_username or not settings.medvet_admin_password:
        return

    with SessionLocal() as db:
        if _admin_already_exists(db, admin_username):
            return
        admin = User(
            username=admin_username,
            email=_normalized_email(settings.medvet_admin_email),
            full_name="Administrador MedVet",
            hashed_password=hash_password(settings.medvet_admin_password),
            role=UserRole.ADMIN.value,
            is_active=True,
        )
        db.add(admin)
        try:
            db.commit()
        except IntegrityError:
            db.rollback()
            if _admin_already_exists(db, admin_username):
                return
            logger.exception(
                "No se pudo crear el admin inicial; posible colisión de email inesperada."
            )
            raise


@asynccontextmanager
async def lifespan(_: FastAPI):
    _bootstrap_admin_if_configured()
    yield


def create_app() -> FastAPI:
    settings = get_settings()
    app = FastAPI(
        title="MedVet Android API",
        version=settings.app_version,
        description="Backend REST API para el cliente móvil Android offline-first de MedVet.",
        lifespan=lifespan,
    )

    if settings.cors_origin_list:
        allow_wildcard = settings.cors_origin_list == ["*"]
        app.add_middleware(
            CORSMiddleware,
            allow_origins=settings.cors_origin_list,
            allow_credentials=not allow_wildcard,
            allow_methods=["*"],
            allow_headers=["*"],
        )

    @app.exception_handler(DomainError)
    async def _domain_error(_: Request, exc: DomainError) -> JSONResponse:
        return JSONResponse(
            status_code=exc.status_code,
            content={"detail": exc.detail, "code": exc.code},
        )

    @app.get("/health", response_model=HealthOut, tags=["health"])
    def health(db: Annotated[Session, Depends(get_db)]):
        db_ok = check_db_health(db)
        payload = HealthOut(
            status="ok" if db_ok else "degraded",
            database="ok" if db_ok else "error",
        )
        code = status.HTTP_200_OK if db_ok else status.HTTP_503_SERVICE_UNAVAILABLE
        return JSONResponse(status_code=code, content=payload.model_dump())

    app.include_router(api_v1_router)
    return app


app = create_app()
