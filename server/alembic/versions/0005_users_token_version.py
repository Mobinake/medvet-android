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


def upgrade() -> None:
    with op.batch_alter_table("users") as batch:
        batch.add_column(
            sa.Column("token_version", sa.Integer(), nullable=False, server_default="0"),
        )

    if op.get_bind().dialect.name != "postgresql":
        return

    op.execute("UPDATE users SET email = lower(trim(email)) WHERE email IS NOT NULL")
    op.create_index(
        "ux_users_email_lower",
        "users",
        [sa.text("lower(email)")],
        unique=True,
        postgresql_where=sa.text("email IS NOT NULL"),
    )


def downgrade() -> None:
    if op.get_bind().dialect.name == "postgresql":
        op.drop_index("ux_users_email_lower", table_name="users")
    with op.batch_alter_table("users") as batch:
        batch.drop_column("token_version")
