package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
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
 * Single shared glass design token set used by the side menu, top bar,
 * message box, attach sheet, and every Settings panel so corners, borders,
 * opacity, and blur stay completely consistent across Light and Dark modes.
 */
object KiraGlassStyle {
    val CornerRadius: Dp = 24.dp
    val BorderWidth: Dp = 1.dp
    val BackdropOrbBlurRadius: Dp = 56.dp
    val DrawerBackdropBlurRadius: Dp = 22.dp
    val DrawerScrimAlphaDark: Float = 0.54f
    val DrawerScrimAlphaLight: Float = 0.32f

    val TopBarShape: Shape = RoundedCornerShape(
        bottomStart = CornerRadius,
        bottomEnd = CornerRadius,
    )
    val ComposerShape: Shape = RoundedCornerShape(
        topStart = CornerRadius,
        topEnd = CornerRadius,
    )
    val DrawerShape: Shape = RoundedCornerShape(
        topEnd = CornerRadius,
        bottomEnd = CornerRadius,
    )
    val CardShape: Shape = RoundedCornerShape(CornerRadius)
}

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

    val orbTopLeft = if (isDark) {
        Color(0xFF6433DE).copy(alpha = 0.30f)
    } else {
        Color(0xFF7B57E8).copy(alpha = 0.22f)
    }
    val orbMidRight = if (isDark) {
        Color(0xFF4A65E1).copy(alpha = 0.22f)
    } else {
        Color(0xFF6280EE).copy(alpha = 0.16f)
    }
    val orbBottomCyan = if (isDark) {
        Color(0xFF19B1D5).copy(alpha = 0.22f)
    } else {
        Color(0xFF19B1D5).copy(alpha = 0.19f)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseBrush),
    ) {
        // Real Gaussian blur on the luminous gradient layer only — never on messages while scrolling.
        val orbModifier = if (allowBlur) {
            Modifier.fillMaxSize().blur(KiraGlassStyle.BackdropOrbBlurRadius)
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
 * Shared liquid glass panel used across the side menu, top bar, composer,
 * attach sheet, and Settings cards. Uses a mostly opaque frosted tint when blur
 * is active (real backdrop blur is applied to the content behind overlays like
 * the side menu) and fully solid opaque panels when blur isn't supported.
 * Always draws exactly ONE thin specular border.
 */
@Composable
fun LiquidGlassPanel(
    shape: Shape,
    allowBlur: Boolean,
    modifier: Modifier = Modifier,
    borderWidth: Dp = KiraGlassStyle.BorderWidth,
    content: @Composable BoxScope.() -> Unit,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    val fillBrush = if (allowBlur) {
        // Mostly opaque glass tint so underlying text never bleeds sharply through menus or chrome
        if (isDark) {
            Brush.linearGradient(
                colors = listOf(
                    Color(0xFF1B153B).copy(alpha = 0.90f),
                    Color(0xFF120E29).copy(alpha = 0.86f),
                ),
            )
        } else {
            Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.92f),
                    Color(0xFFF3F0FC).copy(alpha = 0.88f),
                ),
            )
        }
    } else {
        // Solid opaque fallback panels on phones that cannot blur
        if (isDark) {
            Brush.linearGradient(
                colors = listOf(
                    Color(0xFF1A1438),
                    Color(0xFF120E28),
                ),
            )
        } else {
            Brush.linearGradient(
                colors = listOf(
                    Color(0xFFFFFFFF),
                    Color(0xFFF4F1FC),
                ),
            )
        }
    }

    val borderBrush = if (isDark) {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.24f),
                Color(0xFF9C84FF).copy(alpha = 0.14f),
                Color(0xFF38C8EA).copy(alpha = 0.16f),
            ),
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.95f),
                Color(0xFFBBA8FF).copy(alpha = 0.34f),
                Color(0xFF38C8EA).copy(alpha = 0.24f),
            ),
        )
    }

    val sheenBrush = if (isDark) {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.06f),
                Color.Transparent,
            ),
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.45f),
                Color.Transparent,
            ),
        )
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(fillBrush)
            .background(sheenBrush)
            .border(width = borderWidth, brush = borderBrush, shape = shape),
        content = content,
    )
}
