package ru.aptechka.app.ui.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import ru.aptechka.app.config.AppConfig
import ru.aptechka.app.model.ExpiryStatus
import ru.aptechka.app.model.Medicine
import ru.aptechka.app.ui.components.AmberHeroProgressCard
import ru.aptechka.app.ui.components.pluralizeRu
import ru.aptechka.app.ui.theme.*
import java.io.File

@Composable
fun KitScreen(
    kits: List<String>,
    activeKit: String,
    onSelectKit: (String) -> Unit,
    onAddKitClick: () -> Unit,
    medicines: List<Medicine>,
    shoppingCount: Int,
    isDarkTheme: Boolean,
    onOpenShoppingList: () -> Unit,
    onOpenScanner: () -> Unit,
    onDecrement: (Long) -> Unit,
    onOpenDetails: (Medicine) -> Unit,
    onFindInPharmacy: (String) -> Unit
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf("Все") }
    val filters = listOf(
        "Все",
        "Заканчиваются",
        "Скоро истекает",
        "Просрочено",
        "Боль",
        "Температура",
        "Простуда",
        "ЖКТ",
        "Аллергия"
    )

    val goodCount = remember(medicines) { medicines.count { it.expiryStatus == ExpiryStatus.GOOD } }
    val attentionCount = remember(medicines) { medicines.count { it.expiryStatus != ExpiryStatus.GOOD } }
    val lowStockCount = remember(medicines) { medicines.count { it.quantity <= AppConfig.LOW_STOCK_THRESHOLD } }
    val freshPercent = if (medicines.isNotEmpty()) (goodCount * 100) / medicines.size else 100

    val filteredMedicines = remember(medicines, searchQuery, selectedFilter) {
        medicines.filter { med ->
            val matchesQuery = searchQuery.isBlank() ||
                med.name.contains(searchQuery, ignoreCase = true) ||
                med.activeSubstance.contains(searchQuery, ignoreCase = true) ||
                med.dosageNote.contains(searchQuery, ignoreCase = true) ||
                med.tags.any { it.contains(searchQuery, ignoreCase = true) }

            val matchesFilter = when (selectedFilter) {
                "Все" -> true
                "Заканчиваются" -> med.quantity <= AppConfig.LOW_STOCK_THRESHOLD
                "Скоро истекает" -> med.expiryStatus == ExpiryStatus.EXPIRING_SOON
                "Просрочено" -> med.expiryStatus == ExpiryStatus.EXPIRED
                else -> med.tags.any { it.equals(selectedFilter, ignoreCase = true) }
            }
            matchesQuery && matchesFilter
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Аптечка • $activeKit",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "В наличии: ${medicines.size} • Заканчивается: $lowStockCount • Срок: $attentionCount",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            onClick = onOpenShoppingList,
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
                            modifier = Modifier.height(44.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ShoppingCart,
                                    contentDescription = "Список покупок",
                                    tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                                    modifier = Modifier.size(19.dp)
                                )
                                if (shoppingCount > 0) {
                                    Text(
                                        text = "$shoppingCount",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isDarkTheme) AmberPrimary else ObsidianInk
                                    )
                                }
                            }
                        }

                        Surface(
                            onClick = onOpenScanner,
                            shape = RoundedCornerShape(14.dp),
                            color = AmberPrimary,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.QrCodeScanner,
                                    contentDescription = "Сканировать",
                                    tint = ObsidianInk,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items(kits) { kitName ->
                        val isCurrent = kitName.equals(activeKit, ignoreCase = true)
                        Surface(
                            onClick = { onSelectKit(kitName) },
                            shape = RoundedCornerShape(11.dp),
                            color = if (isCurrent) AmberPrimary else MaterialTheme.colorScheme.surface,
                            border = if (!isDarkTheme && !isCurrent) {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            } else {
                                null
                            },
                            modifier = Modifier.height(34.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Inventory2,
                                    contentDescription = null,
                                    tint = if (isCurrent) ObsidianInk else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = kitName,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isCurrent) ObsidianInk else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                    item {
                        Surface(
                            onClick = onAddKitClick,
                            shape = RoundedCornerShape(11.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
                            modifier = Modifier.height(34.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = "Добавить аптечку",
                                    tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "Аптечка",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            val prepWord = pluralizeRu(medicines.size, "препарат", "препарата", "препаратов")
            val lowThresholdInt = AppConfig.LOW_STOCK_THRESHOLD.toInt()
            val heroSubtitle = when {
                lowStockCount > 0 && attentionCount > 0 ->
                    "Заканчивается: $lowStockCount • Истекает срок: $attentionCount • Нажми для проверки"
                lowStockCount > 0 ->
                    "Заканчивается препаратов: $lowStockCount (≤ $lowThresholdInt ед.) • Нажми, чтобы посмотреть"
                attentionCount > 0 ->
                    "Истекает или просрочено: $attentionCount • Нажми, чтобы проверить"
                else ->
                    "Все сроки и запасы в порядке • Сканер готов"
            }
            AmberHeroProgressCard(
                eyebrow = "Аптечка «$activeKit»",
                title = "${medicines.size} $prepWord",
                subtitle = heroSubtitle,
                percent = freshPercent,
                onClick = {
                    selectedFilter = when {
                        selectedFilter != "Все" -> "Все"
                        lowStockCount > 0 -> "Заканчиваются"
                        attentionCount > 0 -> "Скоро истекает"
                        else -> "Все"
                    }
                }
            )
        }

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text(
                        "Поиск по названию, веществу...",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                leadingIcon = {
                    Icon(
                        Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Очистить")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    focusedBorderColor = AmberPrimary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
                )
            )
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filters) { filter ->
                    val active = selectedFilter == filter
                    val labelText = if (filter == "Заканчиваются" && lowStockCount > 0) {
                        "Заканчиваются ($lowStockCount)"
                    } else {
                        filter
                    }
                    Surface(
                        onClick = { selectedFilter = filter },
                        shape = RoundedCornerShape(10.dp),
                        color = if (active) AmberPrimary else MaterialTheme.colorScheme.surface,
                        border = if (!isDarkTheme && !active) {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        } else {
                            null
                        }
                    ) {
                        Text(
                            text = labelText,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) ObsidianInk else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${filteredMedicines.size} в списке",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "+ Сканировать пачку",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isDarkTheme) AmberPrimary else AmberTextLightMode,
                    modifier = Modifier.clickable(onClick = onOpenScanner)
                )
            }
        }

        if (filteredMedicines.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
                ) {
                    Column(
                        modifier = Modifier.padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = if (medicines.isEmpty()) "В аптечке «$activeKit» пока пусто" else "Ничего не нашлось",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (selectedFilter == "Заканчиваются") {
                                "Все лекарства в достаточном количестве"
                            } else {
                                "Нажми «+ Сканировать пачку», чтобы добавить лекарство"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(filteredMedicines, key = { it.id }) { med ->
                MedicineCard(
                    medicine = med,
                    isDarkTheme = isDarkTheme,
                    onDecrement = { onDecrement(med.id) },
                    onClick = { onOpenDetails(med) },
                    onFindInPharmacy = { onFindInPharmacy(med.name) }
                )
            }
        }
    }
}

@Composable
fun MedicineCard(
    medicine: Medicine,
    isDarkTheme: Boolean,
    onDecrement: () -> Unit,
    onClick: () -> Unit,
    onFindInPharmacy: () -> Unit
) {
    val isLowStock = medicine.quantity <= AppConfig.LOW_STOCK_THRESHOLD
    val needsBuy = isLowStock || medicine.expiryStatus != ExpiryStatus.GOOD
    val expiryColor = when (medicine.expiryStatus) {
        ExpiryStatus.GOOD -> MaterialTheme.colorScheme.onSurfaceVariant
        ExpiryStatus.EXPIRING_SOON -> if (isDarkTheme) WarningDark else WarningLight
        ExpiryStatus.EXPIRED -> if (isDarkTheme) ErrorDark else ErrorLight
    }

    val targetStock = (medicine.quantity.coerceIn(0.0, 30.0) / 30.0).toFloat().coerceIn(0.08f, 1f)
    val animatedStock by animateFloatAsState(
        targetValue = targetStock,
        animationSpec = tween(durationMillis = 350, easing = FastOutSlowInEasing),
        label = "stockBarAnim"
    )
    val barColor = when {
        medicine.expiryStatus == ExpiryStatus.EXPIRED -> if (isDarkTheme) ErrorDark else ErrorLight
        isLowStock -> if (isDarkTheme) WarningDark else WarningLight
        else -> AmberPrimary
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    if (medicine.hasPhotoPath) {
                        AsyncImage(
                            model = File(medicine.photoPath!!),
                            contentDescription = medicine.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Medication,
                            contentDescription = null,
                            tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                            modifier = Modifier.size(25.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = medicine.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${medicine.formattedQuantity} ${medicine.unit}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = when {
                                isLowStock -> if (isDarkTheme) ErrorDark else ErrorLight
                                isDarkTheme -> AmberPrimary
                                else -> ObsidianInk
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(3.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = medicine.formattedExpiry,
                            style = MaterialTheme.typography.bodySmall,
                            color = expiryColor,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = medicine.dosageNote.ifBlank { medicine.activeSubstance },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .padding(start = 8.dp)
                                .widthIn(max = 150.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    LinearProgressIndicator(
                        progress = { animatedStock },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(CircleShape),
                        color = barColor,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Surface(
                    onClick = { if (medicine.quantity > 0.0) onDecrement() },
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "−1",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (medicine.quantity > 0.0) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                            }
                        )
                    }
                }
            }

            if (needsBuy) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    Surface(
                        onClick = onFindInPharmacy,
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                Icons.Rounded.LocalPharmacy,
                                contentDescription = null,
                                tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Сравнить цены в аптеках",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isDarkTheme) AmberPrimary else ObsidianInk
                            )
                        }
                    }
                }
            }
        }
    }
}
