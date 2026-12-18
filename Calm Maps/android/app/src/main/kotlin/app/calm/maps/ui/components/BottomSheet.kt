package app.calm.maps.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.calm.maps.ui.theme.M
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** The three heights every sheet has (spec "Look and feel"). */
enum class SheetHeight { PEEK, HALF, FULL }

/** Which height a sheet is at or heading to; set [target] to move it (it animates). */
@Stable
class SheetState(initial: SheetHeight, val allowed: Set<SheetHeight>) {
    var target: SheetHeight by mutableStateOf(initial)
}

@Composable
fun rememberSheetState(
    initial: SheetHeight = SheetHeight.HALF,
    allowed: Set<SheetHeight> = SheetHeight.entries.toSet(),
): SheetState = remember { SheetState(initial, allowed) }

/** Sheet sizes measured from the mockups' 892dp phone: the dropped-pin card, the place card, the layers sheet. */
object SheetDefaults {
    /** Mockup 04's short card (top at 632 of 892). */
    val PeekHeight: Dp = 260.dp

    /** Mockup 03's place card (top at 388 of 892). */
    const val HALF_FRACTION: Float = 0.565f

    /** Gap left above a full sheet (mockup 02's sheet starts at 46dp, just under the status bar). */
    val FullTopGap: Dp = 46.dp
}

/**
 * `.sheet` from the mockups: a surface-coloured panel rising from the bottom with 30dp top corners, a hairline
 * top border and a grab handle, at one of three heights. Drag it (or fling it) between the heights in
 * [SheetState.allowed]. [onVisibleHeight] reports how much of the screen it covers, for
 * [app.calm.maps.ui.map.MapController.setInsets].
 *
 * Put it in a full-screen box; it aligns itself to the bottom. TODO(sheets): nested scrolling, so a full sheet's
 * list scrolled to the top drags the sheet down.
 */
@Composable
fun CalmBottomSheet(
    state: SheetState,
    modifier: Modifier = Modifier,
    peekHeight: Dp = SheetDefaults.PeekHeight,
    halfFraction: Float = SheetDefaults.HALF_FRACTION,
    fullTopGap: Dp = SheetDefaults.FullTopGap,
    onVisibleHeight: (Dp) -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = M.colors
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxSize()) {
        val screen = maxHeight
        fun heightOf(h: SheetHeight): Dp = when (h) {
            SheetHeight.PEEK -> peekHeight
            SheetHeight.HALF -> screen * halfFraction
            SheetHeight.FULL -> screen - fullTopGap
        }
        val fullPx = with(density) { heightOf(SheetHeight.FULL).toPx() }
        // How far the sheet is pushed down from full, in px: 0 is full height.
        fun offsetOf(h: SheetHeight) = fullPx - with(density) { heightOf(h).toPx() }

        val offset = remember { Animatable(offsetOf(state.target)) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(state, screen) {
            snapshotFlow { state.target }.collect { offset.animateTo(offsetOf(it), spring(stiffness = 500f)) }
        }
        val report by rememberUpdatedState(onVisibleHeight)
        LaunchedEffect(offset, fullPx) {
            snapshotFlow { offset.value }.collect { report(with(density) { (fullPx - it).toDp() }) }
        }

        val shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(heightOf(SheetHeight.FULL))
                .offset { IntOffset(0, offset.value.roundToInt()) }
                .shadow(28.dp, shape, ambientColor = Color.Black.copy(alpha = 0.4f), spotColor = Color.Black.copy(alpha = 0.4f))
                .background(c.surface, shape)
                .border(1.dp, c.hairline, shape)
                .draggable(
                    state = rememberDraggableState { delta ->
                        scope.launch { offset.snapTo((offset.value + delta).coerceIn(0f, offsetOf(SheetHeight.PEEK))) }
                    },
                    orientation = Orientation.Vertical,
                    onDragStopped = { velocity ->
                        val stops = state.allowed.sortedBy { offsetOf(it) }
                        val here = offset.value
                        val next = when {
                            velocity < -FLING_PX_PER_S -> stops.lastOrNull { offsetOf(it) < here } ?: stops.first()
                            velocity > FLING_PX_PER_S -> stops.firstOrNull { offsetOf(it) > here } ?: stops.last()
                            else -> stops.minBy { abs(offsetOf(it) - here) }
                        }
                        if (next == state.target) offset.animateTo(offsetOf(next), spring(stiffness = 500f))
                        else state.target = next
                    },
                ),
        ) {
            SheetHandle(Modifier.align(Alignment.CenterHorizontally))
            content()
        }
    }
}

/** `.handle`: 40×5dp, hairline colour, 10dp below the sheet's top edge. */
@Composable
fun SheetHandle(modifier: Modifier = Modifier) {
    Box(modifier.padding(top = 10.dp).size(width = 40.dp, height = 5.dp).background(M.colors.hairline, RoundedCornerShape(3.dp)))
}

/** `.hr`: a full-width hairline. */
@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(M.colors.hairline))
}

private const val FLING_PX_PER_S = 1_200f
