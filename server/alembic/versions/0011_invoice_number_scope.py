"""numero de factura unico por serie (no global)

Revision ID: 0011_invoice_number_scope
Revises: 0010_inventory
Create Date: 2026-12-11 16:20:00

why: dos series pueden compartir el prefijo `serie` (renovación de timbrado) y
ambas emiten `001-001-0000001`; el número es único dentro de la serie — #13.
"""

from collections.abc import Sequence

import sqlalchemy as sa

from alembic import op

revision: str = "0011_invoice_number_scope"
down_revision: str | Sequence[str] | None = "0010_inventory"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

COLUMNAS = (
    "id",
    "serie_id",
    "number",
    "date",
    "client_id",
    "client_name",
    "client_cedula",
    "client_address",
    "total_amount",
    "tax_amount",
    "exempt_amount",
    "payment_method",
    "notes",
    "created_at",
    "updated_at",
)

INDICES = ("id", "serie_id", "date", "client_id")


def _columnas() -> list[sa.Column]:
    """Columnas frescas: un objeto Column no puede pertenecer a dos tablas."""
    return [
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("serie_id", sa.Integer(), nullable=False),
        sa.Column("number", sa.String(length=50), nullable=False),
        sa.Column("date", sa.Date(), nullable=False),
        sa.Column("client_id", sa.Integer(), nullable=True),
        sa.Column("client_name", sa.String(length=255), nullable=False),
        sa.Column("client_cedula", sa.String(length=15), nullable=False),
        sa.Column("client_address", sa.String(length=255), nullable=False),
        sa.Column("total_amount", sa.Numeric(precision=12, scale=2), nullable=False),
        sa.Column("tax_amount", sa.Numeric(precision=12, scale=2), nullable=False),
        sa.Column("exempt_amount", sa.Numeric(precision=12, scale=2), nullable=False),
        sa.Column("payment_method", sa.String(length=20), nullable=False),
        sa.Column("notes", sa.Text(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
    ]


def _reconstruir(nombre: str, unica: sa.UniqueConstraint) -> None:
    """Recrea `invoices` copiando las filas y deja `nombre` como tabla temporal."""
    op.create_table(
        nombre,
        *_columnas(),
        sa.ForeignKeyConstraint(["serie_id"], ["invoice_series.id"], ondelete="RESTRICT"),
        sa.ForeignKeyConstraint(["client_id"], ["clients.id"], ondelete="RESTRICT"),
        sa.PrimaryKeyConstraint("id"),
        unica,
    )
    columnas = ", ".join(COLUMNAS)
    op.execute(f"INSERT INTO {nombre} ({columnas}) SELECT {columnas} FROM invoices")
    op.drop_table("invoices")
    op.rename_table(nombre, "invoices")
    for columna in INDICES:
        op.create_index(f"ix_invoices_{columna}", "invoices", [columna])


def _numeros_repetidos() -> list[tuple[str, list[int]]]:
    """Números emitidos en más de una serie, con los ids que colisionan.

    El UNIQUE por serie de 0011 permite que dos series compartan número; el
    global que restaura el downgrade no. Se consulta antes de tocar el esquema,
    en SQLite y en PostgreSQL — #13.
    """
    bind = op.get_bind()
    numeros = (
        bind.execute(
            sa.text(
                "SELECT number FROM invoices GROUP BY number "
                "HAVING COUNT(*) > 1 ORDER BY number"
            )
        )
        .scalars()
        .all()
    )
    colisiones: list[tuple[str, list[int]]] = []
    for numero in numeros:
        ids = (
            bind.execute(
                sa.text("SELECT id FROM invoices WHERE number = :numero ORDER BY id"),
                {"numero": numero},
            )
            .scalars()
            .all()
        )
        colisiones.append((numero, list(ids)))
    return colisiones


def _abortar_si_hay_duplicados() -> None:
    """Frena el downgrade si números de distintas series chocan en el UNIQUE global."""
    colisiones = _numeros_repetidos()
    if not colisiones:
        return
    detalle = "; ".join(
        f"{numero} (facturas {', '.join(str(fila_id) for fila_id in ids)})"
        for numero, ids in colisiones
    )
    raise RuntimeError(
        "No se puede volver al número de factura único global: hay números "
        f"repetidos entre series: {detalle}. La revisión 0011 los permite a "
        "propósito (unicidad por serie); para bajar de revisión hay que resolver "
        "esas facturas a mano (forward-fix). La migración no borra ni renumera "
        "facturas emitidas."
    )


def upgrade() -> None:
    if op.get_bind().dialect.name == "postgresql":
        op.drop_constraint("invoices_number_key", "invoices", type_="unique")
        op.create_unique_constraint(
            "uq_invoices_serie_number", "invoices", ["serie_id", "number"]
        )
        return

    # SQLite no permite quitar un UNIQUE sin reconstruir la tabla; el FK de
    # invoice_lines apunta a invoices.id, que se conserva al copiar las filas.
    op.execute("PRAGMA foreign_keys=OFF")
    _reconstruir(
        "invoices_nuevo",
        sa.UniqueConstraint("serie_id", "number", name="uq_invoices_serie_number"),
    )
    op.execute("PRAGMA foreign_keys=ON")


def downgrade() -> None:
    # why: el chequeo va antes de cualquier cambio de esquema (incluido el
    # PRAGMA de SQLite): si hay colisiones la migración aborta sin dejar la
    # tabla a medio reconstruir — #13.
    _abortar_si_hay_duplicados()

    if op.get_bind().dialect.name == "postgresql":
        op.drop_constraint("uq_invoices_serie_number", "invoices", type_="unique")
        op.create_unique_constraint("invoices_number_key", "invoices", ["number"])
        return

    op.execute("PRAGMA foreign_keys=OFF")
    _reconstruir("invoices_viejo", sa.UniqueConstraint("number"))
    op.execute("PRAGMA foreign_keys=ON")
