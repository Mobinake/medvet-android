import hashlib
import mimetypes
from typing import Annotated

from fastapi import (
    APIRouter,
    Depends,
    File,
    Form,
    HTTPException,
    Query,
    Request,
    UploadFile,
    status,
)
from fastapi.responses import JSONResponse
from pydantic import ValidationError
from sqlalchemy import func, select
from sqlalchemy.orm import Session

from app.api.deps import require_permission
from app.core import idempotency, mail
from app.core.clinical import (
    ALLOWED_ATTACHMENT_EXTENSIONS,
    MAX_ATTACHMENT_BYTES,
    attachment_extension,
    safe_attachment_name,
)
from app.core.database import get_db
from app.models.clinic_config import ClinicConfig
from app.models.email_log import EmailLog
from app.models.user import User
from app.schemas.email import (
    EmailKind,
    EmailLogKind,
    EmailLogListOut,
    EmailLogOut,
    EmailSendIn,
    EmailStatus,
)

router = APIRouter(prefix="/emails", tags=["emails"])

READ_EMAIL = "configuration.view_document"
SEND_EMAIL = "configuration.add_document"
CONFIG_ID = 1
DEFAULT_LIMIT = 50
MAX_LIMIT = 200


def _invalid(detail: str) -> HTTPException:
    return HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_ENTITY, detail=detail)


def _send_payload(
    *,
    to_email: str,
    subject: str,
    body: str,
    kind: EmailKind,
) -> EmailSendIn:
    try:
        return EmailSendIn(to_email=to_email, subject=subject, body=body, kind=kind)
    except ValidationError as exc:
        mensaje = exc.errors()[0]["msg"].removeprefix("Value error, ")
        raise _invalid(mensaje) from exc


def _read_attachment(file: UploadFile | None) -> mail.MailAttachment | None:
    if file is None or not (file.filename or "").strip():
        return None
    original = safe_attachment_name(file.filename or "")
    extension = attachment_extension(file.filename or "")
    if extension not in ALLOWED_ATTACHMENT_EXTENSIONS:
        raise _invalid(
            "Extensión no permitida: usar " + ", ".join(ALLOWED_ATTACHMENT_EXTENSIONS) + "."
        )
    contenido = file.file.read(MAX_ATTACHMENT_BYTES + 1)
    if not contenido:
        raise _invalid("El archivo está vacío.")
    if len(contenido) > MAX_ATTACHMENT_BYTES:
        raise HTTPException(
            status_code=status.HTTP_413_CONTENT_TOO_LARGE,
            detail="El adjunto supera el máximo de 5 MB.",
        )
    return mail.MailAttachment(
        filename=original,
        content_type=mimetypes.guess_type(original)[0] or "application/octet-stream",
        content=contenido,
    )


def _smtp_config(db: Session) -> ClinicConfig:
    config = db.get(ClinicConfig, CONFIG_ID)
    if config is None:
        config = ClinicConfig(id=CONFIG_ID)
    return config


@router.post("/send", response_model=EmailLogOut, status_code=status.HTTP_201_CREATED)
def send_email(
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(SEND_EMAIL))],
    to_email: Annotated[str, Form()],
    subject: Annotated[str, Form()],
    body: Annotated[str, Form()] = "",
    kind: Annotated[EmailKind, Form()] = "notice",
    file: Annotated[UploadFile | None, File()] = None,
) -> JSONResponse:
    payload = _send_payload(to_email=to_email, subject=subject, body=body, kind=kind)
    attachment = _read_attachment(file)
    config = _smtp_config(db)
    mail.require_smtp_config(config)

    key = idempotency.header_key(request.headers.get("Idempotency-Key"))
    request_hash = idempotency.fingerprint(
        {
            "to_email": payload.to_email,
            "subject": payload.subject,
            "body": payload.body,
            "kind": payload.kind,
            "attachment_sha256": (
                hashlib.sha256(attachment.content).hexdigest() if attachment is not None else None
            ),
        }
    )
    if key:
        cached = idempotency.replay(
            db,
            key=key,
            user_id=user.id,
            method=request.method,
            path=request.url.path,
            request_hash=request_hash,
        )
        if cached is not None:
            return JSONResponse(status_code=cached.status_code, content=cached.body)

    log = mail.deliver_and_log(
        db,
        config,
        to_email=payload.to_email,
        subject=payload.subject,
        body=payload.body,
        kind=payload.kind,
        attachment=attachment,
        created_by_id=user.id,
        commit=False,
    )
    response_body = EmailLogOut.model_validate(log).model_dump(mode="json")
    if key:
        idempotency.remember(
            db,
            key=key,
            user_id=user.id,
            method=request.method,
            path=request.url.path,
            request_hash=request_hash,
            status_code=status.HTTP_201_CREATED,
            body=response_body,
            commit=False,
        )
        cached = idempotency.commit_or_replay(
            db,
            key=key,
            user_id=user.id,
            method=request.method,
            path=request.url.path,
            request_hash=request_hash,
        )
        if cached is not None:
            return JSONResponse(status_code=cached.status_code, content=cached.body)
    else:
        db.commit()
    return JSONResponse(status_code=status.HTTP_201_CREATED, content=response_body)


@router.get("", response_model=EmailLogListOut)
def list_emails(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ_EMAIL))],
    status_filter: Annotated[EmailStatus | None, Query(alias="status")] = None,
    kind: Annotated[EmailLogKind | None, Query()] = None,
    limit: Annotated[int, Query(ge=1, le=MAX_LIMIT)] = DEFAULT_LIMIT,
    offset: Annotated[int, Query(ge=0)] = 0,
) -> EmailLogListOut:
    condiciones = []
    if status_filter is not None:
        condiciones.append(EmailLog.status == status_filter)
    if kind is not None:
        condiciones.append(EmailLog.kind == kind)
    total = db.scalar(select(func.count()).select_from(EmailLog).where(*condiciones)) or 0
    filas = db.scalars(
        select(EmailLog)
        .where(*condiciones)
        .order_by(EmailLog.id.desc())
        .limit(limit)
        .offset(offset)
    ).all()
    return EmailLogListOut(
        items=[EmailLogOut.model_validate(fila) for fila in filas],
        total=total,
        limit=limit,
        offset=offset,
    )
