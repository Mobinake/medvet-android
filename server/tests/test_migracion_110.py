"""Migraciones 0003-0006 y 0013: datos legacy, downgrades y convergencia."""

import re
import sqlite3
import uuid
from collections.abc import Generator
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

import pytest
import sqlalchemy as sa
from alembic.config import Config
from sqlalchemy.engine import URL, make_url

from alembic import command
from app.core.config import get_settings
from tests.conftest import POSTGRES_URL

SERVER_DIR = Path(__file__).resolve().parents[1]
REV_0001 = "0001_initial_schema"
REV_0002 = "0002_auth_rbac_users_config"
REV_0003 = "0003_catalogs_clients_animals"
REV_0004 = "0004_appointment_slots"
REV_0005 = "0005_users_token_version"
REV_0006 = "0006_idempotency_scope"
REV_0010 = "0010_inventory"
REV_0011 = "0011_invoice_number_scope"
REV_0012 = "0012_reminder_delivered_at"
REV_0013 = "0013_migration_hardening"
REV_0014 = "0014_clinic_name"
REV_0015 = "0015_partial_payments"
REV_0016 = "0016_clinic_profile_fields"
REV_0017 = "0017_email_smtp"
REV_0018 = "0018_templates_documents"
NOW = datetime(2026, 1, 1, tzinfo=UTC)


@pytest.fixture(params=["sqlite", "postgresql"])
def migracion(
    request: pytest.FixtureRequest,
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> Generator[tuple[Config, URL, Path | None], None, None]:
    dialect = request.param
    admin_engine: sa.Engine | None = None
    nombre_db = f"medvet_mig_{uuid.uuid4().hex[:12]}"
    ruta_sqlite: Path | None = None
    try:
        if dialect == "sqlite":
            ruta_sqlite = tmp_path / "migracion_110.db"
            url = make_url(f"sqlite:///{ruta_sqlite}")
        else:
            if POSTGRES_URL is None:
                pytest.skip("DATABASE_URL de PostgreSQL no definido")
            base = make_url(POSTGRES_URL)
            admin_url = base.set(database="postgres")
            admin_engine = sa.create_engine(admin_url, isolation_level="AUTOCOMMIT")
            with admin_engine.connect() as conexion:
                conexion.execute(sa.text(f'CREATE DATABASE "{nombre_db}"'))
            url = base.set(database=nombre_db)

        monkeypatch.setenv("DATABASE_URL", url.render_as_string(hide_password=False))
        get_settings.cache_clear()
        cfg = Config(str(SERVER_DIR / "alembic.ini"))
        cfg.set_main_option("script_location", str(SERVER_DIR / "alembic"))
        yield cfg, url, ruta_sqlite
    finally:
        get_settings.cache_clear()
        if admin_engine is not None:
            with admin_engine.connect() as conexion:
                conexion.execute(
                    sa.text(
                        "SELECT pg_terminate_backend(pid) FROM pg_stat_activity "
                        "WHERE datname = :db AND pid <> pg_backend_pid()"
                    ),
                    {"db": nombre_db},
                )
                conexion.execute(sa.text(f'DROP DATABASE IF EXISTS "{nombre_db}"'))
            admin_engine.dispose()


def _engine(url: URL) -> sa.Engine:
    return sa.create_engine(url)


def _insertar(engine: sa.Engine, tabla: str, filas: list[dict[str, Any]]) -> None:
    metadata = sa.MetaData()
    reflejada = sa.Table(tabla, metadata, autoload_with=engine)
    with engine.begin() as conexion:
        conexion.execute(reflejada.insert(), filas)


def _scalar(engine: sa.Engine, consulta: str, params: dict[str, Any] | None = None) -> Any:
    with engine.connect() as conexion:
        return conexion.execute(sa.text(consulta), params or {}).scalar()


def _filas(
    engine: sa.Engine, consulta: str, params: dict[str, Any] | None = None
) -> list[sa.Row]:
    with engine.connect() as conexion:
        return list(conexion.execute(sa.text(consulta), params or {}).all())


def _default_request_hash(engine: sa.Engine) -> Any:
    if engine.dialect.name == "sqlite":
        for fila in _filas(engine, "PRAGMA table_info(idempotency_keys)"):
            if fila._mapping["name"] == "request_hash":
                return fila._mapping["dflt_value"]
        raise AssertionError("idempotency_keys.request_hash no existe")
    return _scalar(
        engine,
        "SELECT column_default FROM information_schema.columns "
        "WHERE table_schema = current_schema() "
        "AND table_name = 'idempotency_keys' AND column_name = 'request_hash'",
    )


def _indices(engine: sa.Engine, tabla: str) -> set[str]:
    if engine.dialect.name == "sqlite":
        return {
            fila[0]
            for fila in _filas(
                engine,
                "SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = :tabla",
                {"tabla": tabla},
            )
        }
    return {
        fila[0]
        for fila in _filas(
            engine,
            "SELECT indexname FROM pg_indexes WHERE schemaname = current_schema() "
            "AND tablename = :tabla",
            {"tabla": tabla},
        )
    }


def _tiene_unique_email(engine: sa.Engine) -> bool:
    return any(
        uc["column_names"] == ["email"]
        for uc in sa.inspect(engine).get_unique_constraints("users")
    )


def _version(engine: sa.Engine) -> str | None:
    return _scalar(engine, "SELECT version_num FROM alembic_version")


def _sqlite_agregar_default(db_path: Path, tabla: str, columna: str, default: str) -> None:
    con = sqlite3.connect(db_path)
    con.isolation_level = None
    try:
        con.execute("PRAGMA foreign_keys=OFF")
        ddl = con.execute(
            "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = ?", (tabla,)
        ).fetchone()[0]
        patron = re.compile(rf"(\b{columna}\b\s+VARCHAR\(\d+\))", re.IGNORECASE)
        nuevo_ddl = patron.sub(rf"\1 DEFAULT '{default}'", ddl, count=1)
        assert nuevo_ddl != ddl
        indices = [
            fila[0]
            for fila in con.execute(
                "SELECT sql FROM sqlite_master WHERE type = 'index' "
                "AND tbl_name = ? AND sql IS NOT NULL",
                (tabla,),
            )
        ]
        con.execute(f"ALTER TABLE {tabla} RENAME TO {tabla}_legacy")
        con.execute(nuevo_ddl)
        columnas = ", ".join(
            fila[1] for fila in con.execute(f"PRAGMA table_info({tabla})")
        )
        con.execute(f"INSERT INTO {tabla} ({columnas}) SELECT {columnas} FROM {tabla}_legacy")
        con.execute(f"DROP TABLE {tabla}_legacy")
        for indice in indices:
            con.execute(indice)
    finally:
        con.close()


def _insertar_legacy_0001(engine: sa.Engine) -> None:
    _insertar(
        engine,
        "users",
        [
            {
                "id": 1,
                "username": "legacy.uno",
                "email": "A@b.com",
                "full_name": "Legacy Uno",
                "hashed_password": "hash",
                "role": "admin",
                "is_active": True,
                "created_at": NOW,
                "updated_at": NOW,
            },
            {
                "id": 2,
                "username": "legacy.dos",
                "email": "a@b.com",
                "full_name": "Legacy Dos",
                "hashed_password": "hash",
                "role": "veterinario",
                "is_active": True,
                "created_at": NOW,
                "updated_at": NOW,
            },
            {
                "id": 3,
                "username": "legacy.tres",
                "email": None,
                "full_name": "Legacy Tres",
                "hashed_password": "hash",
                "role": "recepcion",
                "is_active": True,
                "created_at": NOW,
                "updated_at": NOW,
            },
        ],
    )
    _insertar(
        engine,
        "clients",
        [
            {
                "id": 1,
                "name": "Cliente Legacy",
                "cedula": "12345678901234567890",
                "email": None,
                "phone": None,
                "cellphone": None,
                "city": None,
                "country": "PY",
                "note": None,
                "created_at": NOW,
                "updated_at": NOW,
            },
            {
                "id": 2,
                "name": "Cliente Dos",
                "cedula": None,
                "email": None,
                "phone": "021000000",
                "cellphone": None,
                "city": "Asunción",
                "country": "PY",
                "note": "nota",
                "created_at": NOW,
                "updated_at": NOW,
            },
        ],
    )
    _insertar(
        engine,
        "animals",
        [
            {
                "id": 1,
                "owner_id": 1,
                "name": "Firulais",
                "specie": "Canino",
                "breed": "Mestizo",
                "color": "Negro",
                "sex": "M",
                "birthdate": None,
                "microchip": None,
                "is_deceased": False,
                "note": None,
                "created_at": NOW,
                "updated_at": NOW,
            }
        ],
    )
    _insertar(
        engine,
        "appointments",
        [
            {
                "id": 1,
                "animal_id": 1,
                "professional_id": 1,
                "consultation_type_name": "Consulta general",
                "start_at": datetime(2026, 1, 2, 10, tzinfo=UTC),
                "end_at": datetime(2026, 1, 2, 11, tzinfo=UTC),
                "status": "pending",
                "notes": None,
                "created_at": NOW,
                "updated_at": NOW,
            }
        ],
    )


def test_upgrade_desde_0001_con_datos_legacy(migracion: tuple[Config, URL, Path | None]) -> None:
    cfg, url, _ = migracion
    engine = _engine(url)
    try:
        command.upgrade(cfg, REV_0001)
        _insertar_legacy_0001(engine)

        command.upgrade(cfg, "head")

        assert _version(engine) == REV_0018
        cliente = _filas(
            engine,
            "SELECT cedula, phone, cellphone, city, note FROM clients WHERE id = 1",
        )[0]._mapping
        assert cliente["cedula"] == "123456789012345"
        assert cliente["phone"] == ""
        assert cliente["cellphone"] == ""
        assert cliente["city"] == ""
        assert cliente["note"] == ""

        cliente2 = _filas(engine, "SELECT cedula FROM clients WHERE id = 2")[0]
        assert cliente2[0] == ""

        animal = _filas(engine, "SELECT microchip, note FROM animals WHERE id = 1")[0]._mapping
        assert animal["microchip"] == ""
        assert animal["note"] == ""
        assert _scalar(engine, "SELECT notes FROM appointments WHERE id = 1") == ""

        usuarios = _filas(engine, "SELECT id, email FROM users ORDER BY id")
        assert [(fila[0], fila[1]) for fila in usuarios] == [
            (1, "a@b.com"),
            (2, None),
            (3, None),
        ]
        assert "ux_users_email_lower" in _indices(engine, "users")
        assert not _tiene_unique_email(engine)
        assert _default_request_hash(engine) is None
    finally:
        engine.dispose()


def test_downgrade_0006_limpia_claves_compartidas(
    migracion: tuple[Config, URL, Path | None],
) -> None:
    cfg, url, _ = migracion
    engine = _engine(url)
    try:
        command.upgrade(cfg, REV_0006)
        _insertar(
            engine,
            "users",
            [
                {
                    "id": 1,
                    "username": "idem.user",
                    "email": None,
                    "full_name": "Idem User",
                    "hashed_password": "hash",
                    "role": "admin",
                    "is_active": True,
                    "inactive_username": "",
                    "created_at": NOW,
                    "updated_at": NOW,
                }
            ],
        )
        _insertar(
            engine,
            "idempotency_keys",
            [
                {
                    "key": "clave-compartida",
                    "user_id": 1,
                    "method": "POST",
                    "path": "/api/v1/clientes",
                    "request_hash": "hash-a",
                    "status_code": 200,
                    "response_body": "{}",
                    "created_at": NOW,
                    "updated_at": NOW,
                },
                {
                    "key": "clave-compartida",
                    "user_id": 1,
                    "method": "POST",
                    "path": "/api/v1/animales",
                    "request_hash": "hash-b",
                    "status_code": 200,
                    "response_body": "{}",
                    "created_at": NOW,
                    "updated_at": NOW,
                },
            ],
        )

        command.downgrade(cfg, REV_0005)

        assert _version(engine) == REV_0005
        assert (
            _scalar(
                engine,
                "SELECT COUNT(*) FROM idempotency_keys WHERE key = 'clave-compartida'",
            )
            == 1
        )
        assert _scalar(engine, "SELECT path FROM idempotency_keys") == "/api/v1/clientes"
    finally:
        engine.dispose()


def test_downgrade_0003_y_0004_trunca_longitudes_heredadas(
    migracion: tuple[Config, URL, Path | None],
) -> None:
    cfg, url, _ = migracion
    engine = _engine(url)
    try:
        command.upgrade(cfg, REV_0003)
        _insertar(
            engine,
            "clients",
            [
                {
                    "id": 1,
                    "name": "N" * 200,
                    "cedula": "123456789012345",
                    "email": None,
                    "phone": "",
                    "cellphone": "",
                    "zipcode": "",
                    "street": "",
                    "street_complement": "",
                    "number": None,
                    "district": "",
                    "city": "C" * 150,
                    "state": "",
                    "country": "PY",
                    "note": "",
                    "created_at": NOW,
                    "updated_at": NOW,
                }
            ],
        )
        command.upgrade(cfg, REV_0004)

        command.downgrade(cfg, REV_0002)

        assert _version(engine) == REV_0002
        nombre, ciudad = _filas(engine, "SELECT name, city FROM clients WHERE id = 1")[0]
        assert nombre == "N" * 150
        assert ciudad == "C" * 100
    finally:
        engine.dispose()


def test_upgrade_desde_0012_desplegada_converge_head(
    migracion: tuple[Config, URL, Path | None],
) -> None:
    cfg, url, ruta_sqlite = migracion
    engine = _engine(url)
    try:
        command.upgrade(cfg, REV_0012)
        if engine.dialect.name == "postgresql":
            with engine.begin() as conexion:
                conexion.execute(
                    sa.text(
                        "ALTER TABLE idempotency_keys "
                        "ALTER COLUMN request_hash SET DEFAULT ''"
                    )
                )
        else:
            assert ruta_sqlite is not None
            _sqlite_agregar_default(ruta_sqlite, "idempotency_keys", "request_hash", "")
            assert "ux_users_email_lower" not in _indices(engine, "users")
            _insertar(
                engine,
                "users",
                [
                    {
                        "id": 1,
                        "username": "viejo.uno",
                        "email": "A@b.com",
                        "full_name": "Viejo Uno",
                        "hashed_password": "hash",
                        "role": "admin",
                        "is_active": True,
                        "inactive_username": "",
                        "token_version": 0,
                        "created_at": NOW,
                        "updated_at": NOW,
                    },
                    {
                        "id": 2,
                        "username": "viejo.dos",
                        "email": "a@b.com",
                        "full_name": "Viejo Dos",
                        "hashed_password": "hash",
                        "role": "veterinario",
                        "is_active": True,
                        "inactive_username": "",
                        "token_version": 0,
                        "created_at": NOW,
                        "updated_at": NOW,
                    },
                ],
            )

        assert _default_request_hash(engine) is not None

        command.upgrade(cfg, "head")

        assert _version(engine) == REV_0018
        assert _default_request_hash(engine) is None
        assert "ux_users_email_lower" in _indices(engine, "users")
        assert not _tiene_unique_email(engine)
        if engine.dialect.name == "sqlite":
            usuarios = _filas(engine, "SELECT id, email FROM users ORDER BY id")
            assert [(fila[0], fila[1]) for fila in usuarios] == [(1, "a@b.com"), (2, None)]
    finally:
        engine.dispose()


def test_downgrade_0013_a_0012_restaura_esquema_previo(
    migracion: tuple[Config, URL, Path | None],
) -> None:
    cfg, url, _ = migracion
    engine = _engine(url)
    try:
        command.upgrade(cfg, "head")
        command.downgrade(cfg, REV_0012)

        assert _version(engine) == REV_0012
        assert _default_request_hash(engine) is not None
        assert _tiene_unique_email(engine)
        if engine.dialect.name == "sqlite":
            assert "ux_users_email_lower" not in _indices(engine, "users")
        else:
            assert "ux_users_email_lower" in _indices(engine, "users")

        command.upgrade(cfg, "head")
        assert _version(engine) == REV_0018
        assert _default_request_hash(engine) is None
        assert not _tiene_unique_email(engine)
        assert "ux_users_email_lower" in _indices(engine, "users")
    finally:
        engine.dispose()


def test_0014_agrega_perfil_clinico_y_downgrade_lo_quita(
    migracion: tuple[Config, URL, Path | None],
) -> None:
    cfg, url, _ = migracion
    engine = _engine(url)
    columnas_nuevas = {
        "commercial_name",
        "legal_name",
        "tax_id",
        "address",
        "phone",
        "whatsapp",
        "contact_email",
        "bank_name",
        "bank_account_name",
        "bank_account_number",
        "bank_iban",
        "bank_alias",
    }
    try:
        command.upgrade(cfg, REV_0013)
        command.upgrade(cfg, "head")

        assert _version(engine) == REV_0018
        fila = _filas(
            engine,
            "SELECT commercial_name, legal_name, tax_id, address, phone, whatsapp, "
            "contact_email, bank_name, bank_account_name, bank_account_number, "
            "bank_iban, bank_alias FROM clinic_config WHERE id = 1",
        )[0]
        assert list(fila) == [""] * len(columnas_nuevas)

        command.downgrade(cfg, REV_0013)

        assert _version(engine) == REV_0013
        columnas = {c["name"] for c in sa.inspect(engine).get_columns("clinic_config")}
        assert columnas.isdisjoint(columnas_nuevas)
    finally:
        engine.dispose()


def test_0017_email_smtp_agrega_columnas_y_tabla_email_logs(
    migracion: tuple[Config, URL, Path | None],
) -> None:
    cfg, url, _ = migracion
    engine = _engine(url)
    try:
        command.upgrade(cfg, "head")

        assert _version(engine) == REV_0018
        assert (
            _scalar(engine, "SELECT smtp_encryption FROM clinic_config WHERE id = 1") == "none"
        )
        nombres = {
            columna["name"] for columna in sa.inspect(engine).get_columns("clinic_config")
        }
        assert {
            "smtp_host",
            "smtp_port",
            "smtp_encryption",
            "smtp_user",
            "smtp_password_encrypted",
            "smtp_from_email",
            "smtp_reply_to_email",
        } <= nombres
        assert sa.inspect(engine).has_table("email_logs")

        command.downgrade(cfg, REV_0016)

        assert _version(engine) == REV_0016
        assert not sa.inspect(engine).has_table("email_logs")
        restantes = {
            columna["name"] for columna in sa.inspect(engine).get_columns("clinic_config")
        }
        assert "smtp_host" not in restantes
    finally:
        engine.dispose()


def test_0011_sqlite_reconstruye_con_fk_activas_y_filas_hijas(
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    db_path = tmp_path / "migracion_0011_fk.db"
    monkeypatch.setenv("DATABASE_URL", f"sqlite:///{db_path}")
    get_settings.cache_clear()
    cfg = Config(str(SERVER_DIR / "alembic.ini"))
    cfg.set_main_option("script_location", str(SERVER_DIR / "alembic"))

    original = sa.engine_from_config

    def engine_con_fk_activas(configuracion: dict[str, Any], **kwargs: Any) -> sa.Engine:
        engine = original(configuracion, **kwargs)
        if engine.dialect.name == "sqlite":

            @sa.event.listens_for(engine, "connect")
            def _fk_on(dbapi_connection: Any, _registro: Any) -> None:
                cursor = dbapi_connection.cursor()
                cursor.execute("PRAGMA foreign_keys=ON")
                cursor.close()

        return engine

    monkeypatch.setattr(sa, "engine_from_config", engine_con_fk_activas)
    engine = _engine(make_url(f"sqlite:///{db_path}"))
    try:
        command.upgrade(cfg, REV_0010)
        _insertar(
            engine,
            "invoice_series",
            [
                {
                    "id": 1,
                    "timbrado": "11111111",
                    "serie": "001-001",
                    "name": "Serie 1",
                    "start_number": 1,
                    "current_number": 2,
                    "valid_from": datetime(2026, 1, 1).date(),
                    "valid_until": datetime(2026, 12, 31).date(),
                    "active": True,
                    "created_by_id": None,
                    "created_at": NOW,
                    "updated_at": NOW,
                }
            ],
        )
        _insertar(
            engine,
            "invoices",
            [
                {
                    "id": 1,
                    "serie_id": 1,
                    "number": "001-001-0000001",
                    "date": datetime(2026, 1, 1).date(),
                    "client_id": None,
                    "client_name": "Ana",
                    "client_cedula": "",
                    "client_address": "",
                    "total_amount": 100,
                    "tax_amount": 10,
                    "exempt_amount": 0,
                    "payment_method": "cash",
                    "notes": "",
                    "created_at": NOW,
                    "updated_at": NOW,
                }
            ],
        )
        _insertar(
            engine,
            "invoice_lines",
            [
                {
                    "id": 1,
                    "invoice_id": 1,
                    "description": "Servicio",
                    "quantity": 1,
                    "unit_price": 100,
                    "total_price": 100,
                    "created_at": NOW,
                    "updated_at": NOW,
                }
            ],
        )
        _insertar(
            engine,
            "payment_registers",
            [
                {
                    "id": 1,
                    "installment": 1,
                    "discount_or_increase": None,
                    "total": 100,
                    "installment_value": 100,
                    "note": "",
                    "invoice_id": 1,
                    "created_at": NOW,
                    "updated_at": NOW,
                }
            ],
        )

        command.upgrade(cfg, REV_0011)
        assert _version(engine) == REV_0011
        assert _scalar(engine, "SELECT COUNT(*) FROM invoice_lines WHERE invoice_id = 1") == 1
        assert (
            _scalar(
                engine, "SELECT COUNT(*) FROM payment_registers WHERE invoice_id = 1"
            )
            == 1
        )
        assert _filas(engine, "PRAGMA foreign_key_check") == []

        command.downgrade(cfg, REV_0010)
        assert _version(engine) == REV_0010
        assert _filas(engine, "PRAGMA foreign_key_check") == []
    finally:
        engine.dispose()
        get_settings.cache_clear()