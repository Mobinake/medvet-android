# Dominio y Paridad Funcional (`medvet` Django → `medvet-android`)

Este documento establece qué funcionalidades del sistema web **MedVet** se portan al cliente móvil Android de **uso interno de la clínica**, en qué prioridad y cómo se mapean permisos y entidades.

---

## 1. Matriz de paridad funcional

| Módulo en `medvet` (Django) | En `medvet-android` | Prioridad | Notas específicas del port móvil |
| :--- | :--- | :--- | :--- |
| **Auth y sesiones** (`/login/`, `/logout/`, `custom_user`) | **Sí** | Fase 1 | Sustituye cookies + `django-axes` por JWT (`access` + `refresh`) con expiración, cierre remoto/limpieza local y bloqueo por intentos fallidos en backend. |
| **Pulso del día** (`home/_pulso_del_dia`) | **Sí** | Fase 2 | Pantalla inicial tras login: citas de hoy agrupadas por estado, próximos turnos y badge de operaciones offline pendientes. |
| **Clientes** (`/client/`) | **Sí** | Fase 1 | Alta, edición, búsqueda y contactos adicionales (`ClientContact`). Soporte offline-first. |
| **Animales y catálogos** (`/animal/`) | **Sí** | Fase 1 | Alta, edición, filtro cascada `Specie -> Breed/Color`, microchip y estado fallecido. Soporte offline-first. |
| **Agenda de citas** (`/appointment/`) | **Sí** | Fase 2 | Vista diaria/semanal, 6 estados, anti-solapamiento validado en servidor y acción rápida "Atender" → crea Consulta enlazada. |
| **Servicios** (`/service/`: Consulta, Vacuna, Examen) | **Sí** | Fase 3 | Siempre en rebanada vertical respecto a `Animal`. Cálculo de `service_cost` en backend. Registro de refuerzo de vacuna y carga de examen. |
| **Historia clínica + PDF** | **Sí** | Fase 3–4 | Línea de tiempo cronológica por animal (citas, consultas, vacunas, exámenes) + exportación/compartición PDF local vía `FileProvider`. |
| **Recordatorios WhatsApp** (`/whatsapp/`) | **Sí** | Fase 2 | Nativo vía `Intent.ACTION_VIEW` a `https://wa.me/...` con plantilla de mensaje prellenada (sin envío automático sin confirmación del usuario). |
| **Buscador global** (`/search/`) | **Sí** | Fase 2 | Búsqueda local instantánea en Room (clientes, animales, citas) complementada con `GET /api/v1/search`, que cubre clientes, animales y citas (no servicios clínicos). |
| **Pagos e impagos** (`/payment/`, `/payment/unpaid`) | **Sí** | Fase 4 | Listado de servicios impagos, selección múltiple, cuotas 1x..6x y descuento/recargo calculados en servidor. **Online-only** para garantizar transacción atómica y factura. |
| **Inventario y lotes FIFO** (`/inventory/`) | **Sí** (menú visible con permiso) | Fase 4 | Consulta de stock offline + registro de movimientos (`entry`, `sale`, `adjustment`, `loss`) online con descuento FIFO en `StockBatch`. |
| **Facturación** (`/invoicing/`) | **Parcial (backend)** | Fase 4 | Igual que en `medvet/CONTEXT.md`: **oculta del menú principal**. Se genera `Invoice` automáticamente al completar un `PaymentRegister`. |
| **Reportes** (`/report/`) | **No (oculto)** | Fuera de MVP | Permanece fuera del menú por decisión del proyecto base hasta definición futura. |
| **Setup wizard inicial** (`/setup/`) | **No en móvil** | N/A | El superusuario inicial de producción se provisiona en el servidor (`MEDVET_ADMIN_*` / CLI), no desde la app Android. |
| **Portal público de reservas** (`/reservas/`) | **Excluido** | N/A | El alcance confirmado de `medvet-android` es **uso interno de la clínica**; el portal público para dueños sigue en la web si se usa. |
| **Multi-tenant** | **Excluido** | N/A | Arquitectura single-clinic (`medvet` estándar). |

---

## 2. Matriz de permisos por rol

Respeta los grupos de negocio definidos en `medvet/custom_user/apps.py`:

| Capacidad / Recurso | `admin` (superuser) | `administracion` | `veterinario` | `recepcion` |
| :--- | :---: | :---: | :---: | :---: |
| **Ver clientes y animales** | Sí | Sí | Sí | Sí |
| **Crear / editar clientes y animales** | Sí | Sí | Sí | Sí |
| **Eliminar animal** | Sí | Sí | **No** *(excluido)* | Sí |
| **Ver y crear/editar citas** | Sí | Sí | Sí | Sí |
| **Ver citas de otros profesionales por ID (`GET`/`PATCH`/`DELETE`/`transition`/`attend`)** | Sí | Sí | **No** *(solo propias o sin profesional asignado: 404)* | Sí |
| **Atender cita y registrar Consulta / Vacuna / Examen (`services.add_*` / `services.change_*`)** | Sí | **Sí** | **Sí** | **No** — solo lectura de agenda y catálogos clínicos (`services.view_*`) |
| **ABM de catálogos globales (`species`, `breeds`, `colors`: `animal.add_specie`, `animal.change_specie`, `animal.delete_specie`, `animal.add_breed`, `animal.add_color`)** | **Sí** | **Sí** | **No** *(excluido)* | **No** *(excluido)* |
| **Alta de catálogos clínicos (`services.add_consultationtype`, `services.add_vaccinetype`, `services.add_examcategory`, `services.add_examname`)** | **Sí** | **Sí** | **Sí** | **No** *(excluido)* |
| **Ver servicios impagos y registrar cobros (`PaymentRegister`)** | Sí | **Sí** | Según permiso | **Sí** |
| **Ver inventario (`inventory.view_product`)** | Sí | **Sí** | Opcional lectura | Opcional lectura |
| **Registrar entradas/salidas/ajustes de stock** | Sí | **Sí** | No | Según permiso |
| **Gestionar usuarios / catálogos globales / configuración** | **Sí** | Sí (no puede crear/promover `admin` ni gestionar cuentas `admin`) | No | No |

> **Codenames canónicos**: el backend, `GET /api/v1/auth/me` y el cliente Android comparan
> `<app_label>.<accion>_<modelo>` con el app label Django. La app clínica es **`services`**
> (plural): `services.view_consultation`, `services.add_vaccine`, `services.change_exam`, etc.
> El prefijo histórico `service.*` (singular) se acepta solo como **alias explícito de
> compatibilidad** en `core/permissions.py`; ningún decorador ni respuesta pública lo emite.

> **Regla crítica de UI + API**: el cliente Android oculta o deshabilita acciones según `role` y permisos devueltos en `GET /api/v1/auth/me`, pero **el backend FastAPI valida cada permiso en cada endpoint** (defensa en profundidad; la UI nunca es frontera de seguridad).

---

## 3. Mapeo lógico PostgreSQL (`server/`) ↔ Room (`app/`)

| Tabla PostgreSQL (`server/`) | Entidad Room (`app/`) | Clave primaria / Sync |
| :--- | :--- | :--- |
| `users` | `UserSessionEntity` (solo perfil actual + lista ligera de profesionales) | `id` (`INTEGER` servidor) |
| `clients` | `ClientEntity` | `local_id` (UUID) + `server_id` (nullable), `sync_status`, `updated_at` |
| `client_contacts` *(Fase 1)* | `ClientContactEntity` | FK `client_local_id` CASCADE |
| `species`, `breeds`, `colors` *(Fase 1)* | `SpecieEntity`, `BreedEntity`, `ColorEntity` | Catálogos solo-lectura en móvil (`updated_at`) |
| `animals` | `AnimalEntity` | `local_id` + `server_id`, FK `owner_local_id`, `sync_status`, `updated_at` |
| `appointments` | `AppointmentEntity` | `local_id` + `server_id`, FK `animal_local_id`, `status`, `start_at`, `end_at`, `sync_status` |
| `services` + `consultations` / `vaccines` / `exams` *(Fase 3)* | `ServiceEntity` + tablas detalle o vista normalizada | FK `animal_local_id`, `service_type`, `service_cost`, `is_paid`, `sync_status` |
| `payment_registers`, `payments` *(Fase 4)* | Caché de lectura `PaymentSummaryEntity` | Solo lectura/caché; creación online-only |
| `products`, `stock_batches` *(Fase 4)* | `ProductEntity`, `StockBatchEntity` | Caché de lectura + movimientos online-only |
| *(solo local)* | `PendingSyncOpEntity` | Cola ordenada para `WorkManager` (`idempotency_key`, `entity_type`, `payload_json`, `retry_count`) |
