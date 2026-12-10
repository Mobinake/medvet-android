"""consulta unica por cita: indice unique en consultations.appointment_id

Revision ID: 0008_consultation_appointment_unique
Revises: 0007_clinical_services
Create Date: 2026-12-10 12:10:00
"""

from collections.abc import Sequence

from alembic import op

revision: str = "0008_consultation_appointment_unique"
down_revision: str | Sequence[str] | None = "0007_clinical_services"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    # why: el enlace cita→consulta es 1:1; sin el UNIQUE dos consultas podían
    # apuntar a la misma cita y dejar `appointments.consultation_id` ambiguo (#46).
    # NULL sigue permitido varias veces (consultas sin cita) en SQLite y PostgreSQL.
    op.create_index(
        "ux_consultations_appointment_id",
        "consultations",
        ["appointment_id"],
        unique=True,
    )


def downgrade() -> None:
    op.drop_index("ux_consultations_appointment_id", table_name="consultations")
