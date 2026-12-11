"""Tests del comando `python -m app.cli.send_reminders` (#17, bloque 14)."""

import io
import json
import subprocess
import sys
from datetime import UTC, date, datetime, timedelta
from decimal import Decimal
from pathlib import Path
from zoneinfo import ZoneInfo

import pytest
from sqlalchemy import func, select
from sqlalchemy.orm import Session

from app.cli import send_reminders
from app.core.config import get_settings
from app.models.animal import Animal
from app.models.client import Client
from app.models.payment import Payment, PaymentMethod, PaymentRegister
from app.models.service import (
    Consultation,
    ConsultationType,
    ReminderLog,
    Vaccine,
    VaccineType,
)

SERVER_DIR = Path(__file__).resolve().parents[1]


def _hoy() -> date:
    return datetime.now(ZoneInfo(get_settings().timezone)).date()


def _cliente(db: Session, nombre: str, *, email: str | None, cellphone: str = "") -> Client:
    cliente = Client(name=nombre, cedula="", email=email, cellphone=cellphone)
    db.add(cliente)
    db.commit()
    db.refresh(cliente)
    return cliente


def _animal(db: Session, owner_id: int, catalog_refs: dict[str, int], nombre: str) -> Animal:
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


def _tipo_vacuna(db: Session) -> VaccineType:
    tipo = db.scalar(select(VaccineType).where(VaccineType.name == "Antirrábica"))
    if tipo is None:
        tipo = VaccineType(name="Antirrábica", price=Decimal("150.00"))
        db.add(tipo)
        db.commit()
        db.refresh(tipo)
    return tipo


def _tipo_consulta(db: Session) -> ConsultationType:
    tipo = db.scalar(select(ConsultationType))
    if tipo is None:
        tipo = ConsultationType(name="Consulta general", price=Decimal("100.00"))
        db.add(tipo)
        db.commit()
        db.refresh(tipo)
    return tipo


def _vacuna(db: Session, animal_id: int, *, booster: date, costo: str = "0") -> Vaccine:
    vacuna = Vaccine(
        animal_id=animal_id,
        date=booster - timedelta(days=365),
        # why: costo 0 = cobrada, así el refuerzo se prueba por `booster` y no
        # aparece también como impago — #17
        service_cost=Decimal(costo),
        vaccine_type_id=_tipo_vacuna(db).id,
        booster=booster,
        booster_frequency="1y",
    )
    db.add(vacuna)
    db.commit()
    db.refresh(vacuna)
    return vacuna


def _consulta(db: Session, animal_id: int, *, dia: date, costo: str = "100.00") -> Consultation:
    consulta = Consultation(
        animal_id=animal_id,
        date=dia,
        service_cost=Decimal(costo),
        consultation_type_id=_tipo_consulta(db).id,
    )
    db.add(consulta)
    db.commit()
    db.refresh(consulta)
    return consulta


def _cobro(db: Session, consulta: Consultation, *, cuotas: int, pagadas: int) -> None:
    """Asocia un cobro en cuotas a la consulta; `pagadas` filas de Payment."""
    metodo = PaymentMethod(name="Efectivo")
    db.add(metodo)
    db.flush()
    cobro = PaymentRegister(
        installment=cuotas,
        total=Decimal("100.00"),
        installment_value=Decimal("100.00") / cuotas,
    )
    db.add(cobro)
    db.flush()
    consulta.payment_id = cobro.id
    for _ in range(pagadas):
        db.add(
            Payment(
                payment_register_id=cobro.id,
                payment_method_id=metodo.id,
                date=_hoy(),
            )
        )
    db.commit()


def _lineas(out: io.StringIO) -> list[dict]:
    return [json.loads(linea) for linea in out.getvalue().splitlines() if linea.strip()]


def _correr(db: Session, **kwargs) -> tuple[list[dict], dict]:
    out = io.StringIO()
    resumen = send_reminders.run(db, out=out, **kwargs)
    return _lineas(out), resumen


def _logs(db: Session) -> int:
    return db.scalar(select(func.count()).select_from(ReminderLog)) or 0


def test_ventanas_de_refuerzo_son_inclusivas(
    db_session: Session, catalog_refs: dict[str, int]
) -> None:
    hoy = _hoy()
    dueno = _cliente(db_session, "Ana Refuerzos", email="ana@example.com")
    animal = _animal(db_session, dueno.id, catalog_refs, "Bidu")
    _vacuna(db_session, animal.id, booster=hoy)
    _vacuna(db_session, animal.id, booster=hoy + timedelta(days=7))
    _vacuna(db_session, animal.id, booster=hoy + timedelta(days=8))
    _vacuna(db_session, animal.id, booster=hoy - timedelta(days=30))

    por_defecto, resumen = _correr(db_session, hoy=hoy, dry_run=True)
    con_ventana, resumen_ventana = _correr(
        db_session, hoy=hoy, dry_run=True, booster_days=7
    )

    assert resumen["boosters"] == 2  # hoy y el vencido
    assert resumen_ventana["boosters"] == 3  # + hoy + 7, nunca hoy + 8
    assert {linea["target_date"] for linea in por_defecto} == {
        hoy.isoformat(),
        (hoy - timedelta(days=30)).isoformat(),
    }
    assert len(con_ventana) == 3


def test_ventanas_de_impago_son_inclusivas(
    db_session: Session, catalog_refs: dict[str, int]
) -> None:
    hoy = _hoy()
    dueno = _cliente(db_session, "Beto Impagos", email="beto@example.com")
    animal = _animal(db_session, dueno.id, catalog_refs, "Toby")
    _consulta(db_session, animal.id, dia=hoy - timedelta(days=30))
    _consulta(db_session, animal.id, dia=hoy - timedelta(days=29))
    _consulta(db_session, animal.id, dia=hoy - timedelta(days=90))

    lineas, resumen = _correr(db_session, hoy=hoy, dry_run=True)
    ajustado, _ = _correr(db_session, hoy=hoy, dry_run=True, unpaid_days=29)

    assert resumen["unpaid"] == 2  # exactamente 30 días de atraso entra
    assert len(ajustado) == 3
    assert {linea["target_date"] for linea in lineas} == {
        (hoy - timedelta(days=30)).isoformat(),
        (hoy - timedelta(days=90)).isoformat(),
    }


def test_impago_usa_unpaid_qs_y_no_el_costo_a_secas(
    db_session: Session, catalog_refs: dict[str, int]
) -> None:
    """Un servicio con cobro completo o costo 0 no es impago; uno a medias sí."""
    hoy = _hoy()
    dueno = _cliente(db_session, "Carla Cobros", email="carla@example.com")
    animal = _animal(db_session, dueno.id, catalog_refs, "Luna")
    pagada = _consulta(db_session, animal.id, dia=hoy - timedelta(days=60))
    _cobro(db_session, pagada, cuotas=1, pagadas=1)
    a_medias = _consulta(db_session, animal.id, dia=hoy - timedelta(days=60))
    _cobro(db_session, a_medias, cuotas=2, pagadas=1)
    _consulta(db_session, animal.id, dia=hoy - timedelta(days=60), costo="0")

    lineas, resumen = _correr(db_session, hoy=hoy, dry_run=True)

    assert resumen["unpaid"] == 1
    assert [linea["subject_id"] for linea in lineas] == [a_medias.id]


def test_segunda_corrida_no_emite_nada(
    db_session: Session, catalog_refs: dict[str, int]
) -> None:
    hoy = _hoy()
    dueno = _cliente(db_session, "Diego Dedupe", email="diego@example.com")
    animal = _animal(db_session, dueno.id, catalog_refs, "Michi")
    _vacuna(db_session, animal.id, booster=hoy)
    _consulta(db_session, animal.id, dia=hoy - timedelta(days=45))

    primera, resumen_1 = _correr(db_session, hoy=hoy)
    segunda, resumen_2 = _correr(db_session, hoy=hoy)

    assert len(primera) == 2
    assert resumen_1["boosters"] == 1 and resumen_1["unpaid"] == 1
    assert segunda == []
    assert resumen_2["events"] == 0
    assert resumen_2["already_logged"] == 2
    assert _logs(db_session) == 2


def test_un_evento_registrado_no_vuelve_a_emitirse_aunque_la_ventana_siga_abierta(
    db_session: Session, catalog_refs: dict[str, int]
) -> None:
    hoy = _hoy()
    dueno = _cliente(db_session, "Elena Ventana", email="elena@example.com")
    animal = _animal(db_session, dueno.id, catalog_refs, "Rocky")
    vacuna = _vacuna(db_session, animal.id, booster=hoy)
    db_session.add(
        ReminderLog(
            kind=ReminderLog.KIND_BOOSTER,
            subject_id=vacuna.id,
            target_date=vacuna.booster,
            # why: entregado = ya salió; una fila sin delivered_at sería un
            # claim huérfano y se re-emitiría — #17
            delivered_at=datetime.now(UTC),
        )
    )
    db_session.commit()

    lineas, resumen = _correr(db_session, hoy=hoy, booster_days=30)

    assert lineas == []
    assert resumen["already_logged"] == 1
    assert _logs(db_session) == 1


def test_corrida_solapada_no_duplica(db_session: Session, catalog_refs: dict[str, int]) -> None:
    """Dos corridas que arman la misma lista emiten el evento una sola vez."""
    hoy = _hoy()
    dueno = _cliente(db_session, "Juli Solapada", email="juli@example.com")
    animal = _animal(db_session, dueno.id, catalog_refs, "Trufa")
    _vacuna(db_session, animal.id, booster=hoy)

    # why: la segunda corrida ya tenía su lista armada cuando la primera
    # reclamó la fila; el claim confirmado evita el duplicado — #17
    en_vuelo, _ = send_reminders.collect_events(db_session, hoy=hoy)
    primera, resumen_1 = _correr(db_session, hoy=hoy)
    out = io.StringIO()
    repetidos = [
        evento for evento in en_vuelo if send_reminders._emitir(db_session, evento, out)
    ]

    assert len(primera) == 1 and resumen_1["events"] == 1
    assert repetidos == []
    assert out.getvalue() == ""
    filas = db_session.scalars(select(ReminderLog)).all()
    assert len(filas) == 1 and filas[0].delivered_at is not None


def test_claim_de_corrida_caida_se_reemite_y_se_marca(
    db_session: Session, catalog_refs: dict[str, int]
) -> None:
    """Una fila sin delivered_at es un claim huérfano: se entrega y se cierra."""
    hoy = _hoy()
    dueno = _cliente(db_session, "Nora Caida", email="nora@example.com")
    animal = _animal(db_session, dueno.id, catalog_refs, "Bruma")
    vacuna = _vacuna(db_session, animal.id, booster=hoy)
    db_session.add(
        ReminderLog(
            kind=ReminderLog.KIND_BOOSTER,
            subject_id=vacuna.id,
            target_date=vacuna.booster,
            # claim viejo: la corrida que lo tomó se cayó antes de entregar
            created_at=datetime.now(UTC) - timedelta(hours=1),
        )
    )
    db_session.commit()

    lineas, resumen = _correr(db_session, hoy=hoy)

    assert len(lineas) == 1
    assert lineas[0]["subject_id"] == vacuna.id
    assert resumen["events"] == 1 and resumen["raced"] == 0
    filas = db_session.scalars(select(ReminderLog)).all()
    assert len(filas) == 1
    assert filas[0].delivered_at is not None

    # Cerrado el envío, la corrida siguiente ya no lo repite.
    de_nuevo, _ = _correr(db_session, hoy=hoy)
    assert de_nuevo == []


def test_dos_recuperaciones_del_mismo_claim_solo_una_lo_adquiere(
    db_session: Session, catalog_refs: dict[str, int]
) -> None:
    """Dos corridas que ven el mismo claim vencido no lo re-emiten las dos."""
    hoy = _hoy()
    dueno = _cliente(db_session, "Nora Carrera", email="nora@example.com")
    animal = _animal(db_session, dueno.id, catalog_refs, "Bruma")
    vacuna = _vacuna(db_session, animal.id, booster=hoy)
    db_session.add(
        ReminderLog(
            kind=ReminderLog.KIND_BOOSTER,
            subject_id=vacuna.id,
            target_date=vacuna.booster,
            created_at=datetime.now(UTC) - timedelta(hours=1),
        )
    )
    db_session.commit()
    fila = db_session.scalar(select(ReminderLog))
    assert fila is not None
    viejo = fila.created_at

    # Las dos corridas arman la lista con el mismo claim ya vencido.
    eventos_a, _ = send_reminders.collect_events(db_session, hoy=hoy)
    eventos_b, _ = send_reminders.collect_events(db_session, hoy=hoy)
    assert len(eventos_a) == len(eventos_b) == 1

    out = io.StringIO()
    primera = send_reminders._emitir(db_session, eventos_a[0], out)
    segunda = send_reminders._emitir(db_session, eventos_b[0], out)

    assert primera is True
    assert segunda is False
    assert len(_lineas(out)) == 1
    # El UPDATE condicional con el created_at viejo ya no matchea.
    assert send_reminders._adquirir_claim_vencido(db_session, fila.id, viejo) is False


def test_claim_fresco_de_otra_corrida_no_se_reemite(
    db_session: Session, catalog_refs: dict[str, int]
) -> None:
    """Un claim recién tomado por otra corrida viva no se duplica en stdout."""
    hoy = _hoy()
    dueno = _cliente(db_session, "Nora Viva", email="viva@example.com")
    animal = _animal(db_session, dueno.id, catalog_refs, "Trufa")
    vacuna = _vacuna(db_session, animal.id, booster=hoy)
    db_session.add(
        ReminderLog(
            kind=ReminderLog.KIND_BOOSTER,
            subject_id=vacuna.id,
            target_date=vacuna.booster,
        )
    )
    db_session.commit()

    lineas, resumen = _correr(db_session, hoy=hoy)

    assert lineas == []
    assert resumen["events"] == 0


def test_dry_run_no_registra_pero_emite(
    db_session: Session, catalog_refs: dict[str, int]
) -> None:
    hoy = _hoy()
    dueno = _cliente(db_session, "Fabi Dry", email="fabi@example.com")
    animal = _animal(db_session, dueno.id, catalog_refs, "Nube")
    _vacuna(db_session, animal.id, booster=hoy)

    lineas, resumen = _correr(db_session, hoy=hoy, dry_run=True)

    assert len(lineas) == 1
    assert resumen["dry_run"] is True
    assert _logs(db_session) == 0

    # Sin registro previo, una segunda corrida en seco vuelve a emitir.
    de_nuevo, _ = _correr(db_session, hoy=hoy, dry_run=True)
    assert len(de_nuevo) == 1


def test_cliente_sin_email_no_rompe_y_se_informa(
    db_session: Session, catalog_refs: dict[str, int]
) -> None:
    hoy = _hoy()
    sin_email = _cliente(db_session, "Gabi Sin Correo", email=None, cellphone="0981 111 111")
    animal = _animal(db_session, sin_email.id, catalog_refs, "Pepa")
    _vacuna(db_session, animal.id, booster=hoy)

    lineas, resumen = _correr(db_session, hoy=hoy)

    assert len(lineas) == 1
    assert lineas[0]["email"] is None
    assert lineas[0]["phone"] == "595981111111"
    assert resumen["without_email"] == 1
    # No se registra: se reintenta cuando el dueño cargue un email.
    assert _logs(db_session) == 0
    de_nuevo, _ = _correr(db_session, hoy=hoy)
    assert len(de_nuevo) == 1


def test_salida_agrupada_por_cliente(
    db_session: Session, catalog_refs: dict[str, int]
) -> None:
    hoy = _hoy()
    zoe = _cliente(db_session, "Zoe Tarde", email="zoe@example.com")
    ana = _cliente(db_session, "Ana Temprano", email="ana@example.com")
    mario = _cliente(db_session, "Mario Medio", email="mario@example.com")
    for dueno in (zoe, ana, mario):
        animal = _animal(db_session, dueno.id, catalog_refs, f"Mascota {dueno.name}")
        _vacuna(db_session, animal.id, booster=hoy)
    animal_ana = db_session.scalar(select(Animal).where(Animal.owner_id == ana.id))
    assert animal_ana is not None
    _consulta(db_session, animal_ana.id, dia=hoy - timedelta(days=40))

    lineas, resumen = _correr(db_session, hoy=hoy)

    assert resumen["clients"] == 3
    assert [linea["client_name"] for linea in lineas] == [
        "Ana Temprano",
        "Ana Temprano",
        "Mario Medio",
        "Zoe Tarde",
    ]
    # Los eventos de un cliente salen contiguos: un cron corta por client_id.
    vistos: list[int] = []
    for linea in lineas:
        if not vistos or vistos[-1] != linea["client_id"]:
            assert linea["client_id"] not in vistos
            vistos.append(linea["client_id"])
    assert len(vistos) == 3


def test_animal_fallecido_no_genera_recordatorios(
    db_session: Session, catalog_refs: dict[str, int]
) -> None:
    hoy = _hoy()
    dueno = _cliente(db_session, "Hugo Doliente", email="hugo@example.com")
    animal = _animal(db_session, dueno.id, catalog_refs, "QEPD")
    animal.is_deceased = True
    db_session.commit()
    _vacuna(db_session, animal.id, booster=hoy)
    _consulta(db_session, animal.id, dia=hoy - timedelta(days=90))

    lineas, resumen = _correr(db_session, hoy=hoy, dry_run=True)

    assert lineas == []
    assert resumen["events"] == 0


def test_main_acepta_inyeccion_de_sesion_y_resumen_json(
    db_session: Session, catalog_refs: dict[str, int]
) -> None:
    hoy = _hoy()
    dueno = _cliente(db_session, "Iris Main", email="iris@example.com")
    animal = _animal(db_session, dueno.id, catalog_refs, "Kiwi")
    _vacuna(db_session, animal.id, booster=hoy)
    out, err = io.StringIO(), io.StringIO()

    codigo = send_reminders.main(
        ["--json-summary"],
        session_factory=lambda: db_session,
        out=out,
        err=err,
    )

    assert codigo == 0
    assert len(_lineas(out)) == 1
    resumen = json.loads(err.getvalue())
    assert resumen["boosters"] == 1 and resumen["events"] == 1
    assert _logs(db_session) == 1


def test_ventana_fuera_de_rango_es_error_de_uso(
    db_session: Session, capsys: pytest.CaptureFixture[str]
) -> None:
    with pytest.raises(SystemExit) as error:
        send_reminders.main(
            ["--booster-days", "-1"],
            session_factory=lambda: db_session,
            out=io.StringIO(),
            err=io.StringIO(),
        )

    assert error.value.code == 2


def test_ejecutable_como_modulo() -> None:
    """`python -m app.cli.send_reminders --help` arranca sin base de datos."""
    resultado = subprocess.run(
        [sys.executable, "-m", "app.cli.send_reminders", "--help"],
        cwd=SERVER_DIR,
        capture_output=True,
        text=True,
        timeout=120,
    )

    assert resultado.returncode == 0, resultado.stderr
    assert "--dry-run" in resultado.stdout
    assert "--booster-days" in resultado.stdout
    assert "--json-summary" in resultado.stdout
