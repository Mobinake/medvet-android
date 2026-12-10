# Contrato API REST v1 — `medvet-android`

Especificación de la API HTTP JSON expuesta por `server/` (FastAPI + PostgreSQL) para ser consumida por la app Android (Retrofit + `kotlinx.serialization`).

---

## 1. Convenciones globales

- **Base URL**:
  - Producción (Railway): `https://<dominio-railway>` (ver [`RAILWAY.md`](RAILWAY.md)).
  - Emulador Android local: `http://10.0.2.2:8000` (solo en build `debug`).
- **Prefijo versionado**: `/api/v1` (excepto `/health`, `/docs`, `/openapi.json`).
- **Formato de payloads**: JSON `snake_case`, UTF-8.
- **Fechas y horas**: ISO-8601 con offset/UTC explícito (`2026-12-09T18:00:00Z`). El backend almacena en UTC; la clínica opera por defecto en `America/Asuncion`.
- **Moneda**: enteros o decimales exactos según corresponda; Paraguay (`₲` Guaraníes) opera sin decimales efectivos en caja (`DECIMAL(12, 2)` en BD para compatibilidad general).
- **Autenticación**: `Authorization: Bearer <access_token>` (JWT HS256).
- **Idempotencia en mutaciones offline**: las peticiones `POST`/`PATCH` disparadas desde la cola offline incluirán cabecera `Idempotency-Key: <uuid-v4>` (planificado para Fase 1+).
- **Delta Sync**: los endpoints de listado paginado aceptarán `updated_since=<ISO-8601>` para descargar solo cambios recientes.

### Formato estándar de errores

```json
{
  "detail": "Descripción legible del error",
  "code": "CONFLICT_APPOINTMENT_OVERLAP"
}
```

| HTTP | Significado | Acción esperada en Android |
| :--- | :--- | :--- |
| `400` / `422` | Validación de esquema o regla de negocio inválida | Mostrar error de campo; si venía de cola sync, marcar `FAILED_CONFLICT`. |
| `401` | Token ausente, expirado o inválido | `TokenAuthenticator` intenta `/auth/refresh`; si falla, limpia sesión y va a Login. |
| `403` | Rol/permiso insuficiente | Mostrar aviso de permiso insuficiente. |
| `404` | Recurso inexistente | Remover caché obsoleta o informar al usuario. |
| `409` | Conflicto de estado/unicidad (ej. solapamiento de cita, cédula/microchip duplicado) | No reintentar automáticamente; marcar `FAILED_CONFLICT` para resolución humana. |
| `429` | Límite de intentos excedido (rate limit / lockout login) | Respetar espera antes de reintentar. |
| `503` | Servicio o PostgreSQL temporalmente no disponible | En `WorkManager`, devolver `Result.retry()` con backoff exponencial. |

---

## 2. Endpoints implementados (`server/`)

Estos endpoints **existen hoy y están probados** en `server/`:

| Método | Ruta | Auth | Descripción |
| :--- | :--- | :--- | :--- |
| `GET` | `/health` | Pública | Verifica salud de la app y conexión a PostgreSQL (`SELECT 1`). Devuelve `200` (`status: "ok"`, `database: "ok"`) o `503` (`status: "degraded"`, `database: "error"`). |
| `GET` | `/api/v1/info` | Pública | Metadatos del servidor: versión, entorno, `timezone`, `currency_symbol` y estado de módulos (`ready`, `skeleton`, `planned`). |
| `POST` | `/api/v1/auth/login` | Pública | Recibe `{ "username": "...", "password": "..." }` y devuelve `access_token`, `refresh_token`, `token_type: "bearer"`, `expires_in` y `user`. Bloquea con `429` tras 5 fallos en 30 min por `username + IP` (cabecera `Retry-After`). |
| `POST` | `/api/v1/auth/refresh` | Pública (refresh token) | Recibe `{ "refresh_token": "..." }`, rota el token y emite un nuevo par. Un refresh ya usado o revocado devuelve `401`. |
| `POST` | `/api/v1/auth/logout` | Bearer | Recibe `{ "refresh_token": "..." }` y revoca ese refresh token (`204`). |
| `POST` | `/api/v1/auth/change-password` | Bearer | Recibe `{ "current_password": "...", "new_password": "..." }`; revoca todos los refresh tokens del usuario (`204`). |
| `GET` | `/api/v1/auth/me` | Bearer | Devuelve el usuario autenticado (`id`, `username`, `email`, `full_name`, `role`, `is_active`) más `permissions`: la matriz RBAC del rol. |
| `GET` | `/api/v1/users` | Permiso `custom_user.view_user` | Listado paginado (`q`, `inactivos=1`, `limit`, `offset`) con `items`, `total`, `limit` y `offset`. |
| `POST` | `/api/v1/users` | Permiso `custom_user.add_user` | Alta de usuario. Email único case-insensitive, incluyendo cuentas inactivas. |
| `GET` | `/api/v1/users/{id}` | Permiso `custom_user.view_user` | Detalle de usuario (incluye `inactive_username`). |
| `PATCH` | `/api/v1/users/{id}` | Permiso `custom_user.change_user` | Edición parcial (`username`, `email`, `full_name`, `role`). |
| `DELETE` | `/api/v1/users/{id}` | Permiso `custom_user.change_user` | Soft-delete: guarda `inactive_username` y renombra el `username`. Bloquea la auto-desactivación (`409`). |
| `POST` | `/api/v1/users/{id}/activate` | Permiso `custom_user.change_user` | Reactivación: restaura el `username` original si sigue libre (`409` si no). |
| `POST` | `/api/v1/users/{id}/password` | Permiso `custom_user.change_user` | Cambio de clave por administrador; revoca las sesiones del usuario. |
| `GET` | `/api/v1/config/clinic` | Bearer | Configuración clínica global (`currency_symbol`, `pagination`, `document_footer`, `logo_url`). |
| `PATCH` | `/api/v1/config/clinic` | Permiso `configuration.change_page` | Actualiza la configuración clínica (parcial). |
| `GET` | `/api/v1/catalogs/species` | Bearer | Especies del catálogo (seed idempotente de base). |
| `POST` | `/api/v1/catalogs/species` | Permiso `animal.add_specie` | Alta de especie (`409` si el nombre existe). |
| `PATCH`/`DELETE` | `/api/v1/catalogs/species/{id}` | `animal.change_specie` / `animal.delete_specie` | Edición y borrado (cascada a razas/colores; `409` si hay animales). |
| `GET` | `/api/v1/catalogs/breeds` | Bearer | Razas, filtrables por `?specie_id=`. |
| `POST` | `/api/v1/catalogs/breeds` | Permiso `animal.add_breed` | Alta de raza por especie. |
| `GET` | `/api/v1/catalogs/colors` | Bearer | Colores, filtrables por `?specie_id=`. |
| `POST` | `/api/v1/catalogs/colors` | Permiso `animal.add_color` | Alta de color por especie. |
| `GET` | `/api/v1/clients` | Permiso `client.view_client` | Listado paginado con `q` (nombre, cédula, email, teléfono) y `updated_since`. |
| `POST` | `/api/v1/clients` | Permiso `client.add_client` | Alta con contactos anidados y `Idempotency-Key`; aviso no bloqueante `warnings: ["duplicate_name"]`. |
| `GET`/`PATCH`/`DELETE` | `/api/v1/clients/{id}` | `client.view_client` / `client.change_client` / `client.delete_client` | Detalle, edición (reemplaza contactos si se envían) y borrado (`409` si tiene animales). |
| `GET` | `/api/v1/clients/{id}/delete-check` | Permiso `client.view_client` | Conteo de dependencias antes de borrar. |
| `GET` | `/api/v1/clients/export.csv` | Permiso `client.view_client` | Export CSV `clientes.csv`. |
| `GET` | `/api/v1/animals` | Permiso `animal.view_animal` | Listado paginado con `q`, `owner_id` y `updated_since`. |
| `POST` | `/api/v1/animals` | Permiso `animal.add_animal` | Alta con FKs de catálogo (`422` si raza/color no pertenecen a la especie) e `Idempotency-Key`. |
| `GET`/`PATCH`/`DELETE` | `/api/v1/animals/{id}` | `animal.view_animal` / `animal.change_animal` / `animal.delete_animal` | Detalle, edición y borrado; el rol `veterinario` recibe `403` al borrar. |
| `GET` | `/api/v1/animals/{id}/delete-check` | Permiso `animal.view_animal` | Conteo de dependencias (`citas`, `total`). |
| `GET` | `/api/v1/appointments` | Permiso `appointment.view_appointment` | Listado con `date`, `view=day\|week` (semana de lunes a domingo), `status`, `professional_id`, `updated_since`, paginado; devuelve las citas que solapan el rango y `veterinario` solo ve las suyas. |
| `POST` | `/api/v1/appointments` | Permiso `appointment.add_appointment` | Alta; solapamiento con cita bloqueante (`pending`, `confirmed`, `in_consultation`, `attended`) devuelve `409` con `code: CONFLICT_APPOINTMENT_OVERLAP`. |
| `GET`/`PATCH` | `/api/v1/appointments/{id}` | `appointment.view_appointment` / `appointment.change_appointment` | Detalle y edición; una cita `attended` no se puede modificar (`409 APPOINTMENT_ATTENDED_LOCKED`). |
| `POST` | `/api/v1/appointments/{id}/transition` | Permiso `appointment.change_appointment` | Cambios de estado: `cancelled`/`no_show` no se reactivan (`APPOINTMENT_CLOSED`), `attended` exige consulta enlazada (`APPOINTMENT_REQUIRES_CONSULTATION`). |
| `DELETE` | `/api/v1/appointments/{id}` | Permiso `appointment.delete_appointment` | Siempre `200` con `result`: `deleted` si no tiene consulta; con consulta la marca `cancelled` y devuelve la cita. |
| `GET` | `/api/v1/appointments/pulse?date=` | Permiso `appointment.view_appointment` | Conteo por estado del día (citas que lo solapan) y próximas 8 citas bloqueantes no atendidas; `veterinario` solo ve las suyas. |
| `GET` | `/api/v1/dashboard/summary?date=` | Permiso `appointment.view_appointment` | KPIs del día (conteos, total, bloqueantes, cerradas); `veterinario` solo ve sus citas. |

### Matriz RBAC

Espejo de `medvet/custom_user` (`GRUPOS` + `PERMISOS_EXCLUIDOS`), servida en `GET /api/v1/auth/me` como codenames `<app>.<acción>_<modelo>`:

| Rol | Apps con permiso |
| :--- | :--- |
| `admin` | Todas (`admin` es superusuario). |
| `administracion` | `client`, `animal`, `appointment`, `services`, `payment`, `inventory`, `invoicing`, `custom_user`, `configuration` |
| `veterinario` | `animal`, `appointment`, `services` — **sin** `animal.delete_animal` |
| `recepcion` | `client`, `animal`, `appointment`, `services`, `payment` |

Un editor con rol `administracion` recibe `403` al intentar modificar cuentas con rol `admin`.


### Ejemplo `GET /api/v1/info`

```json
{
  "service": "medvet-android-api",
  "version": "0.1.0",
  "environment": "production",
  "timezone": "America/Asuncion",
  "currency_symbol": "₲",
  "modules": {
    "health": "ready",
    "auth": "ready",
    "clients": "skeleton",
    "animals": "skeleton",
    "appointments": "skeleton",
    "services": "planned",
    "payments": "planned",
    "inventory": "planned"
  }
}
```

---

## 3. Endpoints planificados (Fases 1 a 4)

Se implementarán de forma incremental con sus tests y migraciones Alembic correspondientes:

### Fase 3 — Servicios, Historia Clínica y Sync Offline
- `GET /api/v1/catalogs/consultation-types`, `/vaccine-types`, `/exam-names`
- `GET /api/v1/animals/{animal_id}/history` (línea temporal unificada: citas, consultas, vacunas, exámenes)
- `POST /api/v1/animals/{animal_id}/consultations` (con `appointment_id` opcional que marca la cita como `attended`)
- `POST /api/v1/animals/{animal_id}/vaccines` (calcula fecha de refuerzo si aplica)
- `POST /api/v1/animals/{animal_id}/exams` + subida de archivo adjunto (`multipart/form-data`)
- `GET /api/v1/sync/pull?updated_since=...` y `POST /api/v1/sync/push` (con `Idempotency-Key` y reporte por ítem `applied` / `conflict`).

### Fase 4 — Pagos e Inventario FIFO
- `GET /api/v1/payments/unpaid` (basado en la regla de pago derivado)
- `POST /api/v1/payments` (transacción atómica: recalcula `service_cost`, cuotas `1..6`, crea `PaymentRegister`, `Payment` y emite `Invoice` bajo `InvoiceSerie`)
- `GET /api/v1/inventory/products`, `/products/{id}/batches`
- `POST /api/v1/inventory/movements` (`entry`, `sale`, `adjustment`, `loss` consumiendo `StockBatch` por FIFO).