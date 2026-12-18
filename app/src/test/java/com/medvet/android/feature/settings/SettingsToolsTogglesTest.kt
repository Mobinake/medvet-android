package com.medvet.android.feature.settings

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.medvet.android.core.notifications.LocalNotifier
import com.medvet.android.core.notifications.NotificationPreferences
import com.medvet.android.data.remote.ExportApi
import com.medvet.android.data.repository.CsvExportRepository
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.ResponseBody
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SettingsToolsTogglesTest {
    private val dispatcher = StandardTestDispatcher()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val preferences = MemoryPreferences()
    private val api = object : ExportApi {
        override suspend fun clientsCsv(): Response<ResponseBody> = error("no usado")

        override suspend fun productsCsv(): Response<ResponseBody> = error("no usado")

        override suspend fun financeCsv(report: String, year: Int): Response<ResponseBody> =
            error("no usado")
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = SettingsToolsViewModel(
        exports = CsvExportRepository(api, File(app.cacheDir, "exports")),
        preferences = preferences,
        notifier = LocalNotifier(app),
    )

    @Test
    fun `los toggles leen y persisten cada categoria`() = runTest(dispatcher) {
        preferences.appointments = false
        val viewModel = viewModel()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.appointmentsEnabled)
        assertTrue(viewModel.uiState.value.boostersEnabled)
        assertTrue(viewModel.uiState.value.syncEnabled)

        viewModel.setAppointmentsEnabled(true)
        viewModel.setBoostersEnabled(false)
        viewModel.setSyncEnabled(false)
        advanceUntilIdle()

        assertTrue(preferences.appointments)
        assertFalse(preferences.boosters)
        assertFalse(preferences.sync)
        assertTrue(viewModel.uiState.value.appointmentsEnabled)
        assertFalse(viewModel.uiState.value.boostersEnabled)
        assertFalse(viewModel.uiState.value.syncEnabled)
    }

    private class MemoryPreferences : NotificationPreferences {
        var appointments = true
        var boosters = true
        var sync = true

        override suspend fun lastAppointmentsNotice(): String? = null

        override suspend fun setLastAppointmentsNotice(date: String) = Unit

        override suspend fun lastBoostersNotice(): String? = null

        override suspend fun setLastBoostersNotice(date: String) = Unit

        override suspend fun lastSyncNotice(): String? = null

        override suspend fun setLastSyncNotice(date: String) = Unit

        override suspend fun permissionRequested(): Boolean = true

        override suspend fun setPermissionRequested(value: Boolean) = Unit

        override suspend fun appointmentsEnabled(): Boolean = appointments

        override suspend fun setAppointmentsEnabled(enabled: Boolean) {
            appointments = enabled
        }

        override suspend fun boostersEnabled(): Boolean = boosters

        override suspend fun setBoostersEnabled(enabled: Boolean) {
            boosters = enabled
        }

        override suspend fun syncEnabled(): Boolean = sync

        override suspend fun setSyncEnabled(enabled: Boolean) {
            sync = enabled
        }

        override suspend fun clear() = Unit
    }
}
