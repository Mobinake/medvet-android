# Roadmap de Implementación — `medvet-android`

Plan incremental por fases para construir el cliente Android nativo y expandir el backend sin romper contratos ni acumular deuda técnica.

---

## Fase 0 — Bootstrap, Documentación y Servidor Base
**Estado: completada.** Bootstrap inicial del repositorio, documentación fundacional, bosquejo del servidor FastAPI y proyecto Railway.
- [x] Crear repositorio privado `Mobinake/medvet-android` con flujo `dev -> main`.
- [x] Documentación fundacional: `CONTEXT.md`, `ARCHITECTURE_ANDROID.md`, `DOMAIN_AND_PARITY.md`, `API_CONTRACT.md`, `RAILWAY.md` y ADR-0001.
- [x] Bosquejo del servidor `server/` con FastAPI, SQLAlchemy 2, Alembic, PyJWT + Argon2, Dockerfile y tests base.
- [x] Segundo proyecto en Railway (`medvet-android-api`) con PostgreSQL conectado y `/health` verificado por HTTPS.

## Fase 1 — Shell Android + Auth + Clientes y Animales
**Estado: completada.**
- **Backend (`server/`):**
  - Completar CRUD de `clients` (+ `client_contacts`) y `animals`, catálogos (`species`, `breeds`, `colors`), filtro `updated_since`, `Idempotency-Key` y enforcement de permisos por rol (`veterinario` no elimina animales).
  - Rate limit / lockout en `POST /api/v1/auth/login`.
- **Android (`app/`)**:
  - Crear proyecto Android Gradle (`libs.versions.toml`, Hilt + KSP, Room + KSP, Compose Material 3 Edge-to-Edge, Navigation type-safe).
  - Login + Android Keystore para tokens + `TokenAuthenticator` + pantalla de configuración de URL en builds `debug`.
  - Listado, búsqueda y alta/edición de **Clientes** y **Animales** usando Room como SSOT, con cola persistente `PendingSyncOpEntity` + `SyncWorker` (`WorkManager`) y resolución básica de conflictos (`409`) para sincronizar altas/ediciones offline.

## Fase 2 — Agenda de Citas, Pulso del Día y WhatsApp
**Estado: completada.**
- **Backend (`server/`):**
  - Validación transaccional anti-solapamiento (`BLOCKING_STATUSES` vs `CLOSED_STATUSES`), transiciones de estado y endpoint `/api/v1/appointments/pulse`.
- **Android (`app/`)**:
  - Dashboard **Pulso del día** con conteo por estado y próximas citas.
  - Agenda diaria/semanal con filtros persistentes en DataStore.
  - Recordatorios por WhatsApp vía `Intent` (`https://wa.me/...`).

## Fase 3 — Servicios Clínicos, Historia y Sync Avanzado
**Estado: completada.**
- **Backend (`server/`):**
  - Modelos `Service`, `Consultation`, `Vaccine`, `Exam` + catálogos de precios; cálculo de `service_cost` en dominio; historial cronológico por animal; endpoints `/sync/pull` y `/sync/push` + adjuntos.
- **Android (`app/`)**:
  - Pantallas de **Consulta**, **Vacuna** (con fecha de refuerzo) y **Examen** (Photo Picker + copia a `filesDir`) siempre en rebanada vertical bajo `Animal`.
  - Extensión de `SyncWorker` y `/sync/push` para servicios clínicos, adjuntos multimedia y resolución guiada de conflictos (`409`).

## Fase 4 — Pagos, Inventario FIFO, PDFs y Notificaciones
**Estado: completada** (issues #13–#17). Backend con cobros en cuotas, facturación por serie, inventario FIFO y CLI `send_reminders`; Android con cobros online-only, stock, PDFs clínicos, exportaciones CSV y notificaciones locales. Contrato: `docs/API_CONTRACT.md` §2.13 y §2.14.
- **Backend (`server/`)**:
  - `PaymentRegister`, `Payment`, `InvoiceSerie`/`Invoice` con cálculo atómico en servidor y regla de pago derivado (`unpaid`).
  - `Product`, `StockMovement`, `StockBatch` con consumo FIFO.
- **Android (`app/`)**:
  - Cobro de servicios impagos (online-only) con cuotas 1x..6x.
  - Vista de **Stock** (solo si el rol tiene permiso de inventario) y registro de movimientos.
  - Generación/compartición de PDFs locales (`PdfDocument` + `FileProvider`) y notificaciones locales (`POST_NOTIFICATIONS`).

## Fase 5 — Calidad, Hardening y Release
**Estado: completada — versión actual `v1.2.0` (registro histórico de preparación `v1.0.0` más abajo).**
- Suite de unit tests JVM/Robolectric (`ViewModel` + `Repository` con fakes y `kotlinx-coroutines-test`), tests de migraciones Room (`RoomMigrationTest`), tests de UI Compose (`LoginScreenTest` instrumentado) y suite FastAPI que corre contra PostgreSQL cuando `DATABASE_URL` apunta a Postgres. En CI (`.github/workflows/ci-android.yml` y `.github/workflows/ci-server.yml`, ejecutados en PR y push hacia `main`) el job `server` levanta un service `postgres:18` y define `DATABASE_URL`, y `server/tests/conftest.py` usa ese engine PostgreSQL con transacciones/savepoints; en local sin `DATABASE_URL` de Postgres la misma suite corre sobre SQLite en memoria.
- Pruebas reales de rotación, *Process Death* (`adb shell am kill`) y modo avión.
- Configuración R8/ProGuard, firma de keystore fuera de Git y generación de APK/AAB `release` validado en dispositivo físico (ver `docs/RELEASE.md`).
- **Preparación de `v1.0.0`:**
  - Versión alineada a `1.0.0` en `app/build.gradle.kts` (`versionName = "1.0.0"`, `versionCode = 1`) y `server/app/core/config.py` (`app_version = "1.0.0"`), documentada en `CHANGELOG.md` y `docs/RELEASE.md` (issue #175).
  - Pipeline automatizado de **GitHub Releases** (`.github/workflows/release.yml`) para compilar, firmar, verificar (`apksigner`, `aapt2`, hardening) y publicar `medvet-vX.Y.Z.apk`, `medvet-vX.Y.Z.aab`, `medvet-vX.Y.Z-mapping.txt` y `SHA256SUMS.txt` al empujar un tag `v*.*.*` desde `main` (issue #173).
  - Gobernanza de repositorio (`SECURITY.md`, plantillas de PR/Issues y Dependabot hacia `dev`, issue #174).
