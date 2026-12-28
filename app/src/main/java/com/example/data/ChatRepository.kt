package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

class ChatRepository(private val db: FirebaseFirestore) {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id),
        ),
    )

    private val auth = Firebase.auth

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("Please sign in with Google to access your chats.")

    private fun conversationsRef(uid: String) =
        db.collection("users").document(uid).collection("conversations")

    private fun messagesRef(uid: String, conversationId: String) =
        conversationsRef(uid).document(conversationId).collection("messages")

    fun observeConversations(): Flow<List<Conversation>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/conversations"
        emitAll(
            conversationsRef(uid)
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        Conversation::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.LIST, path)
                    }
                    throw error
                },
        )
    }

    fun observeMessages(conversationId: String): Flow<List<ChatMessage>> = flow {
        val uid = requireUserId()
        require(conversationId.isNotBlank()) { "Conversation ID must not be blank." }
        val path = "users/$uid/conversations/$conversationId/messages"
        emitAll(
            messagesRef(uid, conversationId)
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.LIST, path)
                    }
                    throw error
                },
        )
    }

    fun newId(prefix: String): String =
        "${prefix}_${UUID.randomUUID().toString().replace("-", "").take(20)}"

    suspend fun createConversationWithFirstMessage(
        conversationId: String,
        title: String,
        messageId: String,
        text: String,
        attachments: List<AttachmentMeta>,
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations/$conversationId"
        return try {
            val uid = requireUserId()
            val safeTitle = sanitizeTitle(title)
            val safeText = text.take(MAX_MESSAGE_TEXT)
            val preview = buildPreview(safeText, attachments)
            val boundedAttachments = attachments.take(MAX_ATTACHMENTS)

            val convRef = conversationsRef(uid).document(conversationId)
            val msgRef = messagesRef(uid, conversationId).document(messageId)
            docPath = convRef.path

            val convPayload = mapOf(
                "userId" to uid,
                "title" to safeTitle,
                "lastMessagePreview" to preview,
                "messageCount" to 1L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            val msgPayload = buildMessagePayload(
                uid = uid,
                conversationId = conversationId,
                role = MessageRole.USER,
                text = safeText,
                attachments = boundedAttachments,
            )

            db.runBatch { batch ->
                batch.set(convRef, convPayload)
                batch.set(msgRef, msgPayload)
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun appendMessage(
        conversationId: String,
        messageId: String,
        role: MessageRole,
        text: String,
        attachments: List<AttachmentMeta> = emptyList(),
        timings: ReplyTimings? = null,
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations/$conversationId/messages/$messageId"
        return try {
            val uid = requireUserId()
            val safeText = text.take(MAX_MESSAGE_TEXT)
            val boundedAttachments = attachments.take(MAX_ATTACHMENTS)
            require(safeText.isNotEmpty() || boundedAttachments.isNotEmpty()) {
                "Message must contain text or an attachment."
            }

            val convRef = conversationsRef(uid).document(conversationId)
            val msgRef = messagesRef(uid, conversationId).document(messageId)
            docPath = msgRef.path

            val msgPayload = buildMessagePayload(
                uid = uid,
                conversationId = conversationId,
                role = role,
                text = safeText,
                attachments = boundedAttachments,
                timings = timings,
            )
            val preview = buildPreview(safeText, boundedAttachments)

            db.runBatch { batch ->
                batch.set(msgRef, msgPayload)
                batch.update(
                    convRef,
                    mapOf(
                        "lastMessagePreview" to preview,
                        "messageCount" to FieldValue.increment(1L),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteConversation(conversationId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations/$conversationId"
        return try {
            val uid = requireUserId()
            val convRef = conversationsRef(uid).document(conversationId)
            docPath = convRef.path

            // Delete child messages in chunks of 400 to respect Firestore batch limits (500).
            val messagesSnapshot = messagesRef(uid, conversationId).get().await()
            val docRefs = messagesSnapshot.documents.map { it.reference }
            docRefs.chunked(400).forEach { chunk ->
                db.runBatch { batch ->
                    chunk.forEach { batch.delete(it) }
                }.await()
            }
            convRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    private fun buildMessagePayload(
        uid: String,
        conversationId: String,
        role: MessageRole,
        text: String,
        attachments: List<AttachmentMeta>,
        timings: ReplyTimings? = null,
    ): Map<String, Any> {
        val payload = mutableMapOf<String, Any>(
            "userId" to uid,
            "conversationId" to conversationId,
            "role" to role.name,
            "text" to text,
            "attachmentNames" to attachments.map { it.name.take(160) },
            "attachmentTypes" to attachments.map { it.type.name },
            "attachmentSizesBytes" to attachments.map { it.sizeBytes.coerceAtLeast(0L) },
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp(),
        )
        if (timings != null) {
            timings.requestSentMs?.let { payload["requestSentMs"] = it.coerceIn(0L, MAX_TIMING_MS) }
            timings.firstWordsMs?.let { payload["firstWordsMs"] = it.coerceIn(0L, MAX_TIMING_MS) }
            timings.totalMs?.let { payload["totalMs"] = it.coerceIn(0L, MAX_TIMING_MS) }
            payload["retriedFallback"] = timings.retriedFallback
            if (timings.modelUsed.isNotBlank()) {
                payload["modelUsed"] = timings.modelUsed.take(64)
            }
        }
        return payload
    }

    private fun sanitizeTitle(raw: String): String {
        val cleaned = raw.trim().replace(Regex("\\s+"), " ")
        return if (cleaned.isEmpty()) "New chat" else cleaned.take(64)
    }

    private fun buildPreview(text: String, attachments: List<AttachmentMeta>): String {
        val cleaned = text.trim().replace(Regex("\\s+"), " ")
        return if (cleaned.isNotEmpty()) {
            cleaned.take(180)
        } else {
            val first = attachments.firstOrNull()?.name ?: "Attachment"
            "Attached: $first".take(180)
        }
    }

    companion object {
        const val MAX_ATTACHMENTS = 5
        const val MAX_MESSAGE_TEXT = 30_000
        const val MAX_TIMING_MS = 600_000L
    }
}
