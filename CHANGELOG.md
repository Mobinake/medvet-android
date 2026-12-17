# Registro de cambios (Changelog)

Todos los cambios notables de este proyecto se documentarán en este archivo.

El formato está basado en [Keep a Changelog](https://keepachangelog.com/es-ES/1.1.0/),
y este proyecto adhiere a [Versionado Semántico](https://semver.org/lang/es/).

## [Sin publicar]

## [1.0.0] - 2026-12-17

### Agregado

- **Backend API (`server/`, FastAPI + PostgreSQL + Alembic):**
  - Autenticación JWT (`PyJWT`) con hash Argon2 (`argon2-cffi`), refresh tokens, rate limiting / bloqueo en login y RBAC para roles `veterinario`, `recepcion`, `administracion` y `admin`.
  - Gestión de usuarios, configuración de clínica, catálogos (`species`, `breeds`, `colors`), búsqueda global, clientes con contactos y animales con filtro `updated_since` e idempotencia (`Idempotency-Key`).
  - Agenda de citas con validación transaccional anti-solapamiento y endpoint de pulso del día (`/api/v1/appointments/pulse`).
  - Servicios clínicos (`Consultation`, `Vaccine`, `Exam`), historial cronológico por animal, cálculo de costos en dominio y adjuntos multimedia.
  - Sincronización offline (`/api/v1/sync/pull`, `/api/v1/sync/push`) con detección y resolución de conflictos (`409`).
  - Cobros en cuotas, cajas de pago (`PaymentRegister`), facturación por series (`InvoiceSerie`/`Invoice`) e inventario con consumo por lotes FIFO (`Product`, `StockMovement`, `StockBatch`).
  - CLI de recordatorios (`send_reminders`) y endpoints de metadatos/salud (`/health`, `/api/v1/info`).
- **Cliente Android (`app/`, Kotlin + Jetpack Compose + Material 3):**
  - Arquitectura offline-first con Room como fuente única de verdad (SSOT), Hilt + KSP, Navigation Compose type-safe y soporte multi-idioma en tiempo de ejecución (`es-MX`, `pt-BR`).
  - Autenticación segura con tokens cifrados mediante Android Keystore, `TokenAuthenticator` y shell de navegación adaptada por permisos de rol.
  - Módulos de clientes y animales, dashboard **Pulso del día**, agenda diaria/semanal con filtros persistentes en DataStore y recordatorios por WhatsApp.
  - Historia clínica en rebanada vertical por animal (consultas, vacunas con fecha de refuerzo y exámenes con Photo Picker y copia local), más cola persistente `PendingSyncOpEntity` y `SyncWorker` con WorkManager.
  - Cobros online-only en cuotas (`1x..6x`) y facturación, gestión de stock FIFO con control de permisos, generación/compartición de PDFs locales (`PdfDocument` + `FileProvider`), exportaciones CSV y notificaciones locales.

### Seguridad y Hardening

- Configuración de build `release` en `app/build.gradle.kts` con R8/ProGuard (`isMinifyEnabled = true`, `isShrinkResources = true`), bloqueo explícito de compilación si falta `keystore.properties` o el keystore externo, y exclusión de controles/logs de debug mediante `BuildConfig.DEBUG`.
- Overlay de red `network_security_config.xml` en `release` con `cleartextTrafficPermitted="false"` y restricción estricta por HTTPS hacia el backend de producción.

### Infraestructura y CI/CD

- Despliegue del backend en Railway (`medvet-android-api` + PostgreSQL) con migraciones automáticas vía Alembic.
- Pipeline de integración continua (`.github/workflows/ci.yml`) con PostgreSQL 18, `ruff`, `pytest` en `server/` y `lintDebug` / `testDebugUnitTest` en `app/`.
- Pipeline automatizado de **GitHub Releases** (`.github/workflows/release.yml`) disparado por tags SemVer (`v*.*.*`) o `workflow_dispatch`, con validación cruzada de versión, firma Android en CI, verificación `apksigner`/`aapt2` y publicación de `medvet-vX.Y.Z.apk`, `medvet-vX.Y.Z.aab`, `medvet-vX.Y.Z-mapping.txt` y `SHA256SUMS.txt`.

[Sin publicar]: https://github.com/Mobinake/medvet-android/compare/v1.0.0...HEAD
[1.0.0]: https://github.com/Mobinake/medvet-android/releases/tag/v1.0.0
