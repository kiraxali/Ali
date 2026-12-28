package com.example.data

import android.net.Uri
import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class MessageRole {
    USER,
    MODEL;

    companion object {
        fun fromRaw(raw: String?): MessageRole =
            entries.firstOrNull { it.name == raw } ?: MODEL
    }
}

enum class AttachmentType {
    IMAGE,
    DOCUMENT;

    companion object {
        fun fromRaw(raw: String?): AttachmentType =
            entries.firstOrNull { it.name == raw } ?: DOCUMENT
    }
}

@Keep
@IgnoreExtraProperties
data class Conversation(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "New chat",
    val lastMessagePreview: String = "",
    val messageCount: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val conversationId: String = "",
    val role: String = MessageRole.MODEL.name,
    val text: String = "",
    val attachmentNames: List<String> = emptyList(),
    val attachmentTypes: List<String> = emptyList(),
    val attachmentSizesBytes: List<Long> = emptyList(),
    val requestSentMs: Long? = null,
    val firstWordsMs: Long? = null,
    val totalMs: Long? = null,
    val retriedFallback: Boolean? = null,
    val modelUsed: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val parsedRole: MessageRole
        get() = MessageRole.fromRaw(role)

    val attachments: List<AttachmentMeta>
        get() = attachmentNames.indices.map { idx ->
            AttachmentMeta(
                name = attachmentNames[idx],
                type = AttachmentType.fromRaw(attachmentTypes.getOrNull(idx)),
                sizeBytes = attachmentSizesBytes.getOrNull(idx) ?: 0L,
            )
        }

    val replyTimings: ReplyTimings?
        get() {
            val sent = requestSentMs
            val first = firstWordsMs
            val total = totalMs
            return if (sent != null || first != null || total != null) {
                ReplyTimings(
                    requestSentMs = sent,
                    firstWordsMs = first,
                    totalMs = total,
                    retriedFallback = retriedFallback == true,
                    modelUsed = modelUsed.orEmpty(),
                )
            } else {
                null
            }
        }
}

data class ReplyTimings(
    val requestSentMs: Long? = null,
    val firstWordsMs: Long? = null,
    val totalMs: Long? = null,
    val retriedFallback: Boolean = false,
    val modelUsed: String = "",
)

data class AttachmentMeta(
    val name: String,
    val type: AttachmentType,
    val sizeBytes: Long,
)

/**
 * Processed attachment held only in memory for multimodal AI inference.
 * Raw bytes are never written to Firestore documents.
 */
data class PendingAttachment(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val type: AttachmentType,
    val bytes: ByteArray,
    val originalSizeBytes: Long,
    val previewUri: Uri?,
    val widthPx: Int = 0,
    val heightPx: Int = 0,
) {
    val compressedSizeBytes: Long
        get() = bytes.size.toLong()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PendingAttachment) return false
        return id == other.id &&
            displayName == other.displayName &&
            mimeType == other.mimeType &&
            type == other.type &&
            bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + displayName.hashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + type.hashCode()
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}

fun formatFileSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(java.util.Locale.US, "%.0f KB", kb)
    val mb = kb / 1024.0
    return String.format(java.util.Locale.US, "%.1f MB", mb)
}

fun formatDurationMs(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    return if (safe < 1000L) {
        "$safe ms"
    } else {
        String.format(java.util.Locale.US, "%.1f s", safe / 1000.0)
    }
}
