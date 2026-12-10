from datetime import date, datetime, timedelta
from urllib.parse import quote
from zoneinfo import ZoneInfo

from sqlalchemy import select
from sqlalchemy.orm import Session, selectinload

from app.core.config import get_settings
from app.core.datetimes import local_date
from app.models.animal import Animal
from app.models.appointment import Appointment, AppointmentStatus
from app.models.client import Client

_BOOSTER_TERMS = ("refuerzo", "vacuna", "vacc")
# why: una cita cancelada, no-show o ya atendida no genera avisos — #40
_AVISO_STATUSES = (
    AppointmentStatus.PENDING.value,
    AppointmentStatus.CONFIRMED.value,
    AppointmentStatus.IN_CONSULTATION.value,
)


def normalize_phone(raw: str | None) -> str:
    digitos = "".join(caracter for caracter in (raw or "") if caracter.isdigit())
    sin_ceros = digitos.lstrip("0")
    if not sin_ceros:
        return ""
    if digitos == sin_ceros:
        return digitos
    codigo = "".join(
        caracter for caracter in get_settings().phone_country_code if caracter.isdigit()
    )
    if sin_ceros.startswith(codigo):
        return sin_ceros
    return codigo + sin_ceros


def wa_link(phone: str, message: str) -> str:
    numero = normalize_phone(phone)
    if not numero:
        return ""
    return f"https://wa.me/{numero}?text={quote(message.strip(), safe='')}"


def owner_phone(owner: Client) -> str:
    """Mejor teléfono disponible: contactos, celular de la ficha, teléfono fijo.

    Un teléfono con solo espacios no sirve como enlace, así que se saltea y se
    sigue con el siguiente candidato.
    """
    candidatos = [contacto.cellphone for contacto in owner.contacts]
    candidatos.extend((owner.cellphone, owner.phone))
    for candidato in candidatos:
        if candidato and candidato.strip():
            return candidato
    return ""


def _saludo(owner: Client) -> str:
    partes = owner.name.split()
    return f"Hola, {partes[0]}" if partes else "Hola"


def _cantidad(valor: int, singular: str, plural: str) -> str:
    return f"{valor} {singular if valor == 1 else plural}"


def build_reminders(
    db: Session,
    *,
    booster_days: int,
    unpaid_days: int,
    include_boosters: bool,
    include_unpaid: bool,
    hoy: date | None = None,
) -> tuple[list[dict], dict]:
    zona = ZoneInfo(get_settings().timezone)
    hoy = hoy or datetime.now(zona).date()
    fin_refuerzo = hoy + timedelta(days=booster_days)
    fin_impago = hoy - timedelta(days=unpaid_days)

    filas = db.execute(
        select(Appointment, Animal, Client)
        .join(Animal, Appointment.animal_id == Animal.id)
        .join(Client, Animal.owner_id == Client.id)
        .where(Appointment.status.in_(_AVISO_STATUSES))
        .options(selectinload(Client.contacts))
        .order_by(Client.name, Appointment.start_at, Appointment.id)
    ).all()

    grupos: dict[int, dict] = {}
    totales = {"boosters": 0, "unpaid": 0, "con_telefono": 0, "sin_telefono": 0}
    for cita, animal, owner in filas:
        dia = local_date(cita.start_at, zona)
        tipo = cita.consultation_type_name
        es_refuerzo = (
            include_boosters
            and dia <= fin_refuerzo
            and any(termino in tipo.lower() for termino in _BOOSTER_TERMS)
        )
        es_impago = include_unpaid and dia <= fin_impago
        if es_refuerzo:
            linea = f"Refuerzo de {tipo} de {animal.name} el {dia:%d/%m/%Y}."
            clave = "boosters"
        elif es_impago:
            linea = f"El servicio de {animal.name} del {dia:%d/%m/%Y} sigue impago."
            clave = "unpaid"
        else:
            continue

        grupo = grupos.setdefault(
            owner.id,
            {"owner": owner, "lineas": [], "boosters": 0, "unpaid": 0},
        )
        grupo["lineas"].append(linea)
        grupo[clave] += 1
        totales[clave] += 1

    registros: list[dict] = []
    for grupo in grupos.values():
        owner: Client = grupo["owner"]
        lineas: list[str] = grupo["lineas"]
        telefono = owner_phone(owner)
        numero = normalize_phone(telefono)
        mensaje = (
            f"{_saludo(owner)}. Tenés "
            f"{_cantidad(grupo['boosters'], 'refuerzo', 'refuerzos')} y "
            f"{_cantidad(grupo['unpaid'], 'servicio impago', 'servicios impagos')}.\n"
            + "\n".join(f"- {linea}" for linea in lineas)
        )
        enlace = wa_link(telefono, mensaje)
        clave = "con_telefono" if enlace else "sin_telefono"
        totales[clave] += 1
        registros.append(
            {
                "owner_id": owner.id,
                "owner_name": owner.name,
                "phone": numero,
                "link": enlace,
                "message": mensaje,
                "lines": lineas,
                "boosters": grupo["boosters"],
                "unpaid": grupo["unpaid"],
                "total": len(lineas),
            },
        )

    registros.sort(key=lambda fila: (-fila["total"], fila["owner_name"]))
    resumen = {
        "boosters": totales["boosters"],
        "unpaid": totales["unpaid"],
        "clients": len(registros),
        "with_phone": totales["con_telefono"],
        "without_phone": totales["sin_telefono"],
    }
    return registros, resumen
