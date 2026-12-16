package com.medvet.android.core.notifications

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.testing.FakePendingOpDao
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Una operacion terminal (rechazo 403/422) tiene que terminar en el aviso de problemas de sync — #17/#111 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SyncIssueNotifierTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager: NotificationManager
        get() = app.getSystemService(NotificationManager::class.java)

    private class MemoryPreferences : NotificationPreferences {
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

        override suspend fun clear() {
            lastSync = null
        }
    }

    private fun op(terminal: Boolean) = PendingSyncOpEntity(
        id = "op-1",
        entityType = "appointment",
        entityLocalId = "cita-1",
        operation = "transition",
        idempotencyKey = "clave-1",
        createdAt = 1L,
        attempts = 1,
        lastError = "La transición no es válida.",
        terminal = terminal,
    )

    @Test
    fun `una operacion terminal de cita dispara el aviso de sync`() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        NotificationChannels.ensure(app)
        val pending = FakePendingOpDao()
        pending.insert(op(terminal = true))
        val preferences = MemoryPreferences()
        val notifier = SyncIssueNotifier(pending, preferences, LocalNotifier(app))

        notifier.afterSync()

        val posted = shadowOf(manager).allNotifications
        assertEquals(1, posted.size)
        assertEquals(NotificationChannels.SYNC, posted.first().channelId)
        assertNotNull(preferences.lastSync)
        assertTrue(preferences.lastSync!!.isNotBlank())
    }

    @Test
    fun `una operacion reintentable no dispara el aviso`() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        NotificationChannels.ensure(app)
        val pending = FakePendingOpDao()
        pending.insert(op(terminal = false))
        val preferences = MemoryPreferences()
        val notifier = SyncIssueNotifier(pending, preferences, LocalNotifier(app))

        notifier.afterSync()

        assertTrue(shadowOf(manager).allNotifications.isEmpty())
        assertEquals(null, preferences.lastSync)
    }
}
