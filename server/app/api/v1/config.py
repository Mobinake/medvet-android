from typing import Annotated

from fastapi import APIRouter, Depends
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.api.deps import get_current_user, require_permission
from app.core import mail
from app.core.clinic_profile import CLINIC_CONFIG_ID
from app.core.crypto import encrypt_secret
from app.core.database import get_db
from app.core.errors import SmtpSendFailedError
from app.models.clinic_config import ClinicConfig
from app.models.user import User
from app.schemas.config import ClinicConfigOut, ClinicConfigUpdate
from app.schemas.email import SmtpTestIn, SmtpTestOut

router = APIRouter(prefix="/config", tags=["config"])

CONFIG_ID = CLINIC_CONFIG_ID
CHANGE_CONFIG = "configuration.change_page"
CAMPOS_ANULABLES = frozenset(
    {
        "logo_url",
        "smtp_host",
        "smtp_port",
        "smtp_user",
        "smtp_from_email",
        "smtp_reply_to_email",
    }
)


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
    _: Annotated[User, Depends(require_permission(CHANGE_CONFIG))],
) -> ClinicConfig:
    config = _get_config(db)
    data = payload.model_dump(exclude_unset=True)
    if "smtp_password" in data:
        password = data.pop("smtp_password")
        if password == "":
            config.smtp_password_encrypted = None
        elif password is not None:
            config.smtp_password_encrypted = encrypt_secret(password)
    for field, value in data.items():
        if value is None and field not in CAMPOS_ANULABLES:
            continue
        setattr(config, field, value)
    db.commit()
    db.refresh(config)
    return config


@router.post("/clinic/test-smtp", response_model=SmtpTestOut)
def test_clinic_smtp(
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(CHANGE_CONFIG))],
    payload: SmtpTestIn | None = None,
) -> SmtpTestOut:
    config = _get_config(db)
    mail.require_smtp_config(config)
    target = (payload.to_email if payload is not None else None) or config.smtp_from_email
    if not target:
        raise SmtpSendFailedError("No hay destinatario para el correo de prueba.")
    log = mail.deliver_and_log(
        db,
        config,
        to_email=target,
        subject=mail.TEST_SUBJECT,
        body=mail.TEST_BODY,
        kind="test",
        created_by_id=user.id,
    )
    if log.status != "sent":
        raise SmtpSendFailedError(
            "No se pudo enviar el correo de prueba: revisá host, puerto, cifrado y credenciales."
        )
    return SmtpTestOut()
