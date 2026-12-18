package com.medvet.android.data.repository

import com.medvet.android.core.network.toApiFailure
import com.medvet.android.data.local.PaymentAdjustmentEntity
import com.medvet.android.data.local.PaymentDao
import com.medvet.android.data.local.PaymentInstallmentEntity
import com.medvet.android.data.local.PaymentMethodEntity
import com.medvet.android.data.local.PaymentRegisterEntity
import com.medvet.android.data.local.PaymentServiceEntity
import com.medvet.android.data.local.UnpaidRules
import com.medvet.android.data.local.UnpaidServiceEntity
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.PaymentAdjustmentWriteDto
import com.medvet.android.data.remote.dto.PaymentCreateDto
import com.medvet.android.data.remote.dto.PaymentMethodWriteDto
import com.medvet.android.data.remote.dto.PaymentRegisterDto
import com.medvet.android.data.remote.dto.PaymentRowWriteDto
import com.medvet.android.data.remote.dto.PaymentUpdateDto
import com.medvet.android.data.remote.dto.UnpaidServiceDto
import com.medvet.android.di.IoDispatcher
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

enum class AdjustmentProblem { EXCEEDS_TOTAL, NEGATIVE_TOTAL }

/**
 * Aritmetica pura del cobro, espejo de `app/core/billing.py` del servidor:
 * cuotas 1..6 con el residuo en la ultima y limites de descuento/recargo — #14
 */
object PaymentMath {
    const val MAX_INSTALLMENTS = 6
    val INSTALLMENTS: List<Int> = (1..MAX_INSTALLMENTS).toList()

    /** Convierte lo escrito a mano ("150", "-15,5", " 1000 ") en importe de 2 decimales. */
    fun parseAdjustment(text: String): BigDecimal? {
        val clean = text.trim().replace(',', '.')
        if (clean.isBlank()) return null
        return clean.toBigDecimalOrNull()?.setScale(2, RoundingMode.HALF_UP)
    }

    fun parseMoney(value: String?): BigDecimal =
        value?.trim()?.replace(',', '.')?.toBigDecimalOrNull() ?: BigDecimal.ZERO

    /**
     * Valor de maquina para payloads y rutas (`95000.00`).
     * why: el contrato HTTP y los parsers siguen esperando decimal plano; la unica salida visible
     * al usuario pasa por [formatGs] — #142
     */
    fun formatMoney(value: BigDecimal): String =
        value.setScale(2, RoundingMode.HALF_UP).toPlainString()

    /**
     * Formato Guaranies para pantalla (`₲ 1.500.000`, `₲ 1.500.000,50`).
     * why: el guaraní no usa centavos en la práctica cotidiana; `.00` se omite y los decimales
     * reales se separan con coma — #142
     */
    fun formatGs(value: BigDecimal): String {
        val normalized = value.setScale(2, RoundingMode.HALF_UP)
        val negative = normalized.signum() < 0
        val plain = normalized.abs().toPlainString()
        val integer = plain.substringBefore('.').reversed().chunked(3).joinToString(".").reversed()
        val decimals = plain.substringAfter('.', "00")
        val number = if (decimals == "00") integer else "$integer,$decimals"
        return "₲ " + if (negative) "-$number" else number
    }

    fun formatGs(value: String): String = formatGs(parseMoney(value))
    fun totalFinal(total: BigDecimal, adjustment: BigDecimal?): BigDecimal =
        total.setScale(2, RoundingMode.HALF_UP)
            .add(adjustment ?: BigDecimal.ZERO)
            .setScale(2, RoundingMode.HALF_UP)

    /** Mismo limite que `build_payment`: |ajuste| <= total y total final no negativo. */
    fun adjustmentProblem(total: BigDecimal, adjustment: BigDecimal?): AdjustmentProblem? {
        val normalized = total.setScale(2, RoundingMode.HALF_UP)
        val value = adjustment ?: return null
        if (value.abs() > normalized) return AdjustmentProblem.EXCEEDS_TOTAL
        if (normalized.add(value) < BigDecimal.ZERO) return AdjustmentProblem.NEGATIVE_TOTAL
        return null
    }

    /**
     * Cuota regular del cobro: total / cuotas a centavos.
     *
     * why: con HALF_UP una cuota chica (0.03 en 6) redondeaba a 0.01 y la ultima quedaba en
     * negativo; si la cuota redondeada no deja lugar a las restantes se trunca, igual que
     * `installment_value` de `app/core/billing.py` — #77
     */
    private fun regularInstallment(total: BigDecimal, installment: Int): BigDecimal {
        val regular = total.divide(BigDecimal(installment), 2, RoundingMode.HALF_UP)
        if (regular.multiply(BigDecimal(installment - 1)) > total) {
            return total.divide(BigDecimal(installment), 2, RoundingMode.DOWN)
        }
        return regular
    }

    /**
     * Cuotas que suman exactamente el total: la cuota regular es total/cuotas redondeada a centavos
     * y la ultima absorbe el residuo (100 / 3 -> 33,33 + 33,33 + 33,34).
     */
    fun installmentValues(total: BigDecimal, installment: Int): List<String> {
        require(installment in 1..MAX_INSTALLMENTS) { "Cuotas invalidas: $installment" }
        val normalized = total.setScale(2, RoundingMode.HALF_UP)
        val regular = regularInstallment(normalized, installment)
        val values = MutableList(installment - 1) { regular }
        values += normalized.subtract(regular.multiply(BigDecimal(installment - 1)))
        return values.map { it.setScale(2, RoundingMode.HALF_UP).toPlainString() }
    }
}

data class PaymentInstallmentDraft(
    val paymentMethodId: Int,
    val date: String,
    /** Monto libre para un abono parcial; `null` deja que el servidor use la cuota fija. */
    val amount: String? = null,
    val reference: String = "",
)

data class PaymentAdjustmentDraft(
    val description: String,
    val amount: String,
)

data class PaymentDraft(
    val serviceIds: List<Int>,
    val installment: Int = 1,
    val discountOrIncrease: String? = null,
    val adjustments: List<PaymentAdjustmentDraft> = emptyList(),
    val note: String = "",
    val payments: List<PaymentInstallmentDraft> = emptyList(),
    val idempotencyKey: String = UUID.randomUUID().toString(),
) {
    fun toDto(): PaymentCreateDto = PaymentCreateDto(
        serviceIds = serviceIds,
        installment = installment,
        discountOrIncrease = discountOrIncrease,
        adjustments = adjustments.map { PaymentAdjustmentWriteDto(it.description, it.amount) },
        note = note.trim(),
        payments = payments.map {
            PaymentRowWriteDto(it.paymentMethodId, it.date, it.amount, it.reference)
        },
    )
}

/**
 * Filtro con el que la pantalla de impagos consulto por ultima vez: rango de fechas y cliente.
 * why: `createPayment` refresca impagos sin conocer la pantalla; reusar este filtro evita pisar la
 * cache con una consulta distinta a la que el usuario esta viendo — #76
 */
private data class UnpaidFilter(
    val dateFrom: String?,
    val dateTo: String?,
    val clientId: Int?,
)

/**
 * Lectura de cobros desde Room y escritura online-only por API.
 *
 * why: el cobro no pasa por SyncEngine ni `/sync/push` (regla §4 de ARCHITECTURE_ANDROID): si no
 * hay red la operacion falla visible y no se encola, porque la numeracion fiscal la asigna el
 * servidor — #14
 */
@Singleton
class PaymentRepository @Inject constructor(
    private val api: MedVetApi,
    private val dao: PaymentDao,
    @IoDispatcher private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    fun observeUnpaid(dateFrom: String?, dateTo: String?, clientId: Int?): Flow<List<UnpaidServiceEntity>> =
        dao.observeUnpaid(dateFrom, dateTo, clientId)

    fun observePaymentMethods(): Flow<List<PaymentMethodEntity>> = dao.observePaymentMethods()

    fun observePayment(id: Int): Flow<PaymentRegisterEntity?> = dao.observePayment(id)

    fun observeInstallments(paymentId: Int): Flow<List<PaymentInstallmentEntity>> =
        dao.observeInstallments(paymentId)

    fun observeAdjustments(paymentId: Int): Flow<List<PaymentAdjustmentEntity>> =
        dao.observeAdjustments(paymentId)

    fun observePaymentServices(paymentId: Int): Flow<List<PaymentServiceEntity>> =
        dao.observePaymentServices(paymentId)

    /**
     * why: `createPayment` no conoce el filtro de la pantalla; el ultimo `refreshUnpaid` exitoso lo
     * deja guardado para que el refresco posterior al cobro consulte lo mismo — #76
     */
    @Volatile
    private var lastUnpaidFilter: UnpaidFilter? = null

    /** `limit` del listado de impagos: el servidor acepta hasta 500 y pagina por `offset` — #76 */
    private companion object {
        const val UNPAID_PAGE_SIZE = 100
    }

    suspend fun refreshUnpaid(
        dateFrom: String? = null,
        dateTo: String? = null,
        clientId: Int? = null,
    ): Result<Int> = withContext(dispatcher) {
        // why: fetch y escritura comparten boundary; un fallo de Room al cachear es failure visible,
        // no una excepcion que escape del Result — #14
        runApi {
            val filter = UnpaidFilter(dateFrom, dateTo, clientId)
            val entities = fetchAllUnpaid(filter)
            dao.replaceUnpaid(entities)
            // why: `createPayment` refresca impagos al terminar; guardar el filtro que la pantalla
            // tenia aplicado evita que ese refresco pise la cache con otro rango — #76
            lastUnpaidFilter = filter
            entities.size
        }
    }

    /**
     * Recorre `limit`/`offset` hasta la ultima pagina: el servidor corta en 500 y el pedido original
     * se quedaba con los primeros 100 impagos, dejando el resto fuera de Room — #76
     */
    private suspend fun fetchAllUnpaid(filter: UnpaidFilter): List<UnpaidServiceEntity> {
        val collected = LinkedHashMap<Int, UnpaidServiceEntity>()
        val seen = mutableSetOf<Int>()
        var offset = 0
        while (true) {
            val page = api.unpaidServices(
                dateFrom = filter.dateFrom,
                dateTo = filter.dateTo,
                clientId = filter.clientId,
                limit = UNPAID_PAGE_SIZE,
                offset = offset,
            )
            val nuevos = page.filterNot { it.serviceId in seen }
            seen += nuevos.map { it.serviceId }
            nuevos.toUnpaidEntities().forEach { collected[it.serviceId] = it }
            if (page.size < UNPAID_PAGE_SIZE) break
            // why: si el servidor ignorara `offset` y repitiera la misma pagina, cortar evita un
            // recorrido infinito — #76
            if (nuevos.isEmpty()) break
            offset += page.size
        }
        return collected.values.toList()
    }

    suspend fun refreshPaymentMethods(): Result<List<PaymentMethodEntity>> = withContext(dispatcher) {
        runApi {
            val items = api.paymentMethods().map { PaymentMethodEntity(it.id, it.name) }
            dao.replacePaymentMethods(items)
            items
        }
    }

    suspend fun createPaymentMethod(name: String): Result<PaymentMethodEntity> = withContext(dispatcher) {
        runApi { api.createPaymentMethod(PaymentMethodWriteDto(name.trim())) }.map { dto ->
            val entity = PaymentMethodEntity(dto.id, dto.name)
            dao.upsertPaymentMethods(listOf(entity))
            entity
        }
    }

    suspend fun createPayment(draft: PaymentDraft): Result<PaymentRegisterDto> = withContext(dispatcher) {
        try {
            val dto = api.createPayment(draft.idempotencyKey, draft.toDto())
            // why: el cobro ya quedo registrado en el servidor; un fallo de Room al cachearlo no
            // debe reportarse como error — #14
            cacheOrKeep(dto)
            // why: el cobro ya quedo registrado; si el refresco de impagos falla se reintenta al
            // abrir la pantalla y no debe convertir un cobro exitoso en error — #14
            // why: el refresco reusa el filtro activo (rango/cliente) y paginado completo; sin
            // filtro pisaba la cache con otra consulta y truncaba en la primera pagina — #76
            runCatching {
                dao.replaceUnpaid(fetchAllUnpaid(lastUnpaidFilter ?: UnpaidFilter(null, null, null)))
            }.onFailure { error ->
                if (error is CancellationException) throw error
            }
            Result.success(dto)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(error.toApiFailure())
        }
    }

    suspend fun refreshPayment(id: Int): Result<PaymentRegisterDto> = withContext(dispatcher) {
        runApi {
            val dto = api.payment(id)
            cache(dto)
            dto
        }
    }

    suspend fun addInstallments(
        id: Int,
        rows: List<PaymentInstallmentDraft>,
        idempotencyKey: String = UUID.randomUUID().toString(),
    ): Result<PaymentRegisterDto> = withContext(dispatcher) {
        val body = PaymentUpdateDto(
            payments = rows.map {
                PaymentRowWriteDto(it.paymentMethodId, it.date, it.amount, it.reference)
            },
        )
        // why: la clave viaja en el PATCH para que reintentar la misma cuota devuelva la
        // respuesta original en vez de registrar otra fila; quien reintenta pasa la misma — #74
        runApi { api.updatePayment(id, idempotencyKey, body) }.map { dto ->
            cacheOrKeep(dto)
            dto
        }
    }

    suspend fun updateNote(
        id: Int,
        note: String,
        idempotencyKey: String = UUID.randomUUID().toString(),
    ): Result<PaymentRegisterDto> = withContext(dispatcher) {
        runApi { api.updatePayment(id, idempotencyKey, PaymentUpdateDto(note = note.trim())) }
            .map { dto ->
                cacheOrKeep(dto)
                dto
            }
    }

    /**
     * why: el servidor ya aplicó el cambio; un fallo de Room al cachear no debe convertir una
     * operación confirmada en excepción ni en failure, y la cancelación sí debe propagarse — #14
     */
    private suspend fun cacheOrKeep(dto: PaymentRegisterDto) {
        try {
            cache(dto)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
        }
    }

    private suspend fun cache(dto: PaymentRegisterDto) {
        dao.savePayment(
            register = dto.toEntity(),
            installments = dto.payments.mapIndexed { index, row ->
                PaymentInstallmentEntity(
                    id = row.id,
                    paymentId = dto.id,
                    paymentMethodId = row.paymentMethodId,
                    paymentMethodName = row.paymentMethodName,
                    date = row.date,
                    amount = row.amount,
                    reference = row.reference,
                    position = index,
                )
            },
            adjustments = dto.adjustments.map { adjustment ->
                PaymentAdjustmentEntity(
                    paymentId = dto.id,
                    id = adjustment.id,
                    description = adjustment.description,
                    amount = adjustment.amount,
                )
            },
            services = dto.services.map { service ->
                PaymentServiceEntity(
                    paymentId = dto.id,
                    serviceId = service.id,
                    serviceType = service.serviceType,
                    date = service.date,
                    animalId = service.animalId,
                    animalName = service.animalName,
                    serviceCost = service.serviceCost,
                )
            },
        )
    }

    private inline fun <T> runApi(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(error.toApiFailure())
        }
}

fun PaymentRegisterDto.toEntity(): PaymentRegisterEntity = PaymentRegisterEntity(
    id = id,
    clientId = clientId,
    clientName = clientName,
    installment = installment,
    discountOrIncrease = discountOrIncrease,
    total = total,
    paidAmount = paidAmount,
    pendingAmount = pendingAmount,
    installmentValue = installmentValue,
    installmentValues = PaymentRegisterEntity.joinInstallmentValues(installmentValues),
    note = note,
    fullyPaid = fullyPaid,
    invoiceNumber = invoice?.number,
    invoicePendingTimbrado = invoicePendingTimbrado,
    createdAt = createdAt,
    cachedAt = System.currentTimeMillis(),
)

/**
 * Convierte la respuesta de impagos en filas de Room aplicando la misma regla del servidor.
 * why: la pantalla lee solo Room; un servicio ya cubierto o sin costo no debe aparecer aunque el
 * servidor lo hubiera listado por una carrera con otro cobro — #14
 */
fun List<UnpaidServiceDto>.toUnpaidEntities(): List<UnpaidServiceEntity> = mapNotNull { dto ->
    val entity = UnpaidServiceEntity(
        serviceId = dto.serviceId,
        serviceType = dto.serviceType,
        date = dto.date,
        animalId = dto.animalId,
        animalName = dto.animalName,
        clientId = dto.clientId,
        clientName = dto.clientName,
        serviceCost = dto.serviceCost,
        paymentId = dto.paymentId,
        installment = dto.installment,
        paidInstallments = dto.paidInstallments,
    )
    entity.takeIf {
        UnpaidRules.isUnpaid(it.serviceCost, it.paidInstallments, it.installment)
    }
}
