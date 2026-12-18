package com.medvet.android.data.local

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Verifica el contrato del esquema exportado sin ejecutar la migracion.
 *
 * why: es una red barata y rapida (sin Robolectric) para detectar que una version exportada perdió
 * columnas o declaró mal una FK. Que la migración realmente aplique y valide se prueba en
 * [RoomMigrationTest] con SQLite real — #50
 */
class RoomSchemaTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `la migracion 3 a 4 existe con el salto correcto`() {
        assertEquals(3, MIGRATION_3_4.startVersion)
        assertEquals(4, MIGRATION_3_4.endVersion)
    }

    @Test
    fun `el esquema 4 conserva todas las columnas de appointments de la 3`() {
        val previous = columns(schema(3), TABLE)
        val current = columns(schema(4), TABLE)

        assertTrue("faltan columnas en el esquema 4: ${previous - current}", current.containsAll(previous))
        assertEquals(previous, current)
    }

    @Test
    fun `el esquema 4 declara la fk de appointments a animals`() {
        val table = entity(schema(4), TABLE)
        val foreignKeys = table["foreignKeys"]?.jsonArray.orEmpty().map { it.jsonObject }

        val key = foreignKeys.firstOrNull {
            it["table"]?.jsonPrimitive?.content == "animals"
        }
        assertTrue("appointments no declara FK a animals", key != null)
        assertEquals(listOf("animalLocalId"), key!!.stringList("columns"))
        assertEquals(listOf("localId"), key.stringList("referencedColumns"))
        assertEquals("CASCADE", key["onDelete"]?.jsonPrimitive?.content)
    }

    @Test
    fun `el esquema 4 crea los indices de appointments y animals`() {
        val appointments = indices(schema(4), TABLE)
        listOf(
            "index_appointments_serverId",
            "index_appointments_startAt",
            "index_appointments_status",
            "index_appointments_animalLocalId",
        ).forEach { name ->
            assertTrue("falta el indice $name", appointments.contains(name))
        }

        val animals = indices(schema(4), "animals")
        listOf("index_animals_specieId", "index_animals_breedId", "index_animals_colorId").forEach { name ->
            assertTrue("falta el indice $name", animals.contains(name))
        }
    }

    @Test
    fun `la migracion 4 a 5 existe con el salto correcto`() {
        assertEquals(4, MIGRATION_4_5.startVersion)
        assertEquals(5, MIGRATION_4_5.endVersion)
    }

    @Test
    fun `el esquema 5 conserva las columnas de appointments de la 4`() {
        val previous = columns(schema(4), TABLE)
        val current = columns(schema(5), TABLE)

        assertEquals(previous, current)
    }

    @Test
    fun `el esquema 5 agrega catalogos clinicos y servicios`() {
        val clinicTables = listOf(
            "consultation_types",
            "vaccine_types",
            "exam_categories",
            "exam_names",
            "consultations",
            "vaccines",
            "exams",
            "exam_name_refs",
        )
        clinicTables.forEach { table ->
            val fields = columns(schema(5), table)
            assertTrue("la tabla $table quedo vacia", fields.isNotEmpty())
        }

        val consultation = columns(schema(5), "consultations")
        listOf(
            "localId",
            "serverId",
            "animalLocalId",
            "serviceCost",
            "paid",
            "syncStatus",
            "consultationTypeId",
            "temperature",
            "bodyweight",
            "bodyCondition",
            "hydration",
            "mucousMembrane",
            "palpableThyroid",
            "auscultation",
            "abdominalPalpation",
            "additionalFindings",
            "indications",
        ).forEach { column ->
            assertTrue("falta la columna $column en consultations", column in consultation)
        }

        val exam = columns(schema(5), "exams")
        listOf("attachmentName", "attachmentLocalPath", "attachmentUrl", "attachmentUploaded").forEach { column ->
            assertTrue("falta la columna $column en exams", column in exam)
        }
    }

    @Test
    fun `los servicios declaran la fk al animal con borrado en cascada`() {
        listOf("consultations", "vaccines", "exams").forEach { table ->
            val foreignKeys = entity(schema(5), table)["foreignKeys"]?.jsonArray.orEmpty().map { it.jsonObject }
            val key = foreignKeys.firstOrNull { it["table"]?.jsonPrimitive?.content == "animals" }
            assertTrue("$table no declara FK a animals", key != null)
            assertEquals(listOf("animalLocalId"), key!!.stringList("columns"))
            assertEquals("CASCADE", key["onDelete"]?.jsonPrimitive?.content)
        }
    }

    @Test
    fun `los examenes enlazan nombres por tabla intermedia con clave compuesta`() {
        val refs = entity(schema(5), "exam_name_refs")
        val primaryKey = refs["primaryKey"]?.jsonObject?.get("columnNames")?.jsonArray.orEmpty()
            .map { it.jsonPrimitive.content }

        assertEquals(listOf("examLocalId", "examNameLocalId"), primaryKey)
    }

    @Test
    fun `la migracion 5 a 6 existe con el salto correcto`() {
        assertEquals(5, MIGRATION_5_6.startVersion)
        assertEquals(6, MIGRATION_5_6.endVersion)
    }

    @Test
    fun `el esquema 6 agrega la marca terminal a pending_sync_ops`() {
        val previous = columns(schema(5), "pending_sync_ops")
        val current = columns(schema(6), "pending_sync_ops")

        assertTrue("faltan columnas del esquema 5", current.containsAll(previous))
        assertTrue("falta la columna terminal", "terminal" in current)
    }

    @Test
    fun `la migracion 6 a 7 existe con el salto correcto`() {
        assertEquals(6, MIGRATION_6_7.startVersion)
        assertEquals(7, MIGRATION_6_7.endVersion)
    }

    @Test
    fun `el esquema 7 agrega el cache de cobros y la lista de impagos`() {
        val tables = listOf(
            "payment_methods",
            "payment_registers",
            "payment_installments",
            "payment_services",
            "unpaid_services",
        )
        tables.forEach { table ->
            assertTrue("la tabla $table quedo vacia", columns(schema(7), table).isNotEmpty())
        }

        val register = columns(schema(7), "payment_registers")
        listOf(
            "id",
            "clientId",
            "installment",
            "discountOrIncrease",
            "total",
            "installmentValue",
            "installmentValues",
            "fullyPaid",
            "invoiceNumber",
            "invoicePendingTimbrado",
        ).forEach { column ->
            assertTrue("falta la columna $column en payment_registers", column in register)
        }

        val unpaid = columns(schema(7), "unpaid_services")
        listOf(
            "serviceId",
            "clientId",
            "serviceCost",
            "paymentId",
            "installment",
            "paidInstallments",
        ).forEach { column ->
            assertTrue("falta la columna $column en unpaid_services", column in unpaid)
        }

        // why: el cobro cacheado debe poder borrarse sin dejar cuotas ni servicios huerfanos — #14
        listOf("payment_installments", "payment_services").forEach { table ->
            val key = entity(schema(7), table)["foreignKeys"]?.jsonArray.orEmpty()
                .map { it.jsonObject }
                .firstOrNull { it["table"]?.jsonPrimitive?.content == "payment_registers" }
            assertTrue("$table no declara FK a payment_registers", key != null)
            assertEquals("CASCADE", key!!["onDelete"]?.jsonPrimitive?.content)
        }
    }

    @Test
    fun `el esquema 7 conserva las tablas del esquema 6`() {
        val previous = entityNames(schema(6))
        val current = entityNames(schema(7))

        assertTrue("se perdieron tablas al migrar: ${previous - current}", current.containsAll(previous))
    }

    @Test
    fun `la migracion 7 a 8 existe con el salto correcto`() {
        assertEquals(7, MIGRATION_7_8.startVersion)
        assertEquals(8, MIGRATION_7_8.endVersion)
    }

    @Test
    fun `el esquema 8 agrega el cache de stock`() {
        val tables = listOf(
            "inventory_categories",
            "inventory_units",
            "inventory_products",
            "inventory_batches",
            "inventory_movements",
        )
        tables.forEach { table ->
            assertTrue("la tabla $table quedo vacia", columns(schema(8), table).isNotEmpty())
        }

        val product = columns(schema(8), "inventory_products")
        listOf(
            "id",
            "name",
            "categoryId",
            "categoryName",
            "unitId",
            "unitName",
            "costPrice",
            "salePrice",
            "stockQuantity",
            "minStock",
            "barcode",
            "isMedication",
            "active",
            "createdAt",
            "updatedAt",
            "cachedAt",
        ).forEach { column ->
            assertTrue("falta la columna $column en inventory_products", column in product)
        }

        val batch = columns(schema(8), "inventory_batches")
        listOf("id", "productId", "lotNumber", "expiryDate", "quantity", "isExpired").forEach { column ->
            assertTrue("falta la columna $column en inventory_batches", column in batch)
        }

        val movement = columns(schema(8), "inventory_movements")
        listOf("id", "productId", "quantity", "movementType", "reference", "note", "date", "stockAfter")
            .forEach { column ->
                assertTrue("falta la columna $column en inventory_movements", column in movement)
            }
    }

    @Test
    fun `lotes y movimientos declaran fk al producto con borrado en cascada`() {
        listOf("inventory_batches", "inventory_movements").forEach { table ->
            val key = entity(schema(8), table)["foreignKeys"]?.jsonArray.orEmpty()
                .map { it.jsonObject }
                .firstOrNull { it["table"]?.jsonPrimitive?.content == "inventory_products" }
            assertTrue("$table no declara FK a inventory_products", key != null)
            assertEquals(listOf("productId"), key!!.stringList("columns"))
            assertEquals(listOf("id"), key.stringList("referencedColumns"))
            assertEquals("CASCADE", key["onDelete"]?.jsonPrimitive?.content)
        }
    }

    @Test
    fun `el esquema 8 conserva las tablas del esquema 7`() {
        val previous = entityNames(schema(7))
        val current = entityNames(schema(8))

        assertTrue("se perdieron tablas al migrar: ${previous - current}", current.containsAll(previous))
    }

    @Test
    fun `la migracion 8 a 9 existe con el salto correcto`() {
        assertEquals(8, MIGRATION_8_9.startVersion)
        assertEquals(9, MIGRATION_8_9.endVersion)
    }

    @Test
    fun `el esquema 9 agrega importes, referencia y ajustes al cobro`() {
        val register = columns(schema(9), "payment_registers")
        listOf("paidAmount", "pendingAmount").forEach { column ->
            assertTrue("falta la columna $column en payment_registers", column in register)
        }
        val installment = columns(schema(9), "payment_installments")
        listOf("amount", "reference").forEach { column ->
            assertTrue("falta la columna $column en payment_installments", column in installment)
        }
        val adjustment = columns(schema(9), "payment_adjustments")
        listOf("paymentId", "id", "description", "amount").forEach { column ->
            assertTrue("falta la columna $column en payment_adjustments", column in adjustment)
        }
        val key = entity(schema(9), "payment_adjustments")["foreignKeys"]?.jsonArray.orEmpty()
            .map { it.jsonObject }
            .firstOrNull { it["table"]?.jsonPrimitive?.content == "payment_registers" }
        assertTrue("payment_adjustments no declara FK a payment_registers", key != null)
        assertEquals("CASCADE", key!!["onDelete"]?.jsonPrimitive?.content)
    }

    @Test
    fun `el esquema 9 conserva las tablas del esquema 8`() {
        val previous = entityNames(schema(8))
        val current = entityNames(schema(9))

        assertTrue("se perdieron tablas al migrar: ${previous - current}", current.containsAll(previous))
    }

    private fun entityNames(schema: JsonObject): Set<String> =
        schema["database"]?.jsonObject?.get("entities")?.jsonArray.orEmpty()
            .map { it.jsonObject["tableName"]?.jsonPrimitive?.content.orEmpty() }
            .toSet()

    private fun columns(schema: JsonObject, table: String): Set<String> =
        entity(schema, table)["fields"]?.jsonArray.orEmpty()
            .map { it.jsonObject["columnName"]?.jsonPrimitive?.content.orEmpty() }
            .toSet()

    private fun indices(schema: JsonObject, table: String): Set<String> =
        entity(schema, table)["indices"]?.jsonArray.orEmpty()
            .map { it.jsonObject["name"]?.jsonPrimitive?.content.orEmpty() }
            .toSet()

    private fun entity(schema: JsonObject, table: String): JsonObject {
        val entities = schema["database"]?.jsonObject?.get("entities")?.jsonArray.orEmpty()
        return entities.map { it.jsonObject }
            .firstOrNull { it["tableName"]?.jsonPrimitive?.content == table }
            ?: error("no existe la tabla $table en el esquema")
    }

    private fun JsonObject.stringList(key: String): List<String> =
        this[key]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }

    private fun schema(version: Int): JsonObject {
        val relative = "$SCHEMA_DIR/$version.json"
        val working = System.getProperty("user.dir") ?: "."
        val candidates = buildList {
            var dir: File? = File(working).absoluteFile
            repeat(MAX_LEVELS) {
                val current = dir ?: return@repeat
                add(File(current, relative))
                add(File(current, "app/$relative"))
                dir = current.parentFile
            }
        }
        val file = candidates.firstOrNull { it.isFile }
        assumeTrue("no se encuentra $relative desde ${System.getProperty("user.dir")}", file != null)
        return json.parseToJsonElement(file!!.readText()).jsonObject
    }

    private companion object {
        const val TABLE = "appointments"
        const val SCHEMA_DIR = "schemas/com.medvet.android.data.local.MedVetDatabase"
        const val MAX_LEVELS = 6
    }
}
