package com.medvet.android.data.repository

import com.medvet.android.data.remote.dto.ClinicConfigDto
import com.medvet.android.domain.model.ClinicProfile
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

    @Test
    fun `update envia el perfil clinico recortado y sin logo_url`() = runBlocking {
        api.clinicConfig = ClinicConfigDto(
            currencySymbol = "₲",
            pagination = 10,
            documentFooter = "Pie",
            logoUrl = "https://medvet.local/logo.png",
        )

        val result = repository.update(
            " ₲ ",
            15,
            "Pie nuevo",
            ClinicProfile(
                commercialName = " MedVet Centro ",
                legalName = "Centro Veterinario S.A.",
                taxId = "80012345-6",
                address = "Avda. España 1234",
                phone = "+595 21 123 456",
                whatsApp = "+595 981 111 222",
                contactEmail = "contacto@medvet.local",
                bankName = "Banco Uno",
                bankAccountName = "Centro Veterinario S.A.",
                bankAccountNumber = "1234567890",
                bankIban = "PY00-0000",
                bankAlias = "medvet.centro",
            ),
        )

        assertTrue(result.isSuccess)
        val body = api.lastClinicUpdate!!
        val payload = json.encodeToString(body)
        assertFalse(payload.contains("logo_url"))
        assertFalse(payload.contains("null"))
        assertEquals("MedVet Centro", body.commercialName)
        assertEquals("80012345-6", body.taxId)
        assertEquals("contacto@medvet.local", body.contactEmail)
        assertEquals("medvet.centro", body.bankAlias)
        assertEquals("₲", body.currencySymbol)
        assertEquals("MedVet Centro", result.getOrNull()?.profile?.commercialName)
        assertEquals("medvet.centro", result.getOrNull()?.profile?.bankAlias)
    }

    @Test
    fun `load mapea los campos institucionales y bancarios`() = runBlocking {
        api.clinicConfig = ClinicConfigDto(
            currencySymbol = "₲",
            pagination = 10,
            documentFooter = "Pie",
            logoUrl = null,
            commercialName = "MedVet Centro",
            legalName = "Centro Veterinario S.A.",
            taxId = "80012345-6",
            address = "Avda. España 1234",
            phone = "+595 21 123 456",
            whatsapp = "+595 981 111 222",
            contactEmail = "contacto@medvet.local",
            bankName = "Banco Uno",
            bankAccountName = "Centro Veterinario S.A.",
            bankAccountNumber = "1234567890",
            bankIban = "PY00-0000",
            bankAlias = "medvet.centro",
        )

        val config = repository.load().getOrThrow()

        assertEquals("MedVet Centro", config.profile.commercialName)
        assertEquals("Centro Veterinario S.A.", config.profile.legalName)
        assertEquals("80012345-6", config.profile.taxId)
        assertEquals("Avda. España 1234", config.profile.address)
        assertEquals("+595 21 123 456", config.profile.phone)
        assertEquals("+595 981 111 222", config.profile.whatsApp)
        assertEquals("contacto@medvet.local", config.profile.contactEmail)
        assertEquals("Banco Uno", config.profile.bankName)
        assertEquals("Centro Veterinario S.A.", config.profile.bankAccountName)
        assertEquals("1234567890", config.profile.bankAccountNumber)
        assertEquals("PY00-0000", config.profile.bankIban)
        assertEquals("medvet.centro", config.profile.bankAlias)
    }
}
