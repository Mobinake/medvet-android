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
        ConsultationTypeEntity::class,
        VaccineTypeEntity::class,
        ExamCategoryEntity::class,
        ExamNameEntity::class,
        ConsultationEntity::class,
        VaccineEntity::class,
        ExamEntity::class,
        ExamNameRefEntity::class,
    ],
    version = 6,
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

    abstract fun clinicalCatalogDao(): ClinicalCatalogDao

    abstract fun consultationDao(): ConsultationDao

    abstract fun vaccineDao(): VaccineDao

    abstract fun examDao(): ExamDao

    abstract fun timelineDao(): TimelineDao
}
