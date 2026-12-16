"""users: token_version para revocar access tokens y email único case-insensitive

Revision ID: 0005_users_token_version
Revises: 0004_appointment_slots
Create Date: 2026-12-09 20:10:00
"""

from collections.abc import Sequence

import sqlalchemy as sa

from alembic import op

revision: str = "0005_users_token_version"
down_revision: str | Sequence[str] | None = "0004_appointment_slots"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def _quitar_unique_email() -> None:
    bind = op.get_bind()
    inspector = sa.inspect(bind)
    unicos = [
        uc
        for uc in inspector.get_unique_constraints("users")
        if uc["column_names"] == ["email"]
    ]
    if not unicos:
        return
    if bind.dialect.name == "postgresql":
        nombre = unicos[0]["name"] or "users_email_key"
        op.drop_constraint(nombre, "users", type_="unique")
        return
    with op.batch_alter_table(
        "users", naming_convention={"uq": "uq_%(table_name)s_%(column_0_name)s"}
    ) as batch:
        batch.drop_constraint("uq_users_email", type_="unique")


def _restaurar_unique_email() -> None:
    bind = op.get_bind()
    inspector = sa.inspect(bind)
    if any(uc["column_names"] == ["email"] for uc in inspector.get_unique_constraints("users")):
        return
    if bind.dialect.name == "postgresql":
        op.create_unique_constraint("users_email_key", "users", ["email"])
        return
    with op.batch_alter_table("users") as batch:
        batch.create_unique_constraint("uq_users_email", ["email"])


def _normalizar_emails() -> None:
    bind = op.get_bind()
    filas = (
        bind.execute(
            sa.text("SELECT id, email FROM users WHERE email IS NOT NULL ORDER BY id")
        )
        .mappings()
        .all()
    )
    vistos: set[str] = set()
    duplicados: list[int] = []
    normalizados: list[tuple[int, str]] = []
    for fila in filas:
        normalizado = fila["email"].strip().lower()
        if normalizado in vistos:
            duplicados.append(fila["id"])
        else:
            vistos.add(normalizado)
            if normalizado != fila["email"]:
                normalizados.append((fila["id"], normalizado))

    for fila_id in duplicados:
        bind.execute(
            sa.text("UPDATE users SET email = NULL WHERE id = :id"),
            {"id": fila_id},
        )
    for fila_id, normalizado in normalizados:
        bind.execute(
            sa.text("UPDATE users SET email = :email WHERE id = :id"),
            {"email": normalizado, "id": fila_id},
        )


def upgrade() -> None:
    with op.batch_alter_table("users") as batch:
        batch.add_column(
            sa.Column("token_version", sa.Integer(), nullable=False, server_default="0"),
        )

    bind = op.get_bind()
    if bind.dialect.name == "postgresql":
        _quitar_unique_email()
    _normalizar_emails()

    if bind.dialect.name != "postgresql":
        return

    op.create_index(
        "ux_users_email_lower",
        "users",
        [sa.text("lower(email)")],
        unique=True,
        postgresql_where=sa.text("email IS NOT NULL"),
    )


def downgrade() -> None:
    bind = op.get_bind()
    if bind.dialect.name == "postgresql":
        op.drop_index("ux_users_email_lower", table_name="users")
        _restaurar_unique_email()
    with op.batch_alter_table("users") as batch:
        batch.drop_column("token_version")
