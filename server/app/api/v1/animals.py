from datetime import datetime
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Query, Request, Response, status
from fastapi.responses import JSONResponse
from sqlalchemy import func, or_, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session, selectinload

from app.api.deps import require_permission
from app.core import idempotency
from app.core.database import get_db
from app.core.datetimes import naive_utc
from app.models.animal import Animal
from app.models.appointment import Appointment
from app.models.catalog import Breed, Color, Specie
from app.models.client import Client
from app.models.service import Service
from app.models.user import User
from app.schemas.animals import (
    AnimalIn,
    AnimalListOut,
    AnimalOut,
    AnimalUpdate,
    DeleteDetailOut,
)

router = APIRouter(prefix="/animals", tags=["animals"])

READ = "animal.view_animal"
ADD = "animal.add_animal"
CHANGE = "animal.change_animal"
DELETE = "animal.delete_animal"


def _get_animal(db: Session, animal_id: int) -> Animal:
    animal = db.get(Animal, animal_id)
    if animal is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Animal inexistente.",
        )
    return animal


def _invalid(detail: str) -> HTTPException:
    return HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_ENTITY, detail=detail)


def _validate_refs(
    db: Session,
    *,
    owner_id: int,
    specie_id: int,
    breed_id: int,
    color_id: int | None,
) -> None:
    if db.get(Client, owner_id) is None:
        raise _invalid("El cliente indicado no existe.")
    if db.get(Specie, specie_id) is None:
        raise _invalid("La especie indicada no existe.")
    breed = db.get(Breed, breed_id)
    if breed is None:
        raise _invalid("La raza indicada no existe.")
    if breed.specie_id != specie_id:
        raise _invalid("La raza no pertenece a la especie indicada.")
    if color_id is not None:
        color = db.get(Color, color_id)
        if color is None:
            raise _invalid("El color indicado no existe.")
        if color.specie_id != specie_id:
            raise _invalid("El color no pertenece a la especie indicada.")


@router.get("", response_model=AnimalListOut)
def list_animals(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ))],
    q: str | None = None,
    owner_id: int | None = Query(default=None, ge=1),
    updated_since: datetime | None = None,
    limit: int = Query(default=50, ge=1, le=200),
    offset: int = Query(default=0, ge=0),
) -> AnimalListOut:
    stmt = select(Animal).options(
        selectinload(Animal.specie),
        selectinload(Animal.breed),
        selectinload(Animal.color),
    )
    if owner_id is not None:
        stmt = stmt.where(Animal.owner_id == owner_id)
    if q and q.strip():
        term = f"%{q.strip()}%"
        stmt = stmt.where(or_(Animal.name.ilike(term), Animal.microchip.ilike(term)))
    if updated_since is not None:
        stmt = stmt.where(Animal.updated_at > naive_utc(updated_since))

    total = db.scalar(select(func.count()).select_from(stmt.subquery())) or 0
    rows = db.scalars(stmt.order_by(Animal.id.desc()).limit(limit).offset(offset)).all()
    return AnimalListOut(
        items=[AnimalOut.model_validate(row) for row in rows],
        total=total,
        limit=limit,
        offset=offset,
    )


@router.post("", response_model=AnimalOut, status_code=status.HTTP_201_CREATED)
def create_animal(
    payload: AnimalIn,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(ADD))],
) -> Response | Animal:
    key = idempotency.header_key(request.headers.get("Idempotency-Key"))
    request_hash = idempotency.fingerprint(payload.model_dump(mode="json"))
    if key is not None:
        cached = idempotency.replay(
            db,
            key=key,
            user_id=user.id,
            method=request.method,
            path=request.url.path,
            request_hash=request_hash,
        )
        if cached is not None:
            return JSONResponse(status_code=cached.status_code, content=cached.body)

    _validate_refs(
        db,
        owner_id=payload.owner_id,
        specie_id=payload.specie_id,
        breed_id=payload.breed_id,
        color_id=payload.color_id,
    )
    animal = Animal(**payload.model_dump())
    db.add(animal)
    try:
        db.flush()
        db.refresh(animal)
        body = AnimalOut.model_validate(animal).model_dump(mode="json")
        if key is not None:
            idempotency.remember(
                db,
                key=key,
                user_id=user.id,
                method=request.method,
                path=request.url.path,
                request_hash=request_hash,
                status_code=status.HTTP_201_CREATED,
                body=body,
                commit=False,
            )
        cached = idempotency.commit_or_replay(
            db,
            key=key,
            user_id=user.id,
            method=request.method,
            path=request.url.path,
            request_hash=request_hash,
        )
    except IntegrityError as exc:
        db.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Microchip duplicado o datos inválidos.",
        ) from exc
    except Exception:
        db.rollback()
        raise
    if cached is not None:
        return JSONResponse(status_code=cached.status_code, content=cached.body)
    return JSONResponse(status_code=status.HTTP_201_CREATED, content=body)


@router.get("/{animal_id}", response_model=AnimalOut)
def get_animal(
    animal_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ))],
) -> Animal:
    return _get_animal(db, animal_id)


@router.patch("/{animal_id}", response_model=AnimalOut)
def update_animal(
    animal_id: int,
    payload: AnimalUpdate,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(CHANGE))],
) -> Response | Animal:
    key = idempotency.header_key(request.headers.get("Idempotency-Key"))
    request_hash = idempotency.fingerprint(payload.model_dump(mode="json"))
    if key is not None:
        cached = idempotency.replay(
            db,
            key=key,
            user_id=user.id,
            method=request.method,
            path=request.url.path,
            request_hash=request_hash,
        )
        if cached is not None:
            return JSONResponse(status_code=cached.status_code, content=cached.body)

    animal = _get_animal(db, animal_id)
    data = payload.model_dump(exclude_unset=True)
    _validate_refs(
        db,
        owner_id=data.get("owner_id", animal.owner_id),
        specie_id=data.get("specie_id", animal.specie_id),
        breed_id=data.get("breed_id", animal.breed_id),
        color_id=data.get("color_id", animal.color_id),
    )
    for field, value in data.items():
        setattr(animal, field, value)

    try:
        db.flush()
        db.refresh(animal)
        body = AnimalOut.model_validate(animal).model_dump(mode="json")
        if key is not None:
            idempotency.remember(
                db,
                key=key,
                user_id=user.id,
                method=request.method,
                path=request.url.path,
                request_hash=request_hash,
                status_code=status.HTTP_200_OK,
                body=body,
                commit=False,
            )
        cached = idempotency.commit_or_replay(
            db,
            key=key,
            user_id=user.id,
            method=request.method,
            path=request.url.path,
            request_hash=request_hash,
        )
    except IntegrityError as exc:
        db.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Microchip duplicado o datos inválidos.",
        ) from exc
    except Exception:
        db.rollback()
        raise
    if cached is not None:
        return JSONResponse(status_code=cached.status_code, content=cached.body)
    return JSONResponse(status_code=status.HTTP_200_OK, content=body)


def _delete_counts(db: Session, animal_id: int) -> tuple[int, int]:
    citas = (
        db.scalar(
            select(func.count()).select_from(Appointment).where(Appointment.animal_id == animal_id),
        )
        or 0
    )
    servicios = (
        db.scalar(
            select(func.count()).select_from(Service).where(Service.animal_id == animal_id),
        )
        or 0
    )
    return citas, servicios


@router.get("/{animal_id}/delete-check", response_model=DeleteDetailOut)
def animal_delete_check(
    animal_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ))],
) -> DeleteDetailOut:
    animal = _get_animal(db, animal_id)
    citas, servicios = _delete_counts(db, animal.id)
    return DeleteDetailOut(citas=citas, servicios=servicios, total=citas + servicios)


@router.delete("/{animal_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_animal(
    animal_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(DELETE))],
) -> Response:
    animal = _get_animal(db, animal_id)
    citas, servicios = _delete_counts(db, animal.id)
    if citas or servicios:
        partes = []
        if citas:
            partes.append(f"{citas} cita(s)")
        if servicios:
            partes.append(f"{servicios} servicio(s) clínico(s)")
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail=f"El animal tiene {' y '.join(partes)} asociado(s): no se puede eliminar.",
        )
    db.delete(animal)
    db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)