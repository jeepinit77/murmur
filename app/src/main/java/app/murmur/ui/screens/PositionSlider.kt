package app.murmur.ui.screens

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs

private val THUMB_WIDTH = 4.dp

/** How far to either side of the handle a drag can start. */
private val GRAB_DISTANCE = 28.dp

/**
 * The slider for the place in an article. Unlike an ordinary slider, tapping the bar does nothing:
 * the place only moves by dragging the handle, and by as much as the finger moves, so touching the
 * bar by accident can't lose the place. TalkBack and keyboards still adjust it as a slider.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PositionSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val currentValue by rememberUpdatedState(value)
    val change by rememberUpdatedState(onValueChange)
    val finish by rememberUpdatedState(onValueChangeFinished)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box {
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            interactionSource = interaction,
            thumb = { SliderDefaults.Thumb(interaction, thumbSize = DpSize(THUMB_WIDTH, 24.dp)) },
            track = {
                SliderDefaults.Track(
                    sliderState = it,
                    modifier = Modifier.height(6.dp),
                    drawStopIndicator = null,
                    thumbTrackGapSize = 4.dp,
                    trackInsideCornerSize = 2.dp,
                )
            },
            modifier = modifier,
        )
        // On top of the slider, so touches come here instead of to the slider's own gestures. Near
        // the start and end the handle is at the screen's edge, where a drag would mean Back.
        Box(
            Modifier.matchParentSize().systemGestureExclusion().pointerInput(valueRange, rtl) {
                val length = valueRange.endInclusive - valueRange.start
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val travel = size.width - THUMB_WIDTH.toPx()
                    if (length <= 0f || travel <= 0f) return@awaitEachGesture
                    val start = currentValue
                    val fraction = (start - valueRange.start) / length
                    val thumb = THUMB_WIDTH.toPx() / 2 + (if (rtl) 1 - fraction else fraction) * travel
                    if (abs(down.position.x - thumb) > GRAB_DISTANCE.toPx()) return@awaitEachGesture

                    var origin = 0f
                    val first = awaitHorizontalTouchSlopOrCancellation(down.id) { pointer, over ->
                        pointer.consume()
                        origin = pointer.position.x - over
                    } ?: return@awaitEachGesture
                    fun moveTo(x: Float) {
                        val moved = (x - origin) / travel * length
                        change((start + if (rtl) -moved else moved).coerceIn(valueRange))
                    }
                    val drag = DragInteraction.Start()
                    interaction.tryEmit(drag)
                    try {
                        moveTo(first.position.x)
                        horizontalDrag(first.id) {
                            it.consume()
                            moveTo(it.position.x)
                        }
                        finish()
                    } finally {
                        interaction.tryEmit(DragInteraction.Stop(drag))
                    }
                }
            },
        )
    }
}
