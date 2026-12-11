"""numero de factura unico por serie (no global)

Revision ID: 0011_invoice_number_scope
Revises: 0010_inventory
Create Date: 2026-12-11 16:20:00

why: dos series pueden compartir el prefijo `serie` (renovación de timbrado) y
ambas emiten `001-001-0000001`; el número es único dentro de la serie — #13.
"""

from collections.abc import Sequence

import sqlalchemy as sa

from alembic import op

revision: str = "0011_invoice_number_scope"
down_revision: str | Sequence[str] | None = "0010_inventory"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

COLUMNAS = (
    "id",
    "serie_id",
    "number",
    "date",
    "client_id",
    "client_name",
    "client_cedula",
    "client_address",
    "total_amount",
    "tax_amount",
    "exempt_amount",
    "payment_method",
    "notes",
    "created_at",
    "updated_at",
)

INDICES = ("id", "serie_id", "date", "client_id")


def _columnas() -> list[sa.Column]:
    """Columnas frescas: un objeto Column no puede pertenecer a dos tablas."""
    return [
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("serie_id", sa.Integer(), nullable=False),
        sa.Column("number", sa.String(length=50), nullable=False),
        sa.Column("date", sa.Date(), nullable=False),
        sa.Column("client_id", sa.Integer(), nullable=True),
        sa.Column("client_name", sa.String(length=255), nullable=False),
        sa.Column("client_cedula", sa.String(length=15), nullable=False),
        sa.Column("client_address", sa.String(length=255), nullable=False),
        sa.Column("total_amount", sa.Numeric(precision=12, scale=2), nullable=False),
        sa.Column("tax_amount", sa.Numeric(precision=12, scale=2), nullable=False),
        sa.Column("exempt_amount", sa.Numeric(precision=12, scale=2), nullable=False),
        sa.Column("payment_method", sa.String(length=20), nullable=False),
        sa.Column("notes", sa.Text(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
    ]


def _reconstruir(nombre: str, unica: sa.UniqueConstraint) -> None:
    """Recrea `invoices` copiando las filas y deja `nombre` como tabla temporal."""
    op.create_table(
        nombre,
        *_columnas(),
        sa.ForeignKeyConstraint(["serie_id"], ["invoice_series.id"], ondelete="RESTRICT"),
        sa.ForeignKeyConstraint(["client_id"], ["clients.id"], ondelete="RESTRICT"),
        sa.PrimaryKeyConstraint("id"),
        unica,
    )
    columnas = ", ".join(COLUMNAS)
    op.execute(f"INSERT INTO {nombre} ({columnas}) SELECT {columnas} FROM invoices")
    op.drop_table("invoices")
    op.rename_table(nombre, "invoices")
    for columna in INDICES:
        op.create_index(f"ix_invoices_{columna}", "invoices", [columna])


def upgrade() -> None:
    if op.get_bind().dialect.name == "postgresql":
        op.drop_constraint("invoices_number_key", "invoices", type_="unique")
        op.create_unique_constraint(
            "uq_invoices_serie_number", "invoices", ["serie_id", "number"]
        )
        return

    # SQLite no permite quitar un UNIQUE sin reconstruir la tabla; el FK de
    # invoice_lines apunta a invoices.id, que se conserva al copiar las filas.
    op.execute("PRAGMA foreign_keys=OFF")
    _reconstruir(
        "invoices_nuevo",
        sa.UniqueConstraint("serie_id", "number", name="uq_invoices_serie_number"),
    )
    op.execute("PRAGMA foreign_keys=ON")


def downgrade() -> None:
    if op.get_bind().dialect.name == "postgresql":
        op.drop_constraint("uq_invoices_serie_number", "invoices", type_="unique")
        op.create_unique_constraint("invoices_number_key", "invoices", ["number"])
        return

    op.execute("PRAGMA foreign_keys=OFF")
    _reconstruir("invoices_viejo", sa.UniqueConstraint("number"))
    op.execute("PRAGMA foreign_keys=ON")
