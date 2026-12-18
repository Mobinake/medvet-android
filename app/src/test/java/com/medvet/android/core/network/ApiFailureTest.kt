package com.medvet.android.core.network

import java.io.IOException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException

class ApiFailureTest {
    private fun httpError(code: Int, body: String, headers: Map<String, String> = emptyMap()): HttpException {
        val raw = Response.Builder()
            .request(Request.Builder().url("https://medvet.local/api/v1/users").build())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("error")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        val errorBody = body.toResponseBody("application/json".toMediaType())
        return HttpException(retrofit2.Response.error<Any>(errorBody, raw))
    }

    @Test
    fun `409 se mapea a conflicto con detalle`() {
        val failure = httpError(409, """{"detail":"El email ya está en uso."}""").toApiFailure()
        assertTrue(failure is ApiFailure.Conflict)
        assertEquals("El email ya está en uso.", (failure as ApiFailure.Conflict).detail)
    }

    @Test
    fun `429 se mapea a bloqueo con retry after`() {
        val failure = httpError(429, """{"detail":"Demasiados intentos"}""", mapOf("Retry-After" to "90"))
            .toApiFailure()
        assertTrue(failure is ApiFailure.LockedOut)
        assertEquals(90, (failure as ApiFailure.LockedOut).retryAfterSeconds)
    }

    @Test
    fun `403 se mapea a permiso insuficiente`() {
        val failure = httpError(403, """{"detail":"Permiso insuficiente."}""").toApiFailure()
        assertTrue(failure is ApiFailure.Forbidden)
    }

    @Test
    fun `403 SIGNUP_CLOSED se mapea a registro cerrado`() {
        val failure = httpError(
            403,
            """{"detail":"El registro público está cerrado: ya existe un usuario.","code":"SIGNUP_CLOSED"}""",
        ).toApiFailure()
        assertTrue(failure is ApiFailure.SignupClosed)
        assertEquals(
            "El registro público está cerrado: ya existe un usuario.",
            (failure as ApiFailure.SignupClosed).detail,
        )
    }

    @Test
    fun `422 con detalle de pydantic en array arma un mensaje legible`() {
        val body = "{\"detail\":[{\"loc\":[\"body\",\"name\"],\"msg\":\"El nombre es obligatorio.\",\"type\":\"value_error\"}]}"

        val failure = httpError(422, body).toApiFailure()

        assertTrue(failure is ApiFailure.Validation)
        assertEquals("name: El nombre es obligatorio.", (failure as ApiFailure.Validation).detail)
    }

    @Test
    fun `422 con varios errores los concatena`() {
        val body = "{\"detail\":[{\"loc\":[\"body\",\"city\"],\"msg\":\"no admite null\"},{\"loc\":[\"body\",\"country\"],\"msg\":\"largo inválido\"}]}"

        val detail = (httpError(422, body).toApiFailure() as ApiFailure.Validation).detail

        assertEquals("city: no admite null; country: largo inválido", detail)
    }

    @Test
    fun `400 se mapea a bad request`() {
        val failure = httpError(400, "{\"detail\":\"La contraseña actual no coincide.\"}").toApiFailure()

        assertTrue(failure is ApiFailure.BadRequest)
        assertEquals("La contraseña actual no coincide.", (failure as ApiFailure.BadRequest).detail)
    }

    @Test
    fun `ioexception se mapea a red`() {
        assertTrue(IOException("offline").toApiFailure() is ApiFailure.Network)
    }

    @Test
    fun `404 se mapea a recurso inexistente`() {
        val failure = httpError(404, "{\"detail\":\"La mascota no existe.\"}")
            .toApiFailure()
        assertTrue(failure is ApiFailure.NotFound)
        assertEquals("La mascota no existe.", (failure as ApiFailure.NotFound).detail)
    }

    @Test
    fun `500 se mapea a error de servidor`() {
        val failure = httpError(500, "").toApiFailure()
        assertTrue(failure is ApiFailure.Server)
        assertEquals(500, (failure as ApiFailure.Server).statusCode)
    }
}
