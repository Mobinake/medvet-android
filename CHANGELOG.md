# Registro de cambios (Changelog)

Todos los cambios notables de este proyecto se documentarán en este archivo.

El formato está basado en [Keep a Changelog](https://keepachangelog.com/es-ES/1.1.0/),
y este proyecto adhiere a [Versionado Semántico](https://semver.org/lang/es/).

## [Sin publicar]

## [1.2.0] - 2026-12-22

### Agregado

- Pestaña «Servicios» en detalle de cliente conectada a Room (`TimelineDao.observeClientServices`) con control RBAC (`canViewClinical`, `canViewPayments`, `canViewAnimals`) y costos formateados en guaraníes (`PaymentMath.formatGs`) (#222, #230).
- Sistema de diseño Material 3 clínico Light/Dark con contraste WCAG AA (`Theme.kt`, `Type.kt`, `Shapes.kt`), navegación con íconos `Outlined`/`Filled` (`NavIcons.kt`, `MainShell.kt`), `SnackbarHost` centralizado (`LocalSnackbarHostState`) y pruebas unitarias `MedVetThemeTest` y `NavIconsTest` (#230).
- Cobertura `@MedVetPreviews` (`Light`, `Dark`, `Large Font 1.3x`) y vistas previas base en `DashboardScreen`, `AgendaScreens`, `ClientsScreens` y `LoginScreen` (#232).

### Cambiado / Mejorado

- Ergonomía de navegación: ocultar `NavigationBar` en formularios y rutas profundas (`isTopLevelDestination()`), `selectedBottomSection()` y `ProfileRoute` explícito en `currentSection()`, `enableEdgeToEdge()` reactivo al modo oscuro, `values-night/themes.xml`, padding inferior de `88.dp` cuando el FAB está visible, `consumeWindowInsets(innerPadding)` junto a `imePadding()`, elipsis en encabezados/tabs y eliminación de títulos duplicados (#226).
- Pulido P2 por flujo: hero card «Total de citas» de ancho completo con grilla simétrica 2×2 en Inicio, botón «Editar» alineado en la cabecera de ficha cliente/animal (≥ 48 dp, elipsis en nombres largos), eliminación del botón «Cancelar» engañoso en modo lectura del animal, `OnboardingDialog` compacto con badge circular y textos más claros en plantillas («Archivo adjunto» / «Generar documento») (#232).
- Jerarquía visual mejorada en `LoginScreen`, `animateContentSize()` en `AccordionSection`, hápticos sutiles en guardado/confirmación de borrado y `key = { it.id }` en `StockDetailScreen` (#230).

### Corregido

- i18n ES/PT-BR: paridad de strings y placeholders, eliminación de «Stock»/«stock» en `values-pt` («Estoque»/«estoque»), `<plurals>` en recordatorios (`reminders_booster_count` y `reminders_unpaid_count`), eliminación de textos en español fijos desde SQL en `TimelineDao.observeClientServices`, subtag primario exacto en `LanguageStore.resolveLanguageTag`, nombres legibles de idioma y soporte *per-app locale* en Android 13+ (#222).
- `FlowRow` en acciones rápidas del Dashboard para evitar recortes a escala 1.3x en PT-BR y scroll con `navigationBarsPadding()` en `ModalDrawerSheet` (#222).
- Accesibilidad TalkBack (eliminación de `contentDescription` duplicados, etiqueta localizada y `Role.Button` en acordeón de examen físico, `semantics { heading() }`, áreas táctiles ≥ 48 dp) y sección «Vencidos» diferenciada en alertas de stock sin duplicación de «Vence» (#228).

### Infraestructura y CI/CD

- Restricción de los workflows `ci-android.yml` y `ci-server.yml` (`on.pull_request.branches`) únicamente a `main` y actualización correspondiente de `AGENTS.md` (#224).

## [1.1.0] - 2026-12-18

### Agregado

- **Alta inicial guiada (#149):**
  - Endpoints `GET /api/v1/auth/signup/status` y `POST /api/v1/auth/signup` abiertos solo mientras no exista ningún usuario (con bloqueo `FOR UPDATE` sobre `ClinicConfig` y cierre automático `403 SIGNUP_CLOSED` tras el primer admin).
  - Campo `clinic_name` en configuración clínica y pantalla `SignupScreen` con acceso «Configurar clínica nueva» desde `LoginScreen`.
- **Pagos parciales y ajustes granulares (#148):**
  - Abonos con monto libre, campo `reference` opcional por pago y múltiples ajustes con descripción y monto firmado.
  - Estado `fully_paid` / `Service.unpaid_qs()` derivados del saldo cubierto; cliente Android con detalle de saldo y migración Room v9.
- **Finanzas anuales (#145):**
  - Endpoints `GET /api/v1/finance/summary`, `GET /api/v1/finance/activity/{year}` y `GET /api/v1/finance/csv/{report}/{year}` restringidos a `admin` y `administracion`.
  - Pantalla Android «Actividad y Finanzas Anuales» con top de deudores accionable y exportación CSV vía `FileProvider`.
- **Perfil clínico y checklist de onboarding (#147):**
  - Datos institucionales, fiscales, de contacto y bancarios en `ClinicConfig`, firma clínica en recordatorios WhatsApp y endpoint `GET /api/v1/todos`.
  - Perfil editable en Ajustes, tarjeta de checklist en Dashboard y datos de clínica en encabezado/pie de PDF.
- **Correo electrónico SMTP (#144):**
  - Configuración SMTP opcional en `ClinicConfig` con contraseña cifrada mediante Fernet (derivada de `SECRET_KEY`), `POST /api/v1/config/clinic/test-smtp`, `POST /api/v1/emails/send` y `GET /api/v1/emails` (`EmailLog`).
  - Sección «Correo (SMTP)» en Ajustes con «Probar conexión», envío desde documentos/pagos/recordatorios e historial.
- **Plantillas documentales y repositorio de documentos (#146):**
  - Plantillas editables (`text` con placeholders y `file_descriptor` con `required`/`has_expiry_date`) y repositorio documental por animal/cliente con subida (PDF/JPG/PNG ≤10 MB, validación MIME/firma), vencimiento, descarga y borrado lógico.
  - Pantallas Android de plantillas y documentos, selector del sistema, `FileProvider` y aviso local de vencimientos.

### Infraestructura y CI/CD

- Separación de workflows CI en `ci-server.yml` y `ci-android.yml` con filtros por `paths` y dependabot mensual (#203).
- Actualización de dependencias (#204, #205, #207) y reversión de bumps incompatibles con `compileSdk 37.0` / Kotlin 2.2 / Hilt (#208).
- Persistencia de adjuntos y documentos en Railway mediante volumen `api-volume` montado en `/app/media` (`MEDIA_ROOT=/app/media`, `RAILWAY_RUN_UID=0`) y variable explícita `MEDVET_PHONE_COUNTRY_CODE=595`.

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

[Sin publicar]: https://github.com/Mobinake/medvet-android/compare/v1.2.0...HEAD
[1.2.0]: https://github.com/Mobinake/medvet-android/compare/v1.1.0...v1.2.0
[1.1.0]: https://github.com/Mobinake/medvet-android/compare/v1.0.0...v1.1.0
[1.0.0]: https://github.com/Mobinake/medvet-android/releases/tag/v1.0.0
