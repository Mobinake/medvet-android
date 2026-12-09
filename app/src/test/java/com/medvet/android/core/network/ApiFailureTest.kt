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
    fun `ioexception se mapea a red`() {
        assertTrue(IOException("offline").toApiFailure() is ApiFailure.Network)
    }

    @Test
    fun `500 se mapea a error de servidor`() {
        val failure = httpError(500, "").toApiFailure()
        assertTrue(failure is ApiFailure.Server)
        assertEquals(500, (failure as ApiFailure.Server).statusCode)
    }
}
