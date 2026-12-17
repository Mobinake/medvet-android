package com.medvet.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneActionsTest {
    @Test
    fun `normaliza el telefono para marcar`() {
        assertEquals("tel:+595981111111", telUri(" +595 981-111-111 "))
        assertNull(telUri("   "))
        assertNull(telUri("sin numero"))
    }

    @Test
    fun `arma el enlace wa me solo con digitos`() {
        assertEquals("https://wa.me/595981111111", whatsAppUri("+595 981 111 111"))
        assertEquals("https://wa.me/595981111111", whatsAppUri("00595 981 111 111"))
        assertNull(whatsAppUri("0981 111 111"))
        assertNull(whatsAppUri("   "))
        assertNull(whatsAppUri("--"))
    }
}
