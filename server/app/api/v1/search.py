from typing import Annotated

from fastapi import APIRouter, Depends
from sqlalchemy import or_, select
from sqlalchemy.orm import Session, selectinload

from app.api.deps import require_any_permission
from app.core.database import get_db
from app.core.permissions import has_permission
from app.models.animal import Animal
from app.models.appointment import Appointment
from app.models.catalog import Breed, Specie
from app.models.client import Client
from app.models.user import User
from app.schemas.search import SearchItemOut, SearchOut

router = APIRouter(prefix="/search", tags=["search"])

LIMIT = 20
CLIENTES = "client.view_client"
ANIMALES = "animal.view_animal"
CITAS = "appointment.view_appointment"
_TERMINOS_TIPO = ("consulta", "vacuna", "examen")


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
    return " · ".join(
        (
            cita.animal.name,
            cita.animal.owner.name,
            f"{cita.start_at:%d/%m/%Y}",
        ),
    )


@router.get("", response_model=SearchOut)
def global_search(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_any_permission(CLIENTES, ANIMALES, CITAS))],
    q: str = "",
) -> SearchOut:
    termino = q.strip()
    respuesta = SearchOut(q=termino, clients=[], animals=[], appointments=[])
    if not termino:
        return respuesta

    like = f"%{termino}%"

    if has_permission(_.role, CLIENTES):
        clientes = db.scalars(
            select(Client)
            .where(
                or_(
                    Client.name.ilike(like),
                    Client.cedula.ilike(like),
                    Client.email.ilike(like),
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

    if has_permission(_.role, ANIMALES):
        animales = db.scalars(
            select(Animal)
            .join(Client, Animal.owner_id == Client.id)
            .join(Specie, Animal.specie_id == Specie.id)
            .join(Breed, Animal.breed_id == Breed.id)
            .where(
                or_(
                    Animal.name.ilike(like),
                    Animal.microchip.ilike(like),
                    Client.name.ilike(like),
                    Client.cedula.ilike(like),
                    Specie.name.ilike(like),
                    Breed.name.ilike(like),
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

    if has_permission(_.role, CITAS):
        tipo = next((item for item in _TERMINOS_TIPO if item in termino.lower()), None)
        condiciones = [
            Appointment.consultation_type_name.ilike(like),
            Animal.name.ilike(like),
            Animal.microchip.ilike(like),
            Client.name.ilike(like),
            Client.cedula.ilike(like),
        ]
        if tipo is not None:
            condiciones.append(Appointment.consultation_type_name.ilike(f"%{tipo}%"))
        citas = db.scalars(
            select(Appointment)
            .join(Animal, Appointment.animal_id == Animal.id)
            .join(Client, Animal.owner_id == Client.id)
            .where(or_(*condiciones))
            .options(selectinload(Appointment.animal).selectinload(Animal.owner))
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
