package ru.aptechka.app.scanner

import android.content.Context
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.cyrillic.CyrillicTextRecognizerOptions
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

data class ScanDetectionResult(
    val barcode: String? = null,
    val detectedExpiryDate: LocalDate? = null,
    val detectedTitle: String? = null,
    val detectedDosage: String? = null
)

class MedicineFrameAnalyzer(
    private val onResult: (ScanDetectionResult) -> Unit
) : ImageAnalysis.Analyzer {

    private val barcodeScanner = BarcodeScanning.getClient()
    private val textRecognizer = TextRecognition.getClient(
        CyrillicTextRecognizerOptions.Builder().build()
    )
    private var lastAnalyzedTimestamp = 0L

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        val currentTimestamp = System.currentTimeMillis()
        if (currentTimestamp - lastAnalyzedTimestamp < 650L) {
            imageProxy.close()
            return
        }

        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }

        lastAnalyzedTimestamp = currentTimestamp
        val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)

        var detectedBarcode: String? = null
        var gs1Expiry: LocalDate? = null

        barcodeScanner.process(image)
            .addOnSuccessListener { barcodes ->
                for (code in barcodes) {
                    val raw = code.rawValue ?: continue
                    val parsed = parseGs1DataMatrix(raw)
                    detectedBarcode = parsed.first ?: raw
                    if (parsed.second != null) {
                        gs1Expiry = parsed.second
                    }
                    break
                }
            }
            .addOnCompleteListener {
                textRecognizer.process(image)
                    .addOnSuccessListener { visionText ->
                        val allLines = visionText.textBlocks.flatMap { it.lines }
                        val lineTexts = allLines.map { it.text.trim() }.filter { it.length >= 3 }

                        val textExpiry = gs1Expiry ?: extractExpiryDateFromLines(lineTexts)
                        val title = extractBrandTitle(allLines)
                        val dosage = extractDosageFromLines(lineTexts)

                        if (detectedBarcode != null || textExpiry != null || title != null || dosage != null) {
                            onResult(
                                ScanDetectionResult(
                                    barcode = detectedBarcode,
                                    detectedExpiryDate = textExpiry,
                                    detectedTitle = title,
                                    detectedDosage = dosage
                                )
                            )
                        }
                    }
                    .addOnCompleteListener {
                        imageProxy.close()
                    }
            }
    }

    private fun parseGs1DataMatrix(raw: String): Pair<String?, LocalDate?> {
        val cleaned = raw.removePrefix("]d2")
        val segments = cleaned.split('\u001D')

        var gtin: String? = null
        var expiryDate: LocalDate? = null

        for (segment in segments) {
            if (segment.startsWith("91") || segment.startsWith("92")) continue

            if (gtin == null && segment.startsWith("01") && segment.length >= 16) {
                val candidate = segment.substring(2, 16)
                if (candidate.all { it.isDigit() }) {
                    gtin = candidate
                }
            }

            if (expiryDate == null) {
                val expMatch = Regex("""(?:^|[^\d])17(2[4-9]|3[0-9])(0[1-9]|1[0-2])([0-2]\d|3[01])""").find(segment)
                if (expMatch != null) {
                    val year = 2000 + expMatch.groupValues[1].toInt()
                    val month = expMatch.groupValues[2].toInt()
                    val day = expMatch.groupValues[3].toInt()
                    expiryDate = runCatching {
                        if (day == 0) {
                            YearMonth.of(year, month).atEndOfMonth()
                        } else {
                            LocalDate.of(year, month, day.coerceIn(1, YearMonth.of(year, month).lengthOfMonth()))
                        }
                    }.getOrNull()
                }
            }
        }
        return gtin to expiryDate
    }

    private fun extractExpiryDateFromLines(lines: List<String>): LocalDate? {
        // Исправляем частую ошибку OCR, когда ноль рядом с цифрами читается как буква О
        val normalized = lines.joinToString(" ")
            .replace(Regex("""(?<=\d)[Оо]|[Оо](?=\d)"""), "0")

        val foundDates = mutableListOf<LocalDate>()

        // Формат ДД.ММ.ГГГГ или ДД.ММ.ГГ (включая слитное "до15.08.2028")
        val fullDateRegex = Regex("""(?:^|[^\d])([0-2]\d|3[01])\s*[./-]\s*(0[1-9]|1[0-2])\s*[./-]\s*((?:20)?2[4-9]|(?:20)?3[0-9])(?:[^\d]|$)""")
        for (match in fullDateRegex.findAll(normalized)) {
            val day = match.groupValues[1].toIntOrNull() ?: continue
            val month = match.groupValues[2].toIntOrNull() ?: continue
            val rawYear = match.groupValues[3].toIntOrNull() ?: continue
            val year = if (rawYear < 100) 2000 + rawYear else rawYear
            runCatching {
                LocalDate.of(year, month, day.coerceIn(1, YearMonth.of(year, month).lengthOfMonth()))
            }.getOrNull()?.let { foundDates.add(it) }
        }

        // Формат ММ.ГГГГ, ММ/ГГ, ММ-ГГГГ
        val monthYearRegex = Regex("""(?:^|[^\d])(0[1-9]|1[0-2])\s*[./-]\s*((?:20)?2[4-9]|(?:20)?3[0-9])(?:[^\d]|$)""")
        for (match in monthYearRegex.findAll(normalized)) {
            val month = match.groupValues[1].toIntOrNull() ?: continue
            val rawYear = match.groupValues[2].toIntOrNull() ?: continue
            val year = if (rawYear < 100) 2000 + rawYear else rawYear
            runCatching {
                YearMonth.of(year, month).atEndOfMonth()
            }.getOrNull()?.let { foundDates.add(it) }
        }

        return foundDates.maxOrNull()
    }

    private fun extractDosageFromLines(lines: List<String>): String? {
        val fullText = lines.joinToString(" ")
        val regex = Regex("""\b(\d+(?:[.,]\d+)?\s*(?:мг|мл|г|мкг|ме|mg|ml|g))\b""", RegexOption.IGNORE_CASE)
        return regex.find(fullText)?.groupValues?.get(1)
    }

    private fun extractBrandTitle(lines: List<Text.Line>): String? {
        val stopWords = listOf(
            "годен", "серия", "дата", "произв", "хранить", "отпуск", "рецепт",
            "инструкц", "состав", "таблет", "капсул", "раствор", "суспенз",
            "мазь", "гель", "спрей", "капли", "россия", "ооо", "ао", "пао", "зао",
            "gtin", "exp", "mfg", "lot", "batch", "внутрь", "наружно", "покрытые"
        )

        return lines
            .sortedByDescending { it.boundingBox?.height() ?: 0 }
            .map { it.text.trim() }
            .firstOrNull { line ->
                val lower = line.lowercase()
                val lettersCount = line.count { it.isLetter() }
                line.length in 3..35 &&
                    lettersCount >= 3 &&
                    lettersCount >= line.length / 2 &&
                    stopWords.none { lower.contains(it) }
            }
    }
}

fun captureMedicinePhoto(
    context: Context,
    imageCapture: ImageCapture,
    onSaved: (String) -> Unit,
    onError: (String) -> Unit
) {
    val photosDir = File(context.filesDir, "photos").apply {
        if (!exists()) mkdirs()
    }
    val photoFile = File(photosDir, "med_${System.currentTimeMillis()}.jpg")
    val outputOptions = ImageCapture.OutputFileOptions.Builder(photoFile).build()

    imageCapture.takePicture(
        outputOptions,
        ContextCompat.getMainExecutor(context),
        object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                onSaved(photoFile.absolutePath)
            }

            override fun onError(exception: ImageCaptureException) {
                onError(exception.message ?: "Не удалось сохранить фото")
            }
        }
    )
}
