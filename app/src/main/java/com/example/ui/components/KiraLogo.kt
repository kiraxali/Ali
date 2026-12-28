package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R

@Composable
fun KiraLogoMark(
    size: Dp,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = size * 0.30f,
    showBorder: Boolean = true,
) {
    val shape = RoundedCornerShape(cornerRadius)
    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.ic_kira_brand_logo)
    } else {
        null
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(MaterialTheme.colorScheme.primary)
            .then(
                if (showBorder) {
                    Modifier.border(
                        width = 1.dp,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.55f),
                                Color.White.copy(alpha = 0.16f),
                            ),
                        ),
                        shape = shape,
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = R.drawable.ic_kira_brand_logo,
            contentDescription = stringResource(R.string.auth_logo_desc),
            placeholder = previewPainter,
            error = previewPainter,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * Light atmospheric glow behind top chrome/empty states.
 * Falls back to a simple soft gradient with zero RenderEffect blur on weaker/older phones.
 */
@Composable
fun AtmosphericGlow(
    allowBlur: Boolean,
    modifier: Modifier = Modifier,
    tintA: Color = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
    tintB: Color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f),
) {
    val blurModifier = if (allowBlur) Modifier.blur(28.dp) else Modifier
    Box(
        modifier = modifier
            .then(blurModifier)
            .background(
                brush = Brush.radialGradient(
                    colors = listOf(tintA, tintB, Color.Transparent),
                ),
            ),
    )
}
