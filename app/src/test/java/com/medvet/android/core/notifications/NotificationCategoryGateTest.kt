package com.medvet.android.core.notifications

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.testing.FakePendingOpDao
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class NotificationCategoryGateTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager: NotificationManager
        get() = app.getSystemService(NotificationManager::class.java)

    private class MemoryPreferences(var sync: Boolean = true) : NotificationPreferences {
        var lastSync: String? = null

        override suspend fun lastAppointmentsNotice(): String? = null

        override suspend fun setLastAppointmentsNotice(date: String) = Unit

        override suspend fun lastBoostersNotice(): String? = null

        override suspend fun setLastBoostersNotice(date: String) = Unit

        override suspend fun lastSyncNotice(): String? = lastSync

        override suspend fun setLastSyncNotice(date: String) {
            lastSync = date
        }

        override suspend fun permissionRequested(): Boolean = false

        override suspend fun setPermissionRequested(value: Boolean) = Unit

        override suspend fun syncEnabled(): Boolean = sync

        override suspend fun setSyncEnabled(enabled: Boolean) {
            sync = enabled
        }

        override suspend fun clear() = Unit
    }

    private fun terminalOp() = PendingSyncOpEntity(
        id = "op-1",
        entityType = "appointment",
        entityLocalId = "cita-1",
        operation = "transition",
        idempotencyKey = "clave-1",
        createdAt = 1L,
        attempts = 1,
        lastError = "La transición no es válida.",
        terminal = true,
    )

    @Test
    fun `con la categoria apagada no se publica el aviso de sync`() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        NotificationChannels.ensure(app)
        val pending = FakePendingOpDao()
        pending.insert(terminalOp())
        val preferences = MemoryPreferences(sync = false)
        val notifier = SyncIssueNotifier(pending, preferences, LocalNotifier(app))

        notifier.afterSync()

        assertTrue(shadowOf(manager).allNotifications.isEmpty())
        assertNull(preferences.lastSync)
    }
}
