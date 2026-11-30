package ru.aptechka.app.ui.sheets

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ru.aptechka.app.model.IntakeItem
import ru.aptechka.app.model.Medicine
import ru.aptechka.app.model.formatQuantityValue
import ru.aptechka.app.model.parseDoseAmount
import ru.aptechka.app.ui.theme.AmberPrimary
import ru.aptechka.app.ui.theme.AmberTextLightMode
import ru.aptechka.app.ui.theme.ObsidianInk
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CourseSetupSheet(
    medicine: Medicine,
    isPro: Boolean,
    isDarkTheme: Boolean,
    onDismiss: () -> Unit,
    onSaveCourse: (items: List<IntakeItem>, missingStockNote: Pair<String, String>?) -> Unit
) {
    var timesPerDay by remember { mutableIntStateOf(2) }
    var timeSlots by remember { mutableStateOf(listOf("09:00", "21:00")) }
    var editingSlotIndex by remember { mutableStateOf<Int?>(null) }

    var doseText by remember { mutableStateOf("1 ${medicine.unit}") }
    var durationDays by remember { mutableIntStateOf(7) }
    var courseNote by remember {
        mutableStateOf(medicine.dosageNote.ifBlank { "После еды, запивая водой" })
    }
    var addMissingToShopping by remember { mutableStateOf(true) }

    val doseNumber = parseDoseAmount(doseText)
    val effectiveDays = if (durationDays > 0) durationDays else 30
    val neededForCourse = ceil(doseNumber * timesPerDay * effectiveDays)
    val missingStock = (neededForCourse - medicine.quantity).coerceAtLeast(0.0)

    fun updateFrequency(newCount: Int) {
        timesPerDay = newCount
        timeSlots = when (newCount) {
            1 -> listOf("09:00")
            2 -> listOf("09:00", "21:00")
            3 -> listOf("09:00", "14:00", "21:00")
            else -> listOf("08:00", "12:30", "17:00", "21:30")
        }
    }

    editingSlotIndex?.let { idx ->
        val currentParts = timeSlots.getOrElse(idx) { "09:00" }.split(":")
        val initHour = currentParts.getOrNull(0)?.toIntOrNull() ?: 9
        val initMinute = currentParts.getOrNull(1)?.toIntOrNull() ?: 0
        val pickerState = rememberTimePickerState(
            initialHour = initHour,
            initialMinute = initMinute,
            is24Hour = true
        )

        AlertDialog(
            onDismissRequest = { editingSlotIndex = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Время приёма №${idx + 1}", fontWeight = FontWeight.Bold) },
            text = {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TimePicker(state = pickerState)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val formatted = String.format(Locale.US, "%02d:%02d", pickerState.hour, pickerState.minute)
                        timeSlots = timeSlots.mapIndexed { i, old -> if (i == idx) formatted else old }.sorted()
                        editingSlotIndex = null
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AmberPrimary,
                        contentColor = ObsidianInk
                    )
                ) {
                    Text("Готово", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { editingSlotIndex = null }) {
                    Text("Отмена", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Настройка курса",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = medicine.name,
            style = MaterialTheme.typography.titleMedium,
            color = if (isDarkTheme) AmberPrimary else AmberTextLightMode,
            fontWeight = FontWeight.Bold
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Сколько раз в день принимать",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 2, 3, 4).forEach { count ->
                    val active = timesPerDay == count
                    Surface(
                        onClick = { updateFrequency(count) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (active) AmberPrimary else MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = if (count == 1) "1 раз" else "$count раза",
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) ObsidianInk else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Время приёма (нажми для выбора)",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                timeSlots.forEachIndexed { index, timeStr ->
                    Surface(
                        onClick = { editingSlotIndex = index },
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.AccessTime,
                                contentDescription = null,
                                tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Приём ${index + 1}: $timeStr",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Дозировка на один приём",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("0.5 ${medicine.unit}", "1 ${medicine.unit}", "2 ${medicine.unit}").forEach { preset ->
                    val active = doseText == preset
                    Surface(
                        onClick = { doseText = preset },
                        shape = RoundedCornerShape(10.dp),
                        color = if (active) AmberPrimary else MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = preset,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) ObsidianInk else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
            OutlinedTextField(
                value = doseText,
                onValueChange = { doseText = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Разовая доза") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Продолжительность курса",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf(5, 7, 10, 14, 30, 0)) { daysOption ->
                    val active = durationDays == daysOption
                    Surface(
                        onClick = { durationDays = daysOption },
                        shape = RoundedCornerShape(10.dp),
                        color = if (active) AmberPrimary else MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = if (daysOption == 0) "Постоянно" else "$daysOption дн.",
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) ObsidianInk else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
            if (durationDays > 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "До ${LocalDate.now().plusDays(durationDays.toLong() - 1).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalIconButton(
                            onClick = { if (durationDays > 1) durationDays -= 1 },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Rounded.Remove, contentDescription = null)
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        FilledTonalIconButton(
                            onClick = { durationDays += 1 },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null)
                        }
                    }
                }
            }
        }

        if (isPro) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (missingStock > 0.0) {
                            "PRO-расчёт: нужно ${formatQuantityValue(neededForCourse)} ${medicine.unit}, в наличии ${medicine.formattedQuantity} ${medicine.unit}. Не хватает ~${formatQuantityValue(missingStock)} ${medicine.unit}."
                        } else {
                            "PRO-расчёт: нужно ${formatQuantityValue(neededForCourse)} ${medicine.unit} — текущего остатка (${medicine.formattedQuantity} ${medicine.unit}) хватает."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (missingStock > 0.0) {
                            if (isDarkTheme) AmberPrimary else AmberTextLightMode
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontWeight = if (missingStock > 0.0) FontWeight.SemiBold else FontWeight.Normal
                    )
                    if (missingStock > 0.0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { addMissingToShopping = !addMissingToShopping }
                        ) {
                            Checkbox(
                                checked = addMissingToShopping,
                                onCheckedChange = { addMissingToShopping = it }
                            )
                            Text(
                                text = "Добавить нехватку в авто-список покупок",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }

        OutlinedTextField(
            value = courseNote,
            onValueChange = { courseNote = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Комментарий к приёму") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Отмена")
            }
            Button(
                onClick = {
                    val today = LocalDate.now().toEpochDay()
                    val cleanDose = doseText.trim().ifBlank { "1 ${medicine.unit}" }
                    val items = timeSlots.map { slot ->
                        val hour = slot.substringBefore(":").toIntOrNull() ?: 9
                        val periodLabel = when {
                            hour < 12 -> "Утро"
                            hour < 18 -> "День"
                            else -> "Вечер"
                        }
                        IntakeItem(
                            medicineId = medicine.id,
                            medicineName = medicine.name,
                            dosageNote = courseNote.trim().ifBlank { "По схеме" },
                            doseText = cleanDose,
                            period = periodLabel,
                            timeText = slot,
                            startEpochDay = today,
                            durationDays = durationDays,
                            lastTakenEpochDay = 0L,
                            taken = false
                        )
                    }
                    val shortageNote = if (isPro && missingStock > 0.0 && addMissingToShopping) {
                        medicine.name to "Не хватает ~${formatQuantityValue(missingStock)} ${medicine.unit} на курс"
                    } else {
                        null
                    }
                    onSaveCourse(items, shortageNote)
                },
                modifier = Modifier
                    .weight(1.4f)
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberPrimary,
                    contentColor = ObsidianInk
                )
            ) {
                Text("Запустить курс", fontWeight = FontWeight.Bold)
            }
        }
    }
}
