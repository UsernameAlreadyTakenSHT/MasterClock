package com.masterclock.app.ui.screens

import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.selection.toggleable
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withLink
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import com.masterclock.app.R
import com.masterclock.app.logic.*
import com.masterclock.app.ui.theme.clockFamily
import com.masterclock.app.ui.theme.hasDynamicColors
import com.masterclock.app.BuildConfig

@Composable
fun FontChoice(currentSettings: ChessClockSettings, onSettingsChanged: (ChessClockSettings) -> Unit) {
    SettingsSection(stringResource(R.string.settings_font)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FontFaces(currentSettings, onSettingsChanged)
            if (currentSettings.appFont != AppFont.SYSTEM) FontMonoSwitch(currentSettings, onSettingsChanged, topRounded = true)
        }
    }
}

/**
 * System or Noto. Two faces, and Noto's fixed-width cut as a switch under Noto, [FontMonoSwitch]:
 * three buttons did not fit one line, and broken in two they left "Noto Sans Mono" alone, apart
 * from its own family. The setting keeps its three values; System has no fixed-width cut, so the
 * switch is Noto's only.
 */
@Composable
fun FontFaces(currentSettings: ChessClockSettings, onSettingsChanged: (ChessClockSettings) -> Unit) {
    val noto = currentSettings.appFont != AppFont.SYSTEM
    ChoiceRow(Modifier.fillMaxWidth()) {
        listOf(AppFont.SYSTEM, AppFont.NOTO_SANS).forEach { f ->
            ChoiceSegment(
                selected = if (f == AppFont.SYSTEM) !noto else noto,
                // Noto chosen again keeps its cut: the switch below says which.
                onClick = { if ((f == AppFont.SYSTEM) == noto) onSettingsChanged(currentSettings.copy(appFont = f)) },
                // Each name in its own face, so that the row shows what each choice gives.
                // Default for System, not null: null would take the theme's face, which is
                // Noto once Noto is chosen.
                label = { Text(f.label(), fontFamily = if (f == AppFont.SYSTEM) FontFamily.Default else f.clockFamily()) },
            )
        }
    }
}

/** Noto's fixed-width cut, named as the face it gives, which is a name and stays one in every language. */
@Composable
fun FontMonoSwitch(currentSettings: ChessClockSettings, onSettingsChanged: (ChessClockSettings) -> Unit, topRounded: Boolean) {
    BehaviorSwitch(
        AppFont.NOTO_SANS_MONO.label(),
        checked = currentSettings.appFont == AppFont.NOTO_SANS_MONO,
        topRounded = topRounded,
        bottomRounded = true,
    ) { mono -> onSettingsChanged(currentSettings.copy(appFont = if (mono) AppFont.NOTO_SANS_MONO else AppFont.NOTO_SANS)) }
}

/**
 * The interface's colours, as one row of buttons. Dynamic is left out where Android has no wallpaper
 * colours to give, before Android 12: a button that changes nothing is worse than none. Settings
 * that ask for it all the same -- restored from another phone -- show Blue chosen, which is what
 * they draw.
 */
@Composable
fun ColorsChoice(currentSettings: ChessClockSettings, onSettingsChanged: (ChessClockSettings) -> Unit) {
    val offered = AppColors.entries.filter { it != AppColors.DYNAMIC || hasDynamicColors }
    val drawn = currentSettings.appColors.takeIf { it in offered } ?: AppColors.BLUE
    ChoiceRow(Modifier.fillMaxWidth()) {
        offered.forEach { c ->
            ChoiceSegment(
                selected = drawn == c,
                onClick = { onSettingsChanged(currentSettings.copy(appColors = c)) },
                label = { Text(c.label()) },
            )
        }
    }
}

@Composable
fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column {
        Text(text = title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
        Column {
            content()
        }
    }
}

/**
 * What a [ModeCardRow] hands its cards. They were laid out in a Row and still ask for a weight;
 * the row shares its width out equally whatever they ask, so the weight is taken and not used.
 */
interface ModeCardRowScope {
    fun Modifier.weight(@Suppress("UNUSED_PARAMETER") weight: Float): Modifier = this
}

private object ModeCardRowCells : ModeCardRowScope

/**
 * A row of [ModeCard]s at equal widths, all as tall as the tallest, which breaks into lines when
 * a title's longest word does not fit a card.
 *
 * A title of several words may take two lines, and its card grows; a plain Row left the
 * neighbours at their own height. A single word too long for its card has nowhere to break but
 * in the middle -- "Progressi / ve", three to a row at a large font -- so the row holds fewer
 * cards to a line instead, in lines of equal length.
 */
@Composable
fun ModeCardRow(spacing: Dp, content: @Composable ModeCardRowScope.() -> Unit) {
    Layout(content = { ModeCardRowCells.content() }, modifier = Modifier.fillMaxWidth()) { measurables, constraints ->
        if (measurables.isEmpty()) return@Layout layout(constraints.minWidth, constraints.minHeight) {}
        val count = measurables.size
        val gap = spacing.roundToPx()
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else measurables.sumOf { it.maxIntrinsicWidth(Constraints.Infinity) } + gap * (count - 1)
        fun share(perLine: Int) = (width - gap * (perLine - 1)) / perLine
        val longestWord = measurables.maxOf { it.minIntrinsicWidth(Constraints.Infinity) }
        var perLine = count
        if (longestWord > share(count)) {
            for (lines in 2..count) {
                perLine = kotlin.math.ceil(count / lines.toFloat()).toInt()
                if (longestWord <= share(perLine)) break
            }
        }
        val lines = kotlin.math.ceil(count / perLine.toFloat()).toInt()
        // The last line may be shorter; its cards share the whole width all the same.
        val widths = List(count) { i -> share(if (i / perLine == lines - 1) count - perLine * (lines - 1) else perLine) }
        val height = measurables.mapIndexed { i, m -> m.maxIntrinsicHeight(widths[i]) }.max()
        val placeables = measurables.mapIndexed { i, m -> m.measure(Constraints.fixed(widths[i], height)) }
        layout(width, height * lines + gap * (lines - 1)) {
            var x = 0
            placeables.forEachIndexed { i, p ->
                if (i % perLine == 0) x = 0
                p.placeRelative(x, (i / perLine) * (height + gap))
                x += p.width + gap
            }
        }
    }
}

@Composable
fun ModeCard(title: String, selected: Boolean, modifier: Modifier = Modifier, compact: Boolean = false, onClick: () -> Unit) {
    val bgColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary 
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), 
        label = "cardBg",
        animationSpec = tween()
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary 
        else MaterialTheme.colorScheme.onSurfaceVariant, 
        label = "cardContent",
        animationSpec = tween()
    )
    
    // Selected, not only coloured: TalkBack read every card the same, current mode or not.
    Surface(
        selected = selected,
        onClick = onClick,
        // At least its usual height, and more when the title needs it. The height was fixed: a
        // title on two lines -- "Omni-Timer (beta)" at a large font -- was cut top and bottom.
        modifier = modifier.heightIn(min = if (compact) 40.dp else 48.dp).fillMaxHeight().fillMaxWidth(),
        color = bgColor, 
        contentColor = contentColor, 
        shape = RoundedCornerShape(12.dp)
    ) { 
        // Padded, so that a title never runs to the card's edge, and centred line by line: a
        // second line used to start at the left under a centred first one.
        Box(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
            Text(
                text = title,
                style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.Black else FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        } 
    }
}

/** The outer corners of a group of rows, the corners where two rows meet, and the gap between them. */
internal val SegmentOuterRadius = 20.dp
internal val SegmentInnerRadius = 4.dp
internal val SegmentGap = 2.dp

/**
 * A row's shape in Material 3 Expressive's segmented list: round where its group begins or ends,
 * nearly square where it meets a neighbour. The gap between rows replaces the dividers they had.
 */
internal fun segmentShape(first: Boolean, last: Boolean): RoundedCornerShape {
    val top = if (first) SegmentOuterRadius else SegmentInnerRadius
    val bottom = if (last) SegmentOuterRadius else SegmentInnerRadius
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/**
 * A block drawn by hand inside a group of rows -- a choice row under its switch, a field -- made one
 * segment of it: its shape, the rows' tint, and the gap below unless it ends the group.
 */
@Composable
internal fun Modifier.segment(first: Boolean, last: Boolean): Modifier =
    padding(bottom = if (last) 0.dp else SegmentGap)
        .clip(segmentShape(first, last))
        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))

/**
 * The title of a settings row: 15sp and bold. Between Material's body text, 14sp, which looked
 * smaller than the phone's own settings, and Android's 16sp regular, which is lighter, shows two
 * rows fewer a screen, and already wraps "Clignoter quand le temps est bas (<10 s)" at 411dp.
 */
@Composable
@ReadOnlyComposable
internal fun settingsRowTitle(): TextStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp)

@Composable
fun BehaviorSwitch(
    label: String, 
    checked: Boolean, 
    enabled: Boolean = true,
    topRounded: Boolean = false,
    bottomRounded: Boolean = false,
    onCheckedChange: (Boolean) -> Unit
) {
    val shape = segmentShape(topRounded, bottomRounded)

    Column(Modifier.padding(bottom = if (bottomRounded) 0.dp else SegmentGap)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                // The whole row is the switch. Clickable beside a Switch of its own, it was two stops
                // for TalkBack: the label with no state, then "on" with no label.
                .toggleable(
                    value = checked,
                    enabled = enabled,
                    role = androidx.compose.ui.semantics.Role.Switch,
                    indication = androidx.compose.foundation.LocalIndication.current,
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    onValueChange = onCheckedChange,
                )
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                // 12dp kept clear of the switch: at its own size, a long title ran into it at 360dp
                // ("Fischer FIDE (bonus dès le coup 0)") and a short one did at a larger font.
                modifier = Modifier.weight(1f).padding(end = 12.dp),
                // Hyphenated when a word is longer than the line: Dutch has them, and
                // "Percentagewaarschuwingen" broke wherever the line ended, without a mark.
                style = settingsRowTitle().copy(hyphens = Hyphens.Auto),
                fontWeight = FontWeight.Bold,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
            )
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
                // At its own size, 52 by 32dp, as Android's settings have it. Scaled to 0.85 it read as
                // smaller than the phone's own switches beside a title of the same weight.
                colors = SwitchDefaults.colors(),
                // Expressive's switch says "on" twice: by its side, and by a check in its thumb.
                thumbContent = if (checked) {
                    { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(SwitchDefaults.IconSize)) }
                } else null,
            )
        }
    }
}

@Composable
fun HMSInput(label: String, timeMs: Long, onTimeChange: (Long) -> Unit) {
    val totalSeconds = timeMs / 1000
    val h = (totalSeconds / 3600).toInt()
    val m = ((totalSeconds % 3600) / 60).toInt()
    val s = (totalSeconds % 60).toInt()

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TimeField(h.toString(), "h", Modifier.weight(1f)) {
                val newH = it.toIntOrNull()?.coerceIn(0, 23) ?: 0
                onTimeChange((newH * 3600000L) + (m * 60000L) + (s * 1000L))
            }
            TimeField(m.toString(), "m", Modifier.weight(1f)) {
                val newM = it.toIntOrNull()?.coerceIn(0, 59) ?: 0
                onTimeChange((h * 3600000L) + (newM * 60000L) + (s * 1000L))
            }
            TimeField(s.toString(), "s", Modifier.weight(1f)) {
                val newS = it.toIntOrNull()?.coerceIn(0, 59) ?: 0
                onTimeChange((h * 3600000L) + (m * 60000L) + (newS * 1000L))
            }
        }
    }
}

@Composable
fun TimeField(value: String, suffix: String, modifier: Modifier = Modifier, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = if (value == "0") "" else value,
        // Digits only. The number keyboard also offers "-" and ".", which read as no number at all
        // and took the whole unit to zero.
        onValueChange = { typed -> typed.filter(Char::isDigit).take(2).let { if (it.length == typed.length) onValueChange(it) } },
        modifier = modifier,
        minLines = 1,
        placeholder = { Text("00") },
        suffix = { Text(suffix, style = MaterialTheme.typography.bodySmall) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        shape = RoundedCornerShape(12.dp),
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium,
        colors = OutlinedTextFieldDefaults.colors()
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FidePeriodsPanel(p: PlayerSettings, onUpdate: (PlayerSettings) -> Unit) {
    SettingsSection(stringResource(R.string.settings_fide_config)) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val periods = p.fidePeriods

            periods.forEachIndexed { index, period ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.settings_period_n, index + 1), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            if (periods.size > 1) {
                                IconButton(
                                    onClick = {
                                        onUpdate(p.copy(fidePeriods = withPeriodRemoved(periods, index)))
                                    }
                                ) { Icon(Icons.Default.Delete, stringResource(R.string.common_remove)) }
                            }
                        }

                        ChoiceRow(Modifier.fillMaxWidth()) {
                            ChoiceSegment(
                                selected = !period.isFischer && !period.hasDelay,
                                onClick = {
                                    val newList = periods.toMutableList().apply { this[index] = period.copy(isFischer = false, hasDelay = false) }
                                    onUpdate(p.copy(fidePeriods = newList))
                                },
                                shape = SegmentedButtonDefaults.itemShape(0, 3),
                                label = { Text("Sudden Death") }
                            )
                            ChoiceSegment(
                                selected = period.isFischer,
                                onClick = {
                                    val newList = periods.toMutableList().apply { this[index] = period.copy(isFischer = true, hasDelay = false) }
                                    onUpdate(p.copy(fidePeriods = newList))
                                },
                                shape = SegmentedButtonDefaults.itemShape(1, 3),
                                label = { Text("Fischer") }
                            )
                            ChoiceSegment(
                                selected = !period.isFischer && period.hasDelay,
                                onClick = {
                                    val newList = periods.toMutableList().apply { this[index] = period.copy(isFischer = false, hasDelay = true) }
                                    onUpdate(p.copy(fidePeriods = newList))
                                },
                                shape = SegmentedButtonDefaults.itemShape(2, 3),
                                label = { Text("US Delay") }
                            )
                        }

                        HMSInput(stringResource(R.string.settings_duration), period.timeMs) { time ->
                            val newList = periods.toMutableList().apply { this[index] = period.copy(timeMs = time) }
                            onUpdate(p.copy(fidePeriods = newList))
                        }

                        if (period.isFischer) {
                            HMSInput(stringResource(R.string.settings_increment), period.incrementMs) { inc ->
                                val newList = periods.toMutableList().apply { this[index] = period.copy(incrementMs = inc) }
                                onUpdate(p.copy(fidePeriods = newList))
                            }
                        } else if (period.hasDelay) {
                            HMSInput(stringResource(R.string.settings_delay), period.incrementMs) { inc ->
                                val newList = periods.toMutableList().apply { this[index] = period.copy(incrementMs = inc) }
                                onUpdate(p.copy(fidePeriods = newList))
                            }
                        }

                        if (index < periods.size - 1 || periods.size < 5) {
                            val isLast = index == periods.size - 1
                            // The count is a total from the start of the game -- 60 for "60'/20" after
                            // a 40-move first period -- and one that does not pass the total before it
                            // is read as moves within its own period: 40, 20 is 40, 60 (fideMoveTotals).
                            // It said so as an error, "more than 40", which the clock no longer holds
                            // to; it says now what the clock will count.
                            val movesBefore = fideMoveTotals(periods).take(index).lastOrNull { it > 0 } ?: 0
                            val readAsMore = !isLast && period.movesToNext in 1..movesBefore
                            OutlinedTextField(
                                value = if (period.movesToNext == 0) "" else period.movesToNext.toString(),
                                onValueChange = {
                                    // Digits only, and no more than four: anything else parsed to
                                    // nothing and emptied the field while it was being typed.
                                    val digits = it.filter(Char::isDigit).take(4)
                                    val moves = digits.toIntOrNull() ?: 0
                                    val newList = periods.toMutableList().apply { this[index] = period.copy(movesToNext = moves) }
                                    onUpdate(p.copy(fidePeriods = newList))
                                },
                                label = {
                                    Text(if (isLast) stringResource(R.string.settings_moves_unlock) else stringResource(R.string.settings_moves_until_period, index + 2))
                                },
                                placeholder = { Text(if (isLast) stringResource(R.string.common_optional) else "40") },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                supportingText = when {
                                    readAsMore -> { { Text(pluralStringResource(R.plurals.settings_moves_read_as_more, period.movesToNext, period.movesToNext, movesBefore + period.movesToNext)) } }
                                    isLast && period.movesToNext == 0 -> { { Text(stringResource(R.string.settings_final_period)) } }
                                    else -> null
                                },
                                colors = OutlinedTextFieldDefaults.colors()
                            )
                        }
                    }
                }
            }

            if (periods.size < 5) {
                Button(
                    onClick = { onUpdate(p.copy(fidePeriods = withPeriodAdded(periods))) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Add, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_add_period))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhasesPanel(
    p: PlayerSettings,
    settings: ChessClockSettings,
    onUpdateP: (PlayerSettings) -> Unit,
    onUpdateSettings: (ChessClockSettings) -> Unit
) {
    SettingsSection(stringResource(R.string.settings_phases_config)) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            BehaviorSwitch(stringResource(R.string.settings_repeat_phases), settings.loopPhases, topRounded = true, bottomRounded = true) { onUpdateSettings(settings.copy(loopPhases = it)) }

            BehaviorSwitch(stringResource(R.string.settings_pause_until_tap), settings.pauseUntilTap, topRounded = true, bottomRounded = true) { onUpdateSettings(settings.copy(pauseUntilTap = it)) }
            // A pause that waits for a tap has no length to set.
            if (!settings.pauseUntilTap) {
                HMSInput(stringResource(R.string.settings_pause_between_phases), settings.pauseBetweenPhasesMs) { onUpdateSettings(settings.copy(pauseBetweenPhasesMs = it)) }
            }

            BehaviorSwitch(stringResource(R.string.settings_allow_skip), settings.allowPhaseSkip, topRounded = true, bottomRounded = true) { onUpdateSettings(settings.copy(allowPhaseSkip = it)) }

            val phases = p.phases
            phases.forEachIndexed { index, phase ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = phase.name,
                                onValueChange = { name ->
                                    val newList = phases.toMutableList().apply { this[index] = phase.copy(name = name.take(MAX_NOTE_TITLE_CHARS)) }
                                    onUpdateP(p.copy(phases = newList))
                                },
                                label = { Text(stringResource(R.string.settings_phase_n_name, index + 1)) },
                                placeholder = { Text(stringResource(R.string.settings_phase_placeholder)) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                colors = OutlinedTextFieldDefaults.colors()
                            )
                            if (phases.size > 1) {
                                IconButton(onClick = {
                                    val newList = phases.toMutableList().apply { removeAt(index) }
                                    onUpdateP(p.copy(phases = newList))
                                }) { Icon(Icons.Default.Delete, stringResource(R.string.common_remove)) }
                            }
                        }

                        HMSInput(stringResource(R.string.settings_duration), phase.timeMs) { time ->
                            val newList = phases.toMutableList().apply { this[index] = phase.copy(timeMs = time) }
                            onUpdateP(p.copy(phases = newList))
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            // Said the other way round from the stored flag: "Auto Advance" named what the
                            // phase does by default and left unsaid what turning it off did, which was
                            // read as a way to move on early -- the skip setting's job.
                            BehaviorSwitch(stringResource(R.string.settings_wait_tap_at_end), !phase.autoAdvance, topRounded = true, bottomRounded = true) { wait ->
                                val newList = phases.toMutableList().apply { this[index] = phase.copy(autoAdvance = !wait) }
                                onUpdateP(p.copy(phases = newList))
                            }
                        }

                        BehaviorSwitch(stringResource(R.string.settings_flag_on_end), checked = phase.flagOnEnd, topRounded = true, bottomRounded = true) { flag ->
                            val newList = phases.toMutableList().apply { this[index] = phase.copy(flagOnEnd = flag) }
                            onUpdateP(p.copy(phases = newList))
                        }
                    }
                }
            }

            if (phases.size < 10) {
                Button(
                    onClick = {
                        // Unnamed: the clock shows "Phase N" and the voice says it in its own language.
                        // A name written in at creation was fixed in the language of the screen, and
                        // the voice read it as typed whatever language it spoke.
                        val newList = phases + GamePhase()
                        onUpdateP(p.copy(phases = newList))
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Add, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.omni_cfg_add_phase))
                }
            }
        }
    }
}

@Composable
fun ToolCard(
    title: String, 
    icon: ImageVector, 
    modifier: Modifier = Modifier,
    topRounded: Boolean = false,
    bottomRounded: Boolean = false,
    onClick: () -> Unit
) {
    val shape = segmentShape(topRounded, bottomRounded)

    Column(Modifier.padding(bottom = if (bottomRounded) 0.dp else SegmentGap)) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
                // Two lines, then an ellipsis. Held to one, a title too long for the row was cut
                // where the row ended, with nothing to say so: "Manuel des moteurs de".
                Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun RandomModePanel(p: PlayerSettings, onUpdate: (PlayerSettings) -> Unit, drawnByPlayerOne: Boolean = false) {
    SettingsSection(if (p.mode == TimerMode.RANDOM) stringResource(R.string.settings_random_config) else stringResource(R.string.settings_hidden_config)) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            // One draw for both players, from player 1's settings (drawRandomTimeControl). Player 2's
            // ranges and rounding were offered here, kept, and never read; only the percentages are
            // theirs.
            if (drawnByPlayerOne) {
                Text(stringResource(R.string.settings_random_shared_draw), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                BehaviorSwitch(stringResource(R.string.settings_rounded_time), p.roundedTime, topRounded = true, bottomRounded = true) {
                    onUpdate(p.copy(roundedTime = it))
                }
            }

            if (p.mode == TimerMode.HIDDEN) {
                BehaviorSwitch(stringResource(R.string.settings_show_percentage), p.showHiddenPercentages, topRounded = true, bottomRounded = true) {
                    onUpdate(p.copy(showHiddenPercentages = it))
                }
            }

            if (drawnByPlayerOne) return@Column

            // Each field keeps what is typed in it. One bound used to drag the other along so that
            // the range could not invert, at every keystroke -- and a field being retyped is emptied
            // on the way, which took the other bound to zero. An inverted range is read as the same
            // range the right way round, where it is drawn and where it is stored; see randomRangeOf.
            Text(stringResource(R.string.settings_base_duration_range), style = MaterialTheme.typography.labelLarge)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                HMSInput(stringResource(R.string.settings_min_duration), p.randomMinTimeMs) { onUpdate(p.copy(randomMinTimeMs = it)) }
                HMSInput(stringResource(R.string.settings_max_duration), p.randomMaxTimeMs) { onUpdate(p.copy(randomMaxTimeMs = it)) }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Text(stringResource(R.string.settings_increment_range), style = MaterialTheme.typography.labelLarge)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                HMSInput(stringResource(R.string.settings_min_increment), p.randomMinIncMs) { onUpdate(p.copy(randomMinIncMs = it)) }
                HMSInput(stringResource(R.string.settings_max_increment), p.randomMaxIncMs) { onUpdate(p.copy(randomMaxIncMs = it)) }
            }
        }
    }
}

@Composable
fun ExportDataDialog(
    onDismiss: () -> Unit,
    onExportSettings: (Boolean) -> Unit,
    onExportAll: () -> Unit,
    onShare: (Boolean, Boolean) -> Unit
) {
    var includeLogs by rememberSaveable { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { 
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.FileUpload, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.share_export_title))
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.share_export_intro), style = MaterialTheme.typography.bodyMedium)
                
                BehaviorSwitch(
                    label = stringResource(R.string.share_include_history),
                    checked = includeLogs,
                    topRounded = true,
                    bottomRounded = true
                ) { includeLogs = it }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.settings_actions), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    
                    ExportOptionItem(
                        title = stringResource(R.string.share_qr),
                        description = stringResource(R.string.share_qr_desc),
                        icon = Icons.Default.QrCode
                    ) { onShare(false, true) }

                    ExportOptionItem(
                        title = stringResource(R.string.share_file),
                        description = stringResource(R.string.share_file_desc),
                        icon = Icons.Default.Share
                    ) { onShare(includeLogs, false) }

                    ExportOptionItem(
                        title = stringResource(R.string.share_export_storage),
                        description = stringResource(R.string.share_export_storage_desc),
                        icon = Icons.Default.Save
                    ) { onExportSettings(includeLogs) }

                    ExportOptionItem(
                        title = stringResource(R.string.share_export_full),
                        description = stringResource(R.string.share_export_full_desc),
                        icon = Icons.Default.PermMedia
                    ) { onExportAll() }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
        }
    )
}

@Composable
fun ImportDataDialog(
    onDismiss: () -> Unit,
    onImportSettings: () -> Unit,
    onImportAll: () -> Unit,
    onScanQr: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { 
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.FileDownload, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.share_import_title))
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.share_import_full_desc), style = MaterialTheme.typography.bodyMedium)
                
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportOptionItem(
                        title = stringResource(R.string.share_scan_qr),
                        description = stringResource(R.string.share_scan_qr_desc),
                        icon = Icons.Default.QrCodeScanner
                    ) { onScanQr() }

                    ExportOptionItem(
                        title = stringResource(R.string.share_import_json),
                        description = stringResource(R.string.share_import_json_desc),
                        icon = Icons.Default.Description
                    ) { onImportSettings() }

                    ExportOptionItem(
                        title = stringResource(R.string.share_import_full),
                        description = stringResource(R.string.share_restore_full_desc),
                        icon = Icons.Default.UploadFile
                    ) { onImportAll() }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
        }
    )
}

@Composable
private fun ExportOptionItem(
    title: String,
    description: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                Text(description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun ColorRow(selectedColor: Long, compact: Boolean = false, onColorSelected: (Long) -> Unit) {
    val colors = remember { listOf(0xFF4CAF50, 0xFF2196F3, 0xFFF44336, 0xFFFFEB3B, 0xFFFF9800, 0xFF000000, 0xFF9E9E9E, 0xFFFFFFFF) }
    // In the order of [colors]. Eight swatches on eight rows read "Button" to TalkBack, sixty-four times.
    val colorNames = listOf(
        stringResource(R.string.color_green), stringResource(R.string.color_blue), stringResource(R.string.color_red), stringResource(R.string.color_yellow),
        stringResource(R.string.color_orange), stringResource(R.string.color_black), stringResource(R.string.color_grey), stringResource(R.string.color_white),
    )
    var showPicker by rememberSaveable { mutableStateOf(false) }
    // compact keeps the row narrow enough to share its line with a leading label (Omni's
    // per-player color list) instead of overflowing the last swatch off-screen.
    val pickerSize = if (compact) 32.dp else 36.dp
    val gap = if (compact) 6.dp else 8.dp

    // The swatches share what width there is. At a fixed 32dp the row was some 365dp wide, and on a
    // 360dp phone the last of them -- white, part of grey -- fell off the edge and could not be
    // tapped, on every colour row of the Display tab. Wide enough, nothing changes.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    val fitting = (maxWidth - pickerSize - 1.dp - gap * (colors.size + 1)) / colors.size
    val swatchSize = minOf(if (compact) 28.dp else 32.dp, fitting).coerceAtLeast(20.dp)
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
        Surface(onClick = { showPicker = true }, modifier = Modifier.size(pickerSize), shape = CircleShape, color = Color.Transparent, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            val gradient = remember { androidx.compose.ui.graphics.Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)) }
            Box(modifier = Modifier.fillMaxSize().background(brush = gradient), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.ColorLens, stringResource(R.string.settings_pick_colour), tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
        VerticalDivider(modifier = Modifier.height(24.dp))
        colors.forEachIndexed { index, colorVal ->
            val isSelected = selectedColor == colorVal
            val colorName = colorNames[index]
            Surface(
                selected = isSelected,
                onClick = { if (!isSelected) onColorSelected(colorVal) },
                modifier = Modifier.size(swatchSize).semantics { contentDescription = colorName },
                shape = CircleShape,
                color = Color(colorVal),
                border = BorderStroke(width = if (isSelected) 2.dp else 1.dp, color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
            ) {}
        }
    }
    }

    if (showPicker) {
        ColorPickerDialog(
            initialColor = Color(selectedColor),
            onDismiss = { showPicker = false },
            onColorSelected = {
                onColorSelected(it.toArgb().toLong() and 0xFFFFFFFFL)
                showPicker = false
            }
        )
    }
}

@Composable
fun ColorPickerDialog(initialColor: Color, onDismiss: () -> Unit, onColorSelected: (Color) -> Unit) {
    var r by rememberSaveable { mutableFloatStateOf(initialColor.red) }
    var g by rememberSaveable { mutableFloatStateOf(initialColor.green) }
    var b by rememberSaveable { mutableFloatStateOf(initialColor.blue) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_select_custom_color)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(8.dp)).background(Color(r, g, b)))
                Text(stringResource(R.string.settings_color_red, (r * 255).toInt()))
                Slider(value = r, onValueChange = { r = it })
                Text(stringResource(R.string.settings_color_green, (g * 255).toInt()))
                Slider(value = g, onValueChange = { g = it })
                Text(stringResource(R.string.settings_color_blue, (b * 255).toInt()))
                Slider(value = b, onValueChange = { b = it })
            }
        },
        confirmButton = { Button(onClick = { onColorSelected(Color(r, g, b)) }) { Text(stringResource(R.string.common_select)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } }
    )
}

@Composable
fun SimulatedScreen(settings: ChessClockSettings, onSettingsChanged: (ChessClockSettings) -> Unit) {
    val count = settings.numberOfPlayers
    val mapping = if (settings.playerMapping.size < 4) listOf(1, 2, 3, 4) else settings.playerMapping

    fun cycleSlot(idx: Int) {
        val currentP = mapping[idx]
        val nextP = (currentP % count) + 1
        val newMapping = mapping.toMutableList()
        val otherIdx = newMapping.indexOf(nextP)
        if (otherIdx != -1) newMapping[otherIdx] = currentP
        newMapping[idx] = nextP
        onSettingsChanged(settings.copy(playerMapping = newMapping))
    }

    Surface(
        modifier = Modifier.fillMaxWidth().height(200.dp).padding(horizontal = 40.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.fillMaxSize().padding(8.dp)) {
            if (count == 3) {
                if (settings.multiPlayerLayout == MultiPlayerLayout.BALANCED) {
                    SimSlot(Modifier.weight(1f), stringResource(R.string.tools_player_short, mapping[0])) { cycleSlot(0) }
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        SimSlot(Modifier.weight(1f), stringResource(R.string.tools_player_short, mapping[1])) { cycleSlot(1) }
                        SimSlot(Modifier.weight(1f), stringResource(R.string.tools_player_short, mapping[2])) { cycleSlot(2) }
                    }
                } else {
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        SimSlot(Modifier.weight(1f), stringResource(R.string.tools_player_short, mapping[0])) { cycleSlot(0) }
                        SimSlot(Modifier.weight(1f), stringResource(R.string.tools_player_short, mapping[1])) { cycleSlot(1) }
                    }
                    SimSlot(Modifier.weight(1f), stringResource(R.string.tools_player_short, mapping[2])) { cycleSlot(2) }
                }
            } else { // 4 Players
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SimSlot(Modifier.weight(1f), stringResource(R.string.tools_player_short, mapping[0])) { cycleSlot(0) }
                    SimSlot(Modifier.weight(1f), stringResource(R.string.tools_player_short, mapping[1])) { cycleSlot(1) }
                }
                Spacer(Modifier.height(4.dp))
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SimSlot(Modifier.weight(1f), stringResource(R.string.tools_player_short, mapping[2])) { cycleSlot(2) }
                    SimSlot(Modifier.weight(1f), stringResource(R.string.tools_player_short, mapping[3])) { cycleSlot(3) }
                }
            }
        }
    }
}

@Composable
fun SimSlot(modifier: Modifier, label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, fontWeight = FontWeight.Black, fontSize = 18.sp, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
fun CustomSoundItem(
    label: String,
    uri: String?,
    topRounded: Boolean = false,
    bottomRounded: Boolean = false,
    onClear: () -> Unit,
    onPick: () -> Unit
) {
    val shape = segmentShape(topRounded, bottomRounded)

    Column(Modifier.padding(bottom = if (bottomRounded) 0.dp else SegmentGap)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, style = settingsRowTitle(), fontWeight = FontWeight.Bold)
                Text(
                    text = if (uri != null) stringResource(R.string.settings_sound_custom) else stringResource(R.string.settings_sound_default),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (uri != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (uri != null) {
                IconButton(onClick = onClear) {
                    Icon(Icons.Default.Clear, stringResource(R.string.settings_sound_clear), tint = MaterialTheme.colorScheme.error)
                }
            }
            IconButton(onClick = onPick) {
                Icon(
                    if (uri != null) Icons.Default.Edit else Icons.Default.Add,
                    if (uri != null) stringResource(R.string.settings_sound_change) else stringResource(R.string.settings_sound_choose)
                )
            }
        }
    }
}

/** The mode cards that stay in sight, by the number [ModeSelectionPanel] gives each: Sudden Death, Bonus, Move Timer, Hourglass, Byoyomi, FIDE Periods. */
private val COMMON_MODE_CARDS = setOf(0, 1, 2, 3, 4, 9)

@Composable
fun ModeSelectionPanel(p: PlayerSettings, isOneForAll: Boolean, onUpdateP: (PlayerSettings) -> Unit, onUpdateOneForAll: (Boolean) -> Unit, onOmniClick: () -> Unit) {
    val mainMode = when { 
        p.mode == TimerMode.SUDDEN_DEATH -> 0
        p.mode in listOf(TimerMode.FISCHER, TimerMode.BRONSTEIN, TimerMode.US_DELAY) -> 1
        p.mode.name.startsWith("MOVE_TIMER") -> 2
        p.mode == TimerMode.HOURGLASS -> 3
        p.mode.name.startsWith("BYOYOMI") -> 4
        p.mode.name.startsWith("CHRONO") -> 5
        p.mode.name.startsWith("MOVE_COUNTS") -> 6
        p.mode == TimerMode.GONG -> 8
        p.mode == TimerMode.FIDE_PERIODS -> 9
        p.mode == TimerMode.PHASES -> 10
        p.mode == TimerMode.RANDOM -> 11
        p.mode == TimerMode.HIDDEN -> 12
        // Staircase is stored as Fast Move's SHRINK, and shown as a mode of its own; see isStaircase.
        p.isStaircase -> 14
        p.mode == TimerMode.FAST_MOVE -> 13
        else -> 0 
    }

    // The grid of fifteen took two thirds of a phone's screen, and what a mode is set with starts
    // under it: every visit began with a scroll. The six most played stay in sight and the rest
    // fold away under one line, open whenever the mode in use is one of them -- a mode chosen is
    // never out of sight.
    val foldedMode = mainMode !in COMMON_MODE_CARDS
    var moreModes by rememberSaveable { mutableStateOf(foldedMode) }
    LaunchedEffect(foldedMode) { if (foldedMode) moreModes = true }

    SettingsSection(stringResource(R.string.settings_select_mode)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (FlavorConfig.currentFlavor == AppFlavor.MINI) {
                ModeCardRow(6.dp) {
                    ModeCard("Sudden Death", mainMode == 0, Modifier.weight(1f)) { if (mainMode != 0) onUpdateP(p.copy(mode = TimerMode.SUDDEN_DEATH)) }
                    // Tapping the card already chosen changes nothing. Each card sets its family's first
                    // variant, so a second tap on Bonus turned Bronstein or US Delay back into Fischer --
                    // and Move Timer, Byoyomi, Chronos and Move Counts did the same to theirs.
                    ModeCard("Bonus", mainMode == 1, Modifier.weight(1f)) { if (mainMode != 1) onUpdateP(p.copy(mode = TimerMode.FISCHER)) }
                    ModeCard("Move Timer", mainMode == 2, Modifier.weight(1f)) { if (mainMode != 2) onUpdateP(p.copy(mode = TimerMode.MOVE_TIMER_STANDARD)) }
                }
            } else {
                ModeCardRow(6.dp) {
                    if (FlavorConfig.isModeAllowed(TimerMode.SUDDEN_DEATH)) {
                        ModeCard("Sudden Death", mainMode == 0, Modifier.weight(1f)) { if (mainMode != 0) onUpdateP(p.copy(mode = TimerMode.SUDDEN_DEATH)) }
                    }
                    if (FlavorConfig.isModeAllowed(TimerMode.FISCHER)) {
                        ModeCard("Bonus", mainMode == 1, Modifier.weight(1f)) { if (mainMode != 1) onUpdateP(p.copy(mode = TimerMode.FISCHER)) }
                    }
                }
                // The tournament control and the one of go and shogi, straight after the two everyone
                // plays; FIDE Periods was ninth.
                ModeCardRow(6.dp) {
                    ModeCard("FIDE Periods", mainMode == 9, Modifier.weight(1f)) { if (mainMode != 9) onUpdateP(p.copy(mode = TimerMode.FIDE_PERIODS)) }
                    if (FlavorConfig.isModeAllowed(TimerMode.BYOYOMI_JAPANESE)) {
                        ModeCard("Byoyomi", mainMode == 4, Modifier.weight(1f)) { if (mainMode != 4) onUpdateP(p.copy(mode = TimerMode.BYOYOMI_JAPANESE)) }
                    }
                }
                ModeCardRow(6.dp) {
                    if (FlavorConfig.isModeAllowed(TimerMode.MOVE_TIMER_STANDARD)) {
                        ModeCard("Move Timer", mainMode == 2, Modifier.weight(1f)) { if (mainMode != 2) onUpdateP(p.copy(mode = TimerMode.MOVE_TIMER_STANDARD)) }
                    }
                    ModeCard("Hourglass", mainMode == 3, Modifier.weight(1f)) { if (mainMode != 3) onUpdateP(p.copy(mode = TimerMode.HOURGLASS)) }
                }
            }
            if (FlavorConfig.currentFlavor != AppFlavor.MINI) {
                Surface(
                    // Not over the mode in use. It opened itself for such a mode and then closed on
                    // a tap like any other time: the nine cards went, the chosen one with them, and
                    // no card in the grid was lit -- what the notes of 0.8.45 said could not happen.
                    onClick = { moreModes = !moreModes },
                    // Not a button at all then, rather than one that takes the tap and does nothing.
                    enabled = !foldedMode,
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Transparent,
                    // Open or closed, in the system's own words: the row read "More modes" either way.
                    modifier = Modifier.fillMaxWidth().testTag("more_modes").semantics {
                        if (!moreModes) expand { moreModes = true; true } else if (!foldedMode) collapse { moreModes = false; true }
                    },
                ) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            stringResource(R.string.settings_more_modes),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Icon(
                            if (moreModes) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            if (FlavorConfig.currentFlavor != AppFlavor.MINI && moreModes) {
                // The folded modes go by what they are for, the plainest first: a stopwatch and a move
                // counter; then the clocks that tighten as the game goes; then the ones for fun; and
                // last the two that are built by hand, Phases and then Omni, on a row of its own. They were in the order they
                // had been added in, Gong beside Move Counts and Phases beside Chronos.
                ModeCardRow(6.dp) {
                    ModeCard("Chronos", mainMode == 5, Modifier.weight(1f)) { if (mainMode != 5) onUpdateP(p.copy(mode = TimerMode.CHRONO_COUNTDOWN)) }
                    ModeCard("Move Counts", mainMode == 6, Modifier.weight(1f)) { if (mainMode != 6) onUpdateP(p.copy(mode = TimerMode.MOVE_COUNTS_UP)) }
                }
                ModeCardRow(6.dp) {
                    // Fast Move's variants are the ones that go by how fast a move is played; Staircase,
                    // which does not, was one of them, as Shrink, and is a mode of its own.
                    ModeCard("Fast Move", mainMode == 13, Modifier.weight(1f)) {
                        if (mainMode != 13) onUpdateP(p.copy(mode = TimerMode.FAST_MOVE, fastMoveMode = if (p.fastMoveMode == FastMoveType.SHRINK) FastMoveType.ACCELERATE else p.fastMoveMode))
                    }
                    ModeCard("Staircase", mainMode == 14, Modifier.weight(1f)) {
                        if (mainMode != 14) onUpdateP(p.copy(mode = TimerMode.FAST_MOVE, fastMoveMode = FastMoveType.SHRINK, fastMoveShrinkGrows = false))
                    }
                }
                ModeCardRow(6.dp) {
                    ModeCard("Random", mainMode == 11, Modifier.weight(1f)) { if (mainMode != 11) onUpdateP(p.copy(mode = TimerMode.RANDOM)) }
                    ModeCard("Hidden", mainMode == 12, Modifier.weight(1f)) { if (mainMode != 12) onUpdateP(p.copy(mode = TimerMode.HIDDEN)) }
                }
                ModeCardRow(6.dp) {
                    ModeCard("Gong", mainMode == 8, Modifier.weight(1f)) { if (mainMode != 8) onUpdateP(p.copy(mode = TimerMode.GONG)) }
                    ModeCard("Phases", mainMode == 10, Modifier.weight(1f)) { if (mainMode != 10) onUpdateP(p.copy(mode = TimerMode.PHASES)) }
                }
                if (FlavorConfig.hasOmni()) {
                    ModeCardRow(6.dp) {
                        ModeCard("Omni-Timer (beta)", false, Modifier.weight(1f), compact = false, onClick = onOmniClick)
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
    val bonusOptionsAllowed = listOf(TimerMode.FISCHER, TimerMode.BRONSTEIN, TimerMode.US_DELAY).count { FlavorConfig.isModeAllowed(it) }
    val moveTimerOptionsAllowed = listOf(
        TimerMode.MOVE_TIMER_STANDARD, TimerMode.MOVE_TIMER_SAVE_CAP, TimerMode.MOVE_TIMER_OVERTIME,
        TimerMode.MOVE_TIMER_GLOBAL, TimerMode.MOVE_TIMER_SHARED, TimerMode.MOVE_TIMER_GLOBAL_SHARED
    ).count { FlavorConfig.isModeAllowed(it) }

    // This gap separates the mode grid from the sub-mode section, so it is drawn only when there
    // is one. Seven of the modes have no branch in the when below -- Sudden Death, Hourglass, FIDE
    // Periods, Phases, Random, Hidden, Gong -- and a flavor that allows only one bonus or one
    // move-timer variant drops those two branches as well. Drawn unconditionally it left a run of
    // empty space before whatever the page puts next.
    val hasSubModeSection = when (mainMode) {
        1 -> bonusOptionsAllowed > 1
        2 -> moveTimerOptionsAllowed > 1
        4, 5, 6, 13, 14 -> true
        else -> false
    }
    if (hasSubModeSection) Spacer(Modifier.height(12.dp))

    when (mainMode) {
        1 -> if (bonusOptionsAllowed > 1) SettingsSection(stringResource(R.string.settings_bonus_type)) {
            ModeCardRow(8.dp) {
                if (FlavorConfig.isModeAllowed(TimerMode.FISCHER)) {
                    ModeCard("Fischer", p.mode == TimerMode.FISCHER, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(mode = TimerMode.FISCHER)) }
                }
                if (FlavorConfig.isModeAllowed(TimerMode.BRONSTEIN)) {
                    ModeCard("Bronstein", p.mode == TimerMode.BRONSTEIN, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(mode = TimerMode.BRONSTEIN)) }
                }
                if (FlavorConfig.isModeAllowed(TimerMode.US_DELAY)) {
                    ModeCard("US Delay", p.mode == TimerMode.US_DELAY, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(mode = TimerMode.US_DELAY)) }
                }
            }
        }
        2 -> if (moveTimerOptionsAllowed > 1) SettingsSection(stringResource(R.string.settings_move_timer_type)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeCardRow(8.dp) {
                    ModeCard("Standard", p.mode == TimerMode.MOVE_TIMER_STANDARD, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(mode = TimerMode.MOVE_TIMER_STANDARD)) }
                    if (FlavorConfig.isModeAllowed(TimerMode.MOVE_TIMER_SAVE_CAP)) {
                        ModeCard("Save & Cap", p.mode == TimerMode.MOVE_TIMER_SAVE_CAP, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(mode = TimerMode.MOVE_TIMER_SAVE_CAP)) }
                    }
                }
                if (FlavorConfig.isModeAllowed(TimerMode.MOVE_TIMER_OVERTIME) || FlavorConfig.isModeAllowed(TimerMode.MOVE_TIMER_GLOBAL)) {
                    ModeCardRow(8.dp) {
                        if (FlavorConfig.isModeAllowed(TimerMode.MOVE_TIMER_OVERTIME)) {
                            ModeCard("Overtime", p.mode == TimerMode.MOVE_TIMER_OVERTIME, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(mode = TimerMode.MOVE_TIMER_OVERTIME)) }
                        }
                        if (FlavorConfig.isModeAllowed(TimerMode.MOVE_TIMER_GLOBAL)) {
                            ModeCard("Global", p.mode == TimerMode.MOVE_TIMER_GLOBAL, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(mode = TimerMode.MOVE_TIMER_GLOBAL)) }
                        }
                    }
                }
                if (FlavorConfig.isModeAllowed(TimerMode.MOVE_TIMER_SHARED) || FlavorConfig.isModeAllowed(TimerMode.MOVE_TIMER_GLOBAL_SHARED)) {
                    ModeCardRow(8.dp) {
                        if (FlavorConfig.isModeAllowed(TimerMode.MOVE_TIMER_SHARED)) {
                            ModeCard("Shared (Auto)", p.mode == TimerMode.MOVE_TIMER_SHARED, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(mode = TimerMode.MOVE_TIMER_SHARED)) }
                        }
                        if (FlavorConfig.isModeAllowed(TimerMode.MOVE_TIMER_GLOBAL_SHARED)) {
                            ModeCard("Global Shared", p.mode == TimerMode.MOVE_TIMER_GLOBAL_SHARED, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(mode = TimerMode.MOVE_TIMER_GLOBAL_SHARED)) }
                        }
                    }
                }
            }
        }
        4 -> SettingsSection(stringResource(R.string.settings_byoyomi_type)) {
            ModeCardRow(8.dp) {
                ModeCard("Japanese", p.mode == TimerMode.BYOYOMI_JAPANESE, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(mode = TimerMode.BYOYOMI_JAPANESE)) }
                ModeCard("Canadian", p.mode == TimerMode.BYOYOMI_CANADIAN, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(mode = TimerMode.BYOYOMI_CANADIAN)) }
                ModeCard("Progressive", p.mode == TimerMode.BYOYOMI_PROGRESSIVE, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(mode = TimerMode.BYOYOMI_PROGRESSIVE)) }
            }
        }
        5 -> SettingsSection(stringResource(R.string.settings_chrono_type)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeCardRow(8.dp) {
                    ModeCard("Countdown", p.mode == TimerMode.CHRONO_COUNTDOWN, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(mode = TimerMode.CHRONO_COUNTDOWN)) }
                    ModeCard("Countup", p.mode == TimerMode.CHRONO_COUNTUP, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(mode = TimerMode.CHRONO_COUNTUP)) }
                }
                BehaviorSwitch(stringResource(R.string.settings_one_for_all), isOneForAll, topRounded = true, bottomRounded = true) { onUpdateOneForAll(it) }
            }
        }
        6 -> SettingsSection(stringResource(R.string.settings_move_counts_type)) {
            ModeCardRow(8.dp) {
                ModeCard("Count Up", p.mode == TimerMode.MOVE_COUNTS_UP, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(mode = TimerMode.MOVE_COUNTS_UP)) }
                ModeCard("Count Down (Max)", p.mode == TimerMode.MOVE_COUNTS_DOWN, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(mode = TimerMode.MOVE_COUNTS_DOWN)) }
            }
        }
        13 -> SettingsSection(stringResource(R.string.settings_fast_move_type)) {
            ModeCardRow(8.dp) {
                ModeCard("Accelerate", p.fastMoveMode == FastMoveType.ACCELERATE, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(fastMoveMode = FastMoveType.ACCELERATE)) }
                ModeCard("Transfer", p.fastMoveMode == FastMoveType.TRANSFER, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(fastMoveMode = FastMoveType.TRANSFER)) }
            }
        }
        14 -> SettingsSection(stringResource(R.string.settings_staircase_type)) {
            ModeCardRow(8.dp) {
                ModeCard("Down", !p.fastMoveShrinkGrows, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(fastMoveShrinkGrows = false)) }
                ModeCard("Up", p.fastMoveShrinkGrows, Modifier.weight(1f), compact = true) { onUpdateP(p.copy(fastMoveShrinkGrows = true)) }
            }
        }
    }
}

@Composable
fun TimeParameterPanel(p: PlayerSettings, settings: ChessClockSettings, onUpdate: (PlayerSettings) -> Unit, onUpdateSettings: (ChessClockSettings) -> Unit, isSecondPlayerTab: Boolean = false) {
    val mode = p.mode
    val mainModeIdx = when {
        mode == TimerMode.SUDDEN_DEATH -> 0
        mode in listOf(TimerMode.FISCHER, TimerMode.BRONSTEIN, TimerMode.US_DELAY) -> 1
        mode.name.startsWith("MOVE_TIMER") -> 2
        mode == TimerMode.HOURGLASS -> 3
        mode.name.startsWith("BYOYOMI") -> 4
        mode == TimerMode.CHRONO_COUNTDOWN -> 5
        mode == TimerMode.FAST_MOVE -> 13
        else -> -1
    }
    val showInitial = (mainModeIdx == 0 || mainModeIdx == 1 || mainModeIdx == 3 || mainModeIdx == 4 ||
                    (mainModeIdx == 2 && mode in listOf(TimerMode.MOVE_TIMER_OVERTIME, TimerMode.MOVE_TIMER_GLOBAL, TimerMode.MOVE_TIMER_GLOBAL_SHARED)) ||
                    (mainModeIdx == 5 && mode == TimerMode.CHRONO_COUNTDOWN) ||
                    (mode == TimerMode.FAST_MOVE && p.fastMoveMode != FastMoveType.TRANSFER))
    val showMoveOrByoyomiTime = mainModeIdx == 2 || mainModeIdx == 4 ||
        (mode == TimerMode.FAST_MOVE && p.fastMoveMode == FastMoveType.TRANSFER)
    val showIncrement = mainModeIdx == 1
    val showPeriodsGoal = mainModeIdx == 4
    val showTimeCap = mode == TimerMode.MOVE_TIMER_SAVE_CAP
    val showProgression = mode == TimerMode.BYOYOMI_PROGRESSIVE
    val showMaxMoves = mode == TimerMode.MOVE_COUNTS_DOWN
    val showGong = mode == TimerMode.GONG
    val showFidePeriods = mode == TimerMode.FIDE_PERIODS
    val showPhases = mode == TimerMode.PHASES
    val showRandom = mode == TimerMode.RANDOM || mode == TimerMode.HIDDEN
    val showFastMove = mode == TimerMode.FAST_MOVE

    // Every mode used to get the "Time Parameters" heading whether or not anything sat under it.
    // Count Up and Chrono's count-up match none of the conditions above, so the two of them showed
    // a title introducing nothing.
    //
    // One term per condition, and the body below tests the same values rather than repeating the
    // expressions. That correspondence is the whole safety of this: a parameter added to the body
    // with its own inline condition would be missing from this list, the early return would fire,
    // and the setting would be silently unreachable for its mode -- with nothing, compiler or
    // test, to catch it. Some terms are implied by others and could be dropped; they are kept so
    // the list stays one-to-one with the rows.
    val hasAnyParameter = showInitial || showMoveOrByoyomiTime || showIncrement || showPeriodsGoal ||
        showTimeCap || showProgression || showMaxMoves || showGong || showFidePeriods ||
        showPhases || showRandom || showFastMove
    if (!hasAnyParameter) return

    // Separation from whatever the page put above, kept here rather than in the page so that it
    // goes away together with the section on the two modes that have no parameters. The mode grid
    // above brings its own gap only when it drew a sub-mode section, so this is 24dp either way.
    Spacer(Modifier.height(24.dp))

    SettingsSection(stringResource(R.string.settings_time_parameters)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (showInitial) {
                val label = if (mode == TimerMode.FAST_MOVE && p.fastMoveMode == FastMoveType.SHRINK) stringResource(R.string.settings_starting_move_time) else stringResource(R.string.settings_initial_time)
                HMSInput(label, p.initialTimeMs) { onUpdate(p.copy(initialTimeMs = it)) }
            }
            if (showMoveOrByoyomiTime) {
                val label = if (mainModeIdx == 2) stringResource(R.string.settings_move_time) 
                           else if (mode == TimerMode.FAST_MOVE) stringResource(R.string.settings_time_per_move)
                           else stringResource(R.string.settings_byoyomi_time)
                val currentTime = if (mainModeIdx == 2) p.moveTimeMs else if (mode == TimerMode.FAST_MOVE) p.moveTimeMs else p.byoyomiTimeMs
                HMSInput(label, currentTime) { onUpdate(if (mainModeIdx == 2 || mode == TimerMode.FAST_MOVE) p.copy(moveTimeMs = it) else p.copy(byoyomiTimeMs = it)) } 
            }
            if (showIncrement) { HMSInput(stringResource(R.string.settings_increment_bonus), p.incrementMs) { onUpdate(p.copy(incrementMs = it)) } }
            if (showPeriodsGoal) { NumericInput(stringResource(R.string.settings_periods_goal), p.byoyomiPeriods) { onUpdate(p.copy(byoyomiPeriods = it)) } }
            if (showTimeCap) { HMSInput(stringResource(R.string.settings_time_cap), p.timeCapMs) { onUpdate(p.copy(timeCapMs = it)) } }
            if (showProgression) { NumericInput(stringResource(R.string.settings_progression), p.byoyomiProgression) { onUpdate(p.copy(byoyomiProgression = it)) } }
            if (showMaxMoves) { NumericInput(stringResource(R.string.settings_max_moves), p.maxMoves) { onUpdate(p.copy(maxMoves = it)) } }
            if (showGong) { GongPanel(p, onUpdate, followsPlayerOne = isSecondPlayerTab) }
            if (showFidePeriods) { FidePeriodsPanel(p, onUpdate) }
            if (showPhases) { PhasesPanel(p = p, settings = settings, onUpdateP = onUpdate, onUpdateSettings = onUpdateSettings) }
            if (showRandom) { RandomModePanel(p, onUpdate, drawnByPlayerOne = isSecondPlayerTab) }
            if (showFastMove) { FastMovePanel(p, onUpdate, followsPlayerOne = isSecondPlayerTab) }
        }
    }
}

@Composable
fun FastMovePanel(p: PlayerSettings, onUpdate: (PlayerSettings) -> Unit, followsPlayerOne: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (p.fastMoveMode == FastMoveType.ACCELERATE) {
            HMSInput(stringResource(R.string.settings_grace_period), p.fastMoveGracePeriodMs) { onUpdate(p.copy(fastMoveGracePeriodMs = it)) }
            
            SettledSlider(
                value = p.fastMoveAccelRate,
                onValueSettled = { onUpdate(p.copy(fastMoveAccelRate = it)) },
                valueRange = 0.1f..20.0f,
            ) { rate ->
                Text(stringResource(R.string.settings_fast_accel_rate, String.format(java.util.Locale.US, "%.1f", rate)), style = MaterialTheme.typography.labelMedium)
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            HMSInput(stringResource(R.string.settings_full_fast_starts), p.fastMoveFastPeriodMs) { onUpdate(p.copy(fastMoveFastPeriodMs = it)) }

            SettledSlider(
                value = p.fastMoveFullAccelRate,
                onValueSettled = { onUpdate(p.copy(fastMoveFullAccelRate = it)) },
                valueRange = 0.1f..20.0f,
            ) { rate ->
                Text(stringResource(R.string.settings_full_fast_accel_rate, String.format(java.util.Locale.US, "%.1f", rate)), style = MaterialTheme.typography.labelMedium)
            }
        } else if (p.fastMoveMode == FastMoveType.SHRINK) {
            // Staircase: the same two fields, a step and a limit, which Up reads as a ceiling.
            HMSInput(stringResource(if (p.fastMoveShrinkGrows) R.string.settings_increase_per_move else R.string.settings_decrement_per_move), p.fastMoveShrinkDecrementMs) { onUpdate(p.copy(fastMoveShrinkDecrementMs = it)) }
            HMSInput(stringResource(if (p.fastMoveShrinkGrows) R.string.settings_max_time_ceiling else R.string.settings_min_time_floor), p.fastMoveShrinkFloorMs) { onUpdate(p.copy(fastMoveShrinkFloorMs = it)) }
        } else if (p.fastMoveMode == FastMoveType.TRANSFER && !followsPlayerOne) {
            // One choice for the game, Player 1's. On Player 2's tab a tap wrote a value nothing reads
            // and the switch sprang back; RandomModePanel and GongPanel hide theirs for the same reason.
            BehaviorSwitch(
                label = stringResource(R.string.settings_cumulative_transfer),
                checked = p.fastMoveTransferCumulative,
                topRounded = true,
                bottomRounded = true
            ) { onUpdate(p.copy(fastMoveTransferCumulative = it)) }
            Text(
                stringResource(R.string.settings_cumulative_explain),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        }
    }
}

/**
 * A slider that follows the finger and hands its value over when the finger lifts.
 *
 * Every slider wrote its value on each frame of a drag. A setting written is the whole store
 * rewritten, and for the Fast Move rates -- part of the time control -- the clock rebuilt, the game
 * on it ended, its log finished and its saved clock cleared, sixty times a second. [label] is drawn
 * above with the value under the finger, which the settings do not hold until it lifts.
 */
@Composable
fun SettledSlider(
    value: Float,
    onValueSettled: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    label: @Composable (Float) -> Unit = {},
) {
    var dragged by remember { mutableStateOf<Float?>(null) }
    // Let go of once the settings have caught up: cleared as the finger lifted, the thumb went back
    // to the old value for a frame.
    LaunchedEffect(value) { dragged = null }
    // And of one the settings never took: a change that would end the game in play waits on a
    // question, and answered Cancel the value never moves -- the thumb and its label went on showing
    // what had been refused, for as long as the page stayed open.
    var settled by remember { mutableIntStateOf(0) }
    LaunchedEffect(settled) {
        if (settled > 0) {
            kotlinx.coroutines.delay(SLIDER_REFUSED_AFTER_MS)
            dragged = null
        }
    }
    val shown = dragged ?: value
    Column {
        label(shown)
        Slider(
            value = shown,
            // Taken up again, the wait started at the last release is off: it ran on, cleared the
            // value under a finger held still, and the lift then had nothing to hand over.
            onValueChange = { dragged = it; settled = 0 },
            onValueChangeFinished = { dragged?.let(onValueSettled); settled++ },
            valueRange = valueRange,
            steps = steps,
        )
    }
}

/** How long a slider shows what was let go of before taking the settings' word for it. */
private const val SLIDER_REFUSED_AFTER_MS = 1_000L

@Composable
fun NumericInput(label: String, value: Int, onValueChange: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            value = if (value == 0) "" else value.toString(),
            // Digits only, four at most: an eleventh digit overflowed toIntOrNull, the value went to 0
            // and the field emptied while it was being typed.
            onValueChange = { onValueChange(it.filter(Char::isDigit).take(4).toIntOrNull() ?: 0) },
            // At least, not exactly: the text field's own minimum is 56dp, and a fixed 54 cut the
            // digits off, more so at a large font size.
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            shape = RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            textStyle = MaterialTheme.typography.bodyMedium,
            placeholder = { Text("0") },
            colors = OutlinedTextFieldDefaults.colors()
        )
    }
}

@Composable
fun GongPanel(p: PlayerSettings, onUpdate: (PlayerSettings) -> Unit, followsPlayerOne: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!followsPlayerOne) BehaviorSwitch(stringResource(R.string.settings_simultaneous), p.gongSimultaneous, topRounded = true, bottomRounded = true) { onUpdate(p.copy(gongSimultaneous = it)) }
        HMSInput(stringResource(R.string.settings_reflection_time), p.gongReflectionMs) { onUpdate(p.copy(gongReflectionMs = it)) }
        HMSInput(stringResource(R.string.settings_time_to_move), p.gongMoveMs) { onUpdate(p.copy(gongMoveMs = it)) }
    }
}

/** One credit/licence row: title, detail, and the source link when there is one. */
@Composable
private fun CreditRow(entry: AppInfo.CreditEntry) {
    val uriHandler = LocalUriHandler.current
    Column {
        Text(entry.title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        Text(entry.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        entry.url?.let { url ->
            // A real link, not text that merely looks like one. LinkAnnotation is what makes a
            // screen reader announce it as a link, and the World Tafl Federation's permission to
            // bundle their rules is conditional on a working link to their site being in the app.
            // openUri throws when the device has no browser, which is not worth a crash here.
            Text(
                text = buildAnnotatedString {
                    withLink(
                        LinkAnnotation.Url(
                            url,
                            TextLinkStyles(
                                style = SpanStyle(
                                    color = MaterialTheme.colorScheme.primary,
                                    textDecoration = TextDecoration.Underline
                                )
                            )
                        ) { runCatching { uriHandler.openUri(url) } }
                    ) { append(url) }
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
fun ChangelogCreditsDialog(onDismiss: () -> Unit) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf(stringResource(R.string.credits_tab_changes), stringResource(R.string.credits_tab_credits), stringResource(R.string.credits_tab_licenses))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(stringResource(R.string.settings_app_version, BuildConfig.VERSION_NAME))
                Text(
                    AppInfo.BUILD_DATE,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column {
                // A third tab leaves each one about a third of the dialog, where the default label
                // size wrapped "Changelog" onto a second line, and softWrap = false then clipped it
                // mid-glyph. The three shrink together to fit, and only past their floor end in an
                // ellipsis -- which matters more once the labels are translated, most languages
                // being longer. Thirty-two dp is the padding a Tab gives its text.
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val labelStyle = sharedLabelStyle(tabs, MaterialTheme.typography.labelMedium, maxWidth / tabs.size - 32.dp)
                    PrimaryTabRow(selectedTabIndex = selectedTab) {
                        tabs.forEachIndexed { index, label ->
                            Tab(selected = selectedTab == index, onClick = { selectedTab = index }, text = { TabLabel(label, labelStyle) })
                        }
                    }
                }

                val entriesScroll = rememberScrollState()

                // The three tabs share one scroll state, so switching tabs used to land you at
                // whatever offset the previous one was left at -- halfway down Licenses because
                // you had scrolled Changes. Every tab starts at its own beginning instead.
                LaunchedEffect(selectedTab) { entriesScroll.scrollTo(0) }

                Column(
                    modifier = Modifier
                        .padding(top = 16.dp)
                        .heightIn(max = 320.dp)
                        .verticalScroll(entriesScroll),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (selectedTab) {
                        0 -> AppInfo.changelogFor().forEach { entry ->
                            Column {
                                Text(
                                    "${entry.version} — ${entry.date}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                entry.notes.forEach { note ->
                                    Text("• $note", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                        1 -> {
                            AppInfo.credits().forEach { CreditRow(it) }
                            // The heading goes with the list: outside Complete there are no
                            // rulebooks in the APK, so a "Rules documents" heading over nothing
                            // would be worse than the unfiltered list it replaces.
                            val rulesCredits = AppInfo.rulesCredits()
                            if (rulesCredits.isNotEmpty()) {
                                Text(
                                    stringResource(R.string.credits_rules_documents),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                                rulesCredits.forEach { CreditRow(it) }
                            }
                        }
                        else -> {
                            Text(
                                stringResource(R.string.credits_libraries),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            AppInfo.ossLicenses().forEach { lib ->
                                CreditRow(
                                    AppInfo.CreditEntry(
                                        title = lib.name,
                                        detail = "${lib.copyright} — ${lib.license}",
                                        url = lib.url,
                                    )
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
        }
    )
}
