from datetime import UTC, datetime
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Query, Request, Response, status
from fastapi.responses import JSONResponse
from sqlalchemy import func, or_, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.api.deps import require_any_permission, require_permission
from app.core import idempotency
from app.core.clinical import today_local
from app.core.database import get_db
from app.core.datetimes import naive_utc
from app.core.documents import render_template_text
from app.core.errors import TemplateValidationError
from app.models.animal import Animal
from app.models.client import Client
from app.models.documents import TEMPLATE_TEXT, Template
from app.models.user import User
from app.schemas.documents import (
    TemplateIn,
    TemplateListOut,
    TemplateOut,
    TemplateRenderOut,
    TemplateUpdate,
)

router = APIRouter(prefix="/templates", tags=["templates"])

READ = "configuration.view_document"
ADD = "configuration.add_document"
CHANGE = "configuration.change_document"
DELETE = "configuration.delete_document"
ANIMAL_READ = "animal.view_animal"
CLIENT_READ = "client.view_client"


def _get_template(db: Session, template_id: int) -> Template:
    template = db.get(Template, template_id)
    if template is None or template.deleted_at is not None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Plantilla inexistente.",
        )
    return template


@router.get("", response_model=TemplateListOut)
def list_templates(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_any_permission(READ, ANIMAL_READ, CLIENT_READ))],
    q: str | None = None,
    kind: str | None = Query(default=None, pattern="^(text|file_descriptor)$"),
    updated_since: datetime | None = None,
    limit: int = Query(default=50, ge=1, le=200),
    offset: int = Query(default=0, ge=0),
) -> TemplateListOut:
    stmt = select(Template).where(Template.deleted_at.is_(None))
    if q and q.strip():
        term = f"%{q.strip()}%"
        stmt = stmt.where(
            or_(
                Template.name.ilike(term),
                Template.description.ilike(term),
            ),
        )
    if kind is not None:
        stmt = stmt.where(Template.kind == kind)
    if updated_since is not None:
        stmt = stmt.where(Template.updated_at > naive_utc(updated_since))

    total = db.scalar(select(func.count()).select_from(stmt.subquery())) or 0
    rows = db.scalars(stmt.order_by(Template.id.desc()).limit(limit).offset(offset)).all()
    return TemplateListOut(
        items=[TemplateOut.model_validate(row) for row in rows],
        total=total,
        limit=limit,
        offset=offset,
    )


@router.post("", response_model=TemplateOut, status_code=status.HTTP_201_CREATED)
def create_template(
    payload: TemplateIn,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(ADD))],
) -> Response | Template:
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

    template = Template(**payload.model_dump())
    db.add(template)
    try:
        db.flush()
        db.refresh(template)
        body = TemplateOut.model_validate(template).model_dump(mode="json")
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
            detail="Datos inválidos para la plantilla.",
        ) from exc
    except Exception:
        db.rollback()
        raise
    if cached is not None:
        return JSONResponse(status_code=cached.status_code, content=cached.body)
    return JSONResponse(status_code=status.HTTP_201_CREATED, content=body)


@router.get("/{template_id}", response_model=TemplateOut)
def get_template(
    template_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_any_permission(READ, ANIMAL_READ, CLIENT_READ))],
) -> Template:
    return _get_template(db, template_id)


@router.patch("/{template_id}", response_model=TemplateOut)
def update_template(
    template_id: int,
    payload: TemplateUpdate,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(CHANGE))],
) -> Response | Template:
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

    template = _get_template(db, template_id)
    changes = payload.model_dump(exclude_unset=True)
    final_kind = changes.get("kind", template.kind)
    final_text = changes.get("text", template.text)
    if final_kind == TEMPLATE_TEXT and not (final_text and final_text.strip()):
        raise TemplateValidationError("text es obligatorio cuando kind=text.")
    if final_kind != TEMPLATE_TEXT:
        changes["text"] = None
    for field, value in changes.items():
        setattr(template, field, value)
    try:
        db.flush()
        db.refresh(template)
        body = TemplateOut.model_validate(template).model_dump(mode="json")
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
            detail="Datos inválidos para la plantilla.",
        ) from exc
    except Exception:
        db.rollback()
        raise
    if cached is not None:
        return JSONResponse(status_code=cached.status_code, content=cached.body)
    return JSONResponse(status_code=status.HTTP_200_OK, content=body)


@router.delete("/{template_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_template(
    template_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(DELETE))],
) -> Response:
    template = _get_template(db, template_id)
    template.deleted_at = datetime.now(UTC)
    db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.get("/{template_id}/render", response_model=TemplateRenderOut)
def render_template(
    template_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_any_permission(READ, ANIMAL_READ, CLIENT_READ))],
    animal_id: int | None = Query(default=None, ge=1),
    client_id: int | None = Query(default=None, ge=1),
) -> TemplateRenderOut:
    template = _get_template(db, template_id)
    if template.kind != TEMPLATE_TEXT:
        raise TemplateValidationError("Solo las plantillas de tipo text se pueden renderizar.")

    animal: Animal | None = None
    client: Client | None = None
    if animal_id is not None:
        animal = db.get(Animal, animal_id)
        if animal is None:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Animal inexistente.")
    if client_id is not None:
        client = db.get(Client, client_id)
        if client is None:
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail="Cliente inexistente.",
            )
        if animal is not None and animal.owner_id != client.id:
            raise TemplateValidationError("El animal indicado pertenece a otro cliente.")
    elif animal is not None:
        client = animal.owner

    rendered, unresolved = render_template_text(
        template.text or "",
        client=client,
        animal=animal,
        fecha=today_local(),
    )
    return TemplateRenderOut(
        template_id=template.id,
        name=template.name,
        rendered=rendered,
        unresolved=unresolved,
    )
