package ru.aptechka.app.ui.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.aptechka.app.data.IntakeLogEntry
import ru.aptechka.app.model.IntakeItem
import ru.aptechka.app.scanner.CompatibilityReport
import ru.aptechka.app.ui.components.AmberHeroProgressCard
import ru.aptechka.app.ui.components.KeyValueRow
import ru.aptechka.app.ui.components.UnderlineTabRow
import ru.aptechka.app.ui.theme.*
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private data class CourseSummary(
    val title: String,
    val doseText: String,
    val timesPerDay: Int,
    val currentDay: Int,
    val durationDays: Int
)

@Composable
fun IntakeScreen(
    items: List<IntakeItem>,
    logs: List<IntakeLogEntry>,
    isPro: Boolean,
    isDarkTheme: Boolean,
    isCheckingCompat: Boolean,
    compatReport: CompatibilityReport?,
    compatError: String?,
    onCheckCompatibility: (List<Triple<String, String, Int>>) -> Unit,
    onOpenPro: () -> Unit,
    onOpenPrescriptionScanner: () -> Unit,
    onExportPdfReport: () -> Unit,
    onToggleTaken: (IntakeItem) -> Unit,
    onDeleteIntake: (IntakeItem) -> Unit
) {
    var selectedTabIdx by rememberSaveable { mutableIntStateOf(1) }
    val offsetDays = selectedTabIdx - 1

    val today = remember { LocalDate.now() }
    val targetDate = remember(offsetDays) { today.plusDays(offsetDays.toLong()) }
    val targetEpochDay = targetDate.toEpochDay()
    val todayEpochDay = today.toEpochDay()

    val todayActiveItems = remember(items, todayEpochDay) {
        items.filter { it.isActiveOn(todayEpochDay) }.sortedBy { it.timeText }
    }
    val dayActiveItems = remember(items, targetEpochDay) {
        items.filter { it.isActiveOn(targetEpochDay) }.sortedBy { it.timeText }
    }

    val completedToday = todayActiveItems.count { it.isTakenOn(todayEpochDay) }
    val totalToday = todayActiveItems.size
    val progressPercent = if (totalToday > 0) (completedToday * 100) / totalToday else 0

    val nextDose = remember(todayActiveItems, todayEpochDay) {
        val nowTime = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        todayActiveItems.firstOrNull { !it.isTakenOn(todayEpochDay) && it.timeText >= nowTime }
            ?: todayActiveItems.firstOrNull { !it.isTakenOn(todayEpochDay) }
    }

    val activeCourses = remember(todayActiveItems, todayEpochDay) {
        todayActiveItems
            .groupBy { "${it.medicineName}_${it.startEpochDay}_${it.durationDays}" }
            .values
            .map { group ->
                val first = group.first()
                CourseSummary(
                    title = first.medicineName,
                    doseText = first.doseText,
                    timesPerDay = group.size,
                    currentDay = first.currentCourseDay(todayEpochDay),
                    durationDays = first.durationDays
                )
            }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Приём",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = targetDate.format(DateTimeFormatter.ofPattern("d MMMM, EEEE", Locale("ru"))),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        onClick = onOpenPrescriptionScanner,
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
                        modifier = Modifier.height(38.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Rounded.DocumentScanner,
                                contentDescription = null,
                                tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                                modifier = Modifier.size(16.dp)
                            )
                            Text("Рецепт", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Surface(
                        onClick = { if (isPro) onExportPdfReport() else onOpenPro() },
                        shape = RoundedCornerShape(12.dp),
                        color = AmberPrimary,
                        modifier = Modifier.height(38.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, tint = ObsidianInk, modifier = Modifier.size(16.dp))
                            Text("PDF", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = ObsidianInk)
                        }
                    }
                }
            }
        }

        item {
            AmberHeroProgressCard(
                eyebrow = "ДАШБОРД ПРИЁМА",
                title = if (totalToday == 0) "Нет приёмов" else "$completedToday из $totalToday выполнено",
                subtitle = when {
                    totalToday == 0 -> "Выбери препарат в аптечке или отсканируй лист назначений"
                    nextDose != null -> "Ближайший в ${nextDose.timeText} • ${nextDose.medicineName} (${nextDose.doseText})"
                    else -> "Все лекарства на сегодня приняты"
                },
                percent = progressPercent
            )
        }

        if (activeCourses.size >= 2) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Совместимость курсов",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Surface(shape = RoundedCornerShape(8.dp), color = AmberPrimary) {
                                Text(
                                    text = "PRO",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = ObsidianInk
                                )
                            }
                        }

                        compatReport?.let { rep ->
                            Text(rep.summary, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            rep.warnings.forEach { w ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                                        .padding(10.dp)
                                ) {
                                    Text(w.title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                    Text(w.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }

                        compatError?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }

                        OutlinedButton(
                            onClick = {
                                if (!isPro) {
                                    onOpenPro()
                                } else {
                                    val payload = activeCourses.map { Triple(it.title, it.doseText, it.timesPerDay) }
                                    onCheckCompatibility(payload)
                                }
                            },
                            enabled = !isCheckingCompat,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (isCheckingCompat) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Проверяем...")
                            } else {
                                Text(if (isPro) "Проверить пересечения курсов" else "Открыть проверку в PRO")
                            }
                        }
                    }
                }
            }
        }

        if (activeCourses.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Активные курсы (${activeCourses.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(activeCourses) { course ->
                            val coursePercent = if (course.durationDays > 0) {
                                ((course.currentDay * 100) / course.durationDays).coerceIn(0, 100)
                            } else {
                                100
                            }
                            val animatedCourseRing by animateFloatAsState(
                                targetValue = coursePercent / 100f,
                                animationSpec = tween(durationMillis = 500, easing = FastOutSlowInEasing),
                                label = "courseRing"
                            )
                            Surface(
                                modifier = Modifier.width(235.dp),
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = course.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            CircularProgressIndicator(
                                                progress = { animatedCourseRing },
                                                modifier = Modifier.fillMaxSize(),
                                                strokeWidth = 2.5.dp,
                                                color = AmberPrimary,
                                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                                            )
                                            Text(
                                                text = if (course.durationDays > 0) "$coursePercent%" else "∞",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                    HorizontalDivider(
                                        thickness = 0.5.dp,
                                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                                    )
                                    KeyValueRow("Разовая доза", course.doseText, isDarkTheme = isDarkTheme)
                                    KeyValueRow("Режим", "${course.timesPerDay} р/день", isDarkTheme = isDarkTheme)
                                    KeyValueRow(
                                        "Прогресс",
                                        if (course.durationDays > 0) "День ${course.currentDay} из ${course.durationDays}" else "Постоянно",
                                        isDarkTheme = isDarkTheme
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            UnderlineTabRow(
                tabs = listOf("Вчера", "Сегодня", "Завтра"),
                selectedIndex = selectedTabIdx,
                onSelect = { selectedTabIdx = it }
            )
        }

        if (dayActiveItems.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("На этот день приёмов нет", fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Открой любое лекарство в аптечке и нажми «Назначить курс приёма»",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(dayActiveItems, key = { it.id }) { item ->
                val isToday = offsetDays == 0
                val wasLoggedOnTargetDay = remember(logs, item.id, targetEpochDay, item.lastTakenEpochDay) {
                    item.lastTakenEpochDay == targetEpochDay ||
                        logs.any { it.intakeItemId == item.id && it.epochDay == targetEpochDay }
                }
                val isTakenToday = item.isTakenOn(todayEpochDay)

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${item.timeText} • ${item.period} • ${item.doseText}",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isDarkTheme) AmberPrimary else AmberTextLightMode,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = item.medicineName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = item.dosageNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (isToday) {
                            Surface(
                                onClick = { onToggleTaken(item) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isTakenToday) AmberPrimary else MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (isTakenToday) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (isTakenToday) ObsidianInk else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (isTakenToday) "Принято" else "Выпить",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isTakenToday) ObsidianInk else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        } else {
                            val badgeText = when {
                                offsetDays > 0 -> "По плану"
                                wasLoggedOnTargetDay -> "Принято ✓"
                                else -> "Пропущено"
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (offsetDays < 0 && wasLoggedOnTargetDay) {
                                    AmberPrimary.copy(alpha = 0.25f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                }
                            ) {
                                Text(
                                    text = badgeText,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (offsetDays < 0 && wasLoggedOnTargetDay) {
                                        if (isDarkTheme) AmberPrimary else AmberTextLightMode
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }

                        IconButton(onClick = { onDeleteIntake(item) }) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "Убрать",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        if (isPro && logs.isNotEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Журнал приёма (для отчёта врачу)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        logs.take(5).forEach { log ->
                            Text(
                                text = "${log.timestampText} • ${log.medicineName} (${log.doseText})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
