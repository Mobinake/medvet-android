# Contrato API REST v1 — `medvet-android`

Especificación de la API HTTP JSON expuesta por `server/` (FastAPI + PostgreSQL) y consumida por la app Android (Retrofit + `kotlinx.serialization`).

> **Fuente de verdad**: este documento se verifica contra el código de `server/app/api/v1/*.py`, `server/app/schemas/*.py`, `server/app/main.py` y `server/app/core/permissions.py` sobre `dev` con Fases 1–5 completas (incluye #103, #105–#108, #111–#114, #144, #145, #146, #147 y #149; 119 operaciones: `/health` + 118 bajo `/api/v1`). Si el código y este documento difieren, manda el código: abrí un issue en vez de asumir.

---

## 1. Convenciones globales

- **Base URL**:
  - Producción (Railway): `https://<dominio-railway>` (ver [`RAILWAY.md`](RAILWAY.md)).
  - Emulador Android local: `http://10.0.2.2:8000` (solo en build `debug`).
- **Prefijo versionado**: `/api/v1` (excepto `/health`, `/docs` y `/openapi.json`).
- **Formato de payloads**: JSON `snake_case`, UTF-8. Los adjuntos usan `multipart/form-data` y la descarga devuelve el archivo binario.
- **Fechas y horas**:
  - Campos `date` (día clínico): `YYYY-MM-DD` (`2026-12-09`).
  - Timestamps: UTC. La base guarda UTC; la clínica opera por defecto en `America/Asuncion`. Todos los timestamps expuestos (`ServiceOut.created_at`/`updated_at`, `ProductOut`, `BatchOut`, `MovementOut.date`, `PaymentRegisterOut.created_at`, `server_time`, versiones de sync) se serializan con sufijo `Z` (`2026-12-09T18:00:00.123456Z`), normalizados a UTC naive.
- **Moneda**: `NUMERIC(10, 2)` en precios de catálogo y `service_cost`; los importes salen como **string** con dos decimales (`"150000.00"`), también cuando el campo es nullable (`service_cost` puede ser `null`).
- **Autenticación**: `Authorization: Bearer <access_token>` (JWT HS256). Un token revocado (`token_version`) o un usuario inactivo devuelve `401`.
- **Idempotencia**:
  - Cabecera `Idempotency-Key` **opcional** en las mutaciones de `clients`, `animals`, `appointments` (POST/PATCH, `transition`, `attend`), en los POST clínicos de consultas, vacunas y exámenes, en las mutaciones de Fase 4 (`POST /api/v1/payments`, `PATCH /api/v1/payments/{id}`, `POST /api/v1/inventory/products`, `POST /api/v1/inventory/movements`) y en `POST/PATCH /api/v1/templates` y `POST/PATCH /api/v1/documents` (en la subida multipart la huella incluye el SHA-256 del archivo).
  - Cabecera `Idempotency-Key` **opcional** en las mutaciones de `clients`, `animals`, `appointments` (POST/PATCH, `transition`, `attend`), en los POST clínicos de consultas, vacunas y exámenes, en las mutaciones de Fase 4 (`POST /api/v1/payments`, `PATCH /api/v1/payments/{id}`, `POST /api/v1/inventory/products` y `POST /api/v1/inventory/movements`) y en `POST /api/v1/emails/send`.
  - **Obligatoria** en `POST /api/v1/sync/push`; el resto de endpoints la ignora.
  - Clave vacía, solo espacios o de más de 64 caracteres → `422`. La misma clave con **otro cuerpo** en la misma ruta y usuario → `409`. Repetir clave + mismo cuerpo devuelve la respuesta original sin reaplicar.
- **Delta sync**: `POST /api/v1/sync/pull` con `since` (y opcionalmente `limit`/`cursor`) para consultas, vacunas y exámenes. Los listados de clientes, animales y citas aceptan `updated_since=<ISO-8601>`.

### Formato estándar de errores

```json
{
  "detail": "Descripción legible del error",
  "code": "APPOINTMENT_CLOSED"
}
```

`code` solo aparece en errores de dominio (`DomainError`); los `HTTPException` simples devuelven únicamente `detail`.

| HTTP | Significado | Acción esperada en Android |
| :--- | :--- | :--- |
| `400` / `422` | Validación de esquema o regla de negocio inválida | Mostrar error de campo; si venía de cola sync, marcar `FAILED_CONFLICT`. |
| `401` | Token ausente, expirado, revocado o usuario inactivo | `TokenAuthenticator` intenta `/auth/refresh`; si falla, limpia sesión y va a Login. |
| `403` | Rol/permiso insuficiente | Mostrar aviso de permiso insuficiente. |
| `404` | Recurso inexistente (o cita de otro profesional) | Remover caché obsoleta o informar al usuario. |
| `409` | Conflicto de estado/unicidad (solapamiento, cita cerrada, cédula/microchip duplicado, `Idempotency-Key` reutilizada) | No reintentar automáticamente; marcar `FAILED_CONFLICT` para resolución humana. |
| `413` | Adjunto mayor a 5 MB o documento mayor a 10 MB | Avisar y pedir otro archivo. |
| `429` | Límite de intentos excedido (lockout de login) | Respetar `Retry-After` antes de reintentar. |
| `502` | El servidor SMTP rechazó la conexión, las credenciales o el envío (`POST /config/clinic/test-smtp`) | Revisar la configuración SMTP en el servidor; no reintentar en bucle. |
| `503` | Servicio o PostgreSQL temporalmente no disponible | En `WorkManager`, devolver `Result.retry()` con backoff exponencial. |

Códigos de dominio (`code` en el JSON de error):

| `code` | HTTP | Origen |
| :--- | :---: | :--- |
| `CONFLICT_APPOINTMENT_OVERLAP` | `409` | Solapamiento de citas bloqueantes |
| `APPOINTMENT_ATTENDED_LOCKED` | `409` | Editar/transicionar/eliminar una cita ya atendida |
| `APPOINTMENT_CLOSED` | `409` | Reactivar una cita `cancelled`/`no_show` |
| `APPOINTMENT_REQUIRES_CONSULTATION` | `409` | Marcar `attended` sin consulta enlazada |
| `PAYMENT_INVALID` | `422` | Cobro inválido (montos, cuotas, campos no editables) |
| `PAYMENT_ALREADY_SETTLED` | `409` | Servicio ya cobrado/facturado |
| `INVOICING_NO_SERIE` | `409` | Sin serie de facturación activa y vigente |
| `INVOICING_NUMBER_REGRESSION` | `422` | `PATCH /invoicing/series/{id}` intenta retroceder `current_number` |
| `INVOICING_SERIE_IN_USE` | `409` | Borrar una serie con facturas emitidas |
| `INVALID_STOCK_MOVEMENT` | `422` | Signo/tipo de movimiento o lote inválido (incluye `stock_quantity` en PATCH de producto) |
| `INSUFFICIENT_STOCK` | `409` | Consumo FIFO insuficiente |
| `LOT_REQUIRED` | `422` | Entrada de producto trazado sin `lot_number` |
| `TEMPLATE_INVALID` | `422` | Plantilla con `kind`/`text` incompatibles o render de una plantilla no `text` |
| `DOCUMENT_INVALID` | `422` | Alcance, plantilla, extensión, MIME o contenido del archivo inválidos |
| `DOCUMENT_TOO_LARGE` | `413` | Documento mayor a 10 MB |
| `SMTP_NOT_CONFIGURED` | `409` | `POST /config/clinic/test-smtp` o `POST /emails/send` sin `smtp_host`/`smtp_from_email` |
| `SMTP_SEND_FAILED` | `502` | `POST /config/clinic/test-smtp` con entrega fallida (detalle sanitizado, sin credenciales) |
| `INVALID_CSV_REPORT` | `400` | Reporte desconocido en `/api/v1/finance/csv/{report}/{year}` |
| `SIGNUP_CLOSED` | `403` | `POST /api/v1/auth/signup` con al menos un usuario existente |

---

## 2. Inventario de endpoints implementados

**119 operaciones**: `GET /health` + **118 rutas bajo `/api/v1`**. Todos existen literalmente en los routers de `server/app/api/v1/` (verificado con el recuento de decoradores `@router.<verbo>` de `server/app/api/v1/*.py` = 118 y `GET /health` fuera de él; el inventario de §6 detalla el registro).

`Permiso` = codename evaluado por `require_permission`/`require_any_permission`. **`Bearer`** significa solo JWT válido, sin permiso específico.

### 2.1 Meta y salud

| Método | Ruta | Permiso | Request | Response |
| :--- | :--- | :--- | :--- | :--- |
| `GET` | `/health` | Pública | — | `200 HealthOut {status, database}` o `503 {status:"degraded", database:"error"}` (hace `SELECT 1`). |
| `GET` | `/api/v1/info` | Pública | — | `ApiInfoOut {service, version, environment, timezone, currency_symbol, modules}`. |

### 2.2 Autenticación

| Método | Ruta | Permiso | Request | Response |
| :--- | :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/auth/login` | Pública | `{username, password}` | `TokenResponse {access_token, refresh_token, token_type:"bearer", expires_in, user}`. Bloqueo `429` + `Retry-After` tras 5 fallos en 30 min por `username + IP`. |
| `POST` | `/api/v1/auth/refresh` | Pública (refresh token) | `{refresh_token}` | Nuevo `TokenResponse`; rota el refresh (el anterior queda revocado). Refresh inválido/usado → `401`. |
| `POST` | `/api/v1/auth/logout` | Bearer | `{refresh_token}` | `204`. Revoca ese refresh **e invalida los access tokens vigentes** (`token_version++`). |
| `POST` | `/api/v1/auth/change-password` | Bearer | `{current_password, new_password}` (8–128) | `204`. Revoca todos los refresh tokens y sube `token_version`. `400` si la actual no coincide o es igual a la nueva. |
| `GET` | `/api/v1/auth/me` | Bearer | — | `MeOut {id, username, email, full_name, role, is_active, permissions[]}` con los codenames canónicos del rol. |
| `GET` | `/api/v1/auth/signup/status` | Pública | — | `200 {signup_open: bool}`: `true` solo si no existe ningún usuario (incluye inactivos). |
| `POST` | `/api/v1/auth/signup` | Pública (solo con signup abierto) | `{username, password (8–128), email?, full_name?, clinic_name}` | `201 TokenResponse`. Crea el primer usuario `admin`, guarda `clinic_name` en `ClinicConfig` y emite access + refresh. Bajo lock `SELECT ... FOR UPDATE` de la fila única de `ClinicConfig`; si ya existe cualquier usuario → `403 SIGNUP_CLOSED`. |

### 2.3 Usuarios

| Método | Ruta | Permiso | Request / notas | Response |
| :--- | :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/users` | `custom_user.view_user` | `q`, `inactivos=0\|1`, `limit` (50, 1–200), `offset` | `UserListOut {items, total, limit, offset}` |
| `POST` | `/api/v1/users` | `custom_user.add_user` | `{username, password, email?, full_name, role}` | `201 UserAdminOut` |
| `GET` | `/api/v1/users/{id}` | `custom_user.view_user` | — | `UserAdminOut` (incluye `inactive_username`) |
| `PATCH` | `/api/v1/users/{id}` | `custom_user.change_user` | `{username?, email?, full_name?, role?}` | `UserAdminOut` |
| `DELETE` | `/api/v1/users/{id}` | `custom_user.change_user` | Soft-delete: guarda `inactive_username`, renombra el `username`, revoca sesiones | `204`; `409` auto-desactivación o ya inactivo |
| `POST` | `/api/v1/users/{id}/activate` | `custom_user.change_user` | — | `200 UserAdminOut`; `409` si el username original ya está tomado |
| `POST` | `/api/v1/users/{id}/password` | `custom_user.change_user` | `{new_password}` | `204`; revoca sesiones del usuario |

Un editor con rol `administracion` no puede gestionar cuentas `admin` (`403`) ni cambiar roles (`403`).

### 2.4 Configuración clínica

| Método | Ruta | Permiso | Request | Response |
| :--- | :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/config/clinic` | Bearer | — | `ClinicConfigOut {clinic_name, currency_symbol, pagination, document_footer, logo_url, commercial_name, legal_name, tax_id, address, phone, whatsapp, contact_email, bank_name, bank_account_name, bank_account_number, bank_iban, bank_alias, smtp_host, smtp_port, smtp_encryption, smtp_user, smtp_password_configured, smtp_from_email, smtp_reply_to_email}` |
| `PATCH` | `/api/v1/config/clinic` | `configuration.change_page` | Cualquier subconjunto del anterior (`clinic_name` 1–150, `currency_symbol` 1–8, `pagination` 1–100, `document_footer` ≤2000, `logo_url` ≤500; perfil: `commercial_name` ≤150, `legal_name` ≤180, `tax_id` ≤40, `address` ≤255, `phone` ≤40, `whatsapp` ≤40, `contact_email` ≤254 con formato de email si no está vacío, `bank_name` ≤180, `bank_account_name` ≤180, `bank_account_number` ≤60, `bank_iban` ≤40, `bank_alias` ≤100; se recortan espacios y `""` limpia; SMTP: `smtp_host` ≤255, `smtp_port` 1–65535, `smtp_encryption ∈ {none,starttls,tls}`, `smtp_user` ≤255, `smtp_password` ≤255, `smtp_from_email`/`smtp_reply_to_email` ≤320) | `ClinicConfigOut`; nunca devuelve `smtp_password` |
| `POST` | `/api/v1/config/clinic/test-smtp` | `configuration.change_page` (solo `admin`/`administracion`) | `{to_email?}` (cuerpo opcional; sin destinatario usa `smtp_from_email`) | `200 {status: "sent"}`; `409 SMTP_NOT_CONFIGURED`; `502 SMTP_SEND_FAILED` (error sanitizado, sin credenciales) |

- La contraseña SMTP se guarda cifrada con Fernet (clave derivada de `SECRET_KEY`) en `clinic_config.smtp_password_encrypted`; `GET`/`PATCH` solo exponen `smtp_password_configured: bool`. En `PATCH`, `smtp_password` no vacía reemplaza la contraseña y `""` la borra; `null` en `smtp_host`, `smtp_port`, `smtp_user`, `smtp_from_email`, `smtp_reply_to_email` y `logo_url` limpia el campo.
- `GET` y `PATCH` de `/config/clinic` siguen abiertos a cualquier usuario autenticado (lectura) y a `configuration.change_page` (escritura). `test-smtp` registra un `EmailLog` con `kind: "test"` (enviado o fallido).

`clinic_name` es el nombre de la clínica cargado en el signup inicial. `commercial_name` es el nombre comercial visible (encabezado de PDF y firma de WhatsApp; si está vacío se usa `legal_name`); `legal_name`/`tax_id` son los datos fiscales (razón social/RUC); `bank_*` son los datos de transferencia/alias. El encabezado/pie de PDF se renderiza en Android con estos campos (`document_footer` y `logo_url` se conservan) y la firma de la clínica se agrega a los mensajes de `GET /api/v1/reminders/whatsapp` cuando hay nombre o teléfono/WhatsApp configurados.

### 2.5 Catálogos

| Método | Ruta | Permiso | Notas |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/catalogs/species` | Bearer | Lista ordenada por nombre. |
| `POST` | `/api/v1/catalogs/species` | `animal.add_specie` | `{name}`; `409` si el nombre existe. |
| `PATCH` | `/api/v1/catalogs/species/{id}` | `animal.change_specie` | `{name}`; `409` duplicado. |
| `DELETE` | `/api/v1/catalogs/species/{id}` | `animal.delete_specie` | `204`; `409` si hay animales de esa especie. |
| `GET` | `/api/v1/catalogs/breeds` | Bearer | Filtro opcional `?specie_id=`. |
| `POST` | `/api/v1/catalogs/breeds` | `animal.add_breed` | `{name, specie_id}`; `422` especie inexistente, `409` duplicado. |
| `GET` | `/api/v1/catalogs/colors` | Bearer | Filtro opcional `?specie_id=`. |
| `POST` | `/api/v1/catalogs/colors` | `animal.add_color` | `{name, specie_id}`. |
| `GET` | `/api/v1/catalogs/consultation-types` | Bearer | `[{id, name, price}]` (precio string). |
| `POST` | `/api/v1/catalogs/consultation-types` | `services.add_consultationtype` | `{name, price}`; `201`. |
| `GET` | `/api/v1/catalogs/vaccine-types` | Bearer | Filtro opcional `?specie_id=` (filtra `vaccine_for_id`). |
| `POST` | `/api/v1/catalogs/vaccine-types` | `services.add_vaccinetype` | `{name, price, vaccine_for_id?, booster_frequency}`; `booster_frequency ∈ {15d,30d,1y,daily,custom}` (default `custom`). |
| `GET` | `/api/v1/catalogs/exam-categories` | Bearer | `[{id, name}]` |
| `POST` | `/api/v1/catalogs/exam-categories` | `services.add_examcategory` | `{name}` |
| `GET` | `/api/v1/catalogs/exam-names` | Bearer | Filtro opcional `?category_id=`. |
| `POST` | `/api/v1/catalogs/exam-names` | `services.add_examname` | `{name, price, category_id}`; `422` categoría inexistente. |

> El nombre exacto de los permisos de catálogo clínico no lleva guion bajo entre modelo y tipo: `add_consultationtype`, `add_vaccinetype`, `add_examcategory`, `add_examname`.
>
> El ABM de catálogos globales (`species`, `breeds`, `colors`) queda reservado a `admin` y `administracion`: `veterinario` y `recepcion` reciben `403` en `POST`/`PATCH`/`DELETE`. El alta de catálogos clínicos (`services.add_*`) sí está habilitada para `veterinario`; `recepcion` solo tiene lectura (`services.view_*`).

### 2.6 Clientes

| Método | Ruta | Permiso | Notas |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/clients` | `client.view_client` | `q` (nombre, cédula, email, teléfono, celular), `updated_since`, `limit` (50, 1–200), `offset`. Devuelve `items/total/limit/offset`. |
| `POST` | `/api/v1/clients` | `client.add_client` | `ClientIn` con `contacts[]` anidados; `Idempotency-Key` opcional; `409` cédula duplicada; aviso no bloqueante `warnings: ["duplicate_name"]`. `201 ClientWriteOut`. |
| `GET` | `/api/v1/clients/{id}` | `client.view_client` | `ClientOut` con contactos. |
| `PATCH` | `/api/v1/clients/{id}` | `client.change_client` | Parcial; si se envía `contacts` **reemplaza** la lista completa; `Idempotency-Key` opcional; `null` en columnas NOT NULL → `422`. |
| `GET` | `/api/v1/clients/{id}/delete-check` | `client.view_client` | `{animales, total}` |
| `DELETE` | `/api/v1/clients/{id}` | `client.delete_client` | `204`; `409` si tiene animales. |
| `GET` | `/api/v1/clients/export.csv` | `client.view_client` | CSV `clientes.csv` (UTF-8 con BOM; celdas con prefijo de fórmula se escapan). |

### 2.7 Animales

| Método | Ruta | Permiso | Notas |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/animals` | `animal.view_animal` | `q` (nombre/microchip), `owner_id`, `updated_since`, `limit` (50, 1–200), `offset`. |
| `POST` | `/api/v1/animals` | `animal.add_animal` | `AnimalIn`; `422` si raza/color no pertenecen a la especie; `409` microchip duplicado; `Idempotency-Key` opcional. |
| `GET` | `/api/v1/animals/{id}` | `animal.view_animal` | `AnimalOut` con `specie_name`, `breed_name`, `color_name`. |
| `PATCH` | `/api/v1/animals/{id}` | `animal.change_animal` | Parcial; `null` en campos obligatorios → `422`; `Idempotency-Key` opcional. |
| `GET` | `/api/v1/animals/{id}/delete-check` | `animal.view_animal` | `{citas, total}` |
| `DELETE` | `/api/v1/animals/{id}` | `animal.delete_animal` | `204`; `409` si tiene citas; el rol `veterinario` recibe `403`. |

### 2.8 Servicios clínicos (Fase 3)

| Método | Ruta | Permiso | Request | Response |
| :--- | :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/animals/{animal_id}/consultations` | `services.view_consultation` | — | `[ConsultationOut]` por `date DESC, id DESC`. |
| `POST` | `/api/v1/animals/{animal_id}/consultations` | `services.add_consultation` | `ConsultationIn`; `Idempotency-Key` opcional | `201 ConsultationOut`. Con `appointment_id` enlaza y atiende la cita (ver §2.12). |
| `GET` | `/api/v1/animals/{animal_id}/vaccines` | `services.view_vaccine` | — | `[VaccineOut]` por `date DESC, id DESC`. |
| `POST` | `/api/v1/animals/{animal_id}/vaccines` | `services.add_vaccine` | `VaccineIn`; `Idempotency-Key` opcional | `201 VaccineOut`. Costo y refuerzo autoritativos del servidor. |
| `GET` | `/api/v1/animals/{animal_id}/exams` | `services.view_exam` | — | `[ExamOut]` por `date DESC, id DESC`. |
| `POST` | `/api/v1/animals/{animal_id}/exams` | `services.add_exam` | `ExamIn`; `Idempotency-Key` opcional | `201 ExamOut`. |
| `GET` | `/api/v1/animals/{animal_id}/timeline` | Cualquiera de `services.view_consultation`, `services.view_vaccine`, `services.view_exam` | — | `[TimelineItemOut]` (consultas, vacunas y exámenes unificados). |
| `GET` | `/api/v1/vaccines/boosters` | `services.view_vaccine` | `days` (30, 0–3650), `overdue` (false) | `[BoosterOut]` de animales vivos. |
| `POST` | `/api/v1/exams/{exam_id}/attachment` | `services.add_exam` | `multipart/form-data`, campo `file` | `201 {attachment_name, attachment_url}`. |
| `GET` | `/api/v1/exams/{exam_id}/attachment` | `services.view_exam` | — | Archivo binario; `404` si el examen no tiene adjunto o el archivo no está. |

#### `ConsultationIn` / `ConsultationOut`

```
consultation_type_id: int ≥1          consultation_type_id, consultation_type_name
date: date? (default: hoy local)      date: date
appointment_id: int? ≥1               appointment_id: int|null
title: str ≤255 (default "")
temperature: decimal? 20.0–45.0 °C    temperature: string "38.5"|null
bodyweight: decimal? 0.01–999.00 kg   bodyweight: string "12.30"|null
body_condition: ""|"0".."4"           body_condition: str
hydration ≤25, mucous_membrane ≤10, palpable_thyroid ≤10, palpable_thyroid_note ≤255,
auscultation ≤10, auscultation_note ≤255, abdominal_palpation ≤10,
abdominal_palpation_note ≤255, additional_findings, indications
                                      id, animal_id, service_type:"consultation",
                                      service_cost: string|null, paid: bool,
                                      created_at, updated_at
```

- `service_cost` se congela desde `consultation_types.price`; el cliente no lo envía.
- **Con `appointment_id` la cita queda `attended` y enlazada en la misma transacción** (ver §3.1): `422` si la cita está `cancelled`/`no_show`, ya `attended`, no existe o es de otro animal; `409` si otra consulta ya la tiene enlazada (incluye la carrera contra el índice único `ux_consultations_appointment_id`).

#### `VaccineIn` / `VaccineOut`

```
vaccine_type_id: int ≥1               vaccine_type_id, vaccine_type_name
date: date? (default hoy local)       date
vaccine_in_consultation_id: int?      vaccine_in_consultation_id: int|null
lot: str ≤255 (default "")
booster: date? (solo con frecuencia "custom")
booster_frequency: str? ("15d","30d","1y","daily","custom")
note: str
                                      id, animal_id, service_type:"vaccine",
                                      service_cost, paid, booster, booster_frequency,
                                      created_at, updated_at
```

- `service_cost` = `vaccine_types.price`; `booster` se calcula con la frecuencia del tipo (o la enviada) y **no puede ser anterior a la aplicación** (`422`).
- `422` si el tipo está atado a otra especie (`vaccine_for_id`) o si la consulta vinculada no existe / es de otro animal.

#### `ExamIn` / `ExamOut`

```
exam_name_ids: [int] (≥1, deduplicado)   exam_names: [{id, name, price}]
exam_type: "collect"|"request"|"annex"   exam_type
exam_in_consultation_id: int?            exam_in_consultation_id: int|null
date: date? (default hoy local)          date
note: str                                note
                                         attachment_name: str|null
                                         attachment_url: str|null
                                         id, animal_id, service_type:"exam",
                                         service_cost, paid, created_at, updated_at
```

- `service_cost` autoritativo: suma de `exam_names.price` para `collect`; **`0.00`** para `request` y `annex`.
- `422` con nombres inexistentes, lista vacía o consulta vinculada inválida.

#### `TimelineItemOut`

```
{kind: "consultation"|"vaccine"|"exam", id, date, title, detail, service_cost: string|null, paid: bool}
```

Orden descendente por `(date, id)`. `detail` es texto ya armado por el servidor (lote/refuerzo/nota, etiqueta del tipo de examen + nota).

#### `BoosterOut`

```
{vaccine_id, animal_id, animal_name, client_id, client_name,
 vaccine_type_name, booster: date, days_left: int}
```

Ventana: `booster <= hoy + days`; con `overdue=false` además `booster >= hoy`; con `overdue=true` incluye vencidos. Excluye animales fallecidos y vacunas sin refuerzo.

#### Adjuntos

- Extensiones: `pdf`, `jpg`, `jpeg`, `png`, `webp` (`422` si no).
- Tamaño máximo **5 MB** (`413` si se supera); archivo vacío → `422`.
- `attachment_url` = `/api/v1/exams/{exam_id}/attachment`.
- El POST reemplaza el adjunto anterior (borra el archivo previo solo después de que el commit en DB tiene éxito; si el commit falla, el archivo previo sigue en disco). El nombre saneado preserva la extensión aunque el original sea solo la extensión (`.pdf` → `archivo.pdf`).

### 2.9 Citas

| Método | Ruta | Permiso | Notas |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/appointments/pulse?date=` | `appointment.view_appointment` | `{date, counts{por estado}, next[AppointmentOut]}`: conteo del día (citas que lo solapan) + próximas 8 bloqueantes no atendidas ni en consulta. `veterinario` solo las propias o sin profesional asignado. |
| `GET` | `/api/v1/appointments` | `appointment.view_appointment` | `date`, `view=day\|week` (semana lunes–domingo del ancla), `status`, `professional_id`, `updated_since`, `limit` (100, 1–500), `offset`. `veterinario` solo las propias o sin profesional asignado. |
| `POST` | `/api/v1/appointments` | `appointment.add_appointment` | `AppointmentIn {animal_id, professional_id?, consultation_type_name, start_at, end_at, notes}`; `Idempotency-Key` opcional; `201`. |
| `GET` | `/api/v1/appointments/{id}` | `appointment.view_appointment` | `AppointmentOut`; cita de otro profesional → `404`. |
| `PATCH` | `/api/v1/appointments/{id}` | `appointment.change_appointment` | Parcial; `null` en NOT NULL → `422`; `409 APPOINTMENT_ATTENDED_LOCKED` si ya fue atendida; `Idempotency-Key` opcional. |
| `POST` | `/api/v1/appointments/{id}/transition` | `appointment.change_appointment` | `{status}`; `Idempotency-Key` opcional. Errores: `APPOINTMENT_ATTENDED_LOCKED`, `APPOINTMENT_CLOSED` (cancelada/no-show no se reactiva), `APPOINTMENT_REQUIRES_CONSULTATION` (`attended` sin consulta enlazada), solapamiento `CONFLICT_APPOINTMENT_OVERLAP`. |
| `POST` | `/api/v1/appointments/{id}/attend` | `services.add_consultation` | `ConsultationIn`; `Idempotency-Key` opcional; `200 AttendOut {appointment, consultation}`. |
| `DELETE` | `/api/v1/appointments/{id}` | `appointment.delete_appointment` | Siempre `200` con `{result: "deleted"\|"cancelled", appointment?}`: sin consulta borra; con consulta la marca `cancelled` y la devuelve. |

Reglas de agenda:
- `AppointmentIn` valida `end_at > start_at` y duración ≤ 24 h (`422`).
- Solapamiento bloqueante (`pending`, `confirmed`, `in_consultation`, `attended`) → `409` con `code: CONFLICT_APPOINTMENT_OVERLAP`. Se evalúan las citas del profesional indicado **y** las que no tienen profesional; si la cita nueva tampoco lleva `professional_id`, cualquier cita bloqueante del rango choca.
- `AppointmentOut {id, animal_id, professional_id, consultation_type_name, start_at, end_at, status, notes, consultation_id}`.
- Estados: `pending`, `confirmed`, `in_consultation`, `attended`, `cancelled`, `no_show`. Cerrados: `cancelled`, `no_show`.
- Un `veterinario` que pide una cita de otro profesional por ID recibe `404` (no se filtra su existencia); las citas sin profesional asignado sí son visibles para él.

### 2.10 Panel, búsqueda y recordatorios

| Método | Ruta | Permiso | Notas |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/dashboard/summary?date=` | `appointment.view_appointment` | `{date, counts, total, blocking, closed}` del día; `veterinario` solo las propias o sin profesional asignado. |
| `GET` | `/api/v1/search?q=` | Cualquiera de `client.view_client`, `animal.view_animal`, `appointment.view_appointment` | `q` ≤100 (vacío devuelve `q:""` y listas vacías). `{q, clients[], animals[], appointments[]}`, 20 ítems máx. por sección (`SearchItemOut {id, type, label, subtitle}`). Cada sección solo se completa si el rol tiene su permiso; en citas, `veterinario` solo ve las propias o sin profesional asignado. |
| `GET` | `/api/v1/reminders/whatsapp` | `client.view_client` | `booster_days` (0), `unpaid_days` (30), ambos 0–3650. Ver §2.10.2. |

#### 2.10.1 Búsqueda global

- **Clientes**: `name`, `cedula`, `email` (no teléfono/celular).
- **Animales**: `name`, `microchip`, nombre/cédula del dueño, especie y raza.
- **Citas**: tipo de consulta, nombre/microchip del animal, nombre/cédula del dueño; si el término contiene `consulta|consult`, `vacuna|vacc` o `examen|exam`, se amplía a ese tipo.
- No busca consultas, vacunas ni exámenes (ver §5).

#### 2.10.2 `GET /api/v1/reminders/whatsapp`

```json
{
  "booster_days": 0,
  "unpaid_days": 30,
  "items": [{
    "owner_id": 1, "owner_name": "Ana", "phone": "595981123456",
    "link": "https://wa.me/595981123456?text=...",
    "message": "Hola, Ana. Tenés 1 refuerzo y 0 servicios impagos.\n- ...",
    "lines": ["Refuerzo de Antirrábica de Toby el 12/12/2026."],
    "boosters": 1, "unpaid": 0, "total": 1
  }],
  "boosters": 1, "unpaid": 0, "clients": 1, "with_phone": 1, "without_phone": 0
}
```

- **Refuerzos**: solo si el rol tiene `services.view_vaccinetype`; ventana `booster <= hoy + booster_days` (incluye vencidos, igual que `boosters?overdue=true`).
- **Impagos**: solo si el rol tiene `payment.view_paymentregister`; servicios clínicos con `service_cost > 0` y `date <= hoy - unpaid_days`.
- Solo animales vivos. Teléfono: primer contacto con celular, luego `cellphone`, luego `phone`; se normaliza con el código de país de la clínica.

### 2.11 Sincronización offline

| Método | Ruta | Permiso | Request | Response |
| :--- | :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/sync/pull` | Cualquiera de `services.view_consultation`, `services.view_vaccine`, `services.view_exam` | `{since?, animal_id?, limit?, cursor?}` | `{server_time, consultations[], vaccines[], exams[], next_cursor?}` (cada colección solo si el rol tiene su permiso de lectura) |
| `POST` | `/api/v1/sync/push` | Cabecera `Idempotency-Key` **obligatoria**; permiso de endpoint cualquiera de `services.add_*`/`services.change_*`; **cada operación valida el suyo** | `{operations: [SyncOperationIn]}` (1–200) | `200 {results: [SyncResultOut]}` |

#### `POST /api/v1/sync/pull`

```json
{ "since": "2026-12-01T00:00:00Z", "animal_id": 12, "limit": 200, "cursor": null }
```

- `limit` (1–1000) acota **cada colección** por separado, no el total; el orden es `(updated_at, id)`.
- `cursor` es opaco (base64url). Al enviarlo **se ignora `since`**: el cursor ya lleva el corte de la página anterior.
- `next_cursor` aparece **solo si queda otra página** en alguna colección; un cliente que no envía `limit`/`cursor` recibe el volcado completo, como antes.
- Cada colección se devuelve solo si el rol tiene su permiso de lectura (`services.view_consultation`, `services.view_vaccine`, `services.view_exam`); las no permitidas van vacías y no se consultan.
- `server_time` se captura antes de las tres consultas: lo que cambie durante la lectura entra en el próximo pull.
- `cursor` inválido → `422`.

#### `POST /api/v1/sync/push`

```json
{
  "operations": [
    {
      "local_id": "7f1c...-uuid",
      "entity": "consultation",
      "op": "create",
      "animal_id": 12,
      "server_id": null,
      "payload": {
        "consultation_type_id": 3,
        "date": "2026-12-09",
        "title": "Control",
        "appointment_id": 55
      }
    },
    {
      "local_id": "9ab2...-uuid",
      "entity": "vaccine",
      "op": "update",
      "animal_id": 12,
      "server_id": 41,
      "payload": { "vaccine_type_id": 2, "date": "2026-12-09", "updated_at": "2026-12-09T18:00:00.000000Z" }
    }
  ]
}
```

- `entity ∈ {consultation, vaccine, exam}`, `op ∈ {create, update}`, `local_id` 1–120, `animal_id ≥1`, `server_id ≥1` **obligatorio en `update`**.
- **Costos autoritativos**: create y update recalculan `service_cost` desde el catálogo (`consultation_types.price`, `vaccine_types.price`, suma de `exam_names.price`; `0.00` en `request`/`annex`). Lo que mande el cliente en `service_cost` se ignora.
- **Timestamps del servidor**: en `create`, `created_at`/`updated_at` los pone el servidor; un `updated_at` del cliente en el payload se ignora.
- **Control de versión en `update`**: si el payload trae `updated_at` y no coincide con el del servidor → resultado `conflict` (no se aplica). Si no lo trae, se aplica.
- Validaciones por ítem: cita/consulta/tipo/especie inválidos, `server_id` de otro animal, examen pagado con cambios en la lista de exámenes → `rejected` con `detail`. Para `veterinario`, una cita de otro profesional también se rechaza (misma regla de visibilidad que `POST /appointments/{id}/attend`).
- **Todo el lote es una transacción**. Un `IntegrityError` real (carrera) revierte el lote y devuelve `409`; el reintento con la misma `Idempotency-Key` vuelve a aplicar.
- Respuesta por ítem: `{local_id, status: "applied"|"conflict"|"rejected", server_id?, detail?}`. `200` incluso con ítems rechazados.
- Permiso insuficiente por operación → ese ítem `rejected` (`"Permiso insuficiente: <codename>."`), no un `403` global.

### 2.12 Atender una cita creando la consulta

`POST /api/v1/appointments/{id}/attend` y `POST /api/v1/animals/{animal_id}/consultations` con `appointment_id` hacen lo mismo de forma atómica: crean la consulta, setean `appointment.consultation_id` y pasan la cita a `attended` en la misma transacción. El índice único `ux_consultations_appointment_id` (migración `0008`) impide más de una consulta por cita.

Rechazos:

| Situación | HTTP | `code` / detalle |
| :--- | :--- | :--- |
| Cita `cancelled` o `no_show` | `422` | "La cita está {status}: no se puede asociar una consulta." |
| Cita ya `attended` | `422` (POST consulta) / `409` (attend) | "La cita ya fue atendida." |
| Otra consulta ya enlazada | `409` | "La cita ya tiene una consulta asociada." (en `attend`: "No se pudo atender la cita: ya tiene una consulta asociada." si gana la carrera) |
| Cita inexistente / de otro animal / de otro profesional (veterinario) | `422` (POST consulta) / `404` (attend) | "La cita indicada no existe." / "Cita inexistente." |
| `attend` con `appointment_id` distinto en el body | `422` | "La consulta no puede enlazarse a otra cita." |

`transition` a `attended` **no** crea la consulta: exige que ya exista una enlazada (`409 APPOINTMENT_REQUIRES_CONSULTATION`).

### 2.13 Pagos y facturación (Fase 4)

| Método | Ruta | Permiso | Notas |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/payments/unpaid` | `payment.view_paymentregister` | `date_from`, `date_to`, `client_id`, `limit` (500, 1–500), `offset` → `[UnpaidServiceOut]`. |
| `POST` | `/api/v1/payments` | `payment.add_paymentregister` | `PaymentIn {service_ids[], installment 1..6, discount_or_increase?, adjustments[{description, amount}]?, note, payments[{payment_method_id, date, amount?, reference?}]}`; `Idempotency-Key` opcional; `201 PaymentRegisterOut`. |
| `GET` | `/api/v1/payments/{id}` | `payment.view_paymentregister` | `PaymentRegisterOut`. |
| `PATCH` | `/api/v1/payments/{id}` | `payment.change_paymentregister` | Sólo `note` y pagos pendientes (`payments[]`, con `amount` libre o sin él para la próxima cuota fija); ajustes e importes del cobro son inmutables y cualquier campo extra (`total`, `installment`, `adjustments`, …) → `422 PAYMENT_INVALID`. `Idempotency-Key` opcional: un reintento con la misma clave y cuerpo devuelve el `200` original sin agregar otro pago. |
| `GET` | `/api/v1/payment-methods` | `payment.view_paymentmethod` | `[PaymentMethodOut]`. |
| `POST` | `/api/v1/payment-methods` | `payment.add_paymentmethod` | `{name}`; `201`. |
| `GET` | `/api/v1/invoicing/series` | `invoicing.view_invoiceserie` | `[InvoiceSerieOut]`. |
| `POST` | `/api/v1/invoicing/series` | `invoicing.add_invoiceserie` | `InvoiceSerieIn {timbrado, serie, name, start_number, current_number?, valid_from, valid_until, active?}`; `created_by_id` lo pone el servidor con el usuario autenticado. |
| `GET` | `/api/v1/invoicing/series/{id}` | `invoicing.view_invoiceserie` | `InvoiceSerieOut`. |
| `PATCH` | `/api/v1/invoicing/series/{id}` | `invoicing.change_invoiceserie` | Parcial (`InvoiceSeriePatch`). Los campos `timbrado`, `serie`, `name`, `start_number`, `current_number`, `valid_from`, `valid_until` y `active` están en `SERIE_NO_NULLABLES`: enviarlos en `null` → `422` con detalle `El campo {campo} no puede ser nulo.`. Retroceder `current_number` → `422 INVOICING_NUMBER_REGRESSION`. `current_number < start_number` o `valid_from > valid_until` → `422`. `timbrado` duplicado → `409`. |
| `DELETE` | `/api/v1/invoicing/series/{id}` | `invoicing.delete_invoiceserie` | `204`; con facturas emitidas → `409 INVOICING_SERIE_IN_USE`. |
| `GET` | `/api/v1/invoicing/invoices` | `invoicing.view_invoice` | `client_id`, `serie_id`, `date_from`, `date_to`, `search`, `limit`, `offset` → `[InvoiceOut]`. |
| `GET` | `/api/v1/invoicing/invoices/{id}` | `invoicing.view_invoice` | `InvoiceOut {…, lines[]}`. |
| `GET` | `/api/v1/invoicing/invoices/export` | `invoicing.view_invoice` | CSV UTF-8 con BOM, mismos filtros; celdas con prefijo de fórmula se escapan (`'`). |

Reglas de cobro (paridad `payment/views.py::payment_new`):

- **`paid` es derivado, nunca se escribe**: con cobro → `fully_paid` (suma real cubierta por los `Payment` ≥ `total`; las filas legadas sin `amount` conservan la regla de cuotas registradas ≥ `installment`); sin cobro → `True` si hay factura o si `service_cost == 0`; `service_cost` NULL → `False`. `Service.unpaid_qs()` replica la regla en ORM: sin cobro y costo NULL o ≠ 0 y sin factura, o con cobro con saldo pendiente real.
- **Abonos parciales y cuotas fijas**: `Payment.amount` es opcional en el request. Sin `amount` se conserva la cuota fija 1x..6x (el importe se calcula en servidor desde `installment_values` por posición y no se pueden superar las `installment` cuotas). Con `amount` es un abono de monto libre: se valida en `Decimal` que sea > 0 y que la suma cubierta (pagos existentes + nuevos) sea ≤ saldo pendiente (`422 PAYMENT_INVALID` si se supera). `reference` es texto libre opcional.
- **`POST /payments` es atómico**: `SELECT FOR UPDATE` sobre los servicios, todos del mismo cliente (`422 PAYMENT_INVALID`), ninguno ya cobrado/facturado (`409 PAYMENT_ALREADY_SETTLED`), total recalculado en servidor (`service_cost` congelado) más `discount_or_increase` legado y la suma de `adjustments`; `|discount_or_increase| <= total` si no hay ajustes, `total_final >= 0` (`422 PAYMENT_INVALID`), cuotas 1..6 con el residuo en la última (`installment_values` suma exactamente el total).
- **Ajustes granulares**: `adjustments[{description, amount}]` admite múltiples filas con signo (positivo = recargo, negativo = descuento); `amount != 0` y `description` no vacía (`422 PAYMENT_INVALID` para importe cero). Cada ajuste se expone en `PaymentRegisterOut.adjustments[]` y emite su propia `InvoiceLine` con esa descripción; `discount_or_increase` queda como agregado con signo del total de ajustes. Los ajustes sólo se crean en `POST` (inmutables después).
- **Serie vigente**: `active`, `valid_from <= hoy <= valid_until`. Sin serie → `409 INVOICING_NO_SERIE` y se revierte el cobro entero. Si la única serie vigente es el timbrado placeholder `00000000`, el cobro se registra sin factura (`invoice: null`, `invoice_pending_timbrado: true`). La serie se revalida bajo lock de fila al reservar el número: si otra transacción la desactivó, cambió su vigencia o la volvió placeholder, el cobro falla con `409 INVOICING_NO_SERIE` y no deja rastro.
- **Numeración**: `f"{serie}-{current_number:07d}"` reservado bajo lock de la fila de la serie; sólo avanza. El número es único **dentro de la serie** (`uq_invoices_serie_number`), así una renovación de timbrado con el mismo prefijo `serie` puede reiniciar el correlativo sin chocar con la serie anterior.
- **Factura**: una `InvoiceLine` por servicio (`{tipo} - {animal} - {fecha}`, cantidad 1), una línea por cada ajuste granular con su descripción e importe con signo, más la línea `Descuento/Recargo` si el `discount_or_increase` legado es distinto de 0; el medio de pago de la factura se deriva del método del primer pago.
- `PaymentRegisterOut {id, client_id, client_name, installment, discount_or_increase, adjustments[{id, description, amount}], total, paid_amount, pending_amount, installment_value, installment_values[], note, fully_paid, invoice?, invoice_pending_timbrado, payments[{id, payment_method_id, payment_method_name, date, amount, reference}], services[], created_at}`; importes como string con 2 decimales.
- `PATCH /payments/{id}` bloquea la cabecera con `SELECT FOR UPDATE`, relee los pagos con `populate_existing` y registra cuotas/abonos pendientes creando filas `Payment`; el cobro queda `fully_paid` cuando el saldo real cubierto alcanza el total. Un pago que supere el saldo pendiente → `422 PAYMENT_INVALID`.

### 2.14 Inventario (Fase 4)

| Método | Ruta | Permiso | Notas |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/inventory/categories` | `inventory.view_category` | `[CategoryOut {id, name, description}]`. |
| `POST` | `/api/v1/inventory/categories` | `inventory.add_category` | `{name, description?}`; `201`. |
| `PATCH` | `/api/v1/inventory/categories/{id}` | `inventory.change_category` | `{name, description?}` (PATCH reemplaza ambos). |
| `DELETE` | `/api/v1/inventory/categories/{id}` | `inventory.delete_category` | `204`; con productos → `409`. |
| `GET` | `/api/v1/inventory/units` | `inventory.view_unit` | `[UnitOut {id, name}]`. |
| `POST` | `/api/v1/inventory/units` | `inventory.add_unit` | `{name}`; `201`. |
| `PATCH` | `/api/v1/inventory/units/{id}` | `inventory.change_unit` | `{name}`. |
| `DELETE` | `/api/v1/inventory/units/{id}` | `inventory.delete_unit` | `204`; con productos → `409`. |
| `GET` | `/api/v1/inventory/products` | `inventory.view_product` | `q` (escapa `%` y `_` como literales), `active` (default `true`), `category_id`, `limit` (default `100`, 1–500), `offset` → `[ProductOut]`. |
| `POST` | `/api/v1/inventory/products` | `inventory.add_product` | `ProductIn {name, category_id, unit_id, description?, cost_price, sale_price, stock_quantity?, min_stock, barcode?, is_medication}`; el stock inicial se acepta solo en el alta. `Idempotency-Key` opcional; `409` si el barcode ya está activo. |
| `GET` | `/api/v1/inventory/products/{id}` | `inventory.view_product` | `ProductDetailOut {product, batches[] (solo cantidad > 0), movements[] (últimos 50)}`. |
| `PATCH` | `/api/v1/inventory/products/{id}` | `inventory.change_product` | `stock_quantity` → `422 INVALID_STOCK_MOVEMENT` (el stock solo cambia por movimientos); `active=false` es la baja lógica. |
| `DELETE` | `/api/v1/inventory/products/{id}` | `inventory.delete_product` | `204`; con movimientos o lotes → `409` (usar `active=false`). |
| `POST` | `/api/v1/inventory/movements` | `inventory.add_stockmovement` | `MovementIn {product_id, quantity, movement_type entry\|sale\|adjustment\|loss, reference?, note?, lot_number?, expiry_date?}`; `201 MovementOut`. `Idempotency-Key` opcional. |
| `GET` | `/api/v1/inventory/alerts` | `inventory.view_product` | `{low_stock[], expiring_batches[]}`: bajo `min_stock` y lotes que vencen en < 30 días. |
| `GET` | `/api/v1/inventory/products/export` | `inventory.view_product` | CSV UTF-8 con BOM; mismos filtros que el listado. |

Reglas de movimientos (paridad `inventory/models.py::StockBatch.apply_movement`):

- El signo se valida contra el tipo: `entry` positivo, `sale`/`loss` negativo, `adjustment` distinto de cero → `422 INVALID_STOCK_MOVEMENT`.
- Un producto con `active=false` no admite movimientos → `422 INVALID_STOCK_MOVEMENT`.
- **FIFO**: el consumo ordena los lotes por `(expiry_date NULLS LAST, created_at, id)`. En `sale` los lotes vencidos no se despachan y `lot_number` no se admite (`422 INVALID_STOCK_MOVEMENT`: la venta siempre es FIFO); si los consumibles no alcanzan → `409 INSUFFICIENT_STOCK`.
- **Lote puntual en salidas**: en `loss` y `adjustment` negativo, si se envía `lot_number` se descuenta de ese lote (debe existir → `422 INVALID_STOCK_MOVEMENT` y tener stock suficiente → `409 INSUFFICIENT_STOCK`); sin `lot_number` aplica el FIFO global.
- **Trazabilidad**: un producto con lotes exige `lot_number` en las entradas (`422 LOT_REQUIRED`). Al adoptar lotes, el stock previo se conserva como lote `INICIAL-SIN-LOTE` sin vencimiento; si la entrada ya usa ese lote, el stock previo se suma al mismo lote (nunca se crean dos). Ese lote sintético no admite `expiry_date` (`422 INVALID_STOCK_MOVEMENT`).
- `stock_quantity` se reescribe como suma de lotes cuando el producto está trazado; con `CheckConstraint stock_quantity >= 0` como backstop.
- `POST /movements` es atómico y bloquea el producto con `SELECT FOR UPDATE` antes de calcular el FIFO.

### 2.15 Onboarding — checklist inicial

| Método | Ruta | Permiso | Request | Response |
| :--- | :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/todos` | `configuration.view_page` | — | `TodoListOut {items: [{key, label, completed, blocked, optional}]}` |

Cada ítem se calcula dinámicamente en cada GET; `blocked` y `optional` son `false` en todos los hitos de esta versión:

| `key` | Se completa cuando |
| :--- | :--- |
| `clinic_profile` | El perfil clínico tiene nombre (`commercial_name` o `legal_name`), `tax_id`, `address`, al menos uno de `phone`/`whatsapp` y `contact_email`. Los datos bancarios son opcionales para el hito. |
| `catalogs` | Existe al menos una fila en cada catálogo mínimo: `species`, `breeds`, `colors`, `consultation_types`, `vaccine_types`, `exam_categories` y `exam_names`. |
| `invoice_series` | Existe una serie de facturación `active=true`, vigente a la fecha local de la clínica (`valid_from <= hoy <= valid_until`) y con timbrado distinto de `00000000` (no placeholder). |
| `professionals` | Existe al menos un usuario activo con rol `veterinario`. |
### 2.16 Finanzas anuales

Solo `admin` y `administracion`: todos los endpoints exigen `invoicing.view_invoice` (permiso que en la matriz RBAC solo tienen esos roles).

| Método | Ruta | Permiso | Request | Response |
| :--- | :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/finance/summary` | `invoicing.view_invoice` | `year` (opcional, 2000–2100), `month` (opcional, 1–12); por defecto, año y mes actuales del día local de la clínica (`America/Asuncion`). | `FinanceSummaryOut {period:{year,month}, billed, collected, pending, services_count, top_debtors[]}`. |
| `GET` | `/api/v1/finance/activity/{year}` | `invoicing.view_invoice` | `year` en path (2000–2100). | `FinanceActivityOut {year, months[12]}`. |
| `GET` | `/api/v1/finance/csv/{report}/{year}` | `invoicing.view_invoice` | `report ∈ {income, payment-methods, debtors}`, `year` en path (2000–2100). | CSV `finance-{report}-{year}.csv` (UTF-8 con BOM; celdas escapadas con `csv_cell`). Reporte desconocido → `400 INVALID_CSV_REPORT`. |

- **Agregados en `Decimal`**: importes como string con dos decimales (`"150000.00"`), calculados en servidor. `billed` = suma del costo autoritativo de los servicios con `date` en el período; `collected` = suma de los servicios con `paid=true` (regla derivada de `Service.paid`: cobro con todas las cuotas, factura o costo 0); `pending` = suma de los servicios impagos del período. Se cumple `billed = collected + pending`. `services_count` = cantidad de atenciones (servicios) del período.
- **`months[12]`** de `/activity/{year}`: un elemento por mes `1..12` (incluso vacío) con `{month, billed, collected, pending, services_count}` bajo las mismas reglas.
- **`top_debtors[]`**: cartera impaga acumulada (todos los servicios de `Service.unpaid_qs()` con costo > 0), agrupada por cliente: `{client_id, client_name, total_debt, oldest_date, days_owed, unpaid_count}`; orden por `total_debt DESC`, luego `oldest_date ASC` (más antiguo primero), luego `client_id`; máximo 5. `days_owed` se mide contra el día local de la clínica (mínimo 0).
- **CSV**:
  - `income`: `mes,facturado,cobrado,pendiente,atenciones` (12 filas, una por mes).
  - `payment-methods`: `mes,metodo_pago,cantidad_cobros,total` por mes y método; el importe de cada fila `Payment` es la cuota que le corresponde en `PaymentRegister.installment_values` (la última absorbe el residuo), contando el índice de cuotas de todo el cobro aunque haya cuotas de años anteriores.
  - `debtors`: `cliente_id,cliente,cedula,telefono,celular,total_adeudado,fecha_mas_antigua,dias_antiguedad,servicios_impagos`, misma cartera y orden que `top_debtors` sin límite de 5.

### 2.17 Correo electrónico (SMTP)

| Método | Ruta | Permiso | Notas |
| :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/emails/send` | `configuration.add_document` | `multipart/form-data`: `to_email`, `subject`, `body` (opcional, ≤20000), `kind ∈ {document,notice}` (default `notice`), `file` opcional. `Idempotency-Key` opcional. `201 EmailLogOut`; `409 SMTP_NOT_CONFIGURED`; `422` validación/extensión/archivo vacío; `413` adjunto > 5 MB. |
| `GET` | `/api/v1/emails` | `configuration.view_document` | Filtros `status ∈ {sent,failed}` y `kind ∈ {document,notice,test}`; `limit` (50, 1–200), `offset` → `EmailLogListOut {items, total, limit, offset}`, orden `id` descendente. |

- Ambas rutas viven en la app `configuration`: solo `admin` y `administracion`; `veterinario` y `recepcion` reciben `403`.
- **Adjunto** (`file`): mismas extensiones que los adjuntos de exámenes (`pdf`, `jpg`, `jpeg`, `png`, `webp`), tope 5 MB, nombre saneado con la misma función; se adjunta con `email.message.EmailMessage.add_attachment`.
- **Envío**: `smtp_encryption = none` → `smtplib.SMTP` (puerto por defecto 25); `starttls` → `SMTP` + `STARTTLS` (587); `tls` → `smtplib.SMTP_SSL` (465). Login solo si hay `smtp_user` y contraseña configurada.
- Una falla SMTP **no** rompe `POST /emails/send`: el `EmailLog` queda `status: "failed"`, `error` sanitizado (contraseña reemplazada por `***`, máximo 1000 caracteres) y `sent_at: null`, y el endpoint devuelve `201` con el log. En cambio `POST /config/clinic/test-smtp` traduce la falla a `502 SMTP_SEND_FAILED` con detalle genérico.
- `EmailLogOut {id, created_by_id, to_email, subject, body, kind, status, error, attachment_name, sent_at, created_at}`; `sent_at`/`created_at` en ISO-8601 UTC con sufijo `Z`. La contraseña SMTP nunca aparece en respuestas, errores ni en `GET /api/v1/emails`.
- Persistencia: `clinic_config` gana `smtp_host`, `smtp_port`, `smtp_encryption` (default `none`), `smtp_user`, `smtp_password_encrypted`, `smtp_from_email`, `smtp_reply_to_email`; tabla `email_logs` (`kind ∈ {document,notice,test}`, `status ∈ {sent,failed}`, FK `created_by_id → users.id ON DELETE SET NULL`).

### 2.18 Plantillas documentales y documentos (#146)

Dos recursos nuevos: **plantillas editables** (`Template`) y **repositorio documental** (`Document`) por animal y/o cliente.

| Método | Ruta | Permiso | Request | Response |
| :--- | :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/templates` | Cualquiera de `configuration.view_document`, `animal.view_animal`, `client.view_client` | `q`, `kind` (`text`\|`file_descriptor`), `updated_since`, `limit` (50, 1–200), `offset` | `TemplateListOut {items, total, limit, offset}`; excluye soft-deleted. |
| `POST` | `/api/v1/templates` | `configuration.add_document` | `TemplateIn`; `Idempotency-Key` opcional | `201 TemplateOut`. |
| `GET` | `/api/v1/templates/{id}` | Cualquiera de `configuration.view_document`, `animal.view_animal`, `client.view_client` | — | `TemplateOut`; `404` si no existe o está borrada. |
| `PATCH` | `/api/v1/templates/{id}` | `configuration.change_document` | `TemplateUpdate` (parcial); `Idempotency-Key` opcional | `TemplateOut`; `422 TEMPLATE_INVALID` si `kind=text` queda sin texto. |
| `DELETE` | `/api/v1/templates/{id}` | `configuration.delete_document` | — | `204`; soft-delete (`deleted_at`). |
| `GET` | `/api/v1/templates/{id}/render` | Cualquiera de `configuration.view_document`, `animal.view_animal`, `client.view_client` | `animal_id?`, `client_id?` | `TemplateRenderOut {template_id, name, rendered, unresolved[]}`; `422 TEMPLATE_INVALID` si la plantilla no es `text`. |
| `GET` | `/api/v1/documents` | Cualquiera de `animal.view_animal`, `client.view_client` | `animal_id`, `client_id`, `template_id`, `q`, `updated_since`, `limit` (50, 1–200), `offset` | `DocumentListOut {items, total, limit, offset}`; excluye soft-deleted. |
| `POST` | `/api/v1/documents` | Cualquiera de `animal.change_animal`, `client.change_client` | `multipart/form-data`: `name`, `file`, `animal_id?`, `client_id?`, `template_id?`, `expiry_date?`; `Idempotency-Key` opcional | `201 DocumentOut`. |
| `GET` | `/api/v1/documents/{id}` | Cualquiera de `animal.view_animal`, `client.view_client` | — | `DocumentOut`; `404` si no existe o está borrado. |
| `GET` | `/api/v1/documents/{id}/download` | Cualquiera de `animal.view_animal`, `client.view_client` | — | Archivo binario con el `mime_type` guardado; `404` si está borrado o falta el archivo. |
| `PATCH` | `/api/v1/documents/{id}` | Cualquiera de `animal.change_animal`, `client.change_client` | `DocumentUpdate {name?, expiry_date?, template_id?}`; `Idempotency-Key` opcional | `DocumentOut`. |
| `DELETE` | `/api/v1/documents/{id}` | Cualquiera de `animal.change_animal`, `client.change_client` | — | `204`; soft-delete (`deleted_at`); el archivo queda en disco. |

#### `TemplateIn` / `TemplateOut`

```
name: str 1–180                         id, name, description: str|null,
description: str|null ≤2000             kind: "text"|"file_descriptor",
kind: "text"|"file_descriptor"          text: str|null,
text: str|null (obligatorio si text)    required: bool, has_expiry_date: bool,
required: bool = false                  created_at, updated_at (Z)
has_expiry_date: bool = false
```

- `kind="text"`: `text` no puede ser vacío; admite placeholders `{{...}}`.
- `kind="file_descriptor"`: `text` se guarda `null`; `required` y `has_expiry_date` describen el requisito documental para el cliente Android.
- **Render**: `GET /templates/{id}/render` resuelve en servidor los placeholders del dominio con datos reales: `{{client.*}}` (`name`, `cedula`, `email`, `phone`, `cellphone`, `city`, `state`, `address`, `zipcode`, `street`, `number`, `district`, `country`, `note`), `{{animal.*}}` (`name`, `specie`, `breed`, `color`, `sex`, `fur`, `birthdate`, `microchip`, `note`) y `{{date}}`/`{{today}}` (día local `YYYY-MM-DD`). Si se envía `animal_id` sin `client_id`, el cliente se deriva del dueño del animal. **Los placeholders desconocidos no rompen**: quedan literales en `rendered` y se listan en `unresolved`. `422` si `animal_id`/`client_id` pertenecen a sujetos distintos; `404` si el animal/cliente indicado no existe.

#### `DocumentOut`

```
{id, animal_id: int|null, client_id: int|null, template_id: int|null, name,
 mime_type, file_size: int, expiry_date: date|null,
 download_url: "/api/v1/documents/{id}/download", created_at, updated_at}
```

- **Alcance**: exige `animal_id` y/o `client_id`. Si solo viene `animal_id`, `client_id` se deriva del dueño; si vienen ambos deben coincidir (`422 DOCUMENT_INVALID`).
- **Archivo**: MIME permitidos `application/pdf`, `image/jpeg`, `image/png` con extensión coherente (`pdf`, `jpg`/`jpeg`, `png`) y firma mágica (`%PDF-`, `\xff\xd8\xff`, `\x89PNG\r\n\x1a\n`) validada en servidor; tamaño máximo **10 MB** (`413 DOCUMENT_TOO_LARGE`), vacío o tipo inválido → `422 DOCUMENT_INVALID`.
- **Almacenamiento**: en `<media_root>/documents/` (cae bajo `MEDIA_ROOT` de settings, fuera del repo/DB, gitignored), con nombre generado `uuid4().hex.<ext>`; nunca se usa el filename del cliente en la ruta. La descarga arma el filename desde `name` saneado + extensión.
- **`template_id`**: opcional; si se envía debe referir a una plantilla `file_descriptor` vigente (`422 DOCUMENT_INVALID`).
- **`expiry_date`**: opcional en la subida y editable por PATCH; el flag `has_expiry_date` de la plantilla es metadata para el cliente.
- **Soft-delete**: `DELETE` marca `deleted_at`; el documento desaparece de listados, `GET`, `PATCH` y descarga (`404`), pero el archivo permanece en disco.

---

## 3. Matriz RBAC

Espejo de `medvet/custom_user` (`GRUPOS` + `PERMISOS_EXCLUIDOS`), servida en `GET /api/v1/auth/me` y validada en cada endpoint. Codenames `<app_label>.<acción>_<modelo>`.

| Rol | Apps con permiso | Exclusión |
| :--- | :--- | :--- |
| `admin` | Todos los codenames (superusuario). | — |
| `administracion` | `client`, `animal`, `appointment`, `services`, `payment`, `inventory`, `invoicing`, `custom_user`, `configuration` | No gestiona cuentas `admin` ni cambia roles (`403`). |
| `veterinario` | `client`, `animal`, `appointment`, `services` | `animal.delete_animal` (`403`) y ABM de catálogos globales (`animal.add_specie`, `animal.change_specie`, `animal.delete_specie`, `animal.add_breed`, `animal.add_color` → `403`); conserva `services.add_*` para catálogos clínicos y servicios clínicos; sus citas: listados/pulse/search filtran propias o sin profesional asignado y el acceso por ID ajeno da `404`. |
| `recepcion` | `client`, `animal`, `appointment`, `services`, `payment` | **Sin escritura clínica**: se excluyen todos los `services.add_*`, `services.change_*` y `services.delete_*`; conserva `services.view_*`. También se excluye el ABM de catálogos globales (`animal.add_specie`, `animal.change_specie`, `animal.delete_specie`, `animal.add_breed`, `animal.add_color` → `403`). |

- La app clínica es **`services`** (plural): `services.view_consultation`, `services.add_vaccine`, `services.change_exam`, `services.view_vaccinetype`, etc.
- `service.*` (singular) solo se acepta como **alias de compatibilidad** en `core/permissions.py`; ningún decorador ni respuesta pública lo emite.
- Consecuencia práctica: `recepcion` puede agendar/editar citas y cobrar (`payment.*`), pero **no** atender citas ni crear consultas/vacunas/exámenes ni mutar catálogos globales (especies/razas/colores) ni tocar inventario ni series de facturación; `veterinario` sí puede crear y editar servicios clínicos y alta de catálogos clínicos (`consultation-types`, `vaccine-types`, `exam-categories`, `exam-names`), y también gestionar clientes y animales (salvo borrar), pero **no** mutar catálogos globales.
- **Plantillas y documentos (#146)**: las plantillas usan la app `configuration` (`configuration.*_document`): `admin` y `administracion` pueden crear/editar/borrar; cualquier rol con `animal.view_animal` o `client.view_client` puede listar, ver y renderizar plantillas (los tres roles de negocio lo tienen). Los documentos usan permisos de `animal`/`client`: lectura con `animal.view_animal` o `client.view_client` y escritura con `animal.change_animal` o `client.change_client` (los tres roles de negocio pueden subir/editar/borrar documentos; un rol sin esos permisos recibe `403`).
- `GET /api/v1/todos` exige `configuration.view_page`: habilitado para `admin` y `administracion`; `veterinario`, `recepcion` e invitados reciben `403`.
- **Finanzas** (`/api/v1/finance/*`): exige `invoicing.view_invoice`, por lo que solo `admin` y `administracion` acceden; `veterinario` y `recepcion` reciben `403`.

---

## 4. Estado de módulos

`GET /api/v1/info` devuelve hoy, literalmente:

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
    "signup": "ready",
    "clients": "ready",
    "animals": "ready",
    "appointments": "ready",
    "services": "ready",
    "payments": "ready",
    "payment_partials": "ready",
    "invoicing": "ready",
    "inventory": "ready",
    "templates": "ready",
    "documents": "ready",
    "emails": "ready",
    "finance": "ready",
    "todos": "ready"
  }
}
```

| Módulo | Estado funcional real | Estado publicado en `/info` |
| :--- | :--- | :--- |
| Fase 1 (auth, usuarios, config, catálogos, clientes, animales) | Implementado y con tests | `ready` |
| Fase 2 (citas, pulso, dashboard, búsqueda, recordatorios) | Implementado y con tests | `ready` |
| Fase 3 (servicios clínicos, timeline, adjuntos, sync) | Implementado y con tests | `services: "ready"` |
| Fase 4 — pagos y facturación (`payments`, `invoicing`) | Implementado y con tests | `ready` |
| Pagos parciales, abonos con monto/referencia y ajustes granulares (`#148`) | Implementado y con tests | `payment_partials: "ready"` |
| Fase 4 — inventario (`inventory`) | Implementado y con tests | `ready` |
| Plantillas documentales y repositorio documental (`templates`, `documents`, #146) | Implementado y con tests | `ready` |
| Correo SMTP (`emails`) | Implementado y con tests | `emails: "ready"` |
| Onboarding (`/config/clinic` estructurado + `/todos`) | Implementado y con tests | `todos: "ready"` |
| Finanzas anuales (`finance`) | Implementado y con tests | `ready` |
| Signup inicial (#149) | Implementado y con tests | `signup: "ready"` |

---

## 5. No implementado / fuera de alcance

Para que nadie programe contra endpoints que no existen:

- **Catálogos clínicos**: solo `GET` + `POST`. **No** hay `PATCH` ni `DELETE` de `consultation-types`, `vaccine-types`, `exam-categories` ni `exam-names`.
- **Razas y colores**: solo `GET` + `POST`; **no** hay `PATCH`/`DELETE` (a diferencia de `species`).
- **Servicios clínicos**: solo listado y alta. **No** hay `GET/{id}`, `PATCH` ni `DELETE` de consultas, vacunas o exámenes; las ediciones offline se aplican por `POST /api/v1/sync/push` (`op: "update"`).
- **Timeline**: la ruta es `/api/v1/animals/{id}/timeline`. **No existe** `/history` (nombre de un borrador anterior).
- **Sync pull**: es `POST /api/v1/sync/pull` con `since`/`cursor`. **No existe** `GET /api/v1/sync/pull?updated_since=`.
- **Búsqueda global**: no busca por teléfono/celular ni dentro de consultas, vacunas o exámenes; solo clientes, animales y citas.
- **Adjuntos**: solo `POST` (subir/reemplazar) y `GET` (descargar); no hay borrado ni listado de adjuntos.
- **Plantillas/documentos**: no hay endpoint para restaurar un soft-deleted ni para reemplazar el archivo de un documento existente (se sube uno nuevo); los documentos son siempre archivos subidos (no hay `kind=text` en `Document`).
- **Borrado de citas con consulta**: no borra la consulta; marca la cita `cancelled` y la conserva.
- **Correo**: solo `POST /api/v1/emails/send` y `GET /api/v1/emails`; no hay `GET /emails/{id}`, reenvío, plantillas ni borrado de `email_logs`. El cifrado SMTP implícito se llama `tls` (no se acepta `ssl`).
- `GET /api/v1/catalogs/breeds/{id}` y equivalentes de detalle no existen: los catálogos se sirven completos y se filtran en cliente.

---

## 6. Registro de verificación

- Rutas enumeradas con `app.openapi()` sobre `create_app()` (FastAPI): **118 rutas `/api/v1` + `/health` = 119 operaciones**; las mismas rutas coinciden con los decoradores `@router.<verbo>` + `APIRouter(prefix=...)` de `server/app/api/v1/*.py` e `include_router` de `router.py` (recuento con `grep -rhoE '^@[a-z_]*router\.(get|post|patch|delete|put)\(' app/api/v1/*.py | wc -l` = 118 + `/health`).
- Permisos tomados de `require_permission`/`require_any_permission` de cada endpoint y de `core/permissions.py`.
- Esquemas tomados de `server/app/schemas/{services,appointments,animals,clients,catalog,config,email,auth,users,search,reminders,payments,invoicing,inventory,finance,todo,documents,health}.py`.
- Migraciones Alembic (`server/alembic/versions/`, head `0018_templates_documents`): `0001_initial_schema.py`, `0002_auth_rbac_users_config.py`, `0003_catalogs_clients_animals.py`, `0004_appointment_slots.py`, `0005_users_token_version.py`, `0006_idempotency_scope.py`, `0007_clinical_services.py`, `0008_consultation_appointment_unique.py`, `0009_payments_invoicing.py`, `0010_inventory.py` (índice único parcial de `products.barcode` y `CHECK stock_quantity >= 0`), `0011_invoice_number_scope.py` (unicidad de `invoices.number` por `serie_id` con `uq_invoices_serie_number`, permitiendo reiniciar el correlativo al renovar timbrado con el mismo prefijo de serie), `0012_reminder_delivered_at.py` (`reminder_logs.delivered_at` para el claim durable del CLI `send_reminders`), `0013_migration_hardening.py` (convergencia de esquema: default de `idempotency_keys.request_hash`, normalización de emails y unicidad case-insensitive con `ux_users_email_lower`), `0014_clinic_name.py` (`clinic_config.clinic_name` para el nombre inicial cargado por el signup), `0015_partial_payments.py` (`payments.amount`, `payments.reference` y tabla `payment_adjustments`) `0016_clinic_profile_fields.py` (columnas de perfil institucional, fiscal, contacto y bancario en `clinic_config`) `0017_email_smtp.py` (columnas SMTP en `clinic_config` y tabla `email_logs`) y `0018_templates_documents.py` (tablas `templates` y `documents`; head única verificada con `alembic heads`).

