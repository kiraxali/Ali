package com.example.ui

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AttachmentMeta
import com.example.data.ChatMessage
import com.example.data.ChatRepository
import com.example.data.Conversation
import com.example.data.KiraAiService
import com.example.data.MediaProcessor
import com.example.data.MediaResult
import com.example.data.MessageRole
import com.example.data.PendingAttachment
import com.example.util.ResolvedPerformance
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "ChatViewModel"

sealed interface ConversationsUiState {
    data object Loading : ConversationsUiState
    data class Success(val conversations: List<Conversation>) : ConversationsUiState
    data class Error(val message: String) : ConversationsUiState
}

data class ChatScreenState(
    val activeConversationId: String? = null,
    val messages: List<ChatMessage> = emptyList(),
    val isLoadingMessages: Boolean = false,
    val pendingAttachments: List<PendingAttachment> = emptyList(),
    val isProcessingAttachment: Boolean = false,
    val isGenerating: Boolean = false,
    val streamingText: String? = null,
    val streamingMessageId: String? = null,
    val errorBanner: String? = null,
    val composerDraft: String = "",
)

class ChatViewModel(
    private val chatRepository: ChatRepository,
    private val aiService: KiraAiService = KiraAiService(),
) : ViewModel() {

    val conversationsState: StateFlow<ConversationsUiState> =
        chatRepository.observeConversations()
            .map<List<Conversation>, ConversationsUiState> { ConversationsUiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                emit(ConversationsUiState.Error(rootError.message ?: "Failed to load conversations."))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = ConversationsUiState.Loading,
            )

    private val _state = MutableStateFlow(ChatScreenState())
    val state: StateFlow<ChatScreenState> = _state.asStateFlow()

    private var messagesJob: Job? = null
    private var generationJob: Job? = null

    fun onDraftChanged(text: String) {
        _state.update { it.copy(composerDraft = text) }
    }

    fun dismissError() {
        _state.update { it.copy(errorBanner = null) }
    }

    fun startNewChat() {
        generationJob?.cancel()
        messagesJob?.cancel()
        _state.update {
            ChatScreenState(
                activeConversationId = null,
                messages = emptyList(),
                pendingAttachments = emptyList(),
                composerDraft = "",
            )
        }
    }

    fun selectConversation(conversationId: String) {
        if (_state.value.activeConversationId == conversationId && messagesJob?.isActive == true) {
            return
        }
        generationJob?.cancel()
        messagesJob?.cancel()
        _state.update {
            it.copy(
                activeConversationId = conversationId,
                messages = emptyList(),
                isLoadingMessages = true,
                isGenerating = false,
                streamingText = null,
                streamingMessageId = null,
                errorBanner = null,
            )
        }
        observeConversationMessages(conversationId)
    }

    private fun observeConversationMessages(conversationId: String) {
        messagesJob?.cancel()
        messagesJob = viewModelScope.launch {
            chatRepository.observeMessages(conversationId)
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val rootError = firestoreError ?: error
                    _state.update {
                        it.copy(
                            isLoadingMessages = false,
                            errorBanner = rootError.message ?: "Failed to sync messages.",
                        )
                    }
                }
                .collect { syncedMessages ->
                    _state.update { current ->
                        current.copy(
                            messages = syncedMessages,
                            isLoadingMessages = false,
                        )
                    }
                }
        }
    }

    fun addImageAttachment(context: Context, uri: Uri, performance: ResolvedPerformance) {
        if (_state.value.pendingAttachments.size >= MediaProcessor.MAX_ATTACHMENTS) {
            _state.update { it.copy(errorBanner = "You can attach up to 5 files per message.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isProcessingAttachment = true, errorBanner = null) }
            when (val result = MediaProcessor.processImage(context.applicationContext, uri, performance)) {
                is MediaResult.Success -> appendValidatedAttachment(result.attachment)
                is MediaResult.Error -> _state.update {
                    it.copy(isProcessingAttachment = false, errorBanner = result.message)
                }
            }
        }
    }

    fun addDocumentAttachment(context: Context, uri: Uri) {
        if (_state.value.pendingAttachments.size >= MediaProcessor.MAX_ATTACHMENTS) {
            _state.update { it.copy(errorBanner = "You can attach up to 5 files per message.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isProcessingAttachment = true, errorBanner = null) }
            when (val result = MediaProcessor.processDocument(context.applicationContext, uri)) {
                is MediaResult.Success -> appendValidatedAttachment(result.attachment)
                is MediaResult.Error -> _state.update {
                    it.copy(isProcessingAttachment = false, errorBanner = result.message)
                }
            }
        }
    }

    private fun appendValidatedAttachment(attachment: PendingAttachment) {
        _state.update { current ->
            val currentBytes = current.pendingAttachments.sumOf { it.compressedSizeBytes }
            if (current.pendingAttachments.size >= MediaProcessor.MAX_ATTACHMENTS) {
                current.copy(
                    isProcessingAttachment = false,
                    errorBanner = "You can attach up to 5 files per message.",
                )
            } else if (currentBytes + attachment.compressedSizeBytes > MediaProcessor.MAX_TOTAL_PAYLOAD_BYTES) {
                current.copy(
                    isProcessingAttachment = false,
                    errorBanner = "Combined attachments exceed the 18 MB limit. Remove one file to continue.",
                )
            } else {
                current.copy(
                    isProcessingAttachment = false,
                    pendingAttachments = current.pendingAttachments + attachment,
                )
            }
        }
    }

    fun removeAttachment(attachmentId: String) {
        _state.update { current ->
            current.copy(
                pendingAttachments = current.pendingAttachments.filterNot { it.id == attachmentId },
            )
        }
    }

    fun sendMessage(overridePrompt: String? = null) {
        val current = _state.value
        if (current.isGenerating || current.isProcessingAttachment) return

        val prompt = (overridePrompt ?: current.composerDraft).trim()
        val attachments = current.pendingAttachments
        if (prompt.isEmpty() && attachments.isEmpty()) return

        val isNewConversation = current.activeConversationId == null
        val conversationId = current.activeConversationId ?: chatRepository.newId("conv")
        val userMessageId = chatRepository.newId("msg")
        val modelMessageId = chatRepository.newId("msg")
        val priorHistory = current.messages
        val attachmentMeta = attachments.map {
            AttachmentMeta(
                name = it.displayName,
                type = it.type,
                sizeBytes = it.compressedSizeBytes,
            )
        }

        // Optimistically clear composer & display user turn while Firestore confirms
        val optimisticUserMsg = ChatMessage(
            id = userMessageId,
            conversationId = conversationId,
            role = MessageRole.USER.name,
            text = prompt,
            attachmentNames = attachmentMeta.map { it.name },
            attachmentTypes = attachmentMeta.map { it.type.name },
            attachmentSizesBytes = attachmentMeta.map { it.sizeBytes },
        )

        _state.update {
            it.copy(
                activeConversationId = conversationId,
                messages = if (isNewConversation) listOf(optimisticUserMsg) else it.messages + optimisticUserMsg,
                pendingAttachments = emptyList(),
                composerDraft = "",
                isGenerating = true,
                streamingText = "",
                streamingMessageId = modelMessageId,
                errorBanner = null,
            )
        }

        if (isNewConversation) {
            observeConversationMessages(conversationId)
        }

        generationJob = viewModelScope.launch {
            // 1. Persist user message in Firestore
            val saveUserResult = if (isNewConversation) {
                val title = prompt.ifBlank { attachments.firstOrNull()?.displayName ?: "New chat" }
                chatRepository.createConversationWithFirstMessage(
                    conversationId = conversationId,
                    title = title,
                    messageId = userMessageId,
                    text = prompt,
                    attachments = attachmentMeta,
                )
            } else {
                chatRepository.appendMessage(
                    conversationId = conversationId,
                    messageId = userMessageId,
                    role = MessageRole.USER,
                    text = prompt,
                    attachments = attachmentMeta,
                )
            }

            saveUserResult.onFailure { error ->
                _state.update {
                    it.copy(errorBanner = error.message ?: "Could not save message to cloud history.")
                }
            }

            // 2. Stream AI reply via Firebase AI Logic with split-timeout failover
            try {
                val reply = aiService.streamReply(
                    historyMessages = priorHistory,
                    promptText = prompt,
                    attachments = attachments,
                    onChunk = { accumulated ->
                        _state.update { currentState ->
                            if (currentState.streamingMessageId == modelMessageId) {
                                currentState.copy(streamingText = accumulated)
                            } else {
                                currentState
                            }
                        }
                    },
                )

                if (reply.isNotBlank()) {
                    // Optimistic append while waiting for Firestore snapshot confirmation
                    val completedModelMsg = ChatMessage(
                        id = modelMessageId,
                        conversationId = conversationId,
                        role = MessageRole.MODEL.name,
                        text = reply,
                    )
                    _state.update { st ->
                        val alreadyPresent = st.messages.any { it.id == modelMessageId }
                        st.copy(
                            messages = if (alreadyPresent) st.messages else st.messages + completedModelMsg,
                            isGenerating = false,
                            streamingText = null,
                            streamingMessageId = null,
                        )
                    }
                    chatRepository.appendMessage(
                        conversationId = conversationId,
                        messageId = modelMessageId,
                        role = MessageRole.MODEL,
                        text = reply,
                    ).onFailure { error ->
                        _state.update {
                            it.copy(errorBanner = error.message ?: "Reply shown, but failed to save to history.")
                        }
                    }
                } else {
                    _state.update {
                        it.copy(
                            isGenerating = false,
                            streamingText = null,
                            streamingMessageId = null,
                            errorBanner = "Kira returned an empty response. Please try again.",
                        )
                    }
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI streaming timed out", e)
                _state.update {
                    it.copy(
                        isGenerating = false,
                        streamingText = null,
                        streamingMessageId = null,
                        errorBanner = "Response timed out. Please check your connection and try again.",
                    )
                }
            } catch (e: CancellationException) {
                val partial = _state.value.streamingText.orEmpty().trim()
                _state.update {
                    it.copy(
                        isGenerating = false,
                        streamingText = null,
                        streamingMessageId = null,
                    )
                }
                if (partial.isNotEmpty()) {
                    // Save partial reply in NonCancellable so stopping mid-stream doesn't discard it.
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                        chatRepository.appendMessage(
                            conversationId = conversationId,
                            messageId = modelMessageId,
                            role = MessageRole.MODEL,
                            text = partial,
                        )
                    }
                }
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI streaming failed", e)
                _state.update {
                    it.copy(
                        isGenerating = false,
                        streamingText = null,
                        streamingMessageId = null,
                        errorBanner = e.localizedMessage ?: "Generation failed. Please try again.",
                    )
                }
            }
        }
    }

    fun stopGenerating() {
        generationJob?.cancel()
        generationJob = null
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch {
            if (_state.value.activeConversationId == conversationId) {
                startNewChat()
            }
            chatRepository.deleteConversation(conversationId).onFailure { error ->
                _state.update {
                    it.copy(errorBanner = error.message ?: "Could not delete conversation.")
                }
            }
        }
    }
}
