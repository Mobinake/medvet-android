package com.medvet.android.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Cache de lectura del modulo de cobros (#14). El cobro es online-only: estas tablas nunca se
 * escriben desde la cola de sync, solo se reemplazan con la respuesta del servidor.
 */
@Entity(tableName = "payment_methods")
data class PaymentMethodEntity(
    @PrimaryKey val id: Int,
    val name: String,
)

@Entity(
    tableName = "payment_registers",
    indices = [Index("clientId"), Index("createdAt")],
)
data class PaymentRegisterEntity(
    @PrimaryKey val id: Int,
    val clientId: Int? = null,
    val clientName: String = "",
    val installment: Int = 1,
    val discountOrIncrease: String? = null,
    val total: String = "0.00",
    val paidAmount: String = "0.00",
    val pendingAmount: String = "0.00",
    val installmentValue: String = "0.00",
    /** Cuotas exactas separadas por `|`; la ultima absorbe el residuo del redondeo. */
    val installmentValues: String = "",
    val note: String = "",
    val fullyPaid: Boolean = false,
    val invoiceNumber: String? = null,
    val invoicePendingTimbrado: Boolean = false,
    val createdAt: String = "",
    val cachedAt: Long = 0L,
) {
    fun installmentValueList(): List<String> =
        installmentValues.split(SEPARATOR).filter { it.isNotBlank() }

    companion object {
        const val SEPARATOR = "|"

        fun joinInstallmentValues(values: List<String>): String = values.joinToString(SEPARATOR)
    }
}

@Entity(
    tableName = "payment_installments",
    indices = [Index("paymentId"), Index("paymentMethodId")],
    foreignKeys = [
        ForeignKey(
            entity = PaymentRegisterEntity::class,
            parentColumns = ["id"],
            childColumns = ["paymentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class PaymentInstallmentEntity(
    @PrimaryKey val id: Int,
    val paymentId: Int,
    val paymentMethodId: Int,
    val paymentMethodName: String = "",
    val date: String,
    val amount: String = "0.00",
    val reference: String = "",
    val position: Int = 0,
)

/** Ajuste firmado del cobro (negativo descuento, positivo recargo), inmutable tras el alta. */
@Entity(
    tableName = "payment_adjustments",
    primaryKeys = ["paymentId", "id"],
    indices = [Index("paymentId")],
    foreignKeys = [
        ForeignKey(
            entity = PaymentRegisterEntity::class,
            parentColumns = ["id"],
            childColumns = ["paymentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class PaymentAdjustmentEntity(
    val paymentId: Int,
    val id: Int,
    val description: String = "",
    val amount: String = "0.00",
)

@Entity(
    tableName = "payment_services",
    primaryKeys = ["paymentId", "serviceId"],
    indices = [Index("paymentId"), Index("serviceId")],
    foreignKeys = [
        ForeignKey(
            entity = PaymentRegisterEntity::class,
            parentColumns = ["id"],
            childColumns = ["paymentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class PaymentServiceEntity(
    val paymentId: Int,
    val serviceId: Int,
    val serviceType: String,
    val date: String,
    val animalId: Int,
    val animalName: String,
    val serviceCost: String,
)

/**
 * Lista de servicios impagos cacheada desde `GET /payments/unpaid`.
 *
 * why: Room es la unica fuente de lectura de la pantalla (funciona sin red) y la API solo la
 * refresca; cada fila se valida con [UnpaidRules] para no mostrar servicios ya cubiertos — #14
 */
@Entity(
    tableName = "unpaid_services",
    indices = [Index("clientId"), Index("date")],
)
data class UnpaidServiceEntity(
    @PrimaryKey val serviceId: Int,
    val serviceType: String,
    val date: String,
    val animalId: Int,
    val animalName: String,
    val clientId: Int,
    val clientName: String,
    val serviceCost: String,
    val paymentId: Int? = null,
    val installment: Int? = null,
    val paidInstallments: Int = 0,
)

/**
 * Regla de impago espejo de `Service.unpaid_qs()` del servidor: facturado no cuenta; con cobro
 * cuenta mientras queden cuotas; sin cobro solo si el costo existe y no es cero.
 */
object UnpaidRules {
    fun isUnpaid(
        serviceCost: String?,
        paidInstallments: Int,
        installment: Int?,
        invoiced: Boolean = false,
    ): Boolean {
        if (invoiced) return false
        // why: con abonos libres el conteo de filas puede igualar `installment` aunque quede saldo;
        // el servidor ya filtra por importe cubierto y la app no debe descartar esos servicios — #148
        if (installment != null) return true
        val cost = serviceCost?.trim()?.replace(',', '.')?.toBigDecimalOrNull() ?: return false
        return cost.signum() != 0
    }
}
