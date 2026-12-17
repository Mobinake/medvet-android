package com.medvet.android.feature.reminders

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakeSyncTrigger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemindersOpenedTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeMedVetApi()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `marcar abierto agrega el chip local y sobrevive la recreacion`() = runTest {
        val handle = SavedStateHandle()
        val viewModel = RemindersViewModel(api, handle, FakeSyncTrigger())
        advanceUntilIdle()

        viewModel.markOpened(7)

        assertTrue(7 in viewModel.state.value.openedOwnerIds)
        val restored = RemindersViewModel(api, handle, FakeSyncTrigger())
        advanceUntilIdle()
        assertTrue(7 in restored.state.value.openedOwnerIds)
    }

    @Test
    fun `marcar dos veces al mismo cliente no duplica el chip`() = runTest {
        val viewModel = RemindersViewModel(api, SavedStateHandle(), FakeSyncTrigger())
        advanceUntilIdle()

        viewModel.markOpened(3)
        viewModel.markOpened(3)

        assertEquals(setOf(3), viewModel.state.value.openedOwnerIds)
    }
}
