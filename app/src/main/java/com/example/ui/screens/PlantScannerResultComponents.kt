package com.example.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocalFlorist
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.api.ExternalBotanicalPortal
import com.example.data.api.ScanServiceStatus
import com.example.data.model.AlternativeSpeciesCandidate
import com.example.data.model.GeminiVisionCandidateAssessment
import com.example.data.model.IdentificationLabel
import com.example.data.model.IdentificationSourceAttribution
import com.example.data.model.MedicinalPlant
import com.example.data.model.PlantNetCandidateAssessment
import com.example.data.model.PlantOrgan
import com.example.data.model.PlantScanResult
import com.example.ui.theme.AccentLime
import com.example.ui.theme.BotanicalGreen
import com.example.ui.theme.DeepTealDark
import com.example.ui.theme.GreenAiTheme
import com.example.ui.theme.PrimaryDeepTeal
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SafetyAlertBg
import com.example.ui.theme.SafetyAlertBorder
import com.example.ui.theme.SafetyAlertText
import java.io.File

@Composable
fun AwaitingFallbackDecisionCard(
    status: ScanServiceStatus.AwaitingFallbackDecision,
    onTryGeminiVision: () -> Unit,
    onContinueWithoutFurtherId: () -> Unit,
    onRetryPlantNet: () -> Unit
) {
    val colors = GreenAiTheme.colors

    Surface(
        color = colors.surfaceCard,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.5.dp, colors.warningBannerBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("awaiting_fallback_decision_card")
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                    contentDescription = null,
                    tint = colors.warningBannerBorder,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = status.reasonTitle,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = colors.textPrimary
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = status.reasonMessage,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = colors.textSecondary
            )

            status.partialPlantNetAssessment?.let { partial ->
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    color = colors.surfaceElevated,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, colors.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "PARTIAL PL@NTNET OUTPUT (LOW CONFIDENCE / INCONCLUSIVE)",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.6.sp,
                            color = colors.textMuted
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = partial.scientificName,
                                fontStyle = FontStyle.Italic,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = colors.textPrimary
                            )
                            partial.confidenceScore?.let { score ->
                                Text(
                                    text = "${(score * 100).toInt()}% similarity",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.warningBannerBorder
                                )
                            }
                        }
                        if (partial.family.isNotBlank()) {
                            Text(
                                text = "Family: ${partial.family}",
                                fontSize = 11.sp,
                                color = colors.textSecondary
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "Choose how you want to proceed:",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Gemini Vision provides an AI-generated morphological candidate analysis without replacing Pl@ntNet scores. Both results are displayed separately if you choose to run it.",
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = colors.textSecondary
            )

            Spacer(modifier = Modifier.height(14.dp))

            Button(
                onClick = onTryGeminiVision,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AccentLime,
                    contentColor = DeepTealDark
                ),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("try_gemini_vision_button")
            ) {
                Icon(Icons.Default.Psychology, contentDescription = null, tint = DeepTealDark, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Try Gemini Vision", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedButton(
                onClick = onContinueWithoutFurtherId,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, colors.borderStrong),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textPrimary),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("continue_without_id_button")
            ) {
                Text(
                    text = if (status.partialPlantNetAssessment != null) {
                        "Continue Without Further Identification (Keep Pl@ntNet Result)"
                    } else {
                        "Continue Without Further Identification"
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (status.canRetryPlantNet) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onRetryPlantNet,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, colors.borderSubtle),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textSecondary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Retry Pl@ntNet Submission", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
fun PlantScanResultView(
    result: PlantScanResult,
    scannedPhotos: List<Pair<Bitmap, PlantOrgan>>,
    isBookmarked: Boolean,
    onBookmarkScanResult: () -> Unit,
    onSelectCuratedPlant: (MedicinalPlant) -> Unit,
    onAskAboutPlant: (String) -> Unit,
    onReset: () -> Unit
) {
    val context = LocalContext.current
    val colors = GreenAiTheme.colors

    val displayBitmaps = remember(result.id, result.preservedSpecimenPaths, scannedPhotos) {
        if (scannedPhotos.isNotEmpty()) {
            scannedPhotos.map { it.first }
        } else {
            result.preservedSpecimenPaths.mapNotNull { path ->
                try {
                    val file = File(path)
                    if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("scan_result_view"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Explicit Source Attribution Header Banner
        Surface(
            color = if (colors.isDark) colors.surfaceElevated else PrimaryDeepTeal,
            shape = RoundedCornerShape(10.dp),
            border = if (colors.isDark) BorderStroke(1.dp, colors.brandAccent.copy(alpha = 0.45f)) else null,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("source_attribution_banner")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = when (result.sourceAttribution) {
                        IdentificationSourceAttribution.PLANTNET_ONLY -> Icons.Default.VerifiedUser
                        IdentificationSourceAttribution.GEMINI_VISION_ONLY -> Icons.Default.Psychology
                        IdentificationSourceAttribution.PLANTNET_SUPPLEMENTED_BY_GEMINI -> Icons.Default.AutoAwesome
                        IdentificationSourceAttribution.MANUAL_TAXONOMY_CHECK -> Icons.Default.LocalFlorist
                    },
                    contentDescription = null,
                    tint = AccentLime,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "IDENTIFICATION SOURCE ATTRIBUTION",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.7.sp,
                        color = PureWhite.copy(alpha = 0.78f)
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = result.sourceAttributionLabel,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = AccentLime,
                        modifier = Modifier.testTag("source_attribution_text")
                    )
                }
            }
        }

        // Mandatory Automatic Fallback Notification Banner
        result.automaticFallbackNotice?.let { notice ->
            Surface(
                color = colors.warningBannerBg,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, colors.warningBannerBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("automatic_fallback_notice")
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = colors.warningBannerBorder,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "AUTOMATIC FALLBACK TO GEMINI VISION USED",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.warningBannerText
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = notice,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = colors.warningBannerText
                        )
                    }
                }
            }
        }

        // Preserved Specimen Image Strip
        if (displayBitmaps.isNotEmpty()) {
            Surface(
                color = colors.surfaceCard,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, colors.borderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "PRESERVED SPECIMEN PHOTOGRAPHS",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.7.sp,
                        color = colors.textMuted
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(displayBitmaps) { bmp ->
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Submitted specimen photograph",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
                            )
                        }
                    }
                }
            }
        }

        // Disagreement Alert (when both Pl@ntNet and Gemini Vision returned differing species)
        result.disagreement?.takeIf { it.hasDisagreement }?.let { disagreement ->
            Surface(
                color = SafetyAlertBg,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.5.dp, SafetyAlertBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("provider_disagreement_banner")
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = SafetyAlertBorder, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "PROVIDER IDENTIFICATION DISAGREEMENT",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = SafetyAlertText
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = disagreement.explanation,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = SafetyAlertText
                    )
                }
            }
        }

        // Separated Output Mode vs Single Provider Primary Card
        val hasDualProviders = result.plantNetAssessment != null && result.geminiVisionAssessment != null

        if (hasDualProviders) {
            PlantedAssessmentCard(
                assessment = result.plantNetAssessment!!,
                onResearchSpecies = { species ->
                    onAskAboutPlant("Summarize documented botanical literature and safety precautions for candidate species $species.")
                }
            )
            GeminiVisionAssessmentCard(
                assessment = result.geminiVisionAssessment!!,
                onResearchSpecies = { species ->
                    onAskAboutPlant("Summarize documented botanical literature and safety precautions for AI candidate species $species.")
                }
            )
        } else if (result.geminiVisionAssessment != null && result.plantNetAssessment == null) {
            GeminiVisionAssessmentCard(
                assessment = result.geminiVisionAssessment,
                onResearchSpecies = { species ->
                    onAskAboutPlant("Summarize documented botanical literature and safety precautions for AI candidate species $species.")
                }
            )
        } else {
            // Single-source Pl@ntNet or Manual Cross-Reference primary card
            PrimarySingleProviderCard(
                result = result,
                onResearchSpecies = { species ->
                    onAskAboutPlant("What documented ethnobotanical studies, phytochemistry, and safety warnings exist for $species?")
                }
            )
        }

        // Save Scan Record + Research Action Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onBookmarkScanResult,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(
                    1.dp,
                    if (isBookmarked) BotanicalGreen else (if (colors.isDark) colors.brandAccent else colors.brandPrimary)
                ),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = if (isBookmarked) BotanicalGreen else (if (colors.isDark) colors.brandAccent else colors.brandPrimary)
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("save_scan_bookmark_button")
            ) {
                Icon(
                    imageVector = if (isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isBookmarked) "Record Saved" else "Save Research Record",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (result.primaryScientificName.isNotBlank() &&
                !result.primaryScientificName.contains("Unknown", ignoreCase = true)
            ) {
                Button(
                    onClick = {
                        onAskAboutPlant("Review peer-reviewed botanical literature, phytochemical profile, and documented toxicity warnings for ${result.primaryScientificName}.")
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                        contentColor = if (colors.isDark) DeepTealDark else PureWhite
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("research_identified_species_button")
                ) {
                    Icon(Icons.Default.Psychology, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Research in Lab", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Authoritative Taxonomic Cross-Reference Card
        result.taxonomicReference?.let { ref ->
            Surface(
                color = colors.surfaceCard,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, BotanicalGreen),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = BotanicalGreen, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Authoritative Cross-Reference Found",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = colors.textPrimary
                            )
                        }
                        Surface(
                            color = BotanicalGreen.copy(alpha = 0.2f),
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = ref.taxonomicStatus,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (colors.isDark) AccentLime else DeepTealDark,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "The name '${ref.canonicalName}' matches a catalogued taxon in ${ref.sourceName} (Rank: ${ref.rank}, Family: ${ref.family}).",
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = colors.textSecondary
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Note: Taxonomic lookup confirms the Latin name exists in global flora registries; it does NOT confirm your field photograph is that species or substitute for a herbarium voucher.",
                        fontSize = 11.sp,
                        fontStyle = FontStyle.Italic,
                        lineHeight = 15.sp,
                        color = colors.textSecondary
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ref.powoUrl))) },
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, if (colors.isDark) colors.brandAccent else colors.brandPrimary),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("Kew POWO", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(12.dp))
                        }

                        OutlinedButton(
                            onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ref.worldFloraOnlineUrl))) },
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, if (colors.isDark) colors.brandAccent else colors.brandPrimary),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("WFO", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(12.dp))
                        }

                        OutlinedButton(
                            onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ref.gbifUrl))) },
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, if (colors.isDark) colors.brandAccent else colors.brandPrimary),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("GBIF", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(12.dp))
                        }
                    }
                }
            }
        }

        // Curated Knowledge Base Match Card (if exists)
        result.curatedMonographMatch?.let { plant ->
            Surface(
                color = if (colors.isDark) colors.surfaceElevated else PrimaryDeepTeal,
                shape = RoundedCornerShape(10.dp),
                border = if (colors.isDark) BorderStroke(1.dp, colors.borderSubtle) else null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.LocalFlorist, contentDescription = null, tint = AccentLime, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Curated Ethnobotanical Monograph Available",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = PureWhite
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Green AI holds a peer-reviewed reference dossier for ${plant.scientificName} (${plant.commonNames.firstOrNull() ?: ""}). Confirm botanical identity independently before applying monograph findings.",
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = PureWhite.copy(alpha = 0.85f)
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onSelectCuratedPlant(plant) },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentLime, contentColor = DeepTealDark),
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("View Monograph", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }

                        OutlinedButton(
                            onClick = { onAskAboutPlant("What are the documented pharmacological properties and safety warnings for ${plant.scientificName}?") },
                            shape = RoundedCornerShape(6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = PureWhite),
                            border = BorderStroke(1.dp, PureWhite.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Icon(Icons.Default.Psychology, contentDescription = null, tint = AccentLime, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Research in Lab", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // Single-provider alternatives (when not already shown inside separate Pl@ntNet / Gemini cards)
        if (!hasDualProviders && result.geminiVisionAssessment == null && result.alternatives.isNotEmpty()) {
            Surface(
                color = colors.surfaceCard,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, colors.borderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "ALTERNATIVE SPECIES CANDIDATES",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        color = if (colors.isDark) colors.brandAccent else colors.brandPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    result.alternatives.forEach { alt ->
                        AlternativeCandidateRow(alt = alt, onResearchSpecies = { name ->
                            onAskAboutPlant("Compare botanical traits and documented safety warnings for $name.")
                        })
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
            }
        }

        // Mandatory Prominent Scientific & Botanical Safety Warning Banner
        Surface(
            color = colors.warningBannerBg,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.5.dp, colors.warningBannerBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        tint = colors.warningBannerBorder,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "SCIENTIFIC RELIABILITY & CLINICAL SAFETY NOTICE",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        letterSpacing = 0.5.sp,
                        color = colors.warningBannerText
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = result.safetyDisclaimer,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = colors.warningBannerText
                )
            }
        }

        // Scan Again Button
        Button(
            onClick = onReset,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                contentColor = if (colors.isDark) DeepTealDark else PureWhite
            ),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Icon(
                Icons.Default.Refresh,
                contentDescription = null,
                tint = if (colors.isDark) DeepTealDark else AccentLime
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text("Scan Another Specimen", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun PrimarySingleProviderCard(
    result: PlantScanResult,
    onResearchSpecies: (String) -> Unit
) {
    val colors = GreenAiTheme.colors

    Surface(
        color = colors.surfaceCard,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            1.5.dp,
            if (colors.isDark) colors.brandAccent.copy(alpha = 0.5f) else colors.brandPrimary.copy(alpha = 0.3f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            val (badgeBg, badgeText, badgeIcon) = when (result.primaryLabel) {
                IdentificationLabel.IDENTIFICATION_SUGGESTED ->
                    Triple(AccentLime, DeepTealDark, Icons.Default.AutoAwesome)
                IdentificationLabel.CROSS_REFERENCE_FOUND ->
                    Triple(BotanicalGreen, DeepTealDark, Icons.Default.CheckCircle)
                IdentificationLabel.UNCERTAIN_IDENTIFICATION ->
                    Triple(SafetyAlertBg, SafetyAlertText, Icons.AutoMirrored.Filled.HelpOutline)
            }

            Surface(color = badgeBg, shape = RoundedCornerShape(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(badgeIcon, contentDescription = null, tint = badgeText, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = result.primaryLabel.title,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = badgeText
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = result.primaryScientificName,
                fontStyle = FontStyle.Italic,
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp,
                color = colors.textPrimary
            )
            result.authorship?.let {
                Text(text = "Authority: $it", fontSize = 12.sp, color = colors.textSecondary)
            }

            Spacer(modifier = Modifier.height(6.dp))
            TaxonMetadataRow(family = result.family, genus = result.genus)

            if (result.commonNames.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Common Names: ${result.commonNames.joinToString(", ")}",
                    fontSize = 12.sp,
                    color = colors.textSecondary
                )
            }

            if (result.confidenceScore != null && result.confidenceDocumentation != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    color = colors.surfaceElevated,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            text = "Similarity Score: ${(result.confidenceScore * 100).toInt()}%",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = if (colors.isDark) colors.brandAccent else colors.brandPrimary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = result.confidenceDocumentation,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = colors.textSecondary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = colors.borderSubtle)
            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "OBSERVATIONS & DIAGNOSTIC NOTES",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                color = if (colors.isDark) colors.brandAccent else colors.brandPrimary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = result.morphologicalObservations,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = colors.textPrimary
            )
        }
    }
}

@Composable
private fun PlantedAssessmentCard(
    assessment: PlantNetCandidateAssessment,
    onResearchSpecies: (String) -> Unit
) {
    val colors = GreenAiTheme.colors

    Surface(
        color = colors.surfaceCard,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.2.dp, BotanicalGreen),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("plantnet_separate_card")
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(color = BotanicalGreen.copy(alpha = 0.2f), shape = RoundedCornerShape(6.dp)) {
                    Text(
                        text = "PL@NTNET RESULT (PRIMARY)",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (colors.isDark) AccentLime else DeepTealDark,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                assessment.confidenceScore?.let { score ->
                    Text(
                        text = "${(score * 100).toInt()}% similarity",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (colors.isDark) colors.brandAccent else colors.brandPrimary
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = assessment.scientificName,
                fontStyle = FontStyle.Italic,
                fontWeight = FontWeight.Bold,
                fontSize = 19.sp,
                color = colors.textPrimary
            )
            assessment.authorship?.let {
                Text(text = "Authority: $it", fontSize = 11.sp, color = colors.textSecondary)
            }
            Spacer(modifier = Modifier.height(4.dp))
            TaxonMetadataRow(family = assessment.family, genus = assessment.genus)
            if (assessment.commonNames.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Common Names: ${assessment.commonNames.joinToString(", ")}",
                    fontSize = 12.sp,
                    color = colors.textSecondary
                )
            }

            assessment.insufficiencyReason?.let { reason ->
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Pl@ntNet Status: $reason",
                    fontSize = 11.sp,
                    fontStyle = FontStyle.Italic,
                    lineHeight = 16.sp,
                    color = colors.warningBannerBorder
                )
            }

            if (assessment.alternatives.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Pl@ntNet Alternatives:",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Spacer(modifier = Modifier.height(6.dp))
                assessment.alternatives.forEach { alt ->
                    AlternativeCandidateRow(alt = alt, onResearchSpecies = onResearchSpecies)
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }

            if (!assessment.scientificName.contains("Unknown", ignoreCase = true)) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { onResearchSpecies(assessment.scientificName) },
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("Research Pl@ntNet Candidate in Lab", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun GeminiVisionAssessmentCard(
    assessment: GeminiVisionCandidateAssessment,
    onResearchSpecies: (String) -> Unit
) {
    val colors = GreenAiTheme.colors

    Surface(
        color = colors.surfaceCard,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.2.dp, colors.brandAccentMuted),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("gemini_vision_separate_card")
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Surface(color = AccentLime.copy(alpha = 0.28f), shape = RoundedCornerShape(6.dp)) {
                Text(
                    text = "GEMINI VISION — AI-GENERATED CANDIDATE (NOT CONFIRMED)",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (colors.isDark) AccentLime else DeepTealDark,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = assessment.scientificName,
                fontStyle = FontStyle.Italic,
                fontWeight = FontWeight.Bold,
                fontSize = 19.sp,
                color = colors.textPrimary
            )
            assessment.authorship?.let {
                Text(text = "Authority: $it", fontSize = 11.sp, color = colors.textSecondary)
            }
            Spacer(modifier = Modifier.height(4.dp))
            TaxonMetadataRow(family = assessment.family, genus = assessment.genus)
            if (assessment.commonNames.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Common Names: ${assessment.commonNames.joinToString(", ")}",
                    fontSize = 12.sp,
                    color = colors.textSecondary
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Morphological Notes: ${assessment.morphologicalObservations}",
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = colors.textPrimary
            )

            if (assessment.uncertaintyReason.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Uncertainty Note: ${assessment.uncertaintyReason}",
                    fontSize = 11.sp,
                    fontStyle = FontStyle.Italic,
                    lineHeight = 16.sp,
                    color = colors.textSecondary
                )
            }

            if (assessment.alternatives.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Gemini Vision Lookalike Candidates:",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Spacer(modifier = Modifier.height(6.dp))
                assessment.alternatives.forEach { alt ->
                    AlternativeCandidateRow(alt = alt, onResearchSpecies = onResearchSpecies)
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }

            if (!assessment.scientificName.contains("Unknown", ignoreCase = true)) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { onResearchSpecies(assessment.scientificName) },
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("Research Gemini Candidate in Lab", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun TaxonMetadataRow(family: String, genus: String) {
    val colors = GreenAiTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "Family: ",
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            color = colors.textPrimary
        )
        Text(
            text = family.ifBlank { "Unspecified" },
            fontSize = 13.sp,
            color = colors.textPrimary
        )
        if (genus.isNotBlank()) {
            Text(
                text = "  •  Genus: ",
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = colors.textPrimary
            )
            Text(
                text = genus,
                fontStyle = FontStyle.Italic,
                fontSize = 13.sp,
                color = colors.textPrimary
            )
        }
    }
}

@Composable
fun AlternativeCandidateRow(
    alt: AlternativeSpeciesCandidate,
    onResearchSpecies: ((String) -> Unit)? = null
) {
    val colors = GreenAiTheme.colors

    Surface(
        color = colors.surfaceElevated,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(0.5.dp, colors.borderSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onResearchSpecies != null && alt.scientificName.isNotBlank()) {
                    Modifier.clickable { onResearchSpecies(alt.scientificName) }
                } else {
                    Modifier
                }
            )
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = alt.scientificName,
                    fontStyle = FontStyle.Italic,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = colors.textPrimary
                )
                if (alt.scorePercentage != null) {
                    Text(
                        text = "${alt.scorePercentage.toInt()}% similarity",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (colors.isDark) colors.brandAccent else colors.brandPrimary
                    )
                }
            }

            if (alt.family.isNotBlank()) {
                Text(
                    text = "Family: ${alt.family}",
                    fontSize = 11.sp,
                    color = colors.textSecondary
                )
            }

            if (alt.commonNames.isNotEmpty()) {
                Text(
                    text = "Common: ${alt.commonNames.joinToString(", ")}",
                    fontSize = 11.sp,
                    color = colors.textSecondary
                )
            }

            if (alt.reasoning.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = alt.reasoning,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = colors.textPrimary
                )
            }
        }
    }
}

@Composable
fun ExternalPortalCard(portal: ExternalBotanicalPortal) {
    val context = LocalContext.current
    val colors = GreenAiTheme.colors

    Surface(
        color = colors.surfaceCard,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(portal.url))
                context.startActivity(intent)
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = portal.name,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = colors.textPrimary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = portal.description,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = colors.textSecondary
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Icon(
                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                contentDescription = "Open portal",
                tint = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}
