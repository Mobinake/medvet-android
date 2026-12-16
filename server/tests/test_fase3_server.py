from collections.abc import Callable
from dataclasses import dataclass
from datetime import UTC, date, datetime, timedelta
from decimal import Decimal
from pathlib import Path

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import func, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.api.v1 import sync
from app.core import idempotency
from app.core.clinical import next_booster_date
from app.core.config import get_settings
from app.core.datetimes import naive_utc
from app.models.animal import Animal
from app.models.appointment import Appointment
from app.models.catalog import Specie
from app.models.client import Client
from app.models.idempotency import IdempotencyKey
from app.models.invoicing import Invoice, InvoiceSerie
from app.models.payment import Payment, PaymentMethod, PaymentRegister
from app.models.service import (
    Consultation,
    ConsultationType,
    Exam,
    ExamCategory,
    ExamName,
    Vaccine,
    VaccineType,
)
from app.models.user import User

API = "/api/v1"


def _texto_iso(momento: datetime) -> str:
    return f"{naive_utc(momento).isoformat(timespec='microseconds')}Z"


def _cliente(db: Session, nombre: str = "Duena Clinica") -> Client:
    cliente = Client(name=nombre, cedula="", city="Asuncion")
    db.add(cliente)
    db.commit()
    db.refresh(cliente)
    return cliente


def _animal(
    db: Session,
    owner_id: int,
    catalog_refs: dict[str, int],
    nombre: str = "Bidu",
) -> Animal:
    animal = Animal(
        owner_id=owner_id,
        specie_id=catalog_refs["specie_id"],
        breed_id=catalog_refs["breed_id"],
        color_id=catalog_refs["color_id"],
        name=nombre,
    )
    db.add(animal)
    db.commit()
    db.refresh(animal)
    return animal


def _tipo_consulta(db: Session, precio: str = "150.00") -> ConsultationType:
    tipo = ConsultationType(name="Consulta general", price=Decimal(precio))
    db.add(tipo)
    db.commit()
    db.refresh(tipo)
    return tipo


def _tipo_vacuna(
    db: Session,
    precio: str = "50.00",
    frecuencia: str = "1y",
    vaccine_for_id: int | None = None,
) -> VaccineType:
    tipo = VaccineType(
        name="Antirrabica",
        price=Decimal(precio),
        booster_frequency=frecuencia,
        vaccine_for_id=vaccine_for_id,
    )
    db.add(tipo)
    db.commit()
    db.refresh(tipo)
    return tipo


def _nombres_examen(db: Session, precios: tuple[str, ...] = ("80.00", "20.00")) -> list[int]:
    categoria = ExamCategory(name="Laboratorio")
    db.add(categoria)
    db.commit()
    db.refresh(categoria)
    ids = []
    for indice, precio in enumerate(precios, start=1):
        nombre = ExamName(
            name=f"Examen {indice}",
            price=Decimal(precio),
            category_id=categoria.id,
        )
        db.add(nombre)
        db.commit()
        db.refresh(nombre)
        ids.append(nombre.id)
    return ids


def _cita(
    db: Session,
    animal_id: int,
    horas: int,
    *,
    status: str = "pending",
    professional_id: int | None = None,
) -> Appointment:
    inicio = datetime.now(UTC).replace(second=0, microsecond=0) + timedelta(hours=horas)
    cita = Appointment(
        animal_id=animal_id,
        professional_id=professional_id,
        consultation_type_name="Consulta general",
        start_at=naive_utc(inicio),
        end_at=naive_utc(inicio + timedelta(minutes=30)),
        status=status,
    )
    db.add(cita)
    db.commit()
    db.refresh(cita)
    return cita


@pytest.fixture()
def media_root(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> Path:
    monkeypatch.setattr(get_settings(), "media_root", str(tmp_path))
    return tmp_path


@pytest.fixture()
def headers(
    auth_headers: Callable[[str, str], dict[str, str]],
    admin_user: User,
    admin_password: str,
) -> dict[str, str]:
    return auth_headers(admin_user.username, admin_password)


@dataclass
class _Entorno:
    cliente: Client
    animal: Animal
    consulta: ConsultationType
    vacuna: VaccineType
    examenes: list[int]


def _entorno(
    db: Session,
    catalog_refs: dict[str, int],
    *,
    precio_consulta: str = "150.00",
    precio_vacuna: str = "50.00",
    frecuencia: str = "1y",
) -> _Entorno:
    cliente = _cliente(db)
    animal = _animal(db, cliente.id, catalog_refs)
    return _Entorno(
        cliente=cliente,
        animal=animal,
        consulta=_tipo_consulta(db, precio_consulta),
        vacuna=_tipo_vacuna(db, precio_vacuna, frecuencia),
        examenes=_nombres_examen(db),
    )


def test_catalogo_clinico_alta_y_listado(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    creado = client.post(
        f"{API}/catalogs/consultation-types",
        json={"name": "Consulta dermatologica", "price": "120.50"},
        headers=headers,
    )
    assert creado.status_code == 201, creado.text
    assert creado.json()["price"] == "120.50"

    listado = client.get(f"{API}/catalogs/consultation-types", headers=headers)
    assert listado.status_code == 200
    assert [item["name"] for item in listado.json()] == ["Consulta dermatologica"]

    vacuna = client.post(
        f"{API}/catalogs/vaccine-types",
        json={
            "name": "Sextuple",
            "price": "75",
            "vaccine_for_id": catalog_refs["specie_id"],
            "booster_frequency": "15d",
        },
        headers=headers,
    )
    assert vacuna.status_code == 201, vacuna.text
    assert vacuna.json()["price"] == "75.00"
    filtradas = client.get(
        f"{API}/catalogs/vaccine-types",
        params={"specie_id": catalog_refs["specie_id"]},
        headers=headers,
    )
    assert [item["id"] for item in filtradas.json()] == [vacuna.json()["id"]]

    categoria = client.post(
        f"{API}/catalogs/exam-categories",
        json={"name": "Imagenologia"},
        headers=headers,
    )
    assert categoria.status_code == 201, categoria.text
    examen = client.post(
        f"{API}/catalogs/exam-names",
        json={"name": "Radiografia", "price": "90", "category_id": categoria.json()["id"]},
        headers=headers,
    )
    assert examen.status_code == 201, examen.text
    assert examen.json() == {
        "id": examen.json()["id"],
        "name": "Radiografia",
        "price": "90.00",
        "category_id": categoria.json()["id"],
    }

    inexistente = client.post(
        f"{API}/catalogs/exam-names",
        json={"name": "Ecografia", "price": "100", "category_id": 99999},
        headers=headers,
    )
    assert inexistente.status_code == 422, inexistente.text


def test_service_cost_se_congela_desde_el_catalogo(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    tipo = datos.consulta
    vacuna = datos.vacuna
    examenes = datos.examenes

    creada = client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={
            "consultation_type_id": tipo.id,
            "title": "Control anual",
            "temperature": "38.5",
            "bodyweight": "12.4",
            "body_condition": "2",
        },
        headers=headers,
    )
    assert creada.status_code == 201, creada.text
    consulta = creada.json()
    assert consulta["service_type"] == "consultation"
    assert consulta["service_cost"] == "150.00"
    assert consulta["paid"] is False
    assert consulta["temperature"] == "38.5"
    assert consulta["bodyweight"] == "12.40"
    assert consulta["consultation_type_name"] == "Consulta general"

    tipo.price = Decimal("999.00")
    db_session.commit()
    listado = client.get(f"{API}/animals/{animal.id}/consultations", headers=headers)
    assert listado.json()[0]["service_cost"] == "150.00"

    con_costo = client.post(
        f"{API}/animals/{animal.id}/exams",
        json={"exam_name_ids": examenes, "exam_type": "collect"},
        headers=headers,
    )
    assert con_costo.status_code == 201, con_costo.text
    assert con_costo.json()["service_cost"] == "100.00"
    assert [item["price"] for item in con_costo.json()["exam_names"]] == ["80.00", "20.00"]

    pedido = client.post(
        f"{API}/animals/{animal.id}/exams",
        json={"exam_name_ids": [examenes[0]], "exam_type": "request"},
        headers=headers,
    )
    assert pedido.status_code == 201, pedido.text
    assert pedido.json()["service_cost"] == "0.00"
    assert pedido.json()["paid"] is True

    adjunto = client.post(
        f"{API}/animals/{animal.id}/exams",
        json={"exam_name_ids": [examenes[0]], "exam_type": "annex"},
        headers=headers,
    )
    assert adjunto.json()["service_cost"] == "0.00"

    vacuna_creada = client.post(
        f"{API}/animals/{animal.id}/vaccines",
        json={"vaccine_type_id": vacuna.id, "lot": "L-17"},
        headers=headers,
    )
    assert vacuna_creada.status_code == 201, vacuna_creada.text
    assert vacuna_creada.json()["service_cost"] == "50.00"


def test_validaciones_clinicas_devuelven_422(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    tipo = datos.consulta

    temperatura = client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={"consultation_type_id": tipo.id, "temperature": "46.0"},
        headers=headers,
    )
    assert temperatura.status_code == 422, temperatura.text

    condicion = client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={"consultation_type_id": tipo.id, "body_condition": "7"},
        headers=headers,
    )
    assert condicion.status_code == 422, condicion.text

    sin_examenes = client.post(
        f"{API}/animals/{animal.id}/exams",
        json={"exam_name_ids": [], "exam_type": "collect"},
        headers=headers,
    )
    assert sin_examenes.status_code == 422, sin_examenes.text

    inexistente = client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={"consultation_type_id": 99999},
        headers=headers,
    )
    assert inexistente.status_code == 422, inexistente.text


@pytest.mark.parametrize(
    ("aplicacion", "frecuencia", "esperado"),
    [
        (date(2026, 1, 10), "15d", date(2026, 1, 25)),
        (date(2026, 1, 10), "30d", date(2026, 2, 9)),
        (date(2026, 1, 10), "daily", date(2026, 1, 11)),
        (date(2026, 3, 15), "1y", date(2027, 3, 15)),
        (date(2028, 2, 29), "1y", date(2029, 2, 28)),
        (date(2028, 2, 29), "custom", date(2028, 4, 1)),
    ],
)
def test_next_booster_date(aplicacion: date, frecuencia: str, esperado: date) -> None:
    personalizado = date(2028, 4, 1) if frecuencia == "custom" else None
    assert next_booster_date(aplicacion, frecuencia, personalizado) == esperado


def test_refuerzo_calculado_y_personalizado(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs, frecuencia="30d")
    animal = datos.animal
    tipo = datos.vacuna

    por_defecto = client.post(
        f"{API}/animals/{animal.id}/vaccines",
        json={"vaccine_type_id": tipo.id, "date": "2026-01-10"},
        headers=headers,
    )
    assert por_defecto.status_code == 201, por_defecto.text
    assert por_defecto.json()["booster_frequency"] == "30d"
    assert por_defecto.json()["booster"] == "2026-02-09"

    anual_bisiesto = client.post(
        f"{API}/animals/{animal.id}/vaccines",
        json={
            "vaccine_type_id": tipo.id,
            "date": "2028-02-29",
            "booster_frequency": "1y",
        },
        headers=headers,
    )
    assert anual_bisiesto.json()["booster"] == "2029-02-28"

    personalizado = client.post(
        f"{API}/animals/{animal.id}/vaccines",
        json={
            "vaccine_type_id": tipo.id,
            "date": "2026-05-01",
            "booster_frequency": "custom",
            "booster": "2026-06-15",
        },
        headers=headers,
    )
    assert personalizado.json()["booster"] == "2026-06-15"

    refuerzos = client.get(f"{API}/vaccines/boosters", params={"days": 30}, headers=headers)
    assert refuerzos.status_code == 200, refuerzos.text
    assert refuerzos.json() == []


def test_boosters_filtra_vivos_y_vencidos(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs, frecuencia="custom")
    animal = datos.animal
    cliente = datos.cliente
    tipo = datos.vacuna

    hoy = datetime.now(UTC).date()
    for delta in (-5, 10, 400):
        vacuna = Vaccine(
            animal_id=animal.id,
            date=hoy - timedelta(days=30),
            service_cost=Decimal("50.00"),
            vaccine_type_id=tipo.id,
            booster=hoy + timedelta(days=delta),
            booster_frequency="custom",
        )
        db_session.add(vacuna)
    db_session.commit()

    animal_muerto = _animal(db_session, cliente.id, catalog_refs, "Finado")
    animal_muerto.is_deceased = True
    db_session.commit()
    db_session.add(
        Vaccine(
            animal_id=animal_muerto.id,
            date=hoy - timedelta(days=30),
            service_cost=Decimal("50.00"),
            vaccine_type_id=tipo.id,
            booster=hoy + timedelta(days=5),
            booster_frequency="custom",
        ),
    )
    db_session.commit()

    proximos = client.get(f"{API}/vaccines/boosters", params={"days": 30}, headers=headers)
    assert proximos.status_code == 200, proximos.text
    assert [item["days_left"] for item in proximos.json()] == [10]
    assert proximos.json()[0]["animal_name"] == animal.name
    assert proximos.json()[0]["client_name"] == cliente.name

    con_vencidos = client.get(
        f"{API}/vaccines/boosters",
        params={"days": 30, "overdue": "true"},
        headers=headers,
    )
    assert [item["days_left"] for item in con_vencidos.json()] == [-5, 10]


def test_attend_crea_consulta_y_bloquea_reintentos(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    tipo = datos.consulta

    cita = _cita(db_session, animal.id, horas=3)
    respuesta = client.post(
        f"{API}/appointments/{cita.id}/attend",
        json={"consultation_type_id": tipo.id, "temperature": "38.7", "title": "Primera visita"},
        headers=headers,
    )
    assert respuesta.status_code == 200, respuesta.text
    cuerpo = respuesta.json()
    assert cuerpo["appointment"]["status"] == "attended"
    assert cuerpo["appointment"]["consultation_id"] == cuerpo["consultation"]["id"]
    assert cuerpo["consultation"]["appointment_id"] == cita.id
    assert cuerpo["consultation"]["animal_id"] == animal.id
    assert cuerpo["consultation"]["service_cost"] == "150.00"

    db_session.expire_all()
    guardada = db_session.get(Appointment, cita.id)
    assert guardada is not None and guardada.status == "attended"

    repetido = client.post(
        f"{API}/appointments/{cita.id}/attend",
        json={"consultation_type_id": tipo.id},
        headers=headers,
    )
    assert repetido.status_code == 409, repetido.text

    cancelada = _cita(db_session, animal.id, horas=5, status="cancelled")
    antes = db_session.scalar(select(func.count()).select_from(Consultation)) or 0
    rechazada = client.post(
        f"{API}/appointments/{cancelada.id}/attend",
        json={"consultation_type_id": tipo.id},
        headers=headers,
    )
    assert rechazada.status_code == 409, rechazada.text
    despues = db_session.scalar(select(func.count()).select_from(Consultation)) or 0
    assert antes == despues


def test_adjuntos_de_examen_validan_tamano_y_extension(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
    media_root: Path,
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    examenes = datos.examenes

    examen = client.post(
        f"{API}/animals/{animal.id}/exams",
        json={"exam_name_ids": [examenes[0]], "exam_type": "annex"},
        headers=headers,
    ).json()
    assert examen["attachment_url"] is None

    sin_adjunto = client.get(f"{API}/exams/{examen['id']}/attachment", headers=headers)
    assert sin_adjunto.status_code == 404

    contenido = b"%PDF-1.4 informe de laboratorio"
    subido = client.post(
        f"{API}/exams/{examen['id']}/attachment",
        files={"file": ("informe final.pdf", contenido, "application/pdf")},
        headers=headers,
    )
    assert subido.status_code == 201, subido.text
    assert subido.json() == {
        "attachment_name": "informe_final.pdf",
        "attachment_url": f"/api/v1/exams/{examen['id']}/attachment",
    }
    esperado = media_root / "exams" / str(animal.id) / str(examen["id"]) / "informe_final.pdf"
    assert esperado.is_file()

    descarga = client.get(f"{API}/exams/{examen['id']}/attachment", headers=headers)
    assert descarga.status_code == 200
    assert descarga.content == contenido
    assert descarga.headers["content-type"] == "application/pdf"

    anonimo = client.get(f"{API}/exams/{examen['id']}/attachment")
    assert anonimo.status_code == 401

    extension = client.post(
        f"{API}/exams/{examen['id']}/attachment",
        files={"file": ("virus.exe", b"MZ", "application/octet-stream")},
        headers=headers,
    )
    assert extension.status_code == 422, extension.text

    grande = client.post(
        f"{API}/exams/{examen['id']}/attachment",
        files={"file": ("grande.png", b"x" * (5 * 1024 * 1024 + 1), "image/png")},
        headers=headers,
    )
    assert grande.status_code == 413, grande.text


def test_adjunto_con_nombre_solo_extension_preserva_el_pdf(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
    media_root: Path,
) -> None:
    """Un archivo llamado `.pdf` se acepta y conserva su extensión (#109)."""
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    examenes = datos.examenes
    examen = client.post(
        f"{API}/animals/{animal.id}/exams",
        json={"exam_name_ids": [examenes[0]], "exam_type": "annex"},
        headers=headers,
    ).json()

    contenido = b"%PDF-1.4 sin tallo"
    subido = client.post(
        f"{API}/exams/{examen['id']}/attachment",
        files={"file": (".pdf", contenido, "application/pdf")},
        headers=headers,
    )

    assert subido.status_code == 201, subido.text
    assert subido.json()["attachment_name"] == "archivo.pdf"
    ruta = media_root / "exams" / str(animal.id) / str(examen["id"]) / "archivo.pdf"
    assert ruta.is_file()

    descarga = client.get(f"{API}/exams/{examen['id']}/attachment", headers=headers)
    assert descarga.status_code == 200
    assert descarga.content == contenido
    assert descarga.headers["content-type"] == "application/pdf"


def test_adjunto_previo_sobrevive_si_falla_el_commit_al_reemplazar(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
    media_root: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """Si el commit falla al reemplazar, el archivo anterior sigue en disco (#109)."""
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    examenes = datos.examenes
    examen = client.post(
        f"{API}/animals/{animal.id}/exams",
        json={"exam_name_ids": [examenes[0]], "exam_type": "annex"},
        headers=headers,
    ).json()

    contenido_viejo = b"%PDF-1.4 anterior"
    primero = client.post(
        f"{API}/exams/{examen['id']}/attachment",
        files={"file": ("informe.pdf", contenido_viejo, "application/pdf")},
        headers=headers,
    )
    assert primero.status_code == 201, primero.text
    ruta_vieja = media_root / "exams" / str(animal.id) / str(examen["id"]) / "informe.pdf"
    assert ruta_vieja.is_file()

    def _commit_fallido(_self: Session) -> None:
        raise IntegrityError("UPDATE", {}, Exception("fallo simulado de commit"))

    original = Session.commit
    monkeypatch.setattr(Session, "commit", _commit_fallido)
    try:
        segundo = client.post(
            f"{API}/exams/{examen['id']}/attachment",
            files={"file": ("reemplazo.pdf", b"%PDF-1.4 nuevo", "application/pdf")},
            headers=headers,
        )
    finally:
        monkeypatch.setattr(Session, "commit", original)

    assert segundo.status_code == 409, segundo.text
    assert ruta_vieja.is_file()
    assert ruta_vieja.read_bytes() == contenido_viejo
    guardado = db_session.get(Exam, examen["id"])
    assert guardado is not None
    assert guardado.attachment_name == "informe.pdf"

    descarga = client.get(f"{API}/exams/{examen['id']}/attachment", headers=headers)
    assert descarga.status_code == 200
    assert descarga.content == contenido_viejo


def test_timeline_ordena_por_fecha_y_id_descendente(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs, frecuencia="custom")
    animal = datos.animal
    tipo = datos.consulta
    vacuna = datos.vacuna
    examenes = datos.examenes

    base = datetime.now(UTC).date()
    viejo = client.post(
        f"{API}/animals/{animal.id}/exams",
        json={"exam_name_ids": [examenes[0]], "date": (base - timedelta(days=5)).isoformat()},
        headers=headers,
    ).json()
    medio_uno = client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={"consultation_type_id": tipo.id, "date": (base - timedelta(days=2)).isoformat()},
        headers=headers,
    ).json()
    medio_dos = client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={"consultation_type_id": tipo.id, "date": (base - timedelta(days=2)).isoformat()},
        headers=headers,
    ).json()
    nuevo = client.post(
        f"{API}/animals/{animal.id}/vaccines",
        json={
            "vaccine_type_id": vacuna.id,
            "date": (base - timedelta(days=1)).isoformat(),
            "booster_frequency": "custom",
        },
        headers=headers,
    ).json()

    timeline = client.get(f"{API}/animals/{animal.id}/timeline", headers=headers)
    assert timeline.status_code == 200, timeline.text
    obtenido = [(item["kind"], item["id"]) for item in timeline.json()]
    assert obtenido == [
        ("vaccine", nuevo["id"]),
        ("consultation", max(medio_uno["id"], medio_dos["id"])),
        ("consultation", min(medio_uno["id"], medio_dos["id"])),
        ("exam", viejo["id"]),
    ]
    assert timeline.json()[0]["service_cost"] == "50.00"


def test_sync_pull_filtra_por_since_y_animal(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    cliente = datos.cliente
    tipo = datos.consulta

    primero = client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={"consultation_type_id": tipo.id},
        headers=headers,
    ).json()

    inicial = client.post(f"{API}/sync/pull", json={}, headers=headers)
    assert inicial.status_code == 200, inicial.text
    cuerpo = inicial.json()
    assert [item["id"] for item in cuerpo["consultations"]] == [primero["id"]]
    assert cuerpo["vaccines"] == [] and cuerpo["exams"] == []
    assert cuerpo["server_time"].endswith("Z")

    otro_animal = _animal(db_session, cliente.id, catalog_refs, "Otra mascota")
    segundo = client.post(
        f"{API}/animals/{otro_animal.id}/consultations",
        json={"consultation_type_id": tipo.id},
        headers=headers,
    ).json()

    solo_uno = client.post(
        f"{API}/sync/pull",
        json={"animal_id": otro_animal.id},
        headers=headers,
    )
    assert [item["id"] for item in solo_uno.json()["consultations"]] == [segundo["id"]]

    con_since = client.post(
        f"{API}/sync/pull",
        json={"since": cuerpo["server_time"]},
        headers=headers,
    )
    assert [item["id"] for item in con_since.json()["consultations"]] == [segundo["id"]]


def test_sync_push_aplica_conflictos_y_rechazos(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    tipo = datos.consulta

    operaciones = {
        "operations": [
            {
                "local_id": "loc-1",
                "entity": "consultation",
                "op": "create",
                "animal_id": animal.id,
                "server_id": None,
                "payload": {"consultation_type_id": tipo.id, "title": "Offline"},
            },
            {
                "local_id": "loc-2",
                "entity": "consultation",
                "op": "create",
                "animal_id": animal.id,
                "server_id": None,
                "payload": {"title": "Falta tipo"},
            },
            {
                "local_id": "loc-3",
                "entity": "vaccine",
                "op": "update",
                "animal_id": animal.id,
                "server_id": 99999,
                "payload": {"lot": "X"},
            },
        ],
    }
    respuesta = client.post(
        f"{API}/sync/push",
        json=operaciones,
        headers={**headers, "Idempotency-Key": "lote-clinico-1"},
    )
    assert respuesta.status_code == 200, respuesta.text
    resultados = respuesta.json()["results"]
    assert [item["local_id"] for item in resultados] == ["loc-1", "loc-2", "loc-3"]
    assert [item["status"] for item in resultados] == ["applied", "rejected", "rejected"]
    assert resultados[0]["server_id"] is not None
    assert resultados[1]["detail"]
    assert "no existe" in resultados[2]["detail"]

    consulta_id = resultados[0]["server_id"]
    detalle = client.post(f"{API}/sync/pull", json={}, headers=headers).json()["consultations"]
    version = next(item["updated_at"] for item in detalle if item["id"] == consulta_id)

    aplicada = client.post(
        f"{API}/sync/push",
        json={
            "operations": [
                {
                    "local_id": "loc-4",
                    "entity": "consultation",
                    "op": "update",
                    "animal_id": animal.id,
                    "server_id": consulta_id,
                    "payload": {"title": "Corregido", "updated_at": version},
                },
            ],
        },
        headers={**headers, "Idempotency-Key": "lote-clinico-2"},
    )
    assert aplicada.json()["results"][0]["status"] == "applied"
    db_session.expire_all()
    assert db_session.get(Consultation, consulta_id).title == "Corregido"

    conflictiva = client.post(
        f"{API}/sync/push",
        json={
            "operations": [
                {
                    "local_id": "loc-5",
                    "entity": "consultation",
                    "op": "update",
                    "animal_id": animal.id,
                    "server_id": consulta_id,
                    "payload": {"title": "Viejo", "updated_at": version},
                },
            ],
        },
        headers={**headers, "Idempotency-Key": "lote-clinico-3"},
    )
    conflicto = conflictiva.json()["results"][0]
    assert conflicto["status"] == "conflict"
    assert conflicto["server_id"] == consulta_id
    assert "updated_at" in conflicto["detail"]


def test_sync_push_reintento_idempotente(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    tipo = datos.consulta

    cuerpo = {
        "operations": [
            {
                "local_id": "retry-1",
                "entity": "consultation",
                "op": "create",
                "animal_id": animal.id,
                "server_id": None,
                "payload": {"consultation_type_id": tipo.id},
            },
        ],
    }
    encabezados = {**headers, "Idempotency-Key": "reintento-clinico"}
    sin_clave = client.post(f"{API}/sync/push", json=cuerpo, headers=headers)
    assert sin_clave.status_code == 422, sin_clave.text

    primera = client.post(f"{API}/sync/push", json=cuerpo, headers=encabezados)
    segunda = client.post(f"{API}/sync/push", json=cuerpo, headers=encabezados)

    assert primera.status_code == 200, primera.text
    assert segunda.status_code == 200
    assert primera.json() == segunda.json()
    total = db_session.scalar(select(func.count()).select_from(Consultation)) or 0
    assert total == 1

    distinto = client.post(
        f"{API}/sync/push",
        json={"operations": []},
        headers=encabezados,
    )
    assert distinto.status_code in (409, 422)


def test_sync_push_veterinario_rechaza_cita_ajena(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    vet_user: User,
    vet_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    cita_ajena = _cita(
        db_session,
        animal.id,
        horas=18,
        professional_id=admin_user.id,
    )
    cita_libre = _cita(db_session, animal.id, horas=20)

    vet_headers = auth_headers(vet_user.username, vet_password)
    respuesta = _push(
        client,
        vet_headers,
        "vet-cita-ajena",
        [
            _operacion(
                "ajena-1",
                "consultation",
                "create",
                animal.id,
                {
                    "consultation_type_id": datos.consulta.id,
                    "appointment_id": cita_ajena.id,
                },
            ),
            _operacion(
                "libre-1",
                "consultation",
                "create",
                animal.id,
                {
                    "consultation_type_id": datos.consulta.id,
                    "appointment_id": cita_libre.id,
                },
            ),
        ],
    )
    assert respuesta.status_code == 200, respuesta.text
    resultados = respuesta.json()["results"]
    assert [item["status"] for item in resultados] == ["rejected", "applied"]
    assert "no existe" in resultados[0]["detail"]

    db_session.expire_all()
    assert db_session.get(Appointment, cita_ajena.id).status == "pending"
    assert db_session.get(Appointment, cita_ajena.id).consultation_id is None
    assert db_session.get(Appointment, cita_libre.id).status == "attended"


def test_veterinario_no_enlaza_consulta_a_cita_ajena(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    vet_user: User,
    vet_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    cita_ajena = _cita(
        db_session,
        animal.id,
        horas=22,
        professional_id=admin_user.id,
    )
    cita_propia = _cita(
        db_session,
        animal.id,
        horas=24,
        professional_id=vet_user.id,
    )
    vet_headers = auth_headers(vet_user.username, vet_password)

    rechazo = client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={
            "consultation_type_id": datos.consulta.id,
            "appointment_id": cita_ajena.id,
        },
        headers=vet_headers,
    )
    assert rechazo.status_code == 422, rechazo.text
    assert "no existe" in rechazo.json()["detail"]

    db_session.expire_all()
    assert db_session.get(Appointment, cita_ajena.id).status == "pending"
    assert db_session.get(Appointment, cita_ajena.id).consultation_id is None

    propia = client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={
            "consultation_type_id": datos.consulta.id,
            "appointment_id": cita_propia.id,
        },
        headers=vet_headers,
    )
    assert propia.status_code == 201, propia.text
    db_session.expire_all()
    assert db_session.get(Appointment, cita_propia.id).status == "attended"


def test_sync_pull_filtra_colecciones_por_permiso(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={"consultation_type_id": datos.consulta.id},
        headers=headers,
    )
    client.post(
        f"{API}/animals/{animal.id}/vaccines",
        json={"vaccine_type_id": datos.vacuna.id},
        headers=headers,
    )
    client.post(
        f"{API}/animals/{animal.id}/exams",
        json={"exam_name_ids": datos.examenes, "exam_type": "collect"},
        headers=headers,
    )

    monkeypatch.setattr(
        sync,
        "has_permission",
        lambda _role, codename: codename == "services.view_consultation",
    )
    respuesta = client.post(f"{API}/sync/pull", json={}, headers=headers)
    assert respuesta.status_code == 200, respuesta.text
    cuerpo = respuesta.json()
    assert len(cuerpo["consultations"]) == 1
    assert cuerpo["vaccines"] == []
    assert cuerpo["exams"] == []

    monkeypatch.setattr(
        sync,
        "has_permission",
        lambda _role, codename: codename == "services.view_vaccine",
    )
    solo_vacunas = client.post(f"{API}/sync/pull", json={}, headers=headers)
    assert solo_vacunas.status_code == 200, solo_vacunas.text
    cuerpo_vacunas = solo_vacunas.json()
    assert cuerpo_vacunas["consultations"] == []
    assert len(cuerpo_vacunas["vaccines"]) == 1
    assert cuerpo_vacunas["exams"] == []


def test_permiso_insuficiente_en_rebanada_clinica(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    invitado_user: User,
    invitado_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    tipo = datos.consulta
    headers = auth_headers(invitado_user.username, invitado_password)

    respuesta = client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={"consultation_type_id": tipo.id},
        headers=headers,
    )
    assert respuesta.status_code == 403, respuesta.text

    timeline = client.get(f"{API}/animals/{animal.id}/timeline", headers=headers)
    assert timeline.status_code == 403, timeline.text

    vacio = client.post(f"{API}/sync/pull", json={}, headers=headers)
    assert vacio.status_code == 403, vacio.text


def test_sync_create_ignora_los_timestamps_del_cliente(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    tipo = datos.consulta
    version = "2026-01-05T10:00:00.000000Z"

    creada = client.post(
        f"{API}/sync/push",
        json={
            "operations": [
                {
                    "local_id": "offline-1",
                    "entity": "consultation",
                    "op": "create",
                    "animal_id": animal.id,
                    "server_id": None,
                    "payload": {
                        "consultation_type_id": tipo.id,
                        "date": "2026-01-05",
                        "updated_at": version,
                        "created_at": version,
                    },
                },
            ],
        },
        headers={**headers, "Idempotency-Key": "version-cliente"},
    )
    assert creada.status_code == 200, creada.text
    consulta_id = creada.json()["results"][0]["server_id"]

    db_session.expire_all()
    guardada = db_session.get(Consultation, consulta_id)
    assert guardada is not None
    # La fecha de negocio del cliente sí se respeta; los timestamps no.
    assert guardada.date == date(2026, 1, 5)
    umbral = datetime(2026, 1, 6)
    assert naive_utc(guardada.created_at) > umbral
    assert naive_utc(guardada.updated_at) > umbral
    version_servidor = _texto_iso(guardada.updated_at)

    actualizada = client.post(
        f"{API}/sync/push",
        json={
            "operations": [
                {
                    "local_id": "offline-2",
                    "entity": "consultation",
                    "op": "update",
                    "animal_id": animal.id,
                    "server_id": consulta_id,
                    "payload": {"title": "Editada offline", "updated_at": version_servidor},
                },
            ],
        },
        headers={**headers, "Idempotency-Key": "version-cliente-2"},
    )
    assert actualizada.json()["results"][0]["status"] == "applied"



def _operacion(
    local_id: str,
    entity: str,
    op: str,
    animal_id: int,
    payload: dict,
    server_id: int | None = None,
) -> dict:
    return {
        "local_id": local_id,
        "entity": entity,
        "op": op,
        "animal_id": animal_id,
        "server_id": server_id,
        "payload": payload,
    }


def _otra_especie(db: Session, catalog_refs: dict[str, int]) -> Specie:
    specie = db.scalar(select(Specie).where(Specie.id != catalog_refs["specie_id"]))
    if specie is not None:
        return specie
    specie = Specie(name="Equino")
    db.add(specie)
    db.commit()
    db.refresh(specie)
    return specie


def _push(client: TestClient, headers: dict[str, str], key: str, operations: list[dict]):
    return client.post(
        f"{API}/sync/push",
        json={"operations": operations},
        headers={**headers, "Idempotency-Key": key},
    )


def test_sync_update_recalcula_los_costos_del_catalogo(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    otro_tipo = _tipo_consulta(db_session, "275.50")
    otra_vacuna = _tipo_vacuna(db_session, "90.00")

    consulta = client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={"consultation_type_id": datos.consulta.id},
        headers=headers,
    ).json()
    vacuna = client.post(
        f"{API}/animals/{animal.id}/vaccines",
        json={"vaccine_type_id": datos.vacuna.id},
        headers=headers,
    ).json()
    examen = client.post(
        f"{API}/animals/{animal.id}/exams",
        json={"exam_name_ids": [datos.examenes[0]], "exam_type": "collect"},
        headers=headers,
    ).json()
    assert (consulta["service_cost"], vacuna["service_cost"]) == ("150.00", "50.00")
    assert examen["service_cost"] == "80.00"

    respuesta = _push(
        client,
        headers,
        "costos-catalogo",
        [
            _operacion(
                "costo-consulta",
                "consultation",
                "update",
                animal.id,
                {"consultation_type_id": otro_tipo.id, "service_cost": "0.00"},
                consulta["id"],
            ),
            _operacion(
                "costo-vacuna",
                "vaccine",
                "update",
                animal.id,
                {"vaccine_type_id": otra_vacuna.id, "service_cost": "0.00"},
                vacuna["id"],
            ),
            _operacion(
                "costo-examen",
                "exam",
                "update",
                animal.id,
                {
                    "exam_name_ids": datos.examenes,
                    "exam_type": "collect",
                    "service_cost": "0.00",
                },
                examen["id"],
            ),
        ],
    )
    assert respuesta.status_code == 200, respuesta.text
    assert [item["status"] for item in respuesta.json()["results"]] == ["applied"] * 3

    db_session.expire_all()
    assert db_session.get(Consultation, consulta["id"]).service_cost == Decimal("275.50")
    assert db_session.get(Vaccine, vacuna["id"]).service_cost == Decimal("90.00")
    # request → collect no puede quedar en 0.00: se recalcula desde el catálogo.
    assert db_session.get(Exam, examen["id"]).service_cost == Decimal("100.00")


def test_sync_update_rechaza_fk_inexistente_o_de_otro_animal(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    otro_animal = _animal(db_session, datos.cliente.id, catalog_refs, "Vecino")
    cita_ajena = _cita(db_session, otro_animal.id, horas=9)
    consulta_ajena = client.post(
        f"{API}/animals/{otro_animal.id}/consultations",
        json={"consultation_type_id": datos.consulta.id},
        headers=headers,
    ).json()
    consulta = client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={"consultation_type_id": datos.consulta.id},
        headers=headers,
    ).json()
    vacuna = client.post(
        f"{API}/animals/{animal.id}/vaccines",
        json={"vaccine_type_id": datos.vacuna.id},
        headers=headers,
    ).json()
    examen = client.post(
        f"{API}/animals/{animal.id}/exams",
        json={"exam_name_ids": [datos.examenes[0]], "exam_type": "collect"},
        headers=headers,
    ).json()

    respuesta = _push(
        client,
        headers,
        "fks-clinicas",
        [
            _operacion(
                "fk-tipo-consulta",
                "consultation",
                "update",
                animal.id,
                {"consultation_type_id": 999_999},
                consulta["id"],
            ),
            _operacion(
                "fk-cita-ajena",
                "consultation",
                "update",
                animal.id,
                {"appointment_id": cita_ajena.id},
                consulta["id"],
            ),
            _operacion(
                "fk-consulta-ajena-vacuna",
                "vaccine",
                "update",
                animal.id,
                {"vaccine_in_consultation_id": consulta_ajena["id"]},
                vacuna["id"],
            ),
            _operacion(
                "fk-consulta-ajena-examen",
                "exam",
                "update",
                animal.id,
                {"exam_in_consultation_id": consulta_ajena["id"]},
                examen["id"],
            ),
            _operacion(
                "fk-tipo-vacuna",
                "vaccine",
                "update",
                animal.id,
                {"vaccine_type_id": 999_999},
                vacuna["id"],
            ),
            _operacion(
                "fk-nombre-examen",
                "exam",
                "update",
                animal.id,
                {"exam_name_ids": [999_999]},
                examen["id"],
            ),
        ],
    )
    assert respuesta.status_code == 200, respuesta.text
    resultados = respuesta.json()["results"]
    assert [item["status"] for item in resultados] == ["rejected"] * 6
    detalles = [item["detail"] for item in resultados]
    assert "tipo de consulta" in detalles[0]
    assert "otro animal" in detalles[1]
    assert "otro animal" in detalles[2]
    assert "otro animal" in detalles[3]
    assert "tipo de vacuna" in detalles[4]
    assert "inexistentes" in detalles[5]

    db_session.expire_all()
    intacta = db_session.get(Consultation, consulta["id"])
    assert intacta.consultation_type_id == datos.consulta.id
    assert intacta.appointment_id is None
    assert db_session.get(Vaccine, vacuna["id"]).vaccine_type_id == datos.vacuna.id
    assert db_session.get(Exam, examen["id"]).exam_in_consultation_id is None


def test_sync_update_rechaza_fecha_nula(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    consulta = client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={"consultation_type_id": datos.consulta.id, "date": "2026-02-10"},
        headers=headers,
    ).json()
    vacuna = client.post(
        f"{API}/animals/{animal.id}/vaccines",
        json={"vaccine_type_id": datos.vacuna.id, "date": "2026-02-10"},
        headers=headers,
    ).json()
    examen = client.post(
        f"{API}/animals/{animal.id}/exams",
        json={"exam_name_ids": [datos.examenes[0]], "exam_type": "collect", "date": "2026-02-10"},
        headers=headers,
    ).json()

    respuesta = _push(
        client,
        headers,
        "fechas-nulas",
        [
            _operacion(
                "nula-consulta", "consultation", "update", animal.id, {"date": None}, consulta["id"]
            ),
            _operacion(
                "nula-vacuna", "vaccine", "update", animal.id, {"date": None}, vacuna["id"]
            ),
            _operacion("nula-examen", "exam", "update", animal.id, {"date": None}, examen["id"]),
        ],
    )
    assert respuesta.status_code == 200, respuesta.text
    resultados = respuesta.json()["results"]
    assert [item["status"] for item in resultados] == ["rejected"] * 3
    assert all("fecha" in item["detail"].lower() for item in resultados)

    db_session.expire_all()
    assert db_session.get(Consultation, consulta["id"]).date == date(2026, 2, 10)
    assert db_session.get(Vaccine, vacuna["id"]).date == date(2026, 2, 10)
    assert db_session.get(Exam, examen["id"]).date == date(2026, 2, 10)


def test_sync_push_es_atomico_ante_un_error_inesperado(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    datos = _entorno(db_session, catalog_refs)
    original = sync._crear
    llamadas = {"total": 0}

    def _crear_que_falla(db: Session, animal: Animal, op, user: User) -> object:
        llamadas["total"] += 1
        if llamadas["total"] == 2:
            raise RuntimeError("fallo inesperado a mitad del lote")
        return original(db, animal, op, user)

    monkeypatch.setattr(sync, "_crear", _crear_que_falla)
    operaciones = [
        _operacion(
            "atomico-1",
            "consultation",
            "create",
            datos.animal.id,
            {"consultation_type_id": datos.consulta.id},
        ),
        _operacion(
            "atomico-2",
            "consultation",
            "create",
            datos.animal.id,
            {"consultation_type_id": datos.consulta.id},
        ),
    ]
    with pytest.raises(RuntimeError):
        _push(client, headers, "lote-atomico", operaciones)

    monkeypatch.setattr(sync, "_crear", original)
    assert db_session.scalar(select(func.count()).select_from(Consultation)) == 0
    assert db_session.scalar(select(func.count()).select_from(IdempotencyKey)) == 0

    reintento = _push(client, headers, "lote-atomico", operaciones)
    assert reintento.status_code == 200, reintento.text
    assert [item["status"] for item in reintento.json()["results"]] == ["applied", "applied"]
    db_session.expire_all()
    assert db_session.scalar(select(func.count()).select_from(Consultation)) == 2


def test_sync_update_examen_refresca_updated_at_al_cambiar_nombres(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    examen = client.post(
        f"{API}/animals/{animal.id}/exams",
        json={"exam_name_ids": [datos.examenes[0]], "exam_type": "collect"},
        headers=headers,
    ).json()

    db_session.expire_all()
    antes = db_session.get(Exam, examen["id"]).updated_at

    respuesta = _push(
        client,
        headers,
        "nombres-examen",
        [
            _operacion(
                "cambio-nombres",
                "exam",
                "update",
                animal.id,
                {"exam_name_ids": [datos.examenes[1]]},
                examen["id"],
            ),
        ],
    )
    assert respuesta.json()["results"][0]["status"] == "applied"

    db_session.expire_all()
    guardado = db_session.get(Exam, examen["id"])
    assert [row.id for row in guardado.exam_names] == [datos.examenes[1]]
    assert guardado.service_cost == Decimal("20.00")
    assert guardado.updated_at != antes
    assert guardado.updated_at > antes


def test_sync_update_no_toca_los_nombres_de_un_examen_pagado(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    examen = client.post(
        f"{API}/animals/{animal.id}/exams",
        json={"exam_name_ids": datos.examenes, "exam_type": "request"},
        headers=headers,
    ).json()
    assert examen["paid"] is True

    bloqueado = _push(
        client,
        headers,
        "pagado-nombres",
        [
            _operacion(
                "pagado-1",
                "exam",
                "update",
                animal.id,
                {"exam_name_ids": [datos.examenes[0]]},
                examen["id"],
            ),
        ],
    )
    rechazo = bloqueado.json()["results"][0]
    assert rechazo["status"] == "rejected"
    assert "pagado" in rechazo["detail"]

    # Cambiar el tipo de un examen pagado también se rechaza: no puede mutar el costo.
    permitido = _push(
        client,
        headers,
        "pagado-tipo",
        [
            _operacion(
                "pagado-2",
                "exam",
                "update",
                animal.id,
                {"exam_type": "collect"},
                examen["id"],
            ),
        ],
    )
    rechazo_tipo = permitido.json()["results"][0]
    assert rechazo_tipo["status"] == "rejected"
    assert "pagado" in rechazo_tipo["detail"]
    db_session.expire_all()
    assert db_session.get(Exam, examen["id"]).exam_type == "request"
    assert db_session.get(Exam, examen["id"]).service_cost == Decimal("0.00")


def test_crear_consulta_con_cita_enlaza_y_marca_atendida(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    cita = _cita(db_session, animal.id, horas=2)

    respuesta = client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={"consultation_type_id": datos.consulta.id, "appointment_id": cita.id},
        headers=headers,
    )
    assert respuesta.status_code == 201, respuesta.text
    consulta = respuesta.json()
    assert consulta["appointment_id"] == cita.id

    db_session.expire_all()
    guardada = db_session.get(Appointment, cita.id)
    assert guardada.status == "attended"
    assert guardada.consultation_id == consulta["id"]

    repetida = client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={"consultation_type_id": datos.consulta.id, "appointment_id": cita.id},
        headers=headers,
    )
    assert repetida.status_code == 422, repetida.text
    assert "atendida" in repetida.json()["detail"]
    assert db_session.scalar(select(func.count()).select_from(Consultation)) == 1


def test_crear_consulta_rechaza_citas_cerradas(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    cancelada = _cita(db_session, animal.id, horas=4, status="cancelled")
    ausente = _cita(db_session, animal.id, horas=6, status="no_show")

    for cita in (cancelada, ausente):
        respuesta = client.post(
            f"{API}/animals/{animal.id}/consultations",
            json={"consultation_type_id": datos.consulta.id, "appointment_id": cita.id},
            headers=headers,
        )
        assert respuesta.status_code == 422, respuesta.text
        assert cita.status in respuesta.json()["detail"]

    db_session.expire_all()
    assert db_session.get(Appointment, cancelada.id).consultation_id is None
    assert db_session.get(Appointment, ausente.id).consultation_id is None
    assert db_session.scalar(select(func.count()).select_from(Consultation)) == 0


def test_sync_create_con_cita_enlaza_atomicamente(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    cita = _cita(db_session, animal.id, horas=8)

    respuesta = _push(
        client,
        headers,
        "cita-sync",
        [
            _operacion(
                "cita-1",
                "consultation",
                "create",
                animal.id,
                {"consultation_type_id": datos.consulta.id, "appointment_id": cita.id},
            ),
        ],
    )
    assert respuesta.status_code == 200, respuesta.text
    resultado = respuesta.json()["results"][0]
    assert resultado["status"] == "applied"

    db_session.expire_all()
    guardada = db_session.get(Appointment, cita.id)
    assert guardada.status == "attended"
    assert guardada.consultation_id == resultado["server_id"]


def test_una_sola_consulta_por_cita_es_una_restriccion_de_esquema(
    db_session: Session,
    catalog_refs: dict[str, int],
) -> None:
    indices = {indice.name: indice for indice in Consultation.__table__.indexes}
    assert indices["ux_consultations_appointment_id"].unique is True

    cliente = _cliente(db_session)
    animal = _animal(db_session, cliente.id, catalog_refs)
    tipo = _tipo_consulta(db_session)
    cita = _cita(db_session, animal.id, horas=12)

    db_session.add(
        Consultation(
            animal_id=animal.id,
            date=date(2026, 3, 1),
            service_cost=tipo.price,
            consultation_type_id=tipo.id,
            appointment_id=cita.id,
        ),
    )
    db_session.commit()

    db_session.add(
        Consultation(
            animal_id=animal.id,
            date=date(2026, 3, 2),
            service_cost=tipo.price,
            consultation_type_id=tipo.id,
            appointment_id=cita.id,
        ),
    )
    with pytest.raises(IntegrityError):
        db_session.commit()
    db_session.rollback()


def test_sync_update_exige_permiso_change(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    consulta = client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={"consultation_type_id": datos.consulta.id},
        headers=headers,
    ).json()

    # Un rol con add_* pero sin change_*: el update debe rechazarse.
    monkeypatch.setattr(
        sync,
        "has_permission",
        lambda _role, codename: codename.startswith("services.add_"),
    )
    update = _push(
        client,
        headers,
        "permiso-update",
        [
            _operacion(
                "permiso-1",
                "consultation",
                "update",
                animal.id,
                {"title": "Sin permiso"},
                consulta["id"],
            ),
        ],
    )
    rechazo = update.json()["results"][0]
    assert rechazo["status"] == "rejected"
    assert "services.change_consultation" in rechazo["detail"]

    create = _push(
        client,
        headers,
        "permiso-create",
        [
            _operacion(
                "permiso-2",
                "consultation",
                "create",
                animal.id,
                {"consultation_type_id": datos.consulta.id},
            ),
        ],
    )
    assert create.json()["results"][0]["status"] == "applied"


@pytest.mark.parametrize("clave", ["", "   "])
def test_sync_push_rechaza_idempotency_key_vacia(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
    clave: str,
) -> None:
    datos = _entorno(db_session, catalog_refs)
    respuesta = client.post(
        f"{API}/sync/push",
        json={
            "operations": [
                _operacion(
                    "clave-vacia",
                    "consultation",
                    "create",
                    datos.animal.id,
                    {"consultation_type_id": datos.consulta.id},
                ),
            ],
        },
        headers={**headers, "Idempotency-Key": clave},
    )
    assert respuesta.status_code == 422, respuesta.text
    assert "Idempotency-Key" in respuesta.json()["detail"]
    assert db_session.scalar(select(func.count()).select_from(Consultation)) == 0


def test_sync_pull_pagina_con_cursor_estable(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    creadas = [
        client.post(
            f"{API}/animals/{animal.id}/consultations",
            json={"consultation_type_id": datos.consulta.id, "title": f"Visita {indice}"},
            headers=headers,
        ).json()
        for indice in range(3)
    ]
    ids = sorted(item["id"] for item in creadas)

    primera = client.post(f"{API}/sync/pull", json={"limit": 2}, headers=headers)
    assert primera.status_code == 200, primera.text
    cuerpo_uno = primera.json()
    assert len(cuerpo_uno["consultations"]) == 2
    assert cuerpo_uno["next_cursor"]

    segunda = client.post(
        f"{API}/sync/pull",
        json={"limit": 2, "cursor": cuerpo_uno["next_cursor"]},
        headers=headers,
    )
    assert segunda.status_code == 200, segunda.text
    cuerpo_dos = segunda.json()
    assert len(cuerpo_dos["consultations"]) == 1
    assert cuerpo_dos["next_cursor"] is None

    vistos = [item["id"] for item in cuerpo_uno["consultations"] + cuerpo_dos["consultations"]]
    assert sorted(vistos) == ids

    # El contrato viejo sigue igual: sin limit llega todo y no hay cursor.
    completo = client.post(f"{API}/sync/pull", json={}, headers=headers).json()
    assert sorted(item["id"] for item in completo["consultations"]) == ids
    assert completo["next_cursor"] is None

    # server_time es anterior a lo que se cree después: el delta lo recupera.
    posterior = client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={"consultation_type_id": datos.consulta.id, "title": "Posterior al pull"},
        headers=headers,
    ).json()
    delta = client.post(
        f"{API}/sync/pull",
        json={"since": completo["server_time"]},
        headers=headers,
    ).json()
    assert [item["id"] for item in delta["consultations"]] == [posterior["id"]]

    invalido = client.post(f"{API}/sync/pull", json={"cursor": "%%%"}, headers=headers)
    assert invalido.status_code == 422, invalido.text


def test_build_vaccine_valida_especie_y_refuerzo(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    felino = _otra_especie(db_session, catalog_refs)
    vacuna_felina = _tipo_vacuna(db_session, "60.00", "1y", vaccine_for_id=felino.id)
    respuesta = client.post(
        f"{API}/animals/{animal.id}/vaccines",
        json={"vaccine_type_id": vacuna_felina.id},
        headers=headers,
    )
    assert respuesta.status_code == 422, respuesta.text
    assert "especie" in respuesta.json()["detail"]

    propia = _tipo_vacuna(db_session, "60.00", "1y", vaccine_for_id=catalog_refs["specie_id"])
    aceptada = client.post(
        f"{API}/animals/{animal.id}/vaccines",
        json={"vaccine_type_id": propia.id},
        headers=headers,
    )
    assert aceptada.status_code == 201, aceptada.text

    personalizada = _tipo_vacuna(db_session, "30.00", "custom")
    atrasada = client.post(
        f"{API}/animals/{animal.id}/vaccines",
        json={
            "vaccine_type_id": personalizada.id,
            "date": "2026-03-10",
            "booster": "2026-03-09",
        },
        headers=headers,
    )
    assert atrasada.status_code == 422, atrasada.text
    assert "refuerzo" in atrasada.json()["detail"]

    valida = client.post(
        f"{API}/animals/{animal.id}/vaccines",
        json={
            "vaccine_type_id": personalizada.id,
            "date": "2026-03-10",
            "booster": "2026-09-10",
        },
        headers=headers,
    )
    assert valida.status_code == 201, valida.text
    assert valida.json()["booster"] == "2026-09-10"


def test_sync_update_vacuna_rechaza_especie_ajena(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    vacuna = client.post(
        f"{API}/animals/{animal.id}/vaccines",
        json={"vaccine_type_id": datos.vacuna.id},
        headers=headers,
    ).json()

    felino = _otra_especie(db_session, catalog_refs)
    vacuna_felina = _tipo_vacuna(db_session, "70.00", "1y", vaccine_for_id=felino.id)

    respuesta = _push(
        client,
        headers,
        "vacuna-especie",
        [
            _operacion(
                "especie-1",
                "vaccine",
                "update",
                animal.id,
                {"vaccine_type_id": vacuna_felina.id},
                vacuna["id"],
            ),
        ],
    )
    rechazo = respuesta.json()["results"][0]
    assert rechazo["status"] == "rejected"
    assert "especie" in rechazo["detail"]
    db_session.expire_all()
    assert db_session.get(Vaccine, vacuna["id"]).vaccine_type_id == datos.vacuna.id


def _pull_completo(
    client: TestClient,
    headers: dict[str, str],
    *,
    limit: int,
) -> dict[str, list[int]]:
    vistos: dict[str, list[int]] = {"consultations": [], "vaccines": [], "exams": []}
    cursor: str | None = None
    paginas = 0
    while True:
        body: dict[str, object] = {"limit": limit}
        if cursor is not None:
            body["cursor"] = cursor
        respuesta = client.post(f"{API}/sync/pull", json=body, headers=headers)
        assert respuesta.status_code == 200, respuesta.text
        data = respuesta.json()
        for clave in vistos:
            vistos[clave].extend(item["id"] for item in data[clave])
        cursor = data["next_cursor"]
        paginas += 1
        assert paginas <= 20, "cursor no termina"
        if cursor is None:
            break
    return vistos


def test_sync_pull_cursor_con_dos_consultas_y_tres_vacunas(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    consultas = [
        client.post(
            f"{API}/animals/{animal.id}/consultations",
            json={"consultation_type_id": datos.consulta.id, "title": f"Visita {indice}"},
            headers=headers,
        ).json()
        for indice in range(2)
    ]
    vacunas = [
        client.post(
            f"{API}/animals/{animal.id}/vaccines",
            json={"vaccine_type_id": datos.vacuna.id, "lot": f"L-{indice}"},
            headers=headers,
        ).json()
        for indice in range(3)
    ]

    vistos = _pull_completo(client, headers, limit=1)
    assert len(vistos["consultations"]) == len(set(vistos["consultations"]))
    assert len(vistos["vaccines"]) == len(set(vistos["vaccines"]))
    assert sorted(vistos["consultations"]) == sorted(item["id"] for item in consultas)
    assert sorted(vistos["vaccines"]) == sorted(item["id"] for item in vacunas)
    assert vistos["exams"] == []


def test_sync_pull_cursor_preserva_marca_mientras_otra_coleccion_sigue(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    consultas = [
        client.post(
            f"{API}/animals/{animal.id}/consultations",
            json={"consultation_type_id": datos.consulta.id, "title": f"Visita {indice}"},
            headers=headers,
        ).json()
        for indice in range(2)
    ]
    vacunas = [
        client.post(
            f"{API}/animals/{animal.id}/vaccines",
            json={"vaccine_type_id": datos.vacuna.id, "lot": f"L-{indice}"},
            headers=headers,
        ).json()
        for indice in range(4)
    ]

    vistos = _pull_completo(client, headers, limit=1)
    assert len(vistos["consultations"]) == len(set(vistos["consultations"]))
    assert len(vistos["vaccines"]) == len(set(vistos["vaccines"]))
    assert sorted(vistos["consultations"]) == sorted(item["id"] for item in consultas)
    assert sorted(vistos["vaccines"]) == sorted(item["id"] for item in vacunas)


def test_sync_pull_toma_server_time_despues_de_las_consultas(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    _entorno(db_session, catalog_refs)
    base = datetime.now(UTC)
    pasos = {"n": 0}
    original = sync._filas_paginadas

    def _paginadas(*args, **kwargs):
        pasos["n"] += 1
        return original(*args, **kwargs)

    class _Reloj:
        @staticmethod
        def now(tz=None):
            return base + timedelta(seconds=pasos["n"])

    monkeypatch.setattr(sync, "_filas_paginadas", _paginadas)
    monkeypatch.setattr(sync, "datetime", _Reloj)

    respuesta = client.post(f"{API}/sync/pull", json={}, headers=headers)
    assert respuesta.status_code == 200, respuesta.text
    marca = datetime.fromisoformat(respuesta.json()["server_time"].replace("Z", "+00:00"))
    assert marca >= base + timedelta(seconds=3)


def test_sync_push_protege_costos_de_servicios_cobrados(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    otro_tipo = _tipo_consulta(db_session, "275.50")
    otra_vacuna = _tipo_vacuna(db_session, "90.00")

    consulta = client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={"consultation_type_id": datos.consulta.id},
        headers=headers,
    ).json()
    vacuna = client.post(
        f"{API}/animals/{animal.id}/vaccines",
        json={"vaccine_type_id": datos.vacuna.id},
        headers=headers,
    ).json()
    examen = client.post(
        f"{API}/animals/{animal.id}/exams",
        json={"exam_name_ids": datos.examenes, "exam_type": "collect"},
        headers=headers,
    ).json()

    parcial = PaymentRegister(
        installment=2,
        total=Decimal("150.00"),
        installment_value=Decimal("75.00"),
    )
    metodo = PaymentMethod(name="Efectivo")
    db_session.add_all([parcial, metodo])
    db_session.flush()
    pagado = PaymentRegister(
        installment=1,
        total=Decimal("100.00"),
        installment_value=Decimal("100.00"),
    )
    db_session.add(pagado)
    db_session.flush()
    db_session.add(
        Payment(
            payment_register_id=pagado.id,
            payment_method_id=metodo.id,
            date=date.today(),
        ),
    )
    serie = InvoiceSerie(
        timbrado="12345678",
        serie="001-001",
        name="Principal",
        start_number=1,
        current_number=1,
        valid_from=date.today() - timedelta(days=30),
        valid_until=date.today() + timedelta(days=30),
        active=True,
    )
    db_session.add(serie)
    db_session.flush()
    factura = Invoice(
        serie_id=serie.id,
        number="001-001-0000001",
        date=date.today(),
        total_amount=Decimal("50.00"),
    )
    db_session.add(factura)
    db_session.flush()
    db_session.get(Consultation, consulta["id"]).payment_id = parcial.id
    db_session.get(Vaccine, vacuna["id"]).invoice_id = factura.id
    db_session.get(Exam, examen["id"]).payment_id = pagado.id
    db_session.commit()

    bloqueados = _push(
        client,
        headers,
        "servicios-cobrados",
        [
            _operacion(
                "cobrada-consulta",
                "consultation",
                "update",
                animal.id,
                {"consultation_type_id": otro_tipo.id, "service_cost": "0.00"},
                consulta["id"],
            ),
            _operacion(
                "cobrada-vacuna",
                "vaccine",
                "update",
                animal.id,
                {"vaccine_type_id": otra_vacuna.id, "service_cost": "0.00"},
                vacuna["id"],
            ),
            _operacion(
                "cobrado-examen-tipo",
                "exam",
                "update",
                animal.id,
                {"exam_type": "request"},
                examen["id"],
            ),
            _operacion(
                "cobrado-examen-nombres",
                "exam",
                "update",
                animal.id,
                {"exam_name_ids": [datos.examenes[0]]},
                examen["id"],
            ),
        ],
    )
    assert bloqueados.status_code == 200, bloqueados.text
    results = bloqueados.json()["results"]
    assert [item["status"] for item in results] == ["rejected"] * 4
    assert all("pagado o cobrado" in item["detail"] for item in results)

    db_session.expire_all()
    assert db_session.get(Consultation, consulta["id"]).service_cost == Decimal("150.00")
    assert db_session.get(Vaccine, vacuna["id"]).service_cost == Decimal("50.00")
    assert db_session.get(Exam, examen["id"]).service_cost == Decimal("100.00")

    db_session.get(ConsultationType, datos.consulta.id).price = Decimal("999.00")
    db_session.get(VaccineType, datos.vacuna.id).price = Decimal("888.00")
    db_session.get(ExamName, datos.examenes[0]).price = Decimal("777.00")
    db_session.commit()

    solo_notas = _push(
        client,
        headers,
        "servicios-cobrados-notas",
        [
            _operacion(
                "nota-consulta",
                "consultation",
                "update",
                animal.id,
                {"title": "Seguimiento"},
                consulta["id"],
            ),
            _operacion(
                "nota-vacuna",
                "vaccine",
                "update",
                animal.id,
                {"note": "Seguimiento"},
                vacuna["id"],
            ),
            _operacion(
                "nota-examen",
                "exam",
                "update",
                animal.id,
                {"note": "Seguimiento"},
                examen["id"],
            ),
        ],
    )
    assert solo_notas.status_code == 200, solo_notas.text
    assert [item["status"] for item in solo_notas.json()["results"]] == ["applied"] * 3

    db_session.expire_all()
    assert db_session.get(Consultation, consulta["id"]).service_cost == Decimal("150.00")
    assert db_session.get(Vaccine, vacuna["id"]).service_cost == Decimal("50.00")
    assert db_session.get(Exam, examen["id"]).service_cost == Decimal("100.00")


def test_sync_push_paid_por_costo_cero_tambien_bloquea_tipo(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    tipo_gratis = _tipo_consulta(db_session, "0.00")
    vacuna_gratis = _tipo_vacuna(db_session, "0.00")
    consulta = client.post(
        f"{API}/animals/{animal.id}/consultations",
        json={"consultation_type_id": tipo_gratis.id},
        headers=headers,
    ).json()
    vacuna = client.post(
        f"{API}/animals/{animal.id}/vaccines",
        json={"vaccine_type_id": vacuna_gratis.id},
        headers=headers,
    ).json()
    assert consulta["paid"] is True
    assert vacuna["paid"] is True

    respuesta = _push(
        client,
        headers,
        "paid-costo-cero",
        [
            _operacion(
                "paid-consulta",
                "consultation",
                "update",
                animal.id,
                {"consultation_type_id": datos.consulta.id},
                consulta["id"],
            ),
            _operacion(
                "paid-vacuna",
                "vaccine",
                "update",
                animal.id,
                {"vaccine_type_id": datos.vacuna.id},
                vacuna["id"],
            ),
        ],
    )
    assert respuesta.status_code == 200, respuesta.text
    assert [item["status"] for item in respuesta.json()["results"]] == ["rejected"] * 2
    db_session.expire_all()
    assert db_session.get(Consultation, consulta["id"]).service_cost == Decimal("0.00")
    assert db_session.get(Vaccine, vacuna["id"]).service_cost == Decimal("0.00")


@pytest.mark.parametrize("clave", ["", "   "])
def test_endpoints_rechazan_idempotency_key_vacia(
    client: TestClient,
    headers: dict[str, str],
    clave: str,
) -> None:
    casos = [
        ("post", "/clients", {"name": "Nuevo"}),
        ("patch", "/clients/999", {}),
        (
            "post",
            "/animals",
            {
                "owner_id": 1,
                "specie_id": 1,
                "breed_id": 1,
                "color_id": 1,
                "name": "Nuevo",
            },
        ),
        ("patch", "/animals/999", {}),
        (
            "post",
            "/appointments",
            {
                "animal_id": 1,
                "start_at": "2030-01-01T10:00:00Z",
                "end_at": "2030-01-01T10:30:00Z",
            },
        ),
        ("patch", "/appointments/999", {}),
        ("post", "/appointments/999/transition", {"status": "confirmed"}),
        ("post", "/appointments/999/attend", {"consultation_type_id": 1}),
        ("post", "/animals/999/consultations", {"consultation_type_id": 1}),
        ("post", "/animals/999/vaccines", {"vaccine_type_id": 1}),
        ("post", "/animals/999/exams", {"exam_name_ids": [1], "exam_type": "collect"}),
    ]
    for metodo, ruta, payload in casos:
        respuesta = client.request(
            metodo,
            f"{API}{ruta}",
            json=payload,
            headers={**headers, "Idempotency-Key": clave},
        )
        assert respuesta.status_code == 422, (metodo, ruta, respuesta.text)
        assert "Idempotency-Key" in respuesta.text


def test_endpoints_guardan_idempotencia_en_la_misma_transaccion(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    datos = _entorno(db_session, catalog_refs)
    animal = datos.animal
    cita_update = _cita(db_session, animal.id, horas=6)
    cita_transition = _cita(db_session, animal.id, horas=8)
    cita_attend = _cita(db_session, animal.id, horas=10)
    inicio = (datetime.now(UTC) + timedelta(hours=12)).replace(
        minute=0,
        second=0,
        microsecond=0,
    )
    start = inicio.isoformat()
    end = (inicio + timedelta(minutes=30)).isoformat()

    llamadas: list[object] = []
    real = idempotency.remember

    def _spy(*args, **kwargs):
        llamadas.append(kwargs.get("commit"))
        return real(*args, **kwargs)

    monkeypatch.setattr(idempotency, "remember", _spy)
    peticiones = [
        (
            "post",
            "/clients",
            {"name": "Cliente spy", "cedula": "7777777"},
            201,
        ),
        ("patch", f"/clients/{datos.cliente.id}", {"note": "spy"}, 200),
        (
            "post",
            "/animals",
            {
                "owner_id": datos.cliente.id,
                "specie_id": catalog_refs["specie_id"],
                "breed_id": catalog_refs["breed_id"],
                "color_id": catalog_refs["color_id"],
                "name": "Animal spy",
            },
            201,
        ),
        ("patch", f"/animals/{animal.id}", {"note": "spy"}, 200),
        (
            "post",
            "/appointments",
            {
                "animal_id": animal.id,
                "start_at": start,
                "end_at": end,
            },
            201,
        ),
        ("patch", f"/appointments/{cita_update.id}", {"notes": "spy"}, 200),
        (
            "post",
            f"/appointments/{cita_transition.id}/transition",
            {"status": "confirmed"},
            200,
        ),
        (
            "post",
            f"/appointments/{cita_attend.id}/attend",
            {"consultation_type_id": datos.consulta.id},
            200,
        ),
        (
            "post",
            f"/animals/{animal.id}/consultations",
            {"consultation_type_id": datos.consulta.id},
            201,
        ),
        (
            "post",
            f"/animals/{animal.id}/vaccines",
            {"vaccine_type_id": datos.vacuna.id},
            201,
        ),
        (
            "post",
            f"/animals/{animal.id}/exams",
            {"exam_name_ids": datos.examenes, "exam_type": "collect"},
            201,
        ),
    ]
    for indice, (metodo, ruta, payload, esperado) in enumerate(peticiones):
        respuesta = client.request(
            metodo,
            f"{API}{ruta}",
            json=payload,
            headers={**headers, "Idempotency-Key": f"transaccion-{indice}"},
        )
        assert respuesta.status_code == esperado, (ruta, respuesta.text)
    assert len(llamadas) == len(peticiones)
    assert all(commit is False for commit in llamadas)


def test_entidad_se_revierte_si_falla_el_registro_de_la_clave(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    datos = _entorno(db_session, catalog_refs)

    def _falla(*args, **kwargs):
        raise RuntimeError("falla simulada de idempotencia")

    monkeypatch.setattr(idempotency, "remember", _falla)
    with pytest.raises(RuntimeError):
        client.post(
            f"{API}/clients",
            json={"name": "Cliente atomico", "cedula": "8888888"},
            headers={**headers, "Idempotency-Key": "atomico-cli"},
        )
    assert db_session.scalar(select(func.count()).select_from(Client)) == 1

    with pytest.raises(RuntimeError):
        client.patch(
            f"{API}/clients/{datos.cliente.id}",
            json={"note": "no debe persistir"},
            headers={**headers, "Idempotency-Key": "atomico-cli-patch"},
        )
    db_session.expire_all()
    assert db_session.get(Client, datos.cliente.id).note == ""

    with pytest.raises(RuntimeError):
        client.post(
            f"{API}/animals/{datos.animal.id}/consultations",
            json={"consultation_type_id": datos.consulta.id},
            headers={**headers, "Idempotency-Key": "atomico-consulta"},
        )
    assert db_session.scalar(select(func.count()).select_from(Consultation)) == 0


def test_sync_push_colision_de_clave_en_commit_hace_replay(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
    replay_ciego: Callable[[int], None],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    operaciones = [
        _operacion(
            "carrera-1",
            "consultation",
            "create",
            datos.animal.id,
            {"consultation_type_id": datos.consulta.id},
        ),
    ]
    clave = "lote-carrera-1"
    primera = _push(client, headers, clave, operaciones)
    assert primera.status_code == 200, primera.text

    replay_ciego(1)
    segunda = _push(client, headers, clave, operaciones)

    assert segunda.status_code == 200, segunda.text
    assert segunda.json() == primera.json()
    assert db_session.scalar(select(func.count()).select_from(Consultation)) == 1
    assert db_session.scalar(select(func.count()).select_from(IdempotencyKey)) == 1


def test_consulta_colision_de_clave_en_commit_hace_replay(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    headers: dict[str, str],
    replay_ciego: Callable[[int], None],
) -> None:
    datos = _entorno(db_session, catalog_refs)
    payload = {"consultation_type_id": datos.consulta.id}
    encabezados = {**headers, "Idempotency-Key": "consulta-carrera-1"}
    primera = client.post(
        f"{API}/animals/{datos.animal.id}/consultations",
        json=payload,
        headers=encabezados,
    )
    assert primera.status_code == 201, primera.text

    replay_ciego(1)
    segunda = client.post(
        f"{API}/animals/{datos.animal.id}/consultations",
        json=payload,
        headers=encabezados,
    )

    assert segunda.status_code == 201, segunda.text
    assert segunda.json() == primera.json()
    assert db_session.scalar(select(func.count()).select_from(Consultation)) == 1
    assert db_session.scalar(select(func.count()).select_from(IdempotencyKey)) == 1
