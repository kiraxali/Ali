package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.JetBrainsMono

private sealed interface MessageSegment {
    data class TextBlock(val text: String) : MessageSegment
    data class CodeBlock(val language: String, val code: String) : MessageSegment
}

@Composable
fun FormattedMessageText(
    text: String,
    textColor: Color,
    isStreaming: Boolean,
    onCopyCode: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val segments = remember(text) { parseMessageSegments(text) }
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val inlineCodeBg = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f)
    val accentColor = MaterialTheme.colorScheme.primary

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        segments.forEachIndexed { index, segment ->
            val showCursor = isStreaming && index == segments.lastIndex
            when (segment) {
                is MessageSegment.TextBlock -> {
                    val annotated = remember(segment.text, showCursor, inlineCodeBg, accentColor) {
                        buildInlineMarkdown(
                            raw = if (showCursor) "${segment.text}▍" else segment.text,
                            inlineCodeBg = inlineCodeBg,
                            cursorColor = accentColor,
                            hasCursor = showCursor,
                        )
                    }
                    Text(
                        text = annotated,
                        style = MaterialTheme.typography.bodyLarge,
                        color = textColor,
                    )
                }

                is MessageSegment.CodeBlock -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(codeBg)
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(14.dp),
                            ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = segment.language.ifBlank { "code" },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            IconButton(
                                onClick = { onCopyCode(segment.code) },
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ContentCopy,
                                    contentDescription = "Copy code",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        Text(
                            text = if (showCursor) "${segment.code}▍" else segment.code,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = JetBrainsMono,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun parseMessageSegments(input: String): List<MessageSegment> {
    if (!input.contains("```")) {
        return listOf(MessageSegment.TextBlock(input.trimEnd()))
    }
    val result = mutableListOf<MessageSegment>()
    val regex = Regex("```([a-zA-Z0-9_+#.-]*)\\n?([\\s\\S]*?)(```|$)")
    var lastIndex = 0
    for (match in regex.findAll(input)) {
        if (match.range.first > lastIndex) {
            val prose = input.substring(lastIndex, match.range.first).trim()
            if (prose.isNotEmpty()) {
                result.add(MessageSegment.TextBlock(prose))
            }
        }
        val lang = match.groupValues[1].trim()
        val code = match.groupValues[2].trimEnd()
        result.add(MessageSegment.CodeBlock(lang, code))
        lastIndex = match.range.last + 1
    }
    if (lastIndex < input.length) {
        val tail = input.substring(lastIndex).trim()
        if (tail.isNotEmpty()) {
            result.add(MessageSegment.TextBlock(tail))
        }
    }
    return result.ifEmpty { listOf(MessageSegment.TextBlock(input)) }
}

private fun buildInlineMarkdown(
    raw: String,
    inlineCodeBg: Color,
    cursorColor: Color,
    hasCursor: Boolean,
): AnnotatedString = buildAnnotatedString {
    var i = 0
    val len = raw.length
    while (i < len) {
        when {
            raw.startsWith("**", i) -> {
                val close = raw.indexOf("**", i + 2)
                if (close != -1) {
                    val start = length
                    append(raw.substring(i + 2, close))
                    addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), start, length)
                    i = close + 2
                } else {
                    append(raw[i])
                    i++
                }
            }
            raw[i] == '`' -> {
                val close = raw.indexOf('`', i + 1)
                if (close != -1) {
                    val start = length
                    append(raw.substring(i + 1, close))
                    addStyle(
                        SpanStyle(
                            fontFamily = JetBrainsMono,
                            fontSize = 13.5.sp,
                            background = inlineCodeBg,
                        ),
                        start,
                        length,
                    )
                    i = close + 1
                } else {
                    append(raw[i])
                    i++
                }
            }
            raw[i] == '*' && (i + 1 < len && raw[i + 1] != ' ' && raw[i + 1] != '\n') -> {
                val close = raw.indexOf('*', i + 1)
                if (close != -1 && close > i + 1 && !raw.substring(i + 1, close).contains('\n')) {
                    val start = length
                    append(raw.substring(i + 1, close))
                    addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, length)
                    i = close + 1
                } else {
                    append(raw[i])
                    i++
                }
            }
            hasCursor && i == len - 1 && raw[i] == '▍' -> {
                val start = length
                append("▍")
                addStyle(SpanStyle(color = cursorColor, fontWeight = FontWeight.Bold), start, length)
                i++
            }
            else -> {
                append(raw[i])
                i++
            }
        }
    }
}
