from collections.abc import Callable
from datetime import UTC, datetime, time, timedelta
from typing import Annotated
from zoneinfo import ZoneInfo

from fastapi import APIRouter, Depends, HTTPException, Query, Request, Response, status
from fastapi.responses import JSONResponse
from sqlalchemy import func, or_, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.api.deps import require_permission
from app.api.v1.services import ADD_CONSULTATION, build_consultation
from app.core import idempotency
from app.core.appointment_access import filtro_visible_para, visible_para
from app.core.config import get_settings
from app.core.database import get_db
from app.core.datetimes import as_local, naive_utc, query_date
from app.core.errors import AppointmentOverlapError, DomainError
from app.core.slots import local_days, lock_days
from app.models.animal import Animal
from app.models.appointment import (
    BLOCKING_STATUSES,
    CLOSED_STATUSES,
    Appointment,
    AppointmentStatus,
)
from app.models.user import User
from app.schemas.appointments import (
    AppointmentIn,
    AppointmentListOut,
    AppointmentOut,
    AppointmentUpdate,
    DeleteResultOut,
    PulseOut,
    TransitionIn,
)
from app.schemas.services import AttendOut, ConsultationIn, ConsultationOut

router = APIRouter(prefix="/appointments", tags=["appointments"])

READ = "appointment.view_appointment"
ADD = "appointment.add_appointment"
CHANGE = "appointment.change_appointment"
DELETE = "appointment.delete_appointment"

MAX_SPAN_SECONDS = 24 * 3600


def _tz() -> ZoneInfo:
    return ZoneInfo(get_settings().timezone)


def _detalle_choque(conflict: Appointment) -> str:
    tz = _tz()
    inicio = as_local(conflict.start_at, tz)
    fin = as_local(conflict.end_at, tz)
    return (
        "El horario se superpone con otra cita de las "
        f"{inicio:%H:%M} a las {fin:%H:%M} ({conflict.status})."
    )


def _get_appointment(db: Session, appointment_id: int, user: User) -> Appointment:
    appointment = db.get(Appointment, appointment_id)
    # why: 404 y no 403 para no filtrar la existencia de citas de otro profesional.
    if appointment is None or not visible_para(user, appointment):
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Cita inexistente.")
    return appointment


def _assert_no_overlap(
    db: Session,
    *,
    start_at: datetime,
    end_at: datetime,
    professional_id: int | None,
    exclude_id: int | None = None,
) -> None:
    stmt = select(Appointment).where(
        Appointment.start_at < end_at,
        Appointment.end_at > start_at,
        Appointment.status.in_(BLOCKING_STATUSES),
    )
    if professional_id is not None:
        stmt = stmt.where(
            or_(
                Appointment.professional_id == professional_id,
                Appointment.professional_id.is_(None),
            ),
        )
    if exclude_id is not None:
        stmt = stmt.where(Appointment.id != exclude_id)
    conflict = db.scalar(stmt.limit(1))
    if conflict is not None:
        raise AppointmentOverlapError(_detalle_choque(conflict))


def _assert_animal(db: Session, animal_id: int) -> None:
    if db.get(Animal, animal_id) is None:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_ENTITY, "El animal indicado no existe.")


def _assert_professional(db: Session, professional_id: int | None) -> None:
    if professional_id is not None and db.get(User, professional_id) is None:
        raise HTTPException(
            status.HTTP_422_UNPROCESSABLE_ENTITY,
            "El profesional indicado no existe.",
        )


def _integrity_to_http(exc: IntegrityError) -> HTTPException | DomainError:
    code = getattr(exc.orig, "sqlstate", None) or getattr(exc.orig, "pgcode", None)
    detail = str(exc.orig).lower()
    if code == "23503" or "foreign key" in detail:
        return HTTPException(
            status.HTTP_422_UNPROCESSABLE_ENTITY,
            "El animal o profesional indicado no existe.",
        )
    if code == "23505" or "unique" in detail:
        return AppointmentOverlapError(
            "El horario ya está ocupado por otra cita activa con el mismo inicio.",
        )
    return HTTPException(status.HTTP_409_CONFLICT, "Datos inválidos para la cita.")


def _commit_or_integrity_error[T](db: Session, commit: Callable[[], T]) -> T:
    try:
        return commit()
    except IntegrityError as exc:
        db.rollback()
        raise _integrity_to_http(exc) from exc


@router.get("/pulse", response_model=PulseOut)
def pulse(
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(READ))],
    day: Annotated[datetime | None, Query(alias="date")] = None,
) -> PulseOut:
    tz = _tz()
    target = query_date(day, tz) if day else datetime.now(tz).date()
    start_local = datetime.combine(target, time.min, tzinfo=tz)
    start = naive_utc(start_local)
    end = naive_utc(start_local + timedelta(days=1))

    stmt = select(Appointment).where(
        Appointment.start_at < end,
        Appointment.end_at > start,
    )
    filtro = filtro_visible_para(user)
    if filtro is not None:
        stmt = stmt.where(filtro)
    rows = db.scalars(stmt).all()
    counts = {item.value: 0 for item in AppointmentStatus}
    for row in rows:
        counts[row.status] = counts.get(row.status, 0) + 1

    now = naive_utc(datetime.now(UTC))
    proximas_stmt = select(Appointment).where(
        Appointment.status.in_(BLOCKING_STATUSES),
        Appointment.status.notin_(
            (AppointmentStatus.ATTENDED.value, AppointmentStatus.IN_CONSULTATION.value),
        ),
        Appointment.start_at >= now,
        Appointment.start_at >= start,
        Appointment.start_at < end,
    )
    filtro = filtro_visible_para(user)
    if filtro is not None:
        proximas_stmt = proximas_stmt.where(filtro)
    proximas = db.scalars(proximas_stmt.order_by(Appointment.start_at).limit(8)).all()

    return PulseOut(
        date=target,
        counts=counts,
        next=[AppointmentOut.model_validate(row) for row in proximas],
    )


@router.get("", response_model=AppointmentListOut)
def list_appointments(
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(READ))],
    day: Annotated[datetime | None, Query(alias="date")] = None,
    view: str = Query(default="day", pattern="^(day|week)$"),
    status_filter: str | None = Query(default=None, alias="status"),
    professional_id: int | None = Query(default=None, ge=1),
    updated_since: datetime | None = None,
    limit: int = Query(default=100, ge=1, le=500),
    offset: int = Query(default=0, ge=0),
) -> AppointmentListOut:
    stmt = select(Appointment)
    if day is not None:
        ancla = query_date(day, _tz())
        # La agenda semanal del cliente va de lunes a domingo de la semana del ancla.
        inicio = ancla - timedelta(days=ancla.weekday()) if view == "week" else ancla
        span = timedelta(days=7 if view == "week" else 1)
        start_local = datetime.combine(inicio, time.min, tzinfo=_tz())
        stmt = stmt.where(
            Appointment.start_at < naive_utc(start_local + span),
            Appointment.end_at > naive_utc(start_local),
        )
    if status_filter:
        if status_filter not in {item.value for item in AppointmentStatus}:
            raise HTTPException(status.HTTP_422_UNPROCESSABLE_ENTITY, "Estado inválido.")
        stmt = stmt.where(Appointment.status == status_filter)
    if professional_id is not None:
        stmt = stmt.where(Appointment.professional_id == professional_id)
    filtro = filtro_visible_para(user)
    if filtro is not None:
        stmt = stmt.where(filtro)
    if updated_since is not None:
        stmt = stmt.where(Appointment.updated_at > naive_utc(updated_since))

    total = db.scalar(select(func.count()).select_from(stmt.subquery())) or 0
    rows = db.scalars(stmt.order_by(Appointment.start_at).limit(limit).offset(offset)).all()
    return AppointmentListOut(
        items=[AppointmentOut.model_validate(row) for row in rows],
        total=total,
        limit=limit,
        offset=offset,
    )


@router.post("", response_model=AppointmentOut, status_code=status.HTTP_201_CREATED)
def create_appointment(
    payload: AppointmentIn,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(ADD))],
) -> Response | Appointment:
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

    _assert_animal(db, payload.animal_id)
    _assert_professional(db, payload.professional_id)
    start = naive_utc(payload.start_at)
    end = naive_utc(payload.end_at)

    lock_days(db, local_days(payload.start_at, payload.end_at, get_settings().timezone))
    _assert_no_overlap(
        db,
        start_at=start,
        end_at=end,
        professional_id=payload.professional_id,
    )

    try:
        appointment = Appointment(
            animal_id=payload.animal_id,
            professional_id=payload.professional_id,
            consultation_type_name=payload.consultation_type_name,
            start_at=start,
            end_at=end,
            status=AppointmentStatus.PENDING.value,
            notes=payload.notes,
        )
        db.add(appointment)
        db.flush()
        db.refresh(appointment)
        body = AppointmentOut.model_validate(appointment).model_dump(mode="json")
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
        raise _integrity_to_http(exc) from exc
    except Exception:
        db.rollback()
        raise
    if cached is not None:
        return JSONResponse(status_code=cached.status_code, content=cached.body)
    return JSONResponse(status_code=status.HTTP_201_CREATED, content=body)


@router.get("/{appointment_id}", response_model=AppointmentOut)
def get_appointment(
    appointment_id: int,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(READ))],
) -> Appointment:
    return _get_appointment(db, appointment_id, user)


@router.patch("/{appointment_id}", response_model=AppointmentOut)
def update_appointment(
    appointment_id: int,
    payload: AppointmentUpdate,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(CHANGE))],
) -> Response | Appointment:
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

    appointment = _get_appointment(db, appointment_id, user)
    if appointment.status == AppointmentStatus.ATTENDED.value:
        raise DomainError(
            "No se puede modificar una cita atendida.",
            code="APPOINTMENT_ATTENDED_LOCKED",
        )

    data = payload.model_dump(exclude_unset=True)
    if "animal_id" in data:
        _assert_animal(db, data["animal_id"])
    if "professional_id" in data:
        _assert_professional(db, data["professional_id"])

    start = naive_utc(data.get("start_at", appointment.start_at))
    end = naive_utc(data.get("end_at", appointment.end_at))
    if end <= start:
        raise HTTPException(
            status.HTTP_422_UNPROCESSABLE_ENTITY,
            "La hora de fin debe ser posterior a la de inicio.",
        )
    if (end - start).total_seconds() > MAX_SPAN_SECONDS:
        raise HTTPException(
            status.HTTP_422_UNPROCESSABLE_ENTITY,
            "Una cita no puede durar más de 24 horas.",
        )

    if appointment.status not in CLOSED_STATUSES:
        lock_days(db, local_days(start, end, get_settings().timezone))
        _assert_no_overlap(
            db,
            start_at=start,
            end_at=end,
            professional_id=data.get("professional_id", appointment.professional_id),
            exclude_id=appointment.id,
        )

    try:
        for field, value in data.items():
            setattr(appointment, field, value)
        appointment.start_at = start
        appointment.end_at = end
        db.flush()
        db.refresh(appointment)
        body = AppointmentOut.model_validate(appointment).model_dump(mode="json")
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
        raise _integrity_to_http(exc) from exc
    except Exception:
        db.rollback()
        raise
    if cached is not None:
        return JSONResponse(status_code=cached.status_code, content=cached.body)
    return JSONResponse(status_code=status.HTTP_200_OK, content=body)


@router.post("/{appointment_id}/transition", response_model=AppointmentOut)
def transition_appointment(
    appointment_id: int,
    payload: TransitionIn,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(CHANGE))],
) -> Response | Appointment:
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

    appointment = _get_appointment(db, appointment_id, user)
    nuevo = payload.status
    previo = appointment.status

    if previo == AppointmentStatus.ATTENDED.value and nuevo != AppointmentStatus.ATTENDED.value:
        raise DomainError(
            "No se puede cambiar el estado de una cita atendida.",
            code="APPOINTMENT_ATTENDED_LOCKED",
        )
    if previo in CLOSED_STATUSES and nuevo != previo:
        raise DomainError(
            "Una cita cancelada o no-show no se reactiva: creá una cita nueva.",
            code="APPOINTMENT_CLOSED",
        )
    if nuevo == AppointmentStatus.ATTENDED.value and appointment.consultation_id is None:
        raise DomainError(
            "Para marcar la cita como atendida hace falta una consulta enlazada.",
            code="APPOINTMENT_REQUIRES_CONSULTATION",
        )

    if nuevo not in CLOSED_STATUSES:
        lock_days(db, local_days(appointment.start_at, appointment.end_at, get_settings().timezone))
        _assert_no_overlap(
            db,
            start_at=naive_utc(appointment.start_at),
            end_at=naive_utc(appointment.end_at),
            professional_id=appointment.professional_id,
            exclude_id=appointment.id,
        )

    try:
        appointment.status = nuevo
        db.flush()
        db.refresh(appointment)
        body = AppointmentOut.model_validate(appointment).model_dump(mode="json")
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
        cached = _commit_or_integrity_error(
            db,
            lambda: idempotency.commit_or_replay(
                db,
                key=key,
                user_id=user.id,
                method=request.method,
                path=request.url.path,
                request_hash=request_hash,
            ),
        )
    except IntegrityError as exc:
        db.rollback()
        raise _integrity_to_http(exc) from exc
    except Exception:
        db.rollback()
        raise
    if cached is not None:
        return JSONResponse(status_code=cached.status_code, content=cached.body)
    return JSONResponse(status_code=status.HTTP_200_OK, content=body)


@router.delete("/{appointment_id}", response_model=DeleteResultOut)
def delete_appointment(
    appointment_id: int,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(DELETE))],
) -> DeleteResultOut:
    """Borra la cita; si tiene consulta enlazada la conserva y la marca `cancelled`.

    why: el cliente Android declara AppointmentDeleteResultDto en este DELETE y
    no puede parsear un 204 sin cuerpo, así que la respuesta es siempre 200 con
    `result` (`deleted` o `cancelled`) — #40
    """
    appointment = _get_appointment(db, appointment_id, user)
    if appointment.status == AppointmentStatus.ATTENDED.value:
        raise DomainError(
            "No se puede eliminar una cita atendida.",
            code="APPOINTMENT_ATTENDED_LOCKED",
        )
    if appointment.consultation_id is not None:
        appointment.status = AppointmentStatus.CANCELLED.value
        db.commit()
        db.refresh(appointment)
        return DeleteResultOut(
            result="cancelled",
            appointment=AppointmentOut.model_validate(appointment),
        )

    db.delete(appointment)
    db.commit()
    return DeleteResultOut(result="deleted")


@router.post("/{appointment_id}/attend", response_model=AttendOut)
def attend_appointment(
    appointment_id: int,
    payload: ConsultationIn,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(ADD_CONSULTATION))],
) -> Response | AttendOut:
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

    stmt = select(Appointment).where(Appointment.id == appointment_id)
    if db.get_bind().dialect.name == "postgresql":
        stmt = stmt.with_for_update()
    appointment = db.scalar(stmt)
    if appointment is None or not visible_para(user, appointment):
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Cita inexistente.")
    if appointment.status == AppointmentStatus.ATTENDED.value:
        raise HTTPException(status.HTTP_409_CONFLICT, "La cita ya fue atendida.")
    if appointment.status in CLOSED_STATUSES:
        raise HTTPException(
            status.HTTP_409_CONFLICT,
            f"La cita está {appointment.status}: no se puede atender.",
        )
    if appointment.consultation_id is not None:
        raise HTTPException(
            status.HTTP_409_CONFLICT,
            "La cita ya tiene una consulta asociada.",
        )

    animal = db.get(Animal, appointment.animal_id)
    if animal is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Animal inexistente.")
    if payload.appointment_id is not None and payload.appointment_id != appointment.id:
        raise HTTPException(
            status.HTTP_422_UNPROCESSABLE_ENTITY,
            "La consulta no puede enlazarse a otra cita.",
        )

    try:
        consultation = build_consultation(
            db,
            animal,
            payload.model_copy(update={"appointment_id": appointment.id}),
            user,
        )
        db.refresh(appointment)
        db.refresh(consultation)
        body = AttendOut(
            appointment=AppointmentOut.model_validate(appointment),
            consultation=ConsultationOut.model_validate(consultation),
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
            status.HTTP_409_CONFLICT,
            "No se pudo atender la cita: ya tiene una consulta asociada.",
        ) from exc
    except Exception:
        db.rollback()
        raise
    if cached is not None:
        return JSONResponse(status_code=cached.status_code, content=cached.body)
    return JSONResponse(status_code=status.HTTP_200_OK, content=body)
