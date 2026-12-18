package com.medvet.android.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface PaymentDao {
    @Query("SELECT * FROM payment_methods ORDER BY name")
    fun observePaymentMethods(): Flow<List<PaymentMethodEntity>>

    @Upsert
    suspend fun upsertPaymentMethods(items: List<PaymentMethodEntity>)

    @Query("DELETE FROM payment_methods")
    suspend fun clearPaymentMethods()

    @Transaction
    suspend fun replacePaymentMethods(items: List<PaymentMethodEntity>) {
        clearPaymentMethods()
        upsertPaymentMethods(items)
    }

    /**
     * why: la lista se deriva de los servicios cacheados — un servicio que el pull clinico ya trae
     * como `paid` no se muestra aunque el cache de impagos este viejo; si el servicio no esta
     * cacheado se conserva la fila del servidor — #14
     */
    @Query(
        """
        SELECT u.* FROM unpaid_services u
        WHERE (:dateFrom IS NULL OR u.date >= :dateFrom)
            AND (:dateTo IS NULL OR u.date <= :dateTo)
            AND (:clientId IS NULL OR u.clientId = :clientId)
            AND NOT EXISTS (
                SELECT 1 FROM consultations c WHERE c.serverId = u.serviceId AND c.paid = 1
            )
            AND NOT EXISTS (
                SELECT 1 FROM vaccines v WHERE v.serverId = u.serviceId AND v.paid = 1
            )
            AND NOT EXISTS (
                SELECT 1 FROM exams e WHERE e.serverId = u.serviceId AND e.paid = 1
            )
        ORDER BY u.date, u.serviceId
        """,
    )
    fun observeUnpaid(dateFrom: String?, dateTo: String?, clientId: Int?): Flow<List<UnpaidServiceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUnpaid(items: List<UnpaidServiceEntity>)

    @Query("DELETE FROM unpaid_services")
    suspend fun clearUnpaid()

    @Transaction
    suspend fun replaceUnpaid(items: List<UnpaidServiceEntity>) {
        clearUnpaid()
        insertUnpaid(items)
    }

    @Query("SELECT * FROM payment_registers WHERE id = :id")
    fun observePayment(id: Int): Flow<PaymentRegisterEntity?>

    @Query("SELECT * FROM payment_registers WHERE id = :id")
    suspend fun payment(id: Int): PaymentRegisterEntity?

    @Query("SELECT * FROM payment_registers ORDER BY createdAt DESC")
    fun observePayments(): Flow<List<PaymentRegisterEntity>>

    @Upsert
    suspend fun upsertPayment(register: PaymentRegisterEntity)

    @Query("SELECT * FROM payment_installments WHERE paymentId = :paymentId ORDER BY position, id")
    fun observeInstallments(paymentId: Int): Flow<List<PaymentInstallmentEntity>>

    @Query("SELECT * FROM payment_adjustments WHERE paymentId = :paymentId ORDER BY id")
    fun observeAdjustments(paymentId: Int): Flow<List<PaymentAdjustmentEntity>>

    @Query("SELECT * FROM payment_services WHERE paymentId = :paymentId ORDER BY serviceId")
    fun observePaymentServices(paymentId: Int): Flow<List<PaymentServiceEntity>>

    @Query("DELETE FROM payment_installments WHERE paymentId = :paymentId")
    suspend fun clearInstallments(paymentId: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertInstallments(items: List<PaymentInstallmentEntity>)

    @Query("DELETE FROM payment_adjustments WHERE paymentId = :paymentId")
    suspend fun clearAdjustments(paymentId: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAdjustments(items: List<PaymentAdjustmentEntity>)

    @Query("DELETE FROM payment_services WHERE paymentId = :paymentId")
    suspend fun clearPaymentServices(paymentId: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPaymentServices(items: List<PaymentServiceEntity>)

    /** why: el detalle se arma con tres tablas; sin transaccion Room puede exponer cuotas viejas — #14 */
    @Transaction
    suspend fun savePayment(
        register: PaymentRegisterEntity,
        installments: List<PaymentInstallmentEntity>,
        services: List<PaymentServiceEntity>,
        adjustments: List<PaymentAdjustmentEntity> = emptyList(),
    ) {
        upsertPayment(register)
        clearInstallments(register.id)
        insertInstallments(installments)
        clearAdjustments(register.id)
        insertAdjustments(adjustments)
        clearPaymentServices(register.id)
        insertPaymentServices(services)
    }
}
