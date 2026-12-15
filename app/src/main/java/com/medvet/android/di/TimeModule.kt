package com.medvet.android.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

/**
 * why: el reloj es una dependencia inyectable para que los ViewModels que comparan contra "ahora"
 * se puedan testear con un instante fijo en vez de depender de la hora real de ejecucion — #94
 */
@Module
@InstallIn(SingletonComponent::class)
object TimeModule {
    @Provides
    @Singleton
    fun provideClock(): Clock = Clock.systemDefaultZone()
}
