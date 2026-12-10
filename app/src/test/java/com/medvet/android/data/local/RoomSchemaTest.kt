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
 * Verifica el contrato del esquema exportado 3 -> 4 sin ejecutar la migracion.
 *
 * why: el proyecto no tiene Robolectric ni androidx.room:room-testing, asi que MigrationTestHelper
 * (que necesita SQLite real) no esta disponible en unit tests. Lo que si se puede afirmar en JVM es
 * que el esquema 4 conserva todas las columnas de la 3 y declara la FK e indices que la migracion
 * promete — #41/#44.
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
