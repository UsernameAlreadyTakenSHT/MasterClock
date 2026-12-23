package com.masterclock.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.masterclock.app.BuildConfig
import com.masterclock.app.R
import com.masterclock.app.logic.*

@Composable
fun ModesSettingsPage(currentSettings: ChessClockSettings, onSettingsChanged: (ChessClockSettings) -> Unit, onOmniClick: () -> Unit) {
    // Saveable: a theme or language change recreated the page on Player 1's tab, and the next edit
    // meant for Player 2 went to Player 1.
    var selectedPlayerTab by rememberSaveable { mutableIntStateOf(0) }
    var showChangelog by rememberSaveable { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (currentSettings.differentSettingsPerPlayer) {
            PrimaryTabRow(selectedTabIndex = selectedPlayerTab, modifier = Modifier.padding(vertical = 4.dp)) {
                Tab(selected = selectedPlayerTab == 0, onClick = { selectedPlayerTab = 0 }) { OneLineText(stringResource(R.string.common_player_n, 1), Modifier.padding(horizontal = 6.dp, vertical = 12.dp), style = MaterialTheme.typography.titleSmall, minSize = tabLabelFloor()) }
                Tab(selected = selectedPlayerTab == 1, onClick = { selectedPlayerTab = 1 }) { OneLineText(stringResource(R.string.common_player_n, 2), Modifier.padding(horizontal = 6.dp, vertical = 12.dp), style = MaterialTheme.typography.titleSmall, minSize = tabLabelFloor()) }
            }
        }

        val targetP = if (!currentSettings.differentSettingsPerPlayer) {
            currentSettings.main
        } else {
            if (selectedPlayerTab == 0) currentSettings.p1Custom else currentSettings.p2Custom.followingModeOf(currentSettings.p1Custom)
        }

        fun updateTarget(newP: PlayerSettings) {
            val newSettings = if (!currentSettings.differentSettingsPerPlayer) {
                currentSettings.copy(main = newP, p1Custom = newP, p2Custom = newP)
            } else {
                if (selectedPlayerTab == 0) {
                    currentSettings.copy(
                        p1Custom = newP,
                        p2Custom = currentSettings.p2Custom.followingModeOf(newP)
                    )
                } else {
                    currentSettings.copy(p2Custom = newP)
                }
            }
            onSettingsChanged(newSettings)
        }

        Spacer(Modifier.height(8.dp))
        if (!currentSettings.differentSettingsPerPlayer || selectedPlayerTab == 0) {
            ModeSelectionPanel(
                p = targetP,
                isOneForAll = currentSettings.isOneForAll,
                onUpdateP = { p: PlayerSettings -> updateTarget(p) },
                onUpdateOneForAll = { b: Boolean -> onSettingsChanged(currentSettings.copy(isOneForAll = b)) },
                onOmniClick = onOmniClick
            )
        }

        TimeParameterPanel(
            p = targetP,
            settings = currentSettings,
            onUpdate = { p: PlayerSettings -> updateTarget(p) },
            onUpdateSettings = onSettingsChanged,
            isSecondPlayerTab = currentSettings.differentSettingsPerPlayer && selectedPlayerTab == 1,
        )

        if (!FlavorConfig.hasFullSettingsTabs()) {
            Spacer(Modifier.height(24.dp))
            SettingsSection(stringResource(R.string.settings_system_behavior)) {
                BehaviorSwitch(
                    label = stringResource(R.string.settings_keep_awake),
                    checked = currentSettings.forceScreenOn,
                    topRounded = true
                ) {
                    onSettingsChanged(currentSettings.copy(forceScreenOn = it))
                }
                BehaviorSwitch(
                    label = stringResource(R.string.settings_fullscreen),
                    checked = currentSettings.fullscreenMode
                ) {
                    onSettingsChanged(currentSettings.copy(fullscreenMode = it))
                }
                BehaviorSwitch(
                    label = stringResource(R.string.settings_sound),
                    checked = currentSettings.playSwitchSound
                ) {
                    onSettingsChanged(currentSettings.copy(playSwitchSound = it, tripleBeepTimeUp = it))
                }
                BehaviorSwitch(
                    label = stringResource(R.string.settings_haptic_feedback),
                    checked = currentSettings.hapticFeedback,
                    bottomRounded = true
                ) {
                    onSettingsChanged(currentSettings.copy(hapticFeedback = it))
                }
            }
            // Last, in the builds with this page alone: Complete and Standard have it in Display.
            Spacer(Modifier.height(24.dp))
            FontChoice(currentSettings, onSettingsChanged)
            // These builds have no Theme section to put it under, so it has its own.
            Spacer(Modifier.height(24.dp))
            SettingsSection(stringResource(R.string.settings_colors)) { ColorsChoice(currentSettings, onSettingsChanged) }
        }

        if (!FlavorConfig.hasMoreTab()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showChangelog = true }
                    .padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
                Text(AppInfo.BUILD_DATE, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
            }
        }

        Spacer(Modifier.height(64.dp))
    }

    if (showChangelog) {
        ChangelogCreditsDialog(onDismiss = { showChangelog = false })
    }
}
