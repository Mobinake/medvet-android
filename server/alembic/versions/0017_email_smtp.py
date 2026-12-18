"""correo: configuración SMTP de la clínica e historial email_logs

Revision ID: 0014_email_smtp
Revises: 0013_migration_hardening
Create Date: 2026-12-18 10:00:00
"""

from collections.abc import Sequence

import sqlalchemy as sa

from alembic import op

revision: str = "0017_email_smtp"
down_revision: str | Sequence[str] | None = "0016_clinic_profile_fields"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

_SMTP_COLUMNS: tuple[tuple[str, sa.types.TypeEngine], ...] = (
    ("smtp_host", sa.String(length=255)),
    ("smtp_port", sa.Integer()),
    ("smtp_encryption", sa.String(length=16)),
    ("smtp_user", sa.String(length=255)),
    ("smtp_password_encrypted", sa.Text()),
    ("smtp_from_email", sa.String(length=320)),
    ("smtp_reply_to_email", sa.String(length=320)),
)


def upgrade() -> None:
    with op.batch_alter_table("clinic_config") as batch:
        for name, column_type in _SMTP_COLUMNS:
            nullable = name != "smtp_encryption"
            batch.add_column(
                sa.Column(
                    name,
                    column_type,
                    nullable=nullable,
                    server_default="none" if name == "smtp_encryption" else None,
                )
            )

    op.create_table(
        "email_logs",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("created_by_id", sa.Integer(), nullable=True),
        sa.Column("to_email", sa.String(length=320), nullable=False),
        sa.Column("subject", sa.String(length=255), nullable=False),
        sa.Column("body", sa.Text(), nullable=False),
        sa.Column("kind", sa.String(length=16), nullable=False),
        sa.Column("status", sa.String(length=16), nullable=False),
        sa.Column("error", sa.Text(), nullable=True),
        sa.Column("attachment_name", sa.String(length=255), nullable=True),
        sa.Column("sent_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.CheckConstraint(
            "kind IN ('document', 'notice', 'test')", name="ck_email_logs_kind"
        ),
        sa.CheckConstraint("status IN ('sent', 'failed')", name="ck_email_logs_status"),
        sa.ForeignKeyConstraint(["created_by_id"], ["users.id"], ondelete="SET NULL"),
        sa.PrimaryKeyConstraint("id"),
    )
    op.create_index("ix_email_logs_id", "email_logs", ["id"], unique=False)


def downgrade() -> None:
    op.drop_index("ix_email_logs_id", table_name="email_logs")
    op.drop_table("email_logs")
    with op.batch_alter_table("clinic_config") as batch:
        for name, _ in reversed(_SMTP_COLUMNS):
            batch.drop_column(name)
