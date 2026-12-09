package com.medvet.android.di

import com.medvet.android.core.network.RetrofitTokenRefresher
import com.medvet.android.core.network.TokenRefresher
import com.medvet.android.core.security.CryptoManager
import com.medvet.android.core.security.KeystoreCryptoManager
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {
    @Binds
    @Singleton
    abstract fun bindCryptoManager(impl: KeystoreCryptoManager): CryptoManager

    @Binds
    @Singleton
    abstract fun bindTokenRefresher(impl: RetrofitTokenRefresher): TokenRefresher
}
