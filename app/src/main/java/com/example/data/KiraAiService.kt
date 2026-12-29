package com.example.data

import android.os.SystemClock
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "KiraAiService"
private const val PRIMARY_MODEL_NAME = "gemini-3.5-flash-lite"
private const val FALLBACK_MODEL_NAME = "gemini-4-hydrogen"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val TEXT_FIRST_TOKEN_TIMEOUT_MS = 8_000L
private const val MULTIMODAL_FIRST_TOKEN_TIMEOUT_MS = 15_000L
private const val STREAM_BATCH_INTERVAL_MS = 24L
private const val MAX_TEXT_DOC_CHARS = 100_000

// Keep recent context snappy so prefill latency doesn't balloon on long threads.
private const val MAX_HISTORY_MESSAGES = 12
private const val MAX_HISTORY_CHARS = 16_000
private const val MAX_SINGLE_HISTORY_MSG_CHARS = 4_000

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

data class StreamReplyResult(
    val text: String,
    val timings: ReplyTimings,
)

private class FirstTokenTimeoutException(message: String) : Exception(message)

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
        // Ultra-fast interactive chat & multimodal model (~1s replies measured on device).
        createModel(modelName = PRIMARY_MODEL_NAME, level = ThinkingLevel.MINIMAL)
    }

    private val fallbackModel: GenerativeModel by lazy {
        // gemini-4-hydrogen defaults to HIGH and rejects MINIMAL with HTTP 400; LOW keeps failover crisp.
        createModel(modelName = FALLBACK_MODEL_NAME, level = ThinkingLevel.LOW)
    }

    /**
     * Touches lazy model wrappers off the send path so the first message doesn't pay SDK setup overhead.
     * Makes zero network requests and consumes no quota.
     */
    fun warmUp() {
        runCatching {
            primaryModel
            fallbackModel
        }.onFailure { error ->
            Log.w(TAG, "Lazy model warm-up skipped: ${error.message}")
        }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException || e is FirstTokenTimeoutException) {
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

    suspend fun streamReply(
        requestStartMs: Long,
        historyMessages: List<ChatMessage>,
        promptText: String,
        attachments: List<PendingAttachment>,
        onTimingsUpdate: (ReplyTimings) -> Unit = {},
        onChunk: (accumulatedText: String) -> Unit,
    ): StreamReplyResult {
        val history = buildHistory(historyMessages)
        val outgoing = buildUserContent(promptText, attachments)
        val firstTokenTimeoutMs = if (attachments.isEmpty()) {
            TEXT_FIRST_TOKEN_TIMEOUT_MS
        } else {
            MULTIMODAL_FIRST_TOKEN_TIMEOUT_MS
        }

        // Primary attempt: emit request-sent timing right when the SDK call is dispatched.
        val primaryAttempt = try {
            withTimeout(PRIMARY_TIMEOUT_MS) {
                streamWithModel(
                    model = primaryModel,
                    modelName = PRIMARY_MODEL_NAME,
                    usedFallback = false,
                    requestStartMs = requestStartMs,
                    history = history,
                    outgoing = outgoing,
                    firstTokenTimeoutMs = firstTokenTimeoutMs,
                    onTimingsUpdate = onTimingsUpdate,
                    onChunk = onChunk,
                )
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit slow/transient failure; falling back to $FALLBACK_MODEL_NAME", e)
            null
        }

        if (primaryAttempt != null) {
            return primaryAttempt
        }

        return withTimeout(FALLBACK_TIMEOUT_MS) {
            streamWithModel(
                model = fallbackModel,
                modelName = FALLBACK_MODEL_NAME,
                usedFallback = true,
                requestStartMs = requestStartMs,
                history = history,
                outgoing = outgoing,
                firstTokenTimeoutMs = null,
                onTimingsUpdate = onTimingsUpdate,
                onChunk = onChunk,
            )
        }
    }

    private suspend fun streamWithModel(
        model: GenerativeModel,
        modelName: String,
        usedFallback: Boolean,
        requestStartMs: Long,
        history: List<Content>,
        outgoing: Content,
        firstTokenTimeoutMs: Long?,
        onTimingsUpdate: (ReplyTimings) -> Unit,
        onChunk: (accumulatedText: String) -> Unit,
    ): StreamReplyResult {
        val chat = model.startChat(history = history)
        val accumulated = StringBuilder()
        var lastEmitMs = 0L
        var firstBackendChunkMs: Long? = null
        var firstWordsMs: Long? = null

        val requestSentMs = (SystemClock.elapsedRealtime() - requestStartMs).coerceAtLeast(0L)
        onTimingsUpdate(
            ReplyTimings(
                requestSentMs = requestSentMs,
                firstWordsMs = null,
                totalMs = null,
                retriedFallback = usedFallback,
                modelUsed = modelName,
            ),
        )

        val hasVisibleText = AtomicBoolean(false)
        var ttftExpired = false

        coroutineScope {
            val collectJob = launch {
                chat.sendMessageStream(outgoing).collect { chunk ->
                    val now = SystemClock.elapsedRealtime()
                    if (firstBackendChunkMs == null) {
                        firstBackendChunkMs = (now - requestStartMs).coerceAtLeast(0L)
                    }
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        if (hasVisibleText.compareAndSet(false, true)) {
                            firstWordsMs = (now - requestStartMs).coerceAtLeast(0L)
                            onTimingsUpdate(
                                ReplyTimings(
                                    requestSentMs = requestSentMs,
                                    firstWordsMs = firstWordsMs,
                                    totalMs = null,
                                    retriedFallback = usedFallback,
                                    modelUsed = modelName,
                                ),
                            )
                        }
                        accumulated.append(delta)
                        // Emit the first words immediately; batch rapid follow-up bursts (~45ms) for smooth scrolling.
                        if (lastEmitMs == 0L || now - lastEmitMs >= STREAM_BATCH_INTERVAL_MS) {
                            lastEmitMs = now
                            onChunk(accumulated.toString())
                        }
                    }
                }
            }

            val watchdogJob = if (firstTokenTimeoutMs != null) {
                launch {
                    delay(firstTokenTimeoutMs)
                    if (!hasVisibleText.get()) {
                        ttftExpired = true
                        collectJob.cancel()
                    }
                }
            } else {
                null
            }

            collectJob.join()
            watchdogJob?.cancel()
        }

        if (ttftExpired) {
            currentCoroutineContext().ensureActive()
            throw FirstTokenTimeoutException(
                "$modelName sent no visible words within ${firstTokenTimeoutMs}ms",
            )
        }

        val finalText = accumulated.toString()
        if (finalText.isNotEmpty()) {
            onChunk(finalText)
        }

        val totalMs = (SystemClock.elapsedRealtime() - requestStartMs).coerceAtLeast(0L)
        val timings = ReplyTimings(
            requestSentMs = requestSentMs,
            firstWordsMs = firstWordsMs ?: totalMs,
            totalMs = totalMs,
            retriedFallback = usedFallback,
            modelUsed = modelName,
        )
        Log.d(
            TAG,
            "model=$modelName fallback=$usedFallback historyMsgs=${history.size} " +
                "sent=${timings.requestSentMs}ms firstChunk=${firstBackendChunkMs}ms " +
                "firstWords=${timings.firstWordsMs}ms total=${timings.totalMs}ms chars=${finalText.length}",
        )
        onTimingsUpdate(timings)
        return StreamReplyResult(text = finalText, timings = timings)
    }

    private fun buildHistory(messages: List<ChatMessage>): List<Content> {
        val selected = mutableListOf<Pair<String, String>>()
        var remainingChars = MAX_HISTORY_CHARS

        for (msg in messages.asReversed()) {
            if (selected.size >= MAX_HISTORY_MESSAGES || remainingChars <= 0) break
            val rawText = buildString {
                if (msg.text.isNotBlank()) append(msg.text.trim())
                if (msg.attachmentNames.isNotEmpty()) {
                    if (isNotEmpty()) append("\n")
                    append("[Attached files: ")
                    append(msg.attachmentNames.joinToString(", "))
                    append("]")
                }
            }.trim()
            if (rawText.isEmpty()) continue

            val capped = if (rawText.length > MAX_SINGLE_HISTORY_MSG_CHARS) {
                rawText.take(MAX_SINGLE_HISTORY_MSG_CHARS) + "…"
            } else {
                rawText
            }

            if (capped.length > remainingChars && selected.isNotEmpty()) {
                break
            }
            val finalPiece = capped.take(remainingChars.coerceAtLeast(256))
            val role = if (msg.parsedRole == MessageRole.USER) "user" else "model"
            selected.add(role to finalPiece)
            remainingChars -= finalPiece.length
        }

        selected.reverse()
        // Multi-turn chat history should begin with a user turn when possible.
        while (selected.size > 1 && selected.first().first != "user") {
            selected.removeAt(0)
        }

        return selected.map { (role, text) ->
            content(role) { text(text) }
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
