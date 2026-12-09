import json

from sqlalchemy import select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.models.idempotency import IdempotencyKey


def lookup(db: Session, key: str, user_id: int) -> tuple[int, dict] | None:
    row = db.scalar(
        select(IdempotencyKey).where(
            IdempotencyKey.key == key,
            IdempotencyKey.user_id == user_id,
        )
    )
    if row is None:
        return None
    return row.status_code, json.loads(row.response_body)


def remember(
    db: Session,
    *,
    key: str,
    user_id: int,
    method: str,
    path: str,
    status_code: int,
    body: dict,
) -> None:
    db.add(
        IdempotencyKey(
            key=key,
            user_id=user_id,
            method=method,
            path=path,
            status_code=status_code,
            response_body=json.dumps(body, ensure_ascii=False, default=str),
        ),
    )
    try:
        db.commit()
    except IntegrityError:
        db.rollback()
