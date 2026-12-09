# CONTEXT.md — Vocabulario canónico de dominio (`medvet-android`)

Glosario canónico compartido entre el backend (`server/`) y el cliente Android futuro (`app/`). Preserva la terminología de negocio de **MedVet** (`medvet/CONTEXT.md`) y añade los términos propios de persistencia y sincronización móvil. Usar estos nombres exactos en módulos, tablas, DTOs, entidades Room y pantallas.

---

## 1. Módulos y entidades de dominio (heredados de MedVet)

- **Cliente** (`Client`) — dueño de uno o más animales. Incluye datos fiscales/contacto (`name`, `cedula` con unicidad parcial cuando no está vacía, `email`, `phone`, `cellphone`, dirección, `country` default `'PY'`, `note`) y contactos adicionales (`ClientContact`).
- **Animal** (`Animal`) — mascota registrada vinculada a un `Client` (`owner`, relación `PROTECT`/`RESTRICT`). Catálogos dependientes: `Specie`, `Breed` (pertenece a `Specie`), `Color` (pertenece a `Specie`). Campos clave: `name`, `sex`, `birthdate`, `fur`, `spay_neuter`, `spay_neuter_date`, `microchip` (unicidad parcial cuando no está vacío), `is_deceased`/`dead`, `note`.
- **Cita** (`Appointment`) — turno asignado a un `Animal` y opcionalmente a un profesional (`User`).
  - **Seis estados** (`AppointmentStatus`): `pending`, `confirmed`, `in_consultation`, `attended`, `cancelled`, `no_show`.
  - **`CLOSED_STATUSES`**: `cancelled` y `no_show` **liberan** el slot horario; `attended` **no** libera el slot.
  - **`BLOCKING_STATUSES`**: los otros cuatro estados (`pending`, `confirmed`, `in_consultation`, `attended`) bloquean el horario.
  - **Pulso del día**: resumen operativo del día actual con conteo de citas por estado y próximos turnos.
- **Servicio** (`Service`) — acto médico realizado sobre un `Animal`. En el sistema base usa herencia de tabla única (`ADR-0001` de `medvet`), con tres tipos:
  - **Consulta** (`Consultation`) — evaluación clínica con `ConsultationType` (tiene precio base), signos vitales (`temperature`, `bodyweight`, `body_condition`, `hydration`, `mucous_membrane`), hallazgos e indicaciones.
  - **Vacuna** (`Vaccine`) — aplicación de `VaccineType` (tiene precio y frecuencia de refuerzo), lote (`lot`), fecha de **refuerzo** (`booster`) y vínculo opcional a consulta (`vaccine_in_consultation`).
  - **Examen** (`Exam`) — compuesto de múltiples `ExamName` (M2M, cada uno con precio y `ExamCategory`), tipo (`collect` / `request` / `annex`), archivo adjunto (`exam_file`) y vínculo opcional a consulta (`exam_in_consultation`).
- **Costo de servicio** (`service_cost`) — precio calculado en el **dominio del servidor**, nunca confiado desde el cliente (se deriva de `ConsultationType.price`, `VaccineType.price` o suma de `ExamName.price`).
- **Pago** (`PaymentRegister` + `Payment`) — cabecera con cuotas (`installment` 1x..6x), ajuste (`discount_or_increase`), total calculado en servidor e `invoice` asociada; más filas `Payment` por cuota y `PaymentMethod`. Todo cobro completado emite factura.
- **Inventario** (`Product`, `Category`, `Unit`, `StockMovement`, `StockBatch`) — productos con stock mínimo, código de barras único cuando está activo, movimientos (`entry`, `sale`, `adjustment`, `loss`) y lotes con número y vencimiento (`StockBatch`, consumo **FIFO** por fecha de vencimiento más próxima).
- **Factura** (`InvoiceSerie`, `Invoice`, `InvoiceLine`) — numeración bajo timbrado/serie estilo Paraguay (`timbrado`, `serie`, `start_number..current_number`, vigencia), con montos totales, gravados y exentos.
- **Configuración clínica** — valores globales de clínica: zona horaria (`TIMEZONE = America/Asuncion`), símbolo de moneda (`CURRENCY_SYMBOL = ₲`), paginación por defecto (`10`) y datos institucionales/pie de documento.
- **Usuario y roles** (`User`, `UserRole`) — roles de negocio:
  - `admin` (superuser del sistema)
  - `veterinario`
  - `recepcion`
  - `administracion`

---

## 2. Reglas de dominio no negociables

1. **Rebanada vertical de Servicio**: todo Servicio (`Consultation`, `Vaccine`, `Exam`) se crea, consulta y lista siempre respecto a un `Animal` (o a una `Consultation` vinculante), nunca suelto.
2. **Sin solapamiento de citas**: una `Appointment` con estado en `BLOCKING_STATUSES` ocupa `[start_at, end_at)` (`end_at > start_at`). La validación definitiva contra carreras concurrentes ocurre en PostgreSQL del servidor dentro de transacción.
3. **Costo en el dominio**: el cliente móvil muestra precios informativos de catálogo, pero el servidor siempre recalcula y persiste `service_cost` y los totales de pago.
4. **Pago derivado, no bandera suelta**: el estado pagado de un servicio (`paid`) se deriva del rastro financiero (`PaymentRegister` → `Invoice`), no de un booleano editable arbitrariamente.
5. **Módulos visibles vs ocultos en menú**:
   - **Stock (`inventory`)**: **visible** en navegación para usuarios con permiso de inventario.
   - **Facturación (`invoicing`) y Reportes (`report`)**: el modelo/soporte puede existir en backend, pero **permanecen fuera del menú principal** hasta decisión explícita del propietario (en Android solo se expone el comprobante/detalle vinculado a un cobro si corresponde).

---

## 3. Términos propios de `medvet-android` (Offline-First y Sync)

- **SSOT local (`Room`)**: *Single Source of Truth* en el dispositivo. La UI Compose observa exclusivamente `Flow` de Room; la red actualiza Room y no alimenta pantallas directamente.
- **`SyncStatus`**: estado local de sincronización de cada registro mutable en Room:
  - `SYNCED`: coincide con la última versión confirmada por el servidor.
  - `PENDING_CREATE`: creado offline esperando `POST` en servidor.
  - `PENDING_UPDATE`: modificado offline esperando `PATCH` en servidor.
  - `FAILED_CONFLICT`: rechazado por el servidor (`409 Conflict` o `422`), requiere intervención del usuario.
- **`SyncQueue` / `PendingOperation`**: cola persistente en Room consumida por `WorkManager` cuando hay red (`NetworkType.CONNECTED`).
- **`local_id` vs `server_id`**: UUID generado en cliente para identificar borradores offline antes de recibir el ID definitivo del servidor (evita duplicados al reintentar).
- **`Idempotency-Key`**: cabecera HTTP con UUID por operación de escritura enviada desde la cola para que reintentos por red inestable no dupliquen registros en PostgreSQL.
- **Delta Sync (`updated_since`)**: parámetro ISO-8601 UTC enviado al servidor para traer solo registros creados o modificados desde el último `last_sync_at` guardado en DataStore.
