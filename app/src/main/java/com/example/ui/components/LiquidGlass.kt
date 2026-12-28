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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Soft multi-stop gradient backdrop echoing the Kira AI frosted logo aura
 * (Royal Indigo -> Violet -> Indigo-Blue -> Aqua Cyan) with optional Gaussian-blurred orbs.
 * Falls back to crisp static gradients on devices that cannot blur.
 */
@Composable
fun LiquidGlassBackdrop(
    allowBlur: Boolean,
    modifier: Modifier = Modifier,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    val baseBrush = if (isDark) {
        Brush.linearGradient(
            colors = listOf(
                Color(0xFF0D0921),
                Color(0xFF100C28),
                Color(0xFF081421),
            ),
            start = Offset(0f, 0f),
            end = Offset(1080f, 2200f),
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                Color(0xFFEEEBFC),
                Color(0xFFF5F4FD),
                Color(0xFFE6F5FA),
            ),
            start = Offset(0f, 0f),
            end = Offset(1080f, 2200f),
        )
    }

    // Orbs mirror the exact diagonal palette of the user's K-sparkle logo
    val orbTopLeft = if (isDark) {
        Color(0xFF6433DE).copy(alpha = 0.28f)
    } else {
        Color(0xFF7B57E8).copy(alpha = 0.21f)
    }
    val orbMidRight = if (isDark) {
        Color(0xFF4A65E1).copy(alpha = 0.20f)
    } else {
        Color(0xFF6280EE).copy(alpha = 0.16f)
    }
    val orbBottomCyan = if (isDark) {
        Color(0xFF19B1D5).copy(alpha = 0.20f)
    } else {
        Color(0xFF19B1D5).copy(alpha = 0.18f)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseBrush),
    ) {
        // Only the soft backdrop layer is blurred on capable phones — never the messages or text.
        val orbModifier = if (allowBlur) {
            Modifier.fillMaxSize().blur(52.dp)
        } else {
            Modifier.fillMaxSize()
        }
        Box(
            modifier = orbModifier.background(
                Brush.radialGradient(
                    colors = listOf(orbTopLeft, Color.Transparent),
                    center = Offset(160f, 140f),
                    radius = 780f,
                ),
            ),
        )
        Box(
            modifier = orbModifier.background(
                Brush.radialGradient(
                    colors = listOf(orbMidRight, Color.Transparent),
                    center = Offset(940f, 380f),
                    radius = 680f,
                ),
            ),
        )
        Box(
            modifier = orbModifier.background(
                Brush.radialGradient(
                    colors = listOf(orbBottomCyan, Color.Transparent),
                    center = Offset(860f, 1980f),
                    radius = 900f,
                ),
            ),
        )
    }
}

/**
 * Liquid glass panel with a frosted translucent fill, subtle top specular sheen,
 * and crisp thin light rim mirroring the frosted circle inside the Kira AI logo.
 * Falls back to a solid translucent panel on phones that can't blur.
 * Text and icons stay completely sharp because blur is applied only to the backdrop layer.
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
                    Color(0xFF211A47).copy(alpha = 0.66f),
                    Color(0xFF14112E).copy(alpha = 0.58f),
                ),
            )
        } else {
            Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.78f),
                    Color(0xFFF3F1FC).copy(alpha = 0.64f),
                ),
            )
        }
    } else {
        // Higher-opacity solid translucent fallback for phones without blur support
        if (isDark) {
            Brush.linearGradient(
                colors = listOf(
                    Color(0xFF1D173F).copy(alpha = 0.90f),
                    Color(0xFF130F2B).copy(alpha = 0.88f),
                ),
            )
        } else {
            Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.92f),
                    Color(0xFFF2EFFC).copy(alpha = 0.89f),
                ),
            )
        }
    }

    val borderBrush = if (isDark) {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.30f),
                Color(0xFF9C84FF).copy(alpha = 0.14f),
                Color(0xFF38C8EA).copy(alpha = 0.18f),
            ),
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.96f),
                Color(0xFFBBA8FF).copy(alpha = 0.30f),
                Color(0xFF38C8EA).copy(alpha = 0.24f),
            ),
        )
    }

    val sheenBrush = if (isDark) {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.08f),
                Color.Transparent,
            ),
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.56f),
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
