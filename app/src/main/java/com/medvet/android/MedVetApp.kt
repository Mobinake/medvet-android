package com.medvet.android

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.medvet.android.core.notifications.NotificationChannels
import com.medvet.android.core.notifications.ReminderScheduler
import com.medvet.android.core.session.AuthGateway
import com.medvet.android.core.session.SessionState
import com.medvet.android.core.sync.SyncScheduler
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@HiltAndroidApp
class MedVetApp : Application(), Configuration.Provider {
    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var syncScheduler: SyncScheduler

    @Inject
    lateinit var auth: AuthGateway

    @Inject
    lateinit var reminderScheduler: ReminderScheduler

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // why: los canales se crean una vez al arrancar; crear notificaciones sin canal en API 26+
        // las descarta en silencio — #17
        NotificationChannels.ensure(this)
        appScope.launch {
            auth.bootstrap()
            val state = auth.state.first { it !is SessionState.Loading }
            if (state is SessionState.LoggedIn) {
                // why: ademas del sync al abrir, un trabajo periodico mantiene la agenda fresca
                // aunque la app quede en segundo plano — #48
                syncScheduler.requestSync()
                syncScheduler.requestPeriodicSync()
                reminderScheduler.requestPeriodicReminders()
            }
        }
        appScope.launch {
            // why: un login posterior al arranque tambien debe programar los avisos diarios; el
            // enqueue es idempotente (KEEP) — #17
            auth.state.collect { state ->
                if (state is SessionState.LoggedIn) reminderScheduler.requestPeriodicReminders()
            }
        }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()
}
