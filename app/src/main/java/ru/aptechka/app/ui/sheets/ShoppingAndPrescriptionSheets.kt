package ru.aptechka.app.ui.sheets

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import ru.aptechka.app.config.AppConfig
import ru.aptechka.app.data.ManualShoppingItem
import ru.aptechka.app.model.ExpiryStatus
import ru.aptechka.app.model.IntakeItem
import ru.aptechka.app.model.Medicine
import ru.aptechka.app.scanner.GigaChatVisionService
import ru.aptechka.app.scanner.PrescribedCourseDraft
import ru.aptechka.app.scanner.PrescriptionScanResult
import ru.aptechka.app.ui.components.QuickPhotoCaptureDialog
import ru.aptechka.app.ui.theme.*
import java.io.File
import java.time.LocalDate

private val GENERIC_MED_TOKENS = setOf(
    "витамин", "таблетки", "таб", "капсулы", "капс", "раствор",
    "сироп", "спрей", "мазь", "крем", "гель", "капли", "порошок", "свечи"
)

private fun findMatchingMedicine(existing: List<Medicine>, prescribedName: String): Medicine? {
    val tokens = prescribedName.lowercase()
        .split(Regex("""[\s,.;:()/+\-]+"""))
        .map { it.trim() }
        .filter { it.length >= 3 && it !in GENERIC_MED_TOKENS && !it.all { ch -> ch.isDigit() } }

    if (tokens.isEmpty()) return null
    val primaryToken = tokens.first()

    return existing.firstOrNull { med ->
        val nameLower = med.name.lowercase()
        val substLower = med.activeSubstance.lowercase()
        nameLower.contains(primaryToken) || (substLower.isNotBlank() && substLower.contains(primaryToken))
    }
}

@Composable
fun ShoppingListSheet(
    itemsToBuy: List<Medicine>,
    manualItems: List<ManualShoppingItem>,
    isDarkTheme: Boolean,
    onRestockMedicine: (Medicine) -> Unit,
    onOpenDetails: (Medicine) -> Unit,
    onFindInPharmacy: (String) -> Unit,
    onAddManualItem: (String) -> Unit,
    onToggleManualItem: (ManualShoppingItem) -> Unit,
    onDeleteManualItem: (ManualShoppingItem) -> Unit,
    onClearChecked: () -> Unit
) {
    var newManualText by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column {
            Text(
                text = "Список покупок",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Авто-пополнение по остаткам, курсам и срокам + сравнение цен в аптеках",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (itemsToBuy.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Все запасы в норме ✓", fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Когда лекарств останется ≤ ${AppConfig.LOW_STOCK_THRESHOLD.toInt()} ед. или истечёт срок годности, они появятся здесь автоматически",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            itemsToBuy.forEach { med ->
                val reason = when {
                    med.expiryStatus == ExpiryStatus.EXPIRED -> "Истёк срок годности (${med.kitName})"
                    med.expiryStatus == ExpiryStatus.EXPIRING_SOON -> "Скоро истекает срок (${med.kitName})"
                    else -> "Заканчивается: ${med.formattedQuantity} ${med.unit} (${med.kitName})"
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onOpenDetails(med) },
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column {
                            Text(
                                text = med.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = reason,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (med.expiryStatus == ExpiryStatus.EXPIRED) {
                                    if (isDarkTheme) ErrorDark else ErrorLight
                                } else {
                                    if (isDarkTheme) AmberPrimary else AmberTextLightMode
                                }
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onFindInPharmacy(med.name) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(11.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Rounded.LocalPharmacy, null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text("Найти цену", style = MaterialTheme.typography.labelMedium)
                            }
                            Button(
                                onClick = { onRestockMedicine(med) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(11.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AmberPrimary,
                                    contentColor = ObsidianInk
                                )
                            ) {
                                Icon(Icons.Rounded.AddShoppingCart, null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text("Куплено", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Заметки и нехватка под курсы",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            if (manualItems.any { it.checked }) {
                TextButton(onClick = onClearChecked) {
                    Text("Очистить купленные", style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = newManualText,
                onValueChange = { newManualText = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Добавить в список...") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.background,
                    unfocusedContainerColor = MaterialTheme.colorScheme.background,
                    focusedBorderColor = AmberPrimary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline
                )
            )
            Surface(
                onClick = {
                    val clean = newManualText.trim()
                    if (clean.isNotEmpty()) {
                        onAddManualItem(clean)
                        newManualText = ""
                    }
                },
                shape = RoundedCornerShape(14.dp),
                color = AmberPrimary,
                modifier = Modifier.size(50.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Add, contentDescription = "Добавить", tint = ObsidianInk)
                }
            }
        }

        if (manualItems.isEmpty()) {
            Text(
                text = "Здесь сохраняются ручные покупки и недостающие таблетки под курсы — список хранится в базе.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            manualItems.forEach { item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                        .clickable { onToggleManualItem(item) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (item.checked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (item.checked) AmberPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.bodyMedium,
                            textDecoration = if (item.checked) TextDecoration.LineThrough else TextDecoration.None
                        )
                        if (item.note.isNotBlank()) {
                            Text(
                                text = item.note,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(
                        onClick = { onFindInPharmacy(item.title) },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            Icons.Rounded.LocalPharmacy,
                            contentDescription = "Найти в аптеках",
                            tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    IconButton(
                        onClick = { onDeleteManualItem(item) },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Удалить", modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun PrescriptionScannerSheet(
    existingMedicines: List<Medicine>,
    isDarkTheme: Boolean,
    getAccessToken: suspend () -> String?,
    onDismiss: () -> Unit,
    onApplyCourses: (List<IntakeItem>) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showCamera by remember { mutableStateOf(false) }
    var isScanning by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var drafts by remember { mutableStateOf<List<PrescribedCourseDraft>>(emptyList()) }

    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) showCamera = true
    }

    if (showCamera) {
        QuickPhotoCaptureDialog(
            title = "Лист назначений / рецепт",
            onDismiss = { showCamera = false },
            onCaptured = { path ->
                showCamera = false
                scope.launch {
                    isScanning = true
                    errorMsg = null
                    val token = getAccessToken()
                    when (val res = GigaChatVisionService.scanPrescriptionPhoto(path, token)) {
                        is PrescriptionScanResult.Success -> drafts = res.items
                        is PrescriptionScanResult.Error -> errorMsg = res.message
                    }
                    runCatching { File(path).delete() }
                    isScanning = false
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Сканер листа назначений",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Сфотографируй назначение врача или рецепт — ИИ соберёт расписание приёмов и сверит наличие в аптечке.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Button(
            onClick = {
                val ok = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
                if (ok) showCamera = true else cameraPermission.launch(Manifest.permission.CAMERA)
            },
            enabled = !isScanning,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = AmberPrimary,
                contentColor = ObsidianInk
            )
        ) {
            Icon(Icons.Rounded.DocumentScanner, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (drafts.isEmpty()) "Сфотографировать назначение" else "Переснять лист назначений",
                fontWeight = FontWeight.Bold
            )
        }

        if (isScanning) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = AmberPrimary)
                Spacer(modifier = Modifier.width(10.dp))
                Text("Распознаём назначения...", style = MaterialTheme.typography.bodyMedium)
            }
        }

        errorMsg?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        drafts.forEach { d ->
            val matchedKitMed = remember(existingMedicines, d.medicineName) {
                findMatchingMedicine(existingMedicines, d.medicineName)
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(d.medicineName, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "${d.doseText} • ${d.times.joinToString(", ")} • ${d.durationDays} дн.",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isDarkTheme) AmberPrimary else AmberTextLightMode
                    )
                    Text(
                        text = if (matchedKitMed != null) {
                            "Есть в аптечке «${matchedKitMed.kitName}» (${matchedKitMed.formattedQuantity} ${matchedKitMed.unit})"
                        } else {
                            "Нет в аптечке — стоит проверить наличие"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (drafts.isNotEmpty()) {
            Button(
                onClick = {
                    val today = LocalDate.now().toEpochDay()
                    val generated = drafts.flatMap { draft ->
                        val matchedId = findMatchingMedicine(existingMedicines, draft.medicineName)?.id
                        draft.times.map { slot ->
                            val hour = slot.substringBefore(":").toIntOrNull() ?: 9
                            val period = when {
                                hour < 12 -> "Утро"
                                hour < 18 -> "День"
                                else -> "Вечер"
                            }
                            IntakeItem(
                                medicineId = matchedId,
                                medicineName = draft.medicineName,
                                dosageNote = draft.note,
                                doseText = draft.doseText,
                                period = period,
                                timeText = slot,
                                startEpochDay = today,
                                durationDays = draft.durationDays
                            )
                        }
                    }
                    onApplyCourses(generated)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberPrimary,
                    contentColor = ObsidianInk
                )
            ) {
                Text("Добавить курсы (${drafts.size})", fontWeight = FontWeight.Bold)
            }
        }

        TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Закрыть", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
