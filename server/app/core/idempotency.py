import hashlib
import json
from dataclasses import dataclass

from fastapi import HTTPException, status
from sqlalchemy import select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.models.idempotency import IdempotencyKey

MAX_KEY_LENGTH = 64


@dataclass(frozen=True)
class Replay:
    status_code: int
    body: dict


def fingerprint(payload: dict) -> str:
    canonical = json.dumps(payload, sort_keys=True, separators=(",", ":"), default=str)
    return hashlib.sha256(canonical.encode()).hexdigest()


def _validate_key(key: str) -> str:
    """Normaliza y valida la clave: vacía o solo whitespace no identifica nada."""
    limpia = (key or "").strip()
    if not limpia:
        raise HTTPException(
            status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
            detail="Idempotency-Key no puede estar vacío.",
        )
    if len(limpia) > MAX_KEY_LENGTH:
        raise HTTPException(
            status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
            detail=f"Idempotency-Key no puede superar {MAX_KEY_LENGTH} caracteres.",
        )
    return limpia


def header_key(value: str | None) -> str | None:
    """Clave opcional del header: ausente es None; presente se valida (vacía → 422)."""
    if value is None:
        return None
    return _validate_key(value)


def replay(
    db: Session,
    *,
    key: str,
    user_id: int,
    method: str,
    path: str,
    request_hash: str,
) -> Replay | None:
    key = _validate_key(key)
    row = db.scalar(
        select(IdempotencyKey).where(
            IdempotencyKey.key == key,
            IdempotencyKey.user_id == user_id,
            IdempotencyKey.method == method,
            IdempotencyKey.path == path,
        )
    )
    if row is None:
        return None
    if row.request_hash != request_hash:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="La Idempotency-Key ya se usó con otro cuerpo en esta ruta.",
        )
    return Replay(row.status_code, json.loads(row.response_body))


def remember(
    db: Session,
    *,
    key: str,
    user_id: int,
    method: str,
    path: str,
    request_hash: str,
    status_code: int,
    body: dict,
    commit: bool = True,
) -> None:
    """Registra la clave; con `commit=False` la cierra quien ya controla la transacción."""
    key = _validate_key(key)
    db.add(
        IdempotencyKey(
            key=key,
            user_id=user_id,
            method=method,
            path=path,
            request_hash=request_hash,
            status_code=status_code,
            response_body=json.dumps(body, ensure_ascii=False, default=str),
        ),
    )
    if not commit:
        return
    try:
        db.commit()
    except IntegrityError:
        db.rollback()


def commit_or_replay(
    db: Session,
    *,
    key: str | None,
    user_id: int,
    method: str,
    path: str,
    request_hash: str,
) -> Replay | None:
    """Confirma la transacción; ante UNIQUE de idempotencia devuelve el replay.

    Si el choque no corresponde a una clave ya confirmada, propaga el
    `IntegrityError` original para que el endpoint lo traduzca a su conflicto.
    """
    try:
        db.commit()
    except IntegrityError:
        db.rollback()
        if key is None:
            raise
        cached = replay(
            db,
            key=key,
            user_id=user_id,
            method=method,
            path=path,
            request_hash=request_hash,
        )
        if cached is None:
            raise
        return cached
    return None
