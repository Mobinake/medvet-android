import hashlib
from datetime import UTC, date, datetime
from pathlib import Path
from typing import Annotated
from uuid import uuid4

from fastapi import (
    APIRouter,
    Depends,
    File,
    Form,
    HTTPException,
    Query,
    Request,
    Response,
    UploadFile,
    status,
)
from fastapi.responses import FileResponse, JSONResponse
from sqlalchemy import func, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.api.deps import require_any_permission
from app.core import idempotency
from app.core.database import get_db
from app.core.datetimes import naive_utc
from app.core.documents import (
    MAX_DOCUMENT_BYTES,
    documents_dir,
    safe_download_name,
    validate_document_upload,
)
from app.core.errors import DocumentValidationError
from app.models.animal import Animal
from app.models.client import Client
from app.models.documents import TEMPLATE_FILE_DESCRIPTOR, Document, Template
from app.models.user import User
from app.schemas.documents import DocumentListOut, DocumentOut, DocumentUpdate

router = APIRouter(prefix="/documents", tags=["documents"])

READ_ANIMAL = "animal.view_animal"
READ_CLIENT = "client.view_client"
WRITE_ANIMAL = "animal.change_animal"
WRITE_CLIENT = "client.change_client"


def _get_document(db: Session, document_id: int) -> Document:
    document = db.get(Document, document_id)
    if document is None or document.deleted_at is not None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Documento inexistente.",
        )
    return document


def _get_template_for_document(db: Session, template_id: int) -> Template:
    template = db.get(Template, template_id)
    if template is None or template.deleted_at is not None:
        raise DocumentValidationError("La plantilla indicada no existe.")
    if template.kind != TEMPLATE_FILE_DESCRIPTOR:
        raise DocumentValidationError("La plantilla indicada no es un descriptor de archivo.")
    return template


def _resolve_scope(
    db: Session,
    *,
    animal_id: int | None,
    client_id: int | None,
    template_id: int | None,
) -> tuple[Animal | None, Client | None, Template | None]:
    if animal_id is None and client_id is None:
        raise DocumentValidationError("Debe indicar animal_id o client_id.")

    animal: Animal | None = None
    client: Client | None = None
    if animal_id is not None:
        animal = db.get(Animal, animal_id)
        if animal is None:
            raise DocumentValidationError("El animal indicado no existe.")
    if client_id is not None:
        client = db.get(Client, client_id)
        if client is None:
            raise DocumentValidationError("El cliente indicado no existe.")
        if animal is not None and animal.owner_id != client.id:
            raise DocumentValidationError("El animal indicado pertenece a otro cliente.")
    elif animal is not None:
        client = db.get(Client, animal.owner_id)

    template: Template | None = None
    if template_id is not None:
        template = _get_template_for_document(db, template_id)
    return animal, client, template


@router.get("", response_model=DocumentListOut)
def list_documents(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[
        User,
        Depends(require_any_permission(READ_ANIMAL, READ_CLIENT)),
    ],
    animal_id: int | None = Query(default=None, ge=1),
    client_id: int | None = Query(default=None, ge=1),
    template_id: int | None = Query(default=None, ge=1),
    q: str | None = None,
    updated_since: datetime | None = None,
    limit: int = Query(default=50, ge=1, le=200),
    offset: int = Query(default=0, ge=0),
) -> DocumentListOut:
    stmt = select(Document).where(Document.deleted_at.is_(None))
    if animal_id is not None:
        stmt = stmt.where(Document.animal_id == animal_id)
    if client_id is not None:
        stmt = stmt.where(Document.client_id == client_id)
    if template_id is not None:
        stmt = stmt.where(Document.template_id == template_id)
    if q and q.strip():
        stmt = stmt.where(Document.name.ilike(f"%{q.strip()}%"))
    if updated_since is not None:
        stmt = stmt.where(Document.updated_at > naive_utc(updated_since))

    total = db.scalar(select(func.count()).select_from(stmt.subquery())) or 0
    rows = db.scalars(stmt.order_by(Document.id.desc()).limit(limit).offset(offset)).all()
    return DocumentListOut(
        items=[DocumentOut.model_validate(row) for row in rows],
        total=total,
        limit=limit,
        offset=offset,
    )


@router.post("", response_model=DocumentOut, status_code=status.HTTP_201_CREATED)
def create_document(
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_any_permission(WRITE_ANIMAL, WRITE_CLIENT))],
    name: Annotated[str, Form(min_length=1, max_length=255)],
    file: Annotated[UploadFile, File()],
    animal_id: Annotated[int | None, Form(ge=1)] = None,
    client_id: Annotated[int | None, Form(ge=1)] = None,
    template_id: Annotated[int | None, Form(ge=1)] = None,
    expiry_date: Annotated[date | None, Form()] = None,
) -> Response:
    key = idempotency.header_key(request.headers.get("Idempotency-Key"))
    contenido = file.file.read(MAX_DOCUMENT_BYTES + 1)
    mime_type, extension = validate_document_upload(
        file.filename or "",
        file.content_type,
        contenido,
    )
    clean_name = name.strip()
    if not clean_name:
        raise DocumentValidationError("El nombre del documento no puede ser vacío.")
    animal, client, template = _resolve_scope(
        db,
        animal_id=animal_id,
        client_id=client_id,
        template_id=template_id,
    )

    request_hash = idempotency.fingerprint(
        {
            "name": clean_name,
            "animal_id": animal.id if animal is not None else None,
            "client_id": client.id if client is not None else None,
            "template_id": template.id if template is not None else None,
            "expiry_date": expiry_date.isoformat() if expiry_date is not None else None,
            "sha256": hashlib.sha256(contenido).hexdigest(),
        },
    )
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

    storage_name = f"{uuid4().hex}.{extension}"
    destino = documents_dir() / storage_name
    destino.parent.mkdir(parents=True, exist_ok=True)
    destino.write_bytes(contenido)
    document = Document(
        animal_id=animal.id if animal is not None else None,
        client_id=client.id if client is not None else None,
        template_id=template.id if template is not None else None,
        name=clean_name,
        mime_type=mime_type,
        file_size=len(contenido),
        storage_name=storage_name,
        expiry_date=expiry_date,
    )
    db.add(document)
    try:
        db.flush()
        db.refresh(document)
        body = DocumentOut.model_validate(document).model_dump(mode="json")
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
        destino.unlink(missing_ok=True)
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Datos inválidos para el documento.",
        ) from exc
    except Exception:
        db.rollback()
        destino.unlink(missing_ok=True)
        raise
    if cached is not None:
        destino.unlink(missing_ok=True)
        return JSONResponse(status_code=cached.status_code, content=cached.body)
    return JSONResponse(status_code=status.HTTP_201_CREATED, content=body)


@router.get("/{document_id}", response_model=DocumentOut)
def get_document(
    document_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[
        User,
        Depends(require_any_permission(READ_ANIMAL, READ_CLIENT)),
    ],
) -> Document:
    return _get_document(db, document_id)


@router.get("/{document_id}/download")
def download_document(
    document_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[
        User,
        Depends(require_any_permission(READ_ANIMAL, READ_CLIENT)),
    ],
) -> FileResponse:
    document = _get_document(db, document_id)
    storage_name = document.storage_name or ""
    ruta = documents_dir() / storage_name
    if (
        not storage_name
        or Path(storage_name).name != storage_name
        or not ruta.is_file()
    ):
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="El archivo del documento no está disponible en el servidor.",
        )
    extension = Path(storage_name).suffix.lstrip(".").lower() or "bin"
    filename = safe_download_name(document.name, extension)
    return FileResponse(ruta, media_type=document.mime_type, filename=filename)


@router.patch("/{document_id}", response_model=DocumentOut)
def update_document(
    document_id: int,
    payload: DocumentUpdate,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_any_permission(WRITE_ANIMAL, WRITE_CLIENT))],
) -> Response | Document:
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

    document = _get_document(db, document_id)
    changes = payload.model_dump(exclude_unset=True)
    if changes.get("template_id") is not None:
        _get_template_for_document(db, changes["template_id"])
    for field, value in changes.items():
        setattr(document, field, value)
    try:
        db.flush()
        db.refresh(document)
        body = DocumentOut.model_validate(document).model_dump(mode="json")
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
            detail="Datos inválidos para el documento.",
        ) from exc
    except Exception:
        db.rollback()
        raise
    if cached is not None:
        return JSONResponse(status_code=cached.status_code, content=cached.body)
    return JSONResponse(status_code=status.HTTP_200_OK, content=body)


@router.delete("/{document_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_document(
    document_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_any_permission(WRITE_ANIMAL, WRITE_CLIENT))],
) -> Response:
    document = _get_document(db, document_id)
    document.deleted_at = datetime.now(UTC)
    db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)
