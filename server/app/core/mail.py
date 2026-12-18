import mimetypes
import smtplib
from dataclasses import dataclass
from datetime import UTC, datetime
from email.message import EmailMessage

from sqlalchemy.orm import Session

from app.core.crypto import decrypt_secret
from app.core.errors import SmtpNotConfiguredError
from app.models.clinic_config import ClinicConfig
from app.models.email_log import EmailLog

SMTP_TIMEOUT_SECONDS = 15
MAX_ERROR_LENGTH = 1000
TEST_SUBJECT = "Correo de prueba"
TEST_BODY = "Este es un correo de prueba enviado desde MedVet."


@dataclass(frozen=True)
class MailAttachment:
    filename: str
    content_type: str
    content: bytes


def require_smtp_config(config: ClinicConfig) -> None:
    if not config.smtp_configured:
        raise SmtpNotConfiguredError(
            "SMTP no configurado: cargá el host y el remitente en la configuración clínica."
        )


def smtp_password(config: ClinicConfig) -> str | None:
    if not config.smtp_password_encrypted:
        return None
    try:
        return decrypt_secret(config.smtp_password_encrypted)
    except ValueError:
        return None


def safe_error(exc: Exception, password: str | None) -> str:
    message = f"{type(exc).__name__}: {exc}"
    if password:
        message = message.replace(password, "***")
    return message[:MAX_ERROR_LENGTH]


def _content_type(filename: str, declared: str | None = None) -> str:
    if declared and "/" in declared:
        return declared
    return mimetypes.guess_type(filename)[0] or "application/octet-stream"


def build_message(
    config: ClinicConfig,
    *,
    to_email: str,
    subject: str,
    body: str,
    attachment: MailAttachment | None = None,
) -> EmailMessage:
    message = EmailMessage()
    message["From"] = config.smtp_from_email or ""
    message["To"] = to_email
    message["Subject"] = subject
    if config.smtp_reply_to_email:
        message["Reply-To"] = config.smtp_reply_to_email
    message.set_content(body)
    if attachment is not None:
        content_type = _content_type(attachment.filename, attachment.content_type)
        maintype, _, subtype = content_type.partition("/")
        message.add_attachment(
            attachment.content,
            maintype=maintype,
            subtype=subtype or "octet-stream",
            filename=attachment.filename,
        )
    return message


def deliver(config: ClinicConfig, message: EmailMessage) -> None:
    encryption = config.smtp_encryption
    host = config.smtp_host or ""
    if encryption == "tls":
        client: smtplib.SMTP = smtplib.SMTP_SSL(
            host,
            int(config.smtp_port or 465),
            timeout=SMTP_TIMEOUT_SECONDS,
        )
        use_starttls = False
    elif encryption == "starttls":
        client = smtplib.SMTP(host, int(config.smtp_port or 587), timeout=SMTP_TIMEOUT_SECONDS)
        use_starttls = True
    else:
        client = smtplib.SMTP(host, int(config.smtp_port or 25), timeout=SMTP_TIMEOUT_SECONDS)
        use_starttls = False
    with client:
        if use_starttls:
            client.starttls()
        password = smtp_password(config)
        if config.smtp_user and password:
            client.login(config.smtp_user, password)
        client.send_message(message)


def deliver_and_log(
    db: Session,
    config: ClinicConfig,
    *,
    to_email: str,
    subject: str,
    body: str,
    kind: str,
    attachment: MailAttachment | None = None,
    created_by_id: int | None = None,
    commit: bool = True,
) -> EmailLog:
    log = EmailLog(
        created_by_id=created_by_id,
        to_email=to_email,
        subject=subject,
        body=body,
        kind=kind,
        status="failed",
        attachment_name=attachment.filename if attachment is not None else None,
    )
    try:
        message = build_message(
            config,
            to_email=to_email,
            subject=subject,
            body=body,
            attachment=attachment,
        )
        deliver(config, message)
    except Exception as exc:
        log.status = "failed"
        log.error = safe_error(exc, smtp_password(config))
    else:
        log.status = "sent"
        log.sent_at = datetime.now(UTC)
    db.add(log)
    db.flush()
    if commit:
        db.commit()
        db.refresh(log)
    return log
