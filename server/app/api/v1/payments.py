from datetime import date
from decimal import Decimal
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Query, Request, Response, status
from fastapi.responses import JSONResponse
from sqlalchemy import func, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.api.deps import require_permission
from app.core import billing, idempotency
from app.core.clinical import today_local
from app.core.database import get_db
from app.core.errors import (
    InvoiceSerieMissingError,
    PaymentAlreadySettledError,
    PaymentValidationError,
)
from app.models.animal import Animal
from app.models.client import Client
from app.models.invoicing import Invoice, InvoiceLine, next_invoice_number
from app.models.payment import Payment, PaymentAdjustment, PaymentMethod, PaymentRegister
from app.models.service import Service
from app.models.user import User
from app.schemas.invoicing import InvoiceOut
from app.schemas.payments import (
    PaymentAdjustmentOut,
    PaymentIn,
    PaymentMethodIn,
    PaymentMethodOut,
    PaymentOut,
    PaymentRegisterOut,
    PaymentRowIn,
    PaymentServiceOut,
    PaymentUpdateIn,
    UnpaidServiceOut,
)

router = APIRouter(prefix="/payments", tags=["payments"])
methods_router = APIRouter(prefix="/payment-methods", tags=["payments"])

READ = "payment.view_paymentregister"
ADD = "payment.add_paymentregister"
CHANGE = "payment.change_paymentregister"
READ_METHOD = "payment.view_paymentmethod"
ADD_METHOD = "payment.add_paymentmethod"

# why: la descripción de cada línea de factura usa la etiqueta del tipo de
# servicio del original (`payment_new`), no el código interno — #13.
SERVICE_LABELS: dict[str, str] = {
    "consultation": "Consulta",
    "vaccine": "Vacuna",
    "exam": "Examen",
}
MAX_UNPAID = 500


def _invalid(detail: str) -> HTTPException:
    return HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_ENTITY, detail=detail)


def _get_register(db: Session, payment_id: int, *, lock: bool = False) -> PaymentRegister:
    stmt = select(PaymentRegister).where(PaymentRegister.id == payment_id)
    if lock:
        # why: la suma cubierta y los inserts deben serializarse; sin lock dos
        # PATCH concurrentes leen el mismo saldo pendiente y lo superan — #13 #148
        stmt = stmt.with_for_update().execution_options(populate_existing=True)
    register = db.scalar(stmt)
    if register is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Cobro inexistente.")
    return register


def _get_method(db: Session, method_id: int) -> PaymentMethod:
    method = db.get(PaymentMethod, method_id)
    if method is None:
        raise _invalid("El método de pago indicado no existe.")
    return method


def _text(value: Decimal) -> str:
    return f"{billing.money(value):.2f}"


def _register_out(db: Session, register: PaymentRegister) -> PaymentRegisterOut:
    """Arma la respuesta del cobro con servicios, cuotas y factura emitida."""
    servicios = list(
        db.scalars(
            select(Service).where(Service.payment_id == register.id).order_by(Service.id)
        ).all()
    )
    costos = billing.service_costs(db, servicios) if servicios else {}
    animales = _animales(db, [servicio.animal_id for servicio in servicios])

    invoice = db.get(Invoice, register.invoice_id) if register.invoice_id else None
    cliente_id = animales[servicios[0].animal_id][1] if servicios else None
    cliente_nombre = ""
    if cliente_id is not None:
        cliente = db.get(Client, cliente_id)
        cliente_nombre = cliente.name if cliente is not None else ""
    elif invoice is not None and invoice.client_id is not None:
        cliente_id = invoice.client_id
        cliente_nombre = invoice.client_name

    cuotas = register.installment_values
    return PaymentRegisterOut(
        id=register.id,
        client_id=cliente_id,
        client_name=cliente_nombre,
        installment=register.installment,
        discount_or_increase=(
            None
            if register.discount_or_increase is None
            else _text(register.discount_or_increase)
        ),
        adjustments=[
            PaymentAdjustmentOut(
                id=ajuste.id,
                description=ajuste.description,
                amount=_text(ajuste.amount),
            )
            for ajuste in register.adjustments
        ],
        total=_text(register.total),
        paid_amount=_text(register.covered_amount),
        pending_amount=_text(register.pending_amount),
        installment_value=_text(register.installment_value),
        installment_values=[_text(value) for value in cuotas],
        note=register.note,
        fully_paid=register.fully_paid,
        invoice=InvoiceOut.model_validate(invoice) if invoice is not None else None,
        invoice_pending_timbrado=register.invoice_id is None,
        payments=[
            PaymentOut(
                id=pago.id,
                payment_method_id=pago.payment_method_id,
                payment_method_name=pago.payment_method.name,
                date=pago.date,
                amount=_text(
                    pago.amount
                    if pago.amount is not None
                    else (cuotas[indice] if indice < len(cuotas) else Decimal("0.00"))
                ),
                reference=pago.reference or "",
            )
            for indice, pago in enumerate(register.payments)
        ],
        services=[
            PaymentServiceOut(
                id=servicio.id,
                service_type=servicio.service_type,
                date=servicio.date,
                animal_id=servicio.animal_id,
                animal_name=animales[servicio.animal_id][0],
                service_cost=_text(costos.get(servicio.id, Decimal("0.00"))),
            )
            for servicio in servicios
        ],
        created_at=register.created_at,
    )


def _animales(db: Session, animal_ids: list[int]) -> dict[int, tuple[str, int]]:
    """Nombre y dueño por animal en una sola query (evita N+1)."""
    if not animal_ids:
        return {}
    filas = db.execute(
        select(Animal.id, Animal.name, Animal.owner_id).where(Animal.id.in_(animal_ids))
    ).all()
    return {fila.id: (fila.name, fila.owner_id) for fila in filas}


def _registrar_pago(
    db: Session,
    register: PaymentRegister,
    fila: PaymentRowIn,
    *,
    amount: Decimal | None = None,
) -> Payment:
    _get_method(db, fila.payment_method_id)
    pago = Payment(
        payment_register_id=register.id,
        payment_method_id=fila.payment_method_id,
        date=fila.date,
        amount=amount,
        reference=fila.reference,
    )
    db.add(pago)
    return pago


def _covered_by_existing(payments: list[Payment], cuotas: list[Decimal]) -> Decimal:
    """Importe cubierto por pagos ya persistidos, con fallback legado."""
    total = Decimal("0.00")
    for indice, pago in enumerate(payments):
        if pago.amount is not None:
            total += Decimal(str(pago.amount))
        elif indice < len(cuotas):
            total += cuotas[indice]
    return total


def _materializar_legados(
    payments: list[Payment], installment: int, total: Decimal
) -> None:
    """Fija `amount` en filas legadas antes de sumarles un pago nuevo.

    Sin esto, un cobro parcial 1x..6x anterior a #148 quedaría con filas mixtas
    (unas con monto y otras sin él) y `unpaid_qs` no podría sumar el saldo real.
    """
    cuotas = billing.installment_values(total, installment)
    for indice, pago in enumerate(payments):
        if pago.amount is None:
            pago.amount = cuotas[indice] if indice < len(cuotas) else Decimal("0.00")


def _plan_payments(
    installment: int,
    total: Decimal,
    existing: list[Payment],
    filas: list[PaymentRowIn],
) -> list[tuple[PaymentRowIn, Decimal]]:
    """Calcula en servidor el importe de cada pago y valida contra el saldo.

    Sin `amount` explícito se conserva la cuota fija 1x..6x. Con `amount` el
    pago es un abono libre: debe ser positivo y la suma cubierta no puede
    superar el total del cobro — #148.
    """
    cuotas = billing.installment_values(total, installment)
    cubierto = _covered_by_existing(existing, cuotas)
    plan: list[tuple[PaymentRowIn, Decimal]] = []
    for offset, fila in enumerate(filas):
        indice = len(existing) + offset
        if fila.amount is not None:
            monto = billing.money(fila.amount)
            if monto <= 0:
                raise PaymentValidationError("El monto del pago debe ser mayor a cero.")
        else:
            if indice >= installment:
                raise PaymentValidationError(
                    "Las cuotas registradas no pueden superar las cuotas del cobro."
                )
            monto = cuotas[indice]
        cubierto += monto
        if cubierto > total:
            raise PaymentValidationError(
                "La suma de los pagos no puede superar el saldo pendiente del cobro."
            )
        plan.append((fila, monto))
    return plan


def lock_services(db: Session, service_ids: list[int]) -> None:
    """Bloquea las filas de servicio del cobro antes de validar reglas de negocio.

    why: sin lock, dos hilos con la misma Idempotency-Key leían el estado
    anterior al commit del otro y el que perdía respondía 409 en vez del
    resultado original; el lock los serializa — #74
    """
    if not service_ids:
        return
    # why: el lock va sin joins — un FOR UPDATE sobre el lado nullable de un
    # LEFT JOIN revienta en PostgreSQL — #13.
    # why: el orden fijo por id evita que dos cobros con los mismos servicios en
    # orden distinto se bloqueen cruzado (deadlock en PostgreSQL) — #109.
    db.execute(
        select(Service.id)
        .where(Service.id.in_(service_ids))
        .order_by(Service.id)
        .with_for_update()
    ).all()


def build_payment(db: Session, payload: PaymentIn) -> PaymentRegister:
    """Registra el cobro completo en la transacción abierta por el caller.

    Paridad `payment/views.py::payment_new`: bloquea los servicios, recalcula el
    total en servidor, valida el descuento y emite factura con la serie vigente
    (o deja el cobro sin factura si sólo hay timbrado placeholder).
    """
    ids = payload.service_ids
    lock_services(db, ids)

    filas = db.execute(
        select(Service, Animal.name, Animal.owner_id)
        .join(Animal, Animal.id == Service.animal_id)
        .where(Service.id.in_(ids))
        .order_by(Service.id)
    ).all()
    servicios = [fila[0] for fila in filas]
    if len(servicios) != len(ids):
        raise PaymentValidationError("No se encontraron todos los servicios seleccionados.")
    if len({fila[2] for fila in filas}) != 1:
        raise PaymentValidationError("Los servicios deben pertenecer al mismo cliente.")
    if any(
        servicio.payment_id is not None or servicio.invoice_id is not None
        for servicio in servicios
    ):
        raise PaymentAlreadySettledError("Alguno de los servicios ya fue cobrado.")

    costos = billing.service_costs(db, servicios)
    total = sum(costos.values(), Decimal("0.00"))
    descuento = (
        billing.money(payload.discount_or_increase)
        if payload.discount_or_increase is not None
        else Decimal("0.00")
    )
    ajustes: list[tuple[str, Decimal]] = []
    for ajuste in payload.adjustments:
        monto = billing.money(ajuste.amount)
        if not ajuste.description:
            raise PaymentValidationError("La descripción del ajuste no puede estar vacía.")
        if monto == 0:
            raise PaymentValidationError("El importe del ajuste no puede ser cero.")
        ajustes.append((ajuste.description, monto))
    total_ajustes = descuento + sum((monto for _desc, monto in ajustes), Decimal("0.00"))
    if not ajustes and abs(descuento) > total:
        raise PaymentValidationError("El descuento/recargo no puede superar el total del cobro.")
    total_final = total + total_ajustes
    if total_final < 0:
        raise PaymentValidationError("El total del cobro no puede ser negativo.")
    plan_pagos = _plan_payments(payload.installment, total_final, [], payload.payments)
    metodos = {
        fila.payment_method_id: _get_method(db, fila.payment_method_id)
        for fila in payload.payments
    }

    hoy = today_local()
    serie, sin_timbrado = billing.select_serie(db, hoy)
    if serie is None:
        raise InvoiceSerieMissingError(
            "No hay serie de facturación activa: configurá el timbrado antes de cobrar."
        )

    register = PaymentRegister(
        installment=payload.installment,
        discount_or_increase=(
            total_ajustes
            if ajustes or payload.discount_or_increase is not None
            else None
        ),
        total=total_final,
        installment_value=billing.installment_value(total_final, payload.installment),
        note=payload.note,
    )
    db.add(register)
    db.flush()

    for descripcion, monto in ajustes:
        db.add(
            PaymentAdjustment(
                payment_register_id=register.id,
                description=descripcion,
                amount=monto,
            )
        )

    invoice: Invoice | None = None
    if not sin_timbrado:
        invoice = next_invoice_number(db, serie.id, hoy)
        cliente = db.get(Client, filas[0][2])
        invoice.client_id = cliente.id if cliente is not None else None
        invoice.client_name = cliente.name if cliente is not None else ""
        invoice.client_cedula = (cliente.cedula or "")[:15] if cliente is not None else ""
        invoice.client_address = (cliente.street or "")[:255] if cliente is not None else ""
        invoice.total_amount = total_final
        invoice.payment_method = billing.invoice_payment_method(
            metodos[payload.payments[0].payment_method_id].name if payload.payments else None
        )
        db.add(invoice)
        db.flush()
        register.invoice_id = invoice.id

        for servicio, nombre_animal, _owner in filas:
            costo = costos[servicio.id]
            db.add(
                InvoiceLine(
                    invoice_id=invoice.id,
                    description=(
                        f"{SERVICE_LABELS.get(servicio.service_type, servicio.service_type)}"
                        f" - {nombre_animal} - {servicio.date.isoformat()}"
                    ),
                    quantity=Decimal("1.00"),
                    unit_price=costo,
                    total_price=costo,
                )
            )
        for descripcion, monto in ajustes:
            db.add(
                InvoiceLine(
                    invoice_id=invoice.id,
                    description=descripcion,
                    quantity=Decimal("1.00"),
                    unit_price=monto,
                    total_price=monto,
                )
            )
        if descuento != 0:
            db.add(
                InvoiceLine(
                    invoice_id=invoice.id,
                    description="Descuento/Recargo",
                    quantity=Decimal("1.00"),
                    unit_price=descuento,
                    total_price=descuento,
                )
            )

    for servicio, _nombre, _owner in filas:
        servicio.service_cost = costos[servicio.id]
        servicio.payment_id = register.id
        servicio.invoice_id = invoice.id if invoice is not None else None

    for fila, monto in plan_pagos:
        _registrar_pago(db, register, fila, amount=monto)

    db.flush()
    return register


@router.get("/unpaid", response_model=list[UnpaidServiceOut])
def list_unpaid(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ))],
    date_from: Annotated[date | None, Query()] = None,
    date_to: Annotated[date | None, Query()] = None,
    client_id: Annotated[int | None, Query(ge=1)] = None,
    limit: Annotated[int, Query(ge=1, le=MAX_UNPAID)] = MAX_UNPAID,
    offset: Annotated[int, Query(ge=0)] = 0,
) -> list[UnpaidServiceOut]:
    """Servicios impagos, con la misma regla que `Service.unpaid_qs()`."""
    stmt = Service.unpaid_qs()
    if date_from is not None:
        stmt = stmt.where(Service.date >= date_from)
    if date_to is not None:
        stmt = stmt.where(Service.date <= date_to)
    if client_id is not None:
        stmt = stmt.where(
            Service.animal_id.in_(select(Animal.id).where(Animal.owner_id == client_id))
        )
    stmt = stmt.order_by(Service.date, Service.id).offset(offset).limit(limit)

    servicios = list(db.scalars(stmt).all())
    if not servicios:
        return []

    costos = billing.service_costs(db, servicios)
    animales = _animales(db, [servicio.animal_id for servicio in servicios])
    nombres_cliente = _clientes(db, [owner for _nombre, owner in animales.values()])

    register_ids = {servicio.payment_id for servicio in servicios if servicio.payment_id}
    cuotas = _cuotas(db, register_ids)

    return [
        UnpaidServiceOut(
            service_id=servicio.id,
            service_type=servicio.service_type,
            date=servicio.date,
            animal_id=servicio.animal_id,
            animal_name=animales[servicio.animal_id][0],
            client_id=animales[servicio.animal_id][1],
            client_name=nombres_cliente.get(animales[servicio.animal_id][1], ""),
            service_cost=_text(costos.get(servicio.id, Decimal("0.00"))),
            payment_id=servicio.payment_id,
            installment=cuotas.get(servicio.payment_id, (None, 0))[0],
            paid_installments=cuotas.get(servicio.payment_id, (None, 0))[1],
        )
        for servicio in servicios
    ]


def _clientes(db: Session, client_ids: list[int]) -> dict[int, str]:
    if not client_ids:
        return {}
    filas = db.execute(
        select(Client.id, Client.name).where(Client.id.in_(set(client_ids)))
    ).all()
    return {fila.id: fila.name for fila in filas}


def _cuotas(
    db: Session, register_ids: set[int]
) -> dict[int, tuple[int | None, int]]:
    """(cuotas del cobro, cuotas ya registradas) por registro de pago."""
    if not register_ids:
        return {}
    cuotas = {
        fila.id: fila.installment
        for fila in db.execute(
            select(PaymentRegister.id, PaymentRegister.installment).where(
                PaymentRegister.id.in_(register_ids)
            )
        ).all()
    }
    pagadas = dict(
        db.execute(
            select(Payment.payment_register_id, func.count())
            .where(Payment.payment_register_id.in_(register_ids))
            .group_by(Payment.payment_register_id)
        ).all()
    )
    return {
        register_id: (cuotas.get(register_id), pagadas.get(register_id, 0))
        for register_id in register_ids
    }


@router.post("", response_model=PaymentRegisterOut, status_code=status.HTTP_201_CREATED)
def create_payment(
    payload: PaymentIn,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(ADD))],
) -> Response:
    key = idempotency.header_key(request.headers.get("Idempotency-Key"))
    request_hash = idempotency.fingerprint(payload.model_dump(mode="json"))
    if key:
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

    # why: el lock va antes del replay y de las reglas de negocio; el replay que
    # sigue sólo puede leer la clave que el otro hilo confirmó al soltar el
    # lock, así el reintento devuelve el 201 original y no un 409 — #74
    lock_services(db, payload.service_ids)
    if key:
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

    # why: build_payment vuelve a pedir el mismo FOR UPDATE; dentro de la misma
    # transacción el segundo pedido no bloquea ni cambia el resultado — #74
    register = build_payment(db, payload)
    body = _register_out(db, register).model_dump(mode="json")

    if key:
        # why: commit=False para que el cobro y la clave idempotente entren en la
        # misma transacción: o se registran los dos o ninguno — #13.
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

    try:
        db.commit()
    except IntegrityError as exc:
        db.rollback()
        if key:
            # why: otra corrida confirmó la misma clave entre el último replay y
            # el commit; se devuelve su resultado ya guardado en vez de un 409
            # genérico — #74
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
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="No se pudo registrar el cobro: datos en conflicto.",
        ) from exc
    return JSONResponse(status_code=status.HTTP_201_CREATED, content=body)


@router.get("/{payment_id}", response_model=PaymentRegisterOut)
def get_payment(
    payment_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ))],
) -> PaymentRegisterOut:
    return _register_out(db, _get_register(db, payment_id))


@router.patch("/{payment_id}", response_model=PaymentRegisterOut)
def update_payment(
    payment_id: int,
    payload: PaymentUpdateIn,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(CHANGE))],
) -> Response:
    """Registra cuotas pendientes y edita la nota; los importes son inmutables.

    Con `Idempotency-Key` el PATCH es seguro de reintentar: la clave y las
    cuotas se confirman en la misma transacción y un reintento devuelve la
    respuesta original en vez de agregar otra fila. Una cuota nueva (otro cobro)
    necesita una clave nueva — #13.

    Cualquier campo fuera de `note`/`payments` se rechaza con
    `422 PAYMENT_INVALID`: el cliente distingue ese `code` del 422 de esquema — #79.
    """
    extra = sorted(payload.model_extra or {})
    if extra:
        raise PaymentValidationError(
            "El cobro sólo admite note y payments: "
            f"campos no editables {', '.join(extra)}."
        )

    key = idempotency.header_key(request.headers.get("Idempotency-Key"))
    request_hash = idempotency.fingerprint(payload.model_dump(mode="json"))
    if key:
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

    register = _get_register(db, payment_id, lock=True)
    if key:
        # why: el lock ya serializó contra el otro hilo; recién ahora el replay
        # ve la clave que éste confirmó y devuelve su respuesta original — #74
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

    plan_pagos: list[tuple[PaymentRowIn, Decimal]] = []
    if payload.payments is not None:
        # why: el lock de la cabecera serializa los PATCH, pero la relación
        # cacheada puede venir de antes de la otra transacción; se relee con
        # populate_existing para validar contra el saldo real — #148
        existentes = list(
            db.scalars(
                select(Payment)
                .where(Payment.payment_register_id == register.id)
                .order_by(Payment.id)
                .execution_options(populate_existing=True)
            ).all()
        )
        total_register = Decimal(str(register.total))
        _materializar_legados(existentes, register.installment, total_register)
        plan_pagos = _plan_payments(
            register.installment,
            total_register,
            existentes,
            payload.payments,
        )

    if payload.note is not None:
        register.note = payload.note

    for fila, monto in plan_pagos:
        _registrar_pago(db, register, fila, amount=monto)

    try:
        # why: el flush asigna los ids de las cuotas y el refresh recarga la
        # relación para armar la respuesta; el commit cierra cuotas + clave
        # idempotente juntas — #13.
        db.flush()
        db.refresh(register)
        body = _register_out(db, register).model_dump(mode="json")
        if key:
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
        db.commit()
    except IntegrityError as exc:
        db.rollback()
        if key:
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
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="No se pudo actualizar el cobro: datos en conflicto.",
        ) from exc
    return JSONResponse(status_code=status.HTTP_200_OK, content=body)


@methods_router.get("", response_model=list[PaymentMethodOut])
def list_payment_methods(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ_METHOD))],
) -> list[PaymentMethod]:
    return list(db.scalars(select(PaymentMethod).order_by(PaymentMethod.name)).all())


@methods_router.post("", response_model=PaymentMethodOut, status_code=status.HTTP_201_CREATED)
def create_payment_method(
    payload: PaymentMethodIn,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(ADD_METHOD))],
) -> PaymentMethod:
    method = PaymentMethod(name=payload.name)
    db.add(method)
    try:
        db.commit()
    except IntegrityError as exc:
        db.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="No se pudo crear el método de pago.",
        ) from exc
    db.refresh(method)
    return method
