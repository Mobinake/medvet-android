"""catalogos, contactos de cliente, animales con FKs e idempotencia

Revision ID: 0003_catalogs_clients_animals
Revises: 0002_auth_rbac_users_config
Create Date: 2026-12-09 17:30:00
"""

from collections.abc import Sequence
from datetime import UTC, datetime

import sqlalchemy as sa

from alembic import op

revision: str = "0003_catalogs_clients_animals"
down_revision: str | Sequence[str] | None = "0002_auth_rbac_users_config"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.create_table(
        "species",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("name", sa.String(length=100), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("name"),
    )
    op.create_index("ix_species_id", "species", ["id"], unique=False)
    op.create_index("ix_species_name", "species", ["name"], unique=False)

    op.create_table(
        "breeds",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("name", sa.String(length=100), nullable=False),
        sa.Column("specie_id", sa.Integer(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.ForeignKeyConstraint(["specie_id"], ["species.id"], ondelete="CASCADE"),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("specie_id", "name", name="uq_breeds_specie_name"),
    )
    op.create_index("ix_breeds_id", "breeds", ["id"], unique=False)
    op.create_index("ix_breeds_name", "breeds", ["name"], unique=False)
    op.create_index("ix_breeds_specie_id", "breeds", ["specie_id"], unique=False)

    op.create_table(
        "colors",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("name", sa.String(length=100), nullable=False),
        sa.Column("specie_id", sa.Integer(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.ForeignKeyConstraint(["specie_id"], ["species.id"], ondelete="CASCADE"),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("specie_id", "name", name="uq_colors_specie_name"),
    )
    op.create_index("ix_colors_id", "colors", ["id"], unique=False)
    op.create_index("ix_colors_name", "colors", ["name"], unique=False)
    op.create_index("ix_colors_specie_id", "colors", ["specie_id"], unique=False)

    op.create_table(
        "client_contacts",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("client_id", sa.Integer(), nullable=False),
        sa.Column("name", sa.String(length=255), nullable=False),
        sa.Column("phone", sa.String(length=40), nullable=False),
        sa.Column("cellphone", sa.String(length=40), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.ForeignKeyConstraint(["client_id"], ["clients.id"], ondelete="CASCADE"),
        sa.PrimaryKeyConstraint("id"),
    )
    op.create_index("ix_client_contacts_id", "client_contacts", ["id"], unique=False)
    op.create_index("ix_client_contacts_client_id", "client_contacts", ["client_id"], unique=False)

    op.create_table(
        "idempotency_keys",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("key", sa.String(length=64), nullable=False),
        sa.Column("user_id", sa.Integer(), nullable=False),
        sa.Column("method", sa.String(length=8), nullable=False),
        sa.Column("path", sa.String(length=255), nullable=False),
        sa.Column("status_code", sa.Integer(), nullable=False),
        sa.Column("response_body", sa.Text(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.ForeignKeyConstraint(["user_id"], ["users.id"], ondelete="CASCADE"),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("key", "user_id", name="uq_idempotency_keys_key_user"),
    )
    op.create_index("ix_idempotency_keys_id", "idempotency_keys", ["id"], unique=False)
    op.create_index("ix_idempotency_keys_key", "idempotency_keys", ["key"], unique=False)
    op.create_index("ix_idempotency_keys_user_id", "idempotency_keys", ["user_id"], unique=False)

    _backfill_textos_nulos()
    _preparar_cedulas()

    with op.batch_alter_table("clients") as batch:
        batch.alter_column(
            "name", existing_type=sa.String(length=150), type_=sa.String(length=255), nullable=False
        )
        batch.alter_column(
            "cedula",
            existing_type=sa.String(length=40),
            type_=sa.String(length=15),
            nullable=False,
            server_default="",
        )
        batch.alter_column(
            "phone",
            existing_type=sa.String(length=40),
            nullable=False,
            server_default="",
        )
        batch.alter_column(
            "cellphone",
            existing_type=sa.String(length=40),
            nullable=False,
            server_default="",
        )
        batch.alter_column(
            "city",
            existing_type=sa.String(length=100),
            type_=sa.String(length=255),
            nullable=False,
            server_default="",
        )
        batch.alter_column(
            "note",
            existing_type=sa.Text(),
            nullable=False,
            server_default="",
        )
        batch.add_column(
            sa.Column("zipcode", sa.String(length=9), nullable=False, server_default="")
        )
        batch.add_column(
            sa.Column("street", sa.String(length=255), nullable=False, server_default="")
        )
        batch.add_column(
            sa.Column(
                "street_complement",
                sa.String(length=255),
                nullable=False,
                server_default="",
            )
        )
        batch.add_column(sa.Column("number", sa.Integer(), nullable=True))
        batch.add_column(
            sa.Column("district", sa.String(length=255), nullable=False, server_default="")
        )
        batch.add_column(
            sa.Column("state", sa.String(length=255), nullable=False, server_default="")
        )

    op.create_index(
        "ux_clients_cedula",
        "clients",
        ["cedula"],
        unique=True,
        sqlite_where=sa.text("cedula <> ''"),
        postgresql_where=sa.text("cedula <> ''"),
    )

    with op.batch_alter_table("animals") as batch:
        batch.add_column(sa.Column("specie_id", sa.Integer(), nullable=True))
        batch.add_column(sa.Column("breed_id", sa.Integer(), nullable=True))
        batch.add_column(sa.Column("color_id", sa.Integer(), nullable=True))
        batch.add_column(sa.Column("fur", sa.String(length=5), nullable=True))
        batch.add_column(
            sa.Column("spay_neuter", sa.Boolean(), nullable=False, server_default=sa.false())
        )
        batch.add_column(sa.Column("spay_neuter_date", sa.Date(), nullable=True))
        batch.alter_column(
            "microchip",
            existing_type=sa.String(length=64),
            nullable=False,
            server_default="",
        )
        batch.alter_column(
            "note",
            existing_type=sa.Text(),
            nullable=False,
            server_default="",
        )

    _backfill_animal_catalogs()

    with op.batch_alter_table("animals") as batch:
        batch.alter_column("specie_id", existing_type=sa.Integer(), nullable=False)
        batch.alter_column("breed_id", existing_type=sa.Integer(), nullable=False)
        batch.drop_column("specie")
        batch.drop_column("breed")
        batch.drop_column("color")
        batch.create_foreign_key(
            "fk_animals_specie_id", "species", ["specie_id"], ["id"], ondelete="RESTRICT"
        )
        batch.create_foreign_key(
            "fk_animals_breed_id", "breeds", ["breed_id"], ["id"], ondelete="RESTRICT"
        )
        batch.create_foreign_key(
            "fk_animals_color_id", "colors", ["color_id"], ["id"], ondelete="SET NULL"
        )
        batch.create_index("ix_animals_specie_id", ["specie_id"], unique=False)
        batch.create_index("ix_animals_breed_id", ["breed_id"], unique=False)
        batch.create_index("ix_animals_color_id", ["color_id"], unique=False)

    op.create_index(
        "ux_animals_microchip",
        "animals",
        ["microchip"],
        unique=True,
        sqlite_where=sa.text("microchip <> ''"),
        postgresql_where=sa.text("microchip <> ''"),
    )


def _backfill_textos_nulos() -> None:
    for columna in ("cedula", "phone", "cellphone", "city", "note"):
        op.execute(f"UPDATE clients SET {columna} = '' WHERE {columna} IS NULL")
    for tabla, columnas in (
        ("animals", ("microchip", "note")),
        ("appointments", ("notes",)),
    ):
        for columna in columnas:
            op.execute(f"UPDATE {tabla} SET {columna} = '' WHERE {columna} IS NULL")


def _preparar_cedulas() -> None:
    bind = op.get_bind()
    recortes = (
        bind.execute(
            sa.text(
                "SELECT substr(cedula, 1, 15) AS recorte FROM clients "
                "WHERE cedula IS NOT NULL AND cedula <> '' "
                "GROUP BY substr(cedula, 1, 15) "
                "HAVING COUNT(*) > 1 AND MAX(length(cedula)) > 15 ORDER BY recorte"
            )
        )
        .scalars()
        .all()
    )
    if recortes:
        detalle = ", ".join(f"'{recorte}'" for recorte in recortes)
        raise RuntimeError(
            "No se puede acortar clients.cedula a 15 caracteres: las cédulas "
            f"legacy colisionan al truncarse ({detalle}). Hay que resolverlas a mano."
        )
    op.execute(
        "UPDATE clients SET cedula = substr(cedula, 1, 15) "
        "WHERE cedula IS NOT NULL AND length(cedula) > 15"
    )


def _backfill_animal_catalogs() -> None:
    """Resuelve specie/breed/color textuales a IDs antes de aplicar NOT NULL."""
    bind = op.get_bind()
    animals = bind.execute(
        sa.text("SELECT id, specie, breed, color FROM animals"),
    ).mappings().all()
    if not animals:
        return

    species: dict[str, int] = {}
    for row in bind.execute(sa.text("SELECT id, name FROM species")).mappings():
        species[row["name"].strip().lower()] = row["id"]
    breeds: dict[tuple[int, str], int] = {}
    for row in bind.execute(sa.text("SELECT id, specie_id, name FROM breeds")).mappings():
        breeds[(row["specie_id"], row["name"].strip().lower())] = row["id"]
    colors: dict[tuple[int, str], int] = {}
    for row in bind.execute(sa.text("SELECT id, specie_id, name FROM colors")).mappings():
        colors[(row["specie_id"], row["name"].strip().lower())] = row["id"]

    now = datetime.now(UTC).replace(tzinfo=None)

    def _specie_id(raw: str | None) -> int:
        name = (raw or "").strip() or "Sin clasificar"
        key = name.lower()
        if key not in species:
            bind.execute(
                sa.text(
                    "INSERT INTO species (name, created_at, updated_at) "
                    "VALUES (:name, :now, :now)",
                ),
                {"name": name, "now": now},
            )
            species[key] = bind.execute(
                sa.text("SELECT id FROM species WHERE lower(name) = :key"),
                {"key": key},
            ).scalar_one()
        return species[key]

    def _catalog_id(
        table: str,
        cache: dict[tuple[int, str], int],
        specie_id: int,
        raw: str | None,
        default: str,
    ) -> int:
        name = (raw or "").strip() or default
        key = (specie_id, name.lower())
        if key not in cache:
            bind.execute(
                sa.text(
                    f"INSERT INTO {table} (name, specie_id, created_at, updated_at) "
                    "VALUES (:name, :specie_id, :now, :now)",
                ),
                {"name": name, "specie_id": specie_id, "now": now},
            )
            cache[key] = bind.execute(
                sa.text(
                    f"SELECT id FROM {table} WHERE specie_id = :specie_id "
                    "AND lower(name) = :name",
                ),
                {"specie_id": specie_id, "name": key[1]},
            ).scalar_one()
        return cache[key]

    for row in animals:
        specie_id = _specie_id(row["specie"])
        breed_id = _catalog_id("breeds", breeds, specie_id, row["breed"], "Mestizo")
        color_id: int | None = None
        if (row["color"] or "").strip():
            color_id = _catalog_id("colors", colors, specie_id, row["color"], "Sin definir")
        bind.execute(
            sa.text(
                "UPDATE animals SET specie_id = :specie_id, breed_id = :breed_id, "
                "color_id = :color_id WHERE id = :id",
            ),
            {
                "specie_id": specie_id,
                "breed_id": breed_id,
                "color_id": color_id,
                "id": row["id"],
            },
        )


def downgrade() -> None:
    op.drop_index("ux_animals_microchip", table_name="animals")

    with op.batch_alter_table("animals") as batch:
        batch.drop_index("ix_animals_color_id")
        batch.drop_index("ix_animals_breed_id")
        batch.drop_index("ix_animals_specie_id")
        batch.drop_constraint("fk_animals_color_id", type_="foreignkey")
        batch.drop_constraint("fk_animals_breed_id", type_="foreignkey")
        batch.drop_constraint("fk_animals_specie_id", type_="foreignkey")
        batch.drop_column("spay_neuter_date")
        batch.drop_column("spay_neuter")
        batch.drop_column("fur")
        batch.drop_column("color_id")
        batch.drop_column("breed_id")
        batch.drop_column("specie_id")
        batch.add_column(
            sa.Column("specie", sa.String(length=80), nullable=False, server_default="")
        )
        batch.add_column(sa.Column("breed", sa.String(length=80), nullable=True))
        batch.add_column(sa.Column("color", sa.String(length=80), nullable=True))
        batch.alter_column("microchip", existing_type=sa.String(length=64), nullable=True)
        batch.alter_column("note", existing_type=sa.Text(), nullable=True)

    op.drop_index("ux_clients_cedula", table_name="clients")

    op.execute(
        "UPDATE clients SET name = substr(name, 1, 150) "
        "WHERE name IS NOT NULL AND length(name) > 150"
    )
    op.execute(
        "UPDATE clients SET city = substr(city, 1, 100) "
        "WHERE city IS NOT NULL AND length(city) > 100"
    )

    with op.batch_alter_table("clients") as batch:
        batch.drop_column("state")
        batch.drop_column("district")
        batch.drop_column("number")
        batch.drop_column("street_complement")
        batch.drop_column("street")
        batch.drop_column("zipcode")
        batch.alter_column("note", existing_type=sa.Text(), nullable=True)
        batch.alter_column(
            "city", existing_type=sa.String(length=255), type_=sa.String(length=100), nullable=True
        )
        batch.alter_column("cellphone", existing_type=sa.String(length=40), nullable=True)
        batch.alter_column("phone", existing_type=sa.String(length=40), nullable=True)
        batch.alter_column(
            "cedula", existing_type=sa.String(length=15), type_=sa.String(length=40), nullable=True
        )
        batch.alter_column(
            "name", existing_type=sa.String(length=255), type_=sa.String(length=150), nullable=False
        )

    op.drop_index("ix_idempotency_keys_user_id", table_name="idempotency_keys")
    op.drop_index("ix_idempotency_keys_key", table_name="idempotency_keys")
    op.drop_index("ix_idempotency_keys_id", table_name="idempotency_keys")
    op.drop_table("idempotency_keys")

    op.drop_index("ix_client_contacts_client_id", table_name="client_contacts")
    op.drop_index("ix_client_contacts_id", table_name="client_contacts")
    op.drop_table("client_contacts")

    op.drop_index("ix_colors_specie_id", table_name="colors")
    op.drop_index("ix_colors_name", table_name="colors")
    op.drop_index("ix_colors_id", table_name="colors")
    op.drop_table("colors")

    op.drop_index("ix_breeds_specie_id", table_name="breeds")
    op.drop_index("ix_breeds_name", table_name="breeds")
    op.drop_index("ix_breeds_id", table_name="breeds")
    op.drop_table("breeds")

    op.drop_index("ix_species_name", table_name="species")
    op.drop_index("ix_species_id", table_name="species")
    op.drop_table("species")