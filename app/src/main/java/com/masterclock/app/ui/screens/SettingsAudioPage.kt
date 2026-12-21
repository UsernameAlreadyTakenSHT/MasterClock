package com.masterclock.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.masterclock.app.R
import com.masterclock.app.logic.*

/**
 * `ActivityResultContracts.GetContent()` (ACTION_GET_CONTENT) doesn't reliably support persistable
 * URI permissions -- only ACTION_OPEN_DOCUMENT does. Custom sound pickers were using GetContent()
 * with no `takePersistableUriPermission` call at all, so the read grant died with the app process:
 * the stored URI became unreadable on next launch, silently falling back to the default sound. This
 * helper takes the persistable grant right after picking, so callers only need
 * to switch their launcher to `ActivityResultContracts.OpenDocument()`.
 *
 * Returns whether it got one. A provider can refuse, and the URI used to be saved regardless: it
 * played for that session, and at the next launch the stored-settings check dropped it for want of
 * a grant -- correctly, since it could no longer be read -- with nothing to tell the user why their
 * sound had gone back to the default.
 */
private fun persistReadPermission(context: android.content.Context, uri: Uri): Boolean {
    return try {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    } catch (e: Exception) {
        Log.w("AudioSettingsPage", "Could not persist read permission for $uri", e)
        false
    }
}

@Composable
fun AudioSettingsPage(
    onPreviewSwitchSound: () -> Unit,
    onPreviewBeep: () -> Unit,
    onPreviewGong: () -> Unit,
    onPreviewFinalBeep: () -> Unit,
    onPreviewVoice: () -> Unit,
    onPreviewTickTock: () -> Unit,
    onStopTickTockPreview: () -> Unit,
    currentSettings: ChessClockSettings,
    onSettingsChanged: (ChessClockSettings) -> Unit
) {
    // The tick-tock's preview is two sounds a second apart: left to itself, its tock would fall on
    // whatever screen came next.
    val stopTickTockPreview by rememberUpdatedState(onStopTickTockPreview)
    DisposableEffect(Unit) { onDispose { stopTickTockPreview() } }
    // Or on no screen of the app's at all. Home pressed within the second leaves this page where it
    // is, composed and out of sight, and the tock sounded over the launcher.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { stopTickTockPreview() }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Spacer(Modifier.height(8.dp))

        SettingsSection(stringResource(R.string.settings_sound)) {
            Column {
                BehaviorSwitch(stringResource(R.string.settings_play_switch_sound), currentSettings.playSwitchSound, topRounded = true) { onSettingsChanged(currentSettings.copy(playSwitchSound = it)) }
                BehaviorSwitch(stringResource(R.string.settings_ticking_clock), currentSettings.tickTock) { onSettingsChanged(currentSettings.copy(tickTock = it)) }
                BehaviorSwitch(stringResource(R.string.settings_voice_announcements), currentSettings.voiceAnnouncementsEnabled) { onSettingsChanged(currentSettings.copy(voiceAnnouncementsEnabled = it)) }
                // The byoyomi seconds read aloud as a shogi timekeeper reads them, on its own switch:
                // it speaks with the announcements off. Reading them in Japanese whatever the app's
                // language is not built yet, and keeps its place: off, unanswering, nothing stored.
                BehaviorSwitch(stringResource(R.string.settings_spoken_byoyomi), currentSettings.spokenByoyomi) { onSettingsChanged(currentSettings.copy(spokenByoyomi = it)) }
                BehaviorSwitch(stringResource(R.string.settings_in_japanese_soon), false, enabled = false, bottomRounded = true) {}
            }
        }

        SettingsSection(stringResource(R.string.settings_timer_alerts)) {
            Column {
                val beepEnabled = currentSettings.beepThreshold != BeepCountdownThreshold.OFF
                BehaviorSwitch(
                    label = stringResource(R.string.settings_countdown_beep),
                    checked = beepEnabled,
                    topRounded = true
                ) { enabled ->
                    onSettingsChanged(currentSettings.copy(beepThreshold = if (enabled) BeepCountdownThreshold.THREE_SEC else BeepCountdownThreshold.OFF))
                }
                if (beepEnabled) {
                    Surface(
                        color = Color.Transparent,
                        modifier = Modifier.fillMaxWidth().segment(first = false, last = false).padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        val options = listOf(BeepCountdownThreshold.THREE_SEC, BeepCountdownThreshold.TEN_SEC)
                        ChoiceRow(Modifier.fillMaxWidth()) {
                            options.forEachIndexed { i, t ->
                                val label = if (t == BeepCountdownThreshold.THREE_SEC) "3s" else "10s"
                                ChoiceSegment(
                                    selected = currentSettings.beepThreshold == t,
                                    onClick = { onSettingsChanged(currentSettings.copy(beepThreshold = t)) },
                                    shape = SegmentedButtonDefaults.itemShape(i, options.size),
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                }
                BehaviorSwitch(stringResource(R.string.settings_triple_beep), currentSettings.tripleBeepTimeUp, bottomRounded = true) { onSettingsChanged(currentSettings.copy(tripleBeepTimeUp = it)) }
            }
        }

        SettingsSection(stringResource(R.string.settings_haptics)) {
            Column {
                BehaviorSwitch(stringResource(R.string.settings_haptic_switch), currentSettings.hapticFeedback, topRounded = true) { onSettingsChanged(currentSettings.copy(hapticFeedback = it)) }

                val hapticEnabled = currentSettings.hapticCountdownThreshold != BeepCountdownThreshold.OFF
                BehaviorSwitch(
                    label = stringResource(R.string.settings_haptic_countdown),
                    checked = hapticEnabled,
                    bottomRounded = !hapticEnabled
                ) { enabled ->
                    onSettingsChanged(currentSettings.copy(hapticCountdownThreshold = if (enabled) BeepCountdownThreshold.THREE_SEC else BeepCountdownThreshold.OFF))
                }
                if (hapticEnabled) {
                    Surface(
                        color = Color.Transparent,
                        modifier = Modifier.fillMaxWidth().segment(first = false, last = true).padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        val options = listOf(BeepCountdownThreshold.THREE_SEC, BeepCountdownThreshold.TEN_SEC)
                        ChoiceRow(Modifier.fillMaxWidth()) {
                            options.forEachIndexed { i, t ->
                                val label = if (t == BeepCountdownThreshold.THREE_SEC) "3s" else "10s"
                                ChoiceSegment(
                                    selected = currentSettings.hapticCountdownThreshold == t,
                                    onClick = { onSettingsChanged(currentSettings.copy(hapticCountdownThreshold = t)) },
                                    shape = SegmentedButtonDefaults.itemShape(i, options.size),
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                }
            }
        }

        SettingsSection(stringResource(R.string.settings_output_volume)) {
            Column {
                BehaviorSwitch(
                    label = stringResource(R.string.settings_use_media_output),
                    checked = currentSettings.audioOutputMedia,
                    topRounded = true
                ) { onSettingsChanged(currentSettings.copy(audioOutputMedia = it)) }

                Column(
                    modifier = Modifier.fillMaxWidth().segment(first = false, last = true).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column {
                        Text(stringResource(R.string.settings_sounds_volume), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        SettledSlider(
                            value = currentSettings.soundsVolume,
                            onValueSettled = { onSettingsChanged(currentSettings.copy(soundsVolume = it)) },
                        )
                    }
                    Column {
                        Text(stringResource(R.string.settings_voice_volume), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        SettledSlider(
                            value = currentSettings.voiceVolume,
                            onValueSettled = { onSettingsChanged(currentSettings.copy(voiceVolume = it)) },
                        )
                    }
                }
            }
        }

        SettingsSection(stringResource(R.string.settings_sound_previews)) {
            Column(
                modifier = Modifier.fillMaxWidth().segment(first = true, last = true).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onPreviewSwitchSound, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp)) { Text(stringResource(R.string.settings_switch), style = MaterialTheme.typography.labelSmall) }
                    Button(onClick = onPreviewBeep, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp)) { Text(stringResource(R.string.settings_beep), style = MaterialTheme.typography.labelSmall) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onPreviewGong, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp)) { Text(stringResource(R.string.settings_gong), style = MaterialTheme.typography.labelSmall) }
                    Button(onClick = onPreviewFinalBeep, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp)) { Text(stringResource(R.string.settings_final), style = MaterialTheme.typography.labelSmall) }
                }
                // Named as its switch above is, and a row of its own like the voice: the two names are
                // too long, in most languages, to share one.
                Button(onClick = onPreviewTickTock, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp)) { Text(stringResource(R.string.settings_ticking_clock), style = MaterialTheme.typography.labelSmall) }
                Button(onClick = onPreviewVoice, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp)) { Text(stringResource(R.string.settings_voice_announcement), style = MaterialTheme.typography.labelSmall) }
            }
        }

        SettingsSection(stringResource(R.string.settings_custom_sounds)) {
            val context = LocalContext.current
            val soundNotKeptText = stringResource(R.string.toast_sound_not_kept)
            // A sound the app cannot keep access to is refused now rather than accepted for one
            // session and dropped at the next launch.
            // A sound replaced or cleared gives its grant back. Each pick took a persistable grant and
            // none was ever released: they piled up -- Android caps them per app -- for files the app
            // no longer plays. Kept while another of the four sounds is the same file.
            fun change(old: String?, next: ChessClockSettings) {
                onSettingsChanged(next)
                if (old == null) return
                val inUse = listOf(next.customBeepUri, next.customGongUri, next.customFinalBeepUri, next.customSwitchUri).contains(old)
                if (!inUse) runCatching { context.contentResolver.releasePersistableUriPermission(old.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
            fun keep(uri: Uri, old: String?, apply: (String) -> ChessClockSettings) {
                if (persistReadPermission(context, uri)) change(old, apply(uri.toString()))
                else android.widget.Toast.makeText(context, soundNotKeptText, android.widget.Toast.LENGTH_LONG).show()
            }
            val switchLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { keep(it, currentSettings.customSwitchUri) { s -> currentSettings.copy(customSwitchUri = s) } } }
            val beepLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { keep(it, currentSettings.customBeepUri) { s -> currentSettings.copy(customBeepUri = s) } } }
            val finalBeepLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { keep(it, currentSettings.customFinalBeepUri) { s -> currentSettings.copy(customFinalBeepUri = s) } } }
            val gongLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { keep(it, currentSettings.customGongUri) { s -> currentSettings.copy(customGongUri = s) } } }

            Column {
                CustomSoundItem(
                    label = stringResource(R.string.settings_beep_countdown_sound),
                    uri = currentSettings.customBeepUri,
                    topRounded = true,
                    onClear = { change(currentSettings.customBeepUri, currentSettings.copy(customBeepUri = null)) }
                ) { beepLauncher.launchOrSay(context, arrayOf("audio/*")) }
                CustomSoundItem(
                    label = stringResource(R.string.settings_gong_mode_sound),
                    uri = currentSettings.customGongUri,
                    onClear = { change(currentSettings.customGongUri, currentSettings.copy(customGongUri = null)) }
                ) { gongLauncher.launchOrSay(context, arrayOf("audio/*")) }
                CustomSoundItem(
                    label = stringResource(R.string.settings_final_beep_sound),
                    uri = currentSettings.customFinalBeepUri,
                    onClear = { change(currentSettings.customFinalBeepUri, currentSettings.copy(customFinalBeepUri = null)) }
                ) { finalBeepLauncher.launchOrSay(context, arrayOf("audio/*")) }
                CustomSoundItem(
                    label = stringResource(R.string.settings_switch_sound),
                    uri = currentSettings.customSwitchUri,
                    bottomRounded = true,
                    onClear = { change(currentSettings.customSwitchUri, currentSettings.copy(customSwitchUri = null)) }
                ) { switchLauncher.launchOrSay(context, arrayOf("audio/*")) }
            }
        }
        Spacer(Modifier.height(64.dp))
    }
}
