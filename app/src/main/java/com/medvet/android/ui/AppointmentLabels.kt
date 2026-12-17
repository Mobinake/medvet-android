package com.medvet.android.ui

import androidx.annotation.StringRes
import com.medvet.android.R
import com.medvet.android.domain.model.AppointmentStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@StringRes
fun appointmentStatusLabel(status: String): Int = when (status) {
    AppointmentStatus.PENDING -> R.string.appointment_status_pending
    AppointmentStatus.CONFIRMED -> R.string.appointment_status_confirmed
    AppointmentStatus.IN_CONSULTATION -> R.string.appointment_status_in_consultation
    AppointmentStatus.ATTENDED -> R.string.appointment_status_attended
    AppointmentStatus.CANCELLED -> R.string.appointment_status_cancelled
    AppointmentStatus.NO_SHOW -> R.string.appointment_status_no_show
    else -> R.string.appointment_status_pending
}

fun appointmentTimeLabel(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))

fun appointmentClockLabel(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    Instant.ofEpochMilli(epochMillis)
        .atZone(zone)
        .format(DateTimeFormatter.ofPattern("HH:mm"))

fun appointmentTimeRangeLabel(startAt: Long, endAt: Long): String =
    "${appointmentClockLabel(startAt)} - ${appointmentClockLabel(endAt)}"
