package com.medvet.android.core.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import com.medvet.android.R

/** Canales locales de la app; los avisos se agrupan para que el usuario pueda silenciarlos por tipo. */
object NotificationChannels {
    const val APPOINTMENTS = "medvet_appointments"
    const val BOOSTERS = "medvet_boosters"
    const val DOCUMENTS = "medvet_documents"
    const val SYNC = "medvet_sync"

    fun ensure(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        create(context, manager, APPOINTMENTS, R.string.channel_appointments_name, R.string.channel_appointments_desc)
        create(context, manager, BOOSTERS, R.string.channel_boosters_name, R.string.channel_boosters_desc)
        create(context, manager, DOCUMENTS, R.string.channel_documents_name, R.string.channel_documents_desc)
        create(context, manager, SYNC, R.string.channel_sync_name, R.string.channel_sync_desc)
    }

    private fun create(
        context: Context,
        manager: NotificationManager,
        id: String,
        nameRes: Int,
        descriptionRes: Int,
    ) {
        val channel = NotificationChannel(
            id,
            context.getString(nameRes),
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        channel.description = context.getString(descriptionRes)
        manager.createNotificationChannel(channel)
    }
}
