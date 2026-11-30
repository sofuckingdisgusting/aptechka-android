package ru.aptechka.app.pdf

import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.aptechka.app.data.IntakeLogEntry
import ru.aptechka.app.model.IntakeItem
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

object PdfReportExporter {

    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN_X = 40f
    private const val MAX_Y = 790f

    suspend fun generateAndShareReport(
        context: Context,
        allIntakes: List<IntakeItem>,
        logs: List<IntakeLogEntry>
    ): Result<File> {
        val fileResult = withContext(Dispatchers.IO) {
            runCatching {
                val todayEpoch = LocalDate.now().toEpochDay()
                val activeIntakes = allIntakes.filter { it.isActiveOn(todayEpoch) }.sortedBy { it.timeText }

                val doc = PdfDocument()
                var pageNumber = 1
                var page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
                var canvas = page.canvas

                val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = 18f
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    color = AndroidColor.BLACK
                }
                val sectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = 14f
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    color = AndroidColor.rgb(24, 26, 31)
                }
                val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = 10.5f
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                    color = AndroidColor.DKGRAY
                }
                val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = 11.5f
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                    color = AndroidColor.BLACK
                }
                val linePaint = Paint().apply {
                    color = AndroidColor.LTGRAY
                    strokeWidth = 1f
                }

                var y = 48f

                fun ensureSpace(neededHeight: Float) {
                    if (y + neededHeight > MAX_Y) {
                        doc.finishPage(page)
                        pageNumber += 1
                        page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
                        canvas = page.canvas
                        y = 48f
                    }
                }

                fun drawWrapped(text: String, paint: Paint, x: Float, maxWidth: Float, lineHeight: Float) {
                    val words = text.split(" ")
                    var line = ""
                    for (word in words) {
                        val candidate = if (line.isEmpty()) word else "$line $word"
                        if (paint.measureText(candidate) > maxWidth && line.isNotEmpty()) {
                            ensureSpace(lineHeight)
                            canvas.drawText(line, x, y, paint)
                            y += lineHeight
                            line = word
                        } else {
                            line = candidate
                        }
                    }
                    if (line.isNotEmpty()) {
                        ensureSpace(lineHeight)
                        canvas.drawText(line, x, y, paint)
                        y += lineHeight
                    }
                }

                canvas.drawText("Отчёт о приёме препаратов — Домашняя аптечка", MARGIN_X, y, titlePaint)
                y += 20f
                val generatedAt = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))
                canvas.drawText("Сформировано: $generatedAt", MARGIN_X, y, subPaint)
                y += 12f
                canvas.drawLine(MARGIN_X, y, PAGE_WIDTH - MARGIN_X, y, linePaint)
                y += 22f

                canvas.drawText("Активные курсы приёма (${activeIntakes.size})", MARGIN_X, y, sectionPaint)
                y += 18f

                if (activeIntakes.isEmpty()) {
                    drawWrapped("Активных курсов на сегодня нет.", bodyPaint, MARGIN_X + 8f, PAGE_WIDTH - 2 * MARGIN_X - 8f, 16f)
                } else {
                    activeIntakes.forEach { item ->
                        val durLabel = if (item.durationDays > 0) "${item.durationDays} дн." else "постоянно"
                        val line = "• ${item.timeText} — ${item.medicineName} (${item.doseText}, $durLabel). ${item.dosageNote}"
                        drawWrapped(line, bodyPaint, MARGIN_X + 8f, PAGE_WIDTH - 2 * MARGIN_X - 8f, 16f)
                        y += 3f
                    }
                }

                y += 12f
                ensureSpace(32f)
                canvas.drawLine(MARGIN_X, y, PAGE_WIDTH - MARGIN_X, y, linePaint)
                y += 20f
                canvas.drawText("Журнал фактических приёмов (${logs.size})", MARGIN_X, y, sectionPaint)
                y += 18f

                if (logs.isEmpty()) {
                    drawWrapped("Отметок о приёме пока нет.", bodyPaint, MARGIN_X + 8f, PAGE_WIDTH - 2 * MARGIN_X - 8f, 16f)
                } else {
                    logs.forEach { log ->
                        val line = "• ${log.timestampText} — ${log.medicineName} (${log.doseText})"
                        drawWrapped(line, bodyPaint, MARGIN_X + 8f, PAGE_WIDTH - 2 * MARGIN_X - 8f, 16f)
                        y += 2f
                    }
                }

                y += 16f
                ensureSpace(36f)
                canvas.drawLine(MARGIN_X, y, PAGE_WIDTH - MARGIN_X, y, linePaint)
                y += 16f
                drawWrapped(
                    "Документ сформирован для личного контроля и передачи лечащему врачу. Не является медицинским заключением.",
                    subPaint,
                    MARGIN_X,
                    PAGE_WIDTH - 2 * MARGIN_X,
                    14f
                )

                doc.finishPage(page)

                val outFile = File(context.cacheDir, "aptechka_report.pdf")
                FileOutputStream(outFile).use { doc.writeTo(it) }
                doc.close()
                outFile
            }
        }

        fileResult.onSuccess { outFile ->
            withContext(Dispatchers.Main) {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/pdf"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, "Отправить отчёт врачу"))
            }
        }

        return fileResult
    }
}
