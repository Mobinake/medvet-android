"""Plantillas documentales y repositorio de documentos por animal/cliente (#146)."""

from collections.abc import Callable
from datetime import date
from pathlib import Path

import pytest
from fastapi.testclient import TestClient
from sqlalchemy.orm import Session

from app.core.config import get_settings
from app.models.animal import Animal
from app.models.client import Client
from app.models.documents import Document
from app.models.user import User

API = "/api/v1"
PDF = b"%PDF-1.4 contenido de prueba"
PNG = b"\x89PNG\r\n\x1a\n" + b"resto-png"
JPG = b"\xff\xd8\xff\xe0" + b"resto-jpg"


@pytest.fixture()
def media_root(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> Path:
    monkeypatch.setattr(get_settings(), "media_root", str(tmp_path))
    return tmp_path


def _animal(
    db: Session,
    owner: Client,
    catalog_refs: dict[str, int],
    name: str = "Firulais",
) -> Animal:
    animal = Animal(
        owner_id=owner.id,
        specie_id=catalog_refs["specie_id"],
        breed_id=catalog_refs["breed_id"],
        color_id=catalog_refs["color_id"],
        name=name,
    )
    db.add(animal)
    db.commit()
    db.refresh(animal)
    return animal


def _cliente(db: Session, name: str = "Ana Pérez", cedula: str = "4567890") -> Client:
    client = Client(name=name, cedula=cedula, city="Asunción")
    db.add(client)
    db.commit()
    db.refresh(client)
    return client


def _crear_plantilla(
    client: TestClient,
    headers: dict[str, str],
    **overrides,
) -> dict:
    payload = {
        "name": "Receta general",
        "description": "Plantilla de receta",
        "kind": "text",
        "text": (
            "Paciente: {{animal.name}} ({{animal.specie}})\n"
            "Dueño: {{client.name}} - CI {{client.cedula}}\n"
            "Fecha: {{date}}"
        ),
    }
    payload.update(overrides)
    response = client.post(f"{API}/templates", json=payload, headers=headers)
    assert response.status_code == 201, response.text
    return response.json()


def test_plantillas_crud_y_soft_delete(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)

    creada = _crear_plantilla(client, headers)
    assert creada["kind"] == "text"
    assert creada["required"] is False
    assert creada["has_expiry_date"] is False
    assert creada["created_at"].endswith("Z")

    listado = client.get(f"{API}/templates", headers=headers)
    assert listado.status_code == 200
    assert listado.json()["total"] == 1
    assert listado.json()["items"][0]["id"] == creada["id"]

    detalle = client.get(f"{API}/templates/{creada['id']}", headers=headers)
    assert detalle.status_code == 200
    assert detalle.json()["name"] == "Receta general"

    patch = client.patch(
        f"{API}/templates/{creada['id']}",
        json={"name": "Receta editada", "text": "Hola {{client.name}}"},
        headers=headers,
    )
    assert patch.status_code == 200, patch.text
    assert patch.json()["name"] == "Receta editada"
    assert patch.json()["text"] == "Hola {{client.name}}"

    descriptor = _crear_plantilla(
        client,
        headers,
        name="Carnet vacunación",
        kind="file_descriptor",
        text=None,
        required=True,
        has_expiry_date=True,
    )
    assert descriptor["kind"] == "file_descriptor"
    assert descriptor["text"] is None
    assert descriptor["required"] is True
    assert descriptor["has_expiry_date"] is True

    filtrada = client.get(f"{API}/templates?kind=file_descriptor", headers=headers)
    assert filtrada.status_code == 200
    assert [item["id"] for item in filtrada.json()["items"]] == [descriptor["id"]]

    borrada = client.delete(f"{API}/templates/{creada['id']}", headers=headers)
    assert borrada.status_code == 204
    assert client.get(f"{API}/templates/{creada['id']}", headers=headers).status_code == 404
    assert client.delete(f"{API}/templates/{creada['id']}", headers=headers).status_code == 404
    assert client.get(f"{API}/templates", headers=headers).json()["total"] == 1


def test_plantilla_text_exige_texto_y_valida_kind(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    sin_texto = client.post(
        f"{API}/templates",
        json={"name": "Vacía", "kind": "text", "text": "   "},
        headers=headers,
    )
    assert sin_texto.status_code == 422

    creada = _crear_plantilla(client, headers)
    patch_invalido = client.patch(
        f"{API}/templates/{creada['id']}",
        json={"text": "   "},
        headers=headers,
    )
    assert patch_invalido.status_code == 422


def test_render_resuelve_dominio_y_conserva_desconocidos(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    media_root: Path,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    duena = _cliente(db_session)
    animal = _animal(db_session, duena, catalog_refs)
    plantilla = _crear_plantilla(
        client,
        headers,
        text=(
            "{{ animal.name }} / {{animal.specie}} / {{client.name}} / "
            "{{client.cedula}} / {{date}} / {{desconocido.x}}"
        ),
    )

    render = client.get(
        f"{API}/templates/{plantilla['id']}/render",
        params={"animal_id": animal.id},
        headers=headers,
    )
    assert render.status_code == 200, render.text
    body = render.json()
    assert body["template_id"] == plantilla["id"]
    assert body["rendered"].startswith(
        f"{animal.name} / Canino / {duena.name} / {duena.cedula} / ",
    )
    assert body["rendered"].endswith(" / {{desconocido.x}}")
    assert body["unresolved"] == ["desconocido.x"]

    descriptor = _crear_plantilla(
        client,
        headers,
        kind="file_descriptor",
        text=None,
    )
    no_aplica = client.get(f"{API}/templates/{descriptor['id']}/render", headers=headers)
    assert no_aplica.status_code == 422
    assert no_aplica.json()["code"] == "TEMPLATE_INVALID"


def test_rbac_plantillas_admin_administracion_escriben_otros_solo_leen(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    vet_user: User,
    vet_password: str,
    oficina_user: User,
    oficina_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    admin_headers = auth_headers(admin_user.username, admin_password)
    plantilla = _crear_plantilla(client, admin_headers)

    oficina_headers = auth_headers(oficina_user.username, oficina_password)
    creada = _crear_plantilla(client, oficina_headers, name="Otra")
    patch = client.patch(
        f"{API}/templates/{creada['id']}",
        json={"description": "editada"},
        headers=oficina_headers,
    )
    assert patch.status_code == 200

    vet_headers = auth_headers(vet_user.username, vet_password)
    assert client.get(f"{API}/templates", headers=vet_headers).status_code == 200
    assert client.post(
        f"{API}/templates",
        json={"name": "Prohibida", "kind": "text", "text": "x"},
        headers=vet_headers,
    ).status_code == 403
    assert client.patch(
        f"{API}/templates/{plantilla['id']}",
        json={"name": "Prohibida"},
        headers=vet_headers,
    ).status_code == 403
    assert client.delete(
        f"{API}/templates/{plantilla['id']}",
        headers=vet_headers,
    ).status_code == 403


def test_documento_subida_descarga_patch_y_soft_delete(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    vet_user: User,
    vet_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    media_root: Path,
) -> None:
    headers = auth_headers(vet_user.username, vet_password)
    duena = _cliente(db_session)
    animal = _animal(db_session, duena, catalog_refs)

    subido = client.post(
        f"{API}/documents",
        data={
            "name": "Radiografía tórax",
            "animal_id": str(animal.id),
            "expiry_date": "2027-01-31",
        },
        files={"file": ("rx original.pdf", PDF, "application/pdf")},
        headers=headers,
    )
    assert subido.status_code == 201, subido.text
    documento = subido.json()
    assert documento["animal_id"] == animal.id
    assert documento["client_id"] == duena.id
    assert documento["name"] == "Radiografía tórax"
    assert documento["mime_type"] == "application/pdf"
    assert documento["file_size"] == len(PDF)
    assert documento["expiry_date"] == "2027-01-31"
    assert documento["download_url"] == f"/api/v1/documents/{documento['id']}/download"

    fila = db_session.get(Document, documento["id"])
    assert fila is not None
    assert fila.storage_name != "rx original.pdf"
    assert fila.storage_name.endswith(".pdf")
    assert " " not in fila.storage_name
    ruta = media_root / "documents" / fila.storage_name
    assert ruta.is_file()
    assert ruta.read_bytes() == PDF

    descarga = client.get(f"{API}/documents/{documento['id']}/download", headers=headers)
    assert descarga.status_code == 200
    assert descarga.content == PDF
    assert descarga.headers["content-type"] == "application/pdf"
    assert "rx_original.pdf" not in descarga.headers["content-disposition"]
    assert "Radiograf_a_t_rax.pdf" in descarga.headers["content-disposition"]

    patch = client.patch(
        f"{API}/documents/{documento['id']}",
        json={"name": "Radiografía actualizada", "expiry_date": "2027-02-28"},
        headers=headers,
    )
    assert patch.status_code == 200, patch.text
    assert patch.json()["name"] == "Radiografía actualizada"
    assert patch.json()["expiry_date"] == "2027-02-28"

    listado = client.get(f"{API}/documents", params={"animal_id": animal.id}, headers=headers)
    assert listado.status_code == 200
    assert listado.json()["total"] == 1
    assert listado.json()["items"][0]["id"] == documento["id"]

    borrado = client.delete(f"{API}/documents/{documento['id']}", headers=headers)
    assert borrado.status_code == 204
    assert client.get(f"{API}/documents/{documento['id']}", headers=headers).status_code == 404
    assert client.get(
        f"{API}/documents/{documento['id']}/download",
        headers=headers,
    ).status_code == 404
    assert client.delete(f"{API}/documents/{documento['id']}", headers=headers).status_code == 404
    assert client.get(f"{API}/documents", headers=headers).json()["total"] == 0


def test_documento_valida_mime_firma_tamano_y_alcance(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    vet_user: User,
    vet_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    media_root: Path,
) -> None:
    headers = auth_headers(vet_user.username, vet_password)
    duena = _cliente(db_session)
    animal = _animal(db_session, duena, catalog_refs)
    otro = _cliente(db_session, name="Otro Cliente", cedula="")

    def _subir(contenido: bytes, nombre: str, mime: str, **data):
        payload = {"name": "Documento", "animal_id": str(animal.id)}
        payload.update({key: str(value) for key, value in data.items()})
        return client.post(
            f"{API}/documents",
            data=payload,
            files={"file": (nombre, contenido, mime)},
            headers=headers,
        )

    assert _subir(b"", "vacio.pdf", "application/pdf").status_code == 422
    assert _subir(b"MZ", "virus.exe", "application/octet-stream").status_code == 422
    assert _subir(b"no es pdf", "falso.pdf", "application/pdf").status_code == 422
    assert _subir(PDF, "informe.png", "image/png").status_code == 422
    assert _subir(PDF, "informe.pdf", "image/png").status_code == 422
    grande = _subir(b"%PDF-" + b"x" * (10 * 1024 * 1024), "grande.pdf", "application/pdf")
    assert grande.status_code == 413
    assert grande.json()["code"] == "DOCUMENT_TOO_LARGE"

    sin_alcance = client.post(
        f"{API}/documents",
        data={"name": "Suelto"},
        files={"file": ("doc.pdf", PDF, "application/pdf")},
        headers=headers,
    )
    assert sin_alcance.status_code == 422
    ajeno = _subir(PDF, "doc.pdf", "application/pdf", client_id=otro.id)
    assert ajeno.status_code == 422

    for contenido, nombre, mime, mime_esperado, extension in (
        (PNG, "imagen.png", "image/png", "image/png", "png"),
        (JPG, "foto.jpeg", "image/jpeg", "image/jpeg", "jpg"),
        (PDF, "doc.pdf", "application/pdf", "application/pdf", "pdf"),
    ):
        response = _subir(contenido, nombre, mime)
        assert response.status_code == 201, response.text
        assert response.json()["mime_type"] == mime_esperado
        fila = db_session.get(Document, response.json()["id"])
        assert fila is not None
        assert fila.storage_name.endswith(f".{extension}")

    assert len(list((media_root / "documents").iterdir())) == 3


def test_documento_vinculado_a_plantilla_file_descriptor(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    vet_user: User,
    vet_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    media_root: Path,
) -> None:
    admin_headers = auth_headers(admin_user.username, admin_password)
    vet_headers = auth_headers(vet_user.username, vet_password)
    duena = _cliente(db_session)
    animal = _animal(db_session, duena, catalog_refs)
    descriptor = _crear_plantilla(
        client,
        admin_headers,
        name="Certificado",
        kind="file_descriptor",
        text=None,
        required=True,
        has_expiry_date=True,
    )
    plantilla_texto = _crear_plantilla(client, admin_headers, name="Texto")

    ok = client.post(
        f"{API}/documents",
        data={
            "name": "Certificado 2026",
            "animal_id": str(animal.id),
            "template_id": str(descriptor["id"]),
        },
        files={"file": ("certificado.pdf", PDF, "application/pdf")},
        headers=vet_headers,
    )
    assert ok.status_code == 201, ok.text
    assert ok.json()["template_id"] == descriptor["id"]

    invalida = client.post(
        f"{API}/documents",
        data={
            "name": "No aplica",
            "animal_id": str(animal.id),
            "template_id": str(plantilla_texto["id"]),
        },
        files={"file": ("texto.pdf", PDF, "application/pdf")},
        headers=vet_headers,
    )
    assert invalida.status_code == 422
    assert invalida.json()["code"] == "DOCUMENT_INVALID"

    patch_invalido = client.patch(
        f"{API}/documents/{ok.json()['id']}",
        json={"template_id": plantilla_texto["id"]},
        headers=vet_headers,
    )
    assert patch_invalido.status_code == 422


def test_documento_idempotencia_y_permisos(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    vet_user: User,
    vet_password: str,
    invitado_user: User,
    invitado_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    media_root: Path,
) -> None:
    headers = auth_headers(vet_user.username, vet_password)
    duena = _cliente(db_session)
    animal = _animal(db_session, duena, catalog_refs)

    key = "upload-doc-146"
    data = {"name": "Estudio", "animal_id": str(animal.id)}
    primero = client.post(
        f"{API}/documents",
        data=data,
        files={"file": ("estudio.pdf", PDF, "application/pdf")},
        headers={**headers, "Idempotency-Key": key},
    )
    assert primero.status_code == 201, primero.text
    segundo = client.post(
        f"{API}/documents",
        data=data,
        files={"file": ("estudio.pdf", PDF, "application/pdf")},
        headers={**headers, "Idempotency-Key": key},
    )
    assert segundo.status_code == 201
    assert segundo.json()["id"] == primero.json()["id"]
    assert len(list((media_root / "documents").iterdir())) == 1
    assert client.get(f"{API}/documents", headers=headers).json()["total"] == 1

    otro_contenido = client.post(
        f"{API}/documents",
        data=data,
        files={"file": ("otro.pdf", PDF + b" otro", "application/pdf")},
        headers={**headers, "Idempotency-Key": key},
    )
    assert otro_contenido.status_code == 409

    invitado_headers = auth_headers(invitado_user.username, invitado_password)
    assert client.get(f"{API}/documents", headers=invitado_headers).status_code == 403
    acceso = client.get(
        f"{API}/documents/{primero.json()['id']}",
        headers=invitado_headers,
    )
    assert acceso.status_code == 403
    assert client.get(f"{API}/documents").status_code == 401


def test_fecha_de_render_usa_hoy_local_si_no_hay_contexto(
    client: TestClient,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
    media_root: Path,
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    plantilla = _crear_plantilla(client, headers, text="Hoy: {{date}}; cliente: {{client.name}}")
    render = client.get(f"{API}/templates/{plantilla['id']}/render", headers=headers)
    assert render.status_code == 200
    body = render.json()
    assert body["rendered"].startswith("Hoy: ")
    assert body["rendered"].endswith("; cliente: {{client.name}}")
    assert date.fromisoformat(body["rendered"].split(": ", 1)[1].split(";", 1)[0]) is not None
    assert body["unresolved"] == ["client.name"]
