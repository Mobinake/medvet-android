from datetime import date, datetime, timedelta
from urllib.parse import quote
from zoneinfo import ZoneInfo

from sqlalchemy import select
from sqlalchemy.orm import Session, selectinload

from app.core.clinic_profile import clinic_whatsapp_signature, get_clinic_config
from app.core.config import get_settings
from app.models.animal import Animal
from app.models.client import Client
from app.models.service import Service, Vaccine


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


def _acumular(
    grupos: dict[int, dict],
    totales: dict[str, int],
    owner: Client,
    linea: str,
    clave: str,
) -> None:
    grupo = grupos.setdefault(
        owner.id,
        {"owner": owner, "lineas": [], "boosters": 0, "unpaid": 0},
    )
    grupo["lineas"].append(linea)
    grupo[clave] += 1
    totales[clave] += 1


def _refuerzos(
    db: Session,
    *,
    fin_refuerzo: date,
    grupos: dict[int, dict],
    totales: dict[str, int],
) -> None:
    """Refuerzos reales: `Vaccine.booster`, no el nombre del tipo de cita.

    Misma ventana que `GET /vaccines/boosters?overdue=true&days=N`: vencidos y
    próximos hasta `fin_refuerzo`, siempre sobre animales vivos (#47).
    """
    filas = db.execute(
        select(Vaccine, Animal, Client)
        .join(Animal, Vaccine.animal_id == Animal.id)
        .join(Client, Animal.owner_id == Client.id)
        .where(
            Animal.is_deceased.is_(False),
            Vaccine.booster.is_not(None),
            Vaccine.booster <= fin_refuerzo,
        )
        .options(selectinload(Client.contacts), selectinload(Vaccine.vaccine_type))
        .order_by(Client.name, Vaccine.booster, Vaccine.id)
    ).all()
    for vacuna, animal, owner in filas:
        _acumular(
            grupos,
            totales,
            owner,
            f"Refuerzo de {vacuna.vaccine_type.name} de {animal.name} "
            f"el {vacuna.booster:%d/%m/%Y}.",
            "boosters",
        )


def _impagos(
    db: Session,
    *,
    fin_impago: date,
    grupos: dict[int, dict],
    totales: dict[str, int],
) -> None:
    """Servicios impagos según `Service.unpaid_qs()`, no citas viejas (#47).

    La regla de cobro es la de Fase 4: un servicio con cobro completo o con
    factura emitida no se reclama, aunque conserve su `service_cost` (#75).
    """
    impagos = Service.unpaid_qs().with_only_columns(Service.id)
    filas = db.execute(
        select(Service.date, Animal, Client)
        .join(Animal, Service.animal_id == Animal.id)
        .join(Client, Animal.owner_id == Client.id)
        .where(
            Animal.is_deceased.is_(False),
            Service.date <= fin_impago,
            Service.id.in_(impagos),
        )
        .options(selectinload(Client.contacts))
        .order_by(Client.name, Service.date, Service.id)
    ).all()
    for dia, animal, owner in filas:
        _acumular(
            grupos,
            totales,
            owner,
            f"El servicio de {animal.name} del {dia:%d/%m/%Y} sigue impago.",
            "unpaid",
        )


def build_reminders(
    db: Session,
    *,
    booster_days: int,
    unpaid_days: int,
    include_boosters: bool,
    include_unpaid: bool,
    hoy: date | None = None,
) -> tuple[list[dict], dict]:
    """Avisos de WhatsApp agrupados por dueño, con la forma de payload de Fase 2.

    Fuentes (#47): refuerzos desde `Vaccine.booster` y servicios impagos desde
    `Service`. Los animales fallecidos quedan excluidos en todas las fuentes.
    """
    zona = ZoneInfo(get_settings().timezone)
    hoy = hoy or datetime.now(zona).date()
    fin_refuerzo = hoy + timedelta(days=booster_days)
    fin_impago = hoy - timedelta(days=unpaid_days)

    grupos: dict[int, dict] = {}
    totales = {"boosters": 0, "unpaid": 0, "con_telefono": 0, "sin_telefono": 0}
    if include_boosters:
        _refuerzos(db, fin_refuerzo=fin_refuerzo, grupos=grupos, totales=totales)
    if include_unpaid:
        _impagos(db, fin_impago=fin_impago, grupos=grupos, totales=totales)

    firma = clinic_whatsapp_signature(get_clinic_config(db))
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
        if firma:
            mensaje = f"{mensaje}\n\n{firma}"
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
