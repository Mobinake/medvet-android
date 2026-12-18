package com.medvet.android.core.notifications

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.medvet.android.core.documents.documentsExpiringSoon
import com.medvet.android.data.local.AppointmentDao
import com.medvet.android.data.local.VaccineDao
import com.medvet.android.data.repository.DocumentsRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first

/**
 * Aviso diario local: citas de manana y refuerzos que vencen en los proximos 7 dias.
 *
 * why: la agenda y las vacunas ya viven en Room; el worker no necesita red y deduplica por fecha en
 * DataStore para no repetir el mismo aviso el mismo dia — #17
 */
@HiltWorker
class ReminderWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val appointments: AppointmentDao,
    private val vaccines: VaccineDao,
    private val documents: DocumentsRepository,
    private val preferences: NotificationPreferences,
    private val notifier: LocalNotifier,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        // why: sin permiso o con el canal deshabilitado no se intenta publicar; no es un error — #17
        if (!notifier.canNotify()) return Result.success()

        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        val (from, to) = dayRange(today.plusDays(1), zone)
        val plan = planReminders(
            // why: se reusan las consultas existentes de los DAOs (rango de citas y refuerzos) para
            // no tocar el esquema Room ni los fakes de tests — #17
            appointments = appointments.observeRange(from, to).first(),
            vaccines = vaccines.observeBoosters().first(),
            today = today,
            zone = zone,
            lastAppointmentsNotice = preferences.lastAppointmentsNotice(),
            lastBoostersNotice = preferences.lastBoostersNotice(),
        )

        if (plan.notifyAppointments && preferences.appointmentsEnabled() &&
            notifier.notifyAppointments(plan.appointments.size)
        ) {
            preferences.setLastAppointmentsNotice(today.toString())
        }
        if (plan.notifyBoosters && preferences.boostersEnabled() &&
            notifier.notifyBoosters(plan.boosters.size)
        ) {
            preferences.setLastBoostersNotice(today.toString())
        }
        // why: los documentos son online-only y no tienen tabla Room; sin red el aviso se omite sin
        // romper el resto del worker — #146
        val expiringDocuments = runCatching { documents.listDocuments().getOrNull().orEmpty() }
            .getOrDefault(emptyList())
            .let { documentsExpiringSoon(it, today) }
        if (expiringDocuments.isNotEmpty() && preferences.documentsEnabled() &&
            shouldNotify(preferences.lastDocumentsNotice(), today) &&
            notifier.notifyDocuments(expiringDocuments.size)
        ) {
            preferences.setLastDocumentsNotice(today.toString())
        }
        return Result.success()
    }
}
