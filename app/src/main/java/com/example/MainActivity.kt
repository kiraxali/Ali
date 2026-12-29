package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.findActivity
import com.example.auth.signOutUser
import com.example.data.ChatRepository
import com.example.data.PreferencesRepository
import com.example.data.UserPreferences
import com.example.ui.ChatViewModel
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.KiraAiTheme
import com.example.util.DeviceCapabilities
import com.example.util.ThemeMode
import com.example.util.configureAppCheck
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // App Check MUST run with launch intent before Compose UI, ViewModels, or Firebase calls.
        configureAppCheck(this, intent)

        enableEdgeToEdge()

        setContent {
            KiraAppRoot()
        }
    }
}

@Composable
private fun KiraAppRoot() {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val prefsRepo = remember(context) { PreferencesRepository(context.applicationContext) }
    val preferences by prefsRepo.preferences.collectAsStateWithLifecycle(initialValue = UserPreferences())
    val resolvedPerformance = remember(context, preferences.performanceMode) {
        DeviceCapabilities.resolve(context.applicationContext, preferences.performanceMode)
    }

    val systemDark = isSystemInDarkTheme()
    val useDarkTheme = when (preferences.themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val credentialManager = remember(context) { CredentialManager.create(context) }

    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    var showSettings by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
            if (auth.currentUser == null) {
                showSettings = false
            }
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    // Keep status bar and navigation bar icons readable in both Light and Dark themes instantly.
    val statusBarUseLightIcons = if (currentUser == null) true else useDarkTheme
    if (!view.isInEditMode) {
        SideEffect {
            val window = context.findActivity()?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !statusBarUseLightIcons
            controller.isAppearanceLightNavigationBars = !statusBarUseLightIcons
        }
    }

    KiraAiTheme(darkTheme = useDarkTheme) {
        val user = currentUser
        if (user == null) {
            AuthScreen(
                onAuthSuccess = { currentUser = Firebase.auth.currentUser },
            )
        } else {
            val uid = user.uid
            key(uid) {
                val appContext = context.applicationContext
                val chatViewModel: ChatViewModel = viewModel(
                    key = uid,
                    factory = viewModelFactory {
                        initializer {
                            ChatViewModel(chatRepository = ChatRepository(appContext))
                        }
                    },
                )
                if (showSettings) {
                    SettingsScreen(
                        user = user,
                        preferences = preferences,
                        resolvedPerformance = resolvedPerformance,
                        onPerformanceModeChange = { mode ->
                            scope.launch { prefsRepo.setPerformanceMode(mode) }
                        },
                        onThemeModeChange = { mode ->
                            scope.launch { prefsRepo.setThemeMode(mode) }
                        },
                        onShowDebugTimingsChange = { enabled ->
                            scope.launch { prefsRepo.setShowDebugTimings(enabled) }
                        },
                        onSignOut = {
                            signOutUser(
                                credentialManager = credentialManager,
                                scope = scope,
                                onSignOutComplete = {
                                    showSettings = false
                                    currentUser = null
                                },
                            )
                        },
                        onBack = { showSettings = false },
                    )
                } else {
                    ChatScreen(
                        user = user,
                        viewModel = chatViewModel,
                        resolvedPerformance = resolvedPerformance,
                        showReplyTimings = BuildConfig.DEBUG && preferences.showDebugTimings,
                        onOpenSettings = { showSettings = true },
                    )
                }
            }
        }
    }
}
