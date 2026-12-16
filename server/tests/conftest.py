import os
import secrets
from collections.abc import Callable, Generator

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine, text
from sqlalchemy.orm import Session, sessionmaker
from sqlalchemy.pool import StaticPool

from app.core.database import Base, enable_sqlite_foreign_keys, get_db
from app.core.security import hash_password
from app.main import create_app
from app.models.user import User, UserRole

_POSTGRES_PREFIXES = ("postgres://", "postgresql://", "postgresql+psycopg://")


def _postgres_url() -> str | None:
    """URL normalizada cuando DATABASE_URL apunta a PostgreSQL; None en otro caso.

    Se lee una sola vez al importar el conftest para que tests que cambian
    DATABASE_URL con monkeypatch (p. ej. la migración SQLite) no alteren la
    suite principal.
    """
    raw = os.environ.get("DATABASE_URL", "").strip()
    if not raw.startswith(_POSTGRES_PREFIXES):
        return None
    if raw.startswith("postgres://"):
        return "postgresql+psycopg://" + raw.removeprefix("postgres://")
    if raw.startswith("postgresql://"):
        return "postgresql+psycopg://" + raw.removeprefix("postgresql://")
    return raw


POSTGRES_URL = _postgres_url()


@pytest.fixture(scope="session")
def pg_engine():
    """Engine PostgreSQL compartido; el esquema se arma una vez por sesión."""
    if POSTGRES_URL is None:
        yield None
        return
    engine = create_engine(POSTGRES_URL, pool_pre_ping=True)
    # why: en CI el schema ya lo creó `alembic upgrade head`; create_all sólo
    # completa una base local vacía. El TRUNCATE deja la base limpia entre
    # corridas sin tirar el esquema migrado — #103
    Base.metadata.create_all(bind=engine)
    tables = ", ".join(f'"{table.name}"' for table in Base.metadata.sorted_tables)
    with engine.begin() as connection:
        connection.execute(text(f"TRUNCATE TABLE {tables} RESTART IDENTITY CASCADE"))
    try:
        yield engine
    finally:
        with engine.begin() as connection:
            connection.execute(text(f"TRUNCATE TABLE {tables} RESTART IDENTITY CASCADE"))
        engine.dispose()


@pytest.fixture()
def db_session(pg_engine) -> Generator[Session, None, None]:
    if pg_engine is not None:
        connection = pg_engine.connect()
        transaction = connection.begin()
        # why: cada test corre dentro de una transacción externa con savepoints,
        # así los commit() del código de producción se revierten al terminar y
        # un test no ve los datos del anterior — #103
        session = Session(
            bind=connection,
            autoflush=False,
            autocommit=False,
            expire_on_commit=False,
            join_transaction_mode="create_savepoint",
        )
        try:
            yield session
        finally:
            session.close()
            transaction.rollback()
            connection.close()
        return

    engine = create_engine(
        "sqlite://",
        connect_args={"check_same_thread": False},
        poolclass=StaticPool,
    )
    enable_sqlite_foreign_keys(engine)
    TestingSessionLocal = sessionmaker(bind=engine, autoflush=False, autocommit=False)
    Base.metadata.create_all(bind=engine)

    session = TestingSessionLocal()
    try:
        yield session
    finally:
        session.close()
        Base.metadata.drop_all(bind=engine)
        engine.dispose()


@pytest.fixture()
def client(db_session: Session) -> Generator[TestClient, None, None]:
    app = create_app()

    def _override_get_db() -> Generator[Session, None, None]:
        yield db_session

    app.dependency_overrides[get_db] = _override_get_db
    with TestClient(app) as test_client:
        yield test_client
    app.dependency_overrides.clear()


def make_user(
    db_session: Session,
    *,
    username: str,
    password: str,
    role: UserRole,
    email: str | None = None,
) -> User:
    user = User(
        username=username,
        email=email,
        full_name=username.replace(".", " ").title(),
        hashed_password=hash_password(password),
        role=role.value,
        is_active=True,
    )
    db_session.add(user)
    db_session.commit()
    db_session.refresh(user)
    return user


@pytest.fixture()
def vet_password() -> str:
    return secrets.token_urlsafe(16)


@pytest.fixture()
def vet_user(db_session: Session, vet_password: str) -> User:
    return make_user(
        db_session,
        username="dr.lopez",
        password=vet_password,
        role=UserRole.VETERINARIO,
        email="lopez@medvet.local",
    )


@pytest.fixture()
def admin_password() -> str:
    return secrets.token_urlsafe(16)


@pytest.fixture()
def admin_user(db_session: Session, admin_password: str) -> User:
    return make_user(
        db_session,
        username="root.admin",
        password=admin_password,
        role=UserRole.ADMIN,
        email="root@medvet.local",
    )


@pytest.fixture()
def admin_password_2() -> str:
    return secrets.token_urlsafe(16)


@pytest.fixture()
def admin_user_2(db_session: Session, admin_password_2: str) -> User:
    return make_user(
        db_session,
        username="root.dos",
        password=admin_password_2,
        role=UserRole.ADMIN,
        email="root2@medvet.local",
    )


@pytest.fixture()
def oficina_password() -> str:
    return secrets.token_urlsafe(16)


@pytest.fixture()
def recepcion_password() -> str:
    return secrets.token_urlsafe(16)


@pytest.fixture()
def recepcion_user(db_session: Session, recepcion_password: str) -> User:
    return make_user(
        db_session,
        username="mostrador",
        password=recepcion_password,
        role=UserRole.RECEPCION,
        email="mostrador@medvet.local",
    )


@pytest.fixture()
def oficina_user(db_session: Session, oficina_password: str) -> User:
    return make_user(
        db_session,
        username="oficina",
        password=oficina_password,
        role=UserRole.ADMINISTRACION,
        email="oficina@medvet.local",
    )


@pytest.fixture()
def auth_headers(client: TestClient) -> Callable[[str, str], dict[str, str]]:
    def _headers(username: str, password: str) -> dict[str, str]:
        response = client.post(
            "/api/v1/auth/login",
            json={"username": username, "password": password},
        )
        assert response.status_code == 200, response.text
        return {"Authorization": f"Bearer {response.json()['access_token']}"}

    return _headers


@pytest.fixture()
def catalog_refs(db_session: Session) -> dict[str, int]:
    from sqlalchemy import select

    from app.core.seed import seed_catalogs
    from app.models.catalog import Breed, Color, Specie

    seed_catalogs(db_session)
    specie = db_session.scalar(select(Specie).where(Specie.name == "Canino"))
    assert specie is not None
    breed = db_session.scalar(select(Breed).where(Breed.specie_id == specie.id))
    color = db_session.scalar(select(Color).where(Color.specie_id == specie.id))
    assert breed is not None and color is not None
    return {"specie_id": specie.id, "breed_id": breed.id, "color_id": color.id}


@pytest.fixture()
def sample_client(db_session: Session) -> dict[str, int]:
    from app.models.client import Client

    client = Client(name="Juan Pérez", cedula="1234567", city="Asunción")
    db_session.add(client)
    db_session.commit()
    db_session.refresh(client)
    return {"id": client.id}


@pytest.fixture()
def invitado_password() -> str:
    return secrets.token_urlsafe(16)


@pytest.fixture()
def invitado_user(db_session: Session, invitado_password: str) -> User:
    user = User(
        username="invitado",
        email="invitado@medvet.local",
        full_name="Invitado",
        hashed_password=hash_password(invitado_password),
        role="invitado",
        is_active=True,
    )
    db_session.add(user)
    db_session.commit()
    db_session.refresh(user)
    return user


@pytest.fixture()
def replay_ciego(monkeypatch: pytest.MonkeyPatch) -> Callable[[int], None]:
    """Deja ciegas las primeras N lecturas de `idempotency.replay` del request.

    why: la carrera entre el replay y el `SELECT ... FOR UPDATE` ocurre con
    READ COMMITTED de PostgreSQL y también en SQLite; leer el replay
    como si la otra transacción todavía no hubiera confirmado la clave permite
    verificar de forma determinista que el endpoint la re-evalúa tras el lock — #74
    """
    from app.core import idempotency

    real = idempotency.replay

    def _configurar(llamadas: int = 1) -> None:
        contador = {"lecturas": 0}

        def _replay(*args, **kwargs):
            contador["lecturas"] += 1
            if contador["lecturas"] <= llamadas:
                return None
            return real(*args, **kwargs)

        monkeypatch.setattr(idempotency, "replay", _replay)

    return _configurar
