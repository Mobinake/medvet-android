from datetime import UTC, datetime
from typing import Annotated

from fastapi import APIRouter, Depends, Header, HTTPException, Request, status
from fastapi.responses import JSONResponse
from pydantic import BaseModel, ValidationError
from sqlalchemy import select
from sqlalchemy.orm import Session, selectinload

from app.api.deps import require_any_permission
from app.api.v1.services import (
    ADD_CONSULTATION,
    ADD_EXAM,
    ADD_VACCINE,
    READ_CONSULTATION,
    READ_EXAM,
    READ_VACCINE,
    _load_exam_names,
    build_consultation,
    build_exam,
    build_vaccine,
)
from app.core import idempotency
from app.core.clinical import next_booster_date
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
ADD_PERMISSIONS = (ADD_CONSULTATION, ADD_VACCINE, ADD_EXAM)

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
ENTITY_PERMISSIONS = {
    "consultation": ADD_CONSULTATION,
    "vaccine": ADD_VACCINE,
    "exam": ADD_EXAM,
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


def _aplicar_versiones(entidad: Service, payload: dict) -> None:
    creado = _parse_version(payload.get("created_at"))
    actualizado = _parse_version(payload.get("updated_at"))
    if creado is not None:
        entidad.created_at = creado
    if actualizado is not None:
        entidad.updated_at = actualizado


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


def _aplicar_consulta(entity: Consultation, data: ConsultationIn) -> None:
    for campo in ConsultationIn.model_fields:
        setattr(entity, campo, getattr(data, campo))


def _aplicar_vacuna(entity: Vaccine, data: VaccineIn) -> None:
    entity.vaccine_type_id = data.vaccine_type_id
    entity.date = data.date or entity.date
    entity.vaccine_in_consultation_id = data.vaccine_in_consultation_id
    entity.lot = data.lot
    entity.booster_frequency = data.booster_frequency or entity.booster_frequency
    entity.booster = next_booster_date(entity.date, entity.booster_frequency, data.booster)
    entity.note = data.note


def _aplicar_examen(db: Session, entity: Exam, data: ExamIn) -> None:
    entity.exam_names = _load_exam_names(db, data.exam_name_ids)
    entity.exam_type = data.exam_type
    entity.exam_in_consultation_id = data.exam_in_consultation_id
    entity.date = data.date or entity.date
    entity.note = data.note


def _rechazado(op: SyncOperationIn, detalle: str) -> SyncResultOut:
    return SyncResultOut(local_id=op.local_id, status="rejected", detail=detalle)


def _crear(db: Session, animal: Animal, op: SyncOperationIn) -> SyncResultOut:
    schema = ENTITY_SCHEMAS[op.entity].model_validate(op.payload)
    entidad = BUILDERS[op.entity](db, animal, schema)
    _aplicar_versiones(entidad, op.payload)
    db.commit()
    db.refresh(entidad)
    return SyncResultOut(local_id=op.local_id, status="applied", server_id=entidad.id)


def _actualizar(db: Session, animal: Animal, op: SyncOperationIn) -> SyncResultOut:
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
        _aplicar_consulta(entidad, data)
    elif op.entity == "vaccine":
        _aplicar_vacuna(entidad, data)
    else:
        _aplicar_examen(db, entidad, data)

    db.commit()
    db.refresh(entidad)
    return SyncResultOut(local_id=op.local_id, status="applied", server_id=entidad.id)


def _aplicar_operacion(db: Session, user: User, op: SyncOperationIn) -> SyncResultOut:
    if not has_permission(user.role, ENTITY_PERMISSIONS[op.entity]):
        return _rechazado(op, f"Permiso insuficiente: {ENTITY_PERMISSIONS[op.entity]}.")

    animal = db.get(Animal, op.animal_id)
    if animal is None:
        return _rechazado(op, "Animal inexistente.")

    try:
        if op.op == "create":
            return _crear(db, animal, op)
        return _actualizar(db, animal, op)
    except HTTPException as exc:
        db.rollback()
        return _rechazado(op, str(exc.detail))
    except ValidationError as exc:
        db.rollback()
        return _rechazado(op, _detalle_validacion(exc))


@router.post("/pull", response_model=SyncPullOut)
def sync_pull(
    payload: SyncPullIn,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_any_permission(*PULL_PERMISSIONS))],
) -> SyncPullOut:
    since = naive_utc(payload.since) if payload.since is not None else None

    def _filtrar(stmt, model: type[Service]):
        if since is not None:
            stmt = stmt.where(model.updated_at > since)
        if payload.animal_id is not None:
            stmt = stmt.where(model.animal_id == payload.animal_id)
        return stmt.order_by(model.id)

    consultas = db.scalars(
        _filtrar(
            select(Consultation).options(selectinload(Consultation.consultation_type)),
            Consultation,
        ),
    ).all()
    vacunas = db.scalars(
        _filtrar(select(Vaccine).options(selectinload(Vaccine.vaccine_type)), Vaccine),
    ).all()
    examenes = db.scalars(
        _filtrar(select(Exam).options(selectinload(Exam.exam_names)), Exam),
    ).all()

    return SyncPullOut(
        server_time=datetime.now(UTC),
        consultations=[ConsultationOut.model_validate(row) for row in consultas],
        vaccines=[VaccineOut.model_validate(row) for row in vacunas],
        exams=[ExamOut.model_validate(row) for row in examenes],
    )


@router.post("/push", response_model=SyncPushOut)
def sync_push(
    payload: SyncPushIn,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_any_permission(*ADD_PERMISSIONS))],
    idempotency_key: Annotated[str, Header(alias="Idempotency-Key")],
) -> JSONResponse:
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
    )
    return JSONResponse(status_code=status.HTTP_200_OK, content=body)
