"""Recordatorios salientes (refuerzos e impagos) para un cron externo.

El server no manda emails: no tiene SMTP ni proveedor configurado. Este comando
selecciona los eventos, los deduplica contra `reminder_logs` y emite un JSON por
línea en stdout; el cron externo se encarga de entregarlos.

Selección espejo de `medvet/core/reminders.py`: refuerzos con `booster <= hoy +
N` (inclusive, los vencidos también entran) e impagos de `Service.unpaid_qs()`
con `date <= hoy - M` (inclusive). El destinatario es el dueño del animal.

Deduplicación real por el UniqueConstraint `uq_reminder_logs_envio`
(kind, subject_id, target_date): la fila de `reminder_logs` es el candado del
envío. El CLI la inserta y confirma ANTES de imprimir (claim), imprime y recién
después marca `delivered_at`; así dos corridas solapadas no emiten el mismo
recordatorio. Una fila con `delivered_at` NULL es un claim de una corrida que
murió antes de entregar: se re-emite en la próxima corrida.

Salida: una línea JSON por evento en stdout, agrupadas por cliente (primero el
nombre del cliente, después kind y target_date). Campos: `client_id`,
`client_name`, `email`, `phone`, `kind`, `subject_id`, `target_date`,
`message`. `--json-summary` agrega un resumen JSON por stderr para no ensuciar
el flujo de eventos.
"""

import argparse
import json
import sys
from collections.abc import Callable, Sequence
from dataclasses import dataclass
from datetime import UTC, date, datetime, timedelta
from typing import TextIO
from zoneinfo import ZoneInfo

from sqlalchemy import select, update
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session, selectinload

from app.core.config import get_settings
from app.core.database import SessionLocal
from app.core.whatsapp import normalize_phone, owner_phone
from app.models.animal import Animal
from app.models.client import Client
from app.models.service import ReminderLog, Service, Vaccine

MAX_DIAS = 3650

# why: un claim sin entregar más viejo que esto se considera de una corrida caída y se
# re-emite; uno más nuevo pertenece a otra corrida viva — #17
CLAIM_TTL = timedelta(minutes=15)


@dataclass(frozen=True)
class ReminderEvent:
    """Un evento a notificar, ya resuelto a datos serializables."""

    kind: str
    subject_id: int
    target_date: date
    message: str
    client_id: int
    client_name: str
    email: str | None
    phone: str | None

    @property
    def clave(self) -> tuple[str, int, date]:
        return (self.kind, self.subject_id, self.target_date)

    def como_linea(self) -> str:
        return json.dumps(
            {
                "client_id": self.client_id,
                "client_name": self.client_name,
                "email": self.email,
                "phone": self.phone,
                "kind": self.kind,
                "subject_id": self.subject_id,
                "target_date": self.target_date.isoformat(),
                "message": self.message,
            },
            ensure_ascii=False,
        )


def hoy_local() -> date:
    return datetime.now(ZoneInfo(get_settings().timezone)).date()


def _telefono(owner: Client) -> str | None:
    numero = normalize_phone(owner_phone(owner))
    return numero or None


def _evento(
    owner: Client,
    *,
    kind: str,
    subject_id: int,
    target_date: date,
    message: str,
) -> ReminderEvent:
    return ReminderEvent(
        kind=kind,
        subject_id=subject_id,
        target_date=target_date,
        message=message,
        client_id=owner.id,
        client_name=owner.name,
        email=(owner.email or "").strip() or None,
        phone=_telefono(owner),
    )


def _eventos_refuerzo(db: Session, fin: date) -> list[ReminderEvent]:
    filas = db.execute(
        select(Vaccine, Animal, Client)
        .join(Animal, Vaccine.animal_id == Animal.id)
        .join(Client, Animal.owner_id == Client.id)
        .where(
            # why: un animal fallecido no genera avisos; misma regla que
            # GET /reminders/whatsapp (#47) — #17
            Animal.is_deceased.is_(False),
            Vaccine.booster.is_not(None),
            Vaccine.booster <= fin,
        )
        .options(selectinload(Client.contacts), selectinload(Vaccine.vaccine_type))
        .order_by(Client.name, Vaccine.booster, Vaccine.id)
    ).all()
    return [
        _evento(
            owner,
            kind=ReminderLog.KIND_BOOSTER,
            subject_id=vacuna.id,
            target_date=vacuna.booster,
            message=(
                f"Refuerzo de {vacuna.vaccine_type.name} de {animal.name} "
                f"el {vacuna.booster:%d/%m/%Y}."
            ),
        )
        for vacuna, animal, owner in filas
    ]


def _eventos_impago(db: Session, fin: date) -> list[ReminderEvent]:
    impagos = Service.unpaid_qs().with_only_columns(Service.id)
    filas = db.execute(
        select(Service, Animal, Client)
        .join(Animal, Service.animal_id == Animal.id)
        .join(Client, Animal.owner_id == Client.id)
        .where(
            Animal.is_deceased.is_(False),
            Service.date <= fin,
            Service.id.in_(impagos),
        )
        .options(selectinload(Client.contacts))
        .order_by(Client.name, Service.date, Service.id)
    ).all()
    return [
        _evento(
            owner,
            kind=ReminderLog.KIND_UNPAID,
            subject_id=servicio.id,
            target_date=servicio.date,
            message=f"El servicio de {animal.name} del {servicio.date:%d/%m/%Y} sigue impago.",
        )
        for servicio, animal, owner in filas
    ]


def _ya_entregados(db: Session, eventos: Sequence[ReminderEvent]) -> set[tuple[str, int, date]]:
    """Claves (kind, subject_id, target_date) cuyo envío ya se cerró.

    why: una fila sin `delivered_at` es un claim de una corrida caída y debe
    re-emitirse, así que sólo las entregadas cuentan como registradas — #17
    """
    if not eventos:
        return set()
    filas = db.execute(
        select(ReminderLog.kind, ReminderLog.subject_id, ReminderLog.target_date).where(
            ReminderLog.kind.in_({evento.kind for evento in eventos}),
            ReminderLog.subject_id.in_({evento.subject_id for evento in eventos}),
            ReminderLog.delivered_at.is_not(None),
        )
    ).all()
    return {(kind, subject_id, target_date) for kind, subject_id, target_date in filas}


def _adquirir_claim_vencido(db: Session, fila_id: int, creado: datetime) -> bool:
    """Renueva el claim vencido solo si sigue libre y con el `created_at` leído.

    why: dos corridas pueden leer el mismo claim vencido y pasar el chequeo de
    TTL; el UPDATE condicional es atómico y solo la que obtiene rowcount==1 lo
    adquiere, así no emiten las dos — #17.
    """
    resultado = db.execute(
        update(ReminderLog)
        .where(
            ReminderLog.id == fila_id,
            ReminderLog.delivered_at.is_(None),
            ReminderLog.created_at == creado,
        )
        .values(created_at=datetime.now(UTC))
        .execution_options(synchronize_session=False)
    )
    db.commit()
    return resultado.rowcount == 1


def _reclamar(db: Session, evento: ReminderEvent) -> ReminderLog | None:
    """Inserta y confirma la fila del evento antes de imprimir; None si ya salió.

    El UniqueConstraint es el candado: si otra corrida ya reclamó la clave, el
    insert falla y sólo se re-emite cuando la fila quedó sin `delivered_at`
    (claim de una corrida caída), adquiriéndola con un UPDATE condicional.
    Devuelve la fila a cerrar o None si el envío ya se entregó.
    """
    fila = ReminderLog(
        kind=evento.kind,
        subject_id=evento.subject_id,
        target_date=evento.target_date,
    )
    db.add(fila)
    try:
        db.commit()
    except IntegrityError:
        db.rollback()
        existente = db.scalar(
            select(ReminderLog).where(
                ReminderLog.kind == evento.kind,
                ReminderLog.subject_id == evento.subject_id,
                ReminderLog.target_date == evento.target_date,
            )
        )
        if existente is None or existente.delivered_at is not None:
            return None
        # why: dos corridas solapadas ven la misma fila sin entregar; solo se re-emite si el
        # claim es viejo (corrida caída). Un claim fresco es de otra corrida viva — #17
        creado = existente.created_at
        if creado.tzinfo is None:
            normalizado = creado.replace(tzinfo=UTC)
        else:
            normalizado = creado
        if normalizado > datetime.now(UTC) - CLAIM_TTL:
            return None
        # why: el TTL no alcanza — ambas corridas pueden leer el mismo claim
        # vencido; el UPDATE condicional decide una sola dueña — #17
        if not _adquirir_claim_vencido(db, existente.id, creado):
            return None
        db.refresh(existente)
        return existente
    return fila


def _emitir(
    db: Session, evento: ReminderEvent, out: TextIO, *, dry_run: bool = False
) -> bool:
    """Emite un evento si se puede reclamar; False si otro cron ya lo entregó."""
    if dry_run:
        out.write(evento.como_linea() + "\n")
        out.flush()
        return True

    if evento.email is None:
        # why: sin email no se registra, igual que el original: el evento se
        # reintenta cuando el dueño cargue uno — #17
        out.write(evento.como_linea() + "\n")
        out.flush()
        return True

    fila = _reclamar(db, evento)
    if fila is None:
        return False

    # why: el claim ya está confirmado y la fila sigue sin `delivered_at`; si el
    # proceso muere acá, la próxima corrida la re-emite (a lo sumo un duplicado,
    # nunca un recordatorio perdido) — #17
    out.write(evento.como_linea() + "\n")
    out.flush()
    fila.delivered_at = datetime.now(UTC)
    db.commit()
    return True


def collect_events(
    db: Session,
    *,
    booster_days: int = 0,
    unpaid_days: int = 30,
    hoy: date | None = None,
) -> tuple[list[ReminderEvent], int]:
    """Eventos pendientes de emitir y cuántos se omitieron por ya estar registrados.

    Ordenados por cliente para que la salida quede agrupada: un cron que manda
    un mensaje por cliente solo tiene que cortar cuando cambia `client_id`.
    """
    hoy = hoy or hoy_local()
    candidatos = _eventos_refuerzo(db, hoy + timedelta(days=booster_days))
    candidatos.extend(_eventos_impago(db, hoy - timedelta(days=unpaid_days)))

    registrados = _ya_entregados(db, candidatos)
    pendientes = [evento for evento in candidatos if evento.clave not in registrados]
    pendientes.sort(
        key=lambda evento: (
            evento.client_name.casefold(),
            evento.client_id,
            evento.kind,
            evento.target_date,
            evento.subject_id,
        )
    )
    return pendientes, len(candidatos) - len(pendientes)


def run(
    db: Session,
    *,
    booster_days: int = 0,
    unpaid_days: int = 30,
    dry_run: bool = False,
    hoy: date | None = None,
    out: TextIO | None = None,
) -> dict[str, int | bool]:
    """Emite los eventos por stdout y devuelve el resumen de la corrida."""
    out = out or sys.stdout
    eventos, ya_registrados = collect_events(
        db, booster_days=booster_days, unpaid_days=unpaid_days, hoy=hoy
    )

    boosters = 0
    impagos = 0
    raced = 0
    clientes: set[int] = set()
    sin_email: set[int] = set()

    for evento in eventos:
        if not _emitir(db, evento, out, dry_run=dry_run):
            # why: otro cron ya reclamó y entregó el evento mientras esta
            # corrida armaba la lista: no se emite ni se cuenta — #17
            raced += 1
            continue
        if evento.kind == ReminderLog.KIND_BOOSTER:
            boosters += 1
        else:
            impagos += 1
        clientes.add(evento.client_id)
        if evento.email is None:
            sin_email.add(evento.client_id)

    return {
        "dry_run": dry_run,
        "boosters": boosters,
        "unpaid": impagos,
        "events": boosters + impagos,
        "clients": len(clientes),
        "without_email": len(sin_email),
        "already_logged": ya_registrados,
        "raced": raced,
    }


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="python -m app.cli.send_reminders",
        description=(
            "Emite recordatorios de refuerzos e impagos como JSON Lines en stdout, "
            "deduplicados contra reminder_logs. No envía emails: el envío lo hace un "
            "cron externo que consume la salida."
        ),
        epilog=(
            "Salida: una línea JSON por evento, agrupadas por cliente, con los campos "
            "client_id, client_name, email, phone, kind, subject_id, target_date y "
            "message. `kind` es 'booster' o 'unpaid'.\n\n"
            "Con --json-summary se imprime además un resumen JSON por STDERR (stdout "
            "queda solo con los eventos, para poder pipearlo).\n\n"
            "Un evento ya entregado en reminder_logs no se vuelve a emitir aunque la "
            "ventana siga abierta; uno reclamado por una corrida que murió antes de "
            "entregarlo se re-emite en la próxima corrida. Los clientes sin email se "
            "emiten igual (email: null) pero no se registran, así se reintentan cuando "
            "tengan email.\n\n"
            "Ejemplo: python -m app.cli.send_reminders --booster-days 7 --json-summary"
        ),
        formatter_class=argparse.RawDescriptionHelpFormatter,
    )
    parser.add_argument(
        "--booster-days",
        type=int,
        default=0,
        metavar="N",
        help="incluye refuerzos que vencen hasta hoy + N días (default: 0)",
    )
    parser.add_argument(
        "--unpaid-days",
        type=int,
        default=30,
        metavar="M",
        help="incluye servicios impagos con al menos M días de atraso (default: 30)",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="emite los eventos sin escribir en reminder_logs",
    )
    parser.add_argument(
        "--json-summary",
        action="store_true",
        help="imprime el resumen de la corrida como JSON por stderr",
    )
    return parser


def _dias(parser: argparse.ArgumentParser, nombre: str, valor: int) -> int:
    if valor < 0 or valor > MAX_DIAS:
        parser.error(f"{nombre} debe estar entre 0 y {MAX_DIAS}")
    return valor


def main(
    argv: Sequence[str] | None = None,
    *,
    session_factory: Callable[[], Session] | None = None,
    out: TextIO | None = None,
    err: TextIO | None = None,
) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    booster_days = _dias(parser, "--booster-days", args.booster_days)
    unpaid_days = _dias(parser, "--unpaid-days", args.unpaid_days)
    err = err or sys.stderr

    db = (session_factory or SessionLocal)()
    try:
        resumen = run(
            db,
            booster_days=booster_days,
            unpaid_days=unpaid_days,
            dry_run=args.dry_run,
            out=out,
        )
    finally:
        db.close()

    if args.json_summary:
        err.write(json.dumps(resumen, ensure_ascii=False) + "\n")
        err.flush()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
