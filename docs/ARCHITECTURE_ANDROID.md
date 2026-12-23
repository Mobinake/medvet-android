# Arquitectura Android — `medvet-android`

Este documento define las decisiones técnicas, capas, convenciones y políticas offline-first del futuro cliente nativo Android. **No contiene código fuente todavía**: sirve como plano normativo previo a crear el proyecto Gradle (`app/`).

---

## 1. Stack técnico congelado (MAD — Modern Android Development)

Alineado con la línea base probada en `apps-android/cliente-api-sync`:

| Área | Elección estándar | Notas |
| :--- | :--- | :--- |
| **Lenguaje** | Kotlin 2.2.x | Null-safety estricto, Coroutines, `Flow` / `StateFlow`, `kotlinx.serialization` |
| **Build** | Gradle Kotlin DSL + Version Catalog (`gradle/libs.versions.toml`) | `compileSdk` / `targetSdk` moderno (API 35+), `minSdk` 26 (Android 8.0+) |
| **UI** | Jetpack Compose + Material 3 (Compose BOM `2026.02.01`+) | Single-Activity, `enableEdgeToEdge()`, manejo explícito de `WindowInsets` (`statusBars`, `navigationBars`, `ime`) |
| **Navegación** | Navigation Compose type-safe (`@Serializable`) | Sin rutas string mágicas; gestión explícita de *back stack* |
| **Estado / UDF** | `ViewModel` + `StateFlow<UiState>` + `collectAsStateWithLifecycle()` | `SavedStateHandle` para sobrevivir a rotación y *Process Death* |
| **DI** | Hilt + **KSP** | Prohibido `kapt` (legado y lento) |
| **BD local** | Room (SQLite) + **KSP** | Migraciones explícitas versionadas + exportación de esquemas JSON |
| **Preferencias** | Preferences DataStore | URL del servidor en builds `debug`, último filtro elegido, `last_sync_at` |
| **Red** | Retrofit 3 + OkHttp 5 + `kotlinx.serialization` | Interceptor `Authorization: Bearer`, `Authenticator` para refresh token, `HttpLoggingInterceptor` solo en `BuildConfig.DEBUG` |
| **Background** | WorkManager (`HiltWorker`) | Cola de sincronización (`NetworkType.CONNECTED`, backoff exponencial) y recordatorios locales |
| **Imágenes** | Coil (`coil-compose`) + Android Photo Picker | Copiar fotos seleccionadas a `context.filesDir` antes de guardar ruta en Room |
| **Seguridad** | Android Keystore (AES-GCM) + `network_security_config.xml` | Cifrado de `access_token` y `refresh_token`; HTTP claro solo en `src/debug`, HTTPS estricto en `src/release` |
| **Testing** | JUnit4, `kotlinx-coroutines-test`, Turbine, OkHttp `MockWebServer`, Compose UI Test | Fakes en memoria para `Repository`/`DAO` en tests de `ViewModel` |

---

## 2. Arquitectura en capas y Flujo Unidireccional de Datos (UDF)

Se adopta la *Guide to App Architecture* oficial:

```text
┌──────────────────────────────────────────────────────────┐
│ UI Layer (Compose + ViewModel)                           │
│  - Composables stateless reciben UiState y emiten eventos│
│  - ViewModel expone StateFlow<UiState> + eventos one-off │
│  - SavedStateHandle preserva filtros/borradores          │
└───────────────────────────┬──────────────────────────────┘
                            │ observa Flow / invoca acciones
┌───────────────────────────▼──────────────────────────────┐
│ Domain Layer (opcional, solo casos complejos)            │
│  - UseCases cuando hay reglas transversales:             │
│    ej. cálculo previo de cuotas, validación de cita,     │
│    orquestación de sincronización                        │
└───────────────────────────┬──────────────────────────────┘
                            │
┌───────────────────────────▼──────────────────────────────┐
│ Data Layer (Repositories + DataSources)                  │
│  - Repository = frontera única de datos                  │
│  - LocalDataSource: Room DAOs (SSOT) + DataStore         │
│  - RemoteDataSource: Retrofit API + AuthTokenProvider    │
│  - SyncCoordinator / WorkManager                         │
└──────────────────────────────────────────────────────────┘
```

### Reglas estrictas de capa
1. Un `@Composable` de pantalla **nunca** habla con Retrofit ni con Room directamente; tampoco se pasan instancias de `ViewModel` a sub-composables reutilizables (*State Hoisting*).
2. Toda pantalla observa estado con `collectAsStateWithLifecycle()`.
3. Las pantallas CRUD simples pueden hablar `ViewModel -> Repository` sin *UseCase* de relleno (evitar sobre-ingeniería).
4. Los DTOs de red (`@Serializable`), entidades de Room (`@Entity`) y modelos de dominio/UI viven separados con mappers explícitos para que cambios en la API no rompan la UI.

---

## 3. Estructura de paquetes propuesta (`com.medvet.android`)

```text
app/src/main/java/com/medvet/android/
├── MedVetApp.kt                     # @HiltAndroidApp + Configuration.Provider (WorkManager)
├── MainActivity.kt                  # Single-Activity Edge-to-Edge + NavHost raíz
├── core/
│   ├── network/                     # Retrofit, AuthInterceptor, TokenAuthenticator, NetworkResult
│   ├── security/                    # KeystoreCryptoManager + EncryptedSessionStore
│   ├── datastore/                   # Preferences DataStore (último filtro, lastSyncAt, baseUrl debug)
│   ├── sync/                        # SyncWorker, SyncScheduler, ConflictResolver
│   └── platform/                    # IntentHelpers (WhatsApp wa.me), PdfGenerator, FileProviderHelper
├── ui/
│   ├── theme/                       # Theme.kt, Type.kt, Shapes.kt, MedVetPreviews.kt (Material 3 clínico)
│   └── Snackbar.kt                  # SnackbarHost centralizado (LocalSnackbarHostState)
├── data/
│   ├── local/                       # MedVetDatabase, Entities, DAOs, Migrations
│   ├── remote/                      # ApiService interfaces, DTOs @Serializable
│   └── repository/                  # Implementaciones Repository (Client, Animal, Appointment, Service...)
├── domain/
│   ├── model/                       # Modelos puros de dominio y enums (UserRole, AppointmentStatus...)
│   └── repository/                  # Interfaces de Repository (para tests con fakes)
└── feature/
    ├── auth/                        # LoginScreen, LoginViewModel
    ├── dashboard/                   # Pulso del día, accesos rápidos, badge de sync pendiente
    ├── clients/                     # Listado, búsqueda, alta/edición, detalle + contactos
    ├── animals/                     # Ficha animal, especie/raza/color, historia clínica cronológica
    ├── agenda/                      # Agenda diaria/semanal, filtros por estado, alta/cambio estado cita
    ├── services/                    # Registro de Consulta, Vacuna (con refuerzo) y Examen
    ├── payments/                    # Servicios impagos, cálculo de cuotas 1x..6x y cobro
    ├── inventory/                   # Productos, stock actual, alertas de mínimo y lotes FIFO
    └── settings/                    # Perfil, estado de sincronización, URL debug/logout
```

---

## 4. Estrategia Offline-First y manejo de conflictos

No todas las operaciones veterinarias tienen el mismo riesgo de concurrencia sin conexión. Se define una política diferenciada por módulo:

| Operación | Comportamiento Offline | Estrategia de Sincronización |
| :--- | :--- | :--- |
| **Lectura** (clientes, animales, historia clínica, agenda cacheada, catálogos, stock) | **100% disponible** desde Room (SSOT). | *Pull-to-refresh* + delta sync periódico (`POST /api/v1/sync/pull` con `since`/`cursor` para lo clínico; `updated_since` en listados de clientes, animales y citas) con `WorkManager`. |
| **Alta / edición de Cliente o Animal** | Permitido offline (`PENDING_CREATE` / `PENDING_UPDATE`). | Cola `SyncWorker` con `Idempotency-Key`. Si hay conflicto de `cedula` o `microchip` duplicado (`409`), pasa a `FAILED_CONFLICT` para que el usuario corrija. |
| **Alta / edición de Consulta, Vacuna o nota clínica** | Permitido offline sobre animal ya sincronizado o creado en la misma cola ordenada. | Cola FIFO respetando orden padre → hijo (`Client` → `Animal` → `Service`). Fotos adjuntas se copian primero a `filesDir` y se suben cuando hay red. |
| **Creación / reprogramación de Cita** | **Modo Online-First con borrador opcional**: por la regla de **anti-solapamiento estricto** (`BLOCKING_STATUSES`), se recomienda validar contra servidor en tiempo real. Si se permite crear sin red, queda marcada como `PENDING_CREATE` sin confirmación de slot. | Al sincronizar, si el slot fue ocupado en servidor (`409 Conflict`), no se sobrescribe: se marca `FAILED_CONFLICT` y se notifica al usuario elegir otro horario. |
| **Cobro (`PaymentRegister`) y emisión de Factura** | **Requiere conexión (Online-Only)** en Fase 1–4. | Evita desincronización de numeración fiscal (`InvoiceSerie`) y totales recalculados en servidor. |
| **Descuento de Stock (`StockMovement` / `StockBatch` FIFO)** | **Requiere conexión** para salidas/ventas definitivas; lectura de catálogo/stock disponible offline. | Garantiza consistencia de lotes FIFO entre múltiples usuarios de la clínica. |

---

## 5. Capacidades nativas Android

1. **WhatsApp para recordatorios de citas / vacunas**:
   - Replica `/whatsapp/` de MedVet usando `Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$phone?text=$encodedText"))`.
   - Manejo seguro de `ActivityNotFoundException` mostrando `Snackbar` si no hay app compatible.
2. **PDF y compartición (`FileProvider`)**:
   - Generación local con `android.graphics.pdf.PdfDocument` (resumen de historia clínica o comprobante) o descarga cacheada desde API en `context.filesDir/pdfs/`.
   - Exposición mediante `FileProvider` (`content://`) con `FLAG_GRANT_READ_URI_PERMISSION`, nunca `file://`.
3. **Adjuntos clínicos (exámenes / fotos de pacientes)**:
   - Selección con `ActivityResultContracts.PickVisualMedia` (sin pedir permisos de lectura global de galería).
   - Copia inmediata a `context.filesDir/attachments/` para que el archivo no se pierda si el usuario limpia la galería.
4. **Notificaciones locales**:
   - Canal para estado de sincronización con errores/conflictos y recordatorios locales vía `WorkManager`.
   - Solicitud en runtime de `POST_NOTIFICATIONS` en Android 13+ (API 33+) con degradación elegante si el usuario rechaza el permiso.

---

## 6. Seguridad móvil y variantes de compilación

- **Tokens JWT**: el par `access_token` + `refresh_token` se cifra con **Android Keystore** (`AES/GCM/NoPadding`, clave no exportable) antes de persistirse en DataStore. Nunca se guarda en `SharedPreferences` en texto plano ni en Room.
- **Autenticación transparente**:
  - `AuthInterceptor` inyecta `Authorization: Bearer <access_token>`.
  - `TokenAuthenticator` captura `401`, refresca una sola vez con `Mutex`/bloque sincronizado usando `/api/v1/auth/refresh`; si el refresh también falla (`401`), limpia la sesión local (sin borrar caché clínica no sensible o limpiando según política) y emite evento de navegación a `Login`.
- **Seguridad de red (`network_security_config.xml`)**:
  - `src/debug/res/xml/network_security_config.xml`: permite tráfico HTTP claro **exclusivamente** para `10.0.2.2` (emulador), `localhost` y red LAN de desarrollo.
  - `src/release/res/xml/network_security_config.xml`: **HTTPS estricto** (`cleartextTrafficPermitted="false"`), apuntando al dominio Railway HTTPS.
- **Build Variants**:
  - `debug`: `applicationIdSuffix ".debug"`, `BuildConfig.BASE_URL` configurable o apuntando a entorno local/staging, logging HTTP `BODY`.
  - `release`: `isMinifyEnabled = true`, `isShrinkResources = true` (**R8**), reglas `proguard-rules.pro` manteniendo modelos `@Serializable` y interfaces Retrofit, `signingConfig` leída desde `keystore.properties` (ignorado en `.gitignore`).
