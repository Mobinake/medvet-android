package com.medvet.android.feature.clinical

import com.medvet.android.data.local.TimelineRow
import org.junit.Assert.assertEquals
import org.junit.Test

class AnimalHistoryFilterTest {
    private val rows = listOf(
        TimelineRow(kind = "consultation", localId = "c1", date = "2026-12-05", title = "Control"),
        TimelineRow(kind = "vaccine", localId = "v1", date = "2026-12-04", title = "Rabia"),
        TimelineRow(kind = "exam", localId = "e1", date = "2026-12-03", title = "Hemograma"),
        TimelineRow(kind = "vaccine", localId = "v2", date = "2026-12-02", title = "Moquillo"),
    )

    @Test
    fun `sin filtro devuelve toda la historia en el orden original`() {
        assertEquals(rows, filterTimeline(rows, null))
    }

    @Test
    fun `filtra solo las consultas`() {
        val filtered = filterTimeline(rows, "consultation")

        assertEquals(listOf("c1"), filtered.map { it.localId })
    }

    @Test
    fun `filtra solo las vacunas`() {
        val filtered = filterTimeline(rows, "vaccine")

        assertEquals(listOf("v1", "v2"), filtered.map { it.localId })
    }

    @Test
    fun `filtra solo los examenes`() {
        val filtered = filterTimeline(rows, "exam")

        assertEquals(listOf("e1"), filtered.map { it.localId })
    }

    @Test
    fun `un tipo sin registros devuelve lista vacia`() {
        assertEquals(emptyList<TimelineRow>(), filterTimeline(rows.take(1), "exam"))
    }
}
