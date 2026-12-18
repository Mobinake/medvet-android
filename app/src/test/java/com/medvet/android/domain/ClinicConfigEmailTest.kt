package com.medvet.android.domain

import com.medvet.android.domain.model.ClinicConfig
import com.medvet.android.domain.model.SmtpEncryption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClinicConfigEmailTest {
    private fun config(host: String? = "smtp.medvet.local", from: String? = "clinica@medvet.local") =
        ClinicConfig(
            currencySymbol = "₲",
            pagination = 10,
            documentFooter = "",
            smtpHost = host,
            smtpFromEmail = from,
            smtpEncryption = SmtpEncryption.STARTTLS,
        )

    @Test
    fun `smtp configurado exige host y remitente`() {
        assertTrue(config().smtpConfigured)
        assertFalse(config(host = null).smtpConfigured)
        assertFalse(config(host = "  ").smtpConfigured)
        assertFalse(config(from = null).smtpConfigured)
        assertFalse(config(from = "").smtpConfigured)
    }

    @Test
    fun `los tres cifrados del contrato estan soportados`() {
        assertEquals(listOf("none", "starttls", "tls"), SmtpEncryption.ALL)
    }
}
