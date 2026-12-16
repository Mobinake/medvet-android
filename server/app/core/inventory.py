"""Reglas de negocio de inventario: validación de movimientos y consumo FIFO.

Espejo de `inventory/models.py` (Django) — `StockBatch.apply_movement` — pero
sobre SQLAlchemy 2. El llamador debe tener el producto bloqueado con
`SELECT ... FOR UPDATE` y cerrar la transacción él mismo (#15).
"""

from datetime import date
from decimal import Decimal

from sqlalchemy import func, select
from sqlalchemy.orm import Session

from app.core.clinical import today_local
from app.core.datetimes import naive_utc
from app.core.errors import InsufficientStockError, InvalidMovementError, LotTraceabilityError
from app.models.inventory import INICIAL_LOT, Product, StockBatch

ZERO = Decimal("0")


def _decimal(value: object | None) -> Decimal:
    return Decimal(str(value if value is not None else 0))


def normalizar_lote(lot_number: str | None) -> str | None:
    limpio = (lot_number or "").strip()
    return limpio or None


def validar_movimiento(movement_type: str, quantity: Decimal) -> None:
    """El signo debe corresponder al tipo: una venta positiva inflaría el stock."""
    if movement_type == "entry" and quantity <= ZERO:
        raise InvalidMovementError("Una entrada debe tener cantidad positiva.")
    if movement_type in ("sale", "loss") and quantity >= ZERO:
        raise InvalidMovementError("Una salida debe tener cantidad negativa.")
    if movement_type == "adjustment" and quantity == ZERO:
        raise InvalidMovementError("Un ajuste no puede ser cero.")


def lock_product(db: Session, product_id: int) -> Product | None:
    """Bloquea la fila del producto: serializa stock y FIFO entre movimientos."""
    stmt = select(Product).where(Product.id == product_id).with_for_update()
    return db.scalars(stmt).first()


def _clave_fifo(batch: StockBatch) -> tuple[bool, bool, date, object, int]:
    """Orden FIFO compartido por `batches_fifo` y el consumo.

    why: `INICIAL-SIN-LOTE` es el stock previo cargado sin lote, no un lote
    real: se consume después de todos los reales aunque no tenga vencimiento,
    para no adelantarse a lotes reales más nuevos — #15
    """
    return (
        batch.lot_number == INICIAL_LOT,
        batch.expiry_date is None,
        batch.expiry_date or date.max,
        # why: un lote releído de SQLite llega naive y uno flusheado en memoria
        # aware; sin normalizar, ordenar o comparar revienta — #79
        naive_utc(batch.created_at),
        batch.id,
    )


def batches_fifo(db: Session, product_id: int) -> list[StockBatch]:
    """Lotes ordenados FIFO: vence primero, sin vencimiento al final, más viejo antes."""
    rows = db.scalars(select(StockBatch).where(StockBatch.product_id == product_id)).all()
    return sorted(rows, key=_clave_fifo)


def _set_stock_from_batches(db: Session, product: Product) -> None:
    """Reescribe `stock_quantity` como suma de lotes (fuente única de verdad)."""
    total = db.scalar(
        select(func.coalesce(func.sum(StockBatch.quantity), 0)).where(
            StockBatch.product_id == product.id
        )
    )
    product.stock_quantity = _decimal(total)
    db.flush()


def aplicar_movimiento(
    db: Session,
    product: Product,
    *,
    movement_type: str,
    quantity: Decimal,
    lot_number: str | None = None,
    expiry_date: date | None = None,
) -> bool:
    """Aplica el movimiento al libro de lotes del producto (FIFO).

    Devuelve True si el producto queda trazado por lotes (el stock se reescribe
    como suma de lotes); False si no usa lotes y el stock va por la vía clásica.
    """
    batches = list(
        db.scalars(
            select(StockBatch)
            .where(StockBatch.product_id == product.id)
            .with_for_update()
        ).all()
    )
    lote = normalizar_lote(lot_number)

    if quantity >= ZERO:
        if lote is None:
            if batches:
                raise LotTraceabilityError(
                    "El producto tiene trazabilidad por lote: "
                    "indicá el número de lote en las entradas.",
                )
            return False
        if lote == INICIAL_LOT and expiry_date is not None:
            # why: el lote sintético es el stock previo sin vencimiento; darle
            # una fecha volvería vencidas unidades que hoy son vendibles — #79
            raise InvalidMovementError(
                f"El lote {INICIAL_LOT} no admite vencimiento: "
                "es el stock previo cargado sin lote.",
            )
        batch = next((row for row in batches if row.lot_number == lote), None)
        # why: el stock previo sin lote se conserva junto al primer lote que se
        # crea. Si ese primer lote ya es `INICIAL-SIN-LOTE`, se suma al mismo
        # batch: crear un segundo viola uq_stock_batches_product_lot — #79
        previo = (
            _decimal(product.stock_quantity)
            if not batches and _decimal(product.stock_quantity) > ZERO
            else ZERO
        )
        if batch is None:
            batch = StockBatch(
                product_id=product.id,
                lot_number=lote,
                quantity=previo if lote == INICIAL_LOT else ZERO,
                expiry_date=expiry_date,
            )
            db.add(batch)
        elif (
            expiry_date is not None
            and batch.expiry_date is not None
            and batch.expiry_date != expiry_date
        ):
            # why: el lote ya tiene unidades con ese vencimiento; pisarlo haría
            # vendibles unidades vencidas al mezclarlas con las nuevas. Nunca se
            # extiende el vencimiento de lo ya cargado — #15
            raise InvalidMovementError(
                f"El lote {lote} ya tiene vencimiento "
                f"{batch.expiry_date.isoformat()}: no se puede recibir con "
                f"vencimiento {expiry_date.isoformat()}. Usá un lote nuevo."
            )
        elif expiry_date is not None and batch.expiry_date is None:
            # why: el lote no tenía fecha; completarla sólo puede acortar la
            # vida útil (nunca alargarla) y deja el lote trazado — #15
            batch.expiry_date = expiry_date
        batch.quantity = _decimal(batch.quantity) + quantity
        db.flush()
        if previo and lote != INICIAL_LOT:
            # why: el stock previo (cargado sin lote) se conserva como lote
            # inicial sin vencimiento; así la suma de lotes sigue siendo el
            # stock completo y nada se pierde — #15.
            db.add(
                StockBatch(
                    product_id=product.id,
                    lot_number=INICIAL_LOT,
                    quantity=previo,
                )
            )
            db.flush()
        _set_stock_from_batches(db, product)
        return True

    # why: salida (venta/pérdida/ajuste negativo) descuenta FIFO — #15.
    if movement_type == "sale" and lote is not None:
        # why: una venta despacha siempre por FIFO; fijar el lote entregado
        # rompería el orden por vencimiento que exige el contrato — #109
        raise InvalidMovementError(
            "Una venta consume por FIFO: no se admite lot_number en ventas."
        )
    if not batches:
        if lote is not None:
            raise InvalidMovementError(f"El lote {lote} no existe para este producto.")
        return False
    consumibles = [row for row in batches if _decimal(row.quantity) > ZERO]
    hoy = today_local()
    if movement_type == "sale":
        # why: una venta no despacha vencidos; el lote vencido se aparta para
        # registrarlo como pérdida, no para entregarlo al cliente — #15.
        consumibles = [
            row for row in consumibles if row.expiry_date is None or row.expiry_date >= hoy
        ]
    requerido = -quantity
    if lote is not None:
        # why: en pérdidas/ajustes negativos se puede dar de baja un lote
        # puntual (p. ej. uno vencido); debe existir y alcanzar — #109
        batch = next((row for row in batches if row.lot_number == lote), None)
        if batch is None:
            raise InvalidMovementError(f"El lote {lote} no existe para este producto.")
        disponible = _decimal(batch.quantity)
        if disponible < requerido:
            raise InsufficientStockError(
                f"Stock insuficiente en el lote {lote}. "
                f"Disponible: {disponible}, requerido: {requerido}.",
            )
        consumibles = [batch]
    disponible = sum((_decimal(row.quantity) for row in consumibles), ZERO)
    if disponible < requerido:
        raise InsufficientStockError(
            f"Stock insuficiente. Disponible en lotes: {disponible}, requerido: {requerido}.",
        )

    consumibles.sort(key=_clave_fifo)
    restante = requerido
    for batch in consumibles:
        if restante <= ZERO:
            break
        toma = min(_decimal(batch.quantity), restante)
        batch.quantity = _decimal(batch.quantity) - toma
        restante -= toma
    db.flush()
    _set_stock_from_batches(db, product)
    return True
