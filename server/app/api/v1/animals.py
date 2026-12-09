from typing import Annotated

from fastapi import APIRouter, Depends, Query
from sqlalchemy import select
from sqlalchemy.orm import Session

from app.api.deps import get_current_user
from app.core.database import get_db
from app.models.animal import Animal
from app.models.user import User
from app.schemas.domain import AnimalOut

router = APIRouter(prefix="/animals", tags=["animals"])


@router.get("", response_model=list[AnimalOut])
def list_animals(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(get_current_user)],
    owner_id: int | None = Query(default=None, ge=1),
    limit: int = Query(default=50, ge=1, le=200),
    offset: int = Query(default=0, ge=0),
) -> list[AnimalOut]:
    stmt = select(Animal)
    if owner_id is not None:
        stmt = stmt.where(Animal.owner_id == owner_id)
    rows = db.scalars(stmt.order_by(Animal.id.desc()).offset(offset).limit(limit)).all()
    return [AnimalOut.model_validate(item) for item in rows]
