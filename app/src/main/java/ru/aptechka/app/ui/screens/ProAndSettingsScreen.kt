package ru.aptechka.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ru.aptechka.app.billing.BillingProduct
import ru.aptechka.app.billing.SubscriptionTier
import ru.aptechka.app.config.AppConfig
import ru.aptechka.app.monetization.PharmacyAffiliateHelper
import ru.aptechka.app.ui.components.ThemeOptionPill
import ru.aptechka.app.ui.theme.AmberPrimary
import ru.aptechka.app.ui.theme.AmberTextLightMode
import ru.aptechka.app.ui.theme.ObsidianInk
import ru.aptechka.app.viewmodel.FamilyUiState

@Composable
fun ProAndSettingsScreen(
    tier: SubscriptionTier,
    catalog: List<BillingProduct>,
    canUseDebugOverride: Boolean,
    isDarkTheme: Boolean,
    kits: List<String>,
    activeKit: String,
    shoppingCount: Int,
    freeScansLeft: Int,
    expiryNotificationsEnabled: Boolean,
    intakeAlarmsEnabled: Boolean,
    themeMode: String,
    familyState: FamilyUiState,
    onOpenShoppingList: () -> Unit,
    onSelectKitAndOpen: (String) -> Unit,
    onAddKitClick: () -> Unit,
    onDeleteKit: (String) -> Unit,
    onToggleExpiryNotifications: (Boolean) -> Unit,
    onToggleIntakeAlarms: (Boolean) -> Unit,
    onThemeModeChange: (String) -> Unit,
    onDebugSwitchTier: (SubscriptionTier) -> Unit,
    onCreateFamilyGroup: () -> Unit,
    onJoinFamilyGroup: (String) -> Unit,
    onSyncFamilyNow: () -> Unit,
    onLeaveFamilyGroup: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var selectedProduct by remember { mutableStateOf<BillingProduct?>(null) }
    var joinCodeInput by remember { mutableStateOf("") }

    val isFamilyPlus = tier == SubscriptionTier.FAMILY_PLUS

    selectedProduct?.let { product ->
        AlertDialog(
            onDismissRequest = { selectedProduct = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(24.dp),
            title = { Text(product.title, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${product.priceLabel} — ${product.subtitle}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "Оплата через RuStore Pay (SKU: ${product.sku}) активируется после привязки ключа приложения в консоли RuStore и верифицируется на сервере.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                if (canUseDebugOverride) {
                    Button(
                        onClick = {
                            onDebugSwitchTier(product.tier)
                            selectedProduct = null
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AmberPrimary,
                            contentColor = ObsidianInk
                        )
                    ) {
                        Text("Активировать (Debug)", fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { selectedProduct = null }) {
                    Text("Закрыть", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = "Профиль и тарифы",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = AmberPrimary
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val headerText = when (tier) {
                        SubscriptionTier.FAMILY_PLUS -> "Семейный Plus активен ✓"
                        SubscriptionTier.PRO_LIFETIME -> "Аптечка PRO активна ✓"
                        SubscriptionTier.FREE -> "Расширь возможности аптечки"
                    }
                    Text(
                        text = headerText,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = ObsidianInk
                    )

                    if (!isFamilyPlus) {
                        Text(
                            text = "Бесплатных ИИ-сканов осталось: $freeScansLeft из ${AppConfig.FREE_AI_SCANS_LIMIT}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = ObsidianInk
                        )
                    }

                    catalog.forEach { product ->
                        val isCurrent = (product.tier == SubscriptionTier.PRO_LIFETIME && tier == SubscriptionTier.PRO_LIFETIME) ||
                            (product.tier == SubscriptionTier.FAMILY_PLUS && tier == SubscriptionTier.FAMILY_PLUS)
                        Surface(
                            onClick = { selectedProduct = product },
                            shape = RoundedCornerShape(14.dp),
                            color = ObsidianInk.copy(alpha = if (isCurrent) 0.96f else 0.88f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = product.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = AmberPrimary
                                    )
                                    Text(
                                        text = product.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White.copy(alpha = 0.82f)
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = if (isCurrent) "Активен" else product.priceLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = AmberPrimary
                                )
                            }
                        }
                    }

                    if (canUseDebugOverride && tier != SubscriptionTier.FREE) {
                        TextButton(
                            onClick = { onDebugSwitchTier(SubscriptionTier.FREE) },
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text("Сбросить в Free (Debug)", color = ObsidianInk, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // Семейная облачная аптечка (Supabase Sync)
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.Groups,
                                contentDescription = null,
                                tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Семейная аптечка",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Surface(shape = RoundedCornerShape(8.dp), color = AmberPrimary) {
                            Text(
                                text = "PLUS",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = ObsidianInk
                            )
                        }
                    }

                    if (!isFamilyPlus) {
                        Text(
                            text = "Синхронизируй аптечку между членами семьи и контролируй запасы у близких в Семейном Plus.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else if (familyState.isLinked) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Код приглашения семьи", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    text = familyState.inviteCode,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (isDarkTheme) AmberPrimary else AmberTextLightMode
                                )
                            }
                            IconButton(
                                onClick = { clipboard.setText(AnnotatedString(familyState.inviteCode)) }
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Скопировать код")
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onSyncFamilyNow,
                                enabled = !familyState.isBusy,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AmberPrimary,
                                    contentColor = ObsidianInk
                                )
                            ) {
                                if (familyState.isBusy) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = ObsidianInk)
                                } else {
                                    Text("Синхронизировать", fontWeight = FontWeight.Bold)
                                }
                            }
                            OutlinedButton(
                                onClick = onLeaveFamilyGroup,
                                enabled = !familyState.isBusy,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Выйти")
                            }
                        }
                    } else {
                        Button(
                            onClick = onCreateFamilyGroup,
                            enabled = !familyState.isBusy,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AmberPrimary,
                                contentColor = ObsidianInk
                            )
                        ) {
                            Text("Создать семейную группу", fontWeight = FontWeight.Bold)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = joinCodeInput,
                                onValueChange = { joinCodeInput = it.uppercase().take(8) },
                                modifier = Modifier.weight(1f),
                                placeholder = { Text("Код приглашения") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp)
                            )
                            OutlinedButton(
                                onClick = { onJoinFamilyGroup(joinCodeInput) },
                                enabled = !familyState.isBusy && joinCodeInput.trim().length >= 4,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Войти")
                            }
                        }
                    }

                    familyState.statusMessage?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isDarkTheme) AmberPrimary else AmberTextLightMode
                        )
                    }
                }
            }
        }

        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .clickable(onClick = onOpenShoppingList),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.ShoppingCart,
                            contentDescription = null,
                            tint = if (isDarkTheme) AmberPrimary else ObsidianInk
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Список покупок и дозаказ", fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "Позиций к пополнению: $shoppingCount • Сравнение цен в аптеках",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(
                        Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Мои аптечки (${kits.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Surface(
                            onClick = onAddKitClick,
                            shape = RoundedCornerShape(10.dp),
                            color = AmberPrimary,
                            modifier = Modifier.height(32.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Rounded.Add, null, tint = ObsidianInk, modifier = Modifier.size(16.dp))
                                Text(
                                    text = "Добавить",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = ObsidianInk
                                )
                            }
                        }
                    }

                    kits.forEach { kit ->
                        val isCurrent = kit.equals(activeKit, ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (isCurrent) {
                                        AmberPrimary.copy(alpha = if (isDarkTheme) 0.16f else 0.28f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                    }
                                )
                                .clickable { onSelectKitAndOpen(kit) }
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Inventory2,
                                contentDescription = null,
                                tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = kit,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (isCurrent) {
                                Text(
                                    text = "Активна",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isDarkTheme) AmberPrimary else AmberTextLightMode
                                )
                            }
                            if (kit != "Дом") {
                                Spacer(modifier = Modifier.width(6.dp))
                                IconButton(
                                    onClick = { onDeleteKit(kit) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = "Удалить аптечку",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Оформление", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ThemeOptionPill(
                            label = "Тёмная",
                            icon = Icons.Rounded.DarkMode,
                            selected = themeMode == "dark",
                            onClick = { onThemeModeChange("dark") },
                            modifier = Modifier.weight(1f)
                        )
                        ThemeOptionPill(
                            label = "Светлая",
                            icon = Icons.Rounded.LightMode,
                            selected = themeMode == "light",
                            onClick = { onThemeModeChange("light") },
                            modifier = Modifier.weight(1f)
                        )
                        ThemeOptionPill(
                            label = "Система",
                            icon = Icons.Rounded.SettingsBrightness,
                            selected = themeMode == "system",
                            onClick = { onThemeModeChange("system") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.Alarm,
                                contentDescription = null,
                                tint = if (isDarkTheme) AmberPrimary else ObsidianInk
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Будильники приёма лекарств", fontWeight = FontWeight.SemiBold)
                            Text(
                                "Точные уведомления по часам с кнопкой «Выпил»",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = intakeAlarmsEnabled,
                            onCheckedChange = onToggleIntakeAlarms
                        )
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.NotificationsActive,
                                contentDescription = null,
                                tint = if (isDarkTheme) AmberPrimary else ObsidianInk
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Контроль сроков годности", fontWeight = FontWeight.SemiBold)
                            Text(
                                "Фоновая проверка раз в сутки за 30 дней до срока",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = expiryNotificationsEnabled,
                            onCheckedChange = onToggleExpiryNotifications
                        )
                    }
                }
            }
        }

        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .clickable { PharmacyAffiliateHelper.openDonateCoffee(context) },
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.Favorite,
                            contentDescription = null,
                            tint = if (isDarkTheme) AmberPrimary else ObsidianInk
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Угостить автора кофе", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Добровольный донат на развитие приложения",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(
                        Icons.Rounded.OpenInNew,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        item {
            Text(
                text = "Приложение предназначено для домашнего учёта лекарств и напоминаний. Самолечение опасно — перед приёмом или заменой препаратов проконсультируйтесь со специалистом.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
            )
        }
    }
}
