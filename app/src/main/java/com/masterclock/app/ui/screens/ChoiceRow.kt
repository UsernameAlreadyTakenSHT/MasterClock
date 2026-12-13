package com.masterclock.app.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlin.math.ceil

/** The check mark of the chosen button and the gap after it, which every button is sized for. */
private val CheckSize = 18.dp
private val CheckGap = 6.dp
private val ButtonPadding = 10.dp
private val ButtonMinHeight = 40.dp
/** Between two buttons of a group, across and down. */
private val ButtonGap = 2.dp
/** A button's corners where it meets a neighbour. At an end of its line, or chosen, it is round. */
private val InnerRadius = 8.dp
private const val CHOSEN = "chosen"

/** The ends of its line a button stands at, as its [ChoiceRow] last laid it out. */
private const val AT_START = 1
private const val AT_END = 2

/** A button's identity in its row's layout, and whether it is the chosen one. */
private data class ButtonId(val key: Any, val chosen: Boolean)

/**
 * Where each button of a row stands. Written by the row as it lays them out and read by each button
 * as it draws: a button is round at the ends of its line, and which line that is depends on the
 * width, known at layout and not before. Read in the draw phase only, so a change redraws and never
 * recomposes.
 */
private class ButtonPlaces { val map = mutableStateMapOf<Any, Int>() }

private val LocalButtonPlaces = staticCompositionLocalOf<ButtonPlaces?> { null }

/**
 * A row of buttons to choose one from, which stays one line while every label fits on it and
 * breaks into several once one does not.
 *
 * Material's segmented row gives each button an equal share whatever its label needs. At a large
 * font, on a narrow screen, or with a long word -- "Negativ / e", "Linéair / e", "Umgeke / hrt" --
 * the label broke where its share ran out, in the middle of a word, and that button grew taller
 * than its neighbours. Here each button is asked the width its label takes unbroken; the row holds
 * as many per line as can all have it, in lines of equal length, and every button is as tall as
 * the tallest.
 *
 * Which button is chosen never changes the arrangement: a row that fitted or broke by where the
 * check mark was would move under the finger that chose. One line holds while the bare labels fit,
 * and the chosen button shows its check mark only if its share has room for it; its fill tells the
 * choice either way. Broken into lines, every button is sized for the mark.
 *
 * Drawn as Material 3 Expressive's connected button group: separate buttons [ButtonGap] apart, round
 * at the two ends of each line and nearly square between, the chosen one filled and round all over.
 * Material's own group takes each button's shape from its place in a single line; this row can be a
 * grid, so it tells each button its place as it lays them out ([ButtonPlaces]).
 */
@Composable
fun ChoiceRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val places = remember { ButtonPlaces() }
    CompositionLocalProvider(LocalButtonPlaces provides places) {
        Layout(content = content, modifier = modifier.selectableGroup()) { measurables, constraints ->
            if (measurables.isEmpty()) return@Layout layout(constraints.minWidth, constraints.minHeight) {}
            val count = measurables.size
            val gap = ButtonGap.roundToPx()
            val checkRoom = (CheckSize + CheckGap).roundToPx()
            fun chosen(i: Int) = (measurables[i].layoutId as? ButtonId)?.chosen == true
            // The chosen button's own width counts its mark; the bare label is what is left.
            val bare = measurables.indices.maxOf { i ->
                measurables[i].maxIntrinsicWidth(Constraints.Infinity) - if (chosen(i)) checkRoom else 0
            }
            val wanted = bare + checkRoom
            val bounded = constraints.hasBoundedWidth
            fun share(perLine: Int) = (constraints.maxWidth - gap * (perLine - 1)) / perLine
            // Lines of equal length: 4 goes to 2 and 2, never 3 and 1.
            var perLine = count
            if (bounded && bare > share(count)) {
                for (lines in 2..count) {
                    perLine = ceil(count / lines.toFloat()).toInt()
                    if (wanted <= share(perLine)) break
                }
            }
            val natural = wanted * perLine + gap * (perLine - 1)
            val width = if (bounded && perLine < count) constraints.maxWidth else natural.coerceIn(constraints.minWidth, constraints.maxWidth)
            val lines = ceil(count / perLine.toFloat()).toInt()
            fun inLine(i: Int) = if (i / perLine == lines - 1) count - perLine * (lines - 1) else perLine
            // The last line may be shorter; its buttons share the whole width all the same.
            val widths = List(count) { i ->
                val n = inLine(i)
                val column = i % perLine
                val cell = (width - gap * (n - 1)) / n
                if (lines > 1 && n == 1) wanted.coerceAtMost(width)
                else if (column == n - 1) width - (cell + gap) * column else cell
            }
            for (i in 0 until count) {
                val key = (measurables[i].layoutId as? ButtonId)?.key ?: continue
                val column = i % perLine
                val place = (if (column == 0) AT_START else 0) or (if (column == inLine(i) - 1) AT_END else 0)
                if (places.map[key] != place) places.map[key] = place
            }
            val height = measurables.mapIndexed { i, m -> m.maxIntrinsicHeight(widths[i]) }.max()
            val placeables = measurables.mapIndexed { i, m -> m.measure(Constraints.fixed(widths[i], height)) }
            layout(width, height * lines + gap * (lines - 1)) {
                var x = 0
                placeables.forEachIndexed { i, p ->
                    if (i % perLine == 0) x = if (lines > 1 && inLine(i) == 1) (width - p.width) / 2 else 0
                    p.placeRelative(x, (i / perLine) * (height + gap))
                    x += p.width + gap
                }
            }
        }
    }
}

/**
 * A button's outline: each side round (half its height) at an end of its line, [inner] where it
 * meets a neighbour, and on its way to round as [round] goes from 0 to 1, which it does when chosen.
 */
private class ConnectedShape(private val place: Int, private val round: Float, private val inner: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val full = size.height / 2
        val leftEnd = if (layoutDirection == LayoutDirection.Ltr) AT_START else AT_END
        val rightEnd = if (layoutDirection == LayoutDirection.Ltr) AT_END else AT_START
        val left = CornerRadius(if (place and leftEnd != 0) full else lerp(inner, full, round))
        val right = CornerRadius(if (place and rightEnd != 0) full else lerp(inner, full, round))
        return Outline.Rounded(RoundRect(0f, 0f, size.width, size.height, left, right, right, left))
    }
}

/**
 * One button of a [ChoiceRow]. [shape] is taken and not used: it is what Material's segment was
 * given from its place in the line, and the row works that place out itself.
 *
 * The label is set at 14sp ([MaterialTheme.typography] labelLarge, Material's size for a button);
 * a [label] that names a style of its own overrides it.
 */
@Composable
fun ChoiceSegment(
    selected: Boolean,
    onClick: () -> Unit,
    @Suppress("UNUSED_PARAMETER") shape: Shape? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val key = remember { Any() }
    val places = LocalButtonPlaces.current
    // The chosen button rounds out on the theme's spring, and its colour follows.
    val round by animateFloatAsState(if (selected) 1f else 0f, motion.fastSpatialSpec(), label = "round")
    val container by animateColorAsState(if (selected) colors.primary else colors.surfaceContainerHighest, motion.defaultEffectsSpec(), label = "container")
    val alpha = if (enabled) 1f else 0.38f
    val content = (if (selected) colors.onPrimary else colors.onSurface).copy(alpha = alpha)
    Box(
        modifier = modifier
            .layoutId(ButtonId(key, selected))
            .graphicsLayer {
                // this.shape: the layer's, not the parameter of the same name.
                this.shape = ConnectedShape(places?.map?.get(key) ?: (AT_START or AT_END), round, InnerRadius.toPx())
                clip = true
            }
            .background(container.copy(alpha = alpha))
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .defaultMinSize(minHeight = ButtonMinHeight)
            .padding(horizontal = ButtonPadding, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides content) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                MarkedLabel(selected, label)
            }
        }
    }
}

/**
 * The label, with the check mark before it when chosen and when there is room for both: asked its
 * width, it answers with the mark; given less, it drops the mark sooner than break the label.
 */
@Composable
private fun MarkedLabel(selected: Boolean, label: @Composable () -> Unit) {
    Layout(content = {
        if (selected) Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.layoutId(CHOSEN))
        Box { label() }
    }) { measurables, constraints ->
        val mark = measurables.firstOrNull { it.layoutId == CHOSEN }
        val text = measurables.first { it.layoutId != CHOSEN }
        val markSize = CheckSize.roundToPx()
        val markRoom = markSize + CheckGap.roundToPx()
        val marked = mark != null && (!constraints.hasBoundedWidth || constraints.maxWidth >= markRoom + text.maxIntrinsicWidth(Constraints.Infinity))
        val lead = if (marked) markRoom else 0
        val textPlaceable = text.measure(Constraints(maxWidth = if (constraints.hasBoundedWidth) (constraints.maxWidth - lead).coerceAtLeast(0) else Constraints.Infinity))
        val markPlaceable = if (marked) mark!!.measure(Constraints.fixed(markSize, markSize)) else null
        val height = maxOf(textPlaceable.height, markPlaceable?.height ?: 0)
        layout(lead + textPlaceable.width, height) {
            markPlaceable?.placeRelative(0, (height - markSize) / 2)
            textPlaceable.placeRelative(lead, (height - textPlaceable.height) / 2)
        }
    }
}
