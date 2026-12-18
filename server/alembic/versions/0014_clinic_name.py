"""clínica: nombre inicial cargado desde el signup

Revision ID: 0014_clinic_name
Revises: 0013_migration_hardening
Create Date: 2026-12-18 10:00:00
"""

from collections.abc import Sequence

import sqlalchemy as sa

from alembic import op

revision: str = "0014_clinic_name"
down_revision: str | Sequence[str] | None = "0013_migration_hardening"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.add_column(
        "clinic_config",
        sa.Column("clinic_name", sa.String(length=150), nullable=False, server_default=""),
    )


def downgrade() -> None:
    with op.batch_alter_table("clinic_config") as batch:
        batch.drop_column("clinic_name")
