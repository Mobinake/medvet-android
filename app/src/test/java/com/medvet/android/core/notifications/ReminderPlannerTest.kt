package com.medvet.android.core.notifications

import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.VaccineEntity
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Decision de que avisar y dedupe diaria, sin Android ni WorkManager.
 * why: el worker puede repetirse el mismo dia; la logica pura es lo que se verifica — #17
 */
class ReminderPlannerTest {
    private val zone: ZoneId = ZoneId.of("America/Asuncion")
    private val today = LocalDate.of(2026, 12, 11)

    private fun appointment(localId: String, at: LocalDateTime, status: String = "pending") =
        AppointmentEntity(
            localId = localId,
            animalLocalId = "animal-1",
            consultationTypeName = "Consulta",
            startAt = ZonedDateTime.of(at, zone).toInstant().toEpochMilli(),
            endAt = ZonedDateTime.of(at.plusMinutes(30), zone).toInstant().toEpochMilli(),
            status = status,
        )

    private fun vaccine(localId: String, booster: String?) = VaccineEntity(
        localId = localId,
        animalLocalId = "animal-1",
        date = "2026-11-01",
        vaccineTypeId = 1,
        booster = booster,
    )

    @Test
    fun `solo avisa las citas de manana que siguen vigentes`() {
        val appointments = listOf(
            appointment("manana", LocalDateTime.of(2026, 12, 12, 9, 0)),
            appointment("hoy", LocalDateTime.of(2026, 12, 11, 9, 0)),
            appointment("cancelada", LocalDateTime.of(2026, 12, 12, 11, 0), status = "cancelled"),
            appointment("confirmada", LocalDateTime.of(2026, 12, 12, 15, 0), status = "confirmed"),
        )

        val selected = appointmentsOn(appointments, today.plusDays(1), zone)

        assertEquals(listOf("manana", "confirmada"), selected.map { it.localId })
    }

    @Test
    fun `los refuerzos se avisan entre hoy y siete dias`() {
        val vaccines = listOf(
            vaccine("hoy", today.toString()),
            vaccine("limite", today.plusDays(7).toString()),
            vaccine("vencido", today.minusDays(1).toString()),
            vaccine("lejano", today.plusDays(8).toString()),
            vaccine("invalido", "no-es-fecha"),
            vaccine("sin-refuerzo", null),
        )

        val selected = boostersDueSoon(vaccines, today)

        assertEquals(listOf("hoy", "limite"), selected.map { it.localId })
    }

    @Test
    fun `la dedupe evita repetir el aviso el mismo dia`() {
        assertTrue(shouldNotify(null, today))
        assertTrue(shouldNotify("", today))
        assertTrue(shouldNotify("2026-12-10", today))
        assertFalse(shouldNotify("2026-12-11", today))
    }

    @Test
    fun `el plan avisa una vez por dia y no cuando no hay nada`() {
        val appointments = listOf(appointment("manana", LocalDateTime.of(2026, 12, 12, 9, 0)))
        val vaccines = listOf(vaccine("refuerzo", today.plusDays(3).toString()))

        val first = planReminders(
            appointments = appointments,
            vaccines = vaccines,
            today = today,
            zone = zone,
            lastAppointmentsNotice = null,
            lastBoostersNotice = null,
        )
        assertTrue(first.notifyAppointments)
        assertTrue(first.notifyBoosters)
        assertEquals(1, first.appointments.size)
        assertEquals(1, first.boosters.size)

        val repeated = planReminders(
            appointments = appointments,
            vaccines = vaccines,
            today = today,
            zone = zone,
            lastAppointmentsNotice = today.toString(),
            lastBoostersNotice = today.toString(),
        )
        assertFalse(repeated.notifyAppointments)
        assertFalse(repeated.notifyBoosters)

        val empty = planReminders(
            appointments = emptyList(),
            vaccines = emptyList(),
            today = today,
            zone = zone,
            lastAppointmentsNotice = null,
            lastBoostersNotice = null,
        )
        assertFalse(empty.hasNotifications)
    }

    @Test
    fun `el rango de un dia local dura 24 horas`() {
        val (from, to) = dayRange(today, ZoneId.of("UTC"))

        assertEquals(today.atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli(), from)
        assertEquals(24 * 60 * 60 * 1000L, to - from)
    }

    @Test
    fun `el retraso inicial apunta a la proxima 8 de la manana`() {
        val morning = LocalDateTime.of(2026, 12, 11, 7, 30)
        assertEquals(
            30 * 60_000L,
            ReminderScheduler.initialDelayUntil(ReminderScheduler.REMINDER_HOUR, morning).toMillis(),
        )

        val evening = LocalDateTime.of(2026, 12, 11, 21, 0)
        assertEquals(
            (11 * 60 + 0) * 60_000L,
            ReminderScheduler.initialDelayUntil(ReminderScheduler.REMINDER_HOUR, evening).toMillis(),
        )
    }
}
