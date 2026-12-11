package com.medvet.android.core.notifications

import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.VaccineEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Ventana de aviso de refuerzos: los que vencen en los proximos 7 dias. */
const val BOOSTER_WINDOW_DAYS = 7L

/** Estados de cita que siguen vigentes para el aviso del dia siguiente. */
val ACTIVE_APPOINTMENT_STATUSES = setOf("pending", "confirmed")

/** Resultado de decidir que avisar hoy; la dedupe se resuelve contra la ultima fecha avisada. */
data class ReminderPlan(
    val appointments: List<AppointmentEntity> = emptyList(),
    val boosters: List<VaccineEntity> = emptyList(),
    val notifyAppointments: Boolean = false,
    val notifyBoosters: Boolean = false,
) {
    val hasNotifications: Boolean get() = notifyAppointments || notifyBoosters
}

/**
 * why: el worker corre una vez al dia, pero WorkManager puede repetirlo (reintentos, reinicio del
 * equipo); la fecha en DataStore evita el mismo aviso dos veces el mismo dia — #17
 */
fun shouldNotify(lastNoticeDate: String?, today: LocalDate): Boolean =
    lastNoticeDate.isNullOrBlank() || lastNoticeDate != today.toString()

/** Citas vigentes cuyo inicio cae en [day] segun la zona del equipo. */
fun appointmentsOn(
    appointments: List<AppointmentEntity>,
    day: LocalDate,
    zone: ZoneId,
): List<AppointmentEntity> = appointments
    .filter { it.status in ACTIVE_APPOINTMENT_STATUSES }
    .filter { Instant.ofEpochMilli(it.startAt).atZone(zone).toLocalDate() == day }
    .sortedBy { it.startAt }

/** Refuerzos con fecha entre hoy y hoy + [days]; los vencidos no se avisan por este canal. */
fun boostersDueSoon(
    vaccines: List<VaccineEntity>,
    today: LocalDate,
    days: Long = BOOSTER_WINDOW_DAYS,
): List<VaccineEntity> {
    val limit = today.plusDays(days)
    return vaccines
        .mapNotNull { vaccine ->
            val date = runCatching { LocalDate.parse(vaccine.booster.orEmpty()) }.getOrNull()
            if (date == null || date.isBefore(today) || date.isAfter(limit)) null else vaccine to date
        }
        .sortedBy { it.second }
        .map { it.first }
}

/** Rango [inicio, fin) en epoch millis de un dia local, para consultar `AppointmentDao`. */
fun dayRange(day: LocalDate, zone: ZoneId): Pair<Long, Long> =
    day.atStartOfDay(zone).toInstant().toEpochMilli() to
        day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

/** Decide que avisos corresponden hoy y si corresponde emitirlos (dedupe diaria por tipo). */
fun planReminders(
    appointments: List<AppointmentEntity>,
    vaccines: List<VaccineEntity>,
    today: LocalDate,
    zone: ZoneId,
    lastAppointmentsNotice: String?,
    lastBoostersNotice: String?,
): ReminderPlan {
    val tomorrowAppointments = appointmentsOn(appointments, today.plusDays(1), zone)
    val dueBoosters = boostersDueSoon(vaccines, today)
    return ReminderPlan(
        appointments = tomorrowAppointments,
        boosters = dueBoosters,
        notifyAppointments = tomorrowAppointments.isNotEmpty() &&
            shouldNotify(lastAppointmentsNotice, today),
        notifyBoosters = dueBoosters.isNotEmpty() &&
            shouldNotify(lastBoostersNotice, today),
    )
}
