package com.masterclock.app.ui.screens

import com.masterclock.app.ui.theme.LocalClockFontFamily
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.layout.layout
import androidx.activity.ComponentActivity
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.masterclock.app.R
import com.masterclock.app.logic.*
import com.masterclock.app.ui.theme.MasterClockTheme
import kotlinx.coroutines.flow.collectLatest
import java.util.Locale

@Composable
fun TimerScreen(
    viewModel: ChessTimerViewModel,
    onSettingsClick: () -> Unit,
    onPresetsClick: () -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    // Saved across a recreation -- a tablet turning, which ignores the portrait lock, or the theme
    // changing -- which closed them as if Cancel had been pressed.
    var showResetDialog by rememberSaveable { mutableStateOf(value = false) }
    var showRerollDialog by rememberSaveable { mutableStateOf(value = false) }
    var showRestoreDialog by rememberSaveable { mutableStateOf(value = false) }
    // Berserk halves a clock and cannot be taken back, and its button sits on the face its player
    // presses to move: a press meant for the clock, a little off, cost half the game's time.
    // Who asked, and which way their face is turned: the question is theirs, and in the default layout
    // player 1's face is upside down. Turned with the clock as Reset's is, it read the right way up for
    // the opponent and upside down for the one deciding.
    var berserkAsked by rememberSaveable { mutableStateOf<Pair<Int, Float>?>(null) }
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val showPresets = remember { FlavorConfig.hasPresets() }
    val showArbitre = remember { FlavorConfig.hasArbitre() }

    val iconRotation by animateFloatAsState(
        targetValue = when (settings.clockOrientation) {
            ClockOrientation.HORIZONTAL_LEFT -> 90f
            ClockOrientation.HORIZONTAL_RIGHT -> -90f
            else -> 0f
        },
        animationSpec = tween(durationMillis = 600, easing = FastOutSlowInEasing),
        label = "iconRotation"
    )

    val activity = context as? ComponentActivity
    
    val activePlayerState = remember(state.activePlayer, state.players) {
        state.activePlayer?.let { state.players.getOrNull(it - 1) }
    }
    
    val activeSettings = state.activePlayer?.let { idx ->
        if (settings.differentSettingsPerPlayer) when (idx) { 1 -> settings.p1Custom; 2 -> settings.p2Custom; 3 -> settings.p3Custom; 4 -> settings.p4Custom; else -> settings.main } else settings.main
    }
    val activeMode = activeSettings?.mode
    // The time the countdown beeps count down -- the shared clock in CHRONO and PHASES, the clock that
    // runs out first in Global; see countdownTimeMs.
    // Nothing during the pause between phases, which no beep counts down: it buzzed 3-2-1.
    val secondsLeft = activePlayerState?.takeUnless { it.isInInterPhasePause }?.let { p -> activeMode?.let { countdownTimeMs(state, p, it) / 1000 } } ?: -1L
    
    val isGlobalMode = remember(settings.main.mode) {
        settings.main.mode == TimerMode.PHASES
    }
    
    // Shared (Auto) has no one player on the clock to give the bigger side to; see runsForAll. Nor
    // has a CHRONO run for the table, whose Play makes player 1 nominally active: their half grew,
    // and the control bar moved, for a clock that is everyone's.
    val tableChrono = settings.main.mode.name.startsWith("CHRONO") && settings.isOneForAll
    val growsActiveSide = settings.activePlayerSideBigger && !isGlobalMode && settings.main.mode != TimerMode.MOVE_TIMER_SHARED && !tableChrono
    val p1Weight by animateFloatAsState(
        targetValue = if (growsActiveSide && (state.activePlayer == 1)) 1.5f else 1f,
        label = "p1Weight",
        animationSpec = spring(stiffness = Spring.StiffnessLow)
    )
    val p2Weight by animateFloatAsState(
        targetValue = if (growsActiveSide && (state.activePlayer == 2)) 1.5f else 1f,
        label = "p2Weight",
        animationSpec = spring(stiffness = Spring.StiffnessLow)
    )

    // The haptic countdown is one more way to read a clock, so Hidden mode does without it; and a
    // clock counting up has no countdown to give. Nor has one already out: under NEGATIVE and
    // REVERSE the face goes on to show the overrun, and its first ten seconds buzzed as a countdown.
    val noCountdown = activeMode == TimerMode.HIDDEN || activeMode == TimerMode.CHRONO_COUNTUP || activePlayerState?.isOutOfTime == true

    LaunchedEffect(secondsLeft, state.activePlayer, state.isPaused) {
        if (!state.isPaused && !noCountdown && secondsLeft in 1L..10L) {
            val hapticThreshold = when(settings.hapticCountdownThreshold) {
                BeepCountdownThreshold.THREE_SEC -> 3L
                BeepCountdownThreshold.TEN_SEC -> 10L
                else -> 0L
            }
            if (secondsLeft <= hapticThreshold) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
        }
    }

    LaunchedEffect(settings.forceScreenOn) {
        if (settings.forceScreenOn) activity?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else activity?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    // Out of a screen reader's reach under a question, as it is out of a finger's.
    // The question of Resume stands only while there are clocks kept. It is saved across the app
    // being killed and they are not; hidden then but still counted here, it took the whole clock
    // away from TalkBack with nothing on screen to dismiss, and stood again by itself at the
    // arbiter's next Save. Dropped, so that neither happens.
    val keptToRestore = viewModel.hasKeptClocks.collectAsState().value
    LaunchedEffect(keptToRestore) { if (!keptToRestore) showRestoreDialog = false }
    // The game the app was closed on, offered at this launch. Only over a clock nobody has started,
    // and only while the save is there: a Reset or a new mode ends that game, and the question with it.
    // The game waiting behind the arbiter's Resume, with nothing of it on the screen. Reset and a
    // re-roll end it as they end one in play, and asked only about that one: a press on Reset over
    // a fresh clock, which shows nothing happening, deleted it without a word.
    val savedGameWaiting = viewModel.hasSavedClock.collectAsState().value && state.activePlayer == null &&
        FlavorConfig.savesGameInPlay()
    val offeringSavedGame = viewModel.savedGameOffered.collectAsState().value && savedGameWaiting
    // A game started instead is the answer: the question does not come back at its Reset.
    LaunchedEffect(state.activePlayer != null) { if (state.activePlayer != null) viewModel.declineSavedGame() }
    // A question left open when Android closed the app is saved and comes back, over a clock it was
    // not asked of: it stood on top of the offer, and its Reset deleted the very game being offered.
    LaunchedEffect(offeringSavedGame) {
        if (offeringSavedGame) {
            showResetDialog = false
            showRerollDialog = false
            berserkAsked = null
        }
    }
    val askingFirst = showResetDialog || (showRestoreDialog && keptToRestore) || showRerollDialog || berserkAsked != null || offeringSavedGame
    Box(modifier = Modifier.fillMaxSize().then(if (askingFirst) Modifier.clearAndSetSemantics {} else Modifier)) {
        ClockAnnouncer(
            state,
            settings.flagBehavior,
            if (isGlobalMode) phaseLabel(settings.main, state.players[0]) else null,
            if (activeMode == TimerMode.FIDE_PERIODS && activeSettings != null && activePlayerState != null) fidePeriodLabel(activeSettings, activePlayerState) else null,
            tableClock = tableChrono,
        )

        // PlayerButton gives the press its haptic. The layouts for two players and for PHASES gave it
        // again from out here, so those presses buzzed twice where three and four players' buzzed once.
        if (isGlobalMode) {
            Box(Modifier.fillMaxSize()) {
                PlayerButton(Modifier.fillMaxSize(), state, 1, settings, contentRotation = iconRotation, onBerserk = { berserkAsked = 1 to iconRotation }) { 
                    viewModel.startOrSwitch(1) 
                }
            }
        } else {
            val playersCount = settings.numberOfPlayers.coerceIn(2, 4)
            val mapping = if (settings.playerMapping.size < 4) listOf(1, 2, 3, 4) else settings.playerMapping
            
            when {
                playersCount == 2 -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        val p1Rotation = when (settings.clockOrientation) {
                            ClockOrientation.HORIZONTAL_LEFT -> 90f
                            ClockOrientation.HORIZONTAL_RIGHT -> -90f
                            else -> 180f
                        }
                        PlayerButton(Modifier.weight(p1Weight), state, 1, settings, contentRotation = p1Rotation, onBerserk = { berserkAsked = 1 to p1Rotation }) { 
                            viewModel.startOrSwitch(1) 
                        }

                        val p2Rotation = when (settings.clockOrientation) {
                            ClockOrientation.HORIZONTAL_LEFT -> 90f
                            ClockOrientation.HORIZONTAL_RIGHT -> -90f
                            else -> 0f
                        }
                        PlayerButton(Modifier.weight(p2Weight), state, 2, settings, contentRotation = p2Rotation, onBerserk = { berserkAsked = 2 to p2Rotation }) { 
                            viewModel.startOrSwitch(2) 
                        }
                    }
                }
                playersCount == 3 -> {
                    val p1 = mapping.getOrElse(0) { 1 }
                    val p2 = mapping.getOrElse(1) { 2 }
                    val p3 = mapping.getOrElse(2) { 3 }
                    val isBalanced = settings.multiPlayerLayout == MultiPlayerLayout.BALANCED
                    Column(Modifier.fillMaxSize()) {
                        if (isBalanced) {
                            val p1Rot = when (settings.clockOrientation) {
                                ClockOrientation.HORIZONTAL_LEFT -> 90f
                                ClockOrientation.HORIZONTAL_RIGHT -> -90f
                                else -> 180f
                            }
                            PlayerButton(Modifier.weight(1f), state, p1, settings, contentRotation = p1Rot, onBerserk = { berserkAsked = p1 to p1Rot }) { viewModel.startOrSwitch(p1) }
                            Row(Modifier.weight(1f)) {
                                PlayerButton(Modifier.weight(1f), state, p2, settings, contentRotation = iconRotation, onBerserk = { berserkAsked = p2 to iconRotation }) { viewModel.startOrSwitch(p2) }
                                PlayerButton(Modifier.weight(1f), state, p3, settings, contentRotation = iconRotation, onBerserk = { berserkAsked = p3 to iconRotation }) { viewModel.startOrSwitch(p3) }
                            }
                        } else {
                            Row(Modifier.weight(1f)) {
                                val topRot = when (settings.clockOrientation) {
                                    ClockOrientation.HORIZONTAL_LEFT -> 90f
                                    ClockOrientation.HORIZONTAL_RIGHT -> -90f
                                    else -> 180f
                                }
                                PlayerButton(Modifier.weight(1f), state, p1, settings, contentRotation = topRot, onBerserk = { berserkAsked = p1 to topRot }) { viewModel.startOrSwitch(p1) }
                                PlayerButton(Modifier.weight(1f), state, p2, settings, contentRotation = topRot, onBerserk = { berserkAsked = p2 to topRot }) { viewModel.startOrSwitch(p2) }
                            }
                            PlayerButton(Modifier.weight(1f), state, p3, settings, contentRotation = iconRotation, onBerserk = { berserkAsked = p3 to iconRotation }) { viewModel.startOrSwitch(p3) }
                        }
                    }
                }
                playersCount == 4 -> {
                    val p1 = mapping.getOrElse(0) { 1 }
                    val p2 = mapping.getOrElse(1) { 2 }
                    val p3 = mapping.getOrElse(2) { 3 }
                    val p4 = mapping.getOrElse(3) { 4 }
                    val topRot = when (settings.clockOrientation) {
                        ClockOrientation.HORIZONTAL_LEFT -> 90f
                        ClockOrientation.HORIZONTAL_RIGHT -> -90f
                        else -> 180f
                    }
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.weight(1f)) {
                            PlayerButton(Modifier.weight(1f), state, p1, settings, contentRotation = topRot, onBerserk = { berserkAsked = p1 to topRot }) { viewModel.startOrSwitch(p1) }
                            PlayerButton(Modifier.weight(1f), state, p2, settings, contentRotation = topRot, onBerserk = { berserkAsked = p2 to topRot }) { viewModel.startOrSwitch(p2) }
                        }
                        Row(Modifier.weight(1f)) {
                            PlayerButton(Modifier.weight(1f), state, p3, settings, contentRotation = iconRotation, onBerserk = { berserkAsked = p3 to iconRotation }) { viewModel.startOrSwitch(p3) }
                            PlayerButton(Modifier.weight(1f), state, p4, settings, contentRotation = iconRotation, onBerserk = { berserkAsked = p4 to iconRotation }) { viewModel.startOrSwitch(p4) }
                        }
                    }
                }
            }
        }

        val bias = if (settings.numberOfPlayers == 2 && settings.activePlayerSideBigger && !isGlobalMode) {
            val totalWeight = p1Weight + p2Weight
            (p1Weight / totalWeight - 0.5f) * 2f
        } else if (isGlobalMode) 0.85f else 0f

        val locked = controlsLocked(state, settings)
        val lockedText = stringResource(R.string.timer_controls_locked)
        val lockContext = LocalContext.current
        // One toast, replaced: a hand resting on the bar queued one for every touch, read out
        // long after it had moved away.
        val lockedToast = remember { arrayOfNulls<android.widget.Toast>(1) }
        val sayLocked: () -> Unit = {
            lockedToast[0]?.cancel()
            lockedToast[0] = android.widget.Toast.makeText(lockContext, lockedText, android.widget.Toast.LENGTH_SHORT).also { it.show() }
        }

        // Under the arbiter's panel, out of a screen reader's reach as it is out of a finger's: TalkBack
        // went through the panel to Play, and to Settings and Presets with the panel left open.
        Box(Modifier.fillMaxSize().then(if (state.isArbitreMode) Modifier.clearAndSetSemantics {} else Modifier), contentAlignment = BiasAlignment(0f, bias)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                ControlBar(
                    isPaused = state.isPaused,
                    isStarted = state.activePlayer != null || (isGlobalMode && !state.isPaused) || (settings.main.mode.name.startsWith("CHRONO") && settings.isOneForAll && !state.isPaused),
                    isArbitreMode = state.isArbitreMode,
                    iconRotation = iconRotation,
                    showPresets = showPresets,
                    showArbitre = showArbitre,
                    locked = locked,
                    onLockedTap = sayLocked,
                    onPauseResume = { if (state.isPaused) viewModel.resume() else viewModel.pause() },
                    onReset = { if (savedGameWaiting || (settings.confirmReset && state.activePlayer != null)) showResetDialog = true else viewModel.reset() },
                    // The bar sits between the two halves, where a thumb lands on the way to a press:
                    // a game went on running behind a settings page, with no way to press it.
                    onPresets = { if (!state.isPaused) viewModel.pause(); onPresetsClick() },
                    onSettings = { if (!state.isPaused) viewModel.pause(); onSettingsClick() },
                    onToggleArbitre = { viewModel.toggleArbitreMode() }
                )

                // Random/Hidden only. It floats under the bar rather than sitting in it: a sixth
                // item would leave the bar lopsided around its centre button (3 / 1 / 2). Reset
                // deliberately keeps the drawn time, so this is the only way to ask for a new one.
                // Hidden while the clock runs -- drawing a new time restarts the game, which is not
                // something to offer a thumb mid-move; it comes back on pause.
                // Player 1's mode, the one the roll is made for; main lags it with per-player settings on.
                val rollMode = (if (settings.differentSettingsPerPlayer) settings.p1Custom else settings.main).mode
                val isRandomMode = rollMode == TimerMode.RANDOM || rollMode == TimerMode.HIDDEN
                if (isRandomMode && (state.activePlayer == null || state.isPaused)) {
                    Surface(
                        modifier = Modifier.clip(CircleShape),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        tonalElevation = 12.dp,
                        shadowElevation = 8.dp
                    ) {
                        Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                            ControlBarItem(
                                // Drawing a new time restarts the game, so it asks what Reset asks.
                                onClick = { if (savedGameWaiting || (settings.confirmReset && state.activePlayer != null)) showRerollDialog = true else viewModel.rerollRandomTime() },
                                rotation = iconRotation
                            ) { Icon(Icons.Default.Casino, stringResource(R.string.timer_reroll)) }
                        }
                    }
                }
            }
        }

        // Back closes the arbiter's panel, as its own button does, before it can count towards
        // leaving the app (MainActivity).
        androidx.activity.compose.BackHandler(enabled = state.isArbitreMode) { viewModel.toggleArbitreMode() }
        // And does nothing in a locked game but say why: two of them leave the app (MainActivity),
        // and the edge of the screen a Back swipe starts from is where the clock is held.
        androidx.activity.compose.BackHandler(enabled = locked, onBack = sayLocked)
        AnimatedVisibility(visible = state.isArbitreMode, enter = fadeIn(tween()), exit = fadeOut(tween())) { 
            ArbitreOverlay(
                numberOfPlayers = settings.numberOfPlayers,
                tableClock = viewModel.isTableClock(),
                // Two things come back by this button: the clocks the arbiter's Save kept, and the game
                // the app was closed on, which this build does not take up by itself at launch.
                hasSavedClock = viewModel.hasKeptClocks.collectAsState().value || viewModel.hasSavedClock.collectAsState().value,
                contentRotation = iconRotation,
                onAdjust = { idx, amt -> viewModel.adjustTime(idx, amt) },
                canAdjust = { viewModel.isTimeAdjustable(it) },
                moveCountOf = { idx -> if (viewModel.isMoveCountAdjustable(idx)) state.players.getOrNull(idx - 1)?.moveCount else null },
                onAdjustMoves = { idx, delta -> viewModel.adjustMoveCount(idx, delta) },
                // The panel covers the faces, so the arbiter pressed blind and closed it to see what
                // a correction had done. Each player's reading stands over their buttons, as their
                // face shows it; the moves too, where no row of their own already counts them.
                readingOf = { idx -> ArbitreReading(state, idx, viewModel.playerMode(idx), settings, showMoves = !viewModel.isTableClock() && !viewModel.isMoveCountAdjustable(idx)) },
                onSave = { viewModel.keepClocks() },
                // What Save kept, asked first as Reset is: it replaces the clocks in play and every
                // move since. With nothing kept, the game left when the app closed, as it always was:
                // kept clocks alone took that way back out, and a game interrupted stayed stored with
                // nothing on screen to bring it back.
                onResume = { if (viewModel.hasKeptClocks.value) showRestoreDialog = true else viewModel.resumeSavedClock() },
                onClose = { viewModel.toggleArbitreMode() }
            ) 
        }
    }
    
    if (offeringSavedGame) {
        TimerConfirmDialog(
            title = stringResource(R.string.timer_offer_saved_title),
            message = stringResource(R.string.timer_offer_saved_message, stringResource(R.string.timer_arbitre)),
            confirm = stringResource(R.string.timer_resume),
            rotation = iconRotation,
            // Nothing is lost by either answer, so neither is the colour of a warning, and the other
            // one closes the question rather than cancelling anything.
            dismiss = stringResource(R.string.common_close),
            destructive = false,
            onDismiss = { viewModel.declineSavedGame() },
            onConfirm = { viewModel.resumeSavedClock() },
        )
    }

    // Only while there is something kept: the question is saved across the app being killed and
    // the clocks are not, so it came back over nothing, and confirming it did nothing.
    if (showRestoreDialog && keptToRestore) {
        TimerConfirmDialog(
            title = stringResource(R.string.timer_restore_title),
            message = stringResource(R.string.timer_restore_message),
            confirm = stringResource(R.string.timer_resume),
            rotation = iconRotation,
            onDismiss = { showRestoreDialog = false },
            onConfirm = { viewModel.restoreKeptClocks(); showRestoreDialog = false },
        )
    }

    if (showResetDialog) {
        TimerConfirmDialog(
            title = stringResource(if (savedGameWaiting) R.string.preset_end_waiting_game_title else R.string.timer_reset_title),
            message = stringResource(if (savedGameWaiting) R.string.preset_end_waiting_game_message else R.string.timer_reset_message),
            confirm = stringResource(R.string.common_reset),
            rotation = iconRotation,
            onDismiss = { showResetDialog = false },
            onConfirm = { viewModel.reset(); showResetDialog = false },
        )
    }

    berserkAsked?.let { (player, facing) ->
        TimerConfirmDialog(
            title = stringResource(R.string.timer_berserk_title, player),
            // At 1+2 Berserk keeps the time and only the increment goes; the text said half the time.
            message = stringResource(
                if (berserkHalvesTheTime(settings, player)) R.string.timer_berserk_message else R.string.timer_berserk_message_increment
            ),
            confirm = stringResource(R.string.timer_berserk),
            rotation = facing,
            onDismiss = { berserkAsked = null },
            // berserk() asks canBerserk again: a first move made meanwhile ends the offer.
            onConfirm = { viewModel.berserk(player); berserkAsked = null },
        )
    }

    if (showRerollDialog) {
        TimerConfirmDialog(
            title = stringResource(if (savedGameWaiting) R.string.preset_end_waiting_game_title else R.string.timer_reroll_title),
            message = stringResource(if (savedGameWaiting) R.string.preset_end_waiting_game_message else R.string.timer_reroll_message),
            confirm = stringResource(R.string.timer_reroll_confirm),
            rotation = iconRotation,
            onDismiss = { showRerollDialog = false },
            onConfirm = { viewModel.rerollRandomTime(); showRerollDialog = false },
        )
    }
}

/**
 * A question over the clock, turned with it, which is why it is not an AlertDialog.
 *
 * The dimmed area only looked modal: nothing on it took a touch, so a tap beside the dialog reached
 * the clock underneath, and the player on the move switched the turn with "Reset game?" on screen.
 * Back went past it too, towards leaving the app.
 */
@Composable
private fun TimerConfirmDialog(
    title: String, message: String, confirm: String, rotation: Float,
    dismiss: String = stringResource(R.string.common_cancel), destructive: Boolean = true,
    onDismiss: () -> Unit, onConfirm: () -> Unit,
) {
    androidx.activity.compose.BackHandler(onBack = onDismiss)
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)).pointerInput(Unit) {}, contentAlignment = Alignment.Center) {
        Surface(
            modifier = Modifier.padding(32.dp).graphicsLayer { rotationZ = rotation },
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(modifier = Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(message, style = MaterialTheme.typography.bodyMedium)
                // "Abbrechen" and "Zurücksetzen" do not fit one line at a large font: the confirm
                // button's last letter went to a second line. Stacked then, confirm on top.
                ButtonRow(Modifier.fillMaxWidth(), style = ButtonRowStyle.End, spacing = 0.dp, primaryLast = true) {
                    TextButton(onClick = onDismiss) { Text(dismiss) }
                    TextButton(onClick = onConfirm) { Text(confirm, color = if (destructive) MaterialTheme.colorScheme.error else Color.Unspecified) }
                }
            }
        }
    }
}

/**
 * Whether a face drawn at [rotation] degrees reads along its box's other side: nearer a quarter turn
 * than upright or upside down. The digit size and the fit both ask here; the size asked whether it was
 * upright at all, and while the face turned it measured the other way from the fit for a moment.
 */
private fun isQuarterTurned(rotation: Float): Boolean {
    val half = ((rotation % 180f) + 180f) % 180f
    return kotlin.math.abs(half - 90f) <= 45f
}

/**
 * Fits a face in a player's box as it will be drawn, turned or not, shrinking it whole if it has to.
 *
 * A box is small with three or four players, and turned a quarter its height is what the face has
 * for its width and its width for its height. At a large font the label, the clock and the line
 * under them came to more than that, and the first and last were cut. Their proportions are kept, and
 * at the default font nothing shrinks.
 */
private fun Modifier.fittedForTurn(rotation: Float): Modifier = layout { measurable, constraints ->
    val turned = isQuarterTurned(rotation)
    val across = if (turned) constraints.maxHeight else constraints.maxWidth
    val along = if (turned) constraints.maxWidth else constraints.maxHeight
    val placeable = measurable.measure(Constraints(maxWidth = across))
    val scale = minOf(1f, along.toFloat() / placeable.height.coerceAtLeast(1))
    val width = ((if (turned) placeable.height else placeable.width) * scale).toInt()
    val height = ((if (turned) placeable.width else placeable.height) * scale).toInt()
    layout(width, height) {
        val x = (width - placeable.width) / 2
        val y = (height - placeable.height) / 2
        if (scale == 1f) placeable.place(x, y) else placeable.placeWithLayer(x, y) { scaleX = scale; scaleY = scale }
    }
}

/**
 * Lays a panel out for the way it will be turned: a quarter turn swaps its width and height, and
 * [graphicsLayer] alone turns only the drawing. The panel was measured for a tall phone and drawn
 * across it, so anything longer than the screen is wide fell off both edges with no way to reach it.
 */
private fun Modifier.laidOutForQuarterTurn(rotation: Float): Modifier = layout { measurable, constraints ->
    if (kotlin.math.abs(rotation) < 45f) {
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    } else {
        val placeable = measurable.measure(Constraints(constraints.minHeight, constraints.maxHeight, constraints.minWidth, constraints.maxWidth))
        layout(placeable.height, placeable.width) {
            placeable.place((placeable.height - placeable.width) / 2, (placeable.width - placeable.height) / 2)
        }
    }
}

/**
 * What a PHASES clock is on: a pause -- between phases, or after a phase that waits for a tap at
 * its end, which is the same wait -- or the phase's name, "Phase N" if it has none.
 */
@Composable
private fun phaseLabel(s: PlayerSettings, p1: PlayerState): String =
    if (p1.isInInterPhasePause || p1.isPhaseAwaitingTap) stringResource(R.string.timer_pause_label)
    else s.phases.getOrNull(p1.currentPhaseIndex)?.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.settings_phase_n, p1.currentPhaseIndex + 1)

/** Which FIDE period a player is in, as the face shows it. */
@Composable
private fun fidePeriodLabel(s: PlayerSettings, p: PlayerState): String =
    stringResource(R.string.timer_period, p.currentPeriodIndex + 1, s.fidePeriods.size)

/**
 * A zero-content live region that speaks state changes: a flag, a new turn, a pause, a byoyomi
 * period.
 *
 * It has to sit outside the player areas rather than on the FLAGGED label itself, because those
 * areas use clearAndSetSemantics to collapse into one target and that wipes the semantics of
 * everything inside them.
 *
 * Nothing here reacts to the countdown, only to transitions -- see clockAnnouncement.
 */
@Composable
private fun ClockAnnouncer(state: ChessClockState, flagBehavior: FlagBehavior, phaseLabel: String?, periodLabel: String?, tableClock: Boolean = false) {
    val running = stringResource(R.string.a11y_announce_running)
    // The node is there from the start, empty. A live region speaks when its text changes, and one
    // that only appeared with its first announcement may have said nothing for it.
    val announcement = clockAnnouncement(state, flagBehavior)
    // PHASES has no turn to announce, only the phase: "Player 1 to move" was all a screen reader
    // heard for the whole game, and a new phase or a pause between phases went unannounced. The
    // label changing is what makes the live region speak.
    // A FIDE period changing was announced by voice alone, if the voice was on; the period beside
    // the turn makes the live region speak it.
    // A CHRONO run for the table has no turn either: "Player 1 to move" on Play and on every resume.
    val message = when {
        announcement == null -> ""
        phaseLabel != null && announcement is ClockAnnouncement.ToMove -> phaseLabel
        tableClock && announcement is ClockAnnouncement.ToMove -> running
        // A phase that flags on its end stops the game for the table; "Player 1 is out of time"
        // named a player nobody is.
        phaseLabel != null && announcement is ClockAnnouncement.OutOfTime -> clockAnnouncementText(ClockAnnouncement.Finished)
        periodLabel != null && announcement is ClockAnnouncement.ToMove -> "${clockAnnouncementText(announcement)}, $periodLabel"
        else -> clockAnnouncementText(announcement)
    }
    val urgent = isUrgentAnnouncement(state, flagBehavior)

    Box(
        Modifier
            // The player areas fill the screen and are drawn after this, which would leave the
            // announcer obscured -- and an obscured node is dropped from the accessibility tree.
            .zIndex(1f)
            .size(1.dp)
            .semantics {
                liveRegion = if (urgent) LiveRegionMode.Assertive else LiveRegionMode.Polite
                contentDescription = message
            }
    )
}

@Composable
fun PlayerButton(modifier: Modifier = Modifier, state: ChessClockState, playerIndex: Int, settings: ChessClockSettings, contentRotation: Float = 0f, onBerserk: () -> Unit = {}, onClick: () -> Boolean) {
    val playerState = state.players.getOrNull(playerIndex - 1) ?: PlayerState(0)
    val isActive = state.activePlayer == playerIndex && !state.isPaused
    val pSettings = if (settings.differentSettingsPerPlayer) {
        when(playerIndex) {
            1 -> settings.p1Custom; 2 -> settings.p2Custom; 3 -> settings.p3Custom; 4 -> settings.p4Custom; else -> settings.main
        }
    } else settings.main
    
    val haptic = LocalHapticFeedback.current
    val isChrono = pSettings.mode.name.startsWith("CHRONO")
    val isMoveCounts = pSettings.mode.name.startsWith("MOVE_COUNTS")
    val isGong = pSettings.mode == TimerMode.GONG
    // One clock running for the whole table, which every player watches at once: a shared CHRONO,
    // and Shared (Auto), whose move time every box shows and where nobody presses. Shared (Auto)
    // lit only the box whose turn it nominally was, as if one player were on the clock.
    val runsForAll = !state.isPaused && ((isChrono && settings.isOneForAll) || pSettings.mode == TimerMode.MOVE_TIMER_SHARED)

    // Not in Hidden mode: the flash starting at ten seconds would tell the player what ??:?? hides.
    // Not once out either, when the face shows an overrun rather than time left.
    val isHidden = pSettings.mode == TimerMode.HIDDEN
    // What the face shows, which in CHRONO and PHASES is the shared clock; see displayedTimeMs.
    val shownTimeMs = displayedTimeMs(state, playerState, pSettings.mode)
    // What is running out, which in Overtime past the move clock is the reserve; see alertTimeMs.
    val alertMs = alertTimeMs(state, playerState, pSettings.mode)
    // The face counts down the moves to the next FIDE period under the move counter, while there is one.
    val fideMovesToGo = fideMovesLeft(playerState, pSettings, settings)
    // While a US delay runs, DELAY takes the place of the moves left.
    // The delay takes that line only on the player's own turn. A waiting player's is already armed
    // for the next move, and it left this off with the moves shown: two counts on one face.
    val fideShowsMovesLeft = fideMovesToGo != null && !(state.activePlayer == playerIndex && playerState.delayRemainingMs > 0)
    // The flash warns as the beeps do, of the clock that runs out first in Global and Global Shared;
    // see countdownTimeMs. It followed the move clock alone, so a reserve at 0:08 under a 0:25 move
    // clock beeped without flashing.
    val lowTimeMs = countdownTimeMs(state, playerState, pSettings.mode)
    // Not during the pause between phases, which no beep counts down either: it flashed its last ten
    // seconds as if a phase were running out.
    val isLowTime = (isActive || runsForAll) && !isHidden && !playerState.isOutOfTime && !playerState.isInInterPhasePause && pSettings.mode != TimerMode.CHRONO_COUNTUP && lowTimeMs in 1..10000 && settings.flashOnLowTime
    // Only while it flashes. The transition stood on every face for the whole game, flashing or not
    // and with the setting off: a frame callback at every refresh of the screen, for each player.
    val flashAlpha = if (isLowTime) lowTimeFlashAlpha() else 1f

    val activeColor = Color(settings.activeColor)
    val inactiveColor = Color(settings.inactiveColor)
    val lossColor = Color(settings.lossColor) 
    val reflectionColor = Color(settings.reflectionColor)
    // A pause between phases is no phase being played, so it takes the colour of a clock at rest. It
    // showed the active colour, the same as the phase either side of it. A phase waiting for a tap
    // at its end is in the same pause, and looked like a phase stuck at 0:00.
    val inPhasePause = pSettings.mode == TimerMode.PHASES && (playerState.isInInterPhasePause || playerState.isPhaseAwaitingTap)

    val backgroundColor by animateColorAsState(
        targetValue = when {
            // Over, but lost by nobody: not the loss colour. See ChessClockState.phasesFinished.
            state.phasesFinished || tableClockRanOut(state) -> inactiveColor
            // Under FLAG the loss colour is for who lost, and that is the first clock to run out: the
            // others play on, and one that reaches zero afterwards has not lost on time. See isFlagged.
            playerState.isOutOfTime -> if (isFlagged(state, playerIndex, settings.flagBehavior)) lossColor else if (isActive) activeColor else inactiveColor
            playerState.hasFlagged -> if (isActive) activeColor else inactiveColor
            // Turn-based Gong: only the player whose turn it is shows reflect/move color, everyone
            // else is grey (inactive), same convention as every other mode. Simultaneous Gong has no
            // "inactive" player -- everyone ticks together -- so all boxes reflect their own phase.
            isGong -> if (state.isPaused || !(pSettings.gongSimultaneous || isActive)) {
                inactiveColor
            } else {
                if (playerState.isGongReflectionPhase) reflectionColor else activeColor
            }
            inPhasePause -> inactiveColor
            isActive || runsForAll -> activeColor
            else -> inactiveColor 
        }, animationSpec = tween(300), label = "backgroundColor"
    )
    
    val contentColor by animateColorAsState(
        targetValue = if ((isActive || runsForAll) && !inPhasePause) {
            Color(settings.activeTextColor)
        } else {
            Color(settings.inactiveTextColor)
        },
        animationSpec = tween(300),
        label = "contentColor"
    )

    val labelColor = Color(settings.secondaryTextColor)
    val alertTextColor = Color(settings.alertTextColor)

    val enabled = !state.isArbitreMode && (settings.flagBehavior != FlagBehavior.FREEZE || !playerState.isOutOfTime) && pSettings.mode != TimerMode.MOVE_TIMER_SHARED && !(isChrono && settings.isOneForAll) &&
        !isGameOver(state, settings.flagBehavior, settings.numberOfPlayers)

    // Hoisted: the semantics lambda is not composable scope.
    val switchTurnLabel = stringResource(R.string.timer_switch_turn)
    // The second clock the move timers show under the first: the total, the reserve, or Save &
    // Cap's ceiling. Save & Cap shows its ceiling rather than its bank. The bank is the clock minus
    // one move, so a 30s move under a 2:00 cap read "1:30" at saturation -- a number the player never
    // typed and cannot act on, sitting under a clock that was in fact stopping at 2:00. The ceiling
    // is the number they set, and it is the ceiling of the clock right above it. Floored at the move
    // time for the same reason computePostMoveState floors it: a smaller cap cannot bind.
    val secondaryClock: Pair<String, Long>? = when (pSettings.mode) {
        TimerMode.MOVE_TIMER_OVERTIME -> stringResource(R.string.timer_overtime) to playerState.secondaryTimeMs
        TimerMode.MOVE_TIMER_GLOBAL -> stringResource(R.string.timer_total) to playerState.secondaryTimeMs
        TimerMode.MOVE_TIMER_GLOBAL_SHARED -> stringResource(R.string.timer_global) to playerState.secondaryTimeMs
        TimerMode.MOVE_TIMER_SAVE_CAP -> stringResource(R.string.timer_cap) to pSettings.timeCapMs.coerceAtLeast(pSettings.moveTimeMs)
        else -> null
    }
    // A stopped clock is said exactly; one still moving by steps. See steppedForSpeech.
    val spokenMs = { ms: Long -> if (isActive || runsForAll) steppedForSpeech(ms) else ms }
    val spokenTime = when {
        state.phasesFinished || tableClockRanOut(state) -> stringResource(R.string.a11y_finished)
        playerState.isOutOfTime -> stringResource(R.string.a11y_out_of_time)
        // TalkBack read the exact remaining time while the screen showed ??:??.
        isHidden -> stringResource(R.string.a11y_time_hidden)
        // The phase, or the pause, is on the face beside the time; TalkBack read the time alone.
        pSettings.mode == TimerMode.PHASES -> "${phaseLabel(pSettings, playerState)}, ${spokenDurationText(spokenMs(shownTimeMs))}"
        // The period, and a period that ran out, are on the face too.
        pSettings.mode == TimerMode.FIDE_PERIODS -> listOfNotNull(
            fidePeriodLabel(pSettings, playerState),
            // The moves left to the next period, which the face shows under the move counter.
            fideMovesToGo?.let { stringResource(R.string.timer_moves, it) },
            stringResource(R.string.timer_period_flag).takeIf { playerState.hasFlagged },
            spokenDurationText(spokenMs(shownTimeMs)),
        ).joinToString(", ")
        // A move count on the face, not a time: TalkBack read "0 seconds".
        isMoveCounts -> stringResource(R.string.timer_moves, playerState.moveCount)
        // The second clock is on the face too, and with a few seconds of total left it is the one
        // that matters; TalkBack read the move clock alone.
        secondaryClock != null -> "${spokenDurationText(spokenMs(alertMs))}, ${secondaryClock.first} ${spokenDurationText(spokenMs(secondaryClock.second))}"
        else -> spokenDurationText(spokenMs(alertMs))
    }
    // Nobody's turn once the game is over, though the last player to move is still the active one --
    // nor on a clock running for the whole table, where it was "Player 1, your turn" all game.
    val a11yLabel = if (pSettings.mode == TimerMode.PHASES) {
        // One clock for the table: the phase and its time. It read "Player 1, ..., your turn" all game.
        spokenTime
    } else if (isActive && !runsForAll && !isGameOver(state, settings.flagBehavior, settings.numberOfPlayers)) {
        stringResource(R.string.a11y_player_clock_active, playerIndex, spokenTime)
    } else stringResource(R.string.a11y_player_clock, playerIndex, spokenTime)
    val berserkMark = stringResource(if (playerState.moveCount >= BERSERK_POINT_MOVES) R.string.timer_berserk_point else R.string.timer_berserk)
    val spokenLabel = if (playerState.hasBerserked) "$a11yLabel, $berserkMark" else a11yLabel

    // Beside the face, not on it: the face takes a press on the way down, so a button inside it would
    // have passed the turn as well.
    Box(modifier.fillMaxSize()) {
    Surface(
        modifier = Modifier.fillMaxSize().pointerInput(settings.triggerOnPress, enabled) {
                if (!enabled) return@pointerInput
                // The buzz answers a press that did something; see startOrSwitch.
                detectTapGestures(onPress = { if (settings.triggerOnPress && onClick() && settings.hapticFeedback) haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                                  onTap = { if (!settings.triggerOnPress && onClick() && settings.hapticFeedback) haptic.performHapticFeedback(HapticFeedbackType.LongPress) })
            }
            // detectTapGestures publishes no semantics node at all, so without this the whole player
            // area is invisible to TalkBack -- the clock could be read but the turn could never be
            // passed. Declaring the action here rather than switching to Modifier.clickable keeps
            // the touch path untouched: triggerOnPress deliberately fires on the down event, which
            // touch exploration would otherwise swallow.
            //
            // clearAndSetSemantics collapses the digits, which are separate Text nodes ("10", ":",
            // "00"), into this single labelled target instead of several unhelpful focus stops.
            .clearAndSetSemantics {
                contentDescription = spokenLabel
                role = Role.Button
                if (enabled) {
                    onClick(label = switchTurnLabel) { onClick(); true }
                } else {
                    disabled()
                }
            },
        color = if (isLowTime) backgroundColor.copy(alpha = flashAlpha) else backgroundColor, contentColor = contentColor
    ) {
        val isGlobal = pSettings.mode == TimerMode.PHASES
        // Phases keeps its clock clear of the control bar near the foot of a phone. On a large
            // screen there is room for both, and the top left half of it empty.
            val largeScreen = LocalConfiguration.current.smallestScreenWidthDp >= LARGE_SCREEN_DP
            val highUp = isGlobal && !largeScreen
            BoxWithConstraints(modifier = Modifier.fillMaxSize(), contentAlignment = if (highUp) Alignment.TopCenter else Alignment.Center) {
                val crowded = settings.numberOfPlayers > 2 && !isGlobal
                // A face turned a quarter runs its digits along the other side.
                val sideways = isQuarterTurned(contentRotation)
                val digitScale = largeScreenDigitScale(
                    LocalConfiguration.current.smallestScreenWidthDp,
                    if (sideways) maxHeight.value else maxWidth.value,
                    if (sideways) maxWidth.value else maxHeight.value,
                    referenceWidthDp = if (crowded) 200f else 400f,
                    referenceHeightDp = if (isGlobal) 400f else if (crowded) 160f else 200f,
                )
                // Fit, for the clocks the setting is about: the reading grows to the width of its
                // face, and no taller than this share of what lies across it -- "9" alone would
                // otherwise fill the half from top to bottom, over its label and the control bar.
                val fitted = settings.digitSize == DigitSize.FIT && !crowded && !isGlobal &&
                    pSettings.mode != TimerMode.MOVE_TIMER_SHARED && !isChrono
                val fitHeight = (if (sideways) maxWidth else maxHeight) * FIT_HEIGHT_SHARE
            Column(
                horizontalAlignment = Alignment.CenterHorizontally, 
                modifier = Modifier
                    // Turned a quarter on a phone too, and not on a large screen alone: the reading was
                    // sized for the width of the screen and then laid along half its height. At 96sp
                    // that was enough either way; at Large or Fit it ran under the control bar at one
                    // end and off the screen at the other, on any screen under twice as tall as wide.
                    .then(if (crowded || sideways) Modifier.fittedForTurn(contentRotation) else Modifier)
                    .graphicsLayer { rotationZ = contentRotation }
                    // Inside the turn, so it is a margin across the face whichever way it faces. The
                    // clock is shrunk to fit the width it is given, and given the whole box it ran
                    // edge to edge: two players side by side read as one number, "01:30:3001:30:30".
                    // Wider where there is room: at 96sp a reading with hours or tenths fills the
                    // face, and at 12dp it stood against the edge of the screen. Three and four
                    // players keep 12dp, a quarter of the width being little enough already.
                    // Turned, one of those margins is where the control bar lies over the face and the
                    // other where the system's bars do, so they are deeper.
                    .padding(horizontal = if (crowded) 12.dp else if (sideways && !isGlobal) TURNED_FACE_MARGIN else FACE_MARGIN)
                    .padding(top = if (highUp) 100.dp else 0.dp)
            ) {
                Box(modifier = Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                    when {
                        pSettings.mode == TimerMode.MOVE_TIMER_SHARED -> { Text(stringResource(R.string.timer_cycle, state.cycleCount), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = labelColor) }
                        (isChrono && !settings.isOneForAll) || isMoveCounts -> { Text(stringResource(R.string.timer_moves, playerState.moveCount), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = labelColor) }
                        // The player on the move, paused or not: a paused US Delay clock hid the
                        // delay still left to the player, though it was there to resume.
                        state.activePlayer == playerIndex && playerState.delayRemainingMs > 0 -> { Text(stringResource(R.string.timer_delay, String.format(Locale.US, "%.1f", playerState.delayRemainingMs / 1000f)), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = labelColor) }
                        pSettings.mode == TimerMode.GONG -> {
                            val label = if (playerState.isGongReflectionPhase) stringResource(R.string.timer_reflect) else stringResource(R.string.timer_move_alert)
                            Text(label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = if (!playerState.isGongReflectionPhase) alertTextColor else labelColor)
                        }
                        playerState.isInByoyomi -> {
                            // Held to the periods there are: the last one running out leaves none
                            // remaining, and the count read "PERIOD: 4/3" above FLAGGED.
                            val text = if (pSettings.mode == TimerMode.BYOYOMI_JAPANESE) { if (settings.showCurrentPeriod) stringResource(R.string.timer_period, (pSettings.byoyomiPeriods - playerState.byoyomiPeriodsRemaining + 1).coerceIn(1, pSettings.byoyomiPeriods.coerceAtLeast(1)), pSettings.byoyomiPeriods) else stringResource(R.string.timer_periods, playerState.byoyomiPeriodsRemaining) } else stringResource(R.string.timer_moves, playerState.movesRemainingInPeriod)
                            Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = if (isActive) labelColor else labelColor.copy(alpha = 0.7f))
                        }
                        pSettings.mode == TimerMode.FIDE_PERIODS -> {
                            val currentP = pSettings.fidePeriods.getOrNull(playerState.currentPeriodIndex)
                            // Moves left to the next period while there is one. The last period has no
                            // next period, whatever its move count says -- the default period keeps 40
                            // -- and counting down to it read "MOVES: 0", then -1, -2 for the rest of
                            // the game.
                            val info = if (currentP != null && fideMovesToGo != null) stringResource(R.string.timer_moves, fideMovesToGo) else stringResource(R.string.timer_period, playerState.currentPeriodIndex + 1, pSettings.fidePeriods.size)
                            Text(info, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = labelColor)
                        }
                        pSettings.mode == TimerMode.MOVE_TIMER_OVERTIME || pSettings.mode == TimerMode.MOVE_TIMER_GLOBAL || pSettings.mode == TimerMode.MOVE_TIMER_SAVE_CAP || pSettings.mode == TimerMode.MOVE_TIMER_GLOBAL_SHARED -> {
                            val (label, secondary) = secondaryClock ?: ("" to 0L)
                            Text(stringResource(R.string.timer_labeled_time, label, formatSecondaryTime(secondary, settings.effectiveTimePadding())), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = labelColor)
                        }
                        pSettings.mode == TimerMode.PHASES -> {
                            Text(phaseLabel(pSettings, playerState), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = labelColor)
                        }
                    }
                }
                // Fitted as TimerDisplay fits the clock: at a large font these two wrapped onto a
                // second line, and "??:??" with it.
                if (isMoveCounts) { ScaleToFitWidth { Text(text = playerState.moveCount.toString(), softWrap = false, style = MaterialTheme.typography.displayLarge.copy(fontSize = (if (settings.numberOfPlayers > 2) 80.sp else 140.sp) * digitScale, fontWeight = FontWeight.Black, fontFamily = LocalClockFontFamily.current)) } }
                else if (pSettings.mode == TimerMode.HIDDEN && !playerState.isOutOfTime) {
                    val text = if (playerState.revealTimeUntilMs > 0) "${playerState.lastRevealPercentage}%" else "??:??"
                    ScaleToFitWidth { Text(text = text, softWrap = false, style = MaterialTheme.typography.displayLarge.copy(fontSize = (if (settings.numberOfPlayers > 2) 50.sp else 84.sp) * digitScale, fontWeight = FontWeight.Black, fontFamily = LocalClockFontFamily.current)) }
                }
                else {
                    val timeToDisplay = shownTimeMs
                    TimerDisplay(timeMs = timeToDisplay, style = MaterialTheme.typography.displayLarge.copy(fontSize = (if (pSettings.mode == TimerMode.PHASES) 100.sp else if (settings.numberOfPlayers > 2) 48.sp else if (pSettings.mode == TimerMode.MOVE_TIMER_SHARED || isChrono) 100.sp else settings.digitSize.twoPlayerSp().sp) * digitScale, fontWeight = FontWeight.Black, fontFamily = LocalClockFontFamily.current), settings = settings, isNegative = playerState.isNegative, fillUpTo = if (fitted) fitHeight else Dp.Unspecified)
                }
                if (state.phasesFinished || tableClockRanOut(state)) {
                    Text(stringResource(R.string.timer_finished), style = if (settings.numberOfPlayers > 2) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineLarge, color = labelColor, fontWeight = FontWeight.ExtraBold)
                // Not a clock that ran out under FLAG after another had: that one is at 0:00, not flagged.
                } else if (isFlagged(state, playerIndex, settings.flagBehavior) || playerState.hasFlagged) {
                    // A period that ran out leaves the player in the game; the last one does not. It was told apart
                    // by time left on the clock, which under NEGATIVE and REVERSE is the overrun.
                    val flagText = if (pSettings.mode == TimerMode.FIDE_PERIODS && !playerState.isOutOfTime) stringResource(R.string.timer_period_flag) else stringResource(R.string.timer_flagged)
                    Text(flagText, style = if (settings.numberOfPlayers > 2) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineLarge, color = alertTextColor, fontWeight = FontWeight.ExtraBold)
                } else {
                    // heightIn rather than height: at the default font scale this still reserves
                    // the same 48dp, but a larger scale can grow instead of clipping the label.
                    Box(modifier = Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                        if (playerState.isInByoyomi) Text(stringResource(R.string.timer_byoyomi), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = labelColor.copy(alpha = 0.8f))
                        // Not in PHASES, whose taps count no moves: it read "P1 MOVES: 0" all game.
                        // Nor in FIDE while the moves left to the next period are on the face: "MOVES: 12"
                        // above "P1 MOVES: 28", one word for two counts.
                        else if (settings.alwaysShowMoveCount && !isMoveCounts && !(isChrono && settings.isOneForAll) && pSettings.mode != TimerMode.PHASES && !fideShowsMovesLeft) { Text(stringResource(R.string.tools_player_short, playerIndex) + " " + stringResource(R.string.timer_moves, playerState.moveCount), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = labelColor.copy(alpha = 0.8f)) }
                        else if (settings.numberOfPlayers > 2 && pSettings.mode != TimerMode.PHASES) { Text(stringResource(R.string.common_player_n, playerIndex), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = labelColor.copy(alpha = 0.8f)) }
                    }
                }
            }
        }
    }
    BerserkControl(state, playerIndex, settings, contentRotation, onBerserk)
    }
}

/** The low-time flash, running only while the face that calls it is composed with it. */
@Composable
private fun lowTimeFlashAlpha(): Float {
    val transition = rememberInfiniteTransition(label = "lowTimeFlash")
    val alpha by transition.animateFloat(initialValue = 1f, targetValue = 0.5f, animationSpec = infiniteRepeatable(animation = tween(500, easing = LinearEasing), repeatMode = RepeatMode.Reverse), label = "flashAlpha")
    return alpha
}

/** The way to go Berserk while a player can, and the mark of having done so; see goBerserk. */
@Composable
private fun BoxScope.BerserkControl(state: ChessClockState, playerIndex: Int, settings: ChessClockSettings, rotation: Float, onBerserk: () -> Unit) {
    val player = state.players.getOrNull(playerIndex - 1) ?: return
    // At the foot of the face as its player reads it, whichever way it is turned.
    val place = when (((rotation % 360) + 360) % 360) {
        90f -> Alignment.CenterStart
        180f -> Alignment.TopCenter
        270f -> Alignment.CenterEnd
        else -> Alignment.BottomCenter
    }
    // Inside the bars: the clock is drawn under them, and these sat on the status bar and the gesture bar.
    val modifier = Modifier.align(place).windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp).rotate(rotation)
    if (canBerserk(state, playerIndex, settings)) {
        // Every player's read "Berserk", and with three or four only the order told whose was whose.
        val named = stringResource(R.string.a11y_berserk_player, playerIndex)
        FilledTonalButton(onClick = onBerserk, modifier = modifier.semantics { contentDescription = named }) { Text(stringResource(R.string.timer_berserk)) }
    } else if (player.hasBerserked) {
        // No more than a mark: nothing here takes a touch, so the clock can still be pressed through it.
        val earned = player.moveCount >= BERSERK_POINT_MOVES
        Text(
            text = stringResource(if (earned) R.string.timer_berserk_point else R.string.timer_berserk),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimary,
            // The face already says it, in its description; read here as well, it was said twice.
            modifier = modifier.background(MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp).clearAndSetSemantics {},
        )
    }
}

@Composable
fun ControlBar(
    isPaused: Boolean, 
    isStarted: Boolean, 
    isArbitreMode: Boolean, 
    iconRotation: Float, 
    showPresets: Boolean,
    showArbitre: Boolean,
    locked: Boolean = false,
    onLockedTap: () -> Unit = {},
    onPauseResume: () -> Unit,
    onReset: () -> Unit,
    onPresets: () -> Unit,
    onSettings: () -> Unit,
    onToggleArbitre: () -> Unit
) {
    // Tighter where the screen is narrow. With every button the bar is 360dp exactly -- its margins,
    // its padding, four 48dp buttons, the 64dp one and the gaps between -- and below that its last
    // button, Settings, went off the edge: a small phone at its largest display size could no longer
    // reach the settings from the clock. The margins and gaps give way first, then the centre
    // button to 56dp; the 48dp targets are kept.
    BoxWithConstraints {
        val small = 1 + (if (showPresets) 1 else 0) + (if (showArbitre) 1 else 0) + 1
        val roomy = 16.dp * 2 + 12.dp * 2 + 48.dp * small + 64.dp + 12.dp * small
        val tight = maxWidth < roomy
        val outer = if (tight) 4.dp else 16.dp
        val inner = if (tight) 6.dp else 12.dp
        val spare = maxWidth - outer * 2 - inner * 2 - 48.dp * small
        val centre = if (tight && spare < 64.dp) 56.dp else 64.dp
        val gap = if (tight) ((spare - centre) / small).coerceIn(0.dp, 12.dp) else 12.dp
        Surface(
            modifier = Modifier.padding(horizontal = outer, vertical = 16.dp).clip(CircleShape),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 12.dp,
            shadowElevation = 8.dp
        ) {
            Row(modifier = Modifier.padding(horizontal = inner, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
                if (showPresets) {
                    ControlBarItem(onClick = onPresets, rotation = iconRotation, locked = locked, onLockedTap = onLockedTap) { Icon(Icons.AutoMirrored.Filled.FormatListBulleted, stringResource(R.string.timer_presets)) }
                }
                ControlBarItem(onClick = onReset, rotation = iconRotation, locked = locked, onLockedTap = onLockedTap) { Icon(Icons.Default.Refresh, stringResource(R.string.common_reset)) }
                // In a locked game Pause is held, LOCK_HOLD_MS, and a touch only says so. The ring
                // around it fills as it is held: three seconds with nothing to see read as a
                // button that had stopped answering.
                val pauseSource = remember { MutableInteractionSource() }
                val hold = remember { Animatable(0f) }
                val lockedNow by rememberUpdatedState(locked)
                val pauseNow by rememberUpdatedState(onPauseResume)
                val haptics = LocalHapticFeedback.current
                // Whether this press has already paused the game. The click that follows as the
                // finger lifts finds the bar open, and would start the clock again.
                val held = remember { booleanArrayOf(false) }
                LaunchedEffect(pauseSource) {
                    pauseSource.interactions.collectLatest {
                        hold.snapTo(0f)
                        // Slid off the button: no click follows to use the mark up.
                        if (it is PressInteraction.Cancel) held[0] = false
                        if (it is PressInteraction.Press) {
                            held[0] = false
                            if (lockedNow) {
                                // Counted on the frames' own time, not animated: an animation
                                // runs at the system's animator scale, and with animations
                                // removed -- an accessibility setting -- it was over at once,
                                // so a touch paused a locked game.
                                val pressedAt = withFrameNanos { it }
                                while (hold.value < 1f) {
                                    val heldMs = (withFrameNanos { it } - pressedAt) / 1_000_000f
                                    hold.snapTo((heldMs / LOCK_HOLD_MS).coerceAtMost(1f))
                                }
                                held[0] = true
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                pauseNow()
                                hold.snapTo(0f)
                            }
                        }
                    }
                }
                val holdLabel = stringResource(R.string.timer_controls_locked)
                Box(contentAlignment = Alignment.Center) {
                LargeFloatingActionButton(
                    onClick = { if (held[0]) held[0] = false else if (locked) onLockedTap() else onPauseResume() },
                    interactionSource = pauseSource,
                    shape = CircleShape, 
                    containerColor = if (isArbitreMode) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary, 
                    contentColor = if (isArbitreMode) MaterialTheme.colorScheme.onTertiary else MaterialTheme.colorScheme.onPrimary, 
                    modifier = Modifier.size(centre).graphicsLayer { rotationZ = iconRotation }
                        // TalkBack's own hold, which does not wait: its user asked for it by name.
                        .then(if (locked) Modifier.semantics { onLongClick(holdLabel) { pauseNow(); true } } else Modifier)
                ) { 
                    // Spoken by TalkBack: it was a hard-coded English "Resume", even in a French app and
                    // even before the first move, when the button starts the game rather than resumes it.
                    val pauseResumeLabel = when {
                        !isStarted -> stringResource(R.string.timer_start)
                        isPaused -> stringResource(R.string.timer_resume)
                        else -> stringResource(R.string.timer_pause)
                    }
                    Icon(imageVector = if (isPaused || !isStarted) Icons.Default.PlayArrow else Icons.Default.Pause, contentDescription = pauseResumeLabel, modifier = Modifier.size(36.dp))
                }
                if (locked && hold.value > 0f) {
                    CircularProgressIndicator(
                        progress = { hold.value },
                        modifier = Modifier.size(centre).clearAndSetSemantics {},
                        color = MaterialTheme.colorScheme.onPrimary,
                        trackColor = Color.Transparent,
                        strokeWidth = 4.dp,
                    )
                }
                }
                if (showArbitre) {
                    ControlBarItem(onClick = onToggleArbitre, rotation = iconRotation, locked = locked, onLockedTap = onLockedTap, colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = if (isArbitreMode) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer, contentColor = if (isArbitreMode) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSecondaryContainer)) { Icon(imageVector = if (isArbitreMode) Icons.Default.Gavel else Icons.Default.Edit, contentDescription = stringResource(R.string.timer_arbitre), tint = if (isArbitreMode) MaterialTheme.colorScheme.tertiary else LocalContentColor.current) }
                }
                ControlBarItem(onClick = onSettings, rotation = iconRotation, locked = locked, onLockedTap = onLockedTap) { Icon(Icons.Default.Settings, stringResource(R.string.timer_settings)) }
            }
        }
    }
}

@Composable
fun ControlBarItem(
    onClick: () -> Unit,
    rotation: Float,
    colors: IconButtonColors = IconButtonDefaults.filledTonalIconButtonColors(),
    locked: Boolean = false,
    onLockedTap: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    // Locked, a touch says so and nothing more; see controlsLocked. The button stays a button,
    // drawn fainter: disabled, it would say nothing, to a finger or to TalkBack.
    FilledTonalIconButton(
        onClick = if (locked) onLockedTap else onClick,
        modifier = Modifier.size(48.dp).graphicsLayer { rotationZ = rotation; alpha = if (locked) LOCKED_ALPHA else 1f },
        colors = colors,
        content = content,
    )
}

/** How faint a locked button is drawn: Material's own measure for what does not answer a touch. */
private const val LOCKED_ALPHA = 0.38f

@Composable
fun ArbitreOverlay(numberOfPlayers: Int, tableClock: Boolean, hasSavedClock: Boolean, contentRotation: Float, onAdjust: (Int, Long) -> Unit, canAdjust: (Int) -> Boolean, onSave: () -> Unit, onResume: () -> Unit, onClose: () -> Unit, moveCountOf: (Int) -> Int? = { null }, onAdjustMoves: (Int, Int) -> Unit = { _, _ -> }, readingOf: @Composable (Int) -> Unit = {}) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)).clickable(enabled = false) {}, contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(24.dp), 
            color = MaterialTheme.colorScheme.surface, 
            modifier = Modifier.padding(16.dp).laidOutForQuarterTurn(contentRotation).graphicsLayer { rotationZ = contentRotation },
            tonalElevation = 6.dp
        ) {
            // Scrolled: four players with FIDE's move rows are taller than a phone is wide or, on a
            // small one, than it is high, and it was Back to Game that fell off.
            Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                // One line, shrinking to fit: "Schiedsrichter-Steuerung" is one word to a line
                // breaker, and lost its last letter to a second line.
                OneLineText(stringResource(R.string.timer_arbitre_control), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, minSize = with(LocalDensity.current) { 14.dp.toSp() })
                
                // One clock for the table, one control: "Player 2 +1m" changed the phase's clock, as
                // every other player's buttons did.
                if (tableClock) {
                    ArbitrePlayerControl(stringResource(R.string.arbiter_clock), enabled = canAdjust(1), reading = { readingOf(1) }) { onAdjust(1, it) }
                } else Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        ArbitrePlayerControl(stringResource(R.string.common_player_n, 1), modifier = Modifier.weight(1f), enabled = canAdjust(1), moveCount = moveCountOf(1), onAdjustMoves = { onAdjustMoves(1, it) }, reading = { readingOf(1) }) { onAdjust(1, it) }
                        ArbitrePlayerControl(stringResource(R.string.common_player_n, 2), modifier = Modifier.weight(1f), enabled = canAdjust(2), moveCount = moveCountOf(2), onAdjustMoves = { onAdjustMoves(2, it) }, reading = { readingOf(2) }) { onAdjust(2, it) }
                    }
                    
                    if (numberOfPlayers >= 3) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            ArbitrePlayerControl(stringResource(R.string.common_player_n, 3), modifier = Modifier.weight(1f), enabled = canAdjust(3), moveCount = moveCountOf(3), onAdjustMoves = { onAdjustMoves(3, it) }, reading = { readingOf(3) }) { onAdjust(3, it) }
                            if (numberOfPlayers == 4) {
                                ArbitrePlayerControl(stringResource(R.string.common_player_n, 4), modifier = Modifier.weight(1f), enabled = canAdjust(4), moveCount = moveCountOf(4), onAdjustMoves = { onAdjustMoves(4, it) }, reading = { readingOf(4) }) { onAdjust(4, it) }
                            } else {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                // Side by side while both labels fit, stacked when they do not: see ButtonRow.
                ButtonRow(modifier = Modifier.fillMaxWidth(), spacing = 12.dp) {
                    Button(
                        onClick = onSave,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                        shape = RoundedCornerShape(12.dp)
                    ) { 
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Save, null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.timer_save_clock)) 
                        }
                    }
                    
                    if (hasSavedClock) {
                        Button(
                            onClick = onResume,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary),
                            shape = RoundedCornerShape(12.dp)
                        ) { 
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.History, null)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.timer_resume)) 
                            }
                        }
                    }
                }

                Button(onClick = onClose, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) { 
                    Text(stringResource(R.string.common_back_to_game)) 
                }
            }
        }
    }
}

/**
 * A player's clock as their face shows it, for the arbiter's panel, which covers the faces.
 *
 * Through TimerDisplay and displayedTimeMs, so it is the face's reading to the digit: the same
 * tenths, the same sign past zero, the table's clock where the table has one. Hidden stays hidden
 * -- the panel is on the players' screen, and the arbiter's glance would be theirs too -- and a
 * mode that counts moves has no time to show.
 */
@Composable
private fun ArbitreReading(state: ChessClockState, playerIndex: Int, mode: TimerMode, settings: ChessClockSettings, showMoves: Boolean) {
    val player = state.players.getOrNull(playerIndex - 1) ?: return
    val style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, fontFamily = LocalClockFontFamily.current)
    when {
        mode.name.startsWith("MOVE_COUNTS") -> Unit
        mode == TimerMode.HIDDEN && !player.isOutOfTime -> Text("??:??", style = style)
        else -> {
            val shownMs = displayedTimeMs(state, player, mode)
            // One reading for TalkBack, said as the face says it: TimerDisplay draws each unit as
            // its own text, and here they were three stops, "09", ":" and "56".
            val spoken = spokenDurationText(kotlin.math.abs(shownMs))
            Box(Modifier.clearAndSetSemantics { contentDescription = spoken }) {
                TimerDisplay(timeMs = shownMs, style = style, settings = settings, isNegative = player.isNegative)
            }
        }
    }
    if (showMoves) Text(stringResource(R.string.timer_moves, player.moveCount), style = MaterialTheme.typography.labelMedium)
}

@Composable
// [enabled] is off where a time means nothing -- a move count -- rather than the buttons doing nothing.
// Each button says whose clock and by how much. They read "-1m", "+1m", "-1s", "+1s" in English, in
// every language, and never which of the players' clocks the button would change.
// That is what TalkBack is told. On screen the four were a bare - + - +, minutes told from seconds
// by which row came first: each pair now stands under its step, as the moves stand under theirs.
// The step is over the buttons rather than in them because two buttons side by side have 140dp
// at 360dp, which "-1 min" twice does not fit in at a large font.
// [moveCount] is the player's FIDE move count when the arbiter may correct it, null otherwise.
// [reading] is what the player's face shows, which the panel is covering; see ArbitreReading.
fun ArbitrePlayerControl(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, moveCount: Int? = null, onAdjustMoves: (Int) -> Unit = {}, reading: (@Composable () -> Unit)? = null, onAdjust: (Long) -> Unit) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        reading?.invoke()
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.arbiter_step_minute), style = MaterialTheme.typography.labelMedium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { 
            FilledTonalIconButton(onClick = { onAdjust(-60_000) }, enabled = enabled, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Remove, stringResource(R.string.arbiter_remove_minute, label)) }
            FilledTonalIconButton(onClick = { onAdjust(60_000) }, enabled = enabled, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Add, stringResource(R.string.arbiter_add_minute, label)) }
        }
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.arbiter_step_second), style = MaterialTheme.typography.labelMedium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalIconButton(onClick = { onAdjust(-1_000) }, enabled = enabled, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Remove, stringResource(R.string.arbiter_remove_second, label)) }
            FilledTonalIconButton(onClick = { onAdjust(1_000) }, enabled = enabled, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Add, stringResource(R.string.arbiter_add_second, label)) }
        }
        if (moveCount != null) {
            Spacer(Modifier.height(8.dp))
            // Named: under the minutes and the seconds, a bare number between - and + said nothing
            // of what it counted.
            Text(stringResource(R.string.stats_moves), style = MaterialTheme.typography.labelMedium)
            // Close together: side by side at 360dp each player has 140dp, and with wider gaps this
            // row was squashed under the two above it.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                FilledTonalIconButton(onClick = { onAdjustMoves(-1) }, enabled = moveCount > 0, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Remove, stringResource(R.string.arbiter_remove_move, label)) }
                // A fixed width, so the buttons do not shift as the count gains a digit.
                val spokenCount = stringResource(R.string.timer_moves, moveCount)
                Text(moveCount.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.width(36.dp).clearAndSetSemantics { contentDescription = spokenCount })
                FilledTonalIconButton(onClick = { onAdjustMoves(1) }, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Add, stringResource(R.string.arbiter_add_move, label)) }
            }
        }
    }
}

/**
 * Shrinks [content] just enough to fit the width it is given, and does nothing at all when it
 * already fits.
 *
 * The clock digits are hardcoded at up to 140.sp with no overflow handling, so at a large system
 * font scale a reading like "1:59:59" runs past the edge and gets cut. Autosizing the individual
 * Text nodes is not an option here: the clock is a row of separate ones -- hours, colon, minutes,
 * a half-size fraction -- and each would pick its own size and break the alignment.
 *
 * Measuring the row unbounded and scaling the whole thing keeps every proportion intact. The
 * scale is exactly 1 whenever the content fits, and the layer is skipped in that case, so at the
 * default font scale nothing about the rendering changes.
 *
 * With [fillUpTo], content that fits is grown too, until it fills the width or stands that tall,
 * whichever comes first: the same proportions, as large as the face allows.
 */
@Composable
private fun ScaleToFitWidth(modifier: Modifier = Modifier, fillUpTo: Dp = Dp.Unspecified, content: @Composable () -> Unit) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val unbounded = constraints.copy(
            minWidth = 0, maxWidth = Constraints.Infinity, minHeight = 0, maxHeight = Constraints.Infinity
        )
        // Every child, not just the first: content is a single Row today, but first() alone would
        // crash on a content block that renders nothing, and silently drop anything added beside
        // it. They stack at the origin and share one scale, so the clock keeps its proportions.
        val placeables = measurables.map { it.measure(unbounded) }
        if (placeables.isEmpty()) {
            return@Layout layout(constraints.minWidth, constraints.minHeight) {}
        }

        val contentWidth = placeables.maxOf { it.width }
        val contentHeight = placeables.maxOf { it.height }
        val fill = fillUpTo != Dp.Unspecified && constraints.hasBoundedWidth && contentWidth > 0 && contentHeight > 0
        val scale = if (fill) {
            // Grown as well as shrunk: to the width, unless that makes it taller than it may be.
            minOf(constraints.maxWidth.toFloat() / contentWidth, fillUpTo.toPx() / contentHeight)
        } else if (constraints.hasBoundedWidth && contentWidth > constraints.maxWidth && contentWidth > 0) {
            constraints.maxWidth.toFloat() / contentWidth
        } else 1f

        val width = (contentWidth * scale).toInt().coerceIn(constraints.minWidth, if (constraints.hasBoundedWidth) constraints.maxWidth else contentWidth)
        val height = (contentHeight * scale).toInt()

        layout(width, height) {
            placeables.forEach { placeable ->
                if (scale == 1f) {
                    placeable.place(0, 0)
                } else {
                    placeable.placeWithLayer(0, 0) {
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = TransformOrigin(0f, 0f)
                    }
                }
            }
        }
    }
}

/** How much of a face's depth a reading fitted to its width may take; see [DigitSize.FIT]. */
private const val FIT_HEIGHT_SHARE = 0.4f

/** Between a reading and the sides of its face, for one or two players. */
private val FACE_MARGIN = 24.dp

/**
 * The same for a reading turned a quarter, which runs from the control bar to the end of the screen:
 * half the bar's 76dp lies over each face, and a status or navigation bar takes up to 48dp of the
 * other end. One margin for both ends, so the reading stays in the middle of its face.
 */
private val TURNED_FACE_MARGIN = 56.dp

@Composable
fun TimerDisplay(timeMs: Long, style: TextStyle, settings: ChessClockSettings, isNegative: Boolean = false, fillUpTo: Dp = Dp.Unspecified) {
    val absTimeMs = kotlin.math.abs(timeMs)
    val totalSeconds = absTimeMs / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    val tenths = (absTimeMs % 1000) / 100
    val showHours = settings.alwaysShowHours || hours > 0
    val showMinutes = settings.alwaysShowMinutes || minutes > 0 || showHours
    // Both come from core, because the tick rate is chosen from the same two questions and the
    // answers have to match: tick slower than the display and the smallest digit moves in jumps.
    val showTenths = settings.showsTenthsAt(absTimeMs)
    val showHundredths = settings.showsHundredthsAt(absTimeMs)
    
    val tightStyle = style.copy(letterSpacing = (-2).sp)
    val fractionalStyle = tightStyle.copy(
        fontSize = style.fontSize * 0.5f,
        baselineShift = androidx.compose.ui.text.style.BaselineShift(0.2f),
        letterSpacing = (-1).sp
    )

    ScaleToFitWidth(fillUpTo = fillUpTo) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.Center, modifier = Modifier.wrapContentWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Each unit is its own Text so the colons can be spaced independently, so the padding
            // is applied per unit rather than by formatting the whole reading at once. The leading
            // unit is whichever largest one is actually shown -- see padTimeUnit.
            val padding = settings.effectiveTimePadding()
            if (isNegative) Text(text = "-", style = tightStyle)
            if (showHours) { Text(text = padTimeUnit(hours, isLeading = true, padding = padding), style = tightStyle, textAlign = TextAlign.Center); Text(text = ":", style = tightStyle) }
            if (showMinutes) { Text(text = padTimeUnit(minutes, isLeading = !showHours, padding = padding), style = tightStyle, textAlign = TextAlign.Center); Text(text = ":", style = tightStyle) }
            Text(text = padTimeUnit(seconds, isLeading = !showMinutes, padding = padding), style = tightStyle, textAlign = TextAlign.Center)
        }
        
        if (showHundredths) {
            Text(text = ".", style = fractionalStyle)
            Text(text = String.format(Locale.US, "%02d", (absTimeMs % 1000) / 10), style = fractionalStyle, textAlign = TextAlign.Center)
        } else if (showTenths) {
            Text(text = ".", style = fractionalStyle)
            Text(text = tenths.toString(), style = fractionalStyle, textAlign = TextAlign.Center)
        }
    }
    }
}

fun formatSecondaryTime(timeMs: Long, padding: TimePadding = TimePadding.STANDARD): String {
    val totalSeconds = timeMs / 1000
    return formatClockReading(
        hours = 0, minutes = totalSeconds / 60, seconds = totalSeconds % 60,
        showHours = false, showMinutes = true, padding = padding,
    )
}

@Preview(showBackground = true, device = "spec:width=411dp,height=891dp")
@Composable
fun TimerScreenPreview() { MasterClockTheme { Box(modifier = Modifier.fillMaxSize()) { Text("Preview requires actual state") } } }
