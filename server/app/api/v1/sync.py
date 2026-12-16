import base64
import json
from datetime import UTC, datetime
from typing import Annotated

from fastapi import APIRouter, Depends, Header, HTTPException, Request, status
from fastapi.responses import JSONResponse
from pydantic import BaseModel, ValidationError
from sqlalchemy import select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session, selectinload

from app.api.deps import require_any_permission
from app.api.v1.services import (
    ADD_CONSULTATION,
    ADD_EXAM,
    ADD_VACCINE,
    CHANGE_CONSULTATION,
    CHANGE_EXAM,
    CHANGE_VACCINE,
    READ_CONSULTATION,
    READ_EXAM,
    READ_VACCINE,
    _assert_appointment_ref,
    _assert_consultation_ref,
    _invalid,
    _load_exam_names,
    assert_vacuna_para_especie,
    build_consultation,
    build_exam,
    build_vaccine,
    calcular_refuerzo,
    costo_examen,
    tipo_consulta,
    tipo_vacuna,
)
from app.core import idempotency
from app.core.database import get_db
from app.core.datetimes import iso_utc, naive_utc
from app.core.permissions import has_permission
from app.models.animal import Animal
from app.models.service import Consultation, Exam, Service, Vaccine
from app.models.user import User
from app.schemas.services import (
    ConsultationIn,
    ConsultationOut,
    ExamIn,
    ExamOut,
    SyncOperationIn,
    SyncPullIn,
    SyncPullOut,
    SyncPushIn,
    SyncPushOut,
    SyncResultOut,
    VaccineIn,
    VaccineOut,
)

router = APIRouter(prefix="/sync", tags=["sync"])

PULL_PERMISSIONS = (READ_CONSULTATION, READ_VACCINE, READ_EXAM)
CREATE_PERMISSIONS = {
    "consultation": ADD_CONSULTATION,
    "vaccine": ADD_VACCINE,
    "exam": ADD_EXAM,
}
UPDATE_PERMISSIONS = {
    "consultation": CHANGE_CONSULTATION,
    "vaccine": CHANGE_VACCINE,
    "exam": CHANGE_EXAM,
}
PUSH_PERMISSIONS = (*CREATE_PERMISSIONS.values(), *UPDATE_PERMISSIONS.values())

ENTITY_MODELS: dict[str, type[Service]] = {
    "consultation": Consultation,
    "vaccine": Vaccine,
    "exam": Exam,
}
ENTITY_SCHEMAS: dict[str, type[BaseModel]] = {
    "consultation": ConsultationIn,
    "vaccine": VaccineIn,
    "exam": ExamIn,
}
BUILDERS = {
    "consultation": build_consultation,
    "vaccine": build_vaccine,
    "exam": build_exam,
}


def _detalle_validacion(exc: ValidationError) -> str:
    primero = exc.errors()[0]
    campo = ".".join(str(item) for item in primero.get("loc", ())) or "payload"
    return f"payload inválido: {campo}: {primero.get('msg')}"


def _parse_version(value: object) -> datetime | None:
    if value is None:
        return None
    texto = str(value).strip()
    if not texto:
        return None
    try:
        return naive_utc(datetime.fromisoformat(texto.replace("Z", "+00:00")))
    except ValueError:
        return None


def _misma_version(cliente: datetime, servidor: datetime) -> bool:
    return naive_utc(cliente) == naive_utc(servidor)


def _payload_actual(entity: Service, op: SyncOperationIn) -> dict:
    if op.entity == "consultation":
        base = {campo: getattr(entity, campo) for campo in ConsultationIn.model_fields}
    elif op.entity == "vaccine":
        base = {campo: getattr(entity, campo) for campo in VaccineIn.model_fields}
    else:
        base = {
            "exam_name_ids": [row.id for row in entity.exam_names],
            "exam_type": entity.exam_type,
            "exam_in_consultation_id": entity.exam_in_consultation_id,
            "date": entity.date,
            "note": entity.note,
        }
    campos = ENTITY_SCHEMAS[op.entity].model_fields
    base.update({clave: valor for clave, valor in op.payload.items() if clave in campos})
    return base


def _servicio_cobrado(entity: Service) -> bool:
    return bool(entity.payment_id is not None or entity.invoice_id is not None or entity.paid)


def _aplicar_consulta(
    db: Session,
    entity: Consultation,
    data: ConsultationIn,
    user: User,
) -> None:
    """Aplica un update recalculando el costo desde el catálogo (nunca del cliente)."""
    if data.date is None:
        raise _invalid("La fecha de la consulta no puede ser nula.")
    cobrado = _servicio_cobrado(entity)
    if cobrado and data.consultation_type_id != entity.consultation_type_id:
        raise _invalid(
            "El servicio está pagado o cobrado: no se puede modificar el tipo de consulta.",
        )
    consultation_type = tipo_consulta(db, data.consultation_type_id)
    _assert_appointment_ref(
        db,
        entity.animal,
        data.appointment_id,
        user,
        permitir_consultation_id=entity.id,
    )
    if data.appointment_id != entity.appointment_id:
        raise _invalid("No se puede reasignar la cita de una consulta existente.")
    for campo in ConsultationIn.model_fields:
        setattr(entity, campo, getattr(data, campo))
    if not cobrado:
        entity.service_cost = consultation_type.price


def _aplicar_vacuna(db: Session, entity: Vaccine, data: VaccineIn) -> None:
    if data.date is None:
        raise _invalid("La fecha de la vacuna no puede ser nula.")
    cobrado = _servicio_cobrado(entity)
    if cobrado and data.vaccine_type_id != entity.vaccine_type_id:
        raise _invalid(
            "El servicio está pagado o cobrado: no se puede modificar el tipo de vacuna.",
        )
    vaccine_type = tipo_vacuna(db, data.vaccine_type_id)
    assert_vacuna_para_especie(vaccine_type, entity.animal)
    _assert_consultation_ref(db, entity.animal, data.vaccine_in_consultation_id)

    frecuencia = data.booster_frequency or entity.booster_frequency
    booster = calcular_refuerzo(data.date, frecuencia, data.booster)
    entity.vaccine_type_id = vaccine_type.id
    if not cobrado:
        entity.service_cost = vaccine_type.price
    entity.date = data.date
    entity.vaccine_in_consultation_id = data.vaccine_in_consultation_id
    entity.lot = data.lot
    entity.booster_frequency = frecuencia
    entity.booster = booster
    entity.note = data.note


def _aplicar_examen(db: Session, entity: Exam, data: ExamIn) -> None:
    if data.date is None:
        raise _invalid("La fecha del examen no puede ser nula.")
    exam_names = _load_exam_names(db, data.exam_name_ids)
    cobrado = _servicio_cobrado(entity)
    if (
        cobrado
        and {row.id for row in exam_names} != {row.id for row in entity.exam_names}
    ):
        raise _invalid(
            "El servicio está pagado o cobrado: no se puede modificar el listado de exámenes.",
        )
    if cobrado and data.exam_type != entity.exam_type:
        raise _invalid(
            "El servicio está pagado o cobrado: no se puede modificar el tipo de examen.",
        )
    _assert_consultation_ref(db, entity.animal, data.exam_in_consultation_id)

    entity.exam_names = exam_names
    entity.exam_type = data.exam_type
    if not cobrado:
        entity.service_cost = costo_examen(exam_names, data.exam_type)
    entity.exam_in_consultation_id = data.exam_in_consultation_id
    entity.date = data.date
    entity.note = data.note


def _rechazado(op: SyncOperationIn, detalle: str) -> SyncResultOut:
    return SyncResultOut(local_id=op.local_id, status="rejected", detail=detalle)


def _crear(db: Session, animal: Animal, op: SyncOperationIn, user: User) -> SyncResultOut:
    """Crea sin commitear: la transacción y la idempotencia las cierra `sync_push`.

    why: `created_at`/`updated_at` son autoritativos del servidor; los del cliente
    se ignoran para que el delta sync multi-dispositivo no viaje al pasado (#46).
    """
    schema = ENTITY_SCHEMAS[op.entity].model_validate(op.payload)
    if op.entity == "consultation":
        entidad = build_consultation(db, animal, schema, user)
    else:
        entidad = BUILDERS[op.entity](db, animal, schema)
    db.flush()
    return SyncResultOut(local_id=op.local_id, status="applied", server_id=entidad.id)


def _actualizar(
    db: Session,
    animal: Animal,
    op: SyncOperationIn,
    user: User,
) -> SyncResultOut:
    if op.server_id is None:
        return _rechazado(op, "server_id es obligatorio para actualizar un registro.")
    entidad = db.get(ENTITY_MODELS[op.entity], op.server_id)
    if entidad is None:
        return _rechazado(op, "El registro indicado no existe en el servidor.")
    if entidad.animal_id != animal.id:
        return _rechazado(op, "El registro indicado pertenece a otro animal.")

    esperado = op.payload.get("updated_at")
    if esperado is not None:
        version_cliente = _parse_version(esperado)
        if version_cliente is None:
            return _rechazado(op, "updated_at inválido: usar ISO-8601.")
        if not _misma_version(version_cliente, entidad.updated_at):
            return SyncResultOut(
                local_id=op.local_id,
                status="conflict",
                server_id=entidad.id,
                detail=(
                    "El registro cambió en el servidor: "
                    f"updated_at {iso_utc(entidad.updated_at)}."
                ),
            )

    data = ENTITY_SCHEMAS[op.entity].model_validate(_payload_actual(entidad, op))
    if op.entity == "consultation":
        _aplicar_consulta(db, entidad, data, user)
    elif op.entity == "vaccine":
        _aplicar_vacuna(db, entidad, data)
    else:
        _aplicar_examen(db, entidad, data)

    db.flush()
    return SyncResultOut(local_id=op.local_id, status="applied", server_id=entidad.id)


def _aplicar_operacion(db: Session, user: User, op: SyncOperationIn) -> SyncResultOut:
    permiso = (CREATE_PERMISSIONS if op.op == "create" else UPDATE_PERMISSIONS)[op.entity]
    if not has_permission(user.role, permiso):
        return _rechazado(op, f"Permiso insuficiente: {permiso}.")

    animal = db.get(Animal, op.animal_id)
    if animal is None:
        return _rechazado(op, "Animal inexistente.")

    # why: las validaciones corren ANTES de tocar la entidad, así un rechazo no
    # deja cambios pendientes; un IntegrityError real (carrera) sube al endpoint,
    # que revierte el lote entero — nunca un 500 con datos a medio commitear (#46).
    try:
        if op.op == "create":
            return _crear(db, animal, op, user)
        return _actualizar(db, animal, op, user)
    except HTTPException as exc:
        return _rechazado(op, str(exc.detail))
    except ValidationError as exc:
        return _rechazado(op, _detalle_validacion(exc))


def _codificar_cursor(estado: dict) -> str:
    crudo = json.dumps(estado, sort_keys=True, separators=(",", ":"))
    return base64.urlsafe_b64encode(crudo.encode()).decode().rstrip("=")


def _decodificar_cursor(token: str | None) -> dict:
    if not token:
        return {}
    try:
        relleno = "=" * (-len(token) % 4)
        estado = json.loads(base64.urlsafe_b64decode(token + relleno))
    except ValueError as exc:
        raise _invalid("cursor inválido.") from exc
    if not isinstance(estado, dict):
        raise _invalid("cursor inválido.")
    return estado


def _marca_cursor(estado: dict, clave: str) -> tuple[datetime, int] | None:
    marca = (estado.get("after") or {}).get(clave)
    if marca is None:
        return None
    if not isinstance(marca, list) or len(marca) != 2:
        raise _invalid("cursor inválido.")
    momento = _parse_version(marca[0])
    if momento is None or not isinstance(marca[1], int):
        raise _invalid("cursor inválido.")
    return momento, marca[1]


def _filas_paginadas(
    db: Session,
    stmt,
    modelo: type[Service],
    *,
    limite: int | None,
    marca: tuple[datetime, int] | None,
) -> tuple[list, bool]:
    """Orden estable `(updated_at, id)` con corte por cursor; devuelve filas y si hay más."""
    if marca is not None:
        momento, ultimo_id = marca
        stmt = stmt.where(
            (modelo.updated_at > momento)
            | ((modelo.updated_at == momento) & (modelo.id > ultimo_id))
        )
    stmt = stmt.order_by(modelo.updated_at, modelo.id)
    if limite is not None:
        stmt = stmt.limit(limite + 1)
    filas = list(db.scalars(stmt).all())
    if limite is None or len(filas) <= limite:
        return filas, False
    return filas[:limite], True


@router.post("/pull", response_model=SyncPullOut)
def sync_pull(
    payload: SyncPullIn,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_any_permission(*PULL_PERMISSIONS))],
) -> SyncPullOut:
    """Delta pull clínico.

    Contrato compatible con la app Android actual: mismas claves de siempre
    (`server_time`, `consultations`, `vaccines`, `exams`). `limit` y `cursor` son
    opcionales y `next_cursor` solo aparece cuando queda otra página, así que un
    cliente que no los envía sigue recibiendo el volcado completo.

    - `server_time` se captura DESPUÉS de las tres consultas SQL: todo lo ya
      visible en la transacción tiene `updated_at` menor o igual y cualquier
      cambio posterior entra en el próximo pull.
    - `limit` acota cada colección (no el total) y el orden es `(updated_at, id)`.
    - `cursor` es opaco; al enviarlo se ignora `since` porque el cursor ya lleva
      el corte de la página anterior.
    - Cada colección se consulta solo si el rol tiene su permiso de lectura.
    """
    estado = _decodificar_cursor(payload.cursor)
    if payload.cursor:
        since = _parse_version(estado.get("since"))
    else:
        since = naive_utc(payload.since) if payload.since is not None else None

    def _base(modelo: type[Service]):
        stmt = select(modelo)
        if since is not None:
            stmt = stmt.where(modelo.updated_at > since)
        if payload.animal_id is not None:
            stmt = stmt.where(modelo.animal_id == payload.animal_id)
        return stmt

    if has_permission(user.role, READ_CONSULTATION):
        consultas, mas_consultas = _filas_paginadas(
            db,
            _base(Consultation).options(selectinload(Consultation.consultation_type)),
            Consultation,
            limite=payload.limit,
            marca=_marca_cursor(estado, "consultation"),
        )
    else:
        consultas, mas_consultas = [], False

    if has_permission(user.role, READ_VACCINE):
        vacunas, mas_vacunas = _filas_paginadas(
            db,
            _base(Vaccine).options(selectinload(Vaccine.vaccine_type)),
            Vaccine,
            limite=payload.limit,
            marca=_marca_cursor(estado, "vaccine"),
        )
    else:
        vacunas, mas_vacunas = [], False

    if has_permission(user.role, READ_EXAM):
        examenes, mas_examenes = _filas_paginadas(
            db,
            _base(Exam).options(selectinload(Exam.exam_names)),
            Exam,
            limite=payload.limit,
            marca=_marca_cursor(estado, "exam"),
        )
    else:
        examenes, mas_examenes = [], False

    server_time = datetime.now(UTC)
    next_cursor = None
    if mas_consultas or mas_vacunas or mas_examenes:
        previas = estado.get("after") or {}
        marcas: dict[str, list] = {}
        for clave, filas in (
            ("consultation", consultas),
            ("vaccine", vacunas),
            ("exam", examenes),
        ):
            if filas:
                marcas[clave] = [iso_utc(filas[-1].updated_at), filas[-1].id]
            elif previas.get(clave) is not None:
                marcas[clave] = previas[clave]
        next_cursor = _codificar_cursor(
            {
                "since": iso_utc(since) if since is not None else None,
                "after": marcas,
            }
        )

    return SyncPullOut(
        server_time=server_time,
        consultations=[ConsultationOut.model_validate(row) for row in consultas],
        vaccines=[VaccineOut.model_validate(row) for row in vacunas],
        exams=[ExamOut.model_validate(row) for row in examenes],
        next_cursor=next_cursor,
    )


@router.post("/push", response_model=SyncPushOut)
def sync_push(
    payload: SyncPushIn,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_any_permission(*PUSH_PERMISSIONS))],
    idempotency_key: Annotated[str, Header(alias="Idempotency-Key")],
) -> JSONResponse:
    """Aplica un lote de operaciones clínicas en UNA transacción.

    why: datos y marca de idempotencia se commitean juntos; si algo revienta a
    mitad del lote se revierte todo y el reintento con la misma clave vuelve a
    aplicar (antes quedaban filas commiteadas sin la clave registrada) — #46.
    """
    request_hash = idempotency.fingerprint(payload.model_dump(mode="json"))
    cached = idempotency.replay(
        db,
        key=idempotency_key,
        user_id=user.id,
        method=request.method,
        path=request.url.path,
        request_hash=request_hash,
    )
    if cached is not None:
        return JSONResponse(status_code=cached.status_code, content=cached.body)

    try:
        results = [_aplicar_operacion(db, user, op) for op in payload.operations]
        body = SyncPushOut(results=results).model_dump(mode="json")
        idempotency.remember(
            db,
            key=idempotency_key,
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
            key=idempotency_key,
            user_id=user.id,
            method=request.method,
            path=request.url.path,
            request_hash=request_hash,
        )
    except IntegrityError as exc:
        db.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="No se pudo registrar el lote de sincronización.",
        ) from exc
    except Exception:
        db.rollback()
        raise

    if cached is not None:
        return JSONResponse(status_code=cached.status_code, content=cached.body)
    return JSONResponse(status_code=status.HTTP_200_OK, content=body)
