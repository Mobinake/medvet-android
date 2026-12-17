package com.medvet.android.di

import com.medvet.android.core.sync.AttachmentStore
import com.medvet.android.core.sync.DataStoreSyncStateStore
import com.medvet.android.core.sync.DefaultSyncConflictRetrier
import com.medvet.android.core.sync.FileAttachmentStore
import com.medvet.android.core.sync.LocalSessionWiper
import com.medvet.android.core.sync.SessionDataWiper
import com.medvet.android.core.sync.SyncConflictRetrier
import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.core.sync.SyncRunner
import com.medvet.android.core.sync.SyncScheduler
import com.medvet.android.core.sync.SyncStateStore
import com.medvet.android.core.sync.SyncTrigger
import com.medvet.android.core.sync.SyncWorkQueue
import com.medvet.android.core.sync.WorkManagerSyncQueue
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

    @Binds
    @Singleton
    abstract fun bindSyncTrigger(impl: SyncScheduler): SyncTrigger

    @Binds
    @Singleton
    abstract fun bindSyncWorkQueue(impl: WorkManagerSyncQueue): SyncWorkQueue

    @Binds
    @Singleton
    abstract fun bindSyncRunner(impl: SyncEngine): SyncRunner

    @Binds
    @Singleton
    abstract fun bindAttachmentStore(impl: FileAttachmentStore): AttachmentStore

    @Binds
    @Singleton
    abstract fun bindSessionDataWiper(impl: LocalSessionWiper): SessionDataWiper

    @Binds
    @Singleton
    abstract fun bindSyncConflictRetrier(impl: DefaultSyncConflictRetrier): SyncConflictRetrier
}
