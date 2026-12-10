package com.medvet.android.core.sync

import android.content.Context
import com.medvet.android.core.attachments.ATTACHMENT_DIRECTORY
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Acceso a los adjuntos copiados al almacenamiento privado de la app. */
interface AttachmentStore {
    fun read(path: String): ByteArray?

    fun fileName(path: String): String

    /** Borra todos los adjuntos locales; se usa al cerrar sesion o cambiar de usuario. */
    fun clear()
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

    override fun clear() {
        runCatching { File(context.filesDir, ATTACHMENT_DIRECTORY).deleteRecursively() }
    }
}
