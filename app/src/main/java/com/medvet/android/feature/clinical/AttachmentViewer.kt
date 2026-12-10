package com.medvet.android.feature.clinical

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.medvet.android.core.attachments.attachmentMimeType
import java.io.File

/**
 * Abre el adjunto con el visor del sistema (imagen o PDF).
 * why: los archivos viven en filesDir y hay que exponerlos por FileProvider — #49
 */
internal fun openAttachment(context: Context, file: File): Boolean = runCatching {
    val mime = attachmentMimeType(null, file.name) ?: "*/*"
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(intent)
}.isSuccess
