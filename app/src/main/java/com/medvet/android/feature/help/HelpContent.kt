package com.medvet.android.feature.help

import androidx.annotation.StringRes
import com.medvet.android.R
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.domain.model.AppointmentStatus
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.model.UserRole
import com.medvet.android.ui.appointmentStatusLabel

enum class HelpTopic(
    @StringRes val titleRes: Int,
    @StringRes val bodyRes: Int,
) {
    AGENDA(R.string.help_topic_agenda_title, R.string.help_topic_agenda_body),
    CLIENTS(R.string.help_topic_clients_title, R.string.help_topic_clients_body),
    ANIMALS(R.string.help_topic_animals_title, R.string.help_topic_animals_body),
    CLINICAL(R.string.help_topic_clinical_title, R.string.help_topic_clinical_body),
    PAYMENTS(R.string.help_topic_payments_title, R.string.help_topic_payments_body),
    STOCK(R.string.help_topic_stock_title, R.string.help_topic_stock_body),
    REMINDERS(R.string.help_topic_reminders_title, R.string.help_topic_reminders_body),
    USERS(R.string.help_topic_users_title, R.string.help_topic_users_body),
}

fun helpTopicsFor(user: UserAccount): List<HelpTopic> = buildList {
    if (user.hasPermission(Permissions.APPOINTMENT_VIEW)) add(HelpTopic.AGENDA)
    if (user.hasPermission(Permissions.CLIENT_VIEW)) add(HelpTopic.CLIENTS)
    if (user.hasPermission(Permissions.ANIMAL_VIEW)) add(HelpTopic.ANIMALS)
    if (Permissions.CLINICAL_VIEW.any { user.hasPermission(it) }) add(HelpTopic.CLINICAL)
    if (user.hasPermission(Permissions.PAYMENT_VIEW)) add(HelpTopic.PAYMENTS)
    if (user.hasPermission(Permissions.INVENTORY_VIEW)) add(HelpTopic.STOCK)
    if (user.hasPermission(Permissions.CLIENT_VIEW)) add(HelpTopic.REMINDERS)
    if (user.hasPermission(Permissions.USER_VIEW)) add(HelpTopic.USERS)
}

@StringRes
fun roleGuideIntroRes(role: UserRole?): Int = when (role) {
    UserRole.ADMIN -> R.string.help_role_admin_intro
    UserRole.ADMINISTRACION -> R.string.help_role_administracion_intro
    UserRole.VETERINARIO -> R.string.help_role_veterinario_intro
    UserRole.RECEPCION -> R.string.help_role_recepcion_intro
    null -> R.string.help_role_default_intro
}

data class HelpGlossaryEntry(
    val status: String,
    @StringRes val labelRes: Int,
    @StringRes val descriptionRes: Int,
)

fun appointmentGlossary(): List<HelpGlossaryEntry> = AppointmentStatus.ALL.map { status ->
    HelpGlossaryEntry(
        status = status,
        labelRes = appointmentStatusLabel(status),
        descriptionRes = appointmentDescriptionRes(status),
    )
}

@StringRes
private fun appointmentDescriptionRes(status: String): Int = when (status) {
    AppointmentStatus.PENDING -> R.string.help_glossary_appointment_pending_desc
    AppointmentStatus.CONFIRMED -> R.string.help_glossary_appointment_confirmed_desc
    AppointmentStatus.IN_CONSULTATION -> R.string.help_glossary_appointment_in_consultation_desc
    AppointmentStatus.ATTENDED -> R.string.help_glossary_appointment_attended_desc
    AppointmentStatus.CANCELLED -> R.string.help_glossary_appointment_cancelled_desc
    else -> R.string.help_glossary_appointment_no_show_desc
}

fun syncGlossary(): List<HelpGlossaryEntry> = SyncStatus.entries.map { status ->
    HelpGlossaryEntry(
        status = status.name,
        labelRes = syncLabelRes(status),
        descriptionRes = syncDescriptionRes(status),
    )
}

@StringRes
private fun syncLabelRes(status: SyncStatus): Int = when (status) {
    SyncStatus.SYNCED -> R.string.help_glossary_sync_synced_label
    SyncStatus.PENDING_CREATE -> R.string.help_glossary_sync_pending_create_label
    SyncStatus.PENDING_UPDATE -> R.string.help_glossary_sync_pending_update_label
    SyncStatus.FAILED_CONFLICT -> R.string.help_glossary_sync_failed_conflict_label
}

@StringRes
private fun syncDescriptionRes(status: SyncStatus): Int = when (status) {
    SyncStatus.SYNCED -> R.string.help_glossary_sync_synced_desc
    SyncStatus.PENDING_CREATE -> R.string.help_glossary_sync_pending_create_desc
    SyncStatus.PENDING_UPDATE -> R.string.help_glossary_sync_pending_update_desc
    SyncStatus.FAILED_CONFLICT -> R.string.help_glossary_sync_failed_conflict_desc
}

data class HelpFaqEntry(
    @StringRes val questionRes: Int,
    @StringRes val answerRes: Int,
)

val helpFaqEntries: List<HelpFaqEntry> = listOf(
    HelpFaqEntry(R.string.help_faq_offline_question, R.string.help_faq_offline_answer),
    HelpFaqEntry(R.string.help_faq_conflict_question, R.string.help_faq_conflict_answer),
    HelpFaqEntry(R.string.help_faq_whatsapp_question, R.string.help_faq_whatsapp_answer),
)
