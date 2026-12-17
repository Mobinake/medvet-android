package com.medvet.android.di

import com.medvet.android.BuildConfig
import com.medvet.android.core.network.ApiEndpoint
import com.medvet.android.core.network.AuthInterceptor
import com.medvet.android.core.network.AndroidConnectivityObserver
import com.medvet.android.core.network.BaseUrlInterceptor
import com.medvet.android.core.network.ConnectivityObserver
import com.medvet.android.core.network.LogoHttpClient
import com.medvet.android.core.network.TokenAuthenticator
import com.medvet.android.data.remote.InventoryApi
import com.medvet.android.data.remote.MedVetApi
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Named
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = true
        encodeDefaults = true
    }

    @Provides
    @Singleton
    fun provideLogging(): HttpLoggingInterceptor = HttpLoggingInterceptor().apply {
        level = if (BuildConfig.DEBUG) {
            HttpLoggingInterceptor.Level.BASIC
        } else {
            HttpLoggingInterceptor.Level.NONE
        }
    }

    @Provides
    @Named("plain")
    fun providePlainClient(
        baseUrlInterceptor: BaseUrlInterceptor,
        logging: HttpLoggingInterceptor,
    ): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(baseUrlInterceptor)
        .addInterceptor(logging)
        .build()

    @Provides
    @Singleton
    fun provideApiClient(
        baseUrlInterceptor: BaseUrlInterceptor,
        authInterceptor: AuthInterceptor,
        authenticator: TokenAuthenticator,
        logging: HttpLoggingInterceptor,
    ): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(baseUrlInterceptor)
        .addInterceptor(authInterceptor)
        .addInterceptor(logging)
        .authenticator(authenticator)
        .build()

    /**
     * why: los logos pueden vivir en un host externo y no llevan credenciales de la sesion, asi que
     * este cliente va sin [BaseUrlInterceptor] ni [AuthInterceptor]; ver [LogoHttpClient] — #78
     */
    @Provides
    @Named(LogoHttpClient.QUALIFIER)
    @Singleton
    fun provideLogoClient(): OkHttpClient = LogoHttpClient.build()

    @Provides
    @Named("plain")
    fun providePlainRetrofit(
        @Named("plain") client: OkHttpClient,
        json: Json,
        endpoint: ApiEndpoint,
    ): Retrofit = retrofit(client, json, endpoint)

    @Provides
    @Singleton
    fun provideRetrofit(client: OkHttpClient, json: Json, endpoint: ApiEndpoint): Retrofit =
        retrofit(client, json, endpoint)

    @Provides
    @Named("plain")
    fun providePlainApi(@Named("plain") retrofit: Retrofit): MedVetApi =
        retrofit.create(MedVetApi::class.java)

    @Provides
    @Singleton
    fun provideApi(retrofit: Retrofit): MedVetApi = retrofit.create(MedVetApi::class.java)

    /** Mismo Retrofit autenticado que [MedVetApi]; interfaz propia del modulo de stock — #16. */
    @Provides
    @Singleton
    fun provideInventoryApi(retrofit: Retrofit): InventoryApi =
        retrofit.create(InventoryApi::class.java)

    @Provides
    @Singleton
    fun provideConnectivityObserver(impl: AndroidConnectivityObserver): ConnectivityObserver = impl

    private fun retrofit(client: OkHttpClient, json: Json, endpoint: ApiEndpoint): Retrofit =
        Retrofit.Builder()
            .baseUrl(endpoint.baseUrl)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
}
