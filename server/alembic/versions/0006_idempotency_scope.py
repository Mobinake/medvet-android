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


def upgrade() -> None:
    with op.batch_alter_table("idempotency_keys") as batch:
        batch.add_column(
            sa.Column("request_hash", sa.String(length=64), nullable=False, server_default=""),
        )
        batch.drop_constraint("uq_idempotency_keys_key_user", type_="unique")
        batch.create_unique_constraint(
            "uq_idempotency_keys_scope",
            ["key", "user_id", "method", "path"],
        )


def downgrade() -> None:
    with op.batch_alter_table("idempotency_keys") as batch:
        batch.drop_constraint("uq_idempotency_keys_scope", type_="unique")
        batch.create_unique_constraint(
            "uq_idempotency_keys_key_user",
            ["key", "user_id"],
        )
        batch.drop_column("request_hash")
