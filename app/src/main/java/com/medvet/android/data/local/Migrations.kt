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
