package com.example.data

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

private const val TAG = "KiraAiService"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val MAX_TEXT_DOC_CHARS = 100_000

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

private const val KIRA_SYSTEM_PROMPT =
    "You are Kira AI, a calm, sharp, helpful multimodal assistant inside a native Android app. " +
        "Give clear, structured, accurate answers. Format code cleanly using triple-backtick code blocks. " +
        "When the user attaches images or documents, analyze them carefully and reference concrete details. " +
        "Keep answers concise by default unless the user asks for depth."

class KiraAiService {

    private fun createModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = content { text(KIRA_SYSTEM_PROMPT) },
        )

    private val primaryModel: GenerativeModel by lazy {
        // gemini-4-hydrogen defaults to HIGH and rejects MINIMAL with HTTP 400; LOW keeps latency crisp.
        createModel(modelName = "gemini-4-hydrogen", level = ThinkingLevel.LOW)
    }

    private val fallbackModel: GenerativeModel by lazy {
        createModel(modelName = "gemini-3.5-flash-lite", level = ThinkingLevel.MINIMAL)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        block: suspend (GenerativeModel) -> T,
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient failure; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    suspend fun streamReply(
        historyMessages: List<ChatMessage>,
        promptText: String,
        attachments: List<PendingAttachment>,
        onChunk: (accumulatedText: String) -> Unit,
    ): String {
        val history = buildHistory(historyMessages)
        val outgoing = buildUserContent(promptText, attachments)

        return runWithFallback { model ->
            val chat = model.startChat(history = history)
            val accumulated = StringBuilder()
            var lastEmitMs = 0L
            chat.sendMessageStream(outgoing).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    val now = android.os.SystemClock.elapsedRealtime()
                    // Batch fast token bursts (~45ms) to keep LazyColumn silky smooth on weaker phones.
                    if (lastEmitMs == 0L || now - lastEmitMs >= 45L) {
                        lastEmitMs = now
                        onChunk(accumulated.toString())
                    }
                }
            }
            val finalText = accumulated.toString()
            if (finalText.isNotEmpty()) {
                onChunk(finalText)
            }
            finalText
        }
    }

    private fun buildHistory(messages: List<ChatMessage>): List<Content> =
        messages
            .takeLast(24)
            .mapNotNull { msg ->
                val contentText = buildString {
                    if (msg.text.isNotBlank()) append(msg.text)
                    if (msg.attachmentNames.isNotEmpty()) {
                        if (isNotEmpty()) append("\n")
                        append("[Attached files: ")
                        append(msg.attachmentNames.joinToString(", "))
                        append("]")
                    }
                }.trim()
                if (contentText.isEmpty()) {
                    null
                } else {
                    val role = if (msg.parsedRole == MessageRole.USER) "user" else "model"
                    content(role) { text(contentText) }
                }
            }

    private fun buildUserContent(
        promptText: String,
        attachments: List<PendingAttachment>,
    ): Content = content("user") {
        attachments.forEach { attachment ->
            if (attachment.type == AttachmentType.IMAGE) {
                inlineData(attachment.bytes, attachment.mimeType)
            } else if (attachment.mimeType == "application/pdf") {
                inlineData(attachment.bytes, "application/pdf")
            } else {
                // Plain text / markdown / CSV / JSON / XML sent as labeled text for broad fidelity.
                val decoded = attachment.bytes.toString(Charsets.UTF_8).take(MAX_TEXT_DOC_CHARS)
                text("Document (${attachment.displayName}):\n$decoded")
            }
        }
        val finalPrompt = promptText.trim().ifEmpty {
            if (attachments.any { it.type == AttachmentType.DOCUMENT }) {
                "Please summarize and highlight the key details from the attached file(s)."
            } else {
                "Please describe and analyze the attached image(s)."
            }
        }
        text(finalPrompt)
    }
}
