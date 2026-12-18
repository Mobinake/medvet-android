"""config clinica: perfil institucional, fiscal, contacto y datos bancarios

Revision ID: 0014_clinic_profile_fields
Revises: 0013_migration_hardening
Create Date: 2026-12-18 10:00:00
"""

from collections.abc import Sequence

import sqlalchemy as sa

from alembic import op

revision: str = "0014_clinic_profile_fields"
down_revision: str | Sequence[str] | None = "0013_migration_hardening"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

COLUMNS: tuple[tuple[str, int], ...] = (
    ("commercial_name", 150),
    ("legal_name", 180),
    ("tax_id", 40),
    ("address", 255),
    ("phone", 40),
    ("whatsapp", 40),
    ("contact_email", 254),
    ("bank_name", 180),
    ("bank_account_name", 180),
    ("bank_account_number", 60),
    ("bank_iban", 40),
    ("bank_alias", 100),
)


def upgrade() -> None:
    for name, length in COLUMNS:
        op.add_column(
            "clinic_config",
            sa.Column(name, sa.String(length=length), nullable=False, server_default=""),
        )


def downgrade() -> None:
    with op.batch_alter_table("clinic_config") as batch:
        for name, _ in reversed(COLUMNS):
            batch.drop_column(name)
