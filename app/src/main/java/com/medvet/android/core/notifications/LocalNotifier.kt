package com.medvet.android.core.notifications

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.medvet.android.MainActivity
import com.medvet.android.R
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Publica los avisos locales y degrada en silencio cuando el usuario rechazo el permiso.
 *
 * why: en API 33+ `POST_NOTIFICATIONS` es runtime; si se rechaza, la app sigue funcionando y los
 * metodos devuelven `false` en vez de tirar `SecurityException` — #17
 */
@Singleton
class LocalNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    fun canNotify(): Boolean = hasPermission() &&
        NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun notifyAppointments(count: Int): Boolean = post(
        channelId = NotificationChannels.APPOINTMENTS,
        id = ID_APPOINTMENTS,
        title = context.getString(R.string.notification_appointments_title),
        text = context.getString(R.string.notification_appointments_text, count),
        destination = DESTINATION_APPOINTMENTS,
    )

    fun notifyBoosters(count: Int): Boolean = post(
        channelId = NotificationChannels.BOOSTERS,
        id = ID_BOOSTERS,
        title = context.getString(R.string.notification_boosters_title),
        text = context.getString(R.string.notification_boosters_text, count),
        destination = DESTINATION_BOOSTERS,
    )

    fun notifyDocuments(count: Int): Boolean = post(
        channelId = NotificationChannels.DOCUMENTS,
        id = ID_DOCUMENTS,
        title = context.getString(R.string.notification_documents_title),
        text = context.getString(R.string.notification_documents_text, count),
        destination = DESTINATION_DOCUMENTS,
    )

    fun notifySyncIssues(count: Int): Boolean = post(
        channelId = NotificationChannels.SYNC,
        id = ID_SYNC,
        title = context.getString(R.string.notification_sync_title),
        text = context.getString(R.string.notification_sync_text, count),
        destination = DESTINATION_SYNC,
    )

    fun notifySyncFailure(): Boolean = post(
        channelId = NotificationChannels.SYNC,
        id = ID_SYNC,
        title = context.getString(R.string.notification_sync_title),
        text = context.getString(R.string.notification_sync_failed_text),
        destination = DESTINATION_SYNC,
    )

    private fun post(
        channelId: String,
        id: Int,
        title: String,
        text: String,
        destination: String,
    ): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        NotificationManagerCompat.from(context).notify(id, build(id, channelId, title, text, destination))
        true
    }.getOrDefault(false)

    private fun build(
        id: Int,
        channelId: String,
        title: String,
        text: String,
        destination: String,
    ): Notification {
        val open = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_DESTINATION, destination)
        }
        val pending = PendingIntent.getActivity(
            context,
            id,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_medvet)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
    }

    private fun hasPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    companion object {
        const val ID_APPOINTMENTS = 1701
        const val ID_BOOSTERS = 1702
        const val ID_DOCUMENTS = 1704
        const val ID_SYNC = 1703
        const val EXTRA_DESTINATION = "com.medvet.android.extra.DESTINATION"
        const val DESTINATION_APPOINTMENTS = "appointments"
        const val DESTINATION_BOOSTERS = "boosters"
        const val DESTINATION_DOCUMENTS = "documents"
        const val DESTINATION_SYNC = "sync"
    }
}

/**
 * true cuando la app todavia no tiene el permiso runtime de notificaciones (API 33+).
 * why: en API < 33 el permiso no existe y el boton debe abrir los ajustes del sistema — #17
 */
@ChecksSdkIntAtLeast(api = 33)
fun needsNotificationPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS,
    ) != PackageManager.PERMISSION_GRANTED
}
