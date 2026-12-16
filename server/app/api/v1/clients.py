import csv
import io
from datetime import UTC, datetime
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Query, Request, Response, status
from fastapi.responses import JSONResponse, StreamingResponse
from sqlalchemy import func, or_, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session, selectinload

from app.api.deps import require_permission
from app.core import idempotency
from app.core.database import get_db
from app.core.datetimes import naive_utc
from app.models.animal import Animal
from app.models.client import Client, ClientContact
from app.models.user import User
from app.schemas.clients import ClientIn, ClientListOut, ClientOut, ClientUpdate, ClientWriteOut

router = APIRouter(prefix="/clients", tags=["clients"])

READ = "client.view_client"
ADD = "client.add_client"
CHANGE = "client.change_client"
DELETE = "client.delete_client"


def _get_client(db: Session, client_id: int) -> Client:
    client = db.get(Client, client_id)
    if client is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Cliente inexistente.",
        )
    return client


def _apply_fields(client: Client, data: dict) -> None:
    for field, value in data.items():
        if field == "contacts":
            continue
        setattr(client, field, value)


def _replace_contacts(db: Session, client: Client, contacts: list[dict]) -> None:
    for contact in list(client.contacts):
        db.delete(contact)
    db.flush()
    for contact in contacts:
        db.add(
            ClientContact(
                client_id=client.id,
                name=contact["name"],
                phone=contact["phone"],
                cellphone=contact["cellphone"],
            ),
        )


def _duplicate_name(db: Session, client: Client) -> bool:
    stmt = select(func.count()).select_from(Client).where(
        func.lower(Client.name) == client.name.lower(),
        Client.id != client.id,
    )
    return bool(db.scalar(stmt))


_FORMULA_PREFIXES = ("=", "+", "-", "@", "\t", "\r")


def _csv_cell(value: object) -> str:
    text = "" if value is None else str(value)
    if text.startswith(_FORMULA_PREFIXES):
        return "'" + text
    return text


@router.get("/export.csv")
def export_clients_csv(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ))],
) -> StreamingResponse:
    rows = db.scalars(select(Client).order_by(Client.name)).all()
    buffer = io.StringIO()
    buffer.write("\ufeff")
    writer = csv.writer(buffer)
    writer.writerow(
        ["id", "nombre", "cedula", "email", "telefono", "celular", "ciudad", "pais", "nota"],
    )
    for client in rows:
        writer.writerow(
            [
                _csv_cell(client.id),
                _csv_cell(client.name),
                _csv_cell(client.cedula),
                _csv_cell(client.email),
                _csv_cell(client.phone),
                _csv_cell(client.cellphone),
                _csv_cell(client.city),
                _csv_cell(client.country),
                _csv_cell(client.note),
            ],
        )
    buffer.seek(0)
    return StreamingResponse(
        iter([buffer.getvalue()]),
        media_type="text/csv; charset=utf-8",
        headers={"Content-Disposition": 'attachment; filename="clientes.csv"'},
    )


@router.get("", response_model=ClientListOut)
def list_clients(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ))],
    q: str | None = None,
    updated_since: datetime | None = None,
    limit: int = Query(default=50, ge=1, le=200),
    offset: int = Query(default=0, ge=0),
) -> ClientListOut:
    stmt = select(Client).options(selectinload(Client.contacts))
    if q and q.strip():
        term = f"%{q.strip()}%"
        stmt = stmt.where(
            or_(
                Client.name.ilike(term),
                Client.cedula.ilike(term),
                Client.email.ilike(term),
                Client.phone.ilike(term),
                Client.cellphone.ilike(term),
            ),
        )
    if updated_since is not None:
        stmt = stmt.where(Client.updated_at > naive_utc(updated_since))

    total = db.scalar(select(func.count()).select_from(stmt.subquery())) or 0
    rows = db.scalars(stmt.order_by(Client.id.desc()).limit(limit).offset(offset)).all()
    return ClientListOut(
        items=[ClientOut.model_validate(row) for row in rows],
        total=total,
        limit=limit,
        offset=offset,
    )


@router.post("", response_model=ClientWriteOut, status_code=status.HTTP_201_CREATED)
def create_client(
    payload: ClientIn,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(ADD))],
) -> Response | Client:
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

    data = payload.model_dump(exclude={"contacts"})
    client = Client(**data)
    db.add(client)
    try:
        db.flush()
        _replace_contacts(db, client, [contact.model_dump() for contact in payload.contacts])
        db.flush()
        db.refresh(client)
        warnings = ["duplicate_name"] if _duplicate_name(db, client) else []
        body = ClientWriteOut(
            **ClientOut.model_validate(client).model_dump(),
            warnings=warnings,
        ).model_dump(mode="json")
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
            detail="Cédula duplicada o datos inválidos.",
        ) from exc
    except Exception:
        db.rollback()
        raise
    if cached is not None:
        return JSONResponse(status_code=cached.status_code, content=cached.body)
    return JSONResponse(status_code=status.HTTP_201_CREATED, content=body)


@router.get("/{client_id}", response_model=ClientOut)
def get_client(
    client_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ))],
) -> Client:
    return _get_client(db, client_id)


@router.patch("/{client_id}", response_model=ClientWriteOut)
def update_client(
    client_id: int,
    payload: ClientUpdate,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(CHANGE))],
) -> Response | Client:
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

    client = _get_client(db, client_id)
    data = payload.model_dump(exclude_unset=True)
    contacts = data.pop("contacts", None)
    _apply_fields(client, data)
    if contacts is not None:
        _replace_contacts(db, client, contacts)
        client.updated_at = datetime.now(UTC)
    try:
        db.flush()
        db.refresh(client)
        warnings = ["duplicate_name"] if _duplicate_name(db, client) else []
        body = ClientWriteOut(
            **ClientOut.model_validate(client).model_dump(),
            warnings=warnings,
        ).model_dump(mode="json")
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
            detail="Cédula duplicada o datos inválidos.",
        ) from exc
    except Exception:
        db.rollback()
        raise
    if cached is not None:
        return JSONResponse(status_code=cached.status_code, content=cached.body)
    return JSONResponse(status_code=status.HTTP_200_OK, content=body)


@router.get("/{client_id}/delete-check")
def client_delete_check(
    client_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ))],
) -> dict[str, int]:
    client = _get_client(db, client_id)
    animales = (
        db.scalar(select(func.count()).select_from(Animal).where(Animal.owner_id == client.id)) or 0
    )
    return {"animales": animales, "total": animales}


@router.delete("/{client_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_client(
    client_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(DELETE))],
) -> Response:
    client = _get_client(db, client_id)
    animales = (
        db.scalar(select(func.count()).select_from(Animal).where(Animal.owner_id == client.id)) or 0
    )
    if animales:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail=f"El cliente tiene {animales} animal(es) asociado(s): no se puede eliminar.",
        )
    db.delete(client)
    try:
        db.commit()
    except IntegrityError as exc:
        db.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="El cliente tiene facturas o animales asociados: no se puede eliminar.",
        ) from exc
    return Response(status_code=status.HTTP_204_NO_CONTENT)
