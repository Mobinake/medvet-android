package com.medvet.android.feature.stock

import com.medvet.android.R
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.toApiFailure
import com.medvet.android.testing.httpError
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mapeo de los codigos de dominio del contrato 2.14 a mensajes concretos (#16). */
class StockErrorMappingTest {
    @Test
    fun `INSUFFICIENT_STOCK avisa del stock insuficiente`() {
        // why: el body del error se puede leer una sola vez; se mapea a ApiFailure y se consulta
        // sobre esa instancia (que es lo que hace el repositorio) — #16
        val failure = httpError(
            409,
            """{"detail":"Stock insuficiente. Disponible: 2.00, requerido: 5.00.","code":"INSUFFICIENT_STOCK"}""",
        ).toApiFailure()

        assertEquals(R.string.stock_error_insufficient_stock, stockErrorRes(failure))
        assertTrue(
            stockErrorDetail(failure).orEmpty(),
            stockErrorDetail(failure).orEmpty().contains("Disponible: 2.00"),
        )
    }

    @Test
    fun `LOT_REQUIRED pide el numero de lote`() {
        val failure = httpError(
            422,
            """{"detail":"El producto tiene trazabilidad por lote.","code":"LOT_REQUIRED"}""",
        ).toApiFailure()

        assertEquals(R.string.stock_error_lot_required, stockErrorRes(failure))
    }

    @Test
    fun `INVALID_STOCK_MOVEMENT explica que el signo o el tipo no corresponden`() {
        val failure = httpError(
            422,
            """{"detail":"Una salida debe tener cantidad negativa.","code":"INVALID_STOCK_MOVEMENT"}""",
        ).toApiFailure()

        assertEquals(R.string.stock_error_invalid_movement, stockErrorRes(failure))
        assertEquals("Una salida debe tener cantidad negativa.", stockErrorDetail(failure))
    }

    @Test
    fun `sin red el mensaje dice que el stock solo se modifica en linea`() {
        assertEquals(R.string.stock_error_offline, stockErrorRes(IOException("offline")))
    }

    @Test
    fun `un 409 sin codigo conocido cae al conflicto generico`() {
        val error = httpError(409, """{"detail":"El producto tiene historial de stock."}""")

        assertEquals(R.string.error_conflict, stockErrorRes(error))
    }

    @Test
    fun `un 422 de pydantic sin codigo cae a la validacion generica`() {
        val error = httpError(422, """{"detail":[{"loc":["body","quantity"],"msg":"obligatorio"}]}""")

        assertEquals(R.string.error_validation, stockErrorRes(error))
    }

    @Test
    fun `un 403 y un 404 conservan sus mensajes`() {
        assertEquals(R.string.error_forbidden, stockErrorRes(httpError(403, "{}")))
        assertEquals(R.string.error_not_found, stockErrorRes(httpError(404, "{}")))
    }

    @Test
    fun `el codigo viaja en la ApiFailure mapeada`() {
        val failure = httpError(
            422,
            """{"detail":"x","code":"LOT_REQUIRED"}""",
        ).toApiFailure()

        assertEquals("LOT_REQUIRED", (failure as ApiFailure.Validation).code)
    }
}
