from typing import Annotated
from zoneinfo import ZoneInfo

from fastapi import APIRouter, Depends, Query
from sqlalchemy import or_, select
from sqlalchemy.orm import Session, selectinload

from app.api.deps import require_any_permission
from app.core.appointment_access import filtro_visible_para
from app.core.config import get_settings
from app.core.database import get_db
from app.core.datetimes import as_local
from app.core.permissions import has_permission
from app.models.animal import Animal
from app.models.appointment import Appointment
from app.models.catalog import Breed, Specie
from app.models.client import Client
from app.models.user import User
from app.schemas.search import SearchItemOut, SearchOut

router = APIRouter(prefix="/search", tags=["search"])

LIMIT = 20
MAX_Q = 100
CLIENTES = "client.view_client"
ANIMALES = "animal.view_animal"
CITAS = "appointment.view_appointment"
# Cada forma (completa o abreviada) apunta al término que aparece en el catálogo.
_TERMINOS_TIPO = {
    "consulta": "consulta",
    "consult": "consulta",
    "vacuna": "vacuna",
    "vacc": "vacuna",
    "examen": "examen",
    "exam": "examen",
}


def _subtitulo_cliente(cliente: Client) -> str:
    datos = [cliente.cedula, cliente.cellphone or cliente.phone, cliente.city]
    return " · ".join(dato for dato in datos if dato)


def _subtitulo_animal(animal: Animal) -> str:
    return " · ".join(
        dato
        for dato in (animal.owner.name, animal.specie.name, animal.breed.name)
        if dato
    )


def _subtitulo_cita(cita: Appointment) -> str:
    inicio = as_local(cita.start_at, ZoneInfo(get_settings().timezone))
    return " · ".join(
        (
            cita.animal.name,
            cita.animal.owner.name,
            f"{inicio:%d/%m/%Y}",
        ),
    )


@router.get("", response_model=SearchOut)
def global_search(
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_any_permission(CLIENTES, ANIMALES, CITAS))],
    q: str = Query(default="", max_length=MAX_Q),
) -> SearchOut:
    termino = q.strip()
    respuesta = SearchOut(q=termino, clients=[], animals=[], appointments=[])
    if not termino:
        return respuesta

    if has_permission(user.role, CLIENTES):
        clientes = db.scalars(
            select(Client)
            .where(
                or_(
                    Client.name.icontains(termino, autoescape=True),
                    Client.cedula.icontains(termino, autoescape=True),
                    Client.email.icontains(termino, autoescape=True),
                ),
            )
            .order_by(Client.name, Client.id)
            .limit(LIMIT),
        ).all()
        respuesta.clients = [
            SearchItemOut(
                id=cliente.id,
                type="client",
                label=cliente.name,
                subtitle=_subtitulo_cliente(cliente),
            )
            for cliente in clientes
        ]

    if has_permission(user.role, ANIMALES):
        animales = db.scalars(
            select(Animal)
            .join(Client, Animal.owner_id == Client.id)
            .join(Specie, Animal.specie_id == Specie.id)
            .join(Breed, Animal.breed_id == Breed.id)
            .where(
                or_(
                    Animal.name.icontains(termino, autoescape=True),
                    Animal.microchip.icontains(termino, autoescape=True),
                    Client.name.icontains(termino, autoescape=True),
                    Client.cedula.icontains(termino, autoescape=True),
                    Specie.name.icontains(termino, autoescape=True),
                    Breed.name.icontains(termino, autoescape=True),
                ),
            )
            .options(
                selectinload(Animal.owner),
                selectinload(Animal.specie),
                selectinload(Animal.breed),
            )
            .order_by(Animal.name, Animal.id)
            .limit(LIMIT),
        ).all()
        respuesta.animals = [
            SearchItemOut(
                id=animal.id,
                type="animal",
                label=animal.name,
                subtitle=_subtitulo_animal(animal),
            )
            for animal in animales
        ]

    if has_permission(user.role, CITAS):
        tipo = next(
            (
                destino
                for clave, destino in _TERMINOS_TIPO.items()
                if clave in termino.lower()
            ),
            None,
        )
        condiciones = [
            Appointment.consultation_type_name.icontains(termino, autoescape=True),
            Animal.name.icontains(termino, autoescape=True),
            Animal.microchip.icontains(termino, autoescape=True),
            Client.name.icontains(termino, autoescape=True),
            Client.cedula.icontains(termino, autoescape=True),
        ]
        if tipo is not None:
            condiciones.append(
                Appointment.consultation_type_name.icontains(tipo, autoescape=True),
            )
        stmt = (
            select(Appointment)
            .join(Animal, Appointment.animal_id == Animal.id)
            .join(Client, Animal.owner_id == Client.id)
            .where(or_(*condiciones))
        )
        filtro = filtro_visible_para(user)
        if filtro is not None:
            stmt = stmt.where(filtro)
        citas = db.scalars(
            stmt.options(selectinload(Appointment.animal).selectinload(Animal.owner))
            .order_by(Appointment.start_at.desc(), Appointment.id.desc())
            .limit(LIMIT),
        ).all()
        respuesta.appointments = [
            SearchItemOut(
                id=cita.id,
                type="appointment",
                label=cita.consultation_type_name,
                subtitle=_subtitulo_cita(cita),
            )
            for cita in citas
        ]

    return respuesta
