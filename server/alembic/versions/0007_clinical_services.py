"""servicios clinicos: catalogos, consultas, vacunas, examenes, adjuntos y refuerzos

Revision ID: 0007_clinical_services
Revises: 0006_idempotency_scope
Create Date: 2026-12-10 09:30:00
"""

from collections.abc import Sequence

import sqlalchemy as sa

from alembic import op

revision: str = "0007_clinical_services"
down_revision: str | Sequence[str] | None = "0006_idempotency_scope"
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
        "consultation_types",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("name", sa.String(length=100), nullable=False),
        sa.Column("price", sa.Numeric(precision=10, scale=2), nullable=False),
        *TIMESTAMPS,
        sa.PrimaryKeyConstraint("id"),
    )
    _indexes("consultation_types", ["name"])

    op.create_table(
        "vaccine_types",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("name", sa.String(length=100), nullable=False),
        sa.Column("price", sa.Numeric(precision=10, scale=2), nullable=False),
        sa.Column("vaccine_for_id", sa.Integer(), nullable=True),
        sa.Column("booster_frequency", sa.String(length=10), nullable=False),
        *TIMESTAMPS,
        sa.ForeignKeyConstraint(["vaccine_for_id"], ["species.id"], ondelete="CASCADE"),
        sa.PrimaryKeyConstraint("id"),
    )
    _indexes("vaccine_types", ["name", "vaccine_for_id"])

    op.create_table(
        "exam_categories",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("name", sa.String(length=100), nullable=False),
        *TIMESTAMPS,
        sa.PrimaryKeyConstraint("id"),
    )
    _indexes("exam_categories", ["name"])

    op.create_table(
        "exam_names",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("name", sa.String(length=100), nullable=False),
        sa.Column("price", sa.Numeric(precision=10, scale=2), nullable=False),
        sa.Column("category_id", sa.Integer(), nullable=False),
        *TIMESTAMPS,
        sa.ForeignKeyConstraint(["category_id"], ["exam_categories.id"], ondelete="RESTRICT"),
        sa.PrimaryKeyConstraint("id"),
    )
    _indexes("exam_names", ["name", "category_id"])

    op.create_table(
        "services",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("animal_id", sa.Integer(), nullable=False),
        sa.Column("service_type", sa.String(length=20), nullable=False),
        sa.Column("date", sa.Date(), nullable=False),
        sa.Column("service_cost", sa.Numeric(precision=10, scale=2), nullable=True),
        *TIMESTAMPS,
        sa.ForeignKeyConstraint(["animal_id"], ["animals.id"], ondelete="CASCADE"),
        sa.PrimaryKeyConstraint("id"),
    )
    _indexes("services", ["animal_id", "service_type", "date"])

    op.create_table(
        "consultations",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("consultation_type_id", sa.Integer(), nullable=False),
        sa.Column("appointment_id", sa.Integer(), nullable=True),
        sa.Column("title", sa.String(length=255), nullable=False),
        sa.Column("temperature", sa.Numeric(precision=4, scale=1), nullable=True),
        sa.Column("bodyweight", sa.Numeric(precision=6, scale=2), nullable=True),
        sa.Column("body_condition", sa.String(length=1), nullable=False),
        sa.Column("hydration", sa.String(length=25), nullable=False),
        sa.Column("mucous_membrane", sa.String(length=10), nullable=False),
        sa.Column("palpable_thyroid", sa.String(length=10), nullable=False),
        sa.Column("palpable_thyroid_note", sa.String(length=255), nullable=False),
        sa.Column("auscultation", sa.String(length=10), nullable=False),
        sa.Column("auscultation_note", sa.String(length=255), nullable=False),
        sa.Column("abdominal_palpation", sa.String(length=10), nullable=False),
        sa.Column("abdominal_palpation_note", sa.String(length=255), nullable=False),
        sa.Column("additional_findings", sa.Text(), nullable=False),
        sa.Column("indications", sa.Text(), nullable=False),
        sa.ForeignKeyConstraint(["id"], ["services.id"], ondelete="CASCADE"),
        sa.ForeignKeyConstraint(
            ["consultation_type_id"], ["consultation_types.id"], ondelete="RESTRICT"
        ),
        sa.ForeignKeyConstraint(["appointment_id"], ["appointments.id"], ondelete="SET NULL"),
        sa.PrimaryKeyConstraint("id"),
    )
    _indexes("consultations", ["consultation_type_id", "appointment_id"])

    op.create_table(
        "vaccines",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("vaccine_type_id", sa.Integer(), nullable=False),
        sa.Column("vaccine_in_consultation_id", sa.Integer(), nullable=True),
        sa.Column("lot", sa.String(length=255), nullable=False),
        sa.Column("booster", sa.Date(), nullable=True),
        sa.Column("booster_frequency", sa.String(length=10), nullable=False),
        sa.Column("note", sa.Text(), nullable=False),
        sa.ForeignKeyConstraint(["id"], ["services.id"], ondelete="CASCADE"),
        sa.ForeignKeyConstraint(["vaccine_type_id"], ["vaccine_types.id"], ondelete="RESTRICT"),
        sa.ForeignKeyConstraint(
            ["vaccine_in_consultation_id"], ["consultations.id"], ondelete="SET NULL"
        ),
        sa.PrimaryKeyConstraint("id"),
    )
    _indexes("vaccines", ["vaccine_type_id", "vaccine_in_consultation_id", "booster"])

    op.create_table(
        "exams",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("exam_in_consultation_id", sa.Integer(), nullable=True),
        sa.Column("exam_type", sa.String(length=10), nullable=False),
        sa.Column("note", sa.Text(), nullable=False),
        sa.Column("attachment_name", sa.String(length=255), nullable=False),
        sa.Column("attachment_path", sa.String(length=512), nullable=False),
        sa.ForeignKeyConstraint(["id"], ["services.id"], ondelete="CASCADE"),
        sa.ForeignKeyConstraint(
            ["exam_in_consultation_id"], ["consultations.id"], ondelete="SET NULL"
        ),
        sa.PrimaryKeyConstraint("id"),
    )
    _indexes("exams", ["exam_in_consultation_id"])

    op.create_table(
        "exam_items",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("exam_id", sa.Integer(), nullable=False),
        sa.Column("exam_name_id", sa.Integer(), nullable=False),
        sa.ForeignKeyConstraint(["exam_id"], ["exams.id"], ondelete="CASCADE"),
        sa.ForeignKeyConstraint(["exam_name_id"], ["exam_names.id"], ondelete="RESTRICT"),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("exam_id", "exam_name_id", name="uq_exam_items_exam_name"),
    )
    _indexes("exam_items", ["exam_id", "exam_name_id"])

    op.create_table(
        "reminder_logs",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("kind", sa.String(length=20), nullable=False),
        sa.Column("subject_id", sa.Integer(), nullable=False),
        sa.Column("target_date", sa.Date(), nullable=False),
        sa.Column("sent_at", sa.DateTime(timezone=True), nullable=False),
        *TIMESTAMPS,
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint(
            "kind", "subject_id", "target_date", name="uq_reminder_logs_envio"
        ),
    )
    _indexes("reminder_logs", ["target_date"])
    op.create_index(
        "ix_reminder_logs_kind_target_date",
        "reminder_logs",
        ["kind", "target_date"],
        unique=False,
    )

    op.create_index(
        "ux_appointments_consultation_id",
        "appointments",
        ["consultation_id"],
        unique=True,
    )
    if op.get_bind().dialect.name == "postgresql":
        op.create_foreign_key(
            "fk_appointments_consultation_id",
            "appointments",
            "consultations",
            ["consultation_id"],
            ["id"],
            ondelete="SET NULL",
        )


def downgrade() -> None:
    if op.get_bind().dialect.name == "postgresql":
        op.drop_constraint(
            "fk_appointments_consultation_id", "appointments", type_="foreignkey"
        )
    op.drop_index("ux_appointments_consultation_id", table_name="appointments")
    op.drop_index("ix_reminder_logs_kind_target_date", table_name="reminder_logs")
    for column in ("target_date",):
        op.drop_index(f"ix_reminder_logs_{column}", table_name="reminder_logs")
    op.drop_index("ix_reminder_logs_id", table_name="reminder_logs")
    op.drop_table("reminder_logs")
    for column in ("exam_id", "exam_name_id"):
        op.drop_index(f"ix_exam_items_{column}", table_name="exam_items")
    op.drop_index("ix_exam_items_id", table_name="exam_items")
    op.drop_table("exam_items")
    for column in ("exam_in_consultation_id",):
        op.drop_index(f"ix_exams_{column}", table_name="exams")
    op.drop_index("ix_exams_id", table_name="exams")
    op.drop_table("exams")
    for column in ("vaccine_type_id", "vaccine_in_consultation_id", "booster"):
        op.drop_index(f"ix_vaccines_{column}", table_name="vaccines")
    op.drop_index("ix_vaccines_id", table_name="vaccines")
    op.drop_table("vaccines")
    for column in ("consultation_type_id", "appointment_id"):
        op.drop_index(f"ix_consultations_{column}", table_name="consultations")
    op.drop_index("ix_consultations_id", table_name="consultations")
    op.drop_table("consultations")
    for column in ("animal_id", "service_type", "date"):
        op.drop_index(f"ix_services_{column}", table_name="services")
    op.drop_index("ix_services_id", table_name="services")
    op.drop_table("services")
    for column in ("name", "category_id"):
        op.drop_index(f"ix_exam_names_{column}", table_name="exam_names")
    op.drop_index("ix_exam_names_id", table_name="exam_names")
    op.drop_table("exam_names")
    op.drop_index("ix_exam_categories_name", table_name="exam_categories")
    op.drop_index("ix_exam_categories_id", table_name="exam_categories")
    op.drop_table("exam_categories")
    for column in ("name", "vaccine_for_id"):
        op.drop_index(f"ix_vaccine_types_{column}", table_name="vaccine_types")
    op.drop_index("ix_vaccine_types_id", table_name="vaccine_types")
    op.drop_table("vaccine_types")
    op.drop_index("ix_consultation_types_name", table_name="consultation_types")
    op.drop_index("ix_consultation_types_id", table_name="consultation_types")
    op.drop_table("consultation_types")
