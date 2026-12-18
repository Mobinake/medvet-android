"""pagos parciales: abonos con monto y referencia, ajustes granulares

Revision ID: 0014_partial_payments
Revises: 0013_migration_hardening
Create Date: 2026-12-18 12:00:00
"""

from collections.abc import Sequence

import sqlalchemy as sa

from alembic import op

revision: str = "0014_partial_payments"
down_revision: str | Sequence[str] | None = "0013_migration_hardening"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

TIMESTAMPS = (
    sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
    sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
)


def upgrade() -> None:
    op.add_column("payments", sa.Column("amount", sa.Numeric(precision=10, scale=2), nullable=True))
    op.add_column(
        "payments",
        sa.Column("reference", sa.String(length=100), nullable=False, server_default=""),
    )

    op.create_table(
        "payment_adjustments",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("payment_register_id", sa.Integer(), nullable=False),
        sa.Column("description", sa.String(length=255), nullable=False),
        sa.Column("amount", sa.Numeric(precision=10, scale=2), nullable=False),
        *TIMESTAMPS,
        sa.ForeignKeyConstraint(
            ["payment_register_id"], ["payment_registers.id"], ondelete="CASCADE"
        ),
        sa.PrimaryKeyConstraint("id"),
    )
    op.create_index(
        "ix_payment_adjustments_id", "payment_adjustments", ["id"], unique=False
    )
    op.create_index(
        "ix_payment_adjustments_payment_register_id",
        "payment_adjustments",
        ["payment_register_id"],
        unique=False,
    )


def downgrade() -> None:
    op.drop_index(
        "ix_payment_adjustments_payment_register_id", table_name="payment_adjustments"
    )
    op.drop_index("ix_payment_adjustments_id", table_name="payment_adjustments")
    op.drop_table("payment_adjustments")
    with op.batch_alter_table("payments") as batch:
        batch.drop_column("reference")
        batch.drop_column("amount")
