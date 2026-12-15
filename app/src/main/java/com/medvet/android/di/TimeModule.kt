package com.medvet.android.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import javax.inject.Singleton

/**
 * why: el reloj es una dependencia inyectable para que los ViewModels que comparan contra "ahora"
 * se puedan testear con un instante fijo en vez de depender de la hora real de ejecucion — #94
 */
@Module
@InstallIn(SingletonComponent::class)
object TimeModule {
    /**
     * why: `Clock.systemDefaultZone()` fija la zona al construirse; el proceso es longevo y un
     * cambio de zona del dispositivo dejaria `dayRange` consultando el dia anterior — #94
     */
    @Provides
    @Singleton
    fun provideClock(): Clock = DeviceClock

    private object DeviceClock : Clock() {
        override fun getZone(): ZoneId = ZoneId.systemDefault()

        override fun withZone(zone: ZoneId): Clock = Clock.system(zone)

        override fun instant(): Instant = Instant.now()
    }
}
