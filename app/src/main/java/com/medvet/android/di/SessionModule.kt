package com.medvet.android.di

import com.medvet.android.core.datastore.ServerUrlStorage
import com.medvet.android.core.datastore.ServerUrlStore
import com.medvet.android.core.session.AuthGateway
import com.medvet.android.core.session.SessionCleaner
import com.medvet.android.core.session.SessionRepository
import com.medvet.android.core.session.SessionStorage
import com.medvet.android.core.session.SessionStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class SessionModule {
    @Binds
    @Singleton
    abstract fun bindAuthGateway(impl: SessionRepository): AuthGateway

    @Binds
    abstract fun bindSessionStorage(impl: SessionStore): SessionStorage

    @Binds
    abstract fun bindSessionCleaner(impl: SessionStore): SessionCleaner

    @Binds
    abstract fun bindServerUrlStorage(impl: ServerUrlStore): ServerUrlStorage
}
