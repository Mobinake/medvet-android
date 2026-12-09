package com.medvet.android.di

import android.content.Context
import androidx.room.Room
import com.medvet.android.data.local.AnimalDao
import com.medvet.android.data.local.CatalogDao
import com.medvet.android.data.local.ClientDao
import com.medvet.android.data.local.MedVetDatabase
import com.medvet.android.data.local.PendingOpDao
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
        Room.databaseBuilder(context, MedVetDatabase::class.java, "medvet.db").build()

    @Provides
    fun provideCatalogDao(db: MedVetDatabase): CatalogDao = db.catalogDao()

    @Provides
    fun provideClientDao(db: MedVetDatabase): ClientDao = db.clientDao()

    @Provides
    fun provideAnimalDao(db: MedVetDatabase): AnimalDao = db.animalDao()

    @Provides
    fun providePendingOpDao(db: MedVetDatabase): PendingOpDao = db.pendingOpDao()
}
