package com.medvet.android.feature.clinical

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BoostersGroupingTest {
    private fun row(id: String, daysLeft: Long) = BoosterRow(
        vaccineLocalId = id,
        animalLocalId = "animal-$id",
        animalName = "Firulais $id",
        vaccineTypeName = "Rabia",
        booster = "2026-12-20",
        daysLeft = daysLeft,
    )

    @Test
    fun `separa vencidos de proximos y ordena por urgencia`() {
        val rows = listOf(row("a", 5), row("b", -3), row("c", 0), row("d", -10), row("e", 2))

        val groups = groupBoosters(rows, 30)

        assertEquals(listOf("d", "b"), groups.overdue.map { it.vaccineLocalId })
        assertEquals(listOf("c", "e", "a"), groups.upcoming.map { it.vaccineLocalId })
    }

    @Test
    fun `el refuerzo que vence hoy queda en proximos`() {
        val groups = groupBoosters(listOf(row("hoy", 0)), 7)

        assertTrue(groups.overdue.isEmpty())
        assertEquals(listOf("hoy"), groups.upcoming.map { it.vaccineLocalId })
    }

    @Test
    fun `la ventana de 7 dias excluye lo que esta mas lejos`() {
        val rows = listOf(row("cerca", 6), row("limite", 7), row("lejos", 8), row("vencido", -1))

        val groups = groupBoosters(rows, 7)

        assertEquals(listOf("vencido"), groups.overdue.map { it.vaccineLocalId })
        assertEquals(listOf("cerca", "limite"), groups.upcoming.map { it.vaccineLocalId })
    }

    @Test
    fun `la ventana de 30 dias incluye los refuerzos lejanos`() {
        val rows = listOf(row("cerca", 6), row("lejos", 20), row("fuera", 31))

        val groups = groupBoosters(rows, 30)

        assertEquals(listOf("cerca", "lejos"), groups.upcoming.map { it.vaccineLocalId })
    }

    @Test
    fun `lista vacia devuelve secciones vacias`() {
        val groups = groupBoosters(emptyList(), 15)

        assertTrue(groups.overdue.isEmpty())
        assertTrue(groups.upcoming.isEmpty())
    }

    @Test
    fun `las ventanas ofrecidas son 7 15 y 30 dias`() {
        assertEquals(listOf(7, 15, 30), BOOSTER_WINDOWS)
    }
}
