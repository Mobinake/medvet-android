from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Query, Response, status
from sqlalchemy import func, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.api.deps import get_current_user, require_permission
from app.core.database import get_db
from app.models.animal import Animal
from app.models.catalog import Breed, Color, Specie
from app.models.service import ConsultationType, ExamCategory, ExamName, VaccineType
from app.models.user import User
from app.schemas.catalog import BreedIn, BreedOut, ColorIn, ColorOut, SpecieIn, SpecieOut
from app.schemas.services import (
    ConsultationTypeIn,
    ConsultationTypeOut,
    ExamCategoryIn,
    ExamCategoryOut,
    ExamNameIn,
    ExamNameOut,
    VaccineTypeIn,
    VaccineTypeOut,
)

router = APIRouter(prefix="/catalogs", tags=["catalogs"])


def _get_or_404(db: Session, model, item_id: int, label: str):
    item = db.get(model, item_id)
    if item is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail=f"{label} inexistente.",
        )
    return item


@router.get("/species", response_model=list[SpecieOut])
def list_species(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(get_current_user)],
) -> list[Specie]:
    return list(db.scalars(select(Specie).order_by(Specie.name)).all())


@router.post("/species", response_model=SpecieOut, status_code=status.HTTP_201_CREATED)
def create_specie(
    payload: SpecieIn,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission("animal.add_specie"))],
) -> Specie:
    specie = Specie(name=payload.name.strip())
    db.add(specie)
    try:
        db.commit()
    except IntegrityError as exc:
        db.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Ya existe una especie con ese nombre.",
        ) from exc
    db.refresh(specie)
    return specie


@router.patch("/species/{specie_id}", response_model=SpecieOut)
def update_specie(
    specie_id: int,
    payload: SpecieIn,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission("animal.change_specie"))],
) -> Specie:
    specie = _get_or_404(db, Specie, specie_id, "Especie")
    specie.name = payload.name.strip()
    try:
        db.commit()
    except IntegrityError as exc:
        db.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Ya existe una especie con ese nombre.",
        ) from exc
    db.refresh(specie)
    return specie


@router.delete("/species/{specie_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_specie(
    specie_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission("animal.delete_specie"))],
) -> Response:
    specie = _get_or_404(db, Specie, specie_id, "Especie")
    en_uso = db.scalar(
        select(func.count()).select_from(Animal).where(Animal.specie_id == specie.id),
    )
    if en_uso:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail=f"La especie está en uso por {en_uso} animal(es).",
        )
    db.delete(specie)
    db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.get("/breeds", response_model=list[BreedOut])
def list_breeds(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(get_current_user)],
    specie_id: int | None = Query(default=None, ge=1),
) -> list[Breed]:
    stmt = select(Breed).order_by(Breed.name)
    if specie_id is not None:
        stmt = stmt.where(Breed.specie_id == specie_id)
    return list(db.scalars(stmt).all())


@router.post("/breeds", response_model=BreedOut, status_code=status.HTTP_201_CREATED)
def create_breed(
    payload: BreedIn,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission("animal.add_breed"))],
) -> Breed:
    _get_or_404(db, Specie, payload.specie_id, "Especie")
    breed = Breed(name=payload.name.strip(), specie_id=payload.specie_id)
    db.add(breed)
    try:
        db.commit()
    except IntegrityError as exc:
        db.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="La raza ya existe para esa especie.",
        ) from exc
    db.refresh(breed)
    return breed


@router.get("/colors", response_model=list[ColorOut])
def list_colors(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(get_current_user)],
    specie_id: int | None = Query(default=None, ge=1),
) -> list[Color]:
    stmt = select(Color).order_by(Color.name)
    if specie_id is not None:
        stmt = stmt.where(Color.specie_id == specie_id)
    return list(db.scalars(stmt).all())


@router.post("/colors", response_model=ColorOut, status_code=status.HTTP_201_CREATED)
def create_color(
    payload: ColorIn,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission("animal.add_color"))],
) -> Color:
    _get_or_404(db, Specie, payload.specie_id, "Especie")
    color = Color(name=payload.name.strip(), specie_id=payload.specie_id)
    db.add(color)
    try:
        db.commit()
    except IntegrityError as exc:
        db.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="El color ya existe para esa especie.",
        ) from exc
    db.refresh(color)
    return color


def _assert_ref(db: Session, model, item_id: int | None, detail: str) -> None:
    if item_id is None:
        return
    if db.get(model, item_id) is None:
        raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_ENTITY, detail=detail)


@router.get("/consultation-types", response_model=list[ConsultationTypeOut])
def list_consultation_types(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(get_current_user)],
) -> list[ConsultationType]:
    return list(db.scalars(select(ConsultationType).order_by(ConsultationType.name)).all())


@router.post(
    "/consultation-types",
    response_model=ConsultationTypeOut,
    status_code=status.HTTP_201_CREATED,
)
def create_consultation_type(
    payload: ConsultationTypeIn,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission("services.add_consultationtype"))],
) -> ConsultationType:
    consultation_type = ConsultationType(name=payload.name, price=payload.price)
    db.add(consultation_type)
    db.commit()
    db.refresh(consultation_type)
    return consultation_type


@router.get("/vaccine-types", response_model=list[VaccineTypeOut])
def list_vaccine_types(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(get_current_user)],
    specie_id: int | None = Query(default=None, ge=1),
) -> list[VaccineType]:
    stmt = select(VaccineType).order_by(VaccineType.name)
    if specie_id is not None:
        stmt = stmt.where(VaccineType.vaccine_for_id == specie_id)
    return list(db.scalars(stmt).all())


@router.post("/vaccine-types", response_model=VaccineTypeOut, status_code=status.HTTP_201_CREATED)
def create_vaccine_type(
    payload: VaccineTypeIn,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission("services.add_vaccinetype"))],
) -> VaccineType:
    _assert_ref(db, Specie, payload.vaccine_for_id, "La especie indicada no existe.")
    vaccine_type = VaccineType(
        name=payload.name,
        price=payload.price,
        vaccine_for_id=payload.vaccine_for_id,
        booster_frequency=payload.booster_frequency,
    )
    db.add(vaccine_type)
    db.commit()
    db.refresh(vaccine_type)
    return vaccine_type


@router.get("/exam-categories", response_model=list[ExamCategoryOut])
def list_exam_categories(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(get_current_user)],
) -> list[ExamCategory]:
    return list(db.scalars(select(ExamCategory).order_by(ExamCategory.name)).all())


@router.post(
    "/exam-categories",
    response_model=ExamCategoryOut,
    status_code=status.HTTP_201_CREATED,
)
def create_exam_category(
    payload: ExamCategoryIn,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission("services.add_examcategory"))],
) -> ExamCategory:
    category = ExamCategory(name=payload.name)
    db.add(category)
    db.commit()
    db.refresh(category)
    return category


@router.get("/exam-names", response_model=list[ExamNameOut])
def list_exam_names(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(get_current_user)],
    category_id: int | None = Query(default=None, ge=1),
) -> list[ExamName]:
    stmt = select(ExamName).order_by(ExamName.name)
    if category_id is not None:
        stmt = stmt.where(ExamName.category_id == category_id)
    return list(db.scalars(stmt).all())


@router.post("/exam-names", response_model=ExamNameOut, status_code=status.HTTP_201_CREATED)
def create_exam_name(
    payload: ExamNameIn,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission("services.add_examname"))],
) -> ExamName:
    _assert_ref(db, ExamCategory, payload.category_id, "La categoría indicada no existe.")
    exam_name = ExamName(
        name=payload.name,
        price=payload.price,
        category_id=payload.category_id,
    )
    db.add(exam_name)
    db.commit()
    db.refresh(exam_name)
    return exam_name
