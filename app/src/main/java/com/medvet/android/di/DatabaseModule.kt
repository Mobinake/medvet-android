package com.medvet.android.di

import android.content.Context
import androidx.room.Room
import com.medvet.android.data.local.AnimalDao
import com.medvet.android.data.local.AppointmentDao
import com.medvet.android.data.local.CatalogDao
import com.medvet.android.data.local.ClientDao
import com.medvet.android.data.local.ClinicalCatalogDao
import com.medvet.android.data.local.ConsultationDao
import com.medvet.android.data.local.ExamDao
import com.medvet.android.data.local.LocalDataCleaner
import com.medvet.android.data.local.MIGRATION_1_2
import com.medvet.android.data.local.MIGRATION_2_3
import com.medvet.android.data.local.MIGRATION_3_4
import com.medvet.android.data.local.MIGRATION_4_5
import com.medvet.android.data.local.MIGRATION_5_6
import com.medvet.android.data.local.MIGRATION_6_7
import com.medvet.android.data.local.MIGRATION_7_8
import com.medvet.android.data.local.MIGRATION_8_9
import com.medvet.android.data.local.MedVetDatabase
import com.medvet.android.data.local.InventoryDao
import com.medvet.android.data.local.PaymentDao
import com.medvet.android.data.local.PendingOpDao
import com.medvet.android.data.local.RoomDataCleaner
import com.medvet.android.data.local.TimelineDao
import com.medvet.android.data.local.VaccineDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): MedVetDatabase =
        Room.databaseBuilder(context, MedVetDatabase::class.java, "medvet.db")
            .addMigrations(
                MIGRATION_1_2,
                MIGRATION_2_3,
                MIGRATION_3_4,
                MIGRATION_4_5,
                MIGRATION_5_6,
                MIGRATION_6_7,
                MIGRATION_7_8,
                MIGRATION_8_9,
            )
            .build()

    @Provides
    fun provideClinicalCatalogDao(db: MedVetDatabase): ClinicalCatalogDao = db.clinicalCatalogDao()

    @Provides
    fun provideConsultationDao(db: MedVetDatabase): ConsultationDao = db.consultationDao()

    @Provides
    fun provideVaccineDao(db: MedVetDatabase): VaccineDao = db.vaccineDao()

    @Provides
    fun provideExamDao(db: MedVetDatabase): ExamDao = db.examDao()

    @Provides
    fun provideTimelineDao(db: MedVetDatabase): TimelineDao = db.timelineDao()

    @Provides
    fun provideCatalogDao(db: MedVetDatabase): CatalogDao = db.catalogDao()

    @Provides
    fun provideClientDao(db: MedVetDatabase): ClientDao = db.clientDao()

    @Provides
    fun provideAnimalDao(db: MedVetDatabase): AnimalDao = db.animalDao()

    @Provides
    fun provideAppointmentDao(db: MedVetDatabase): AppointmentDao = db.appointmentDao()

    @Provides
    fun providePendingOpDao(db: MedVetDatabase): PendingOpDao = db.pendingOpDao()

    @Provides
    fun providePaymentDao(db: MedVetDatabase): PaymentDao = db.paymentDao()

    @Provides
    fun provideInventoryDao(db: MedVetDatabase): InventoryDao = db.inventoryDao()

    @Provides
    fun provideLocalDataCleaner(db: MedVetDatabase): LocalDataCleaner = RoomDataCleaner(db)
}
