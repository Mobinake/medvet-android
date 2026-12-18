package com.medvet.android.core.documents

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * Comparte un archivo local por el Share Sheet usando una URI `content://` de FileProvider.
 * why: Android 7+ bloquea `file://`; el receptor necesita `FLAG_GRANT_READ_URI_PERMISSION` — #17
 */
fun shareIntentFor(uri: Uri, mimeType: String, subject: String? = null): Intent =
    Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        subject?.takeIf { it.isNotBlank() }?.let { putExtra(Intent.EXTRA_SUBJECT, it) }
    }

/** URI `content://` del archivo dentro de los directorios expuestos por `file_paths.xml`. */
fun documentUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

/**
 * Abre el chooser del sistema con el archivo.
 * Devuelve `false` si no hay app para compartir o si el archivo no está en un path expuesto.
 */
fun shareDocument(
    context: Context,
    file: File,
    mimeType: String,
    subject: String? = null,
    chooserTitle: String? = null,
): Boolean = runCatching {
    val intent = shareIntentFor(documentUri(context, file), mimeType, subject)
    val chooser = Intent.createChooser(intent, chooserTitle)
    if (context !is Activity) {
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(chooser)
    true
}.getOrDefault(false)

/** Abre un archivo local con el visor del sistema usando una URI `content://` de FileProvider. */
fun openDocument(context: Context, file: File, mimeType: String): Boolean = runCatching {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(documentUri(context, file), mimeType)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    if (context !is Activity) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
    true
}.getOrDefault(false)
