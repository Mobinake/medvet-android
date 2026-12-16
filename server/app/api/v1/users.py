from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Query, Response, status
from sqlalchemy import delete, func, or_, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.api.deps import require_permission
from app.core.database import get_db
from app.core.security import hash_password
from app.models.security import RefreshToken
from app.models.user import User, UserRole
from app.schemas.users import (
    AdminPasswordChange,
    UserAdminOut,
    UserCreate,
    UserListOut,
    UserUpdate,
)

router = APIRouter(prefix="/users", tags=["users"])


def _get_target(db: Session, user_id: int) -> User:
    user = db.get(User, user_id)
    if user is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Usuario inexistente.",
        )
    return user


def _is_privileged(user: User) -> bool:
    return user.role == UserRole.ADMIN.value


def _assert_manageable(editor: User, target: User) -> None:
    """Un editor sin privilegios no puede tocar cuentas con privilegios ajenas."""
    if target.id != editor.id and _is_privileged(target) and not _is_privileged(editor):
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="No podés modificar una cuenta con privilegios.",
        )


def _assert_can_assign_role(editor: User, role: UserRole) -> None:
    if role == UserRole.ADMIN and not _is_privileged(editor):
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Solo un administrador puede crear o promover cuentas admin.",
        )


def _assert_username_free(db: Session, username: str, exclude_id: int | None = None) -> None:
    stmt = select(User.id).where(User.username == username)
    if exclude_id is not None:
        stmt = stmt.where(User.id != exclude_id)
    if db.scalar(stmt) is not None:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="El nombre de usuario ya está en uso.",
        )


def _assert_email_free(db: Session, email: str | None, exclude_id: int | None = None) -> None:
    if email is None:
        return
    stmt = select(User.id).where(func.lower(User.email) == email)
    if exclude_id is not None:
        stmt = stmt.where(User.id != exclude_id)
    if db.scalar(stmt) is not None:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="El email ya está en uso.",
        )


def _inactive_username(db: Session, user: User) -> str:
    base = f"inactivo_{user.id}_{user.username[:80]}"[:150]
    candidate = base
    suffix = 1
    while db.scalar(select(User.id).where(User.username == candidate)) is not None:
        candidate = f"{base[:146]}_{suffix}"
        suffix += 1
    return candidate


def _revoke_refresh_tokens(db: Session, user_id: int) -> None:
    db.execute(delete(RefreshToken).where(RefreshToken.user_id == user_id))


@router.get("", response_model=UserListOut)
def list_users(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission("custom_user.view_user"))],
    q: str | None = None,
    inactivos: int = 0,
    limit: int = Query(50, ge=1, le=200),
    offset: int = Query(0, ge=0),
) -> UserListOut:
    stmt = select(User)
    if not inactivos:
        stmt = stmt.where(User.is_active.is_(True))
    if q and q.strip():
        term = f"%{q.strip()}%"
        stmt = stmt.where(
            or_(
                User.username.ilike(term),
                User.email.ilike(term),
                User.full_name.ilike(term),
            )
        )

    total = db.scalar(select(func.count()).select_from(stmt.subquery())) or 0
    rows = db.scalars(stmt.order_by(User.username).limit(limit).offset(offset)).all()
    return UserListOut(
        items=[UserAdminOut.model_validate(row) for row in rows],
        total=total,
        limit=limit,
        offset=offset,
    )


@router.post("", response_model=UserAdminOut, status_code=status.HTTP_201_CREATED)
def create_user(
    payload: UserCreate,
    db: Annotated[Session, Depends(get_db)],
    editor: Annotated[User, Depends(require_permission("custom_user.add_user"))],
) -> User:
    _assert_can_assign_role(editor, payload.role)
    _assert_username_free(db, payload.username)
    _assert_email_free(db, payload.email)

    user = User(
        username=payload.username,
        email=payload.email,
        full_name=payload.full_name.strip(),
        hashed_password=hash_password(payload.password),
        role=payload.role.value,
        is_active=True,
    )
    db.add(user)
    try:
        db.commit()
    except IntegrityError as exc:
        db.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Usuario o email duplicado.",
        ) from exc
    db.refresh(user)
    return user


@router.get("/{user_id}", response_model=UserAdminOut)
def get_user(
    user_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission("custom_user.view_user"))],
) -> User:
    return _get_target(db, user_id)


@router.patch("/{user_id}", response_model=UserAdminOut)
def update_user(
    user_id: int,
    payload: UserUpdate,
    db: Annotated[Session, Depends(get_db)],
    editor: Annotated[User, Depends(require_permission("custom_user.change_user"))],
) -> User:
    target = _get_target(db, user_id)
    _assert_manageable(editor, target)

    data = payload.model_dump(exclude_unset=True)
    if "username" in data and data["username"] is not None:
        _assert_username_free(db, data["username"], exclude_id=target.id)
        target.username = data["username"]
    if "email" in data:
        _assert_email_free(db, data["email"], exclude_id=target.id)
        target.email = data["email"]
    if "full_name" in data and data["full_name"] is not None:
        target.full_name = data["full_name"].strip()
    if "role" in data and data["role"] is not None:
        new_role = data["role"]
        _assert_can_assign_role(editor, new_role)
        if not _is_privileged(editor) and new_role.value != target.role:
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="Solo un administrador puede cambiar roles.",
            )
        if target.id == editor.id and new_role != UserRole.ADMIN and _is_privileged(editor):
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail="No podés quitarte el rol admin a vos mismo.",
            )
        if new_role.value != target.role:
            target.token_version += 1
            _revoke_refresh_tokens(db, target.id)
        target.role = new_role.value

    try:
        db.commit()
    except IntegrityError as exc:
        db.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Usuario o email duplicado.",
        ) from exc
    db.refresh(target)
    return target


@router.delete("/{user_id}", status_code=status.HTTP_204_NO_CONTENT)
def deactivate_user(
    user_id: int,
    db: Annotated[Session, Depends(get_db)],
    editor: Annotated[User, Depends(require_permission("custom_user.change_user"))],
) -> Response:
    target = _get_target(db, user_id)
    if target.id == editor.id:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="No podés desactivar tu propia cuenta.",
        )
    _assert_manageable(editor, target)
    if not target.is_active:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="El usuario ya está inactivo.",
        )

    target.inactive_username = target.username
    target.username = _inactive_username(db, target)
    target.is_active = False
    target.token_version += 1
    _revoke_refresh_tokens(db, target.id)
    db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.post("/{user_id}/activate", response_model=UserAdminOut)
def activate_user(
    user_id: int,
    db: Annotated[Session, Depends(get_db)],
    editor: Annotated[User, Depends(require_permission("custom_user.change_user"))],
) -> User:
    target = _get_target(db, user_id)
    _assert_manageable(editor, target)
    if target.is_active:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="El usuario ya está activo.",
        )

    if target.inactive_username:
        taken = db.scalar(
            select(User.id).where(
                User.username == target.inactive_username,
                User.id != target.id,
            )
        )
        if taken is not None:
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail="El nombre de usuario original ya está en uso.",
            )
        target.username = target.inactive_username
        target.inactive_username = ""

    target.is_active = True
    try:
        db.commit()
    except IntegrityError as exc:
        db.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="El nombre de usuario original ya está en uso.",
        ) from exc
    db.refresh(target)
    return target


@router.post("/{user_id}/password", status_code=status.HTTP_204_NO_CONTENT)
def admin_change_password(
    user_id: int,
    payload: AdminPasswordChange,
    db: Annotated[Session, Depends(get_db)],
    editor: Annotated[User, Depends(require_permission("custom_user.change_user"))],
) -> Response:
    target = _get_target(db, user_id)
    _assert_manageable(editor, target)
    target.hashed_password = hash_password(payload.new_password)
    target.token_version += 1
    _revoke_refresh_tokens(db, target.id)
    db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)
