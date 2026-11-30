package ru.aptechka.app.ui.sheets

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import ru.aptechka.app.model.Medicine
import ru.aptechka.app.scanner.AnalogSuggestion
import ru.aptechka.app.ui.components.KeyValueRow
import ru.aptechka.app.ui.components.QuickPhotoCaptureDialog
import ru.aptechka.app.ui.components.copyUriToPhotosDir
import ru.aptechka.app.ui.theme.AmberPrimary
import ru.aptechka.app.ui.theme.AmberTextLightMode
import ru.aptechka.app.ui.theme.ObsidianInk
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun MedicineDetailsSheet(
    medicine: Medicine,
    allMedicines: List<Medicine>,
    isPro: Boolean,
    isDarkTheme: Boolean,
    aiAnalogs: List<AnalogSuggestion>,
    isLoadingAnalogs: Boolean,
    analogsError: String?,
    onLoadAnalogs: () -> Unit,
    onOpenPro: () -> Unit,
    onSelectLocalAnalog: (Medicine) -> Unit,
    onFindInPharmacy: (String) -> Unit,
    onMarkOpened: (Int) -> Unit,
    onPhotoUpdated: (String) -> Unit,
    onChangeQty: (Double) -> Unit,
    onOpenCourseSetup: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showCameraDialog by remember { mutableStateOf(false) }
    var selectedOpenDays by remember(medicine.id, medicine.shelfLifeAfterOpenDays) {
        mutableIntStateOf(medicine.shelfLifeAfterOpenDays ?: 30)
    }

    val localAnalogs = remember(medicine, allMedicines) {
        if (medicine.activeSubstance.isBlank()) {
            emptyList()
        } else {
            allMedicines.filter {
                it.id != medicine.id &&
                    it.activeSubstance.equals(medicine.activeSubstance, ignoreCase = true)
            }
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val savedPath = copyUriToPhotosDir(context, uri)
                if (savedPath != null) {
                    onPhotoUpdated(savedPath)
                }
            }
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) showCameraDialog = true
    }

    fun openCameraForPhoto() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) showCameraDialog = true else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }

    if (showCameraDialog) {
        QuickPhotoCaptureDialog(
            onDismiss = { showCameraDialog = false },
            onCaptured = { path ->
                showCameraDialog = false
                onPhotoUpdated(path)
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(195.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {
            if (medicine.hasPhotoPath) {
                Box(modifier = Modifier.fillMaxSize()) {
                    AsyncImage(
                        model = File(medicine.photoPath!!),
                        contentDescription = medicine.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            onClick = { openCameraForPhoto() },
                            shape = RoundedCornerShape(10.dp),
                            color = ObsidianInk.copy(alpha = 0.82f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.PhotoCamera, null, tint = AmberPrimary, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Переснять", style = MaterialTheme.typography.labelMedium, color = Color.White)
                            }
                        }
                        Surface(
                            onClick = { galleryLauncher.launch("image/*") },
                            shape = RoundedCornerShape(10.dp),
                            color = ObsidianInk.copy(alpha = 0.82f)
                        ) {
                            Box(modifier = Modifier.padding(8.dp)) {
                                Icon(Icons.Rounded.PhotoLibrary, null, tint = AmberPrimary, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        Icons.Rounded.Medication,
                        contentDescription = null,
                        tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                        modifier = Modifier.size(34.dp)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Фото упаковки не добавлено",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { openCameraForPhoto() },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AmberPrimary,
                                contentColor = ObsidianInk
                            )
                        ) {
                            Icon(Icons.Rounded.PhotoCamera, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Сфоткать", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = { galleryLauncher.launch("image/*") },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Из галереи")
                        }
                    }
                }
            }
        }

        val exactDateText = medicine.expiryDate.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
        Text(
            text = "Годен до: $exactDateText (${medicine.formattedExpiry})",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = if (isDarkTheme) AmberPrimary else AmberTextLightMode
        )

        Text(
            text = medicine.name,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                KeyValueRow("Аптечка", medicine.kitName, isDarkTheme = isDarkTheme)
                val showSubstance = medicine.activeSubstance.isNotBlank() &&
                    !medicine.name.contains(medicine.activeSubstance, ignoreCase = true)
                if (showSubstance) {
                    KeyValueRow("Действующее вещество", medicine.activeSubstance, isDarkTheme = isDarkTheme)
                }
                KeyValueRow(
                    "Остаток",
                    "${medicine.formattedQuantity} ${medicine.unit}",
                    highlight = true,
                    isDarkTheme = isDarkTheme
                )
                if (medicine.tags.isNotEmpty()) {
                    KeyValueRow("Категории", medicine.tags.joinToString(", "), isDarkTheme = isDarkTheme)
                }
            }
        }

        OutlinedButton(
            onClick = { onFindInPharmacy(medicine.name) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        ) {
            Icon(Icons.Rounded.LocalPharmacy, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Найти и сравнить цены в аптеках")
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = "Как принимать",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (isDarkTheme) AmberPrimary else ObsidianInk
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = medicine.dosageNote.ifBlank { "Заметка по дозировке не указана" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // PRO: Учёт вскрытой упаковки
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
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
                        text = "Срок после вскрытия",
                        style = MaterialTheme.typography.labelLarge,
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

                if (!isPro) {
                    Text(
                        text = "Отмечайте дату открытия капель, сиропов и спреев, чтобы следить за укороченным сроком годности.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    if (medicine.openedEpochDay != null && medicine.shelfLifeAfterOpenDays != null) {
                        val openDateStr = LocalDate.ofEpochDay(medicine.openedEpochDay)
                            .format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
                        Text(
                            text = "Вскрыто $openDateStr • Срок после открытия: ${medicine.shelfLifeAfterOpenDays} дн.",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isDarkTheme) AmberPrimary else AmberTextLightMode,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(14, 30, 90).forEach { daysOpt ->
                            val active = selectedOpenDays == daysOpt
                            Surface(
                                onClick = { selectedOpenDays = daysOpt },
                                shape = RoundedCornerShape(10.dp),
                                color = if (active) AmberPrimary else MaterialTheme.colorScheme.surface
                            ) {
                                Text(
                                    text = "$daysOpt дн.",
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = if (active) ObsidianInk else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = { onMarkOpened(selectedOpenDays) },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Text("Вскрыто сегодня", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        // PRO: Аналоги по составу + CPA-поиск цены каждого аналога
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.CompareArrows,
                            contentDescription = null,
                            tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Аналоги по составу",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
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

                if (!isPro) {
                    Text(
                        text = "Доступно в PRO: показывает аналоги из ваших аптечек и подбирает полные заменители по действующему веществу.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = onOpenPro,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Открыть PRO")
                    }
                } else {
                    if (localAnalogs.isNotEmpty()) {
                        Text(
                            text = "Уже есть у вас дома:",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isDarkTheme) AmberPrimary else AmberTextLightMode
                        )
                        localAnalogs.forEach { localItem ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surface)
                                    .clickable { onSelectLocalAnalog(localItem) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = localItem.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Аптечка «${localItem.kitName}» • ${localItem.formattedExpiry}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = "${localItem.formattedQuantity} ${localItem.unit}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    if (aiAnalogs.isNotEmpty()) {
                        Text(
                            text = "Аптечные аналоги:",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isDarkTheme) AmberPrimary else AmberTextLightMode
                        )
                        aiAnalogs.forEach { analog ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surface)
                                    .clickable { onFindInPharmacy(analog.name) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = analog.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = analog.type,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isDarkTheme) AmberPrimary else AmberTextLightMode,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    if (analog.note.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = analog.note,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    Icons.Rounded.LocalPharmacy,
                                    contentDescription = "Найти в аптеках",
                                    tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    analogsError?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    OutlinedButton(
                        onClick = onLoadAnalogs,
                        enabled = !isLoadingAnalogs,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isLoadingAnalogs) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Подбираем аналоги...")
                        } else {
                            Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (aiAnalogs.isEmpty()) "Подобрать аптечные аналоги" else "Обновить список аналогов")
                        }
                    }
                }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Info,
                    contentDescription = null,
                    tint = if (isDarkTheme) AmberPrimary else AmberTextLightMode,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Самолечение может быть опасным. Информация о приёме и аналогах носит справочный характер — если вы не уверены в выборе препарата, проконсультируйтесь со специалистом.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Изменить остаток", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledTonalIconButton(onClick = { onChangeQty(-1.0) }) {
                    Icon(Icons.Rounded.Remove, contentDescription = "Уменьшить")
                }
                Text(
                    text = "${medicine.formattedQuantity} ${medicine.unit}",
                    modifier = Modifier.padding(horizontal = 14.dp),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                FilledTonalIconButton(onClick = { onChangeQty(1.0) }) {
                    Icon(Icons.Rounded.Add, contentDescription = "Увеличить")
                }
            }
        }

        Button(
            onClick = onOpenCourseSetup,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = AmberPrimary,
                contentColor = ObsidianInk
            )
        ) {
            Icon(Icons.Rounded.Schedule, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Назначить курс приёма", fontWeight = FontWeight.Bold)
        }

        TextButton(
            onClick = onDelete,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        ) {
            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            Spacer(modifier = Modifier.width(6.dp))
            Text("Удалить из аптечки", color = MaterialTheme.colorScheme.error)
        }
    }
}
