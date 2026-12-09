package com.medvet.android.di

import com.medvet.android.core.session.AuthGateway
import com.medvet.android.core.session.SessionRepository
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
}
