"""pagos y facturacion: series, facturas, cobros en cuotas y vinculo con servicios

Revision ID: 0009_payments_invoicing
Revises: 0008_consult_appt_unique
Create Date: 2026-12-11 10:20:00
"""

from collections.abc import Sequence

import sqlalchemy as sa

from alembic import op

revision: str = "0009_payments_invoicing"
down_revision: str | Sequence[str] | None = "0008_consult_appt_unique"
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
        "invoice_series",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("timbrado", sa.String(length=50), nullable=False),
        sa.Column("serie", sa.String(length=20), nullable=False),
        sa.Column("name", sa.String(length=100), nullable=False),
        sa.Column("start_number", sa.Integer(), nullable=False),
        sa.Column("current_number", sa.Integer(), nullable=False),
        sa.Column("valid_from", sa.Date(), nullable=False),
        sa.Column("valid_until", sa.Date(), nullable=False),
        sa.Column("active", sa.Boolean(), nullable=False),
        sa.Column("created_by_id", sa.Integer(), nullable=True),
        *TIMESTAMPS,
        sa.ForeignKeyConstraint(["created_by_id"], ["users.id"], ondelete="SET NULL"),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("timbrado"),
    )
    _indexes("invoice_series", ["serie", "valid_from", "valid_until", "active", "created_by_id"])

    op.create_table(
        "invoices",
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
        *TIMESTAMPS,
        sa.ForeignKeyConstraint(["serie_id"], ["invoice_series.id"], ondelete="RESTRICT"),
        sa.ForeignKeyConstraint(["client_id"], ["clients.id"], ondelete="RESTRICT"),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("number"),
    )
    _indexes("invoices", ["serie_id", "date", "client_id"])

    op.create_table(
        "invoice_lines",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("invoice_id", sa.Integer(), nullable=False),
        sa.Column("description", sa.String(length=255), nullable=False),
        sa.Column("quantity", sa.Numeric(precision=10, scale=2), nullable=False),
        sa.Column("unit_price", sa.Numeric(precision=10, scale=2), nullable=False),
        sa.Column("total_price", sa.Numeric(precision=12, scale=2), nullable=False),
        *TIMESTAMPS,
        sa.ForeignKeyConstraint(["invoice_id"], ["invoices.id"], ondelete="CASCADE"),
        sa.PrimaryKeyConstraint("id"),
    )
    _indexes("invoice_lines", ["invoice_id"])

    op.create_table(
        "payment_methods",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("name", sa.String(length=100), nullable=False),
        *TIMESTAMPS,
        sa.PrimaryKeyConstraint("id"),
    )
    _indexes("payment_methods", ["name"])

    op.create_table(
        "payment_registers",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("installment", sa.Integer(), nullable=False),
        sa.Column(
            "discount_or_increase", sa.Numeric(precision=10, scale=2), nullable=True
        ),
        sa.Column("total", sa.Numeric(precision=10, scale=2), nullable=False),
        sa.Column("installment_value", sa.Numeric(precision=10, scale=2), nullable=False),
        sa.Column("note", sa.Text(), nullable=False),
        sa.Column("invoice_id", sa.Integer(), nullable=True),
        *TIMESTAMPS,
        sa.ForeignKeyConstraint(["invoice_id"], ["invoices.id"], ondelete="RESTRICT"),
        sa.PrimaryKeyConstraint("id"),
    )
    _indexes("payment_registers", ["invoice_id"])

    op.create_table(
        "payments",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("payment_register_id", sa.Integer(), nullable=False),
        sa.Column("payment_method_id", sa.Integer(), nullable=False),
        sa.Column("date", sa.Date(), nullable=False),
        *TIMESTAMPS,
        sa.ForeignKeyConstraint(
            ["payment_register_id"], ["payment_registers.id"], ondelete="CASCADE"
        ),
        sa.ForeignKeyConstraint(
            ["payment_method_id"], ["payment_methods.id"], ondelete="RESTRICT"
        ),
        sa.PrimaryKeyConstraint("id"),
    )
    _indexes("payments", ["payment_register_id", "payment_method_id", "date"])

    op.add_column("services", sa.Column("payment_id", sa.Integer(), nullable=True))
    op.add_column("services", sa.Column("invoice_id", sa.Integer(), nullable=True))
    op.create_index("ix_services_payment_id", "services", ["payment_id"], unique=False)
    op.create_index("ix_services_invoice_id", "services", ["invoice_id"], unique=False)

    # why: SQLite no soporta ADD CONSTRAINT sobre una tabla existente; las FK
    # quedan declaradas sólo en PostgreSQL, igual que en 0007 — #13.
    if op.get_bind().dialect.name == "postgresql":
        op.create_foreign_key(
            "fk_services_payment_id",
            "services",
            "payment_registers",
            ["payment_id"],
            ["id"],
            ondelete="RESTRICT",
        )
        op.create_foreign_key(
            "fk_services_invoice_id",
            "services",
            "invoices",
            ["invoice_id"],
            ["id"],
            ondelete="RESTRICT",
        )


def downgrade() -> None:
    if op.get_bind().dialect.name == "postgresql":
        op.drop_constraint("fk_services_invoice_id", "services", type_="foreignkey")
        op.drop_constraint("fk_services_payment_id", "services", type_="foreignkey")
    op.drop_index("ix_services_invoice_id", table_name="services")
    op.drop_index("ix_services_payment_id", table_name="services")
    op.drop_column("services", "invoice_id")
    op.drop_column("services", "payment_id")

    for column in ("payment_register_id", "payment_method_id", "date"):
        op.drop_index(f"ix_payments_{column}", table_name="payments")
    op.drop_index("ix_payments_id", table_name="payments")
    op.drop_table("payments")

    op.drop_index("ix_payment_registers_invoice_id", table_name="payment_registers")
    op.drop_index("ix_payment_registers_id", table_name="payment_registers")
    op.drop_table("payment_registers")

    op.drop_index("ix_payment_methods_name", table_name="payment_methods")
    op.drop_index("ix_payment_methods_id", table_name="payment_methods")
    op.drop_table("payment_methods")

    op.drop_index("ix_invoice_lines_invoice_id", table_name="invoice_lines")
    op.drop_index("ix_invoice_lines_id", table_name="invoice_lines")
    op.drop_table("invoice_lines")

    for column in ("serie_id", "date", "client_id"):
        op.drop_index(f"ix_invoices_{column}", table_name="invoices")
    op.drop_index("ix_invoices_id", table_name="invoices")
    op.drop_table("invoices")

    for column in ("serie", "valid_from", "valid_until", "active", "created_by_id"):
        op.drop_index(f"ix_invoice_series_{column}", table_name="invoice_series")
    op.drop_index("ix_invoice_series_id", table_name="invoice_series")
    op.drop_table("invoice_series")
