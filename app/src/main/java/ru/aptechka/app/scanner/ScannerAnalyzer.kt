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
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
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
    private val textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var lastAnalyzedTimestamp = 0L

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        val currentTimestamp = System.currentTimeMillis()
        if (currentTimestamp - lastAnalyzedTimestamp < 750L) {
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
                        val lines = visionText.textBlocks
                            .flatMap { it.lines }
                            .map { it.text.trim() }
                            .filter { it.length >= 3 }

                        val textExpiry = gs1Expiry ?: extractDateFromLines(lines)
                        val title = extractTitleFromLines(lines)
                        val dosage = extractDosageFromLines(lines)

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

    /**
     * Разбор кода маркировки «Честный ЗНАК» (GS1 DataMatrix):
     * 01 + 14 цифр GTIN, 17 + ГГММДД (срок годности)
     */
    private fun parseGs1DataMatrix(raw: String): Pair<String?, LocalDate?> {
        val cleaned = raw.removePrefix("]d2").replace("\u001D", "")
        val gtinMatch = Regex("""01(\d{14})""").find(cleaned)
        val gtin = gtinMatch?.groupValues?.get(1)

        val expMatch = Regex("""17(\d{2})(\d{2})(\d{2})""").find(cleaned)
        var expiryDate: LocalDate? = null
        if (expMatch != null) {
            val yy = expMatch.groupValues[1].toIntOrNull()
            val mm = expMatch.groupValues[2].toIntOrNull()
            val dd = expMatch.groupValues[3].toIntOrNull()
            if (yy != null && mm != null && mm in 1..12 && dd != null) {
                val year = 2000 + yy
                expiryDate = runCatching {
                    if (dd == 0) {
                        YearMonth.of(year, mm).atEndOfMonth()
                    } else {
                        LocalDate.of(year, mm, dd.coerceIn(1, YearMonth.of(year, mm).lengthOfMonth()))
                    }
                }.getOrNull()
            }
        }
        return gtin to expiryDate
    }

    private fun extractDateFromLines(lines: List<String>): LocalDate? {
        val fullText = lines.joinToString(" ")
        val regex = Regex("""\b(0[1-9]|1[0-2])[./](202[4-9]|203[0-9])\b""")
        val match = regex.find(fullText) ?: return null
        val month = match.groupValues[1].toIntOrNull() ?: return null
        val year = match.groupValues[2].toIntOrNull() ?: return null
        return runCatching { YearMonth.of(year, month).atEndOfMonth() }.getOrNull()
    }

    private fun extractDosageFromLines(lines: List<String>): String? {
        val fullText = lines.joinToString(" ")
        val regex = Regex("""\b(\d+(?:[.,]\d+)?\s*(?:мг|мл|г|mg|ml|g))\b""", RegexOption.IGNORE_CASE)
        return regex.find(fullText)?.groupValues?.get(1)
    }

    private fun extractTitleFromLines(lines: List<String>): String? {
        return lines.firstOrNull { line ->
            line.length in 4..32 &&
                line.any { it.isLetter() } &&
                !line.contains("годен", ignoreCase = true) &&
                !line.contains("серия", ignoreCase = true) &&
                !line.contains("exp", ignoreCase = true)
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
