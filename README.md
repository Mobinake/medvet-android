# MedVet Android (`medvet-android`)

Port nativo **Android (Kotlin + Jetpack Compose)** y backend **API REST (FastAPI + PostgreSQL)** de **MedVet**, orientado al **uso interno de la clínica veterinaria** (roles `veterinario`, `recepcion`, `administracion` y `admin`), con arquitectura **offline-first** y sincronización diferida hacia servidor propio en Railway.

> **Estado actual:** Fase 0 (Bootstrap). Documentación fundacional Android, contrato API y bosquejo inicial del servidor en `server/` listos. Sin código Android aún (`app/` se crea en Fase 1).

## Estructura del repositorio

```text
medvet-android/
├── AGENTS.md                         # Flujo Git del repo (dev -> main + ramas cortas)
├── CONTEXT.md                        # Glosario canónico de dominio (MedVet + sync Android)
├── README.md                         # Visión general, stacks y comandos rápidos
├── docs/
│   ├── ARCHITECTURE_ANDROID.md       # Stack MAD, capas UDF, Room SSOT, WorkManager y seguridad
│   ├── DOMAIN_AND_PARITY.md          # Matriz de paridad medvet -> Android, permisos y entidades
│   ├── API_CONTRACT.md               # Contrato REST v1 (implementado vs planificado)
│   ├── ROADMAP_IMPLEMENTACION.md     # Plan incremental Fase 0 a Fase 5
│   ├── RAILWAY.md                    # Proyecto Railway medvet-android-api (URL, servicios, deploy)
│   └── adr/
│       └── 0001-arquitectura-android-y-backend-fastapi.md
└── server/                           # Backend FastAPI + SQLAlchemy 2 + Alembic + PostgreSQL
    ├── Dockerfile
    ├── entrypoint.sh
    ├── requirements.txt
    ├── requirements-dev.txt
    ├── alembic/
    ├── app/
    └── tests/
```

## Stack objetivo

| Componente | Tecnología |
| :--- | :--- |
| **Cliente Android (Fase 1+)** | Kotlin 2.2.x, Jetpack Compose + Material 3, Navigation Compose type-safe (`kotlinx.serialization`), Hilt + KSP, Room + KSP, Preferences DataStore, Retrofit 3 + OkHttp 5, WorkManager, Coil, Android Keystore |
| **Backend API (`server/`)** | Python 3.12+, FastAPI, SQLAlchemy 2.0, Alembic, Pydantic Settings v2, `psycopg` v3, PyJWT, Argon2 (`argon2-cffi`), Uvicorn |
| **Base de datos** | PostgreSQL (Railway en producción / SQLite en memoria para tests unitarios del servidor) |
| **Infraestructura** | Proyecto independiente en Railway: `medvet-android-api` (servicios `api` + `Postgres`) |

## Documentación

| Documento | Contenido |
| :--- | :--- |
| [`CONTEXT.md`](CONTEXT.md) | Glosario canónico del dominio MedVet y conceptos de sincronización Android |
| [`AGENTS.md`](AGENTS.md) | Reglas de ramas (`dev -> main`), issues, Conventional Commits y PRs |
| [`docs/ARCHITECTURE_ANDROID.md`](docs/ARCHITECTURE_ANDROID.md) | Arquitectura MAD, capas, Process Death, Offline-First, capacidades nativas y seguridad |
| [`docs/DOMAIN_AND_PARITY.md`](docs/DOMAIN_AND_PARITY.md) | Paridad con `medvet` Django, matriz de permisos por rol y mapeo PostgreSQL ↔ Room |
| [`docs/API_CONTRACT.md`](docs/API_CONTRACT.md) | Contrato REST `/api/v1/*`, códigos de error, paginación y estrategia de sync |
| [`docs/ROADMAP_IMPLEMENTACION.md`](docs/ROADMAP_IMPLEMENTACION.md) | Fases de implementación del cliente Android y backend |
| [`docs/RAILWAY.md`](docs/RAILWAY.md) | Configuración del proyecto Railway `medvet-android-api` |
| [`docs/adr/0001-arquitectura-android-y-backend-fastapi.md`](docs/adr/0001-arquitectura-android-y-backend-fastapi.md) | Decisión arquitectónica: Android nativo offline-first + FastAPI en Railway separado |

## Arranque rápido del servidor (`server/`)

```bash
cd server
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt -r requirements-dev.txt
cp .env.example .env

# Migraciones (SQLite local si no definís DATABASE_URL de Postgres)
alembic upgrade head

# Levantar API local
uvicorn app.main:app --reload --host 0.0.0.0 --port 8000

# Tests y lint
ruff check .
pytest -v
```

Endpoints iniciales disponibles en `/health`, `/docs` y `/api/v1/info`.
