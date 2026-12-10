package com.medvet.android.core.sync

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Acceso a los adjuntos copiados al almacenamiento privado de la app. */
interface AttachmentStore {
    fun read(path: String): ByteArray?

    fun fileName(path: String): String
}

@Singleton
class FileAttachmentStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : AttachmentStore {
    override fun read(path: String): ByteArray? =
        runCatching { File(path).takeIf { it.isFile }?.readBytes() }.getOrNull()

    override fun fileName(path: String): String {
        val name = File(path).name
        return name.ifBlank { "adjunto" }
    }
}
