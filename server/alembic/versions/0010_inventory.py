"""inventario: categorias, unidades, productos, movimientos y lotes FIFO

Revision ID: 0010_inventory
Revises: 0009_payments_invoicing
Create Date: 2026-12-11 09:00:00
"""

from collections.abc import Sequence

import sqlalchemy as sa

from alembic import op

revision: str = "0010_inventory"
down_revision: str | Sequence[str] | None = "0009_payments_invoicing"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

TIMESTAMPS = (
    sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
    sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
)


def _indexes(table: str, columns: Sequence[str]) -> None:
    op.create_index(f"ix_{table}_id", table, ["id"], unique=False)
    for column in columns:
        op.create_index(f"ix_{table}_{column}", table, [column], unique=False)


def upgrade() -> None:
    op.create_table(
        "inventory_categories",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("name", sa.String(length=100), nullable=False),
        sa.Column("description", sa.Text(), nullable=True),
        *TIMESTAMPS,
        sa.PrimaryKeyConstraint("id"),
    )
    _indexes("inventory_categories", ["name"])

    op.create_table(
        "inventory_units",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("name", sa.String(length=50), nullable=False),
        *TIMESTAMPS,
        sa.PrimaryKeyConstraint("id"),
    )
    _indexes("inventory_units", ["name"])

    op.create_table(
        "products",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("name", sa.String(length=200), nullable=False),
        sa.Column("category_id", sa.Integer(), nullable=False),
        sa.Column("unit_id", sa.Integer(), nullable=False),
        sa.Column("description", sa.Text(), nullable=True),
        sa.Column("cost_price", sa.Numeric(precision=10, scale=2), nullable=False),
        sa.Column("sale_price", sa.Numeric(precision=10, scale=2), nullable=False),
        sa.Column("stock_quantity", sa.Numeric(precision=10, scale=2), nullable=False),
        sa.Column("min_stock", sa.Numeric(precision=10, scale=2), nullable=False),
        sa.Column("barcode", sa.String(length=100), nullable=True),
        sa.Column("is_medication", sa.Boolean(), nullable=False, server_default=sa.false()),
        sa.Column("active", sa.Boolean(), nullable=False, server_default=sa.true()),
        *TIMESTAMPS,
        sa.CheckConstraint("stock_quantity >= 0", name="product_stock_non_negative"),
        sa.ForeignKeyConstraint(["category_id"], ["inventory_categories.id"], ondelete="RESTRICT"),
        sa.ForeignKeyConstraint(["unit_id"], ["inventory_units.id"], ondelete="RESTRICT"),
        sa.PrimaryKeyConstraint("id"),
    )
    _indexes("products", ["name", "category_id", "unit_id"])
    # why: solo compite el barcode de productos activos; dar de baja uno libera
    # el código sin borrar su historial de movimientos — #15.
    op.create_index(
        "ux_products_barcode_active",
        "products",
        ["barcode"],
        unique=True,
        sqlite_where=sa.text("active = 1 AND barcode IS NOT NULL AND barcode <> ''"),
        postgresql_where=sa.text("active AND barcode IS NOT NULL AND barcode <> ''"),
    )

    op.create_table(
        "stock_movements",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("product_id", sa.Integer(), nullable=False),
        sa.Column("quantity", sa.Numeric(precision=10, scale=2), nullable=False),
        sa.Column("movement_type", sa.String(length=20), nullable=False),
        sa.Column("reference", sa.String(length=100), nullable=True),
        sa.Column("note", sa.Text(), nullable=True),
        sa.Column("date", sa.DateTime(timezone=True), nullable=False),
        sa.Column("user_id", sa.Integer(), nullable=True),
        *TIMESTAMPS,
        sa.ForeignKeyConstraint(["product_id"], ["products.id"], ondelete="CASCADE"),
        sa.ForeignKeyConstraint(["user_id"], ["users.id"], ondelete="SET NULL"),
        sa.PrimaryKeyConstraint("id"),
    )
    _indexes("stock_movements", ["product_id", "movement_type", "date", "user_id"])
    op.create_index(
        "ix_stock_movements_product_date",
        "stock_movements",
        ["product_id", "date"],
        unique=False,
    )

    op.create_table(
        "stock_batches",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("product_id", sa.Integer(), nullable=False),
        sa.Column("lot_number", sa.String(length=100), nullable=False),
        sa.Column("expiry_date", sa.Date(), nullable=True),
        sa.Column("quantity", sa.Numeric(precision=10, scale=2), nullable=False),
        *TIMESTAMPS,
        sa.CheckConstraint("quantity >= 0", name="batch_quantity_non_negative"),
        sa.ForeignKeyConstraint(["product_id"], ["products.id"], ondelete="RESTRICT"),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("product_id", "lot_number", name="uq_stock_batches_product_lot"),
    )
    _indexes("stock_batches", ["product_id"])
    op.create_index(
        "ix_stock_batches_product_expiry",
        "stock_batches",
        ["product_id", "expiry_date"],
        unique=False,
    )


def downgrade() -> None:
    op.drop_table("stock_batches")
    op.drop_table("stock_movements")
    op.drop_table("products")
    op.drop_table("inventory_units")
    op.drop_table("inventory_categories")
