"""agenda: day locks, consultation_id y unicidad parcial de slots

Revision ID: 0004_appointment_slots
Revises: 0003_catalogs_clients_animals
Create Date: 2026-12-09 18:20:00
"""

from collections.abc import Sequence

import sqlalchemy as sa

from alembic import op

revision: str = "0004_appointment_slots"
down_revision: str | Sequence[str] | None = "0003_catalogs_clients_animals"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

BLOCKING = "'pending', 'confirmed', 'in_consultation', 'attended'"


def upgrade() -> None:
    op.create_table(
        "appointment_day_locks",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("day", sa.Date(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("day"),
    )
    op.create_index("ix_appointment_day_locks_id", "appointment_day_locks", ["id"])
    op.create_index("ix_appointment_day_locks_day", "appointment_day_locks", ["day"])

    op.execute("UPDATE appointments SET notes = '' WHERE notes IS NULL")

    with op.batch_alter_table("appointments") as batch:
        batch.add_column(sa.Column("consultation_id", sa.Integer(), nullable=True))
        batch.alter_column(
            "notes",
            existing_type=sa.Text(),
            nullable=False,
            server_default="",
        )

    op.create_index(
        "ux_appointments_blocking_professional_start",
        "appointments",
        ["professional_id", "start_at"],
        unique=True,
        postgresql_where=sa.text(f"status IN ({BLOCKING}) AND professional_id IS NOT NULL"),
        sqlite_where=sa.text(f"status IN ({BLOCKING}) AND professional_id IS NOT NULL"),
    )
    op.create_index(
        "ux_appointments_blocking_start",
        "appointments",
        ["start_at"],
        unique=True,
        postgresql_where=sa.text(f"status IN ({BLOCKING}) AND professional_id IS NULL"),
        sqlite_where=sa.text(f"status IN ({BLOCKING}) AND professional_id IS NULL"),
    )


def downgrade() -> None:
    op.drop_index("ux_appointments_blocking_start", table_name="appointments")
    op.drop_index("ux_appointments_blocking_professional_start", table_name="appointments")
    with op.batch_alter_table("appointments") as batch:
        batch.alter_column("notes", existing_type=sa.Text(), nullable=True)
        batch.drop_column("consultation_id")
    op.drop_index("ix_appointment_day_locks_day", table_name="appointment_day_locks")
    op.drop_index("ix_appointment_day_locks_id", table_name="appointment_day_locks")
    op.drop_table("appointment_day_locks")