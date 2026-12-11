"""recordatorios: claim durable con delivered_at

Revision ID: 0012_reminder_delivered_at
Revises: 0011_invoice_number_scope
Create Date: 2026-12-11 18:05:00

why: el CLI inserta y confirma la fila de `reminder_logs` antes de imprimir, así
dos corridas solapadas no emiten el mismo recordatorio; `delivered_at` marca el
fin del envío y una fila con NULL es un claim huérfano que se re-emite — #17.
"""

from collections.abc import Sequence

import sqlalchemy as sa

from alembic import op

revision: str = "0012_reminder_delivered_at"
down_revision: str | Sequence[str] | None = "0011_invoice_number_scope"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.add_column(
        "reminder_logs",
        sa.Column("delivered_at", sa.DateTime(timezone=True), nullable=True),
    )


def downgrade() -> None:
    with op.batch_alter_table("reminder_logs") as batch:
        batch.drop_column("delivered_at")
