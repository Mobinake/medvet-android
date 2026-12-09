package com.medvet.android.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiEndpointTest {
    @Test
    fun `conserva el subpath y agrega slash final`() {
        val endpoint = ApiEndpoint()

        assertTrue(endpoint.override("http://192.0.2.10:8000/api"))

        assertEquals("/api/", endpoint.baseUrl.encodedPath)
        assertEquals("192.0.2.10", endpoint.baseUrl.host)
        assertEquals(8000, endpoint.baseUrl.port)
    }

    @Test
    fun `no duplica slash cuando la url ya lo trae`() {
        val endpoint = ApiEndpoint()

        assertTrue(endpoint.override("https://medvet.example.com/api/"))

        assertEquals("/api/", endpoint.baseUrl.encodedPath)
    }
}
