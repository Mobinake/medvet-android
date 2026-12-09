package com.medvet.android.di

import com.medvet.android.core.sync.DataStoreSyncStateStore
import com.medvet.android.core.sync.SyncStateStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class SyncModule {
    @Binds
    @Singleton
    abstract fun bindSyncStateStore(impl: DataStoreSyncStateStore): SyncStateStore
}
