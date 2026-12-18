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
        PaymentMethodEntity::class,
        PaymentRegisterEntity::class,
        PaymentInstallmentEntity::class,
        PaymentAdjustmentEntity::class,
        PaymentServiceEntity::class,
        UnpaidServiceEntity::class,
        InventoryCategoryEntity::class,
        InventoryUnitEntity::class,
        ProductEntity::class,
        StockBatchEntity::class,
        StockMovementEntity::class,
    ],
    version = 9,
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

    abstract fun paymentDao(): PaymentDao

    abstract fun inventoryDao(): InventoryDao
}
