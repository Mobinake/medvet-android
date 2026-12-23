# MedVet Android (`medvet-android`)

Port nativo **Android (Kotlin + Jetpack Compose)** y backend **API REST (FastAPI + PostgreSQL)** de **MedVet**, orientado al **uso interno de la clínica veterinaria** (roles `veterinario`, `recepcion`, `administracion` y `admin`), con arquitectura **offline-first** y sincronización diferida hacia servidor propio en Railway.

> **Estado actual:** Fase 5 (completada, **`v1.2.0`**). Backend FastAPI en `server/` con auth/RBAC/usuarios/config, catálogos, clientes y animales, agenda, servicios clínicos, sync offline, pagos/facturación e inventario FIFO; cliente Android en `app/` offline-first con login, shell por permisos, clientes/animales (con pestaña Servicios), agenda, historia clínica, cobros, stock, PDFs, notificaciones locales, sistema de diseño Material 3 clínico, accesibilidad TalkBack, i18n ES/PT-BR y build de release firmado.

## Estructura del repositorio

```text
medvet-android/
├── .github/                          # Workflows CI/Release, plantillas de PR/Issues y Dependabot
├── AGENTS.md                         # Flujo Git del repo (dev -> main + ramas cortas)
├── CHANGELOG.md                      # Historial de versiones (Keep a Changelog)
├── CONTEXT.md                        # Glosario canónico de dominio (MedVet + sync Android)
├── README.md                         # Visión general, stacks y comandos rápidos
├── SECURITY.md                       # Política de seguridad y manejo de secretos/firmas
├── app/                              # Cliente Android (Kotlin + Compose)
│   ├── build.gradle.kts
│   └── src/main/java/com/medvet/android/
├── gradle/libs.versions.toml         # Version catalog (AGP, Kotlin, Compose, Hilt, Room)
├── docs/
│   ├── ARCHITECTURE_ANDROID.md       # Stack MAD, capas UDF, Room SSOT, WorkManager y seguridad
│   ├── DOMAIN_AND_PARITY.md          # Matriz de paridad medvet -> Android, permisos y entidades
│   ├── API_CONTRACT.md               # Contrato REST v1 (implementado vs planificado)
│   ├── ROADMAP_IMPLEMENTACION.md     # Plan incremental Fase 0 a Fase 5
│   ├── RAILWAY.md                    # Proyecto Railway medvet-android-api (URL, servicios, deploy)
│   ├── RELEASE.md                    # Versionado, firma, keystore y hardening del APK/AAB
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
| [`CHANGELOG.md`](CHANGELOG.md) | Registro de cambios por versión en formato Keep a Changelog |
| [`SECURITY.md`](SECURITY.md) | Política de seguridad, reporte de vulnerabilidades y resguardo de secretos |
| [`docs/ARCHITECTURE_ANDROID.md`](docs/ARCHITECTURE_ANDROID.md) | Arquitectura MAD, capas, Process Death, Offline-First, capacidades nativas y seguridad |
| [`docs/DOMAIN_AND_PARITY.md`](docs/DOMAIN_AND_PARITY.md) | Paridad con `medvet` Django, matriz de permisos por rol y mapeo PostgreSQL ↔ Room |
| [`docs/API_CONTRACT.md`](docs/API_CONTRACT.md) | Contrato REST `/api/v1/*`, códigos de error, paginación y estrategia de sync |
| [`docs/ROADMAP_IMPLEMENTACION.md`](docs/ROADMAP_IMPLEMENTACION.md) | Fases de implementación del cliente Android y backend |
| [`docs/RAILWAY.md`](docs/RAILWAY.md) | Configuración del proyecto Railway `medvet-android-api` |
| [`docs/RELEASE.md`](docs/RELEASE.md) | Versionado, firma con keystore externo, respaldo y hardening del APK/AAB de release |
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

La API expone 97 rutas bajo `/api/v1` más `/health` (ver [`docs/API_CONTRACT.md`](docs/API_CONTRACT.md)); Swagger en `/docs` y metadatos en `/api/v1/info`.

## Arranque rápido del cliente Android (`app/`)

Requiere JDK 21+ (el JBR de Android Studio sirve) y el SDK en `ANDROID_HOME` (`~/Android/Sdk` con `android-37.0` y `build-tools 36.0.0`).

```bash
export JAVA_HOME=~/Descargas/android-studio/jbr   # o cualquier JDK 21+
export ANDROID_HOME=~/Android/Sdk

./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest

# Apuntar el build debug a otro backend (por defecto http://10.0.2.2:8000/)
./gradlew :app:assembleDebug -PmedvetBaseUrl=http://192.168.0.202:8000/

# Contrato real contra un backend local levantado en 127.0.0.1:8000
MEDVET_API_URL=http://127.0.0.1:8000/ MEDVET_API_USER=admin \
MEDVET_API_PASSWORD=... ./gradlew :app:testDebugUnitTest --tests "*BackendContractTest*"
```

En builds `debug` la URL del servidor también se puede cambiar desde **Ajustes**. En `release` el tráfico es HTTPS estricto (`network_security_config.xml`).

## Releases

La versión actual de lanzamiento es **`1.2.0`** (alineada entre `app/build.gradle.kts`, `server/app/core/config.py` y [`CHANGELOG.md`](CHANGELOG.md)).

- Consultá [`docs/RELEASE.md`](docs/RELEASE.md) para el proceso de versionado, firma con keystore, verificación de hardening y publicación automatizada en **GitHub Releases**.
- Consultá [`CHANGELOG.md`](CHANGELOG.md) para el detalle de capacidades incluidas en cada versión.
