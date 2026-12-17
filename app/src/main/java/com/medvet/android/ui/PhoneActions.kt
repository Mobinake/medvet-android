package com.medvet.android.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri

fun phoneDigits(raw: String): String = raw.filter { it.isDigit() }

fun telUri(raw: String): String? {
    val value = raw.trim()
    if (value.isEmpty()) return null
    val cleaned = value.filter { it.isDigit() || it == '+' }
    if (cleaned.none { it.isDigit() }) return null
    return "tel:$cleaned"
}

fun whatsAppUri(raw: String): String? {
    val digits = phoneDigits(raw).removePrefix("00")
    if (digits.isEmpty() || digits.startsWith("0")) return null
    return "https://wa.me/$digits"
}

fun openExternalUri(context: Context, uri: String): Boolean {
    val intent = Intent(if (uri.startsWith("tel:")) Intent.ACTION_DIAL else Intent.ACTION_VIEW, uri.toUri())
    return try {
        context.startActivity(intent)
        true
    } catch (error: ActivityNotFoundException) {
        false
    }
}
