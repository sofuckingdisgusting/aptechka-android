package ru.aptechka.app.ui.sheets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.aptechka.app.model.Medicine
import ru.aptechka.app.scanner.BarcodeLookupService
import ru.aptechka.app.scanner.CameraScannerSection
import ru.aptechka.app.scanner.GigaChatResult
import ru.aptechka.app.scanner.GigaChatVisionService
import ru.aptechka.app.scanner.GrlsSuggestion
import ru.aptechka.app.ui.theme.AmberPrimary
import ru.aptechka.app.ui.theme.AmberTextLightMode
import ru.aptechka.app.ui.theme.ObsidianInk
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun AddMedicineSheet(
    targetKitName: String,
    existingMedicines: List<Medicine>,
    deviceId: String,
    isUnlimitedAi: Boolean,
    isDarkTheme: Boolean,
    freeScansLeft: Int,
    getAccessToken: suspend () -> String?,
    onAiScanConsumed: () -> Unit,
    onOpenProTab: () -> Unit,
    onSave: (Medicine) -> Unit
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val nameSectionRequester = remember { BringIntoViewRequester() }
    val dosageSectionRequester = remember { BringIntoViewRequester() }

    var name by remember { mutableStateOf("") }
    var activeSubstance by remember { mutableStateOf("") }
    var nameManuallyEdited by remember { mutableStateOf(false) }
    var nameResolvedFromDb by remember { mutableStateOf(false) }
    var suppressGrlsDropdown by remember { mutableStateOf(false) }
    var grlsSuggestions by remember { mutableStateOf<List<GrlsSuggestion>>(emptyList()) }
    var grlsSearchHint by remember { mutableStateOf<String?>(null) }
    var isSearchingGrls by remember { mutableStateOf(false) }

    var dosageNote by remember { mutableStateOf("") }
    var quantityText by remember { mutableStateOf("10") }
    var unit by remember { mutableStateOf("таб.") }
    var expiryDate by remember { mutableStateOf(LocalDate.now().plusMonths(12)) }
    var expiryDetected by remember { mutableStateOf(false) }
    var photoPath by remember { mutableStateOf<String?>(null) }
    var wasSaved by remember { mutableStateOf(false) }
    var barcode by remember { mutableStateOf("") }
    var hasScannedData by remember { mutableStateOf(false) }

    var isAiAnalyzing by remember { mutableStateOf(false) }
    var aiStatusMessage by remember { mutableStateOf<String?>(null) }

    val availableUnits = listOf("таб.", "капс.", "шт.", "мл", "пак.")
    val availableTags = listOf("Боль", "Температура", "Простуда", "ЖКТ", "Аллергия")
    var selectedTags by remember { mutableStateOf(setOf<String>()) }

    val canUseAi = isUnlimitedAi || freeScansLeft > 0

    DisposableEffect(Unit) {
        onDispose {
            if (!wasSaved) {
                photoPath?.let { path -> runCatching { File(path).delete() } }
            }
        }
    }

    LaunchedEffect(name, suppressGrlsDropdown) {
        val query = name.trim()
        if (suppressGrlsDropdown || query.length < 2) {
            grlsSuggestions = emptyList()
            grlsSearchHint = null
            isSearchingGrls = false
            return@LaunchedEffect
        }
        delay(280L)
        isSearchingGrls = true
        val token = getAccessToken()
        val outcome = GigaChatVisionService.searchGrls(query, token)
        isSearchingGrls = false
        grlsSuggestions = outcome.items
        grlsSearchHint = outcome.errorHint
        if (outcome.items.isNotEmpty()) {
            delay(80L)
            runCatching { nameSectionRequester.bringIntoView() }
        }
    }

    fun runAiRecognition(path: String, skipCache: Boolean = false) {
        if (!canUseAi) {
            aiStatusMessage = "Бесплатные ИИ-сканы закончились. Введи данные вручную или открой Семейный Plus"
            return
        }
        scope.launch {
            isAiAnalyzing = true
            aiStatusMessage = "ИИ изучает упаковку..."
            val token = getAccessToken()
            when (
                val res = GigaChatVisionService.analyzeMedicinePhoto(
                    photoPath = path,
                    barcode = barcode,
                    deviceId = deviceId,
                    skipCache = skipCache,
                    accessToken = token
                )
            ) {
                is GigaChatResult.Success -> {
                    val data = res.data
                    if (!data.fromCache) {
                        onAiScanConsumed()
                    }
                    suppressGrlsDropdown = true
                    grlsSuggestions = emptyList()
                    grlsSearchHint = null
                    name = data.name
                    nameResolvedFromDb = true
                    if (data.activeSubstance.isNotBlank()) activeSubstance = data.activeSubstance
                    if (data.dosageNote.isNotBlank()) dosageNote = data.dosageNote
                    if (data.expiryYear != null && data.expiryMonth != null) {
                        runCatching {
                            YearMonth.of(data.expiryYear, data.expiryMonth).atEndOfMonth()
                        }.getOrNull()?.let {
                            expiryDate = it
                            expiryDetected = true
                        }
                    }
                    if (data.quantity != null) quantityText = data.quantity.toString()
                    if (data.unit.isNotBlank()) unit = data.unit
                    if (data.tags.isNotEmpty()) selectedTags = data.tags.toSet()

                    aiStatusMessage = if (data.fromCache) {
                        "Найдено в общей базе ✓ (попытка не списана)"
                    } else {
                        "Упаковка распознана ✓"
                    }
                }
                is GigaChatResult.Error -> {
                    aiStatusMessage = res.message
                }
            }
            isAiAnalyzing = false
        }
    }

    LaunchedEffect(barcode) {
        if (barcode.isBlank() || isAiAnalyzing || nameResolvedFromDb) return@LaunchedEffect

        val knownLocal = existingMedicines.firstOrNull { it.barcode == barcode }
        if (knownLocal != null) {
            if (!nameManuallyEdited) {
                suppressGrlsDropdown = true
                grlsSuggestions = emptyList()
                name = knownLocal.name
                nameResolvedFromDb = true
            }
            if (activeSubstance.isBlank()) activeSubstance = knownLocal.activeSubstance
            if (dosageNote.isBlank()) dosageNote = knownLocal.dosageNote
            if (selectedTags.isEmpty()) selectedTags = knownLocal.tags.toSet()
            aiStatusMessage = "Найдено в вашей аптечке ✓"
            return@LaunchedEffect
        }

        val token = getAccessToken()
        val remote = BarcodeLookupService.lookupByBarcode(barcode, token)
        if (remote != null && !nameManuallyEdited && !nameResolvedFromDb && !isAiAnalyzing) {
            suppressGrlsDropdown = true
            grlsSuggestions = emptyList()
            name = remote.title
            nameResolvedFromDb = true
            if (remote.activeSubstance.isNotBlank()) activeSubstance = remote.activeSubstance
            if (remote.dosageNote.isNotBlank()) dosageNote = remote.dosageNote
            if (remote.quantity != null) quantityText = remote.quantity.toString()
            if (remote.unit.isNotBlank()) unit = remote.unit
            if (remote.tags.isNotEmpty()) selectedTags = remote.tags.toSet()
            if (remote.fromCloudCache) {
                aiStatusMessage = "Найдено по штрихкоду в кэше ✓ (ИИ не потрачен)"
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Добавление в аптечку «$targetKitName»",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )

        CameraScannerSection(
            hasScannedData = hasScannedData || nameResolvedFromDb,
            photoSaved = photoPath != null,
            onScanResult = { result ->
                hasScannedData = true
                if (result.barcode != null && barcode.isBlank()) {
                    barcode = result.barcode
                }
                if (result.detectedExpiryDate != null && !expiryDetected) {
                    expiryDate = result.detectedExpiryDate
                    expiryDetected = true
                }
            },
            onPhotoCaptured = { savedPath ->
                photoPath?.takeIf { it != savedPath }?.let { old ->
                    runCatching { File(old).delete() }
                }
                photoPath = savedPath
                runAiRecognition(savedPath)
            }
        )

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable(enabled = !canUseAi, onClick = onOpenProTab),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isAiAnalyzing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = AmberPrimary
                    )
                } else {
                    Icon(
                        Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = if (isDarkTheme) AmberPrimary else AmberTextLightMode,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = aiStatusMessage ?: if (isUnlimitedAi) {
                        "Сфоткай пачку или начни вводить название из ГРЛС"
                    } else if (freeScansLeft > 0) {
                        "Сфоткай пачку (осталось $freeScansLeft ИИ-сканов) или выбери из реестра ГРЛС"
                    } else {
                        "Бесплатные ИИ-сканы исчерпаны • Вводи из реестра ГРЛС или открой Plus →"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                if (!isAiAnalyzing && photoPath != null && canUseAi) {
                    IconButton(
                        onClick = { photoPath?.let { runAiRecognition(it, skipCache = true) } },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Перераспознать", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .bringIntoViewRequester(nameSectionRequester),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it
                    nameManuallyEdited = it.isNotBlank()
                    suppressGrlsDropdown = false
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { state ->
                        if (state.isFocused) {
                            scope.launch {
                                delay(220L)
                                runCatching { nameSectionRequester.bringIntoView() }
                            }
                        }
                    },
                label = { Text("Название лекарства (поиск по ГРЛС)") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                trailingIcon = {
                    if (isSearchingGrls) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = AmberPrimary
                        )
                    } else if (name.isNotBlank()) {
                        IconButton(onClick = {
                            name = ""
                            nameManuallyEdited = false
                            nameResolvedFromDb = false
                            suppressGrlsDropdown = false
                            grlsSuggestions = emptyList()
                            grlsSearchHint = null
                        }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Очистить")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )

            grlsSearchHint?.let { hint ->
                Text(
                    text = hint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }

            if (grlsSuggestions.isNotEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                ) {
                    Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        grlsSuggestions.forEachIndexed { idx, item ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        focusManager.clearFocus()
                                        suppressGrlsDropdown = true
                                        grlsSuggestions = emptyList()
                                        grlsSearchHint = null
                                        name = item.name
                                        nameResolvedFromDb = true
                                        if (item.activeSubstance.isNotBlank()) {
                                            activeSubstance = item.activeSubstance
                                        }
                                        if (item.unit.isNotBlank()) {
                                            unit = item.unit
                                        }
                                        if (dosageNote.isBlank() && item.dosageForm.isNotBlank()) {
                                            dosageNote = item.dosageForm
                                        }
                                        aiStatusMessage = if (item.isRx) {
                                            "Из реестра ГРЛС ✓ (по рецепту врача)"
                                        } else {
                                            "Из реестра ГРЛС ✓"
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 9.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (item.isRx) "Рецепт" else "ГРЛС",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isDarkTheme) AmberPrimary else AmberTextLightMode,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                val subParts = listOf(item.activeSubstance, item.dosageForm)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" • ")
                                if (subParts.isNotBlank()) {
                                    Text(
                                        text = subParts,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (idx < grlsSuggestions.lastIndex) {
                                HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                                )
                            }
                        }
                    }
                }
            }
        }

        OutlinedTextField(
            value = dosageNote,
            onValueChange = { dosageNote = it },
            modifier = Modifier
                .fillMaxWidth()
                .bringIntoViewRequester(dosageSectionRequester)
                .onFocusChanged { state ->
                    if (state.isFocused) {
                        scope.launch {
                            delay(220L)
                            runCatching { dosageSectionRequester.bringIntoView() }
                        }
                    }
                },
            label = { Text("Как принимать") },
            placeholder = { Text("Например: По 1 таб. 2 раза в день после еды") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            shape = RoundedCornerShape(14.dp)
        )

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(availableUnits) { itemUnit ->
                val active = unit == itemUnit
                Surface(
                    onClick = { unit = itemUnit },
                    shape = RoundedCornerShape(10.dp),
                    color = if (active) AmberPrimary else MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = itemUnit,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) ObsidianInk else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            OutlinedTextField(
                value = quantityText,
                onValueChange = { input ->
                    val filtered = input.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' }
                    if (filtered.count { it == '.' || it == ',' } <= 1) {
                        quantityText = filtered
                    }
                },
                modifier = Modifier.weight(0.85f),
                label = { Text("Остаток ($unit)") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )
            Column(modifier = Modifier.weight(1.15f)) {
                OutlinedTextField(
                    value = expiryDate.format(DateTimeFormatter.ofPattern("MM.yyyy")),
                    onValueChange = {},
                    readOnly = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Годен до") },
                    leadingIcon = {
                        IconButton(onClick = {
                            expiryDate = expiryDate.minusMonths(1)
                            expiryDetected = true
                        }) {
                            Icon(Icons.Rounded.Remove, contentDescription = "Минус 1 месяц")
                        }
                    },
                    trailingIcon = {
                        IconButton(onClick = {
                            expiryDate = expiryDate.plusMonths(1)
                            expiryDetected = true
                        }) {
                            Icon(Icons.Rounded.Add, contentDescription = "Плюс 1 месяц")
                        }
                    },
                    shape = RoundedCornerShape(14.dp)
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (expiryDetected) "✓ Срок подтверждён" else "Проверь дату на торце пачки",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (expiryDetected) {
                        if (isDarkTheme) AmberPrimary else AmberTextLightMode
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(start = 6.dp)
                )
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            availableTags.forEach { tag ->
                val active = tag in selectedTags
                Surface(
                    onClick = {
                        selectedTags = if (active) selectedTags - tag else selectedTags + tag
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = if (active) AmberPrimary else MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = tag,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) ObsidianInk else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        Button(
            onClick = {
                if (name.isNotBlank()) {
                    wasSaved = true
                    val parsedQty = quantityText.replace(',', '.').toDoubleOrNull()?.coerceAtLeast(0.0) ?: 1.0
                    onSave(
                        Medicine(
                            name = name.trim(),
                            activeSubstance = activeSubstance.trim(),
                            dosageNote = dosageNote.trim(),
                            quantity = parsedQty,
                            unit = unit,
                            expiryEpochDay = expiryDate.toEpochDay(),
                            tagsCsv = selectedTags.joinToString(", "),
                            photoPath = photoPath,
                            barcode = barcode,
                            kitName = targetKitName
                        )
                    )
                }
            },
            enabled = name.isNotBlank() && !isAiAnalyzing,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = AmberPrimary,
                contentColor = ObsidianInk
            )
        ) {
            Text("Сохранить в «$targetKitName»", fontWeight = FontWeight.Bold)
        }
    }
}
