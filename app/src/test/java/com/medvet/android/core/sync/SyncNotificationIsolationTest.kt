package com.medvet.android.core.sync

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Aislamiento de los avisos de sync: un fallo de DataStore/Room al notificar no puede cambiar el
 * resultado del trabajo, pero una cancelacion real si tiene que propagarse — #17
 */
class SyncNotificationIsolationTest {
    @Test
    fun `un fallo del aviso se absorbe`() = runTest {
        var ran = false

        isolateNotificationFailure {
            ran = true
            throw IOException("DataStore no disponible")
        }

        assertTrue("el aviso tiene que haberse intentado", ran)
    }

    @Test
    fun `una cancelacion se propaga`() = runTest {
        var cancelled = false

        try {
            isolateNotificationFailure { throw CancellationException("cancelado") }
        } catch (_: CancellationException) {
            cancelled = true
        }

        assertTrue("la cancelacion no puede tragarse", cancelled)
    }

    @Test
    fun `un aviso exitoso pasa sin cambios`() = runTest {
        var ran = false

        isolateNotificationFailure { ran = true }

        assertTrue(ran)
    }
}
