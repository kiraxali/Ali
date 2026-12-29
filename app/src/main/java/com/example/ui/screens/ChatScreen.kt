package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.EventNote
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.data.MediaProcessor
import com.example.data.MessageRole
import com.example.ui.ChatViewModel
import com.example.ui.ConversationsUiState
import com.example.ui.components.AssistantMessageBubble
import com.example.ui.components.AttachMediaSheet
import com.example.ui.components.ChatComposerBar
import com.example.ui.components.ConversationsDrawerContent
import com.example.ui.components.KiraGlassStyle
import com.example.ui.components.KiraLogoMark
import com.example.ui.components.LiquidGlassBackdrop
import com.example.ui.components.LiquidGlassPanel
import com.example.ui.components.UserMessageBubble
import com.example.util.ResolvedPerformance
import com.example.util.getAppCheckDebugToken
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(
    user: FirebaseUser?,
    viewModel: ChatViewModel,
    resolvedPerformance: ResolvedPerformance,
    showReplyTimings: Boolean = false,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()

    val chatState by viewModel.state.collectAsStateWithLifecycle()
    val conversationsState by viewModel.conversationsState.collectAsStateWithLifecycle()

    var showAttachSheet by remember { mutableStateOf(false) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            viewModel.addImageAttachment(context, uri, resolvedPerformance)
        }
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.addDocumentAttachment(context, uri)
        }
    }

    val activeTitle = remember(conversationsState, chatState.activeConversationId) {
        val convList = (conversationsState as? ConversationsUiState.Success)?.conversations.orEmpty()
        convList.firstOrNull { it.id == chatState.activeConversationId }?.title
    }

    val totalItemCount = chatState.messages.size + if (chatState.isGenerating) 1 else 0
    val isNearBottom by remember {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            totalItemCount == 0 || lastVisible >= totalItemCount - 2
        }
    }

    LaunchedEffect(chatState.messages.size, chatState.streamingText?.length) {
        if (totalItemCount > 0 && isNearBottom) {
            val target = totalItemCount - 1
            if (resolvedPerformance.allowAnimations && chatState.streamingText == null) {
                listState.animateScrollToItem(target)
            } else {
                listState.scrollToItem(target)
            }
        }
    }

    val copyToClipboard: (String) -> Unit = { text ->
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Kira AI", text))
        scope.launch {
            snackbarHostState.showSnackbar(context.getString(R.string.copied_snackbar))
        }
    }

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val isDrawerOpen = drawerState.targetValue == DrawerValue.Open || drawerState.isOpen
    val targetBackdropBlur = if (resolvedPerformance.allowBlur && isDrawerOpen) {
        KiraGlassStyle.DrawerBackdropBlurRadius
    } else {
        0.dp
    }
    val targetScrimAlpha = if (isDrawerOpen) {
        if (isDark) KiraGlassStyle.DrawerScrimAlphaDark else KiraGlassStyle.DrawerScrimAlphaLight
    } else {
        0f
    }
    val drawerBackdropBlur by animateDpAsState(
        targetValue = targetBackdropBlur,
        animationSpec = tween(durationMillis = if (resolvedPerformance.allowAnimations) 220 else 0),
        label = "drawer_backdrop_blur",
    )
    val drawerScrimAlpha by animateFloatAsState(
        targetValue = targetScrimAlpha,
        animationSpec = tween(durationMillis = if (resolvedPerformance.allowAnimations) 220 else 0),
        label = "drawer_scrim_alpha",
    )

    ModalNavigationDrawer(
        drawerState = drawerState,
        scrimColor = Color.Transparent,
        drawerContent = {
            ConversationsDrawerContent(
                user = user,
                conversationsState = conversationsState,
                activeConversationId = chatState.activeConversationId,
                allowBlur = resolvedPerformance.allowBlur,
                onNewChat = {
                    viewModel.startNewChat()
                    scope.launch { drawerState.close() }
                },
                onSelectConversation = { id ->
                    viewModel.selectConversation(id)
                    scope.launch { drawerState.close() }
                },
                onDeleteConversation = { id ->
                    viewModel.deleteConversation(id)
                },
                onOpenSettings = {
                    scope.launch { drawerState.close() }
                    onOpenSettings()
                },
            )
        },
        modifier = modifier,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Whole chat screen blurs & dims while the side menu is open; stays 100% sharp when closed.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (drawerBackdropBlur > 0.dp) {
                            Modifier.blur(drawerBackdropBlur)
                        } else {
                            Modifier
                        },
                    ),
            ) {
                // Soft luminous gradient backdrop behind frosted glass chrome (no blur on messages)
                LiquidGlassBackdrop(allowBlur = resolvedPerformance.allowBlur)

                Scaffold(
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    containerColor = Color.Transparent,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    ChatComposerBar(
                        draft = chatState.composerDraft,
                        pendingAttachments = chatState.pendingAttachments,
                        isProcessingAttachment = chatState.isProcessingAttachment,
                        isGenerating = chatState.isGenerating,
                        allowBlur = resolvedPerformance.allowBlur,
                        allowAnimations = resolvedPerformance.allowAnimations,
                        onDraftChange = viewModel::onDraftChanged,
                        onAttachClick = {
                            if (!chatState.isGenerating) showAttachSheet = true
                        },
                        onRemoveAttachment = viewModel::removeAttachment,
                        onSendClick = { viewModel.sendMessage() },
                        onStopClick = viewModel::stopGenerating,
                    )
                },
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    ChatTopBar(
                        title = activeTitle ?: stringResource(R.string.app_name),
                        showLiteBadge = resolvedPerformance.isLiteActive,
                        allowBlur = resolvedPerformance.allowBlur,
                        onOpenDrawer = { scope.launch { drawerState.open() } },
                        onNewChat = viewModel::startNewChat,
                        onOpenSettings = onOpenSettings,
                    )

                    if (chatState.errorBanner != null) {
                        val bannerMsg = chatState.errorBanner.orEmpty()
                        val debugToken = if (
                            BuildConfig.DEBUG &&
                            bannerMsg.contains("App Check", ignoreCase = true)
                        ) {
                            getAppCheckDebugToken(context)
                        } else {
                            null
                        }
                        val canRetry = chatState.failedReply != null && !chatState.isGenerating
                        ErrorBanner(
                            message = bannerMsg,
                            allowBlur = resolvedPerformance.allowBlur,
                            showRetry = canRetry,
                            onRetry = viewModel::retryFailedReply,
                            secondaryActionLabel = if (!debugToken.isNullOrBlank()) "Copy token" else null,
                            onSecondaryAction = if (!debugToken.isNullOrBlank()) {
                                { copyToClipboard(debugToken) }
                            } else {
                                null
                            },
                            onDismiss = viewModel::dismissError,
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        if (chatState.messages.isEmpty() && !chatState.isGenerating && !chatState.isLoadingMessages) {
                            EmptyChatWelcome(
                                enabled = !chatState.isGenerating,
                                onPickPhoto = {
                                    if (!chatState.isGenerating) {
                                        photoPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                        )
                                    }
                                },
                                onPickDocument = {
                                    if (!chatState.isGenerating) {
                                        documentPickerLauncher.launch(MediaProcessor.SUPPORTED_DOCUMENT_MIME_TYPES)
                                    }
                                },
                                onQuickPrompt = { prompt ->
                                    if (!chatState.isGenerating) {
                                        viewModel.sendMessage(overridePrompt = prompt)
                                    }
                                },
                                modifier = Modifier
                                    .widthIn(max = 680.dp)
                                    .fillMaxSize(),
                            )
                        } else {
                            // Messages are never blurred so LazyColumn scrolling stays silky smooth
                            LazyColumn(
                                state = listState,
                                contentPadding = PaddingValues(top = 8.dp, bottom = 18.dp),
                                modifier = Modifier
                                    .widthIn(max = 720.dp)
                                    .fillMaxSize()
                                    .testTag("messages_lazy_column"),
                            ) {
                                items(
                                    items = chatState.messages,
                                    key = { it.id },
                                    contentType = { it.role },
                                ) { message ->
                                    if (message.parsedRole == MessageRole.USER) {
                                        UserMessageBubble(message = message)
                                    } else {
                                        AssistantMessageBubble(
                                            text = message.text,
                                            isStreaming = false,
                                            allowAnimations = resolvedPerformance.allowAnimations,
                                            timings = if (showReplyTimings) message.replyTimings else null,
                                            onCopy = copyToClipboard,
                                        )
                                    }
                                }

                                if (chatState.isGenerating) {
                                    item(
                                        key = chatState.streamingMessageId ?: "streaming_reply",
                                        contentType = "STREAMING_MODEL",
                                    ) {
                                        AssistantMessageBubble(
                                            text = chatState.streamingText.orEmpty(),
                                            isStreaming = true,
                                            allowAnimations = resolvedPerformance.allowAnimations,
                                            timings = if (showReplyTimings) chatState.streamingTimings else null,
                                            onCopy = copyToClipboard,
                                        )
                                    }
                                }
                            }
                        }

                        val showScrollDown = !isNearBottom && totalItemCount > 0
                        if (resolvedPerformance.allowAnimations) {
                            androidx.compose.animation.AnimatedVisibility(
                                visible = showScrollDown,
                                enter = fadeIn(),
                                exit = fadeOut(),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 12.dp),
                            ) {
                                ScrollToBottomFab {
                                    scope.launch {
                                        listState.animateScrollToItem((totalItemCount - 1).coerceAtLeast(0))
                                    }
                                }
                            }
                        } else if (showScrollDown) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 12.dp),
                            ) {
                                ScrollToBottomFab {
                                    scope.launch {
                                        listState.scrollToItem((totalItemCount - 1).coerceAtLeast(0))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
            if (drawerScrimAlpha > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = drawerScrimAlpha)),
                )
            }
        }
    }

    if (showAttachSheet) {
        AttachMediaSheet(
            allowBlur = resolvedPerformance.allowBlur,
            onDismiss = { showAttachSheet = false },
            onPickPhoto = {
                photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            },
            onPickDocument = {
                documentPickerLauncher.launch(MediaProcessor.SUPPORTED_DOCUMENT_MIME_TYPES)
            },
        )
    }
}

@Composable
private fun ChatTopBar(
    title: String,
    showLiteBadge: Boolean,
    allowBlur: Boolean,
    onOpenDrawer: () -> Unit,
    onNewChat: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    LiquidGlassPanel(
        shape = KiraGlassStyle.TopBarShape,
        allowBlur = allowBlur,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 6.dp, vertical = 6.dp),
        ) {
            IconButton(
                onClick = onOpenDrawer,
                modifier = Modifier.testTag("open_drawer_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Menu,
                    contentDescription = stringResource(R.string.menu_chats),
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp),
            ) {
                KiraLogoMark(size = 26.dp, cornerRadius = 8.dp)
                Spacer(Modifier.width(9.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (showLiteBadge) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.performance_lite),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier
                            .background(
                                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                                RoundedCornerShape(999.dp),
                            )
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }

            IconButton(
                onClick = onNewChat,
                modifier = Modifier.testTag("new_chat_button"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.AddComment,
                    contentDescription = stringResource(R.string.new_chat),
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(21.dp),
                )
            }

            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.testTag("open_settings_button"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Tune,
                    contentDescription = stringResource(R.string.settings_title),
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(21.dp),
                )
            }
        }
    }
}

@Composable
private fun ErrorBanner(
    message: String,
    allowBlur: Boolean,
    showRetry: Boolean,
    onRetry: () -> Unit,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    LiquidGlassPanel(
        shape = KiraGlassStyle.CardShape,
        allowBlur = allowBlur,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f))
                .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("dismiss_error_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.dismiss_label),
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (showRetry || (secondaryActionLabel != null && onSecondaryAction != null)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(end = 10.dp),
                ) {
                    if (showRetry) {
                        TextButton(
                            onClick = onRetry,
                            modifier = Modifier.testTag("retry_reply_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.retry_label),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                    if (secondaryActionLabel != null && onSecondaryAction != null) {
                        TextButton(
                            onClick = onSecondaryAction,
                            modifier = Modifier.testTag("error_banner_action_button"),
                        ) {
                            Text(
                                text = secondaryActionLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyChatWelcome(
    enabled: Boolean,
    onPickPhoto: () -> Unit,
    onPickDocument: () -> Unit,
    onQuickPrompt: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        KiraLogoMark(size = 64.dp, cornerRadius = 18.dp)
        Spacer(Modifier.height(18.dp))
        Text(
            text = stringResource(R.string.empty_chat_title),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.empty_chat_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 320.dp),
        )
        Spacer(Modifier.height(26.dp))

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SuggestionChipCard(
                icon = Icons.Outlined.Description,
                label = stringResource(R.string.suggestion_summarize),
                enabled = enabled,
                testTag = "suggestion_summarize_doc",
                onClick = onPickDocument,
            )
            SuggestionChipCard(
                icon = Icons.Outlined.PhotoCamera,
                label = stringResource(R.string.suggestion_image),
                enabled = enabled,
                testTag = "suggestion_analyze_photo",
                onClick = onPickPhoto,
            )
            SuggestionChipCard(
                icon = Icons.Outlined.MailOutline,
                label = stringResource(R.string.suggestion_draft),
                enabled = enabled,
                testTag = "suggestion_draft_email",
                onClick = { onQuickPrompt("Help me draft a clear, polite follow-up email after a project kickoff meeting.") },
            )
            SuggestionChipCard(
                icon = Icons.Outlined.EventNote,
                label = stringResource(R.string.suggestion_plan),
                enabled = enabled,
                testTag = "suggestion_plan_week",
                onClick = { onQuickPrompt("Give me a calm, realistic framework to plan a focused work week.") },
            )
        }
    }
}

@Composable
private fun SuggestionChipCard(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.62f))
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                shape = RoundedCornerShape(16.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag(testTag),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun ScrollToBottomFab(onClick: () -> Unit) {
    SmallFloatingActionButton(
        onClick = onClick,
        shape = CircleShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.testTag("scroll_to_bottom_button"),
    ) {
        Icon(
            imageVector = Icons.Rounded.ArrowDownward,
            contentDescription = stringResource(R.string.scroll_to_bottom),
            modifier = Modifier.size(18.dp),
        )
    }
}
