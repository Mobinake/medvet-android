package com.medvet.android.feature.reminders

import com.medvet.android.data.remote.dto.WhatsAppReminderDto
import com.medvet.android.data.remote.dto.WhatsAppRemindersDto

private const val MAX_DAYS = 3650

data class WhatsAppReminder(
    val ownerId: Int,
    val ownerName: String,
    val phone: String,
    val waUrl: String,
    val message: String,
    val lines: List<String>,
    val boosters: Int,
    val unpaid: Int,
    val total: Int,
) {
    val hasPhone: Boolean get() = waUrl.isNotBlank()

    companion object {
        fun from(dto: WhatsAppReminderDto): WhatsAppReminder = WhatsAppReminder(
            ownerId = dto.ownerId,
            ownerName = dto.ownerName,
            phone = dto.phone,
            waUrl = dto.link,
            message = dto.message,
            lines = dto.lines,
            boosters = dto.boosters,
            unpaid = dto.unpaid,
            total = dto.total,
        )
    }
}

data class RemindersBundle(
    val reminders: List<WhatsAppReminder> = emptyList(),
    val boosters: Int = 0,
    val unpaid: Int = 0,
    val clients: Int = 0,
    val withPhone: Int = 0,
    val withoutPhone: Int = 0,
) {
    companion object {
        fun from(dto: WhatsAppRemindersDto): RemindersBundle = RemindersBundle(
            reminders = dto.items.map(WhatsAppReminder::from),
            boosters = dto.boosters,
            unpaid = dto.unpaid,
            clients = dto.clients,
            withPhone = dto.withPhone,
            withoutPhone = dto.withoutPhone,
        )
    }
}

fun parseDays(raw: String): Int? {
    val value = raw.trim().toIntOrNull() ?: return null
    return value.takeIf { it in 0..MAX_DAYS }
}
