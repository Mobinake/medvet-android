package com.medvet.android.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        SpecieEntity::class,
        BreedEntity::class,
        ColorEntity::class,
        ClientEntity::class,
        ClientContactEntity::class,
        AnimalEntity::class,
        AppointmentEntity::class,
        PendingSyncOpEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class MedVetDatabase : RoomDatabase() {
    abstract fun catalogDao(): CatalogDao

    abstract fun clientDao(): ClientDao

    abstract fun animalDao(): AnimalDao

    abstract fun appointmentDao(): AppointmentDao

    abstract fun pendingOpDao(): PendingOpDao

    abstract fun searchDao(): SearchDao
}
