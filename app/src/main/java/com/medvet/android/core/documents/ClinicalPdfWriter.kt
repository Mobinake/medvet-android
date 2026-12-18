package com.medvet.android.core.documents

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream

/**
 * Dibuja un [ClinicalDocument] en un PDF A4 (595x842 puntos) con `android.graphics.pdf.PdfDocument`.
 *
 * why: el documento se genera sin servidor y se comparte por FileProvider; el logo es opcional y,
 * si no se pudo descargar, el encabezado queda solo con texto — #17
 *
 * Nota: el render real no se ejecuta en tests unitarios (PdfDocument es Android); los tests cubren
 * el modelo de contenido de [ClinicalDocument].
 */
class ClinicalPdfWriter {
    fun write(document: ClinicalDocument, logo: Bitmap?, target: File) {
        target.parentFile?.mkdirs()
        val pdf = PdfDocument()
        try {
            val layout = Layout(pdf, document, logo)
            layout.draw()
            layout.closePage()
            FileOutputStream(target).use { pdf.writeTo(it) }
        } finally {
            pdf.close()
        }
    }

    private class Layout(
        private val pdf: PdfDocument,
        private val document: ClinicalDocument,
        private val logo: Bitmap?,
    ) {
        private val pageWidth = A4_WIDTH
        private val pageHeight = A4_HEIGHT
        private val margin = MARGIN
        private val contentWidth = pageWidth - 2 * margin
        private val bottomLimit = pageHeight - margin - FOOTER_HEIGHT

        private var pageNumber = 0
        private var page: PdfDocument.Page? = null
        private var canvas: Canvas? = null
        private var y = 0f

        private val titlePaint = Paint().apply {
            isAntiAlias = true
            color = Color.BLACK
            textSize = 16f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val subtitlePaint = Paint().apply {
            isAntiAlias = true
            color = Color.BLACK
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val sectionPaint = Paint().apply {
            isAntiAlias = true
            color = Color.BLACK
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val bodyPaint = Paint().apply {
            isAntiAlias = true
            color = Color.BLACK
            textSize = 10f
        }
        private val mutedPaint = Paint().apply {
            isAntiAlias = true
            color = Color.DKGRAY
            textSize = 8f
        }
        private val linePaint = Paint().apply {
            isAntiAlias = true
            color = Color.LTGRAY
            strokeWidth = 0.8f
        }

        fun draw() {
            startPage()
            y += 6f
            drawWrapped(document.header.title, subtitlePaint)
            y += 4f
            drawWrapped(document.header.issuedOn, mutedPaint, spaceAfter = 10f)
            document.sections.forEach { section ->
                drawWrapped(section.title, sectionPaint, spaceAfter = 4f)
                section.fields.forEach { field ->
                    drawWrapped("${field.label}: ${field.value}", bodyPaint)
                }
                section.lines.forEach { line ->
                    drawWrapped("• $line", bodyPaint, indent = 10f)
                }
                y += 6f
            }
        }

        fun closePage() {
            val current = page ?: return
            drawFooter(current.canvas)
            pdf.finishPage(current)
            page = null
            canvas = null
        }

        private fun startPage() {
            pageNumber += 1
            val started = pdf.startPage(
                PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create(),
            )
            page = started
            canvas = started.canvas
            y = margin
            drawHeader(started.canvas)
        }

        private fun drawHeader(canvas: Canvas) {
            var textTop = y
            val nameBaseline = textTop - titlePaint.ascent()
            canvas.drawText(
                document.header.clinicName,
                margin,
                nameBaseline,
                titlePaint,
            )
            var headerBottom = nameBaseline + 4f

            val image = logo
            val logoHeight = if (image != null && image.width > 0 && image.height > 0) {
                val scale = minOf(LOGO_MAX_WIDTH / image.width, LOGO_MAX_HEIGHT / image.height, 1f)
                val width = image.width * scale
                val height = image.height * scale
                // why: el overload con posicion dibuja el bitmap a su tamano original e ignora la
                // escala calculada; el destino RectF respeta LOGO_MAX_WIDTH/HEIGHT — #17
                val left = pageWidth - margin - width
                val destination = RectF(left, textTop, left + width, textTop + height)
                canvas.drawBitmap(image, null, destination, null)
                height
            } else {
                0f
            }
            headerBottom = maxOf(headerBottom, textTop + logoHeight)

            if (document.header.clinicDetails.isNotEmpty()) {
                val detailsWidth = if (logoHeight > 0f) {
                    contentWidth - LOGO_MAX_WIDTH - 12f
                } else {
                    contentWidth
                }
                val lineHeight = mutedPaint.textSize + 2f
                var baseline = nameBaseline + mutedPaint.textSize + 4f
                document.header.clinicDetails.forEach { detail ->
                    wrap(detail, mutedPaint, detailsWidth).forEach { line ->
                        canvas.drawText(line, margin, baseline, mutedPaint)
                        baseline += lineHeight
                    }
                }
                headerBottom = maxOf(headerBottom, baseline - mutedPaint.textSize)
            }

            y = headerBottom + 6f
            canvas.drawLine(margin, y, pageWidth - margin, y, linePaint)
            y += 8f
        }

        private fun drawFooter(canvas: Canvas) {
            val footerTop = pageHeight - margin - FOOTER_HEIGHT + 6f
            if (document.footer.isNotBlank()) {
                val lineHeight = mutedPaint.textSize + 2f
                // why: el pie tiene un alto reservado fijo; dibujar todas las lineas empuja el
                // texto fuera de la pagina. Se recorta al espacio disponible con un indicador — #17
                val maxLines = ((pageHeight - margin - footerTop) / lineHeight)
                    .toInt()
                    .coerceAtLeast(1)
                val lines = limitFooterLines(
                    lines = wrap(document.footer, mutedPaint, contentWidth),
                    maxLines = maxLines,
                    ellipsis = FOOTER_ELLIPSIS,
                    fits = { line -> mutedPaint.measureText(line) <= contentWidth },
                )
                var top = footerTop
                lines.forEach { line ->
                    val width = mutedPaint.measureText(line)
                    canvas.drawText(line, (pageWidth - width) / 2f, top - mutedPaint.ascent(), mutedPaint)
                    top += lineHeight
                }
            }
            val pageLabel = pageNumber.toString()
            canvas.drawText(
                pageLabel,
                pageWidth - margin - mutedPaint.measureText(pageLabel),
                pageHeight - margin + mutedPaint.textSize,
                mutedPaint,
            )
        }

        private fun drawWrapped(
            text: String,
            paint: Paint,
            indent: Float = 0f,
            spaceAfter: Float = 3f,
        ) {
            if (text.isBlank()) return
            val lineHeight = paint.textSize + LINE_GAP
            wrap(text, paint, contentWidth - indent).forEach { line ->
                ensureSpace(lineHeight)
                val target = canvas ?: return
                target.drawText(line, margin + indent, y - paint.ascent(), paint)
                y += lineHeight
            }
            y += spaceAfter
        }

        private fun ensureSpace(height: Float) {
            if (y + height <= bottomLimit) return
            closePage()
            startPage()
        }

        private fun wrap(text: String, paint: Paint, width: Float): List<String> {
            val result = mutableListOf<String>()
            text.split('\n').forEach { paragraph ->
                val trimmed = paragraph.trim()
                if (trimmed.isEmpty()) {
                    result += ""
                    return@forEach
                }
                var rest = trimmed
                while (rest.isNotEmpty()) {
                    val measured = paint.breakText(rest, true, width, null)
                    if (measured <= 0) break
                    var cut = measured
                    if (cut < rest.length) {
                        val space = rest.lastIndexOf(' ', cut)
                        if (space > 0) cut = space
                    }
                    result += rest.substring(0, cut).trimEnd()
                    rest = rest.substring(cut).trimStart()
                }
            }
            return result
        }

        companion object {
            const val A4_WIDTH = 595
            const val A4_HEIGHT = 842
            const val MARGIN = 40f
            const val FOOTER_HEIGHT = 28f
            const val LINE_GAP = 2.5f
            const val LOGO_MAX_WIDTH = 96f
            const val LOGO_MAX_HEIGHT = 48f
            const val FOOTER_ELLIPSIS = "…"
        }
    }
}

/**
 * Recorta las lineas del pie al espacio reservado. Si sobran, conserva las primeras y deja la
 * ultima visible con un indicador de continuacion, achicandola hasta que entre en el ancho.
 */
internal fun limitFooterLines(
    lines: List<String>,
    maxLines: Int,
    ellipsis: String,
    fits: (String) -> Boolean,
): List<String> {
    if (lines.size <= maxLines) return lines
    val kept = lines.take((maxLines - 1).coerceAtLeast(0)).toMutableList()
    var last = lines[(maxLines - 1).coerceAtLeast(0)].trimEnd()
    while (last.isNotEmpty() && !fits(last + ellipsis)) {
        last = last.dropLast(1).trimEnd()
    }
    // why: si ni el indicador entra, el pie queda sin la cola en vez de desbordar la pagina — #17
    return if (last.isEmpty() && !fits(ellipsis)) kept else kept + (last + ellipsis)
}
