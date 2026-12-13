package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocalFlorist
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.api.BackendHealthStatus
import com.example.data.api.ExternalBotanicalPortal
import com.example.data.api.ScanServiceStatus
import com.example.data.model.MedicinalPlant
import com.example.data.model.PlantOrgan
import com.example.data.model.PlantScanResult
import com.example.data.model.ScannerFallbackMode
import com.example.ui.theme.AccentLime
import com.example.ui.theme.BotanicalDisplayFontFamily
import com.example.ui.theme.BotanicalGreen
import com.example.ui.theme.DeepTealDark
import com.example.ui.theme.GreenAiTheme
import com.example.ui.theme.PrimaryDeepTeal
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SafetyAlertBg
import com.example.ui.theme.SafetyAlertBorder
import com.example.ui.theme.SafetyAlertText

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlantScannerScreen(
    scannedPhotos: List<Pair<Bitmap, PlantOrgan>>,
    selectedOrgan: PlantOrgan,
    scannerStatus: ScanServiceStatus,
    externalPortals: List<ExternalBotanicalPortal>,
    proxyBaseUrl: String = "",
    hasCustomProxyUrl: Boolean = false,
    proxyUrlError: String? = null,
    fallbackMode: ScannerFallbackMode = ScannerFallbackMode.RESEARCHER_CONTROLLED,
    backendHealth: BackendHealthStatus = BackendHealthStatus(),
    bookmarkedScanIds: Set<String> = emptySet(),
    onSelectOrgan: (PlantOrgan) -> Unit,
    onAddPhoto: (Bitmap, PlantOrgan) -> Unit,
    onRemovePhoto: (Int) -> Unit,
    onUpdatePhotoOrgan: (Int, PlantOrgan) -> Unit,
    onClearScanner: () -> Unit,
    onSubmitIdentification: () -> Unit,
    onTryGeminiFallback: () -> Unit = {},
    onContinueWithoutFurtherId: () -> Unit = {},
    onInspectPartialPlantNet: (PlantScanResult) -> Unit = {},
    onSetFallbackMode: (ScannerFallbackMode) -> Unit = {},
    onUpdateProxyUrl: (String) -> Boolean = { true },
    onResetProxyUrl: () -> Unit = {},
    onClearProxyError: () -> Unit = {},
    onTestBackendConnection: (String?) -> Unit = {},
    onBookmarkScanResult: (PlantScanResult) -> Unit = {},
    onCrossCheckName: (String) -> Unit,
    onSelectCuratedPlant: (MedicinalPlant) -> Unit,
    onAskAboutPlant: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val colors = GreenAiTheme.colors
    var manualLookupQuery by remember { mutableStateOf("") }
    var showBackendDialog by remember { mutableStateOf(false) }

    // Modern Zero-Permission Android Photo Picker
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        uri?.let {
            try {
                context.contentResolver.openInputStream(it)?.use { stream ->
                    val bitmap = BitmapFactory.decodeStream(stream)
                    if (bitmap != null) {
                        onAddPhoto(bitmap, selectedOrgan)
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    // Direct Camera Preview Capture
    val cameraPreviewLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview()
    ) { bitmap: Bitmap? ->
        bitmap?.let {
            onAddPhoto(it, selectedOrgan)
        }
    }

    if (showBackendDialog) {
        BackendProxySettingsDialog(
            currentUrl = proxyBaseUrl,
            hasCustomOverride = hasCustomProxyUrl,
            validationError = proxyUrlError,
            backendHealth = backendHealth,
            onSaveUrl = { raw ->
                if (onUpdateProxyUrl(raw)) {
                    showBackendDialog = false
                }
            },
            onResetDefault = {
                onResetProxyUrl()
            },
            onTestConnection = { raw ->
                onTestBackendConnection(raw)
            },
            onDismiss = {
                onClearProxyError()
                showBackendDialog = false
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.screenBackground)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 20.dp)
            .testTag("plant_scanner_screen"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.widthIn(max = 720.dp),
            horizontalAlignment = Alignment.Start
        ) {
            // Header Section
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (colors.isDark) colors.surfaceElevated else PrimaryDeepTeal)
                        .border(0.6.dp, AccentLime.copy(alpha = 0.35f), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.green_ai_logo),
                        contentDescription = "Official Green AI Logo",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(34.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = "OPTICAL BOTANICAL SCANNER",
                        fontFamily = BotanicalDisplayFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        letterSpacing = 1.sp,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "Pl@ntNet Primary • Optional Gemini Vision • Kew POWO Verification",
                        fontSize = 11.sp,
                        color = colors.textSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Guidance & Scientific Framing Banner
            Surface(
                color = colors.surfaceCard,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, colors.borderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "BOTANICAL IDENTIFICATION WORKFLOW",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        color = if (colors.isDark) colors.brandAccent else colors.brandPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Upload up to 5 tagged specimen photographs. Green AI queries Pl@ntNet first through our secure server proxy. If Pl@ntNet lacks sufficient detail, you can invoke Gemini Vision as an optional secondary aid—always attributed transparently and cross-checked with Kew POWO & GBIF.",
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = colors.textSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Service Connection & Fallback Mode Controls
            Surface(
                color = colors.surfaceCard,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, colors.borderSubtle),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("scanner_service_config_card")
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudQueue,
                                contentDescription = null,
                                tint = if (proxyBaseUrl.isNotBlank()) BotanicalGreen else colors.warningBannerBorder,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = if (proxyBaseUrl.isNotBlank()) "Proxy Endpoint Configured" else "Proxy Endpoint Needed",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = if (proxyBaseUrl.isNotBlank()) proxyBaseUrl else "Tap Backend URL to connect your proxy",
                                    fontSize = 11.sp,
                                    color = colors.textSecondary,
                                    maxLines = 1
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        OutlinedButton(
                            onClick = { showBackendDialog = true },
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, if (colors.isDark) colors.brandAccent else colors.brandPrimary),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("configure_backend_button")
                        ) {
                            Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Backend URL", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    HorizontalDivider(color = colors.borderSubtle)
                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "GEMINI VISION SECONDARY FALLBACK MODE",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.7.sp,
                        color = if (colors.isDark) colors.brandAccent else colors.brandPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val isControlled = fallbackMode == ScannerFallbackMode.RESEARCHER_CONTROLLED
                        FilterChip(
                            selected = isControlled,
                            onClick = { onSetFallbackMode(ScannerFallbackMode.RESEARCHER_CONTROLLED) },
                            label = {
                                Text(
                                    "Ask Me (Default)",
                                    fontSize = 12.sp,
                                    fontWeight = if (isControlled) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                                selectedLabelColor = if (colors.isDark) DeepTealDark else AccentLime,
                                containerColor = colors.surfaceElevated,
                                labelColor = colors.textPrimary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("mode_researcher_controlled")
                        )

                        FilterChip(
                            selected = !isControlled,
                            onClick = { onSetFallbackMode(ScannerFallbackMode.AUTOMATIC_FALLBACK) },
                            label = {
                                Text(
                                    "Auto Fallback",
                                    fontSize = 12.sp,
                                    fontWeight = if (!isControlled) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                                selectedLabelColor = if (colors.isDark) DeepTealDark else AccentLime,
                                containerColor = colors.surfaceElevated,
                                labelColor = colors.textPrimary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("mode_automatic_fallback")
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = fallbackMode.subtitle,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = colors.textSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Organ Selector Bar
            Text(
                text = "1. SELECT PLANT ORGAN BEING PHOTOGRAPHED",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                color = colors.textPrimary
            )
            Spacer(modifier = Modifier.height(8.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                PlantOrgan.entries.forEach { organ ->
                    val isSelected = organ == selectedOrgan
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSelectOrgan(organ) },
                        label = {
                            Text(
                                text = organ.label,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                            selectedLabelColor = if (colors.isDark) DeepTealDark else AccentLime,
                            containerColor = colors.surfaceCard,
                            labelColor = colors.textPrimary
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = isSelected,
                            borderColor = if (isSelected) (if (colors.isDark) colors.brandAccent else colors.brandPrimary) else colors.borderSubtle
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Action Buttons: Capture Photo & Pick Image
            Text(
                text = "2. ADD SPECIMEN PHOTOGRAPHS (${scannedPhotos.size}/5)",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                color = if (colors.isDark) colors.brandAccent else colors.brandPrimary
            )
            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { cameraPreviewLauncher.launch(null) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                        contentColor = if (colors.isDark) DeepTealDark else PureWhite
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("scanner_camera_button")
                ) {
                    Icon(
                        Icons.Default.AddAPhoto,
                        contentDescription = "Camera",
                        tint = if (colors.isDark) DeepTealDark else AccentLime,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Take Photo", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }

                OutlinedButton(
                    onClick = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary
                    ),
                    border = BorderStroke(
                        1.dp,
                        if (colors.isDark) colors.brandAccent else colors.brandPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("scanner_upload_button")
                ) {
                    Icon(
                        Icons.Default.PhotoLibrary,
                        contentDescription = "Upload",
                        tint = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Upload Image", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            // Preview thumbnails list
            if (scannedPhotos.isNotEmpty()) {
                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "SPECIMEN IMAGES READY FOR ANALYSIS",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                    color = if (colors.isDark) colors.brandAccent else colors.brandPrimary
                )
                Spacer(modifier = Modifier.height(8.dp))

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    scannedPhotos.forEachIndexed { index, (bitmap, organ) ->
                        Surface(
                            color = colors.surfaceCard,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Image(
                                        bitmap = bitmap.asImageBitmap(),
                                        contentDescription = "Specimen photo ${index + 1}",
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clip(RoundedCornerShape(6.dp)),
                                        contentScale = ContentScale.Crop
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column {
                                        Text(
                                            text = "Photograph #${index + 1}",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = colors.textPrimary
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Surface(
                                            color = if (colors.isDark) colors.surfaceElevated else PrimaryDeepTeal.copy(alpha = 0.08f),
                                            shape = RoundedCornerShape(4.dp)
                                        ) {
                                            Text(
                                                text = "Organ: ${organ.label}",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }

                                IconButton(
                                    onClick = { onRemovePhoto(index) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("remove_photo_$index")
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Remove photo", tint = SafetyAlertBorder)
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onSubmitIdentification,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentLime, contentColor = DeepTealDark),
                        shape = RoundedCornerShape(8.dp),
                        enabled = scannerStatus !is ScanServiceStatus.Analyzing,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("submit_identification_button")
                    ) {
                        Icon(Icons.Default.Search, contentDescription = null, tint = DeepTealDark)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Identify with Pl@ntNet",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }

                    OutlinedButton(
                        onClick = onClearScanner,
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary
                        ),
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        modifier = Modifier.height(50.dp)
                    ) {
                        Text("Reset", fontSize = 13.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Scanner Status / Progress
            when (scannerStatus) {
                is ScanServiceStatus.Idle -> {
                    ManualTaxonomicLookupCard(
                        query = manualLookupQuery,
                        onQueryChange = { manualLookupQuery = it },
                        onVerify = { onCrossCheckName(manualLookupQuery) }
                    )
                }

                is ScanServiceStatus.Analyzing -> {
                    Surface(
                        color = colors.surfaceCard,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(
                                color = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = "Botanical Identification Pipeline Active",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = colors.textPrimary
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = scannerStatus.stepMessage,
                                fontSize = 12.sp,
                                color = colors.textSecondary,
                                fontStyle = FontStyle.Italic
                            )
                        }
                    }
                }

                is ScanServiceStatus.AwaitingFallbackDecision -> {
                    AwaitingFallbackDecisionCard(
                        status = scannerStatus,
                        onTryGeminiVision = onTryGeminiFallback,
                        onContinueWithoutFurtherId = onContinueWithoutFurtherId,
                        onRetryPlantNet = onSubmitIdentification
                    )
                }

                is ScanServiceStatus.Success -> {
                    PlantScanResultView(
                        result = scannerStatus.result,
                        scannedPhotos = scannedPhotos,
                        isBookmarked = bookmarkedScanIds.contains(scannerStatus.result.id),
                        onBookmarkScanResult = { onBookmarkScanResult(scannerStatus.result) },
                        onSelectCuratedPlant = onSelectCuratedPlant,
                        onAskAboutPlant = onAskAboutPlant,
                        onReset = onClearScanner
                    )
                }

                is ScanServiceStatus.MissingConfiguration -> {
                    Surface(
                        color = colors.surfaceCard,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.Info,
                                    contentDescription = null,
                                    tint = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Backend Proxy Configuration Required",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = colors.textPrimary
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = scannerStatus.message,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                color = colors.textSecondary
                            )

                            Spacer(modifier = Modifier.height(14.dp))
                            Button(
                                onClick = { showBackendDialog = true },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AccentLime,
                                    contentColor = DeepTealDark
                                ),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                            ) {
                                Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Configure Backend URL", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }

                            Spacer(modifier = Modifier.height(16.dp))
                            ManualTaxonomicLookupCard(
                                query = manualLookupQuery,
                                onQueryChange = { manualLookupQuery = it },
                                onVerify = { onCrossCheckName(manualLookupQuery) }
                            )
                        }
                    }
                }

                is ScanServiceStatus.Error -> {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Surface(
                            color = SafetyAlertBg,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, SafetyAlertBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Warning, contentDescription = null, tint = SafetyAlertBorder, modifier = Modifier.size(20.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Botanical Identification Notice",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = SafetyAlertText
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = scannerStatus.message,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    color = SafetyAlertText
                                )
                                scannerStatus.suggestion?.let { tip ->
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = tip,
                                        fontSize = 11.sp,
                                        lineHeight = 16.sp,
                                        color = SafetyAlertText.copy(alpha = 0.9f)
                                    )
                                }

                                Spacer(modifier = Modifier.height(12.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (scannerStatus.canRetry) {
                                        Button(
                                            onClick = onSubmitIdentification,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                                                contentColor = if (colors.isDark) DeepTealDark else PureWhite
                                            ),
                                            shape = RoundedCornerShape(6.dp),
                                            modifier = Modifier.height(48.dp)
                                        ) {
                                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Retry Identification", fontSize = 12.sp)
                                        }
                                    }
                                    scannerStatus.partialPlantNetResult?.let { partial ->
                                        OutlinedButton(
                                            onClick = { onInspectPartialPlantNet(partial) },
                                            shape = RoundedCornerShape(6.dp),
                                            modifier = Modifier.height(48.dp)
                                        ) {
                                            Text("Inspect Partial Pl@ntNet Result", fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }

                        ManualTaxonomicLookupCard(
                            query = manualLookupQuery,
                            onQueryChange = { manualLookupQuery = it },
                            onVerify = { onCrossCheckName(manualLookupQuery) }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Authoritative External References List
            Text(
                text = "ESTABLISHED BOTANICAL REFERENCE SOURCES",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                color = if (colors.isDark) colors.brandAccent else colors.brandPrimary
            )
            Spacer(modifier = Modifier.height(8.dp))

            externalPortals.forEach { portal ->
                ExternalPortalCard(portal = portal)
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun ManualTaxonomicLookupCard(
    query: String,
    onQueryChange: (String) -> Unit,
    onVerify: () -> Unit
) {
    val colors = GreenAiTheme.colors
    Surface(
        color = colors.surfaceCard,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.LocalFlorist, contentDescription = null, tint = BotanicalGreen, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Taxonomic Cross-Reference Lookup",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Validate a candidate scientific name directly against Kew Gardens Plants of the World Online (POWO) and the GBIF Backbone Taxonomy without uploading an image.",
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = colors.textSecondary
            )
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = { Text("e.g. Vernonia amygdalina or Artemisia afra", fontSize = 12.sp, color = colors.textMuted) },
                    singleLine = true,
                    shape = RoundedCornerShape(8.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = colors.textPrimary,
                        unfocusedTextColor = colors.textPrimary,
                        focusedBorderColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                        unfocusedBorderColor = colors.borderSubtle,
                        focusedContainerColor = colors.surfaceElevated,
                        unfocusedContainerColor = colors.surfaceElevated,
                        cursorColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("manual_taxon_input")
                )

                Button(
                    onClick = onVerify,
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                        contentColor = if (colors.isDark) DeepTealDark else PureWhite
                    ),
                    enabled = query.isNotBlank(),
                    modifier = Modifier
                        .height(52.dp)
                        .testTag("manual_taxon_check_button")
                ) {
                    Text("Verify Taxon", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun BackendProxySettingsDialog(
    currentUrl: String,
    hasCustomOverride: Boolean,
    validationError: String?,
    backendHealth: BackendHealthStatus,
    onSaveUrl: (String) -> Unit,
    onResetDefault: () -> Unit,
    onTestConnection: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GreenAiTheme.colors
    var urlInput by remember(currentUrl) { mutableStateOf(currentUrl) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceCard,
        title = {
            Text(
                text = "Botanical Proxy Connection",
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                color = colors.textPrimary
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Enter the public HTTPS URL of your deployed Green AI Node.js proxy (e.g. Cloud Run or Render). API keys stay strictly on that server and are never stored in this app.",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = colors.textSecondary
                )

                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("Backend Proxy URL", fontSize = 12.sp) },
                    placeholder = { Text("https://green-ai-plantnet-proxy.onrender.com", fontSize = 12.sp) },
                    singleLine = true,
                    isError = validationError != null,
                    supportingText = validationError?.let { err ->
                        { Text(err, fontSize = 11.sp, color = SafetyAlertBorder) }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("backend_url_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onTestConnection(urlInput) },
                        enabled = !backendHealth.isChecking && urlInput.isNotBlank(),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("test_backend_connection_button")
                    ) {
                        if (backendHealth.isChecking) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text("Test Health", fontSize = 12.sp)
                        }
                    }

                    if (hasCustomOverride) {
                        TextButton(
                            onClick = {
                                onResetDefault()
                                urlInput = ""
                            },
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("Reset", fontSize = 12.sp)
                        }
                    }
                }

                if (backendHealth.statusMessage.isNotBlank()) {
                    Surface(
                        color = if (backendHealth.isReachable) BotanicalGreen.copy(alpha = 0.14f) else colors.surfaceElevated,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(
                            1.dp,
                            if (backendHealth.isReachable) BotanicalGreen else colors.borderSubtle
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (backendHealth.isReachable) Icons.Default.CheckCircle else Icons.Default.Info,
                                contentDescription = null,
                                tint = if (backendHealth.isReachable) BotanicalGreen else colors.textSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = backendHealth.statusMessage,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = colors.textPrimary
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSaveUrl(urlInput) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                    contentColor = if (colors.isDark) DeepTealDark else PureWhite
                ),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("save_backend_url_button")
            ) {
                Text("Save URL", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
                Text("Cancel")
            }
        }
    )
}
