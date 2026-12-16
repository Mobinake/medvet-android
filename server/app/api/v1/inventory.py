"""Inventario: catálogos, productos, movimientos de stock y alertas (#15)."""

import csv
import io
from datetime import UTC, datetime, timedelta
from decimal import Decimal
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Query, Request, Response, status
from fastapi.responses import JSONResponse, StreamingResponse
from sqlalchemy import func, or_, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session, joinedload

from app.api.deps import require_permission
from app.core import idempotency
from app.core.clinical import today_local
from app.core.csv_cells import csv_cell
from app.core.database import get_db
from app.core.errors import DomainError, InsufficientStockError, InvalidMovementError
from app.core.inventory import aplicar_movimiento, batches_fifo, lock_product, validar_movimiento
from app.models.inventory import (
    InventoryCategory,
    InventoryUnit,
    Product,
    StockBatch,
    StockMovement,
)
from app.models.user import User
from app.schemas.inventory import (
    AlertsOut,
    BatchOut,
    CategoryIn,
    CategoryOut,
    ExpiringBatchOut,
    LowStockOut,
    MovementIn,
    MovementOut,
    ProductDetailOut,
    ProductIn,
    ProductOut,
    ProductUpdate,
    UnitIn,
    UnitOut,
)

router = APIRouter(prefix="/inventory", tags=["inventory"])

READ_CATEGORY = "inventory.view_category"
ADD_CATEGORY = "inventory.add_category"
CHANGE_CATEGORY = "inventory.change_category"
DELETE_CATEGORY = "inventory.delete_category"
READ_UNIT = "inventory.view_unit"
ADD_UNIT = "inventory.add_unit"
CHANGE_UNIT = "inventory.change_unit"
DELETE_UNIT = "inventory.delete_unit"
READ_PRODUCT = "inventory.view_product"
ADD_PRODUCT = "inventory.add_product"
CHANGE_PRODUCT = "inventory.change_product"
DELETE_PRODUCT = "inventory.delete_product"
ADD_MOVEMENT = "inventory.add_stockmovement"

EXPIRING_DAYS = 30
PRODUCT_DETAIL_MOVEMENTS = 50
DEFAULT_PRODUCTS_LIMIT = 100
MAX_PRODUCTS_PAGE = 500


def _invalid(detail: str) -> HTTPException:
    return HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_ENTITY, detail=detail)


def _get_or_404(db: Session, model, item_id: int, label: str):
    item = db.get(model, item_id)
    if item is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail=f"{label} inexistente.",
        )
    return item


def _get_product(db: Session, product_id: int) -> Product:
    product = db.scalar(
        select(Product)
        .where(Product.id == product_id)
        .options(joinedload(Product.category), joinedload(Product.unit)),
    )
    if product is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Producto inexistente.",
        )
    return product


def _commit(db: Session, detail: str) -> None:
    try:
        db.commit()
    except IntegrityError as exc:
        db.rollback()
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail=detail) from exc


def _barcode_en_uso(db: Session, barcode: str | None, *, excluir_id: int | None = None) -> bool:
    if not barcode:
        return False
    stmt = select(func.count()).select_from(Product).where(
        Product.barcode == barcode,
        Product.active.is_(True),
    )
    if excluir_id is not None:
        stmt = stmt.where(Product.id != excluir_id)
    return bool(db.scalar(stmt))


def _assert_refs(db: Session, category_id: int, unit_id: int) -> None:
    _get_or_404(db, InventoryCategory, category_id, "Categoría")
    _get_or_404(db, InventoryUnit, unit_id, "Unidad")


def _aplicar_campos(product: Product, payload: ProductUpdate) -> None:
    campos = payload.model_dump(exclude_unset=True)
    no_nullables = {
        "name",
        "category_id",
        "unit_id",
        "cost_price",
        "sale_price",
        "min_stock",
        "is_medication",
        "active",
    }
    for campo in campos:
        if campos[campo] is None and campo in no_nullables:
            raise _invalid(f"El campo {campo} no puede ser nulo.")
    for campo, valor in campos.items():
        setattr(product, campo, valor)




@router.get("/categories", response_model=list[CategoryOut])
def list_categories(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ_CATEGORY))],
) -> list[InventoryCategory]:
    return list(db.scalars(select(InventoryCategory).order_by(InventoryCategory.name)).all())


@router.post("/categories", response_model=CategoryOut, status_code=status.HTTP_201_CREATED)
def create_category(
    payload: CategoryIn,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(ADD_CATEGORY))],
) -> InventoryCategory:
    category = InventoryCategory(name=payload.name, description=payload.description)
    db.add(category)
    db.commit()
    db.refresh(category)
    return category


@router.patch("/categories/{category_id}", response_model=CategoryOut)
def update_category(
    category_id: int,
    payload: CategoryIn,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(CHANGE_CATEGORY))],
) -> InventoryCategory:
    category = _get_or_404(db, InventoryCategory, category_id, "Categoría")
    category.name = payload.name
    category.description = payload.description
    db.commit()
    db.refresh(category)
    return category


@router.delete("/categories/{category_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_category(
    category_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(DELETE_CATEGORY))],
) -> Response:
    category = _get_or_404(db, InventoryCategory, category_id, "Categoría")
    en_uso = db.scalar(
        select(func.count()).select_from(Product).where(Product.category_id == category.id),
    )
    if en_uso:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail=f"La categoría está en uso por {en_uso} producto(s).",
        )
    db.delete(category)
    # why: el COUNT y el DELETE no son atómicos; un producto que entre en el
    # medio hace fallar la FK en el commit. Es un conflicto (409), no un 500 — #79
    _commit(db, "No se pudo borrar la categoría: tiene productos asociados.")
    return Response(status_code=status.HTTP_204_NO_CONTENT)




@router.get("/units", response_model=list[UnitOut])
def list_units(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ_UNIT))],
) -> list[InventoryUnit]:
    return list(db.scalars(select(InventoryUnit).order_by(InventoryUnit.name)).all())


@router.post("/units", response_model=UnitOut, status_code=status.HTTP_201_CREATED)
def create_unit(
    payload: UnitIn,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(ADD_UNIT))],
) -> InventoryUnit:
    unit = InventoryUnit(name=payload.name)
    db.add(unit)
    db.commit()
    db.refresh(unit)
    return unit


@router.patch("/units/{unit_id}", response_model=UnitOut)
def update_unit(
    unit_id: int,
    payload: UnitIn,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(CHANGE_UNIT))],
) -> InventoryUnit:
    unit = _get_or_404(db, InventoryUnit, unit_id, "Unidad")
    unit.name = payload.name
    db.commit()
    db.refresh(unit)
    return unit


@router.delete("/units/{unit_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_unit(
    unit_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(DELETE_UNIT))],
) -> Response:
    unit = _get_or_404(db, InventoryUnit, unit_id, "Unidad")
    en_uso = db.scalar(
        select(func.count()).select_from(Product).where(Product.unit_id == unit.id),
    )
    if en_uso:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail=f"La unidad está en uso por {en_uso} producto(s).",
        )
    db.delete(unit)
    # why: mismo caso que la categoría: la FK puede rechazar el borrado entre el
    # COUNT y el commit y eso es un 409, no un 500 — #79
    _commit(db, "No se pudo borrar la unidad: tiene productos asociados.")
    return Response(status_code=status.HTTP_204_NO_CONTENT)




def _productos_filtrados(db: Session, q: str | None, active: bool, category_id: int | None):
    stmt = (
        select(Product)
        .options(joinedload(Product.category), joinedload(Product.unit))
        .where(Product.active.is_(active))
        .order_by(Product.name)
    )
    if q:
        # why: `icontains` con `autoescape` escapa `%` y `_` del término; un
        # `ilike` manual los dejaba como comodines — #109
        termino = q.strip()
        stmt = stmt.join(Product.category).where(
            or_(
                Product.name.icontains(termino, autoescape=True),
                InventoryCategory.name.icontains(termino, autoescape=True),
            ),
        )
    if category_id is not None:
        stmt = stmt.where(Product.category_id == category_id)
    return stmt


@router.get("/products", response_model=list[ProductOut])
def list_products(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ_PRODUCT))],
    q: str | None = None,
    active: bool = Query(default=True),
    category_id: int | None = Query(default=None, ge=1),
    limit: int = Query(default=DEFAULT_PRODUCTS_LIMIT, ge=1, le=MAX_PRODUCTS_PAGE),
    offset: int = Query(default=0, ge=0),
) -> list[Product]:
    stmt = _productos_filtrados(db, q, active, category_id).offset(offset).limit(limit)
    return list(db.scalars(stmt).unique().all())


@router.get("/products/export")
def export_products_csv(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ_PRODUCT))],
    q: str | None = None,
    active: bool = Query(default=True),
    category_id: int | None = Query(default=None, ge=1),
) -> StreamingResponse:
    products = db.scalars(_productos_filtrados(db, q, active, category_id)).unique().all()
    buffer = io.StringIO()
    buffer.write("\ufeff")
    writer = csv.writer(buffer)
    writer.writerow(
        [
            "Nombre",
            "Categoría",
            "Unidad",
            "Precio de costo",
            "Precio de venta",
            "Stock",
            "Stock mínimo",
            "Código de barras",
            "Medicamento",
        ],
    )
    for product in products:
        writer.writerow(
            [
                csv_cell(product.name),
                csv_cell(product.category_name),
                csv_cell(product.unit_name),
                csv_cell(f"{Decimal(product.cost_price):.2f}"),
                csv_cell(f"{Decimal(product.sale_price):.2f}"),
                csv_cell(f"{Decimal(product.stock_quantity):.2f}"),
                csv_cell(f"{Decimal(product.min_stock):.2f}"),
                csv_cell(product.barcode or ""),
                csv_cell("Sí" if product.is_medication else "No"),
            ],
        )
    buffer.seek(0)
    return StreamingResponse(
        iter([buffer.getvalue()]),
        media_type="text/csv; charset=utf-8",
        headers={"Content-Disposition": 'attachment; filename="productos.csv"'},
    )


@router.post("/products", response_model=ProductOut, status_code=status.HTTP_201_CREATED)
def create_product(
    payload: ProductIn,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(ADD_PRODUCT))],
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

    _assert_refs(db, payload.category_id, payload.unit_id)
    if _barcode_en_uso(db, payload.barcode):
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Ya existe un producto activo con ese código de barras.",
        )

    product = Product(**payload.model_dump())
    db.add(product)
    try:
        # why: el flush asigna el id sin cerrar la transacción; el alta y la
        # clave idempotente se confirman juntas, así un reintento con la misma
        # clave no crea un segundo producto — #15.
        db.flush()
        body = ProductOut.model_validate(product).model_dump(mode="json")
        if key:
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
        db.commit()
    except IntegrityError as exc:
        db.rollback()
        if key:
            # why: dos altas concurrentes con la misma clave compiten por el
            # UNIQUE; la que pierde devuelve el resultado ya confirmado — #15.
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
            detail="Ya existe un producto activo con ese código de barras.",
        ) from exc
    return JSONResponse(status_code=status.HTTP_201_CREATED, content=body)


@router.get("/products/{product_id}", response_model=ProductDetailOut)
def get_product(
    product_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ_PRODUCT))],
) -> ProductDetailOut:
    product = _get_product(db, product_id)
    # why: "lotes activos" de la ficha = los que todavía tienen cantidad; los
    # agotados quedan en el historial de movimientos — #15.
    batches = [
        BatchOut.model_validate(batch)
        for batch in batches_fifo(db, product.id)
        if Decimal(batch.quantity) > 0
    ]
    movements = list(
        db.scalars(
            select(StockMovement)
            .where(StockMovement.product_id == product.id)
            .order_by(StockMovement.date.desc(), StockMovement.id.desc())
            .limit(PRODUCT_DETAIL_MOVEMENTS),
        ).all(),
    )
    return ProductDetailOut(
        product=ProductOut.model_validate(product),
        batches=batches,
        movements=[MovementOut.model_validate(row) for row in movements],
    )


@router.patch("/products/{product_id}", response_model=ProductOut)
def update_product(
    product_id: int,
    payload: ProductUpdate,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(CHANGE_PRODUCT))],
) -> Product:
    product = _get_product(db, product_id)
    # why: el stock es la suma de lotes/movimientos; editarlo por PATCH salta
    # el ledger de inventario y deja la trazabilidad inconsistente — #15.
    if "stock_quantity" in payload.model_fields_set:
        # why: el cliente Android depende del `code` para distinguir este
        # rechazo de un 422 de esquema (docs/API_CONTRACT.md §2.14) — #79
        raise InvalidMovementError(
            "El stock no se modifica directamente: registrá un movimiento "
            "(entrada/venta/ajuste/pérdida).",
        )

    campos = payload.model_dump(exclude_unset=True)
    category_id = campos.get("category_id", product.category_id)
    unit_id = campos.get("unit_id", product.unit_id)
    _assert_refs(db, category_id, unit_id)
    if "barcode" in campos and _barcode_en_uso(
        db, campos["barcode"], excluir_id=product.id
    ):
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Ya existe un producto activo con ese código de barras.",
        )

    _aplicar_campos(product, payload)
    _commit(db, "Ya existe un producto activo con ese código de barras.")
    db.refresh(product)
    return product


@router.delete("/products/{product_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_product(
    product_id: int,
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(DELETE_PRODUCT))],
) -> Response:
    product = _get_product(db, product_id)
    # why: borrar un producto con historial rompería el ledger; con movimientos
    # o lotes la baja es lógica (PATCH active=false) — #15.
    movimientos = db.scalar(
        select(func.count()).select_from(StockMovement).where(
            StockMovement.product_id == product.id
        ),
    )
    lotes = db.scalar(
        select(func.count()).select_from(StockBatch).where(StockBatch.product_id == product.id),
    )
    if movimientos or lotes:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="El producto tiene historial de stock: desactivalo en vez de borrarlo.",
        )
    db.delete(product)
    # why: un movimiento o un lote concurrente puede entrar entre el COUNT y el
    # commit; la FK lo rechaza y corresponde 409, no un 500 — #79
    _commit(
        db,
        "El producto tiene historial de stock: desactivalo en vez de borrarlo.",
    )
    return Response(status_code=status.HTTP_204_NO_CONTENT)




def _movement_body(movement: StockMovement, stock_after: Decimal) -> dict:
    return MovementOut(
        id=movement.id,
        product_id=movement.product_id,
        quantity=movement.quantity,
        movement_type=movement.movement_type,
        reference=movement.reference,
        note=movement.note,
        date=movement.date,
        user_id=movement.user_id,
        stock_after=stock_after,
    ).model_dump(mode="json")


@router.post("/movements", response_model=MovementOut, status_code=status.HTTP_201_CREATED)
def create_movement(
    payload: MovementIn,
    request: Request,
    db: Annotated[Session, Depends(get_db)],
    user: Annotated[User, Depends(require_permission(ADD_MOVEMENT))],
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

    validar_movimiento(payload.movement_type, payload.quantity)

    try:
        # why: sin el lock dos movimientos concurrentes leen el mismo stock
        # (lost update) o lo dejan negativo; el FIFO también se serializa — #15.
        product = lock_product(db, payload.product_id)
        if key:
            # why: el replay va después del lock: si otra corrida con la misma
            # clave ya confirmó su movimiento, acá se lee su 201 original en vez
            # de validar el stock contra un estado previo al commit — #74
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
        if product is None:
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail="Producto inexistente.",
            )
        if not product.active:
            # why: un producto dado de baja no admite entradas ni salidas; su
            # stock quedaría moviéndose fuera de los listados activos — #109
            raise InvalidMovementError(
                "El producto está inactivo: no admite movimientos de stock."
            )
        if payload.quantity < 0 and Decimal(product.stock_quantity) + payload.quantity < 0:
            raise InsufficientStockError(
                f"Stock insuficiente. Disponible: {Decimal(product.stock_quantity):.2f}, "
                f"requerido: {abs(payload.quantity):.2f}.",
            )

        movement = StockMovement(
            product_id=product.id,
            quantity=payload.quantity,
            movement_type=payload.movement_type,
            reference=payload.reference,
            note=payload.note,
            date=datetime.now(UTC),
            user_id=user.id,
        )
        db.add(movement)
        db.flush()
        if not aplicar_movimiento(
            db,
            product,
            movement_type=payload.movement_type,
            quantity=payload.quantity,
            lot_number=payload.lot_number,
            expiry_date=payload.expiry_date,
        ):
            product.stock_quantity = Decimal(product.stock_quantity) + payload.quantity
            db.flush()
        body = _movement_body(movement, Decimal(product.stock_quantity))
        if key:
            # why: el movimiento y la clave idempotente se confirman juntos; si
            # el commit falla, un reintento con la misma clave no aplica dos
            # veces el movimiento — #15.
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
        db.commit()
    except DomainError:
        db.rollback()
        raise
    except HTTPException:
        db.rollback()
        raise
    except IntegrityError as exc:
        db.rollback()
        if key:
            # why: una corrida concurrente con la misma clave ganó el UNIQUE;
            # se devuelve su resultado ya confirmado sin repetir el movimiento — #15.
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
            detail="Datos inválidos para el movimiento de stock.",
        ) from exc

    return JSONResponse(status_code=status.HTTP_201_CREATED, content=body)




@router.get("/alerts", response_model=AlertsOut)
def inventory_alerts(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ_PRODUCT))],
) -> AlertsOut:
    low_rows = db.scalars(
        select(Product)
        .options(joinedload(Product.unit))
        .where(Product.active.is_(True), Product.stock_quantity < Product.min_stock)
        .order_by(Product.name),
    ).all()

    hoy = today_local()
    corte = hoy + timedelta(days=EXPIRING_DAYS)
    # why: se incluyen los ya vencidos (expiry_date < corte) porque siguen en
    # depósito y hay que retirarlos; los lotes sin fecha nunca vencen — #15.
    batch_rows = db.scalars(
        select(StockBatch)
        .join(Product, Product.id == StockBatch.product_id)
        .options(joinedload(StockBatch.product))
        .where(
            Product.active.is_(True),
            StockBatch.quantity > 0,
            StockBatch.expiry_date.is_not(None),
            StockBatch.expiry_date < corte,
        )
        .order_by(StockBatch.expiry_date, StockBatch.created_at),
    ).all()

    expiring = []
    for batch in batch_rows:
        dias = (batch.expiry_date - hoy).days
        expiring.append(
            ExpiringBatchOut(
                batch_id=batch.id,
                product_id=batch.product_id,
                product_name=batch.product.name,
                lot_number=batch.lot_number,
                expiry_date=batch.expiry_date,
                quantity=batch.quantity,
                days_remaining=max(dias, 0),
                expired_days=max(-dias, 0),
            ),
        )

    return AlertsOut(
        low_stock=[
            LowStockOut(
                product_id=row.id,
                name=row.name,
                unit_name=row.unit_name,
                stock_quantity=row.stock_quantity,
                min_stock=row.min_stock,
            )
            for row in low_rows
        ],
        expiring_batches=expiring,
    )
