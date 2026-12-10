package com.medvet.android.feature.search

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchMergeTest {
    private fun localClient(localId: String, name: String, serverId: Int? = null) = SearchHit(
        kind = SearchKind.CLIENT,
        label = name,
        subtitle = "",
        localId = localId,
        serverId = serverId,
    )

    private fun remoteClient(serverId: Int, name: String) = SearchHit(
        kind = SearchKind.CLIENT,
        label = name,
        subtitle = "",
        serverId = serverId,
    )

    @Test
    fun `los resultados locales van primero y se conservan enteros`() {
        val local = listOf(localClient("a", "Ana"), localClient("b", "Ana"))
        val merged = mergeHits(local, emptyList())
        assertEquals(listOf("a", "b"), merged.map { it.localId })
    }

    @Test
    fun `el remoto ya sincronizado no duplica al local`() {
        val local = listOf(localClient("a", "Ana", serverId = 7))
        val merged = mergeHits(local, listOf(remoteClient(7, "Ana")))
        assertEquals(1, merged.size)
        assertEquals("a", merged.first().localId)
    }

    @Test
    fun `el remoto sin copia local se agrega despues`() {
        val local = listOf(localClient("a", "Ana", serverId = 7))
        val merged = mergeHits(local, listOf(remoteClient(8, "Bruno")))
        assertEquals(listOf("a", null), merged.map { it.localId })
        assertEquals(8, merged.last().serverId)
    }

    @Test
    fun `un local sin sincronizar descarta el remoto con el mismo nombre`() {
        val local = listOf(localClient("a", "Ana"))
        val merged = mergeHits(local, listOf(remoteClient(9, "ANA")))
        assertEquals(1, merged.size)
        assertEquals("a", merged.first().localId)
    }

    @Test
    fun `los remotos repetidos entre si se colapsan`() {
        val merged = mergeHits(emptyList(), listOf(remoteClient(3, "Ana"), remoteClient(3, "Ana")))
        assertEquals(1, merged.size)
    }
}
