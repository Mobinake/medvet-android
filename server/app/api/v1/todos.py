from typing import Annotated

from fastapi import APIRouter, Depends
from sqlalchemy import select
from sqlalchemy.orm import Session

from app.api.deps import require_permission
from app.core.clinic_profile import clinic_profile_complete, get_clinic_config
from app.core.clinical import today_local
from app.core.database import get_db
from app.models.catalog import Breed, Color, Specie
from app.models.invoicing import TIMBRADO_PLACEHOLDER, InvoiceSerie
from app.models.service import ConsultationType, ExamCategory, ExamName, VaccineType
from app.models.user import User, UserRole
from app.schemas.todo import TodoListOut, TodoOut

router = APIRouter(prefix="/todos", tags=["todos"])

VIEW = "configuration.view_page"


def _exists(db: Session, model) -> bool:
    return db.scalar(select(model.id).limit(1)) is not None


def _catalogs_ready(db: Session) -> bool:
    return all(
        _exists(db, model)
        for model in (
            Specie,
            Breed,
            Color,
            ConsultationType,
            VaccineType,
            ExamCategory,
            ExamName,
        )
    )


def _has_valid_invoice_serie(db: Session) -> bool:
    hoy = today_local()
    return (
        db.scalar(
            select(InvoiceSerie.id)
            .where(
                InvoiceSerie.active.is_(True),
                InvoiceSerie.timbrado != TIMBRADO_PLACEHOLDER,
                InvoiceSerie.valid_from <= hoy,
                InvoiceSerie.valid_until >= hoy,
            )
            .limit(1)
        )
        is not None
    )


def _has_professional(db: Session) -> bool:
    return (
        db.scalar(
            select(User.id)
            .where(
                User.role == UserRole.VETERINARIO.value,
                User.is_active.is_(True),
            )
            .limit(1)
        )
        is not None
    )


@router.get("", response_model=TodoListOut)
def get_todos(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(VIEW))],
) -> TodoListOut:
    return TodoListOut(
        items=[
            TodoOut(
                key="clinic_profile",
                label="Completar el perfil de la clínica",
                completed=clinic_profile_complete(get_clinic_config(db)),
                blocked=False,
                optional=False,
            ),
            TodoOut(
                key="catalogs",
                label="Configurar los catálogos mínimos",
                completed=_catalogs_ready(db),
                blocked=False,
                optional=False,
            ),
            TodoOut(
                key="invoice_series",
                label="Crear una serie de facturación activa",
                completed=_has_valid_invoice_serie(db),
                blocked=False,
                optional=False,
            ),
            TodoOut(
                key="professionals",
                label="Registrar profesionales",
                completed=_has_professional(db),
                blocked=False,
                optional=False,
            ),
        ]
    )
