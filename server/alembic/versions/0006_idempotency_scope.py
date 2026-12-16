"""idempotencia: alcance por método y ruta + huella del cuerpo

Revision ID: 0006_idempotency_scope
Revises: 0005_users_token_version
Create Date: 2026-12-09 20:35:00
"""

from collections.abc import Sequence

import sqlalchemy as sa

from alembic import op

revision: str = "0006_idempotency_scope"
down_revision: str | Sequence[str] | None = "0005_users_token_version"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def _limpiar_claves_compartidas() -> None:
    bind = op.get_bind()
    filas = (
        bind.execute(
            sa.text("SELECT id, key, user_id FROM idempotency_keys ORDER BY key, user_id, id")
        )
        .mappings()
        .all()
    )
    vistos: set[tuple[str, int]] = set()
    sobrantes: list[int] = []
    for fila in filas:
        clave = (fila["key"], fila["user_id"])
        if clave in vistos:
            sobrantes.append(fila["id"])
        else:
            vistos.add(clave)
    for fila_id in sobrantes:
        bind.execute(
            sa.text("DELETE FROM idempotency_keys WHERE id = :id"),
            {"id": fila_id},
        )


def upgrade() -> None:
    with op.batch_alter_table("idempotency_keys") as batch:
        batch.add_column(sa.Column("request_hash", sa.String(length=64), nullable=True))
        batch.drop_constraint("uq_idempotency_keys_key_user", type_="unique")
        batch.create_unique_constraint(
            "uq_idempotency_keys_scope",
            ["key", "user_id", "method", "path"],
        )

    op.execute("UPDATE idempotency_keys SET request_hash = '' WHERE request_hash IS NULL")

    with op.batch_alter_table("idempotency_keys") as batch:
        batch.alter_column(
            "request_hash",
            existing_type=sa.String(length=64),
            nullable=False,
        )


def downgrade() -> None:
    _limpiar_claves_compartidas()
    with op.batch_alter_table("idempotency_keys") as batch:
        batch.drop_constraint("uq_idempotency_keys_scope", type_="unique")
        batch.create_unique_constraint(
            "uq_idempotency_keys_key_user",
            ["key", "user_id"],
        )
        batch.drop_column("request_hash")
