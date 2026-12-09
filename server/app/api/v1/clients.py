from typing import Annotated

from fastapi import APIRouter, Depends, Query
from sqlalchemy import select
from sqlalchemy.orm import Session

from app.api.deps import get_current_user
from app.core.database import get_db
from app.models.client import Client
from app.models.user import User
from app.schemas.domain import ClientOut

router = APIRouter(prefix="/clients", tags=["clients"])


@router.get("", response_model=list[ClientOut])
def list_clients(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(get_current_user)],
    limit: int = Query(default=50, ge=1, le=200),
    offset: int = Query(default=0, ge=0),
) -> list[ClientOut]:
    rows = db.scalars(
        select(Client).order_by(Client.id.desc()).offset(offset).limit(limit)
    ).all()
    return [ClientOut.model_validate(item) for item in rows]
