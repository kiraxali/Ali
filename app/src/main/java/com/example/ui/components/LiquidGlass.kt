package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Soft multi-stop gradient backdrop with optional Gaussian-blurred light orbs
 * so frosted liquid glass chrome refracts subtle color in both Light and Dark themes.
 * Uses pure static radial gradients on devices that cannot blur.
 */
@Composable
fun LiquidGlassBackdrop(
    allowBlur: Boolean,
    modifier: Modifier = Modifier,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    val baseBrush = if (isDark) {
        Brush.verticalGradient(
            colors = listOf(
                Color(0xFF0A1020),
                Color(0xFF0D1426),
                Color(0xFF090E1A),
            ),
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                Color(0xFFEAF0FC),
                Color(0xFFF3F6FC),
                Color(0xFFE7EFFA),
            ),
        )
    }

    val orbTopLeft = if (isDark) Color(0xFF3B5BFD).copy(alpha = 0.24f) else Color(0xFF6B85FF).copy(alpha = 0.22f)
    val orbTopRight = if (isDark) Color(0xFF14B8A6).copy(alpha = 0.18f) else Color(0xFF2DD4BF).copy(alpha = 0.20f)
    val orbBottom = if (isDark) Color(0xFF4F46E5).copy(alpha = 0.16f) else Color(0xFF818CF8).copy(alpha = 0.16f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseBrush),
    ) {
        // Only the soft backdrop layer is blurred on capable phones — never the messages or text.
        val orbModifier = if (allowBlur) {
            Modifier.fillMaxSize().blur(48.dp)
        } else {
            Modifier.fillMaxSize()
        }
        Box(
            modifier = orbModifier.background(
                Brush.radialGradient(
                    colors = listOf(orbTopLeft, Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(180f, 120f),
                    radius = 700f,
                ),
            ),
        )
        Box(
            modifier = orbModifier.background(
                Brush.radialGradient(
                    colors = listOf(orbTopRight, Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(920f, 260f),
                    radius = 640f,
                ),
            ),
        )
        Box(
            modifier = orbModifier.background(
                Brush.radialGradient(
                    colors = listOf(orbBottom, Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(540f, 1900f),
                    radius = 860f,
                ),
            ),
        )
    }
}

/**
 * Liquid glass panel with a frosted translucent layer, subtle specular highlight sheen,
 * and crisp thin light border. Falls back to a solid translucent panel on phones that can't blur.
 * Text and icons remain completely sharp because blur is applied only to the backdrop layer.
 */
@Composable
fun LiquidGlassPanel(
    shape: Shape,
    allowBlur: Boolean,
    modifier: Modifier = Modifier,
    blurRadius: Dp = 18.dp,
    borderWidth: Dp = 1.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    val fillBrush = if (allowBlur) {
        if (isDark) {
            Brush.linearGradient(
                colors = listOf(
                    Color(0xFF1A2540).copy(alpha = 0.68f),
                    Color(0xFF11192E).copy(alpha = 0.58f),
                ),
            )
        } else {
            Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.78f),
                    Color(0xFFF4F7FD).copy(alpha = 0.66f),
                ),
            )
        }
    } else {
        // Higher-opacity solid translucent fallback for phones without blur support
        if (isDark) {
            Brush.linearGradient(
                colors = listOf(
                    Color(0xFF162036).copy(alpha = 0.90f),
                    Color(0xFF10182B).copy(alpha = 0.88f),
                ),
            )
        } else {
            Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.92f),
                    Color(0xFFF2F6FC).copy(alpha = 0.89f),
                ),
            )
        }
    }

    val borderBrush = if (isDark) {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.24f),
                Color.White.copy(alpha = 0.08f),
                Color(0xFF7C96FF).copy(alpha = 0.14f),
            ),
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.95f),
                Color(0xFF94A3B8).copy(alpha = 0.26f),
                Color.White.copy(alpha = 0.75f),
            ),
        )
    }

    val sheenBrush = if (isDark) {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.07f),
                Color.Transparent,
            ),
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.52f),
                Color.Transparent,
            ),
        )
    }

    Box(
        modifier = modifier
            .clip(shape)
            .border(width = borderWidth, brush = borderBrush, shape = shape),
    ) {
        // Frosted background layer only (keeps foreground text & icons razor-sharp)
        Box(
            modifier = Modifier
                .matchParentSize()
                .then(if (allowBlur) Modifier.blur(blurRadius) else Modifier)
                .background(fillBrush)
                .background(sheenBrush),
        )
        Box(
            modifier = Modifier,
            content = content,
        )
    }
}
