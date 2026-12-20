package com.masterclock.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.masterclock.app.R
import com.masterclock.app.logic.*
import com.masterclock.app.ui.navigation.Route

/** [labelRes] rather than a String: an enum cannot call stringResource, so it carries the id. */
enum class SettingsCategory(@StringRes val labelRes: Int, val icon: ImageVector) {
    MODES(R.string.settings_tab_modes, Icons.Default.Timer),
    BEHAVIOR(R.string.settings_tab_behavior, Icons.Default.SettingsSuggest),
    DISPLAY(R.string.settings_tab_display, Icons.Default.Palette),
    AUDIO(R.string.settings_tab_audio, Icons.AutoMirrored.Filled.VolumeUp),
    MORE(R.string.settings_tab_more, Icons.Default.Menu),
    OMNI(R.string.settings_tab_omni, Icons.Default.Dataset);

    /**
     * Whether this build can reach this page at all.
     *
     * A different question from [getVisibleCategories], which asks what belongs in the bottom bar:
     * OMNI is reachable without ever appearing there. This is the one [fromRoute] has to ask,
     * because a route name is the one way into this enum that the running build did not choose --
     * and MORE is the page holding settings export, settings import, ZIP backup, restore and APK
     * share, which lives in src/main and is compiled into all four flavours with nothing but this
     * check between Mini and all of it.
     */
    fun isReachableInThisBuild(): Boolean = when (this) {
        MODES -> true
        BEHAVIOR, DISPLAY, AUDIO -> FlavorConfig.hasFullSettingsTabs()
        MORE -> FlavorConfig.hasMoreTab()
        OMNI -> FlavorConfig.hasOmni()
    }

    companion object {
        /**
         * Resolves a category stored in a navigation route, falling back to [MODES].
         *
         * valueOf would throw on a name this build does not have. The names only ever come from
         * this enum today, but a navigation back stack is restored across process death: a stack
         * saved by an older version, from before a category was renamed or dropped, would crash
         * the app on the way back in rather than land on the Modes tab.
         */
        fun fromRoute(name: String): SettingsCategory =
            entries.firstOrNull { it.name == name && it.isReachableInThisBuild() } ?: MODES

        fun getVisibleCategories(): List<SettingsCategory> {
            // Omni has no navbar tab -- it's reached only via the "Omni-Timer" ModeCard in the
            // Modes page (SettingsComponents.kt), which switches the category directly.
            return entries.filter { it != OMNI && it.isReachableInThisBuild() }
        }
    }
}

// The page going leaves before the one coming shows: two pages of switches laid over each other
// are a blur, however briefly. 150 ms in all, a fifth of what it was.
private const val PAGE_FADE_OUT_MS = 50
private const val PAGE_FADE_IN_MS = 100

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: ChessTimerViewModel,
    currentSettings: ChessClockSettings,
    category: SettingsCategory,
    onSettingsChanged: (ChessClockSettings) -> Unit,
    onClearLogs: () -> Unit,
    onResetSettings: () -> Unit,
    onExportSettings: (Boolean) -> Unit,
    onExportMedia: () -> Unit,
    onImportSettings: () -> Unit,
    onImportMedia: () -> Unit,
    onShareSettings: (Boolean, Boolean) -> Unit,
    onBackClick: () -> Unit,
    onToolClick: (Route) -> Unit,
    onCategoryChanged: (SettingsCategory) -> Unit
) {
    // Saved, as the clock's questions are: a theme or a fold changing closed them as if Cancel had been pressed.
    var showResetSettingsDialog by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var showClearLogsDialog by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pages = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    // Omni is opened from the Modes page and replaces it, having no tab of its own: Back left
    // Settings altogether, and with no tab lit there was no telling how to get back to Modes.
    val backToModes = category == SettingsCategory.OMNI
    androidx.activity.compose.BackHandler(enabled = backToModes) { onCategoryChanged(SettingsCategory.MODES) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(category.labelRes), fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = { if (backToModes) onCategoryChanged(SettingsCategory.MODES) else onBackClick() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) }
                },
            )
        },
        bottomBar = {
            val visibleCategories = SettingsCategory.getVisibleCategories()
            if (visibleCategories.size > 1) {
                // One line each, all at one size, shrinking to fit: at a large font "Affichage"
                // wrapped its last letter, and the icon above it rode up out of line with the others.
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val labels = visibleCategories.map { stringResource(it.labelRes) }
                    val labelStyle = sharedLabelStyle(labels, MaterialTheme.typography.labelMedium, maxWidth / labels.size - 8.dp)
                    NavigationBar {
                        visibleCategories.forEachIndexed { i, cat ->
                            NavigationBarItem(
                                selected = category == cat,
                                onClick = { onCategoryChanged(cat) },
                                icon = { Icon(cat.icon, labels[i]) },
                                label = { TabLabel(labels[i], labelStyle) }
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        // A short fade from one page to the next, and of the page alone: the bars stay where they
        // are. Without one the page changed in a single frame, which reads as a jump; navigation's
        // own, when each tab was a screen, took 700 ms and faded the bars into themselves.
        AnimatedContent(
            targetState = category,
            modifier = Modifier.fillMaxSize().padding(innerPadding).padding(horizontal = 16.dp),
            transitionSpec = { fadeIn(tween(PAGE_FADE_IN_MS, delayMillis = PAGE_FADE_OUT_MS)) togetherWith fadeOut(tween(PAGE_FADE_OUT_MS)) },
            label = "settings page",
        ) { page ->
            // Each page keeps what it saves, how far it was scrolled first of all, while another
            // is in view: coming back to Display from Audio started again at the top, and the
            // setting being compared with a sound was a scroll away each time. For as long as the
            // settings stay open -- leaving them forgets it, and they open at the top.
            pages.SaveableStateProvider(page.name) { when (page) {
                SettingsCategory.MODES -> ModesSettingsPage(
                    currentSettings = currentSettings, 
                    onSettingsChanged = onSettingsChanged,
                    onOmniClick = { onCategoryChanged(SettingsCategory.OMNI) }
                )
                SettingsCategory.BEHAVIOR -> BehaviorSettingsPage(currentSettings, onSettingsChanged)
                SettingsCategory.DISPLAY -> DisplaySettingsPage(currentSettings, onSettingsChanged)
                SettingsCategory.AUDIO -> {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    val noVoiceText = stringResource(R.string.toast_no_voice)
                    AudioSettingsPage(
                    onPreviewSwitchSound = { viewModel.previewSwitchSound() },
                    onPreviewBeep = { viewModel.previewBeep() },
                    onPreviewGong = { viewModel.previewGong() },
                    onPreviewFinalBeep = { viewModel.previewFinalBeep() },
                    onPreviewTickTock = { viewModel.previewTickTock() },
                    onStopTickTockPreview = { viewModel.stopTickTockPreview() },
                    // With no voice on the device the test said nothing, which read as a volume of zero.
                    onPreviewVoice = { if (!viewModel.previewVoice()) android.widget.Toast.makeText(context, noVoiceText, android.widget.Toast.LENGTH_LONG).show() },
                    currentSettings = currentSettings,
                    onSettingsChanged = onSettingsChanged
                    )
                }
                SettingsCategory.OMNI -> {
                    val omniViewModel: OmniTimerViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
                    // A paused session keeps its own structure when settings change, so Launch resumed
                    // it and the setup just edited was silently not played: 2 players chosen, the old
                    // 4-player session carried on. Asked rather than assumed, since leaving the
                    // screen is all it takes to pause one.
                    var askResumeOrNew by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
                    SettingsOmniPage(
                        viewModel = omniViewModel,
                        onPlay = {
                            if (omniViewModel.hasSessionToResume()) askResumeOrNew = true
                            else {
                                omniViewModel.startOmni()
                                onToolClick(Route.OmniTimer)
                            }
                        }
                    )
                    if (askResumeOrNew) {
                        AlertDialog(
                            onDismissRequest = { askResumeOrNew = false },
                            title = { Text(stringResource(R.string.omni_launch_title)) },
                            text = { Text(stringResource(R.string.omni_launch_message)) },
                            confirmButton = {
                                TextButton(onClick = {
                                    askResumeOrNew = false
                                    omniViewModel.launchNewSession()
                                    onToolClick(Route.OmniTimer)
                                }) { Text(stringResource(R.string.omni_launch_new)) }
                            },
                            dismissButton = {
                                TextButton(onClick = {
                                    askResumeOrNew = false
                                    omniViewModel.startOmni()
                                    onToolClick(Route.OmniTimer)
                                }) { Text(stringResource(R.string.omni_launch_resume)) }
                            },
                        )
                    }
                }
                SettingsCategory.MORE -> MoreSettingsPage(
                    currentSettings = currentSettings,
                    onSettingsChanged = onSettingsChanged,
                    onClearLogs = { showClearLogsDialog = true },
                    onResetSettings = { showResetSettingsDialog = true },
                    onExportSettings = onExportSettings,
                    onExportMedia = onExportMedia,
                    onImportSettings = onImportSettings,
                    onImportMedia = onImportMedia,
                    onShareSettings = onShareSettings,
                    onToolClick = onToolClick,
                    onCategoryChanged = onCategoryChanged,
                    scope = scope
                )
            } }
        }
    }

    if (showResetSettingsDialog) {
        AlertDialog(
            onDismissRequest = { showResetSettingsDialog = false },
            title = { Text(stringResource(R.string.settings_reset_title)) },
            text = {
                Text(listOfNotNull(
                    stringResource(R.string.settings_reset_message),
                    stringResource(R.string.confirm_also_ends_game).takeIf { viewModel.resetWouldEndAGame() },
                ).joinToString("\n\n"))
            },
            confirmButton = {
                TextButton(onClick = { onResetSettings(); showResetSettingsDialog = false }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Text(stringResource(R.string.settings_reset_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetSettingsDialog = false }) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }

    if (showClearLogsDialog) {
        AlertDialog(
            onDismissRequest = { showClearLogsDialog = false },
            title = { Text(stringResource(R.string.settings_clear_logs_title)) },
            text = { Text(stringResource(R.string.settings_clear_logs_message)) },
            confirmButton = {
                TextButton(onClick = { onClearLogs(); showClearLogsDialog = false }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Text(stringResource(R.string.common_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearLogsDialog = false }) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }
}
