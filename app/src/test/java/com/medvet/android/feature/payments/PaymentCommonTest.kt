package com.medvet.android.feature.payments

import org.junit.Assert.assertEquals
import org.junit.Test

class PaymentCommonTest {
    @Test
    fun `el comprobante une lineas no vacias con salto de linea`() {
        val text = receiptText(
            listOf(
                "  Comprobante de cobro  ",
                "",
                "Cliente: Ana Vera",
                "   ",
                "Total cobrado: ₲ 95.000",
            ),
        )

        assertEquals(
            "Comprobante de cobro\nCliente: Ana Vera\nTotal cobrado: ₲ 95.000",
            text,
        )
    }
}
