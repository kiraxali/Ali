package com.example.util

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.provider.Settings

enum class PerformanceMode {
    AUTO,
    STANDARD,
    LITE;

    companion object {
        fun fromStored(raw: String?): PerformanceMode =
            entries.firstOrNull { it.name == raw } ?: AUTO
    }
}

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK;

    companion object {
        fun fromStored(raw: String?): ThemeMode =
            entries.firstOrNull { it.name == raw } ?: SYSTEM
    }
}

data class ResolvedPerformance(
    val allowBlur: Boolean,
    val allowAnimations: Boolean,
    val maxImageDimensionPx: Int,
    val jpegQuality: Int,
    val isLiteActive: Boolean,
)

object DeviceCapabilities {

    fun isLowEndDevice(context: Context): Boolean {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val isLowRam = activityManager?.isLowRamDevice == true
        val memoryClassMb = activityManager?.memoryClass ?: 256
        val olderSdk = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
        val animatorScale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f)
        return isLowRam || memoryClassMb <= 192 || olderSdk || animatorScale == 0f
    }

    fun resolve(context: Context, mode: PerformanceMode): ResolvedPerformance {
        val hardwareLowEnd = isLowEndDevice(context)
        val supportsNativeBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val animatorScale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f)

        val useLite = when (mode) {
            PerformanceMode.LITE -> true
            PerformanceMode.STANDARD -> false
            PerformanceMode.AUTO -> hardwareLowEnd
        }

        return if (useLite) {
            ResolvedPerformance(
                allowBlur = false,
                allowAnimations = false,
                maxImageDimensionPx = 1024,
                jpegQuality = 72,
                isLiteActive = true,
            )
        } else {
            ResolvedPerformance(
                allowBlur = supportsNativeBlur,
                allowAnimations = animatorScale > 0f,
                maxImageDimensionPx = 1280,
                jpegQuality = 82,
                isLiteActive = false,
            )
        }
    }
}
