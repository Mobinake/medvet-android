package com.medvet.android.ui

import com.medvet.android.R
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.toApiFailure
import com.medvet.android.testing.httpError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorMessagesTest {
    @Test
    fun `400 muestra el detail del servidor`() {
        val error = httpError(400, "{\"detail\":\"El cliente ya existe.\"}")

        val failure = error.toApiFailure()

        assertTrue(failure is ApiFailure.BadRequest)
        assertEquals("El cliente ya existe.", failureDetail(failure))
        assertEquals(R.string.error_bad_request, error.messageRes())
    }

    @Test
    fun `409 muestra el detail del servidor`() {
        val error = httpError(409, "{\"detail\":\"El nombre ya está en uso.\"}")

        val failure = error.toApiFailure()

        assertTrue(failure is ApiFailure.Conflict)
        assertEquals("El nombre ya está en uso.", failureDetail(failure))
        assertEquals(R.string.error_conflict, error.messageRes())
    }

    @Test
    fun `404 muestra el detail del servidor`() {
        val error = httpError(404, "{\"detail\":\"Recurso inexistente.\"}")

        val failure = error.toApiFailure()

        assertTrue(failure is ApiFailure.NotFound)
        assertEquals("Recurso inexistente.", failureDetail(failure))
        assertEquals(R.string.error_not_found, error.messageRes())
    }

    @Test
    fun `422 con detail array une todos los mensajes legibles`() {
        val body = """{"detail":[{"type":"value_error","loc":["body","name"],"msg":"El nombre es obligatorio","input":""},{"type":"value_error","loc":["body","cedula"],"msg":"La cédula ya existe","input":"123"}]}"""
        val error = httpError(422, body)

        val failure = error.toApiFailure()

        assertTrue(failure is ApiFailure.Validation)
        assertEquals(
            "name: El nombre es obligatorio; cedula: La cédula ya existe",
            failureDetail(failure),
        )
        assertEquals(R.string.error_validation, error.messageRes())
    }

    @Test
    fun `sin detail se usa el mensaje del tipo de error`() {
        assertEquals(null, failureDetail(ApiFailure.BadRequest()))
        assertEquals(R.string.error_generic, ApiFailure.Server(500).messageRes())
        assertEquals(R.string.error_network, ApiFailure.Network(java.io.IOException("x")).messageRes())
    }
}
