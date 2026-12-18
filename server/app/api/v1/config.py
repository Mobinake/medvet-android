from typing import Annotated

from fastapi import APIRouter, Depends
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.api.deps import get_current_user, require_permission
from app.core.clinic_profile import CLINIC_CONFIG_ID
from app.core.database import get_db
from app.models.clinic_config import ClinicConfig
from app.models.user import User
from app.schemas.config import ClinicConfigOut, ClinicConfigUpdate

router = APIRouter(prefix="/config", tags=["config"])

CONFIG_ID = CLINIC_CONFIG_ID


def _get_config(db: Session) -> ClinicConfig:
    config = db.get(ClinicConfig, CONFIG_ID)
    if config is None:
        db.add(ClinicConfig(id=CONFIG_ID))
        try:
            db.commit()
        except IntegrityError:
            db.rollback()
        config = db.get(ClinicConfig, CONFIG_ID)
    if config is None:
        raise RuntimeError("No se pudo provisionar clinic_config.")
    return config


@router.get("/clinic", response_model=ClinicConfigOut)
def read_clinic_config(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(get_current_user)],
) -> ClinicConfig:
    return _get_config(db)


@router.patch("/clinic", response_model=ClinicConfigOut)
def update_clinic_config(
    payload: ClinicConfigUpdate,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission("configuration.change_page"))],
) -> ClinicConfig:
    config = _get_config(db)
    data = payload.model_dump(exclude_unset=True)
    for field, value in data.items():
        if value is None and field != "logo_url":
            continue
        setattr(config, field, value)
    db.commit()
    db.refresh(config)
    return config
