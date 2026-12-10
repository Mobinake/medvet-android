package com.medvet.android.domain.model

object AppointmentStatus {
    const val PENDING = "pending"
    const val CONFIRMED = "confirmed"
    const val IN_CONSULTATION = "in_consultation"
    const val ATTENDED = "attended"
    const val CANCELLED = "cancelled"
    const val NO_SHOW = "no_show"

    val ALL = listOf(PENDING, CONFIRMED, IN_CONSULTATION, ATTENDED, CANCELLED, NO_SHOW)
    val BLOCKING = setOf(PENDING, CONFIRMED, IN_CONSULTATION, ATTENDED)
    val CLOSED = setOf(CANCELLED, NO_SHOW)
}
