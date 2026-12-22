package com.medvet.android.core.platform

import org.junit.Assert.assertEquals
import org.junit.Test

class LanguageStoreTest {
    @Test
    fun `displayName devuelve nombres legibles en lugar de tags BCP-47`() {
        assertEquals("Español", LanguageStore.displayName(LanguageStore.SPANISH))
        assertEquals("Português (Brasil)", LanguageStore.displayName(LanguageStore.PORTUGUESE))
    }

    @Test
    fun `resolveLanguageTag prioriza eleccion explicita sobre el sistema`() {
        val resolved = LanguageStore.resolveLanguageTag(
            explicit = LanguageStore.SPANISH,
            systemLocaleTags = listOf("pt-BR"),
        )
        assertEquals(LanguageStore.SPANISH, resolved)
    }

    @Test
    fun `resolveLanguageTag respeta idioma por app o sistema cuando no hay eleccion explicita`() {
        assertEquals(
            LanguageStore.PORTUGUESE,
            LanguageStore.resolveLanguageTag(explicit = null, systemLocaleTags = listOf("pt-BR")),
        )
        assertEquals(
            LanguageStore.PORTUGUESE,
            LanguageStore.resolveLanguageTag(explicit = null, systemLocaleTags = listOf("pt")),
        )
        assertEquals(
            LanguageStore.SPANISH,
            LanguageStore.resolveLanguageTag(explicit = null, systemLocaleTags = listOf("es-AR")),
        )
    }

    @Test
    fun `resolveLanguageTag cae a espanol si el idioma del sistema no esta soportado`() {
        assertEquals(
            LanguageStore.SPANISH,
            LanguageStore.resolveLanguageTag(explicit = null, systemLocaleTags = listOf("en-US", "fr-FR")),
        )
        assertEquals(
            LanguageStore.SPANISH,
            LanguageStore.resolveLanguageTag(explicit = "en-US", systemLocaleTags = listOf("en-US")),
        )
        assertEquals(
            LanguageStore.SPANISH,
            LanguageStore.resolveLanguageTag(explicit = null, systemLocaleTags = listOf("ptu")),
        )
    }
}
