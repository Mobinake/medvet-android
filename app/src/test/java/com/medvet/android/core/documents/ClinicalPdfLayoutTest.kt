package com.medvet.android.core.documents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Recorte del pie del PDF: el alto reservado (`FOOTER_HEIGHT`) solo admite unas pocas lineas y el
 * texto restante tiene que mostrar un indicador en vez de salirse de la pagina — #17
 */
class ClinicalPdfLayoutTest {
    @Test
    fun `recorta al maximo de lineas que entran`() {
        val lines = listOf("linea uno", "linea dos", "linea tres", "linea cuatro")

        val result = limitFooterLines(lines, maxLines = 2, ellipsis = "…", fits = { true })

        assertEquals(listOf("linea uno", "linea dos…"), result)
    }

    @Test
    fun `achica la ultima linea hasta que entre con el indicador`() {
        val lines = listOf("linea uno", "segunda linea larga", "resto descartado")

        val result = limitFooterLines(lines, maxLines = 2, ellipsis = "…", fits = { it.length <= 8 })

        assertEquals(2, result.size)
        assertEquals("linea uno", result[0])
        assertTrue("debe terminar en el indicador: ${result[1]}", result[1].endsWith("…"))
        assertTrue("debe entrar en el ancho: ${result[1]}", result[1].length <= 8)
    }

    @Test
    fun `si sobran lineas pero la ultima entra no la toca`() {
        val lines = listOf("uno", "dos", "tres")

        val result = limitFooterLines(lines, maxLines = 3, ellipsis = "…", fits = { true })

        assertEquals(lines, result)
    }

    @Test
    fun `si ni el indicador entra no agrega una cola que desborde`() {
        val lines = listOf("uno", "dos")

        val result = limitFooterLines(lines, maxLines = 1, ellipsis = "…", fits = { false })

        assertTrue("el resultado no puede superar el maximo: $result", result.size <= 1)
        assertTrue("no debe quedar texto sin indicador de recorte: $result", result.isEmpty())
    }
}
