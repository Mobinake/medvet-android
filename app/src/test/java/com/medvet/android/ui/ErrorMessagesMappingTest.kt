package com.medvet.android.ui

import com.medvet.android.R
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.testing.httpError
import org.junit.Assert.assertEquals
import org.junit.Test

class ErrorMessagesMappingTest {
    @Test
    fun `un 409 con codigo de dominio usa el mensaje del dominio`() {
        val error = httpError(
            409,
            """{"detail":"Alguno de los servicios ya fue cobrado.","code":"PAYMENT_ALREADY_SETTLED"}""",
        )

        assertEquals(R.string.payment_error_already_settled, error.messageRes())
    }

    @Test
    fun `un 422 con codigo de stock usa el mensaje de stock`() {
        val error = httpError(
            422,
            """{"detail":"El producto tiene trazabilidad por lote.","code":"LOT_REQUIRED"}""",
        )

        assertEquals(R.string.stock_error_lot_required, error.messageRes())
    }

    @Test
    fun `un 409 de superposicion de citas usa el mensaje de horario ocupado`() {
        val error = httpError(
            409,
            """{"detail":"La cita se superpone.","code":"CONFLICT_APPOINTMENT_OVERLAP"}""",
        )

        assertEquals(R.string.appointment_overlap, error.messageRes())
    }

    @Test
    fun `un 403 SIGNUP_CLOSED usa el mensaje de registro cerrado`() {
        val error = httpError(
            403,
            """{"detail":"El registro público está cerrado: ya existe un usuario.","code":"SIGNUP_CLOSED"}""",
        )

        assertEquals(R.string.error_signup_closed, error.messageRes())
    }

    @Test
    fun `un error con detail tecnico no se expone como texto de mensaje`() {
        val failure = ApiFailure.BadRequest("Traceback: NullPointerException en /api/v1/clients")

        assertEquals(R.string.error_bad_request, failure.messageRes())
        assertEquals(
            "Traceback: NullPointerException en /api/v1/clients",
            failureDetail(failure),
        )
    }
}
