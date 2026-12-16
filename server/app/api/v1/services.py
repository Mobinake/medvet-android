import mimetypes
from datetime import date, timedelta
from decimal import Decimal
from pathlib import Path
from typing import Annotated

from fastapi import (
    APIRouter,
    Depends,
    File,
    HTTPException,
    Query,
    Request,
    Response,
    UploadFile,
    status,
)
from fastapi.responses import FileResponse, JSONResponse
from sqlalchemy import select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session, joinedload, selectinload

from app.api.deps import require_any_permission, require_permission
from app.core import idempotency
from app.core.appointment_access import visible_para
from app.core.clinical import (
    ALLOWED_ATTACHMENT_EXTENSIONS,
    FREE_EXAM_TYPES,
    MAX_ATTACHMENT_BYTES,
    attachment_extension,
    media_root,
    next_booster_date,
    safe_attachment_name,
    today_local,
)
from app.core.database import get_db
from app.models.animal import Animal
from app.models.appointment import CLOSED_STATUSES, Appointment, AppointmentStatus
from app.models.service import (
    Consultation,
    ConsultationType,
    Exam,
    ExamName,
    Vaccine,
    VaccineType,
)
from app.models.user import User
from app.schemas.services import (
    AttachmentOut,
    BoosterOut,
    ConsultationIn,
    ConsultationOut,
    ExamIn,
    ExamOut,
    TimelineItemOut,
    VaccineIn,
    VaccineOut,
)

router = APIRouter(prefix="/animals", tags=["services"])
boosters_router = APIRouter(prefix="/vaccines", tags=["services"])
exams_router = APIRouter(prefix="/exams", tags=["services"])

# Codename canónico `services.*` (app label Django); es lo que expone /auth/me.
READ_CONSULTATION = "services.view_consultation"
ADD_CONSULTATION = "services.add_consultation"
CHANGE_CONSULTATION = "services.change_consultation"
READ_VACCINE = "services.view_vaccine"
ADD_VACCINE = "services.add_vaccine"
CHANGE_VACCINE = "services.change_vaccine"
READ_EXAM = "services.view_exam"
ADD_EXAM = "services.add_exam"
CHANGE_EXAM = "services.change_exam"

EXAM_LABELS = {
    "collect": "Examen realizado",
    "request": "Solicitud de examen",
    "annex": "Examen adjuntado",
}
MAX_BOOSTER_DAYS = 3650


def _invalid(detail: str) -> HTTPException:
    return HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_ENTITY, detail=detail)


def _get_animal(db: Session, animal_id: int) -> Animal:
    animal = db.get(Animal, animal_id)
    if animal is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Animal inexistente.")
    return animal


def _get_consultation(db: Session, consultation_id: int) -> Consultation:
    consultation = db.get(Consultation, consultation_id)
    if consultation is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Consulta inexistente.")
    return consultation


def _get_vaccine(db: Session, vaccine_id: int) -> Vaccine:
    vaccine = db.get(Vaccine, vaccine_id)
    if vaccine is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Vacuna inexistente.")
    return vaccine


def _get_exam(db: Session, exam_id: int) -> Exam:
    exam = db.get(Exam, exam_id)
    if exam is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Examen inexistente.")
    return exam


def _commit(db: Session) -> None:
    try:
        db.commit()
    except IntegrityError as exc:
        db.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Datos inválidos para el servicio clínico.",
        ) from exc


def _assert_appointment_ref(
    db: Session,
    animal: Animal,
    appointment_id: int | None,
    user: User,
    *,
    permitir_consultation_id: int | None = None,
) -> Appointment | None:
    """Valida la cita referenciada y la devuelve; `None` cuando no se envía cita."""
    if appointment_id is None:
        return None
    appointment = db.get(Appointment, appointment_id)
    if appointment is None or not visible_para(user, appointment):
        raise _invalid("La cita indicada no existe.")
    if appointment.animal_id != animal.id:
        raise _invalid("La cita indicada pertenece a otro animal.")
    if appointment.status in CLOSED_STATUSES:
        raise _invalid(
            f"La cita está {appointment.status}: no se puede asociar una consulta.",
        )
    if appointment.status == AppointmentStatus.ATTENDED.value:
        raise _invalid("La cita ya fue atendida.")
    if (
        appointment.consultation_id is not None
        and appointment.consultation_id != permitir_consultation_id
    ):
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="La cita ya tiene una consulta asociada.",
        )
    return appointment


def _assert_consultation_ref(
    db: Session, animal: Animal, consultation_id: int | None
) -> None:
    if consultation_id is None:
        return
    consultation = db.get(Consultation, consultation_id)
    if consultation is None:
        raise _invalid("La consulta vinculada no existe.")
    if consultation.animal_id != animal.id:
        raise _invalid("La consulta vinculada pertenece a otro animal.")


def tipo_consulta(db: Session, consultation_type_id: int) -> ConsultationType:
    """Tipo de consulta del catálogo o 422: el costo autoritativo sale de acá."""
    consultation_type = db.get(ConsultationType, consultation_type_id)
    if consultation_type is None:
        raise _invalid("El tipo de consulta indicado no existe.")
    return consultation_type


def tipo_vacuna(db: Session, vaccine_type_id: int) -> VaccineType:
    vaccine_type = db.get(VaccineType, vaccine_type_id)
    if vaccine_type is None:
        raise _invalid("El tipo de vacuna indicado no existe.")
    return vaccine_type


def assert_vacuna_para_especie(vaccine_type: VaccineType, animal: Animal) -> None:
    """Una vacuna atada a especie (ej. antirrábica canina) no se aplica a otra."""
    if vaccine_type.vaccine_for_id is not None and vaccine_type.vaccine_for_id != animal.specie_id:
        raise _invalid(
            f"La vacuna «{vaccine_type.name}» no corresponde a la especie del animal.",
        )


def calcular_refuerzo(fecha: date, frequency: str, custom: date | None) -> date | None:
    """Refuerzo autoritativo del servidor: nunca anterior a la aplicación."""
    booster = next_booster_date(fecha, frequency, custom)
    if booster is not None and booster < fecha:
        raise _invalid("La fecha de refuerzo no puede ser anterior a la aplicación.")
    return booster


def costo_examen(exam_names: list[ExamName], exam_type: str) -> Decimal:
    """Costo autoritativo: catálogo para `collect`, cero para solicitud/adjunto."""
    if exam_type in FREE_EXAM_TYPES:
        return Decimal("0.00")
    return sum((row.price for row in exam_names), Decimal("0.00"))


def _load_exam_names(db: Session, exam_name_ids: list[int]) -> list[ExamName]:
    rows = list(db.scalars(select(ExamName).where(ExamName.id.in_(exam_name_ids))).all())
    faltantes = sorted(set(exam_name_ids) - {row.id for row in rows})
    if faltantes:
        raise _invalid(
            "Nombres de examen inexistentes: " + ", ".join(str(item) for item in faltantes) + ".",
        )
    return rows


def build_consultation(
    db: Session,
    animal: Animal,
    payload: ConsultationIn,
    user: User,
) -> Consultation:
    """Crea la consulta sin commitear; el costo queda congelado desde el catálogo.

    Si viene `appointment_id`, enlaza la cita en la misma transacción y la marca
    `attended`: la consulta y la cita no pueden quedar desincronizadas (#46).
    """
    consultation_type = tipo_consulta(db, payload.consultation_type_id)
    appointment = _assert_appointment_ref(db, animal, payload.appointment_id, user)

    data = payload.model_dump(
        exclude={"date", "appointment_id", "consultation_type_id"},
    )
    consultation = Consultation(
        animal_id=animal.id,
        date=payload.date or today_local(),
        service_cost=consultation_type.price,
        consultation_type_id=consultation_type.id,
        appointment_id=payload.appointment_id,
        **data,
    )
    db.add(consultation)
    db.flush()
    if appointment is not None:
        appointment.consultation_id = consultation.id
        appointment.status = AppointmentStatus.ATTENDED.value
        db.flush()
    return consultation


def build_vaccine(db: Session, animal: Animal, payload: VaccineIn) -> Vaccine:
    vaccine_type = tipo_vacuna(db, payload.vaccine_type_id)
    assert_vacuna_para_especie(vaccine_type, animal)
    _assert_consultation_ref(db, animal, payload.vaccine_in_consultation_id)

    fecha = payload.date or today_local()
    frequency = payload.booster_frequency or vaccine_type.booster_frequency
    booster = calcular_refuerzo(fecha, frequency, payload.booster)
    vaccine = Vaccine(
        animal_id=animal.id,
        date=fecha,
        service_cost=vaccine_type.price,
        vaccine_type_id=vaccine_type.id,
        vaccine_in_consultation_id=payload.vaccine_in_consultation_id,
        lot=payload.lot,
        booster=booster,
        booster_frequency=frequency,
        note=payload.note,
    )
    db.add(vaccine)
    db.flush()
    return vaccine


def build_exam(db: Session, animal: Animal, payload: ExamIn) -> Exam:
    exam_names = _load_exam_names(db, payload.exam_name_ids)
    _assert_consultation_ref(db, animal, payload.exam_in_consultation_id)

    exam = Exam(
        animal_id=animal.id,
        date=payload.date or today_local(),
        service_cost=costo_examen(exam_names, payload.exam_type),
        exam_type=payload.exam_type,
        exam_in_consultation_id=payload.exam_in_consultation_id,
        note=payload.note,
    )
    exam.exam_names = exam_names
    db.add(exam)
    db.flush()
    return exam


@router.get("/{animal_id}/consultations", response_model=list[ConsultationOut])
def list_consultations(
    animal_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ_CONSULTATION))],
) -> list[Consultation]:
    _get_animal(db, animal_id)
    stmt = (
        select(Consultation)
        .where(Consultation.animal_id == animal_id)
        .options(selectinload(Consultation.consultation_type))
        .order_by(Consultation.date.desc(), Consultation.id.desc())
    )
    return list(db.scalars(stmt).all())


@router.post(
    "/{animal_id}/consultations",
    response_model=ConsultationOut,
    status_code=status.HTTP_201_CREATED,
)
def create_consultation(
    animal_id: int,
    payload: ConsultationIn,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(ADD_CONSULTATION))],
) -> Response:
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

    try:
        animal = _get_animal(db, animal_id)
        consultation = build_consultation(db, animal, payload, user)
        db.refresh(consultation)
        body = ConsultationOut.model_validate(consultation).model_dump(mode="json")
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
            detail="Datos inválidos para el servicio clínico.",
        ) from exc
    except Exception:
        db.rollback()
        raise
    if cached is not None:
        return JSONResponse(status_code=cached.status_code, content=cached.body)
    return JSONResponse(status_code=status.HTTP_201_CREATED, content=body)


@router.get("/{animal_id}/vaccines", response_model=list[VaccineOut])
def list_vaccines(
    animal_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ_VACCINE))],
) -> list[Vaccine]:
    _get_animal(db, animal_id)
    stmt = (
        select(Vaccine)
        .where(Vaccine.animal_id == animal_id)
        .options(selectinload(Vaccine.vaccine_type))
        .order_by(Vaccine.date.desc(), Vaccine.id.desc())
    )
    return list(db.scalars(stmt).all())


@router.post(
    "/{animal_id}/vaccines",
    response_model=VaccineOut,
    status_code=status.HTTP_201_CREATED,
)
def create_vaccine(
    animal_id: int,
    payload: VaccineIn,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(ADD_VACCINE))],
) -> Response:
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

    try:
        animal = _get_animal(db, animal_id)
        vaccine = build_vaccine(db, animal, payload)
        db.refresh(vaccine)
        body = VaccineOut.model_validate(vaccine).model_dump(mode="json")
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
            detail="Datos inválidos para el servicio clínico.",
        ) from exc
    except Exception:
        db.rollback()
        raise
    if cached is not None:
        return JSONResponse(status_code=cached.status_code, content=cached.body)
    return JSONResponse(status_code=status.HTTP_201_CREATED, content=body)


@router.get("/{animal_id}/exams", response_model=list[ExamOut])
def list_exams(
    animal_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ_EXAM))],
) -> list[Exam]:
    _get_animal(db, animal_id)
    stmt = (
        select(Exam)
        .where(Exam.animal_id == animal_id)
        .options(selectinload(Exam.exam_names))
        .order_by(Exam.date.desc(), Exam.id.desc())
    )
    return list(db.scalars(stmt).all())


@router.post("/{animal_id}/exams", response_model=ExamOut, status_code=status.HTTP_201_CREATED)
def create_exam(
    animal_id: int,
    payload: ExamIn,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(ADD_EXAM))],
) -> Response:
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

    try:
        animal = _get_animal(db, animal_id)
        exam = build_exam(db, animal, payload)
        db.refresh(exam)
        body = ExamOut.model_validate(exam).model_dump(mode="json")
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
            detail="Datos inválidos para el servicio clínico.",
        ) from exc
    except Exception:
        db.rollback()
        raise
    if cached is not None:
        return JSONResponse(status_code=cached.status_code, content=cached.body)
    return JSONResponse(status_code=status.HTTP_201_CREATED, content=body)


def _consultation_item(consultation: Consultation) -> TimelineItemOut:
    return TimelineItemOut(
        kind="consultation",
        id=consultation.id,
        date=consultation.date,
        title=consultation.consultation_type_name,
        detail=consultation.title,
        service_cost=consultation.service_cost,
        paid=consultation.paid,
    )


def _vaccine_item(vaccine: Vaccine) -> TimelineItemOut:
    partes = []
    if vaccine.lot:
        partes.append(f"Lote {vaccine.lot}")
    if vaccine.booster:
        partes.append(f"Refuerzo: {vaccine.booster.isoformat()}")
    if vaccine.note:
        partes.append(vaccine.note)
    return TimelineItemOut(
        kind="vaccine",
        id=vaccine.id,
        date=vaccine.date,
        title=vaccine.vaccine_type_name,
        detail=" · ".join(partes),
        service_cost=vaccine.service_cost,
        paid=vaccine.paid,
    )


def _exam_item(exam: Exam) -> TimelineItemOut:
    titulo = ", ".join(row.name for row in exam.exam_names)
    detalle = EXAM_LABELS.get(exam.exam_type, "")
    if exam.note:
        detalle = f"{detalle} · {exam.note}" if detalle else exam.note
    return TimelineItemOut(
        kind="exam",
        id=exam.id,
        date=exam.date,
        title=titulo,
        detail=detalle,
        service_cost=exam.service_cost,
        paid=exam.paid,
    )


@router.get("/{animal_id}/timeline", response_model=list[TimelineItemOut])
def animal_timeline(
    animal_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[
        User,
        Depends(require_any_permission(READ_CONSULTATION, READ_VACCINE, READ_EXAM)),
    ],
) -> list[TimelineItemOut]:
    _get_animal(db, animal_id)

    consultations = db.scalars(
        select(Consultation)
        .where(Consultation.animal_id == animal_id)
        .options(selectinload(Consultation.consultation_type)),
    ).all()
    vaccines = db.scalars(
        select(Vaccine)
        .where(Vaccine.animal_id == animal_id)
        .options(selectinload(Vaccine.vaccine_type)),
    ).all()
    exams = db.scalars(
        select(Exam)
        .where(Exam.animal_id == animal_id)
        .options(selectinload(Exam.exam_names)),
    ).all()

    items = (
        [_consultation_item(row) for row in consultations]
        + [_vaccine_item(row) for row in vaccines]
        + [_exam_item(row) for row in exams]
    )
    items.sort(key=lambda item: (item.date, item.id), reverse=True)
    return items


@boosters_router.get("/boosters", response_model=list[BoosterOut])
def list_boosters(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ_VACCINE))],
    days: int = Query(default=30, ge=0, le=MAX_BOOSTER_DAYS),
    overdue: bool = Query(default=False),
) -> list[BoosterOut]:
    hoy = today_local()
    stmt = (
        select(Vaccine)
        .join(Animal, Animal.id == Vaccine.animal_id)
        .options(
            selectinload(Vaccine.vaccine_type),
            joinedload(Vaccine.animal).joinedload(Animal.owner),
        )
        .where(
            Animal.is_deceased.is_(False),
            Vaccine.booster.is_not(None),
            Vaccine.booster <= hoy + timedelta(days=days),
        )
        .order_by(Vaccine.booster, Vaccine.id)
    )
    if not overdue:
        stmt = stmt.where(Vaccine.booster >= hoy)

    filas = db.scalars(stmt).all()
    return [
        BoosterOut(
            vaccine_id=row.id,
            animal_id=row.animal_id,
            animal_name=row.animal.name,
            client_id=row.animal.owner_id,
            client_name=row.animal.owner.name,
            vaccine_type_name=row.vaccine_type_name,
            booster=row.booster,
            days_left=(row.booster - hoy).days,
        )
        for row in filas
        if row.booster is not None
    ]


@exams_router.post(
    "/{exam_id}/attachment",
    response_model=AttachmentOut,
    status_code=status.HTTP_201_CREATED,
)
def upload_exam_attachment(
    exam_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(ADD_EXAM))],
    file: Annotated[UploadFile, File()],
) -> AttachmentOut:
    exam = _get_exam(db, exam_id)
    original = safe_attachment_name(file.filename or "")
    extension = attachment_extension(file.filename or "")
    if extension not in ALLOWED_ATTACHMENT_EXTENSIONS:
        raise HTTPException(
            status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
            detail="Extensión no permitida: usar " + ", ".join(ALLOWED_ATTACHMENT_EXTENSIONS) + ".",
        )

    contenido = file.file.read(MAX_ATTACHMENT_BYTES + 1)
    if not contenido:
        raise HTTPException(
            status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
            detail="El archivo está vacío.",
        )
    if len(contenido) > MAX_ATTACHMENT_BYTES:
        raise HTTPException(
            status_code=status.HTTP_413_CONTENT_TOO_LARGE,
            detail="El adjunto supera el máximo de 5 MB.",
        )

    relativo = Path("exams") / str(exam.animal_id) / str(exam.id) / original
    destino = media_root() / relativo
    destino.parent.mkdir(parents=True, exist_ok=True)
    anterior = media_root() / exam.attachment_path if exam.attachment_path else None
    destino.write_bytes(contenido)

    exam.attachment_name = original
    exam.attachment_path = relativo.as_posix()
    _commit(db)
    # why: si el commit falla, la fila sigue apuntando al adjunto anterior;
    # borrarlo antes dejaba el examen sin archivo en disco — #109
    if anterior is not None and anterior != destino and anterior.is_file():
        anterior.unlink()
    db.refresh(exam)
    return AttachmentOut(
        attachment_name=exam.attachment_name,
        attachment_url=exam.attachment_url or "",
    )


@exams_router.get("/{exam_id}/attachment")
def download_exam_attachment(
    exam_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ_EXAM))],
) -> FileResponse:
    exam = _get_exam(db, exam_id)
    if not exam.attachment_path:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="El examen no tiene adjunto.",
        )
    ruta = media_root() / exam.attachment_path
    if not ruta.is_file():
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="El adjunto no está disponible en el servidor.",
        )
    media_type = mimetypes.guess_type(exam.attachment_name)[0] or "application/octet-stream"
    return FileResponse(ruta, media_type=media_type, filename=exam.attachment_name or "adjunto")
