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
import java.util.concurrent.atomic.AtomicBoolean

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
    private val isClosed = AtomicBoolean(false)
    private var lastAnalyzedTimestamp = 0L

    fun close() {
        if (isClosed.compareAndSet(false, true)) {
            runCatching { barcodeScanner.close() }
            runCatching { textRecognizer.close() }
        }
    }

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        if (isClosed.get()) {
            imageProxy.close()
            return
        }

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
                    detectedBarcode = parsed.first ?: raw.filter { it.isDigit() }.takeIf { it.length >= 8 }
                    if (parsed.second != null) {
                        gs1Expiry = parsed.second
                    }
                    if (detectedBarcode != null || gs1Expiry != null) break
                }
            }
            .addOnCompleteListener {
                if (isClosed.get()) {
                    imageProxy.close()
                    return@addOnCompleteListener
                }
                textRecognizer.process(image)
                    .addOnSuccessListener { visionText ->
                        val lineTexts = visionText.textBlocks
                            .flatMap { it.lines }
                            .map { it.text.trim() }
                            .filter { it.length >= 3 }

                        val textExpiry = gs1Expiry ?: extractExpiryDateFromLines(lineTexts)

                        if (!isClosed.get() && (detectedBarcode != null || textExpiry != null)) {
                            onResult(
                                ScanDetectionResult(
                                    barcode = detectedBarcode,
                                    detectedExpiryDate = textExpiry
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
        val normalized = lines.joinToString(" ")
            .replace(Regex("""(?<=\d)[OoОо]|[OoОо](?=\d)"""), "0")

        val minValidYear = LocalDate.now().year - 1
        val foundDates = mutableListOf<LocalDate>()

        val fullDateRegex = Regex("""(?:^|[^\d])([0-2]\d|3[01])\s*[./-]\s*(0[1-9]|1[0-2])\s*[./-]\s*((?:20)?2[4-9]|(?:20)?3[0-9])(?:[^\d]|$)""")
        for (match in fullDateRegex.findAll(normalized)) {
            val day = match.groupValues[1].toIntOrNull() ?: continue
            val month = match.groupValues[2].toIntOrNull() ?: continue
            val rawYear = match.groupValues[3].toIntOrNull() ?: continue
            val year = if (rawYear < 100) 2000 + rawYear else rawYear
            if (year < minValidYear) continue
            runCatching {
                LocalDate.of(year, month, day.coerceIn(1, YearMonth.of(year, month).lengthOfMonth()))
            }.getOrNull()?.let { foundDates.add(it) }
        }

        val monthYearRegex = Regex("""(?:^|[^\d])(0[1-9]|1[0-2])\s*[./-]\s*((?:20)?2[4-9]|(?:20)?3[0-9])(?:[^\d]|$)""")
        for (match in monthYearRegex.findAll(normalized)) {
            val month = match.groupValues[1].toIntOrNull() ?: continue
            val rawYear = match.groupValues[2].toIntOrNull() ?: continue
            val year = if (rawYear < 100) 2000 + rawYear else rawYear
            if (year < minValidYear) continue
            runCatching {
                YearMonth.of(year, month).atEndOfMonth()
            }.getOrNull()?.let { foundDates.add(it) }
        }

        return foundDates.maxOrNull()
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
