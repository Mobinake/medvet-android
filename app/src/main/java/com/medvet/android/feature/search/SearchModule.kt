package com.medvet.android.feature.search

import com.medvet.android.data.local.MedVetDatabase
import com.medvet.android.data.local.SearchDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object SearchModule {
    @Provides
    @Singleton
    fun provideSearchDao(db: MedVetDatabase): SearchDao = db.searchDao()
}
