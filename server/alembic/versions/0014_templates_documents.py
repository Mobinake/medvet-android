"""plantillas documentales y repositorio de documentos por animal/cliente

Revision ID: 0014_templates_documents
Revises: 0013_migration_hardening
Create Date: 2026-12-18 10:00:00
"""

from collections.abc import Sequence

import sqlalchemy as sa

from alembic import op

revision: str = "0014_templates_documents"
down_revision: str | Sequence[str] | None = "0013_migration_hardening"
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
        "templates",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("name", sa.String(length=180), nullable=False),
        sa.Column("description", sa.Text(), nullable=True),
        sa.Column("kind", sa.String(length=20), nullable=False, server_default="text"),
        sa.Column("text", sa.Text(), nullable=True),
        sa.Column("required", sa.Boolean(), nullable=False, server_default=sa.false()),
        sa.Column("has_expiry_date", sa.Boolean(), nullable=False, server_default=sa.false()),
        sa.Column("deleted_at", sa.DateTime(timezone=True), nullable=True),
        *TIMESTAMPS,
        sa.CheckConstraint("kind IN ('text', 'file_descriptor')", name="ck_templates_kind"),
        sa.PrimaryKeyConstraint("id"),
    )
    _indexes("templates", ["name"])

    op.create_table(
        "documents",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("animal_id", sa.Integer(), nullable=True),
        sa.Column("client_id", sa.Integer(), nullable=True),
        sa.Column("template_id", sa.Integer(), nullable=True),
        sa.Column("name", sa.String(length=255), nullable=False),
        sa.Column("mime_type", sa.String(length=128), nullable=False),
        sa.Column("file_size", sa.Integer(), nullable=False),
        sa.Column("storage_name", sa.String(length=255), nullable=False),
        sa.Column("expiry_date", sa.Date(), nullable=True),
        sa.Column("deleted_at", sa.DateTime(timezone=True), nullable=True),
        *TIMESTAMPS,
        sa.CheckConstraint(
            "animal_id IS NOT NULL OR client_id IS NOT NULL",
            name="ck_documents_subject",
        ),
        sa.ForeignKeyConstraint(["animal_id"], ["animals.id"], ondelete="SET NULL"),
        sa.ForeignKeyConstraint(["client_id"], ["clients.id"], ondelete="SET NULL"),
        sa.ForeignKeyConstraint(["template_id"], ["templates.id"], ondelete="SET NULL"),
        sa.PrimaryKeyConstraint("id"),
    )
    _indexes(
        "documents",
        ["animal_id", "client_id", "template_id", "expiry_date", "deleted_at"],
    )


def downgrade() -> None:
    for column in ("deleted_at", "expiry_date", "template_id", "client_id", "animal_id"):
        op.drop_index(f"ix_documents_{column}", table_name="documents")
    op.drop_index("ix_documents_id", table_name="documents")
    op.drop_table("documents")
    op.drop_index("ix_templates_name", table_name="templates")
    op.drop_index("ix_templates_id", table_name="templates")
    op.drop_table("templates")
