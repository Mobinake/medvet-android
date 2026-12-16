package com.medvet.android.feature.settings

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsScreenTest {
    @Test
    fun `el aviso de guardado espera tres segundos antes de consumirse`() = runTest {
        assertEquals(3_000L, SETTINGS_SAVED_CONFIRMATION_VISIBLE_MS)
        var consumed = 0
        val job = launch { awaitSavedConfirmationVisible { consumed++ } }

        advanceTimeBy(2_999)
        runCurrent()
        assertEquals("no debe consumirse en el primer frame", 0, consumed)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, consumed)
        assertTrue(job.isCompleted)
    }
}
