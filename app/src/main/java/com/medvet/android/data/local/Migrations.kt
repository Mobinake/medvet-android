package com.medvet.android.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 1 -> 2: FKs de animales/razas/colores y baja del índice redundante de clients.localId.
 * Los catálogos y dueños referenciados por animales offline se crean como placeholder
 * porque la FK exige la fila padre durante la copia.
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "INSERT OR IGNORE INTO species (id, name) " +
                "SELECT DISTINCT specieId, 'Especie ' || specieId FROM animals",
        )

        db.execSQL("DROP TABLE IF EXISTS breeds_new")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `breeds_new` (
                `id` INTEGER NOT NULL,
                `name` TEXT NOT NULL,
                `specieId` INTEGER NOT NULL,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`specieId`) REFERENCES `species`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL("INSERT OR IGNORE INTO breeds_new (id, name, specieId) SELECT id, name, specieId FROM breeds")
        db.execSQL("INSERT OR IGNORE INTO breeds_new (id, name, specieId) SELECT DISTINCT breedId, 'Raza ' || breedId, specieId FROM animals")
        db.execSQL("DROP TABLE breeds")
        db.execSQL("ALTER TABLE breeds_new RENAME TO breeds")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_breeds_specieId` ON `breeds` (`specieId`)")

        db.execSQL("DROP TABLE IF EXISTS colors_new")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `colors_new` (
                `id` INTEGER NOT NULL,
                `name` TEXT NOT NULL,
                `specieId` INTEGER NOT NULL,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`specieId`) REFERENCES `species`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL("INSERT OR IGNORE INTO colors_new (id, name, specieId) SELECT id, name, specieId FROM colors")
        db.execSQL(
            "INSERT OR IGNORE INTO colors_new (id, name, specieId) " +
                "SELECT DISTINCT colorId, 'Color ' || colorId, specieId FROM animals WHERE colorId IS NOT NULL",
        )
        db.execSQL("DROP TABLE colors")
        db.execSQL("ALTER TABLE colors_new RENAME TO colors")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_colors_specieId` ON `colors` (`specieId`)")

        db.execSQL(
            "INSERT OR IGNORE INTO clients (localId, serverId, name, cedula, email, phone, cellphone, " +
                "zipcode, street, streetComplement, number, district, city, state, country, note, " +
                "syncStatus, updatedAt) " +
                "SELECT DISTINCT a.ownerLocalId, NULL, 'Cliente pendiente', '', NULL, '', '', '', '', '', " +
                "NULL, '', '', '', 'PY', '', 'SYNCED', 0 FROM animals a " +
                "LEFT JOIN clients c ON c.localId = a.ownerLocalId WHERE c.localId IS NULL",
        )

        db.execSQL("DROP TABLE IF EXISTS animals_new")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `animals_new` (
                `localId` TEXT NOT NULL,
                `serverId` INTEGER,
                `ownerLocalId` TEXT NOT NULL,
                `specieId` INTEGER NOT NULL,
                `breedId` INTEGER NOT NULL,
                `colorId` INTEGER,
                `name` TEXT NOT NULL,
                `sex` TEXT,
                `fur` TEXT,
                `birthdate` TEXT,
                `spayNeuter` INTEGER NOT NULL,
                `spayNeuterDate` TEXT,
                `microchip` TEXT NOT NULL,
                `isDeceased` INTEGER NOT NULL,
                `note` TEXT NOT NULL,
                `syncStatus` TEXT NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`localId`),
                FOREIGN KEY(`ownerLocalId`) REFERENCES `clients`(`localId`) ON UPDATE NO ACTION ON DELETE RESTRICT,
                FOREIGN KEY(`specieId`) REFERENCES `species`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT,
                FOREIGN KEY(`breedId`) REFERENCES `breeds`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT,
                FOREIGN KEY(`colorId`) REFERENCES `colors`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            "INSERT OR IGNORE INTO animals_new (localId, serverId, ownerLocalId, specieId, breedId, colorId, " +
                "name, sex, fur, birthdate, spayNeuter, spayNeuterDate, microchip, isDeceased, note, " +
                "syncStatus, updatedAt) SELECT localId, serverId, ownerLocalId, specieId, breedId, colorId, " +
                "name, sex, fur, birthdate, spayNeuter, spayNeuterDate, microchip, isDeceased, note, " +
                "syncStatus, updatedAt FROM animals",
        )
        db.execSQL("DROP TABLE animals")
        db.execSQL("ALTER TABLE animals_new RENAME TO animals")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_animals_ownerLocalId` ON `animals` (`ownerLocalId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_animals_serverId` ON `animals` (`serverId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_animals_name` ON `animals` (`name`)")

        db.execSQL("DROP INDEX IF EXISTS `index_clients_localId`")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `appointments` (
                `localId` TEXT NOT NULL,
                `serverId` INTEGER,
                `animalLocalId` TEXT NOT NULL,
                `animalServerId` INTEGER,
                `professionalId` INTEGER,
                `consultationTypeName` TEXT NOT NULL,
                `startAt` INTEGER NOT NULL,
                `endAt` INTEGER NOT NULL,
                `status` TEXT NOT NULL,
                `notes` TEXT NOT NULL,
                `consultationId` INTEGER,
                `syncStatus` TEXT NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`localId`)
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_appointments_serverId` ON `appointments` (`serverId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_appointments_startAt` ON `appointments` (`startAt`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_appointments_status` ON `appointments` (`status`)")
    }
}

/**
 * 3 -> 4: appointments gana FK a animals.localId (mismo ON DELETE CASCADE que el servidor) e
 * indices en las columnas FK de animals.
 */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_animals_specieId` ON `animals` (`specieId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_animals_breedId` ON `animals` (`breedId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_animals_colorId` ON `animals` (`colorId`)")

        db.execSQL("DROP TABLE IF EXISTS appointments_new")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `appointments_new` (
                `localId` TEXT NOT NULL,
                `serverId` INTEGER,
                `animalLocalId` TEXT NOT NULL,
                `animalServerId` INTEGER,
                `professionalId` INTEGER,
                `consultationTypeName` TEXT NOT NULL,
                `startAt` INTEGER NOT NULL,
                `endAt` INTEGER NOT NULL,
                `status` TEXT NOT NULL,
                `notes` TEXT NOT NULL,
                `consultationId` INTEGER,
                `syncStatus` TEXT NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`localId`),
                FOREIGN KEY(`animalLocalId`) REFERENCES `animals`(`localId`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        // why: la FK exige la fila padre; una cita huérfana no es editable ni visible en agenda y
        // el siguiente pull de la semana la vuelve a traer — #41
        db.execSQL(
            "INSERT OR IGNORE INTO appointments_new (localId, serverId, animalLocalId, animalServerId, " +
                "professionalId, consultationTypeName, startAt, endAt, status, notes, consultationId, " +
                "syncStatus, updatedAt) " +
                "SELECT localId, serverId, animalLocalId, animalServerId, professionalId, " +
                "consultationTypeName, startAt, endAt, status, notes, consultationId, syncStatus, updatedAt " +
                "FROM appointments a WHERE EXISTS (SELECT 1 FROM animals an WHERE an.localId = a.animalLocalId)",
        )
        db.execSQL("DROP TABLE appointments")
        db.execSQL("ALTER TABLE appointments_new RENAME TO appointments")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_appointments_serverId` ON `appointments` (`serverId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_appointments_startAt` ON `appointments` (`startAt`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_appointments_status` ON `appointments` (`status`)")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_appointments_animalLocalId` ON `appointments` (`animalLocalId`)",
        )
    }
}

/**
 * 4 -> 5: catalogos clinicos, servicios (consulta/vacuna/examen) y adjuntos locales de examen.
 * Las tres tablas de servicio repiten las columnas comunes para no depender de herencia de Room.
 */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `consultation_types` (
                `id` INTEGER NOT NULL,
                `name` TEXT NOT NULL,
                `price` TEXT NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `vaccine_types` (
                `id` INTEGER NOT NULL,
                `name` TEXT NOT NULL,
                `price` TEXT NOT NULL,
                `vaccineForId` INTEGER,
                `boosterFrequency` TEXT NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_vaccine_types_vaccineForId` ON `vaccine_types` (`vaccineForId`)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `exam_categories` (
                `id` INTEGER NOT NULL,
                `name` TEXT NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `exam_names` (
                `localId` TEXT NOT NULL,
                `serverId` INTEGER,
                `name` TEXT NOT NULL,
                `price` TEXT NOT NULL,
                `categoryId` INTEGER NOT NULL,
                PRIMARY KEY(`localId`)
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_exam_names_categoryId` ON `exam_names` (`categoryId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_exam_names_serverId` ON `exam_names` (`serverId`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `consultations` (
                `localId` TEXT NOT NULL,
                `serverId` INTEGER,
                `animalLocalId` TEXT NOT NULL,
                `animalServerId` INTEGER,
                `serviceType` TEXT NOT NULL,
                `date` TEXT NOT NULL,
                `serviceCost` TEXT,
                `paid` INTEGER NOT NULL,
                `serverCreatedAt` TEXT,
                `serverUpdatedAt` TEXT,
                `syncStatus` TEXT NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                `consultationTypeId` INTEGER NOT NULL,
                `consultationTypeName` TEXT NOT NULL,
                `appointmentLocalId` TEXT,
                `title` TEXT NOT NULL,
                `temperature` TEXT,
                `bodyweight` TEXT,
                `bodyCondition` TEXT NOT NULL,
                `hydration` TEXT NOT NULL,
                `mucousMembrane` TEXT NOT NULL,
                `palpableThyroid` TEXT NOT NULL,
                `palpableThyroidNote` TEXT NOT NULL,
                `auscultation` TEXT NOT NULL,
                `auscultationNote` TEXT NOT NULL,
                `abdominalPalpation` TEXT NOT NULL,
                `abdominalPalpationNote` TEXT NOT NULL,
                `additionalFindings` TEXT NOT NULL,
                `indications` TEXT NOT NULL,
                PRIMARY KEY(`localId`),
                FOREIGN KEY(`animalLocalId`) REFERENCES `animals`(`localId`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_consultations_animalLocalId` ON `consultations` (`animalLocalId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_consultations_serverId` ON `consultations` (`serverId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_consultations_date` ON `consultations` (`date`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `vaccines` (
                `localId` TEXT NOT NULL,
                `serverId` INTEGER,
                `animalLocalId` TEXT NOT NULL,
                `animalServerId` INTEGER,
                `serviceType` TEXT NOT NULL,
                `date` TEXT NOT NULL,
                `serviceCost` TEXT,
                `paid` INTEGER NOT NULL,
                `serverCreatedAt` TEXT,
                `serverUpdatedAt` TEXT,
                `syncStatus` TEXT NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                `vaccineTypeId` INTEGER NOT NULL,
                `vaccineTypeName` TEXT NOT NULL,
                `vaccineInConsultationId` INTEGER,
                `lot` TEXT NOT NULL,
                `booster` TEXT,
                `boosterFrequency` TEXT NOT NULL,
                `note` TEXT NOT NULL,
                PRIMARY KEY(`localId`),
                FOREIGN KEY(`animalLocalId`) REFERENCES `animals`(`localId`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_vaccines_animalLocalId` ON `vaccines` (`animalLocalId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_vaccines_serverId` ON `vaccines` (`serverId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_vaccines_date` ON `vaccines` (`date`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_vaccines_booster` ON `vaccines` (`booster`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `exams` (
                `localId` TEXT NOT NULL,
                `serverId` INTEGER,
                `animalLocalId` TEXT NOT NULL,
                `animalServerId` INTEGER,
                `serviceType` TEXT NOT NULL,
                `date` TEXT NOT NULL,
                `serviceCost` TEXT,
                `paid` INTEGER NOT NULL,
                `serverCreatedAt` TEXT,
                `serverUpdatedAt` TEXT,
                `syncStatus` TEXT NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                `examType` TEXT NOT NULL,
                `note` TEXT NOT NULL,
                `examInConsultationId` INTEGER,
                `attachmentName` TEXT,
                `attachmentLocalPath` TEXT,
                `attachmentUrl` TEXT,
                `attachmentUploaded` INTEGER NOT NULL,
                PRIMARY KEY(`localId`),
                FOREIGN KEY(`animalLocalId`) REFERENCES `animals`(`localId`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_exams_animalLocalId` ON `exams` (`animalLocalId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_exams_serverId` ON `exams` (`serverId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_exams_date` ON `exams` (`date`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `exam_name_refs` (
                `examLocalId` TEXT NOT NULL,
                `examNameLocalId` TEXT NOT NULL,
                `price` TEXT NOT NULL,
                PRIMARY KEY(`examLocalId`, `examNameLocalId`),
                FOREIGN KEY(`examLocalId`) REFERENCES `exams`(`localId`)
                    ON UPDATE NO ACTION ON DELETE CASCADE,
                FOREIGN KEY(`examNameLocalId`) REFERENCES `exam_names`(`localId`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_exam_name_refs_examLocalId` ON `exam_name_refs` (`examLocalId`)")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_exam_name_refs_examNameLocalId` ON `exam_name_refs` (`examNameLocalId`)",
        )
    }
}

/**
 * 5 -> 6: `pending_sync_ops.terminal` marca las operaciones rechazadas por el servidor para que el
 * sync no las reenvie en cada corrida (#48).
 */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE pending_sync_ops ADD COLUMN terminal INTEGER NOT NULL DEFAULT 0")
    }
}

/**
 * 6 -> 7: cache de lectura de cobros (#14). El cobro es online-only: estas tablas solo se
 * reemplazan con la respuesta del servidor, nunca desde la cola de sync.
 */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `payment_methods` (
                `id` INTEGER NOT NULL,
                `name` TEXT NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `payment_registers` (
                `id` INTEGER NOT NULL,
                `clientId` INTEGER,
                `clientName` TEXT NOT NULL,
                `installment` INTEGER NOT NULL,
                `discountOrIncrease` TEXT,
                `total` TEXT NOT NULL,
                `installmentValue` TEXT NOT NULL,
                `installmentValues` TEXT NOT NULL,
                `note` TEXT NOT NULL,
                `fullyPaid` INTEGER NOT NULL,
                `invoiceNumber` TEXT,
                `invoicePendingTimbrado` INTEGER NOT NULL,
                `createdAt` TEXT NOT NULL,
                `cachedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_payment_registers_clientId` " +
                "ON `payment_registers` (`clientId`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_payment_registers_createdAt` " +
                "ON `payment_registers` (`createdAt`)",
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `payment_installments` (
                `id` INTEGER NOT NULL,
                `paymentId` INTEGER NOT NULL,
                `paymentMethodId` INTEGER NOT NULL,
                `paymentMethodName` TEXT NOT NULL,
                `date` TEXT NOT NULL,
                `position` INTEGER NOT NULL,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`paymentId`) REFERENCES `payment_registers`(`id`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_payment_installments_paymentId` " +
                "ON `payment_installments` (`paymentId`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_payment_installments_paymentMethodId` " +
                "ON `payment_installments` (`paymentMethodId`)",
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `payment_services` (
                `paymentId` INTEGER NOT NULL,
                `serviceId` INTEGER NOT NULL,
                `serviceType` TEXT NOT NULL,
                `date` TEXT NOT NULL,
                `animalId` INTEGER NOT NULL,
                `animalName` TEXT NOT NULL,
                `serviceCost` TEXT NOT NULL,
                PRIMARY KEY(`paymentId`, `serviceId`),
                FOREIGN KEY(`paymentId`) REFERENCES `payment_registers`(`id`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_payment_services_paymentId` " +
                "ON `payment_services` (`paymentId`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_payment_services_serviceId` " +
                "ON `payment_services` (`serviceId`)",
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `unpaid_services` (
                `serviceId` INTEGER NOT NULL,
                `serviceType` TEXT NOT NULL,
                `date` TEXT NOT NULL,
                `animalId` INTEGER NOT NULL,
                `animalName` TEXT NOT NULL,
                `clientId` INTEGER NOT NULL,
                `clientName` TEXT NOT NULL,
                `serviceCost` TEXT NOT NULL,
                `paymentId` INTEGER,
                `installment` INTEGER,
                `paidInstallments` INTEGER NOT NULL,
                PRIMARY KEY(`serviceId`)
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_unpaid_services_clientId` " +
                "ON `unpaid_services` (`clientId`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_unpaid_services_date` " +
                "ON `unpaid_services` (`date`)",
        )
    }
}

/**
 * 7 -> 8: cache de lectura del modulo de stock (#16). Mismo criterio que los cobros: estas tablas
 * solo se reemplazan con la respuesta del servidor, nunca desde la cola de sync.
 *
 * why: los movimientos se cachean porque el detalle muestra los ultimos 50 y tiene que abrirse sin
 * red; los lotes cuelgan del producto con CASCADE para no dejar huerfanos al refrescar.
 */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `inventory_categories` (
                `id` INTEGER NOT NULL,
                `name` TEXT NOT NULL,
                `cachedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `inventory_units` (
                `id` INTEGER NOT NULL,
                `name` TEXT NOT NULL,
                `cachedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `inventory_products` (
                `id` INTEGER NOT NULL,
                `name` TEXT NOT NULL,
                `categoryId` INTEGER NOT NULL,
                `categoryName` TEXT NOT NULL,
                `unitId` INTEGER NOT NULL,
                `unitName` TEXT NOT NULL,
                `description` TEXT,
                `costPrice` TEXT NOT NULL,
                `salePrice` TEXT NOT NULL,
                `stockQuantity` TEXT NOT NULL,
                `minStock` TEXT NOT NULL,
                `barcode` TEXT,
                `isMedication` INTEGER NOT NULL,
                `active` INTEGER NOT NULL,
                `createdAt` TEXT NOT NULL,
                `updatedAt` TEXT NOT NULL,
                `cachedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_products_categoryId` ON `inventory_products` (`categoryId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_products_name` ON `inventory_products` (`name`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_products_barcode` ON `inventory_products` (`barcode`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `inventory_batches` (
                `id` INTEGER NOT NULL,
                `productId` INTEGER NOT NULL,
                `lotNumber` TEXT NOT NULL,
                `expiryDate` TEXT,
                `quantity` TEXT NOT NULL,
                `createdAt` TEXT NOT NULL,
                `isExpired` INTEGER NOT NULL,
                `cachedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`productId`) REFERENCES `inventory_products`(`id`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_batches_productId` ON `inventory_batches` (`productId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_batches_expiryDate` ON `inventory_batches` (`expiryDate`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `inventory_movements` (
                `id` INTEGER NOT NULL,
                `productId` INTEGER NOT NULL,
                `quantity` TEXT NOT NULL,
                `movementType` TEXT NOT NULL,
                `reference` TEXT,
                `note` TEXT,
                `date` TEXT NOT NULL,
                `userId` INTEGER,
                `stockAfter` TEXT,
                `cachedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`productId`) REFERENCES `inventory_products`(`id`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_movements_productId` ON `inventory_movements` (`productId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_movements_date` ON `inventory_movements` (`date`)")
    }
}

/**
 * 8 -> 9: abonos parciales, referencia y ajustes granulares del cobro (#148).
 *
 * why: el detalle lee Room como fuente de verdad; sin los importes por pago y el desglose de
 * ajustes la pantalla no puede mostrar el saldo real ni las referencias que devuelve el servidor.
 */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE payment_registers ADD COLUMN paidAmount TEXT NOT NULL DEFAULT '0.00'")
        db.execSQL("ALTER TABLE payment_registers ADD COLUMN pendingAmount TEXT NOT NULL DEFAULT '0.00'")
        db.execSQL("ALTER TABLE payment_installments ADD COLUMN amount TEXT NOT NULL DEFAULT '0.00'")
        db.execSQL("ALTER TABLE payment_installments ADD COLUMN reference TEXT NOT NULL DEFAULT ''")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `payment_adjustments` (
                `paymentId` INTEGER NOT NULL,
                `id` INTEGER NOT NULL,
                `description` TEXT NOT NULL,
                `amount` TEXT NOT NULL,
                PRIMARY KEY(`paymentId`, `id`),
                FOREIGN KEY(`paymentId`) REFERENCES `payment_registers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_payment_adjustments_paymentId` " +
                "ON `payment_adjustments` (`paymentId`)",
        )
    }
}
