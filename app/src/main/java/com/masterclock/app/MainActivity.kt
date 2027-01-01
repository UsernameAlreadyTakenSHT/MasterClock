package com.masterclock.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import com.masterclock.app.data.SettingsRepository
import com.masterclock.app.logic.*
import com.masterclock.app.ui.navigation.Navigator
import com.masterclock.app.ui.navigation.Route
import com.masterclock.app.ui.navigation.rememberNavigationState
import com.masterclock.app.ui.navigation.toEntries
import com.masterclock.app.ui.screens.*
import com.masterclock.app.ui.theme.MasterClockTheme
import android.widget.Toast
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.*
import kotlin.time.Duration.Companion.milliseconds

/**
 * A picked file that has been read and accepted, waiting for the user to confirm the import.
 * [archive] reopens a backup for its media pass, and is null for a settings file.
 */
internal class PendingFileImport(val pkg: SharePackage, val archive: (() -> InputStream)?)

/**
 * The imports read and accepted, each waiting on its question. In a ViewModel, which a recreation
 * keeps: held by the composition they went with it, so a theme changing or a tablet turning while
 * "Import this file?" stood closed the question with nothing said, and the file had to be picked
 * again. Not in the saved state: a file with its games is megabytes, more than that carries. And it
 * is where a test can put one, the system's file picker and a camera being out of its reach.
 */
internal class PendingImports : androidx.lifecycle.ViewModel() {
    var scan by mutableStateOf<SharePackage?>(null)
    var file by mutableStateOf<PendingFileImport?>(null)
    var gameChange by mutableStateOf<PendingGameChange?>(null)
}

/**
 * What would end the game on the clock, waiting for the yes Reset asks for. Named, where it was a
 * block of code remembered by the composition: that went with the activity, so the system's theme
 * changing or a window resized while "End the current game?" stood closed the question with
 * nothing applied. And not the block itself kept longer: it held the navigator and the context of
 * the activity it was written in, which a recreation replaces.
 */
internal sealed interface PendingGameChange {
    /** A launcher shortcut's preset. */
    data class Shortcut(val id: String) : PendingGameChange
    /** Settings changed in a way that ends the game. */
    data class Settings(val settings: ChessClockSettings) : PendingGameChange
    /** A tile of the presets screen. */
    data class Preset(val set: ChessClockSettings, val states: List<PlayerStateProxy>?, val builtIn: ClockPreset?) : PendingGameChange
}

class MainActivity : ComponentActivity() {
    /**
     * The game this activity holds, kept from onCreate. Asked of the ViewModelProvider in onDestroy, it
     * was another one: the store is cleared by then, and the provider made a new ViewModel in it -- one
     * the service was not keeping, so the notification stayed, and one nothing would ever clear.
     */
    private var clockModel: ChessTimerViewModel? = null

    /**
     * The Omni session's, once its screen has been opened; null before, since the Omni ViewModel is
     * built only for that screen. A session runs only with its screen up -- leaving it pauses the
     * session -- so it is there whenever there is one to keep in the background.
     */
    private var omniModel: OmniTimerViewModel? = null

    /** Keeps the notification on the Omni session while the service keeps it; see [keepOmniInBackground]. */
    private var omniNotifying: kotlinx.coroutines.Job? = null

    /**
     * Keeps a running Omni session alive in the background, as a chess game is: the service and its
     * notification, which follows the session from turn to turn. Pause there pauses the session.
     */
    private fun keepOmniInBackground(omni: OmniTimerViewModel): Boolean {
        val clock = omniBackgroundClockOf(omni.omniState.value, omni.omniSettings.value) ?: return false
        BackgroundClockService.start(this, omni, clock) { omni.pauseOmni() }
        omniNotifying?.cancel()
        omniNotifying = lifecycleScope.launch {
            combine(omni.omniState, omni.omniSettings) { state, settings -> omniBackgroundClockOf(state, settings) }
                .collect { next ->
                    if (BackgroundClockLink.clock.value != null && BackgroundClockLink.owner == System.identityHashCode(omni)) {
                        BackgroundClockLink.clock.value = next
                    }
                }
        }
        return true
    }

    /** Back in front, or gone for good: the notification goes, for whichever of the two it kept. */
    private fun stopKeeping(clock: ChessTimerViewModel?) {
        clock?.let { BackgroundClockService.stopIfKeeping(this, it) }
        omniModel?.let { BackgroundClockService.stopIfKeeping(this, it) }
        omniNotifying?.cancel()
        omniNotifying = null
    }

    /** A shortcut tapped while the app was open, waiting for the screen to take it; see [onNewIntent]. */
    private val laterShortcut = mutableStateOf<String?>(null)

    /**
     * The activity is singleTask: a shortcut tapped with the app open arrives here, not through
     * onCreate. It is handed to the screen, which asks first if a game is in play, as a preset does.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        PresetShortcuts.idAskedBy(this, intent)?.let { laterShortcut.value = it }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Destroyed for good, not recreated: the game kept in the background went with the ViewModel.
        if (!isChangingConfigurations) stopKeeping(clockModel)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Sounds play on the media stream (USAGE_MEDIA) by default; without this the hardware
        // volume rocker adjusts the ring stream while in the app, so a muted media stream
        // silences every sound with no way to notice or fix it from inside the app.
        volumeControlStream = AudioManager.STREAM_MUSIC

        // Initialize Core Flavor
        FlavorConfig.currentFlavor = when {
            BuildConfig.FLAVOR.equals("complete", ignoreCase = true) -> AppFlavor.COMPLETE
            BuildConfig.FLAVOR.equals("standard", ignoreCase = true) -> AppFlavor.STANDARD
            BuildConfig.FLAVOR.equals("lite", ignoreCase = true) -> AppFlavor.LITE
            BuildConfig.FLAVOR.equals("mini", ignoreCase = true) -> AppFlavor.MINI
            else -> AppFlavor.COMPLETE
        }
        handInTheTickTock()

        // A shortcut that starts the app arrives here; one tapped with the app open, in onNewIntent.
        //
        // Only on the launch itself, though. The activity is recreated with the same intent on a
        // dark-mode switch, a font-scale change, a resize or a restore after process death, and
        // relaunched with it from Recents -- and each of those re-applied the shortcut's time
        // control, over whatever the user had chosen since and through updateSettings, so resetting
        // the game in progress. A recreation carries saved state; a relaunch from Recents carries
        // FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY.
        val isFreshLaunch = savedInstanceState == null &&
            ((intent?.flags ?: 0) and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0
        val launchShortcutId = if (isFreshLaunch) PresetShortcuts.idAskedBy(this, intent) else null

        // What the background notification shows, kept current while the app is away: a turn passed by
        // Shared (Auto) or a flag changes it, and a game no longer running ends the service. Collected on
        // the activity's own scope, which outlives its being on screen.
        //
        // Only by the activity that started the service. Two can be alive in one task -- one begun from
        // a preset shortcut, the launcher's on top -- each with its own game, and the one beneath wrote
        // its game over the other's: the notification flipped between the two, and a game paused there
        // stopped the service keeping the one that was running.
        val clockModel = ViewModelProvider(this)[ChessTimerViewModel::class.java].also { this.clockModel = it }
        lifecycleScope.launch {
            combine(clockModel.uiState, clockModel.settings) { state, settings -> backgroundClockOf(state, settings) }
                .collect { clock ->
                    if (BackgroundClockLink.clock.value != null && BackgroundClockLink.owner == System.identityHashCode(clockModel)) {
                        BackgroundClockLink.clock.value = clock
                    }
                }
        }

        enableEdgeToEdge()
        setContent {
            val timerViewModel: ChessTimerViewModel = viewModel()
            val settings by timerViewModel.settings.collectAsState()
            val gameHistory by timerViewModel.gameHistory.collectAsState()
            val customPresets by timerViewModel.customPresets.collectAsState()
            val isReady by timerViewModel.isReady.collectAsState()
            // The volume keys follow where the sounds go. With "Use media output" off the beeps play
            // as system sounds, and the keys still moved the media volume; the voice stays on media,
            // so the keys do too while it speaks.
            LaunchedEffect(settings.audioOutputMedia, settings.speaks()) {
                volumeControlStream = if (settings.audioOutputMedia || settings.speaks()) AudioManager.STREAM_MUSIC else AudioManager.STREAM_SYSTEM
            }
            val json = remember { Json { ignoreUnknownKeys = true } }
            val context = LocalContext.current
            // Said wherever the user is when the engine answers: on the clock at launch, or in the
            // settings as the switch is turned on. See voiceUnavailable.
            val noVoiceText = stringResource(R.string.toast_no_voice)
            LaunchedEffect(Unit) {
                timerViewModel.voiceUnavailable.collect { Toast.makeText(context, noVoiceText, Toast.LENGTH_LONG).show() }
            }
            // A long game started on a low battery, unplugged. A Toast: the game is already running,
            // and the warning must not stand between the players and the clock. See warnsOfLowBattery.
            // Read as a resource here, so that a change of language is followed (lint's
            // LocalContextGetResourceValueCall), and filled in with the charge when it comes.
            val lowBatteryText by rememberUpdatedState(stringResource(R.string.toast_low_battery))
            LaunchedEffect(Unit) {
                timerViewModel.lowBatteryAtStart.collect { percent ->
                    Toast.makeText(context, lowBatteryText.format(percent), Toast.LENGTH_LONG).show()
                }
            }
            // Hoisted: these fire from document-picker callbacks, outside composable scope.
            val backupOkText = stringResource(R.string.toast_backup_ok)
            val importOkText = stringResource(R.string.toast_import_ok)
            val importFailedText = stringResource(R.string.toast_import_failed)
            val exportOkText = stringResource(R.string.toast_export_ok)
            val exportFailedText = stringResource(R.string.toast_export_failed)
            val backupTooLargeText = stringResource(R.string.toast_backup_too_large)
            val exportTooLargeText = stringResource(R.string.toast_export_too_large)
            // Saveable: the choice is made before the picker opens and read when it returns, by
            // which time the activity may have been recreated.
            var shouldIncludeLogs by rememberSaveable { mutableStateOf(false) }
            // Held between the scan and the user's decision. A QR code is the one import that needs
            // no file and no picker -- framing it is the whole of the interaction -- so it is the
            // one that must not apply itself.
            val pendingImports: PendingImports = viewModel()
            var pendingScan by pendingImports::scan
            // The same for a picked file. JSON and ZIP imports used to apply the moment the picker
            // closed, so a mis-tap on a stale export replaced the settings and scoreboard with no
            // way back; only the QR code asked first.
            var pendingFileImport by pendingImports::file
            // A preset picked during a game, waiting for the same confirmation Reset asks for.
            var pendingPreset by pendingImports::gameChange

            val scope = rememberCoroutineScope()

            // A shortcut only applies once per launch. The ViewModel holds the id until its own
            // async load finishes, so this does not race the DataStore read.
            LaunchedEffect(Unit) {
                launchShortcutId?.let {
                    timerViewModel.applyShortcut(it)
                    PresetShortcuts.reportUsed(context, it)
                }
            }

            // Sharing the app copies the whole APK -- tens of megabytes -- into the cache, where the
            // share cannot delete it; a later launch reclaims it. See ApkShare.clearStale.
            LaunchedEffect(Unit) {
                withContext(Dispatchers.IO) {
                    runCatching { ApkShare.clearStale(context.cacheDir) }
                    runCatching { ZipBackupManager.clearStaleStaging(context.filesDir) }
                }
            }

            // Republish whenever the sources change: saving, renaming or deleting a preset moves
            // customPresets, and finishing a game moves gameHistory. Not before the stored state is
            // in: the first composition published from the empty lists -- the two built-ins alone --
            // and a process killed in that window left the launcher with nothing else.
            val historyLoaded by timerViewModel.isHistoryLoaded.collectAsState()
            val shortcutWords = timeControlWords()
            val gameGone = stringResource(R.string.game_shortcut_gone)
            LaunchedEffect(customPresets, gameHistory, historyLoaded, shortcutWords) {
                if (!historyLoaded) return@LaunchedEffect
                PresetShortcuts.publish(context, buildShortcutTargets(gameHistory, customPresets, words = shortcutWords))
                PresetShortcuts.disableGoneGames(context, gameHistory.map { "game:${it.startTime}" }.toSet(), gameGone)
            }

            // Force Screen Awake, Brightness & Fullscreen logic
            LaunchedEffect(settings.forceScreenOn, settings.forceFullBrightness, settings.fullscreenMode) {
                val window = (context as? Activity)?.window
                window?.let { w ->
                    if (settings.forceScreenOn) {
                        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }

                    val layoutParams = w.attributes
                    layoutParams.screenBrightness = if (settings.forceFullBrightness) 1.0f else -1.0f
                    w.attributes = layoutParams

                    val controller = WindowCompat.getInsetsController(w, w.decorView)
                    if (settings.fullscreenMode) {
                        controller.hide(WindowInsetsCompat.Type.systemBars())
                        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    } else {
                        controller.show(WindowInsetsCompat.Type.systemBars())
                    }
                }
            }

            val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
                uri?.let {
                    val includeLogs = shouldIncludeLogs
                    // Assembled off the main thread from the ViewModel, once its stored state is in;
                    // see exportSnapshot. It read the composition's copies, which are defaults until then.
                    // On the ViewModel's scope and with the application's resolver, as the imports
                    // are: on the screen's, a recreation while it wrote -- the theme changing, the
                    // phone turned -- cancelled it, the cancellation was taken for a failure, and
                    // the document was deleted with no message. One chosen to be overwritten was an
                    // earlier export, and it went with it.
                    val app = context.applicationContext
                    timerViewModel.viewModelScope.launch(Dispatchers.IO) {
                        // Whether this export opened the document for writing. A failure before then
                        // wrote nothing, and the document may be an earlier export the user chose to
                        // overwrite: removing it on every failure lost that one too.
                        var opened = false
                        val written = runCatching {
                            // Refused past what the import reads; see encodeSharePackage.
                            val bytes = encodeSharePackage(sharePackageOf(timerViewModel.exportSnapshot(), includeLogs))
                            opened = true
                            openEmptied(app, it)?.use { stream ->
                                stream.write(bytes)
                            } ?: error("No output stream for $it")
                        }
                        written.exceptionOrNull()?.let { e ->
                            // The app closed for good: not a failure, and nothing to tell anyone.
                            if (e is CancellationException) throw e
                            Log.w("MainActivity", "Failed to export settings file", e)
                            if (opened) deletePartialExport(app, it) else deleteIfEmpty(app, it)
                        }
                        withContext(Dispatchers.Main) {
                            Toast.makeText(
                                app,
                                when {
                                    written.isSuccess -> exportOkText
                                    written.exceptionOrNull() is ImportTooLargeException -> exportTooLargeText
                                    else -> exportFailedText
                                },
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                }
            }

            val mediaExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
                uri?.let {
                    // See the settings export: kept past the screen that asked for it.
                    val app = context.applicationContext
                    timerViewModel.viewModelScope.launch(Dispatchers.IO) {
                        // See the settings export: only a document this export opened is removed.
                        var opened = false
                        try {
                            // See exportSnapshot: the composition's copies are defaults until the load ends.
                            val snapshot = timerViewModel.exportSnapshot()
                            // Read from the store rather than from an Omni ViewModel, which need not
                            // exist yet and would hold the defaults until its own load finished.
                            // Every Omni edit is written there as it is made.
                            val omni = SettingsRepository(app).omniSettingsFlow.first()
                            val media = ZipBackupManager.mediaFilesToBackUp(app.filesDir, snapshot.settings.notebookNotes)
                            // Written straight to the destination. It used to be built in the cache
                            // and copied, and a provider returning no stream was reported as a
                            // successful backup.
                            opened = true
                            openEmptied(app, it)?.use { output ->
                                ZipBackupManager.writeFullBackup(
                                    output = output,
                                    settings = snapshot.settings,
                                    logs = snapshot.logs,
                                    scoreboard = snapshot.scoreboard,
                                    presets = snapshot.presets,
                                    omniSettings = omni,
                                    mediaFiles = media,
                                )
                            } ?: error("No output stream for $it")
                            withContext(Dispatchers.Main) {
                                Toast.makeText(app, backupOkText, Toast.LENGTH_SHORT).show()
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // The message used to be shown to the user; it is a Java exception
                            // string, always in English and rarely about anything they can act on.
                            Log.w("MainActivity", "Failed to export backup archive", e)
                            if (opened) deletePartialExport(app, it) else deleteIfEmpty(app, it)
                            withContext(Dispatchers.Main) {
                                Toast.makeText(app, if (e is ZipBackupTooLargeException) backupTooLargeText else exportFailedText, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            }

            val mediaImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                uri?.let {
                    // On the scope of what holds the import, not the screen's: the screen recreated
                    // while a large archive was read -- a tablet turned, the theme changing -- ended
                    // the read, and the import was gone with no question and no message.
                    pendingImports.viewModelScope.launch(Dispatchers.IO) {
                        try {
                            // Read from the picked file twice rather than copied to the cache first:
                            // with the notebook's videos in it, a copy could cost gigabytes of disk.
                            // Both passes bound what they decompress, and the second writes only the
                            // media the first pass's notes name.
                            // The application's resolver: this is kept past the activity that picked the file.
                            val resolver = context.applicationContext.contentResolver
                            val open = { resolver.openInputStream(it) ?: error("No input stream for $it") }
                            val pkg = ZipBackupManager.extractBackup(open)
                            // Validated, not applied: the media pass and the import itself wait for
                            // the confirmation below.
                            withContext(Dispatchers.Main) { pendingFileImport = PendingFileImport(pkg, archive = open) }
                        } catch (e: CancellationException) {
                            // The activity gone for good: not a file that failed.
                            throw e
                        } catch (e: Exception) {
                            Log.w("MainActivity", "Failed to import backup archive", e)
                            withContext(Dispatchers.Main) {
                                Toast.makeText(context.applicationContext, importFailedText, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            }

            val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                uri?.let {
                    // Every outcome here used to be silent. An unreadable file, a format neither
                    // parser recognised, a provider that handed back no stream at all: each was a
                    // log line and nothing more, so the picker closed and the screen sat unchanged,
                    // with no way to tell a refused file from one that imported settings identical
                    // to the current ones. Success said nothing either, which the backup import
                    // three lambdas up has always done.
                    // On the import's own scope, as the archive is read; see there.
                    pendingImports.viewModelScope.launch(Dispatchers.IO) {
                        // Reading and parsing happen here rather than on the main thread. The size is
                        // bounded, but the stream can belong to a cloud provider, which makes the
                        // read as slow as the network behind it.
                        val parsed = runCatching {
                            val content = context.applicationContext.contentResolver.openInputStream(it)?.use { stream ->
                                // Bounded: readText() would pull a file of any size straight into the heap.
                                readImportText(stream)
                            } ?: error("No input stream for $it")
                            decodeSharePackage(content)
                        }
                        parsed.exceptionOrNull()?.let { e ->
                            Log.w("MainActivity", "Failed to import settings file", e)
                        }
                        withContext(Dispatchers.Main) {
                            // A readable file waits for the confirmation; only a refusal is reported
                            // straight away.
                            parsed.getOrNull()?.let { pkg -> pendingFileImport = PendingFileImport(pkg, archive = null) }
                            if (parsed.isFailure) Toast.makeText(context.applicationContext, importFailedText, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            
            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    // A recreation is not leaving the app: from 600 dp Android ignores the portrait
                    // lock, and turning a tablet or a foldable, or changing the theme, paused the game.
                    if (event == Lifecycle.Event.ON_PAUSE && !isChangingConfigurations) {
                        if (settings.pauseOnBackground) {
                            timerViewModel.pause()
                        } else if (settings.runsInBackground()) {
                            val chess = backgroundClockOf(timerViewModel.uiState.value, settings)
                            // The chess game if one runs; otherwise an Omni session, which runs only
                            // with its own screen up and the chess clock behind it paused.
                            if (chess != null) BackgroundClockService.start(this@MainActivity, timerViewModel, chess) { timerViewModel.pause() }
                            else omniModel?.let { keepOmniInBackground(it) }
                        }
                    }
                    // In front again: the clock is on the screen, and the notification goes.
                    if (event == Lifecycle.Event.ON_RESUME) stopKeeping(timerViewModel)
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                }
            }

            val isDarkTheme = when (settings.themeMode) {
                AppThemeMode.LIGHT -> false
                AppThemeMode.DARK, AppThemeMode.BLACK -> true
                AppThemeMode.AUTO -> androidx.compose.foundation.isSystemInDarkTheme()
            }

            val navigationState = rememberNavigationState(
                startRoute = Route.Timer,
                topLevelRoutes = setOf(Route.Timer),
            )
            val navigator = remember { Navigator(navigationState) }
            // With the navigator and the context of this composition, whichever one asked.
            val applyGameChange: (PendingGameChange) -> Unit = { change ->
                when (change) {
                    is PendingGameChange.Shortcut -> {
                        timerViewModel.applyShortcut(change.id)
                        PresetShortcuts.reportUsed(context, change.id)
                        while (navigator.goBack()) Unit
                    }
                    is PendingGameChange.Settings -> timerViewModel.updateSettings(change.settings)
                    is PendingGameChange.Preset -> {
                        timerViewModel.updateSettings(
                            applyPresetTimeControl(
                                timerViewModel.settings.value, change.set,
                                keepFlagBehavior = change.builtIn != null && builtInKeepsFlagBehavior(change.builtIn.setsFlagBehavior),
                                keepFirstMoveBonus = change.builtIn != null,
                                keepTable = change.builtIn != null,
                            ),
                            change.states,
                            newGame = true,
                        )
                        navigator.goBack()
                    }
                }
            }

            // A shortcut tapped with the app open. It starts a new game, so with one in play it asks
            // what a preset asks; and it shows the clock, wherever the app had been left.
            val shortcutAsked = laterShortcut.value
            LaunchedEffect(shortcutAsked) {
                val id = shortcutAsked ?: return@LaunchedEffect
                laterShortcut.value = null
                if (timerViewModel.settings.value.confirmReset && timerViewModel.uiState.value.activePlayer != null) pendingPreset = PendingGameChange.Shortcut(id)
                else applyGameChange(PendingGameChange.Shortcut(id))
            }

            // Back on the clock -- the root, where there is nothing to go back to -- leaves the app on
            // a second press within two seconds; the first says so. It did nothing at all, however
            // often it was pressed. Two presses, because the clock is held in the hands during a game
            // and one stray press must not take the players out of it. The app goes to the
            // background, as Android sends a root activity there itself, so the game is kept.
            var lastRootBackAt by remember { mutableLongStateOf(0L) }
            val pressBackAgainText = stringResource(R.string.back_press_again_to_exit)
            BackHandler {
                if (!navigator.goBack()) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - lastRootBackAt < DOUBLE_BACK_WINDOW_MS) {
                        lastRootBackAt = 0L
                        moveTaskToBack(true)
                    } else {
                        lastRootBackAt = now
                        android.widget.Toast.makeText(context, pressBackAgainText, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }

            MasterClockTheme(
                darkTheme = isDarkTheme,
                eInkDarkMode = settings.eInkDarkMode,
                appColors = settings.appColors,
                pureBlack = settings.themeMode == AppThemeMode.BLACK,
                appFont = settings.appFont,
            ) {
                // The keyboard takes its room from the bottom of every screen, which is then laid out in
                // what is left. Nothing said so, and Android slid the whole window up to keep the cursor
                // in view: on a short phone a text note's title bar was drawn over the status bar and
                // its first row of buttons left the screen, where the notebook's own tests could not
                // find them. The whole of the keyboard's height, navigation bar included: taking it here
                // uses up the bar's own inset for the screens below, which would else keep clear of it
                // a second time -- and taken less the bar, they kept clear of nothing and ran under.
                Surface(
                    modifier = Modifier.fillMaxSize().imePadding(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    val entryProvider = entryProvider<NavKey> {
                        entry<Route.Timer> { _ ->
                            TimerScreen(
                                viewModel = timerViewModel,
                                onSettingsClick = { 
                                    navigator.navigate(Route.Settings("MODES")) 
                                },
                                onPresetsClick = { 
                                    navigator.navigate(Route.Presets) 
                                }
                            )
                        }
                        entry<Route.Settings> { route ->
                            // The tab is this screen's own state and not a route of its own. As a
                            // route, each tab was a new navigation entry: the whole screen, bars
                            // and all, was thrown away and built again at every tab, behind the
                            // 700 ms fade navigation gives a change of screen. The route names the
                            // tab the screen opens on, and that is all it does.
                            //
                            // The name and not the enum: what is saved comes back across a process
                            // death, possibly into a version that no longer has that tab, and
                            // fromRoute is what answers that with Modes instead of a crash.
                            var categoryName by rememberSaveable(route) { mutableStateOf(route.category) }
                            SettingsScreen(
                                viewModel = timerViewModel,
                                currentSettings = settings,
                                category = SettingsCategory.fromRoute(categoryName),
                                // A game in play asks first, as a preset does.
                                onSettingsChanged = { new ->
                                    val current = timerViewModel.settings.value
                                    if (current.confirmReset && timerViewModel.hasGameAtStake() && settingsEndTheGame(current, new)) {
                                        pendingPreset = PendingGameChange.Settings(new)
                                    } else timerViewModel.updateSettings(new)
                                },
                                onClearLogs = { timerViewModel.clearAllLogs() },
                                onResetSettings = { timerViewModel.resetAllSettings() },
                                onExportSettings = { includeLogs -> 
                                    shouldIncludeLogs = includeLogs
                                    exportLauncher.launchOrSay(context, "master_clock_settings.json")
                                },
                                onExportMedia = { mediaExportLauncher.launchOrSay(context, "master_clock_full_backup.zip") },
                                onImportSettings = { importLauncher.launchOrSay(context, arrayOf("application/json")) },
                                onImportMedia = { mediaImportLauncher.launchOrSay(context, arrayOf("application/zip")) },
                                onShareSettings = { includeLogs, useQr ->
                                    if (useQr) {
                                        val pkg = SharePackage(settings = settings.copy(notebookNotes = emptyList()), logs = null, scoreboard = null).forSomeoneElse()
                                        val shareJson = json.encodeToString(pkg)
                                        navigator.navigate(Route.QRShare(shareJson))
                                    } else {
                                        // As the file export does it, off the main thread and with its
                                        // limit. Encoding a long history froze the screen, and the file
                                        // handed over could be one no import would read. From the
                                        // ViewModel as well: the composition's copies are empty until
                                        // the stored state is in, so a share could go out without games.
                                        scope.launch(Dispatchers.IO) {
                                            val shared = runCatching {
                                                // Refused past what the import reads; see encodeSharePackage.
                                                val bytes = encodeSharePackage(sharePackageOf(timerViewModel.exportSnapshot(), includeLogs).forSomeoneElse())
                                                val chooser = shareChooser(context, bytes)
                                                withContext(Dispatchers.Main) { context.startActivity(chooser) }
                                            }
                                            // A failed share, the cache unwritable or no app able to take
                                            // the file, must not look like a tap that did nothing.
                                            shared.exceptionOrNull()?.let { e ->
                                                Log.e("MainActivity", "Failed to share settings", e)
                                                withContext(Dispatchers.Main) {
                                                    Toast.makeText(
                                                        context,
                                                        if (e is ImportTooLargeException) exportTooLargeText else exportFailedText,
                                                        Toast.LENGTH_LONG,
                                                    ).show()
                                                }
                                            }
                                        }
                                    }
                                },
                                onToolClick = { routeToNavigate -> navigator.navigate(routeToNavigate) },
                                onBackClick = { 
                                    navigator.goBack() 
                                },
                                onCategoryChanged = { newCat -> categoryName = newCat.name }
                            )
                        }
                        entry<Route.CoinToss> { _ -> CoinTossScreen(onBack = { navigator.goBack() }) }
                        entry<Route.DiceRoll> { _ -> DiceRollScreen(onBack = { navigator.goBack() }) }
                        entry<Route.ShortStraw> { _ -> ShortStrawScreen(onBack = { navigator.goBack() }) }
                        entry<Route.RandomCard> { _ -> RandomCardScreen(onBack = { navigator.goBack() }) }
                        entry<Route.Scoreboard> { _ -> ScoreboardScreen(viewModel = timerViewModel, onBack = { navigator.goBack() }) }
                        entry<Route.Notebook> { _ -> NotebookScreen(viewModel = timerViewModel, onBack = { navigator.goBack() }) }
                        entry<Route.StopPrecision> { _ -> StopPrecisionScreen(onBack = { navigator.goBack() }) }
                        entry<Route.BlindfoldTrainer> { _ -> BlindfoldTrainerScreen(onBack = { navigator.goBack() }) }
                        entry<Route.KnightPath> { _ -> KnightPathScreen(onBack = { navigator.goBack() }) }
                        entry<Route.NameSquare> { _ -> NameSquareScreen(onBack = { navigator.goBack() }) }
                        entry<Route.Chess960> { _ -> Chess960Screen(onBack = { navigator.goBack() }) }
                        entry<Route.Statistics> { _ ->
                            StatisticsScreen(
                                history = timerViewModel.gameHistory.collectAsState().value,
                                historyLoaded = historyLoaded,
                                timePadding = settings.effectiveTimePadding(),
                                onBack = { navigator.goBack() }
                            )
                        }
                        entry<Route.GameLogs> { _ ->
                            GameLogsScreen(
                                history = timerViewModel.gameHistory.collectAsState().value,
                                historyLoaded = historyLoaded,
                                timePadding = settings.effectiveTimePadding(),
                                onBack = { navigator.goBack() }
                            )
                        }
                        entry<Route.BluetoothBoard> { _ ->
                            BluetoothBoardScreen(
                                viewModel = timerViewModel,
                                onBack = { navigator.goBack() }
                            )
                        }
                        entry<Route.Rules> { _ -> RulesScreen(onBack = { navigator.goBack() }) }
                        entry<Route.ModeGuide> { _ -> ModeGuideScreen(onBack = { navigator.goBack() }) }
                        entry<Route.QRShare> { route -> QRShareScreen(data = route.payload, onBack = { navigator.goBack() }) }
                        entry<Route.QRReceive> { _ ->
                            QRReceiveScreen(
                                onResult = { scanResult ->
                                    // Decoded here, applied only if the user says so. Pointing the
                                    // camera at a code used to be consent: whatever it carried
                                    // replaced the settings and added its logs and scoreboard
                                    // immediately, and a code on a poster or a table works as well
                                    // as one on a friend's screen.
                                    // Through the same reader as a file: decoded straight into a
                                    // SharePackage, any {"settings": {...}} from another app came
                                    // through as factory settings, and a legacy bare-settings code
                                    // was refused outright.
                                    val parsed = runCatching { decodeSharePackage(scanResult) }
                                    parsed.exceptionOrNull()?.let { e ->
                                        Log.w("MainActivity", "Failed to read scanned QR share package", e)
                                    }
                                    // This callback is delivered on the ImageAnalysis executor, not
                                    // the main thread. The navigation and the state write were
                                    // already happening there; a Toast would have thrown outright,
                                    // since it needs a prepared Looper.
                                    scope.launch {
                                        // Only from a scanner still on show: Back pressed as the code
                                        // was read had closed it, and this closed the screen behind it
                                        // too. A scan left that way is one the user walked away from,
                                        // and neither its dialog nor its error follows them out.
                                        if (!navigator.close<Route.QRReceive>()) return@launch
                                        pendingScan = parsed.getOrNull()
                                        if (parsed.isFailure) {
                                            Toast.makeText(context, importFailedText, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                onBack = { navigator.goBack() }
                            )
                        }
                        entry<Route.Presets> { _ ->
                            // Hoisted: the delete callback is not composable scope.
                            val shortcutDeleted = stringResource(R.string.preset_shortcut_deleted)
                            PresetsScreen(
                                history = timerViewModel.gameHistory.collectAsState().value,
                                historyLoaded = historyLoaded,
                                customPresets = timerViewModel.customPresets.collectAsState().value,
                                // Only the time control is taken from a preset. The built-in ones
                                // are each a fresh ChessClockSettings() with a field or two
                                // overridden, so applying them wholesale used to reset the user's
                                // colours, sounds and other preferences on every tap.
                                // A built-in keeps the player's flag behaviour, unless it is about it,
                                // and first-move bonus; see applyPresetTimeControl. Every preset
                                // starts a game, even one matching the clock's.
                                onPresetSelected = { set, states, builtIn ->
                                    val change = PendingGameChange.Preset(set, states, builtIn)
                                    // A preset ends the game on the clock, as Reset does, and asks
                                    // first when Reset would: one brush of a tile in the grid ended
                                    // a paused game and its autosave, with no way back. And when a
                                    // game waits behind Resume, as a settings change asks: a tile
                                    // was the one way left to delete that game with nothing said.
                                    if (timerViewModel.settings.value.confirmReset && timerViewModel.hasGameAtStake()) pendingPreset = change
                                    else applyGameChange(change)
                                },
                                onSavePreset = { timerViewModel.saveCurrentAsPreset(it) },
                                onRenamePreset = { id, name -> timerViewModel.renamePreset(id, name) },
                                onDeletePreset = {
                                    timerViewModel.deletePreset(it)
                                    // A shortcut pinned to the home screen outlives the dynamic list;
                                    // left enabled it opened the app and did nothing.
                                    PresetShortcuts.disable(context, "preset:$it", shortcutDeleted)
                                },
                                onStatisticsClick = { navigator.navigate(Route.Statistics) },
                                onBack = { navigator.goBack() }
                            )
                        }
                        entry<Route.OmniTimer> { _ ->
                            // Built here rather than beside the clock's ViewModel, so it exists
                            // only once this screen is actually opened. Held at the top of
                            // setContent it was created on every launch of every flavour, and its
                            // init allocates a second SoundPool, decodes four samples into it and
                            // starts a settings collector that lives as long as the process --
                            // in Mini, where FlavorConfig.hasOmni() is false and there is no way to
                            // reach this route at all.
                            val omniViewModel: OmniTimerViewModel = viewModel()
                            SideEffect { omniModel = omniViewModel }
                            OmniTimerScreen(
                                viewModel = omniViewModel,
                                pauseOnBackground = settings.pauseOnBackground,
                                onBack = { navigator.goBack() }
                            )
                        }
                    }

                    // Nothing to tap until the stored state is in; see ChessTimerViewModel.isReady.
                    if (isReady) {
                        NavDisplay(
                            entries = navigationState.toEntries(entryProvider),
                            onBack = { navigator.goBack() }
                        )
                    }

                    // Outside the scanner's navigation entry on purpose: the screen is left as soon
                    // as a code is read, so a dialog belonging to it would be torn down with it.
                    pendingScan?.let { scanned ->
                        AlertDialog(
                            onDismissRequest = { pendingScan = null },
                            title = { Text(stringResource(R.string.qr_confirm_title)) },
                            text = {
                                Text(listOfNotNull(
                                    stringResource(R.string.qr_confirm_message),
                                    stringResource(R.string.confirm_also_ends_game).takeIf { timerViewModel.wouldEndAGame(scanned.settings) },
                                ).joinToString("\n\n"))
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    pendingScan = null
                                    timerViewModel.updateSettings(
                                        newSettings = scanned.settings,
                                        logsToImport = scanned.logs,
                                        scoreboardToImport = scanned.scoreboard,
                                        isImport = true
                                    )
                                    Toast.makeText(context, importOkText, Toast.LENGTH_SHORT).show()
                                }) { Text(stringResource(R.string.qr_confirm_apply)) }
                            },
                            dismissButton = {
                                TextButton(onClick = { pendingScan = null }) {
                                    Text(stringResource(R.string.common_cancel))
                                }
                            },
                        )
                    }

                    pendingPreset?.let { change ->
                        val noGameOnTheClock = timerViewModel.uiState.collectAsState().value.activePlayer == null
                        AlertDialog(
                            onDismissRequest = { pendingPreset = null },
                            // The game it is about. Asked with no clock running, it is the one
                            // waiting behind Resume: "End the current game? The current state
                            // will be lost" over a clock with no game on it named nothing.
                            title = { Text(stringResource(if (noGameOnTheClock) R.string.preset_end_waiting_game_title else R.string.preset_end_game_title)) },
                            text = { Text(stringResource(if (noGameOnTheClock) R.string.preset_end_waiting_game_message else R.string.timer_reset_message)) },
                            confirmButton = {
                                TextButton(onClick = { pendingPreset = null; applyGameChange(change) }) { Text(stringResource(R.string.preset_end_game_confirm)) }
                            },
                            dismissButton = {
                                TextButton(onClick = { pendingPreset = null }) { Text(stringResource(R.string.common_cancel)) }
                            },
                        )
                    }

                    pendingFileImport?.let { pending ->
                        AlertDialog(
                            onDismissRequest = { pendingFileImport = null },
                            title = { Text(stringResource(R.string.import_confirm_title)) },
                            text = {
                                Text(listOfNotNull(
                                    stringResource(R.string.import_confirm_message),
                                    stringResource(R.string.confirm_also_ends_game).takeIf { timerViewModel.wouldEndAGame(pending.pkg.settings) },
                                ).joinToString("\n\n"))
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    pendingFileImport = null
                                    val pkg = pending.pkg
                                    val appContext = context.applicationContext
                                    // Asked for only by a backup that holds an Omni session: asked for
                                    // at every import, a settings file built the Omni clock, and its
                                    // sounds with it, for nothing to be given to it.
                                    val omniToRestore = pkg.omniSettings.takeIf { pending.archive != null }
                                    val omniModel = omniToRestore?.let { ViewModelProvider(this@MainActivity)[OmniTimerViewModel::class.java] }
                                    // On the ViewModel's scope, which a recreation does not cancel. The
                                    // screen's was: a tablet turned or the theme changed mid-restore
                                    // abandoned it, unannounced, with media already in place and none
                                    // of the notes that point at them.
                                    timerViewModel.viewModelScope.launch(Dispatchers.IO) {
                                        try {
                                            // A backup's media is written only now, once the user
                                            // has said yes.
                                            pending.archive?.let { open ->
                                                ZipBackupManager.restoreMedia(
                                                    open = open,
                                                    destinations = ZipBackupManager.restoreDestinations(appContext.filesDir, timerViewModel.settings.value.notebookNotes, pkg.settings.notebookNotes),
                                                    stagingDir = ZipBackupManager.newStagingDir(appContext.filesDir),
                                                )
                                            }
                                            withContext(Dispatchers.Main) {
                                                timerViewModel.updateSettings(
                                                    newSettings = pkg.settings,
                                                    logsToImport = pkg.logs,
                                                    scoreboardToImport = pkg.scoreboard,
                                                    // Only a backup carries these; a settings file's
                                                    // are ignored, as they always were.
                                                    presetsToImport = if (pending.archive != null) pkg.customPresets else null,
                                                    isImport = true,
                                                    // A full backup is the user's own history coming back.
                                                    isRestore = pending.archive != null,
                                                )
                                                // The Omni ViewModel is activity-scoped like this
                                                // one, so this is the instance its screens use.
                                                if (omniToRestore != null) omniModel?.restoreOmniSettings(omniToRestore)
                                                Toast.makeText(appContext, importOkText, Toast.LENGTH_SHORT).show()
                                            }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            Log.w("MainActivity", "Failed to import file", e)
                                            withContext(Dispatchers.Main) {
                                                Toast.makeText(appContext, importFailedText, Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    }
                                }) { Text(stringResource(R.string.import_confirm_action)) }
                            },
                            dismissButton = {
                                TextButton(onClick = { pendingFileImport = null }) {
                                    Text(stringResource(R.string.common_cancel))
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    /**
     * The document an export is written to, emptied first.
     *
     * Opened as "wt" and not the default: since Android 10 a plain "w" keeps what the file held past
     * the new bytes. An export written over a longer one, which the picker offers, was the new
     * settings followed by the tail of the old -- "Export successful", and a file no import can
     * read -- and a backup kept a second central directory. A provider that knows no "wt" is opened
     * as before rather than refused.
     */
    private fun openEmptied(context: Context, uri: android.net.Uri): java.io.OutputStream? =
        runCatching { context.contentResolver.openOutputStream(uri, "wt") }.getOrNull()
            ?: context.contentResolver.openOutputStream(uri)

    /**
     * Removes what a failed export left at the destination the user picked: the document exists from
     * the moment the picker returns, and a backup refused part-way sat there half-written, looking
     * like a backup.
     */
    private fun deletePartialExport(context: Context, uri: android.net.Uri) {
        val deleted = runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri) }.getOrDefault(false)
        // A provider that cannot delete keeps the file, and closing the archive on the failure wrote
        // it whole: a backup missing its later entries, which then restored as "Import successful".
        // Emptied, it is refused as what it is.
        if (!deleted) runCatching { context.contentResolver.openOutputStream(uri, "wt")?.close() }
    }

    /**
     * Removes the document the picker created for an export that failed before writing, if it is
     * still empty: left, it sat in the folder as a 0-byte file. One with content is an earlier export
     * the user chose to overwrite, and is kept.
     */
    private fun deleteIfEmpty(context: Context, uri: android.net.Uri) {
        val size = runCatching { context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull()
        if (size == 0L) runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri) }
    }

    /** Writes [bytes] where a share can read them and returns the chooser. Writes a file, so not on the main thread. */
    private fun shareChooser(context: Context, bytes: ByteArray): Intent {
        val cacheDir = File(context.cacheDir, "shares")
        if (!cacheDir.exists()) cacheDir.mkdirs()
        // Every share used to write the same path, and a read grant lives as long as the task
        // that received it. So a target still holding the URI from an earlier share -- settings
        // only, say -- could read whatever the next one put there, which may include the game
        // history and text notes it was never given.
        //
        // A directory per share gives each its own URI and keeps the filename meaningful to
        // whoever receives it. The previous ones go at the same time: they are a cleartext copy
        // of the user's configuration sitting in the cache with nothing to remove them.
        cacheDir.listFiles()?.filter { it.isDirectory && it.name.startsWith("config-") }
            ?.forEach { it.deleteRecursively() }
        val shareDir = File(cacheDir, "config-${java.util.UUID.randomUUID()}").apply { mkdirs() }
        val shareFile = File(shareDir, "master_clock_config.json")
        FileOutputStream(shareFile).use { it.write(bytes) }

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", shareFile)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(intent, context.getString(R.string.share_settings))
    }
}

/** How soon a second Back on the clock must follow the first to leave the app. */
private const val DOUBLE_BACK_WINDOW_MS = 2_000L
