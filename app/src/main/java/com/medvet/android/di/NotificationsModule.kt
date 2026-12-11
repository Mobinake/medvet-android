package com.medvet.android.di

import com.medvet.android.core.notifications.DataStoreNotificationPreferences
import com.medvet.android.core.notifications.NotificationPreferences
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class NotificationsModule {
    @Binds
    @Singleton
    abstract fun bindNotificationPreferences(
        impl: DataStoreNotificationPreferences,
    ): NotificationPreferences
}
