package com.medvet.android.feature.agenda

import com.medvet.android.R
import com.medvet.android.domain.model.AppointmentStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppointmentTransitionsTest {
    @Test
    fun `pendiente ofrece confirmar cancelar y no presentado`() {
        val actions = availableTransitions(AppointmentStatus.PENDING)
        assertEquals(
            listOf(
                AppointmentStatus.CONFIRMED,
                AppointmentStatus.CANCELLED,
                AppointmentStatus.NO_SHOW,
            ),
            actions.map { it.target },
        )
        assertEquals(R.string.appointment_confirm, actions.first().labelRes)
        assertEquals(R.string.appointment_action_no_show, actions.last().labelRes)
    }

    @Test
    fun `confirmada expone iniciar consulta`() {
        val confirmed = availableTransitions(AppointmentStatus.CONFIRMED)
        assertEquals(AppointmentStatus.IN_CONSULTATION, confirmed.first().target)
        assertEquals(R.string.appointment_start_consultation, confirmed.first().labelRes)
    }

    @Test
    fun `en consulta no ofrece transicion directa a atendida`() {
        val inConsultation = availableTransitions(AppointmentStatus.IN_CONSULTATION)
        assertEquals(listOf(AppointmentStatus.CANCELLED), inConsultation.map { it.target })
    }

    @Test
    fun `en consulta finalizar atencion usa el flujo de consulta`() {
        assertEquals(
            R.string.appointment_finish_attention,
            attendActionLabelRes(AppointmentStatus.IN_CONSULTATION),
        )
        assertEquals(
            R.string.clinical_attend_appointment,
            attendActionLabelRes(AppointmentStatus.CONFIRMED),
        )
    }

    @Test
    fun `estados terminales no ofrecen transiciones`() {
        listOf(
            AppointmentStatus.ATTENDED,
            AppointmentStatus.CANCELLED,
            AppointmentStatus.NO_SHOW,
        ).forEach { status ->
            assertTrue(availableTransitions(status).isEmpty())
        }
    }
}
