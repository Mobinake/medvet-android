package com.medvet.android.core.notifications

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * El rechazo de `POST_NOTIFICATIONS` no rompe el flujo: los avisos se descartan en silencio.
 * why: en API 33+ publicar sin permiso lanza SecurityException — #17
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LocalNotifierTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager: NotificationManager
        get() = app.getSystemService(NotificationManager::class.java)

    @Test
    fun `sin permiso no publica y devuelve false`() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val notifier = LocalNotifier(app)

        assertFalse(notifier.canNotify())
        assertFalse(notifier.notifyAppointments(2))
        assertFalse(notifier.notifyBoosters(1))
        assertFalse(notifier.notifySyncIssues(1))
        assertTrue(shadowOf(manager).allNotifications.isEmpty())
    }

    @Test
    fun `con permiso publica el aviso en su canal`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        NotificationChannels.ensure(app)
        val notifier = LocalNotifier(app)

        assertTrue(notifier.canNotify())
        assertTrue(notifier.notifyAppointments(3))

        val posted = shadowOf(manager).allNotifications
        assertEquals(1, posted.size)
        assertEquals(NotificationChannels.APPOINTMENTS, posted.first().channelId)
    }

    @Test
    fun `needsNotificationPermission refleja el permiso runtime`() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertTrue(needsNotificationPermission(app))

        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(needsNotificationPermission(app))
    }

    @Test
    fun `los canales de citas refuerzos y sync quedan creados`() {
        NotificationChannels.ensure(app)

        val ids = shadowOf(manager).notificationChannels.map { it.id }
        assertTrue(ids.contains(NotificationChannels.APPOINTMENTS))
        assertTrue(ids.contains(NotificationChannels.BOOSTERS))
        assertTrue(ids.contains(NotificationChannels.SYNC))
    }

    @Test
    fun `cada aviso abre la pantalla correspondiente a su tipo`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        NotificationChannels.ensure(app)
        val notifier = LocalNotifier(app)

        assertTrue(notifier.notifyAppointments(1))
        assertEquals(
            LocalNotifier.DESTINATION_APPOINTMENTS,
            destinationOf(LocalNotifier.ID_APPOINTMENTS),
        )

        assertTrue(notifier.notifyBoosters(1))
        assertEquals(
            LocalNotifier.DESTINATION_BOOSTERS,
            destinationOf(LocalNotifier.ID_BOOSTERS),
        )

        assertTrue(notifier.notifySyncFailure())
        assertEquals(
            LocalNotifier.DESTINATION_SYNC,
            destinationOf(LocalNotifier.ID_SYNC),
        )
    }

    private fun destinationOf(id: Int): String? {
        val notification = shadowOf(manager).getNotification(id)
        val intent = shadowOf(notification.contentIntent).savedIntent
        return intent.getStringExtra(LocalNotifier.EXTRA_DESTINATION)
    }
}
