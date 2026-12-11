"""Migración 0011: índices tras la reconstrucción SQLite y downgrade seguro.

La suite normal arma el esquema con `create_all`, así que la migración se
ejercita acá sobre un SQLite temporal (upgrade/downgrade reales) — #13/#15.
"""

import sqlite3
from pathlib import Path

import pytest
from alembic.config import Config

from alembic import command
from app.core.config import get_settings

SERVER_DIR = Path(__file__).resolve().parents[1]
REV_0011 = "0011_invoice_number_scope"
REV_0010 = "0010_inventory"


def _config(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> tuple[Config, Path]:
    db_path = tmp_path / "migracion_0011.db"
    # why: alembic/env.py toma la URL de Settings, que cachea la primera lectura.
    monkeypatch.setenv("DATABASE_URL", f"sqlite:///{db_path}")
    get_settings.cache_clear()
    cfg = Config(str(SERVER_DIR / "alembic.ini"))
    cfg.set_main_option("script_location", str(SERVER_DIR / "alembic"))
    return cfg, db_path


def _indices(db_path: Path) -> set[str]:
    with sqlite3.connect(db_path) as con:
        filas = con.execute(
            "SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'invoices'"
        ).fetchall()
    return {nombre for (nombre,) in filas}


def _version(db_path: Path) -> str | None:
    with sqlite3.connect(db_path) as con:
        fila = con.execute("SELECT version_num FROM alembic_version").fetchone()
    return None if fila is None else fila[0]


def _insertar_facturas_repetidas(db_path: Path) -> None:
    """Dos series emiten el mismo número (válido desde 0011, inválido antes)."""
    with sqlite3.connect(db_path) as con:
        for serie_id, timbrado in ((1, "11111111"), (2, "22222222")):
            con.execute(
                "INSERT INTO invoice_series "
                "(id, timbrado, serie, name, start_number, current_number, "
                "valid_from, valid_until, active, created_at, updated_at) "
                "VALUES (?, ?, '001-001', ?, 1, 2, '2026-01-01', '2026-12-31', 1, "
                "'2026-01-01 00:00:00', '2026-01-01 00:00:00')",
                (serie_id, timbrado, f"Serie {serie_id}"),
            )
        for serie_id in (1, 2):
            con.execute(
                "INSERT INTO invoices "
                "(serie_id, number, date, client_name, client_cedula, client_address, "
                "total_amount, tax_amount, exempt_amount, payment_method, notes, "
                "created_at, updated_at) "
                "VALUES (?, '001-001-0000001', '2026-01-01', 'Ana', '', '', "
                "100, 10, 0, 'cash', '', '2026-01-01 00:00:00', '2026-01-01 00:00:00')",
                (serie_id,),
            )


def test_reconstruccion_sqlite_conserva_ix_invoices_id(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    cfg, db_path = _config(tmp_path, monkeypatch)
    try:
        command.upgrade(cfg, REV_0010)
        command.upgrade(cfg, REV_0011)
        assert "ix_invoices_id" in _indices(db_path)

        command.downgrade(cfg, REV_0010)
        assert "ix_invoices_id" in _indices(db_path)
        assert _version(db_path) == REV_0010
    finally:
        get_settings.cache_clear()


def test_downgrade_aborta_con_numeros_repetidos_sin_tocar_el_esquema(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    cfg, db_path = _config(tmp_path, monkeypatch)
    try:
        command.upgrade(cfg, REV_0011)
        _insertar_facturas_repetidas(db_path)

        with pytest.raises(RuntimeError, match="001-001-0000001"):
            command.downgrade(cfg, REV_0010)

        # Sin reconstrucción parcial: la revisión y las dos facturas siguen ahí.
        assert _version(db_path) == REV_0011
        with sqlite3.connect(db_path) as con:
            total = con.execute("SELECT COUNT(*) FROM invoices").fetchone()[0]
        assert total == 2
        assert "ix_invoices_id" in _indices(db_path)

        # Sin duplicados el downgrade vuelve a funcionar.
        with sqlite3.connect(db_path) as con:
            con.execute("DELETE FROM invoices WHERE serie_id = 2")
        command.downgrade(cfg, REV_0010)
        assert _version(db_path) == REV_0010
        assert "ix_invoices_id" in _indices(db_path)
    finally:
        get_settings.cache_clear()
