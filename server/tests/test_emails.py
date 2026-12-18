import secrets
import smtplib
from collections.abc import Callable
from types import SimpleNamespace
from typing import Any
from uuid import uuid4

import pytest
from fastapi.testclient import TestClient
from sqlalchemy.orm import Session

from app.core import mail
from app.core.crypto import decrypt_secret, encrypt_secret
from app.models.clinic_config import ClinicConfig
from app.models.email_log import EmailLog
from app.models.user import User

CONFIG_URL = "/api/v1/config/clinic"
TEST_SMTP_URL = "/api/v1/config/clinic/test-smtp"
SEND_URL = "/api/v1/emails/send"
LIST_URL = "/api/v1/emails"


class _FakeSmtpClient:
    def __init__(
        self,
        state: SimpleNamespace,
        client_cls: str,
        host: str,
        port: int,
        timeout: int | None,
    ) -> None:
        self.state = state
        self.client_cls = client_cls
        self.host = host
        self.port = port
        self.timeout = timeout
        self.starttls_called = False
        self.login_calls: list[tuple[str, str]] = []
        self.sent: list = []

    def __enter__(self) -> "_FakeSmtpClient":
        return self

    def __exit__(self, *_: object) -> bool:
        return False

    def starttls(self) -> None:
        self.starttls_called = True

    def login(self, user: str, password: str) -> None:
        self.login_calls.append((user, password))
        if self.state.fail is not None:
            raise self.state.fail

    def send_message(self, message: object) -> None:
        if self.state.fail is not None:
            raise self.state.fail
        self.sent.append(message)


@pytest.fixture()
def smtp_fake(monkeypatch: pytest.MonkeyPatch) -> SimpleNamespace:
    state = SimpleNamespace(clients=[], fail=None)

    def _factory(client_cls: str):
        def _make(host: str, port: int, timeout: int | None = None) -> _FakeSmtpClient:
            client = _FakeSmtpClient(state, client_cls, host, port, timeout)
            state.clients.append(client)
            return client

        return _make

    monkeypatch.setattr(smtplib, "SMTP", _factory("SMTP"))
    monkeypatch.setattr(smtplib, "SMTP_SSL", _factory("SMTP_SSL"))
    return state


@pytest.fixture()
def smtp_secret() -> str:
    return secrets.token_urlsafe(24)


def _configure_smtp(
    client: TestClient,
    headers: dict[str, str],
    password: str,
    **overrides: object,
) -> dict[str, Any]:
    payload: dict[str, object] = {
        "smtp_host": "mail.medvet.test",
        "smtp_port": 587,
        "smtp_encryption": "starttls",
        "smtp_user": "avisos@medvet.test",
        "smtp_password": password,
        "smtp_from_email": "avisos@medvet.test",
        "smtp_reply_to_email": "clinica@medvet.test",
    }
    payload.update(overrides)
    response = client.patch(CONFIG_URL, json=payload, headers=headers)
    assert response.status_code == 200, response.text
    return response.json()


def _send(
    client: TestClient,
    headers: dict[str, str],
    *,
    to_email: str = "cliente@medvet.test",
    subject: str = "Aviso de control",
    body: str = "Recordatorio de control.",
    kind: str = "notice",
    file: tuple[str, bytes, str] | None = None,
    extra_headers: dict[str, str] | None = None,
) -> Any:
    data = {"to_email": to_email, "subject": subject, "body": body, "kind": kind}
    headers_final = dict(headers)
    if extra_headers:
        headers_final.update(extra_headers)
    if file is not None:
        return client.post(
            SEND_URL,
            data=data,
            files={"file": file},
            headers=headers_final,
        )
    return client.post(SEND_URL, data=data, headers=headers_final)


def test_patch_smtp_cifra_password_y_nunca_la_devuelve(
    client: TestClient,
    db_session: Session,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    smtp_secret: str,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    respuesta = _configure_smtp(client, headers, smtp_secret)

    assert respuesta["smtp_password_configured"] is True
    assert "smtp_password" not in respuesta
    assert smtp_secret not in str(respuesta)

    leido = client.get(CONFIG_URL, headers=headers)
    assert leido.status_code == 200
    assert leido.json()["smtp_password_configured"] is True
    assert "smtp_password" not in leido.json()
    assert smtp_secret not in leido.text

    db_session.expire_all()
    config = db_session.get(ClinicConfig, 1)
    assert config is not None
    assert config.smtp_password_encrypted is not None
    assert config.smtp_password_encrypted != smtp_secret
    assert smtp_secret not in config.smtp_password_encrypted
    assert decrypt_secret(config.smtp_password_encrypted) == smtp_secret


def test_patch_smtp_valida_cifrado_puerto_y_email(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)

    assert (
        client.patch(CONFIG_URL, json={"smtp_encryption": "ssl"}, headers=headers).status_code
        == 422
    )
    assert client.patch(CONFIG_URL, json={"smtp_port": 0}, headers=headers).status_code == 422
    assert (
        client.patch(CONFIG_URL, json={"smtp_port": 70000}, headers=headers).status_code == 422
    )
    assert (
        client.patch(CONFIG_URL, json={"smtp_from_email": "invalido"}, headers=headers).status_code
        == 422
    )


def test_patch_smtp_permite_limpiar_password_y_campos_opcionales(
    client: TestClient,
    db_session: Session,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    smtp_secret: str,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    _configure_smtp(client, headers, smtp_secret)

    limpiado = client.patch(
        CONFIG_URL,
        json={"smtp_password": "", "smtp_reply_to_email": None, "smtp_host": None},
        headers=headers,
    )
    assert limpiado.status_code == 200
    assert limpiado.json()["smtp_password_configured"] is False
    assert limpiado.json()["smtp_reply_to_email"] is None
    assert limpiado.json()["smtp_host"] is None

    db_session.expire_all()
    config = db_session.get(ClinicConfig, 1)
    assert config is not None
    assert config.smtp_password_encrypted is None


def test_test_smtp_solo_admin_y_administracion(
    client: TestClient,
    smtp_fake: SimpleNamespace,
    admin_user: User,
    admin_password: str,
    vet_user: User,
    vet_password: str,
    recepcion_user: User,
    recepcion_password: str,
    oficina_user: User,
    oficina_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    smtp_secret: str,
) -> None:
    admin_headers = auth_headers(admin_user.username, admin_password)
    _configure_smtp(client, admin_headers, smtp_secret)

    for username, password in (
        (vet_user.username, vet_password),
        (recepcion_user.username, recepcion_password),
    ):
        headers = auth_headers(username, password)
        assert client.post(TEST_SMTP_URL, headers=headers).status_code == 403

    oficina_headers = auth_headers(oficina_user.username, oficina_password)
    respuesta = client.post(TEST_SMTP_URL, headers=oficina_headers)
    assert respuesta.status_code == 200
    assert respuesta.json() == {"status": "sent"}

    assert client.post(TEST_SMTP_URL, headers=admin_headers).status_code == 200

    assert len(smtp_fake.clients) == 2
    for conexion in smtp_fake.clients:
        assert conexion.login_calls == [("avisos@medvet.test", smtp_secret)]
        assert conexion.starttls_called is True
        assert len(conexion.sent) == 1


def test_test_smtp_registra_log_y_respeta_destinatario(
    client: TestClient,
    db_session: Session,
    smtp_fake: SimpleNamespace,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    smtp_secret: str,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    _configure_smtp(client, headers, smtp_secret)

    sin_destino = client.post(TEST_SMTP_URL, headers=headers)
    assert sin_destino.status_code == 200
    mensaje = smtp_fake.clients[0].sent[0]
    assert mensaje["To"] == "avisos@medvet.test"
    assert mensaje["From"] == "avisos@medvet.test"
    assert mensaje["Reply-To"] == "clinica@medvet.test"

    con_destino = client.post(
        TEST_SMTP_URL,
        json={"to_email": "otro@medvet.test"},
        headers=headers,
    )
    assert con_destino.status_code == 200
    assert smtp_fake.clients[1].sent[0]["To"] == "otro@medvet.test"

    logs = db_session.query(EmailLog).order_by(EmailLog.id).all()
    assert len(logs) == 2
    assert logs[0].kind == "test"
    assert logs[0].status == "sent"
    assert logs[0].created_by_id == admin_user.id
    assert logs[0].sent_at is not None


def test_test_smtp_sin_configuracion_devuelve_409(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    respuesta = client.post(TEST_SMTP_URL, headers=headers)
    assert respuesta.status_code == 409
    assert respuesta.json()["code"] == "SMTP_NOT_CONFIGURED"


def test_test_smtp_fallido_sanitiza_la_password(
    client: TestClient,
    db_session: Session,
    smtp_fake: SimpleNamespace,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    smtp_secret: str,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    _configure_smtp(client, headers, smtp_secret)
    smtp_fake.fail = smtplib.SMTPAuthenticationError(
        535, f"credenciales rechazadas para {smtp_secret}".encode()
    )

    respuesta = client.post(TEST_SMTP_URL, headers=headers)

    assert respuesta.status_code == 502
    assert respuesta.json()["code"] == "SMTP_SEND_FAILED"
    assert smtp_secret not in respuesta.text
    log = db_session.query(EmailLog).one()
    assert log.status == "failed"
    assert log.sent_at is None
    assert log.error is not None
    assert smtp_secret not in log.error
    assert "***" in log.error


def test_envio_con_adjunto_registra_y_despacha(
    client: TestClient,
    db_session: Session,
    smtp_fake: SimpleNamespace,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    smtp_secret: str,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    _configure_smtp(client, headers, smtp_secret)
    contenido = b"%PDF-1.4 receta de prueba"

    respuesta = _send(
        client,
        headers,
        to_email="Cliente@MedVet.test",
        subject="Receta",
        body="Adjuntamos la receta.",
        kind="document",
        file=("receta.pdf", contenido, "application/pdf"),
    )

    assert respuesta.status_code == 201, respuesta.text
    data = respuesta.json()
    assert data["status"] == "sent"
    assert data["kind"] == "document"
    assert data["to_email"] == "cliente@medvet.test"
    assert data["attachment_name"] == "receta.pdf"
    assert data["error"] is None
    assert data["sent_at"] is not None
    assert data["created_by_id"] == admin_user.id

    mensaje = smtp_fake.clients[0].sent[0]
    assert mensaje["Subject"] == "Receta"
    adjuntos = list(mensaje.iter_attachments())
    assert len(adjuntos) == 1
    assert adjuntos[0].get_filename() == "receta.pdf"
    assert adjuntos[0].get_content_type() == "application/pdf"
    assert adjuntos[0].get_payload(decode=True) == contenido

    db_session.expire_all()
    log = db_session.query(EmailLog).one()
    assert log.status == "sent"
    assert log.attachment_name == "receta.pdf"


def test_envio_sin_adjunto_es_aviso(
    client: TestClient,
    smtp_fake: SimpleNamespace,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    smtp_secret: str,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    _configure_smtp(client, headers, smtp_secret)

    respuesta = _send(client, headers)

    assert respuesta.status_code == 201
    assert respuesta.json()["attachment_name"] is None
    assert list(smtp_fake.clients[0].sent[0].iter_attachments()) == []


def test_envio_fallido_queda_en_historial_sanitizado(
    client: TestClient,
    db_session: Session,
    smtp_fake: SimpleNamespace,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    smtp_secret: str,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    _configure_smtp(client, headers, smtp_secret)
    smtp_fake.fail = smtplib.SMTPConnectError(421, f"sin ruta a {smtp_secret}".encode())

    respuesta = _send(client, headers)

    assert respuesta.status_code == 201
    data = respuesta.json()
    assert data["status"] == "failed"
    assert data["sent_at"] is None
    assert data["error"] is not None
    assert smtp_secret not in respuesta.text

    db_session.expire_all()
    log = db_session.query(EmailLog).one()
    assert log.status == "failed"
    assert log.error is not None
    assert smtp_secret not in log.error


def test_envio_sin_smtp_configurado_devuelve_409(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    respuesta = _send(client, headers)
    assert respuesta.status_code == 409
    assert respuesta.json()["code"] == "SMTP_NOT_CONFIGURED"


def test_envio_y_historial_requieren_administracion(
    client: TestClient,
    smtp_fake: SimpleNamespace,
    admin_user: User,
    admin_password: str,
    oficina_user: User,
    oficina_password: str,
    vet_user: User,
    vet_password: str,
    recepcion_user: User,
    recepcion_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    smtp_secret: str,
) -> None:
    admin_headers = auth_headers(admin_user.username, admin_password)
    _configure_smtp(client, admin_headers, smtp_secret)

    for username, password in (
        (vet_user.username, vet_password),
        (recepcion_user.username, recepcion_password),
    ):
        headers = auth_headers(username, password)
        assert _send(client, headers).status_code == 403
        assert client.get(LIST_URL, headers=headers).status_code == 403

    oficina_headers = auth_headers(oficina_user.username, oficina_password)
    assert _send(client, oficina_headers).status_code == 201
    historial = client.get(LIST_URL, headers=oficina_headers)
    assert historial.status_code == 200
    assert historial.json()["total"] == 1


def test_envio_adjunto_invalido_y_vacio(
    client: TestClient,
    smtp_fake: SimpleNamespace,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    smtp_secret: str,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    _configure_smtp(client, headers, smtp_secret)

    extension = _send(client, headers, file=("virus.exe", b"MZ", "application/octet-stream"))
    assert extension.status_code == 422

    vacio = _send(client, headers, file=("receta.pdf", b"", "application/pdf"))
    assert vacio.status_code == 422

    grande = _send(
        client,
        headers,
        file=("receta.pdf", b"x" * (5 * 1024 * 1024 + 1), "application/pdf"),
    )
    assert grande.status_code == 413
    assert smtp_fake.clients == []


def test_envio_valida_destinatario_asunto_y_kind(
    client: TestClient,
    smtp_fake: SimpleNamespace,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    smtp_secret: str,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    _configure_smtp(client, headers, smtp_secret)

    assert _send(client, headers, to_email="sin-arroba").status_code == 422
    assert _send(client, headers, subject="   ").status_code == 422
    assert _send(client, headers, kind="test").status_code == 422
    assert _send(client, headers, kind="document").status_code == 201
    assert smtp_fake.fail is None


def test_idempotency_key_no_reenvia(
    client: TestClient,
    db_session: Session,
    smtp_fake: SimpleNamespace,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    smtp_secret: str,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    _configure_smtp(client, headers, smtp_secret)
    clave = str(uuid4())

    primera = _send(client, headers, extra_headers={"Idempotency-Key": clave})
    segunda = _send(client, headers, extra_headers={"Idempotency-Key": clave})

    assert primera.status_code == 201
    assert segunda.status_code == 201
    assert primera.json()["id"] == segunda.json()["id"]
    assert len(smtp_fake.clients) == 1
    assert len(smtp_fake.clients[0].sent) == 1
    assert db_session.query(EmailLog).count() == 1

    otra_clave = _send(
        client,
        headers,
        subject="Otro asunto",
        extra_headers={"Idempotency-Key": clave},
    )
    assert otra_clave.status_code == 409


def test_historial_orden_filtros_y_paginacion(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    smtp_fake: SimpleNamespace,
    smtp_secret: str,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    _configure_smtp(client, headers, smtp_secret)

    ids = []
    for indice in range(3):
        respuesta = _send(
            client,
            headers,
            subject=f"Asunto {indice}",
            kind="document" if indice == 0 else "notice",
        )
        assert respuesta.status_code == 201
        ids.append(respuesta.json()["id"])

    listado = client.get(LIST_URL, headers=headers)
    assert listado.status_code == 200
    data = listado.json()
    assert data["total"] == 3
    assert data["limit"] == 50
    assert data["offset"] == 0
    assert [item["id"] for item in data["items"]] == list(reversed(ids))

    pagina = client.get(f"{LIST_URL}?limit=2&offset=1", headers=headers).json()
    assert pagina["total"] == 3
    assert [item["id"] for item in pagina["items"]] == [ids[1], ids[0]]

    documentos = client.get(f"{LIST_URL}?kind=document", headers=headers).json()
    assert documentos["total"] == 1
    assert documentos["items"][0]["kind"] == "document"

    fallidos = client.get(f"{LIST_URL}?status=failed", headers=headers).json()
    assert fallidos["total"] == 0

    assert client.get(f"{LIST_URL}?limit=0", headers=headers).status_code == 422
    assert client.get(f"{LIST_URL}?status=otro", headers=headers).status_code == 422


def test_cifrado_smtp_segun_configuracion(
    client: TestClient,
    smtp_fake: SimpleNamespace,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    smtp_secret: str,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)

    _configure_smtp(client, headers, smtp_secret, smtp_encryption="tls", smtp_port=None)
    assert _send(client, headers).status_code == 201
    tls = smtp_fake.clients[-1]
    assert (tls.client_cls, tls.port, tls.starttls_called) == ("SMTP_SSL", 465, False)

    _configure_smtp(client, headers, smtp_secret, smtp_encryption="none", smtp_port=None)
    assert _send(client, headers).status_code == 201
    plano = smtp_fake.clients[-1]
    assert (plano.client_cls, plano.port, plano.starttls_called) == ("SMTP", 25, False)

    _configure_smtp(client, headers, smtp_secret, smtp_encryption="starttls", smtp_port=None)
    assert _send(client, headers).status_code == 201
    starttls = smtp_fake.clients[-1]
    assert (starttls.client_cls, starttls.port, starttls.starttls_called) == ("SMTP", 587, True)


def test_crypto_roundtrip_y_token_invalido() -> None:
    cifrado = encrypt_secret("contenido-de-prueba")
    assert cifrado != "contenido-de-prueba"
    assert decrypt_secret(cifrado) == "contenido-de-prueba"
    with pytest.raises(ValueError):
        decrypt_secret("token-invalido")


def test_mail_helpers_sanitizan_password() -> None:
    secreto = secrets.token_urlsafe(12)
    error = mail.safe_error(RuntimeError(f"fallo con {secreto}"), secreto)
    assert error.endswith("***")
    assert secreto not in error
