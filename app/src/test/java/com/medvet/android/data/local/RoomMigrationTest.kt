package com.medvet.android.data.local

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Ejecuta las migraciones 1 -> 2 -> 3 -> 4 -> 5 -> 6 -> 7 -> 8 -> 9 sobre SQLite real (Robolectric)
 * con `MigrationTestHelper`, leyendo los esquemas exportados de `app/schemas/`.
 *
 * why: [RoomSchemaTest] sólo compara JSON estático; un `ALTER TABLE` mal escrito, una columna NOT NULL
 * sin DEFAULT o una FK que rompe al copiar filas sólo aparece cuando la migración corre de verdad — #50
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        MedVetDatabase::class.java,
    )

    @Test
    fun `migracion 1 a 2 conserva clientes y animales y crea catalogos placeholder`() {
        helper.createDatabase(DB, 1).use { db ->
            insertClientV1(db, CLIENT_ID)
            insertAnimalV1(db, ANIMAL_ID, CLIENT_ID)
        }

        val db = helper.runMigrationsAndValidate(DB, 2, true, MIGRATION_1_2)

        assertEquals(1, count(db, "clients"))
        assertEquals(1, count(db, "animals"))
        assertEquals("Ana Vera", text(db, "clients", "name"))
        assertEquals("Firulais", text(db, "animals", "name"))

        // why: la FK nueva exige especie/raza existentes y la migracion las crea desde animals
        assertEquals(1, count(db, "species"))
        assertEquals(1, count(db, "breeds"))
        assertEquals("Especie 1", text(db, "species", "name"))

        val indices = indices(db, "animals")
        assertTrue("falta index_animals_ownerLocalId: $indices", "index_animals_ownerLocalId" in indices)
        assertTrue("falta index_breeds_specieId", "index_breeds_specieId" in indices(db, "breeds"))
        assertTrue("falta index_colors_specieId", "index_colors_specieId" in indices(db, "colors"))
        assertTrue(
            "el indice redundante de clients.localId deberia haberse borrado",
            "index_clients_localId" !in indices(db, "clients"),
        )
    }

    @Test
    fun `migracion 2 a 3 crea la agenda y acepta citas sobre el animal migrado`() {
        helper.createDatabase(DB, 2).use { db ->
            insertClientV1(db, CLIENT_ID)
            insertAnimalV1(db, ANIMAL_ID, CLIENT_ID)
        }

        val db = helper.runMigrationsAndValidate(DB, 3, true, MIGRATION_2_3)

        assertEquals(0, count(db, "appointments"))
        db.execSQL(
            "INSERT INTO appointments (localId, serverId, animalLocalId, animalServerId, professionalId, " +
                "consultationTypeName, startAt, endAt, status, notes, consultationId, syncStatus, updatedAt) " +
                "VALUES ('a1', 77, '$ANIMAL_ID', 5, NULL, 'Consulta general', 1000, 4600, 'pending', '', NULL, " +
                "'SYNCED', 1000)",
        )
        assertEquals(1, count(db, "appointments"))
        assertEquals(77, intValue(db, "appointments", "serverId"))
        assertTrue(
            "falta index_appointments_startAt",
            "index_appointments_startAt" in indices(db, "appointments"),
        )
    }

    @Test
    fun `migracion 3 a 4 conserva citas y las borra en cascada con su animal`() {
        helper.createDatabase(DB, 3).use { db ->
            insertCatalogV3(db)
            insertClientV1(db, CLIENT_ID)
            insertAnimalV1(db, ANIMAL_ID, CLIENT_ID)
            db.execSQL(
                "INSERT INTO appointments (localId, serverId, animalLocalId, animalServerId, professionalId, " +
                    "consultationTypeName, startAt, endAt, status, notes, consultationId, syncStatus, updatedAt) " +
                    "VALUES ('a1', 77, '$ANIMAL_ID', 5, NULL, 'Consulta general', 1000, 4600, 'pending', '', " +
                    "NULL, 'SYNCED', 1000)",
            )
            db.execSQL(
                "INSERT INTO appointments (localId, animalLocalId, consultationTypeName, startAt, endAt, " +
                    "status, notes, syncStatus, updatedAt) VALUES ('huerfana', 'no-existe', 'Consulta general', " +
                    "1000, 4600, 'pending', '', 'SYNCED', 1000)",
            )
        }

        val db = helper.runMigrationsAndValidate(DB, 4, true, MIGRATION_3_4)

        // why: la cita sin animal padre no puede sobrevivir a la FK; el pull la vuelve a traer (#41)
        assertEquals(1, count(db, "appointments"))
        assertEquals("a1", text(db, "appointments", "localId"))
        assertEquals(77, intValue(db, "appointments", "serverId"))
        assertTrue(
            "falta index_appointments_animalLocalId",
            "index_appointments_animalLocalId" in indices(db, "appointments"),
        )
        assertTrue(
            "falta index_animals_specieId",
            "index_animals_specieId" in indices(db, "animals"),
        )

        db.execSQL("PRAGMA foreign_keys=ON")
        db.execSQL("DELETE FROM animals WHERE localId='$ANIMAL_ID'")
        assertEquals("la FK CASCADE no borro la cita del animal", 0, count(db, "appointments"))
    }

    @Test
    fun `migracion 4 a 5 crea catalogos clinicos y servicios usables`() {
        helper.createDatabase(DB, 4).use { db ->
            insertCatalogV3(db)
            insertClientV1(db, CLIENT_ID)
            insertAnimalV1(db, ANIMAL_ID, CLIENT_ID)
        }

        val db = helper.runMigrationsAndValidate(DB, 5, true, MIGRATION_4_5)

        db.execSQL("INSERT INTO consultation_types (id, name, price) VALUES (1, 'Consulta general', '50000.00')")
        db.execSQL("INSERT INTO vaccine_types (id, name, price, vaccineForId, boosterFrequency) VALUES (1, 'Rabia', '25000.00', 1, 'annual')")
        db.execSQL("INSERT INTO exam_categories (id, name) VALUES (1, 'Laboratorio')")
        db.execSQL("INSERT INTO exam_names (localId, serverId, name, price, categoryId) VALUES ('en1', 9, 'Hemograma', '80000.00', 1)")
        db.execSQL(
            "INSERT INTO consultations (localId, serverId, animalLocalId, animalServerId, serviceType, date, " +
                "serviceCost, paid, serverCreatedAt, serverUpdatedAt, syncStatus, updatedAt, consultationTypeId, " +
                "consultationTypeName, appointmentLocalId, title, temperature, bodyweight, bodyCondition, " +
                "hydration, mucousMembrane, palpableThyroid, palpableThyroidNote, auscultation, auscultationNote, " +
                "abdominalPalpation, abdominalPalpationNote, additionalFindings, indications) VALUES ('co1', 31, " +
                "'$ANIMAL_ID', 5, 'consultation', '2026-12-10', '50000.00', 0, NULL, NULL, 'SYNCED', 1000, 1, " +
                "'Consulta general', NULL, 'Control', '38.5', '12.40', '2', 'normal', 'rosadas', 'normal', '', " +
                "'normal', '', 'normal', '', 'sin hallazgos', 'reposo')",
        )
        db.execSQL(
            "INSERT INTO vaccines (localId, serverId, animalLocalId, animalServerId, serviceType, date, " +
                "serviceCost, paid, serverCreatedAt, serverUpdatedAt, syncStatus, updatedAt, vaccineTypeId, " +
                "vaccineTypeName, vaccineInConsultationId, lot, booster, boosterFrequency, note) VALUES " +
                "('v1', 41, '$ANIMAL_ID', 5, 'vaccine', '2026-12-10', '25000.00', 0, NULL, NULL, 'SYNCED', " +
                "1000, 1, 'Rabia', NULL, 'L-1', '2027-12-10', 'annual', '')",
        )
        db.execSQL(
            "INSERT INTO exams (localId, serverId, animalLocalId, animalServerId, serviceType, date, " +
                "serviceCost, paid, serverCreatedAt, serverUpdatedAt, syncStatus, updatedAt, examType, note, " +
                "examInConsultationId, attachmentName, attachmentLocalPath, attachmentUrl, attachmentUploaded) " +
                "VALUES ('e1', 51, '$ANIMAL_ID', 5, 'exam', '2026-12-10', '80000.00', 0, NULL, NULL, 'SYNCED', " +
                "1000, 'collect', '', 31, NULL, NULL, NULL, 0)",
        )
        db.execSQL("INSERT INTO exam_name_refs (examLocalId, examNameLocalId, price) VALUES ('e1', 'en1', '80000.00')")

        assertEquals(1, count(db, "consultation_types"))
        assertEquals(1, count(db, "vaccine_types"))
        assertEquals(1, count(db, "exam_names"))
        assertEquals(1, count(db, "consultations"))
        assertEquals(1, count(db, "vaccines"))
        assertEquals(1, count(db, "exams"))
        assertEquals(1, count(db, "exam_name_refs"))
        assertEquals(31, intValue(db, "consultations", "serverId"))
        assertEquals("38.5", text(db, "consultations", "temperature"))
        assertEquals(0, intValue(db, "exams", "attachmentUploaded"))

        // why: exam_name_refs es la tabla intermedia con clave compuesta que el timeline usa para los nombres
        db.execSQL("PRAGMA foreign_keys=ON")
        db.execSQL("DELETE FROM exams WHERE localId='e1'")
        assertEquals("la FK compuesta no borro el enlace exam_name_refs", 0, count(db, "exam_name_refs"))
    }

    @Test
    fun `migracion 5 a 6 agrega terminal con default cero a pending_sync_ops`() {
        helper.createDatabase(DB, 5).use { db ->
            db.execSQL(
                "INSERT INTO pending_sync_ops (id, entityType, entityLocalId, operation, idempotencyKey, " +
                    "createdAt, attempts, lastError) VALUES ('op1', 'consultation', 'co1', 'create', 'key-1', " +
                    "1000, 2, 'boom')",
            )
        }

        val db = helper.runMigrationsAndValidate(DB, 6, true, MIGRATION_5_6)

        assertEquals(1, count(db, "pending_sync_ops"))
        assertEquals("la columna terminal nueva debe arrancar en 0", 0, intValue(db, "pending_sync_ops", "terminal"))
        assertEquals("key-1", text(db, "pending_sync_ops", "idempotencyKey"))
        assertEquals(2, intValue(db, "pending_sync_ops", "attempts"))

        db.execSQL("UPDATE pending_sync_ops SET terminal=1 WHERE id='op1'")
        assertEquals(1, intValue(db, "pending_sync_ops", "terminal"))
    }

    @Test
    fun `cadena completa 1 a 9 conserva los datos y valida el esquema final`() {
        helper.createDatabase(DB, 1).use { db ->
            insertCatalogV3(db)
            insertClientV1(db, CLIENT_ID)
            insertAnimalV1(db, ANIMAL_ID, CLIENT_ID)
            db.execSQL(
                "INSERT INTO pending_sync_ops (id, entityType, entityLocalId, operation, idempotencyKey, " +
                    "createdAt, attempts, lastError) VALUES ('op1', 'consultation', 'co1', 'create', 'key-1', " +
                    "1000, 0, NULL)",
            )
        }

        var db = helper.runMigrationsAndValidate(DB, 2, true, MIGRATION_1_2)
        db = helper.runMigrationsAndValidate(DB, 3, true, MIGRATION_1_2, MIGRATION_2_3)
        db.execSQL(
            "INSERT INTO appointments (localId, serverId, animalLocalId, consultationTypeName, startAt, endAt, " +
                "status, notes, syncStatus, updatedAt) VALUES ('a1', 77, '$ANIMAL_ID', 'Consulta general', " +
                "1000, 4600, 'pending', '', 'SYNCED', 1000)",
        )
        db = helper.runMigrationsAndValidate(DB, 4, true, MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
        db = helper.runMigrationsAndValidate(
            DB, 5, true, MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
        )
        db = helper.runMigrationsAndValidate(
            DB,
            6,
            true,
            MIGRATION_1_2,
            MIGRATION_2_3,
            MIGRATION_3_4,
            MIGRATION_4_5,
            MIGRATION_5_6,
        )
        db = helper.runMigrationsAndValidate(
            DB,
            7,
            true,
            MIGRATION_1_2,
            MIGRATION_2_3,
            MIGRATION_3_4,
            MIGRATION_4_5,
            MIGRATION_5_6,
            MIGRATION_6_7,
        )
        db = helper.runMigrationsAndValidate(
            DB,
            8,
            true,
            MIGRATION_1_2,
            MIGRATION_2_3,
            MIGRATION_3_4,
            MIGRATION_4_5,
            MIGRATION_5_6,
            MIGRATION_6_7,
            MIGRATION_7_8,
        )
        db = helper.runMigrationsAndValidate(
            DB,
            9,
            true,
            MIGRATION_1_2,
            MIGRATION_2_3,
            MIGRATION_3_4,
            MIGRATION_4_5,
            MIGRATION_5_6,
            MIGRATION_6_7,
            MIGRATION_7_8,
            MIGRATION_8_9,
        )

        assertEquals("Ana Vera", text(db, "clients", "name"))
        assertEquals("Firulais", text(db, "animals", "name"))
        assertEquals(1, count(db, "appointments"))
        assertEquals("a1", text(db, "appointments", "localId"))
        assertEquals(0, intValue(db, "pending_sync_ops", "terminal"))
        assertNotNull(db.query("SELECT terminal FROM pending_sync_ops LIMIT 1").use { it.moveToFirst() })

        // why: el cache de stock de la 8 tiene que quedar usable despues de 7 saltos — #16
        db.execSQL("INSERT INTO inventory_categories (id, name, cachedAt) VALUES (1, 'Antibióticos', 1)")
        db.execSQL("INSERT INTO inventory_units (id, name, cachedAt) VALUES (1, 'Caja', 1)")
        assertEquals(1, count(db, "inventory_categories"))
        assertEquals(1, count(db, "inventory_units"))
    }

    @Test
    fun `migracion 6 a 7 crea el cache de cobros y respeta la cascada`() {
        helper.createDatabase(DB, 6).use { db ->
            db.execSQL(
                "INSERT INTO pending_sync_ops (id, entityType, entityLocalId, operation, idempotencyKey, " +
                    "createdAt, attempts, lastError, terminal) VALUES ('op1', 'consultation', 'co1', " +
                    "'create', 'key-1', 1000, 0, NULL, 0)",
            )
        }

        val db = helper.runMigrationsAndValidate(DB, 7, true, MIGRATION_6_7)

        db.execSQL("INSERT INTO payment_methods (id, name) VALUES (1, 'Efectivo')")
        db.execSQL(
            "INSERT INTO payment_registers (id, clientId, clientName, installment, discountOrIncrease, " +
                "total, installmentValue, installmentValues, note, fullyPaid, invoiceNumber, " +
                "invoicePendingTimbrado, createdAt, cachedAt) VALUES (100, 3, 'Ana Vera', 3, '-5000.00', " +
                "'95000.00', '31666.67', '31666.67|31666.67|31666.66', 'control', 0, '001-0000001', 0, " +
                "'2026-12-11T10:00:00Z', 1000)",
        )
        db.execSQL(
            "INSERT INTO payment_installments (id, paymentId, paymentMethodId, paymentMethodName, date, " +
                "position) VALUES (1, 100, 1, 'Efectivo', '2026-12-11', 0)",
        )
        db.execSQL(
            "INSERT INTO payment_services (paymentId, serviceId, serviceType, date, animalId, animalName, " +
                "serviceCost) VALUES (100, 10, 'consultation', '2026-12-10', 5, 'Firulais', '100000.00')",
        )
        db.execSQL(
            "INSERT INTO unpaid_services (serviceId, serviceType, date, animalId, animalName, clientId, " +
                "clientName, serviceCost, paymentId, installment, paidInstallments) VALUES (11, 'vaccine', " +
                "'2026-12-10', 5, 'Firulais', 3, 'Ana Vera', '25000.00', 100, 2, 1)",
        )

        assertEquals(1, count(db, "payment_methods"))
        assertEquals(1, count(db, "payment_registers"))
        assertEquals(1, count(db, "payment_installments"))
        assertEquals(1, count(db, "payment_services"))
        assertEquals(1, count(db, "unpaid_services"))
        assertEquals("Efectivo", text(db, "payment_methods", "name"))
        assertEquals("31666.67|31666.67|31666.66", text(db, "payment_registers", "installmentValues"))
        assertEquals(1, intValue(db, "unpaid_services", "paidInstallments"))
        assertEquals(0, intValue(db, "pending_sync_ops", "terminal"))

        db.execSQL("PRAGMA foreign_keys=ON")
        db.execSQL("DELETE FROM payment_registers WHERE id=100")
        assertEquals("la FK CASCADE no borro las cuotas", 0, count(db, "payment_installments"))
        assertEquals("la FK CASCADE no borro los servicios del cobro", 0, count(db, "payment_services"))
        assertEquals("los impagos no dependen del cobro cacheado", 1, count(db, "unpaid_services"))
    }

    @Test
    fun `migracion 7 a 8 crea el cache de stock y respeta la cascada`() {
        helper.createDatabase(DB, 7).use { db ->
            db.execSQL(
                "INSERT INTO pending_sync_ops (id, entityType, entityLocalId, operation, idempotencyKey, " +
                    "createdAt, attempts, lastError, terminal) VALUES ('op1', 'consultation', 'co1', " +
                    "'create', 'key-1', 1000, 0, NULL, 0)",
            )
        }

        val db = helper.runMigrationsAndValidate(DB, 8, true, MIGRATION_7_8)

        db.execSQL("INSERT INTO inventory_categories (id, name, cachedAt) VALUES (1, 'Antibióticos', 1)")
        db.execSQL("INSERT INTO inventory_units (id, name, cachedAt) VALUES (1, 'Caja', 1)")
        db.execSQL(
            "INSERT INTO inventory_products (id, name, categoryId, categoryName, unitId, unitName, " +
                "description, costPrice, salePrice, stockQuantity, minStock, barcode, isMedication, active, " +
                "createdAt, updatedAt, cachedAt) VALUES (1, 'Amoxicilina 500 mg', 1, 'Antibióticos', 1, " +
                "'Caja', NULL, '10000.00', '15000.00', '10.00', '3.00', NULL, 1, 1, " +
                "'2026-12-01T10:00:00Z', '2026-12-10T10:00:00Z', 1)",
        )
        db.execSQL(
            "INSERT INTO inventory_batches (id, productId, lotNumber, expiryDate, quantity, createdAt, " +
                "isExpired, cachedAt) VALUES (5, 1, 'L-1', '2027-01-15', '10.00', '2026-12-01T10:00:00Z', 0, 1)",
        )
        db.execSQL(
            "INSERT INTO inventory_movements (id, productId, quantity, movementType, reference, note, date, " +
                "userId, stockAfter, cachedAt) VALUES (9, 1, '10.00', 'entry', 'Compra 1', NULL, " +
                "'2026-12-11T10:00:00Z', 7, '10.00', 1)",
        )

        assertEquals(1, count(db, "inventory_categories"))
        assertEquals(1, count(db, "inventory_units"))
        assertEquals(1, count(db, "inventory_products"))
        assertEquals(1, count(db, "inventory_batches"))
        assertEquals(1, count(db, "inventory_movements"))
        assertEquals("Amoxicilina 500 mg", text(db, "inventory_products", "name"))
        assertEquals("10.00", text(db, "inventory_batches", "quantity"))
        assertEquals("entry", text(db, "inventory_movements", "movementType"))
        assertEquals(0, intValue(db, "pending_sync_ops", "terminal"))

        // why: lotes y movimientos cuelgan del producto; al refrescar el catalogo no deben quedar
        // filas huerfanas — #16
        db.execSQL("PRAGMA foreign_keys=ON")
        db.execSQL("DELETE FROM inventory_products WHERE id=1")
        assertEquals("la FK CASCADE no borro los lotes", 0, count(db, "inventory_batches"))
        assertEquals("la FK CASCADE no borro los movimientos", 0, count(db, "inventory_movements"))
    }

    @Test
    fun `migracion 8 a 9 agrega importes, referencia y ajustes con cascada`() {
        helper.createDatabase(DB, 8).use { db ->
            db.execSQL(
                "INSERT INTO payment_registers (id, clientId, clientName, installment, " +
                    "discountOrIncrease, total, installmentValue, installmentValues, note, fullyPaid, " +
                    "invoiceNumber, invoicePendingTimbrado, createdAt, cachedAt) VALUES (100, 3, " +
                    "'Ana Vera', 3, '-5000.00', '95000.00', '31666.67', " +
                    "'31666.67|31666.67|31666.66', 'control', 0, NULL, 1, '2026-12-11T10:00:00Z', 1000)",
            )
            db.execSQL(
                "INSERT INTO payment_installments (id, paymentId, paymentMethodId, paymentMethodName, " +
                    "date, position) VALUES (1, 100, 1, 'Efectivo', '2026-12-11', 0)",
            )
        }

        val db = helper.runMigrationsAndValidate(DB, 9, true, MIGRATION_8_9)

        assertEquals("0.00", text(db, "payment_registers", "paidAmount"))
        assertEquals("0.00", text(db, "payment_registers", "pendingAmount"))
        assertEquals("0.00", text(db, "payment_installments", "amount"))
        assertEquals("", text(db, "payment_installments", "reference"))
        assertEquals("31666.67|31666.67|31666.66", text(db, "payment_registers", "installmentValues"))

        db.execSQL(
            "INSERT INTO payment_adjustments (paymentId, id, description, amount) " +
                "VALUES (100, 1, 'Promo lanzamiento', '-5000.00')",
        )
        assertEquals(1, count(db, "payment_adjustments"))
        assertEquals("Promo lanzamiento", text(db, "payment_adjustments", "description"))

        db.execSQL("PRAGMA foreign_keys=ON")
        db.execSQL("DELETE FROM payment_registers WHERE id=100")
        assertEquals("la FK CASCADE no borro los ajustes", 0, count(db, "payment_adjustments"))
        assertEquals("la FK CASCADE no borro las cuotas", 0, count(db, "payment_installments"))
    }

    private fun insertCatalogV3(db: SupportSQLiteDatabase) {
        db.execSQL("INSERT OR IGNORE INTO species (id, name) VALUES (1, 'Canino')")
        db.execSQL("INSERT OR IGNORE INTO breeds (id, name, specieId) VALUES (1, 'Mestizo', 1)")
    }

    private fun insertClientV1(db: SupportSQLiteDatabase, localId: String) {
        db.execSQL(
            "INSERT INTO clients (localId, serverId, name, cedula, email, phone, cellphone, zipcode, street, " +
                "streetComplement, number, district, city, state, country, note, syncStatus, updatedAt) VALUES " +
                "('$localId', 3, 'Ana Vera', '', NULL, '', '', '', '', '', NULL, '', '', '', 'PY', '', " +
                "'SYNCED', 1000)",
        )
    }

    private fun insertAnimalV1(db: SupportSQLiteDatabase, localId: String, ownerLocalId: String) {
        db.execSQL(
            "INSERT INTO animals (localId, serverId, ownerLocalId, specieId, breedId, colorId, name, sex, fur, " +
                "birthdate, spayNeuter, spayNeuterDate, microchip, isDeceased, note, syncStatus, updatedAt) VALUES " +
                "('$localId', 5, '$ownerLocalId', 1, 1, NULL, 'Firulais', 'macho', NULL, NULL, 0, NULL, '', 0, " +
                "'', 'SYNCED', 1000)",
        )
    }

    private fun count(db: SupportSQLiteDatabase, table: String): Int =
        db.query("SELECT COUNT(*) FROM $table").use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }

    private fun text(db: SupportSQLiteDatabase, table: String, column: String): String? =
        db.query("SELECT $column FROM $table LIMIT 1").use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(0)) null else cursor.getString(0)
        }

    private fun intValue(db: SupportSQLiteDatabase, table: String, column: String): Int =
        db.query("SELECT $column FROM $table LIMIT 1").use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }

    private fun indices(db: SupportSQLiteDatabase, table: String): Set<String> =
        db.query("PRAGMA index_list(`$table`)").use { cursor ->
            val names = mutableSetOf<String>()
            while (cursor.moveToNext()) {
                names += cursor.getString(cursor.getColumnIndexOrThrow("name"))
            }
            names
        }

    private companion object {
        const val DB = "medvet-migration-test.db"
        const val CLIENT_ID = "cliente-1"
        const val ANIMAL_ID = "animal-1"
    }
}
