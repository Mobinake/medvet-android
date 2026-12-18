package com.medvet.android.core.documents

import android.content.Context
import com.medvet.android.core.exports.EXPORT_DIRECTORY
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Archivos generados por la app que deben borrarse al cerrar sesion (PDFs y exports). */
interface DocumentStore {
    fun clear()
}

/** Directorio de los PDFs generados localmente; expuesto por `file_paths.xml`. */
const val PDF_DIRECTORY = "pdfs"

@Singleton
class FileDocumentStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : DocumentStore {
    override fun clear() {
        listOf(PDF_DIRECTORY, EXPORT_DIRECTORY, DOCUMENT_DIRECTORY).forEach { directory ->
            runCatching { File(context.filesDir, directory).deleteRecursively() }
        }
    }
}
