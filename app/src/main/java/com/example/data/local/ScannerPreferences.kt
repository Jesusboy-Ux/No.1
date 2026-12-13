package com.example.data.local

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import com.example.BuildConfig
import com.example.data.model.PlantOrgan
import com.example.data.model.ScannerFallbackMode
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.UUID

sealed class ProxyUrlValidation {
    data class Valid(val normalizedUrl: String) : ProxyUrlValidation()
    data class Invalid(val reason: String) : ProxyUrlValidation()
}

class ScannerPreferences(context: Context?) {
    private val prefs: SharedPreferences? =
        context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun buildDefaultProxyUrl(): String {
        val raw = BuildConfig.PLANTNET_PROXY_BASE_URL.trim()
        return when (val checked = validateProxyUrl(raw)) {
            is ProxyUrlValidation.Valid -> checked.normalizedUrl
            is ProxyUrlValidation.Invalid -> ""
        }
    }

    fun getProxyUrlOverride(): String {
        return prefs?.getString(KEY_PROXY_URL_OVERRIDE, "")?.trim().orEmpty()
    }

    fun hasProxyUrlOverride(): Boolean = getProxyUrlOverride().isNotBlank()

    fun getEffectiveProxyUrl(): String {
        val override = getProxyUrlOverride()
        if (override.isNotBlank()) {
            return when (val checked = validateProxyUrl(override)) {
                is ProxyUrlValidation.Valid -> checked.normalizedUrl
                is ProxyUrlValidation.Invalid -> ""
            }
        }
        return buildDefaultProxyUrl()
    }

    fun saveProxyUrlOverride(rawUrl: String): ProxyUrlValidation {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            prefs?.edit()?.remove(KEY_PROXY_URL_OVERRIDE)?.apply()
            return ProxyUrlValidation.Valid("")
        }
        val validation = validateProxyUrl(trimmed)
        if (validation is ProxyUrlValidation.Valid) {
            prefs?.edit()?.putString(KEY_PROXY_URL_OVERRIDE, validation.normalizedUrl)?.apply()
        }
        return validation
    }

    fun clearProxyUrlOverride() {
        prefs?.edit()?.remove(KEY_PROXY_URL_OVERRIDE)?.apply()
    }

    fun getFallbackMode(): ScannerFallbackMode {
        val raw = prefs?.getString(KEY_FALLBACK_MODE, ScannerFallbackMode.RESEARCHER_CONTROLLED.name)
        return ScannerFallbackMode.fromString(raw)
    }

    fun setFallbackMode(mode: ScannerFallbackMode) {
        prefs?.edit()?.putString(KEY_FALLBACK_MODE, mode.name)?.apply()
    }

    companion object {
        private const val PREFS_NAME = "green_ai_scanner_prefs"
        private const val KEY_PROXY_URL_OVERRIDE = "proxy_base_url_override"
        private const val KEY_FALLBACK_MODE = "scanner_fallback_mode"

        fun validateProxyUrl(raw: String): ProxyUrlValidation {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) {
                return ProxyUrlValidation.Invalid("Please enter the HTTPS URL of your deployed Green AI proxy.")
            }
            val uri = try {
                URI(trimmed)
            } catch (_: Exception) {
                return ProxyUrlValidation.Invalid("Invalid URL format. Example: https://your-proxy.run.app")
            }

            val scheme = uri.scheme?.lowercase().orEmpty()
            val host = uri.host?.lowercase().orEmpty()
            if (host.isBlank()) {
                return ProxyUrlValidation.Invalid("URL must include a valid host (for example https://your-proxy.run.app).")
            }

            val isLocalDevHost = host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2"
            if (scheme != "https" && !(scheme == "http" && isLocalDevHost)) {
                return ProxyUrlValidation.Invalid(
                    "HTTPS is required for remote backend URLs (HTTP is only permitted for localhost or Android emulator 10.0.2.2)."
                )
            }

            val normalized = trimmed.trimEnd('/')
            return ProxyUrlValidation.Valid(normalized)
        }

        fun saveSpecimenThumbnails(
            context: Context?,
            photos: List<Pair<Bitmap, PlantOrgan>>
        ): List<String> {
            if (context == null || photos.isEmpty()) return emptyList()
            val dir = File(context.filesDir, "scan_records")
            if (!dir.exists()) {
                dir.mkdirs()
            }
            val savedPaths = mutableListOf<String>()
            val scanGroupId = UUID.randomUUID().toString().take(8)
            photos.forEachIndexed { index, (bitmap, organ) ->
                try {
                    val maxDim = 480f
                    val scale = minOf(maxDim / bitmap.width, maxDim / bitmap.height, 1f)
                    val target = if (scale < 1f) {
                        Bitmap.createScaledBitmap(
                            bitmap,
                            (bitmap.width * scale).toInt().coerceAtLeast(1),
                            (bitmap.height * scale).toInt().coerceAtLeast(1),
                            true
                        )
                    } else {
                        bitmap
                    }
                    val file = File(dir, "scan_${scanGroupId}_${index}_${organ.apiValue}.jpg")
                    FileOutputStream(file).use { out ->
                        target.compress(Bitmap.CompressFormat.JPEG, 82, out)
                    }
                    savedPaths.add(file.absolutePath)
                } catch (_: Exception) {
                    // Best-effort thumbnail persistence
                }
            }
            return savedPaths
        }
    }
}
