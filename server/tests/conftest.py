import secrets
from collections.abc import Callable, Generator

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine
from sqlalchemy.orm import Session, sessionmaker
from sqlalchemy.pool import StaticPool

from app.core.database import Base, get_db
from app.core.security import hash_password
from app.main import create_app
from app.models.user import User, UserRole


@pytest.fixture()
def db_session() -> Generator[Session, None, None]:
    engine = create_engine(
        "sqlite://",
        connect_args={"check_same_thread": False},
        poolclass=StaticPool,
    )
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
