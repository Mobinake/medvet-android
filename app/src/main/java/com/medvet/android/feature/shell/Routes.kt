package com.medvet.android.feature.shell

import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute

@Serializable
data object UsersRoute

@Serializable
data object ClientsRoute

@Serializable
data class ClientDetailRoute(val localId: String)

@Serializable
data class ClientFormRoute(val localId: String? = null, val serverId: Int? = null)

@Serializable
data object AnimalsRoute

@Serializable
data class AnimalFormRoute(val localId: String? = null, val ownerLocalId: String? = null)

@Serializable
data class AnimalDetailRoute(val localId: String)

@Serializable
data class ConsultationFormRoute(val animalLocalId: String, val appointmentLocalId: String? = null)

@Serializable
data class VaccineFormRoute(val animalLocalId: String)

@Serializable
data class ExamFormRoute(val animalLocalId: String)

@Serializable
data object BoostersRoute

@Serializable
data class AgendaRoute(val status: String? = null, val date: String? = null)

@Serializable
data class AppointmentDetailRoute(val localId: String)

@Serializable
data class AppointmentFormRoute(
    val localId: String? = null,
    val date: String? = null,
    val animalLocalId: String? = null,
    val clientLocalId: String? = null,
)

@Serializable
data object SearchRoute

@Serializable
data object RemindersRoute

@Serializable
data object SettingsRoute

@Serializable
data object HelpRoute

@Serializable
data class PaymentsRoute(val clientId: Int? = null, val clientName: String? = null)

@Serializable
data class ChargeRoute(
    val serviceIds: String,
    val total: String,
    val clientId: Int,
    val clientName: String,
)

@Serializable
data class PaymentDetailRoute(val paymentId: Int)

@Serializable
data object InvoiceSeriesRoute

@Serializable
data object EmailHistoryRoute

@Serializable
data object FinanceRoute

@Serializable
data object StockRoute

@Serializable
data class StockProductFormRoute(val productId: Int? = null)

@Serializable
data class StockDetailRoute(val productId: Int)

@Serializable
data class StockMovementRoute(val productId: Int, val movementType: String? = null)

@Serializable
data object StockAlertsRoute

@Serializable
data class DocumentsRoute(
    val animalId: Int? = null,
    val clientId: Int? = null,
    val subjectName: String? = null,
)

@Serializable
data object TemplatesRoute

@Serializable
data object ProfileRoute
