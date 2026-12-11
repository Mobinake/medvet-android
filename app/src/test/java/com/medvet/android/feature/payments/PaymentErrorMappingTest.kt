package com.medvet.android.feature.payments

import com.medvet.android.R
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.toApiFailure
import com.medvet.android.testing.httpError
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

/** Mapeo de los codigos de dominio del contrato 2.13 a mensajes concretos (#14). */
class PaymentErrorMappingTest {
    @Test
    fun `PAYMENT_INVALID es un error de validacion del cobro`() {
        val error = httpError(
            422,
            """{"detail":"El descuento no puede superar el total.","code":"PAYMENT_INVALID"}""",
        )

        assertEquals(R.string.payment_error_invalid, paymentErrorRes(error))
    }

    @Test
    fun `PAYMENT_ALREADY_SETTLED avisa que el servicio ya fue cobrado`() {
        val error = httpError(
            409,
            """{"detail":"Alguno de los servicios ya fue cobrado.","code":"PAYMENT_ALREADY_SETTLED"}""",
        )

        assertEquals(R.string.payment_error_already_settled, paymentErrorRes(error))
    }

    @Test
    fun `INVOICING_NO_SERIE manda a configurar el timbrado`() {
        val error = httpError(
            409,
            """{"detail":"No hay serie activa.","code":"INVOICING_NO_SERIE"}""",
        )

        assertEquals(R.string.payment_error_no_serie, paymentErrorRes(error))
    }

    @Test
    fun `INVOICING_NUMBER_REGRESSION avisa que la numeracion no retrocede`() {
        val error = httpError(
            422,
            """{"detail":"El numero no puede retroceder.","code":"INVOICING_NUMBER_REGRESSION"}""",
        )

        assertEquals(R.string.invoicing_error_number_regression, paymentErrorRes(error))
    }

    @Test
    fun `INVOICING_SERIE_IN_USE avisa que la serie tiene facturas`() {
        val error = httpError(
            409,
            """{"detail":"La serie tiene facturas.","code":"INVOICING_SERIE_IN_USE"}""",
        )

        assertEquals(R.string.invoicing_error_serie_in_use, paymentErrorRes(error))
    }

    @Test
    fun `sin red el mensaje dice que el cobro requiere internet`() {
        assertEquals(R.string.payment_error_offline, paymentErrorRes(IOException("offline")))
    }

    @Test
    fun `un 409 sin codigo conocido cae al mensaje generico de conflicto`() {
        val error = httpError(409, """{"detail":"No se pudo crear el metodo de pago."}""")

        assertEquals(R.string.error_conflict, paymentErrorRes(error))
    }

    @Test
    fun `un 422 de pydantic sin codigo cae al mensaje generico de validacion`() {
        val error = httpError(422, """{"detail":[{"loc":["body","name"],"msg":"obligatorio"}]}""")

        assertEquals(R.string.error_validation, paymentErrorRes(error))
    }

    @Test
    fun `el codigo viaja en la ApiFailure mapeada`() {
        val failure = httpError(
            409,
            """{"detail":"x","code":"PAYMENT_ALREADY_SETTLED"}""",
        ).toApiFailure()

        assertEquals("PAYMENT_ALREADY_SETTLED", (failure as ApiFailure.Conflict).code)
    }
}
