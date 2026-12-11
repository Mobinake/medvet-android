"""Migración 0011: índice ix_invoices_id tras la reconstrucción SQLite (#13).

La suite normal arma el esquema con `create_all`, así que la migración se
ejercita acá sobre un SQLite temporal con upgrade/downgrade reales.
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
    finally:
        get_settings.cache_clear()
