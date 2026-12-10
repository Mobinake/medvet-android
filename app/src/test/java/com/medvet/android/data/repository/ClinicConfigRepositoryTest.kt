package com.medvet.android.data.repository

import com.medvet.android.data.remote.dto.ClinicConfigDto
import com.medvet.android.testing.FakeMedVetApi
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClinicConfigRepositoryTest {
    private val json = Json { explicitNulls = true; encodeDefaults = true }
    private val api = FakeMedVetApi()
    private val repository = ClinicConfigRepository(api)

    @Test
    fun `update no envia logo_url null y conserva el logo vigente`() = runBlocking {
        api.clinicConfig = ClinicConfigDto("₲", 10, "Pie anterior", "https://medvet.local/logo.png")

        val result = repository.update("₲", 20, "Pie nuevo")

        assertTrue(result.isSuccess)
        val body = api.lastClinicUpdate
        assertNotNull(body)
        val payload = json.encodeToString(body!!)
        assertFalse(payload.contains("logo_url"))
        assertFalse(payload.contains("null"))
        assertEquals("₲", body.currencySymbol)
        assertEquals(20, body.pagination)
        assertEquals("Pie nuevo", body.documentFooter)
        assertEquals("https://medvet.local/logo.png", result.getOrNull()?.logoUrl)
    }
}
