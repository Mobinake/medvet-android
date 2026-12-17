package com.medvet.android.feature

import com.medvet.android.R
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.feature.payments.paymentErrorRes
import com.medvet.android.feature.payments.paymentReadErrorRes
import com.medvet.android.feature.stock.stockErrorRes
import com.medvet.android.feature.stock.stockReadErrorRes
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

class OfflineReadErrorsTest {
    @Test
    fun `lectura de impagos sin red distingue cache de lista vacia`() {
        val offline = IOException("offline")

        assertEquals(R.string.payment_unpaid_offline_cached, paymentReadErrorRes(offline, hasCache = true))
        assertEquals(R.string.payment_unpaid_offline_empty, paymentReadErrorRes(offline, hasCache = false))
    }

    @Test
    fun `escritura de cobro sin red conserva el mensaje de online-only`() {
        assertEquals(R.string.payment_error_offline, paymentErrorRes(IOException("offline")))
    }

    @Test
    fun `lectura de stock sin red distingue cache de detalle ausente`() {
        val offline = IOException("offline")

        assertEquals(R.string.stock_detail_offline_cached, stockReadErrorRes(offline, hasCache = true))
        assertEquals(R.string.stock_detail_offline_empty, stockReadErrorRes(offline, hasCache = false))
    }

    @Test
    fun `errores que no son de red conservan el mapeo de dominio`() {
        val forbidden = ApiFailure.Forbidden()

        assertEquals(R.string.error_forbidden, paymentReadErrorRes(forbidden, hasCache = true))
        assertEquals(R.string.stock_error_offline, stockErrorRes(IOException("offline")))
        assertEquals(R.string.error_forbidden, stockReadErrorRes(forbidden, hasCache = true))
    }
}
