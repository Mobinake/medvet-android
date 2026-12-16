"""convergencia de esquema: default de request_hash y unique de email en SQLite

Revision ID: 0013_migration_hardening
Revises: 0012_reminder_delivered_at
Create Date: 2026-12-16 10:00:00
"""

from collections.abc import Sequence

import sqlalchemy as sa

from alembic import op

revision: str = "0013_migration_hardening"
down_revision: str | Sequence[str] | None = "0012_reminder_delivered_at"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def _request_hash_tiene_default() -> bool:
    bind = op.get_bind()
    if bind.dialect.name == "sqlite":
        for fila in bind.execute(sa.text("PRAGMA table_info(idempotency_keys)")).mappings():
            if fila["name"] == "request_hash":
                return fila["dflt_value"] is not None
        return False
    default = bind.execute(
        sa.text(
            "SELECT column_default FROM information_schema.columns "
            "WHERE table_schema = current_schema() "
            "AND table_name = 'idempotency_keys' AND column_name = 'request_hash'"
        )
    ).scalar()
    return default is not None


def _quitar_default_request_hash() -> None:
    if not _request_hash_tiene_default():
        return
    if op.get_bind().dialect.name == "postgresql":
        op.execute("ALTER TABLE idempotency_keys ALTER COLUMN request_hash DROP DEFAULT")
        return
    with op.batch_alter_table("idempotency_keys") as batch:
        batch.alter_column(
            "request_hash",
            existing_type=sa.String(length=64),
            nullable=False,
            server_default=None,
        )


def _restaurar_default_request_hash() -> None:
    if op.get_bind().dialect.name == "postgresql":
        op.execute("ALTER TABLE idempotency_keys ALTER COLUMN request_hash SET DEFAULT ''")
        return
    with op.batch_alter_table("idempotency_keys") as batch:
        batch.alter_column(
            "request_hash",
            existing_type=sa.String(length=64),
            nullable=False,
            server_default="",
        )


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


def _quitar_unique_email() -> None:
    bind = op.get_bind()
    unicos = [
        uc
        for uc in sa.inspect(bind).get_unique_constraints("users")
        if uc["column_names"] == ["email"]
    ]
    if not unicos:
        return
    if bind.dialect.name == "postgresql":
        op.drop_constraint(unicos[0]["name"] or "users_email_key", "users", type_="unique")
        return
    with op.batch_alter_table(
        "users", naming_convention={"uq": "uq_%(table_name)s_%(column_0_name)s"}
    ) as batch:
        batch.drop_constraint("uq_users_email", type_="unique")


def _restaurar_unique_email() -> None:
    bind = op.get_bind()
    if any(
        uc["column_names"] == ["email"]
        for uc in sa.inspect(bind).get_unique_constraints("users")
    ):
        return
    if bind.dialect.name == "postgresql":
        op.create_unique_constraint("users_email_key", "users", ["email"])
        return
    with op.batch_alter_table("users") as batch:
        batch.create_unique_constraint("uq_users_email", ["email"])


def _crear_indice_email_lower() -> None:
    bind = op.get_bind()
    if bind.dialect.name == "postgresql":
        op.execute(
            "CREATE UNIQUE INDEX IF NOT EXISTS ux_users_email_lower "
            "ON users (lower(email)) WHERE email IS NOT NULL"
        )
        return
    op.execute(
        "CREATE UNIQUE INDEX IF NOT EXISTS ux_users_email_lower "
        "ON users (lower(email))"
    )


def upgrade() -> None:
    _quitar_default_request_hash()
    _normalizar_emails()
    _quitar_unique_email()
    _crear_indice_email_lower()


def downgrade() -> None:
    if op.get_bind().dialect.name != "postgresql":
        op.execute("DROP INDEX IF EXISTS ux_users_email_lower")
    _restaurar_unique_email()
    _restaurar_default_request_hash()
