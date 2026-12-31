package com.khalsatorrent.amazedlr.ui.browser

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.khalsatorrent.amazedlr.browser.SwipeTracker
import com.khalsatorrent.amazedlr.core.SwipeAction
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The panel beside the page: which one it is, and how far it has come in. It follows the finger. */
@Stable
internal class SideDrawerState(private val scope: CoroutineScope) {
    /** What a movement to this side opens. */
    var toLeft = SwipeAction.BOOKMARKS
    var toRight = SwipeAction.OVERVIEW

    /** Called before the first pixel of a panel shows. */
    var onBegin: () -> Unit = {}

    var showing by mutableStateOf<SwipeAction?>(null)
        private set
    var fromLeft by mutableStateOf(false)
        private set

    /** From 0, closed, to 1, open. Only read while drawing, so that moving it is cheap. */
    var open by mutableFloatStateOf(0f)
        private set

    /** Width of the panel in pixels. */
    var width = 1f
    private var wasOpen = false
    private var moving: Job? = null

    /** How far the finger has moved the panel, and since when; 0 while there is none. */
    private var moved = 0f
    private var since = 0L

    /** Starts to bring in the panel for a finger that moves to the right or left. False when there is none. */
    fun begin(rightwards: Boolean): Boolean {
        val action = if (rightwards) toRight else toLeft
        if (action == SwipeAction.NOTHING || showing != null) return false
        place(action, rightwards)
        return true
    }

    fun drag(by: Float) {
        moving?.cancel()
        if (since == 0L) since = SystemClock.uptimeMillis()
        moved += by
        open = (open + (if (fromLeft) by else -by) / width).coerceIn(0f, 1f)
    }

    /** The finger is gone, and [measured] is what Android says about its speed. */
    fun release(measured: Float) = settle(SwipeTracker.speedAtEnd(measured, moved, SystemClock.uptimeMillis() - since))

    /** The finger is gone; [speed] is in pixels per second to the right. */
    fun settle(speed: Float) {
        moved = 0f
        since = 0L
        val inwards = (if (fromLeft) speed else -speed) / width
        val stays = when {
            inwards > FLING -> true
            inwards < -FLING -> false
            else -> open > if (wasOpen) 0.65f else 0.35f
        }
        if (stays) move(1f, inwards, spring(Spring.DampingRatioNoBouncy, 420f)) else move(0f, inwards, spring(Spring.DampingRatioNoBouncy, 700f))
    }

    fun show(action: SwipeAction) {
        if (showing == null) place(action, fromLeft = if (toLeft == action) false else toRight == action || action == SwipeAction.OVERVIEW)
        finish()
    }

    /** Goes the rest of the way by itself. */
    fun finish() = move(1f, 0f, tween(Motion.BASE, easing = Motion.EaseOut))

    fun close() = move(0f, 0f, tween(Motion.FAST, easing = Motion.EaseOut))

    private fun place(action: SwipeAction, fromLeft: Boolean) {
        onBegin()
        moving?.cancel()
        this.fromLeft = fromLeft
        open = 0f
        wasOpen = false
        showing = action
    }

    private fun move(goal: Float, speed: Float, how: AnimationSpec<Float>) {
        moving?.cancel()
        moving = scope.launch {
            // Ends at the goal. A fast push would otherwise swing on unseen, with the closed panel still taking touches.
            Animatable(open).apply { updateBounds(0f, 1f) }.animateTo(goal, how, speed) { open = value }
            open = goal
            wasOpen = goal == 1f
            if (goal == 0f) showing = null
        }
    }

    private companion object {
        /** Panels per second. */
        const val FLING = 1.1f
    }
}

/** The side panel over the browser, with everything behind it darkened. */
@Composable
internal fun BoxScope.SideDrawer(state: SideDrawerState, title: (SwipeAction) -> String, content: @Composable (SwipeAction) -> Unit) {
    val action = state.showing ?: return
    val palette = LocalAmazePalette.current
    val width = with(LocalDensity.current) { state.width.toDp() }
    BackHandler { state.close() }
    Box(
        Modifier
            .matchParentSize()
            .drawBehind { drawRect(palette.scrim.copy(alpha = 0.62f * state.open)) }
            .draggable(rememberDraggableState(state::drag), Orientation.Horizontal, onDragStopped = { state.release(it) })
    ) {
        Box(
            Modifier
                .matchParentSize()
                .pointerInput(state) { detectTapGestures { state.close() } }
                .semantics {
                    contentDescription = "Close the panel"
                    onClick { state.close(); true }
                }
        )
        Box(
            Modifier
                .align(if (state.fromLeft) Alignment.CenterStart else Alignment.CenterEnd)
                .fillMaxHeight()
                .width(width)
                .graphicsLayer { translationX = (1f - state.open) * if (state.fromLeft) -size.width else size.width }
                .background(palette.surface)
                .drawBehind {
                    val line = 1.dp.toPx()
                    val left = if (state.fromLeft) size.width - line else 0f
                    drawRect(palette.border, androidx.compose.ui.geometry.Offset(left, 0f), androidx.compose.ui.geometry.Size(line, size.height))
                }
                // Taps beside the buttons must not reach what is behind.
                .pointerInput(Unit) { detectTapGestures { } }
                .semantics { paneTitle = title(action) }
        ) { content(action) }
    }
}

/** Lets a movement to the side on this part of the app's own screen open a panel. */
@Composable
internal fun Modifier.opensSideDrawer(state: SideDrawerState): Modifier {
    val touch = remember(state) { object { var begun = false; var refused = false } }
    return draggable(
        state = rememberDraggableState { by ->
            if (!touch.begun && !touch.refused && by != 0f) {
                touch.begun = state.begin(rightwards = by > 0f)
                touch.refused = !touch.begun
            }
            if (touch.begun) state.drag(by)
        },
        orientation = Orientation.Horizontal,
        onDragStopped = { speed ->
            if (touch.begun) state.release(speed)
            touch.begun = false
            touch.refused = false
        }
    )
}

/** Holds a page, and takes over the finger when it means a swipe for the app, see [SwipeTracker]. */
internal class SwipeFrame(context: Context) : FrameLayout(context) {
    var drawer: SideDrawerState? = null
    private val density = resources.displayMetrics.density
    private val tracker = SwipeTracker(slop = ViewConfiguration.get(context).scaledTouchSlop * 1.5f, enough = 64f * density)
    private var speed: VelocityTracker? = null
    private var lastX = 0f
    private var taken = false

    fun pageAllows() {
        if (tracker.allow(SystemClock.uptimeMillis())) openWithoutFinger()
    }

    private fun openWithoutFinger() {
        val drawer = drawer ?: return
        if (!pageMoves() && drawer.begin(tracker.rightwards)) drawer.finish()
    }

    /** A page that is wider than the screen is moved to its end first. A pixel or two is only rounding. */
    private fun pageMoves(): Boolean {
        val page = getChildAt(0) ?: return false
        return if (tracker.rightwards) page.scrollX > 2 * density && page.canScrollHorizontally(-1) else page.canScrollHorizontally(1)
    }

    /** From the first touch on: when the page answers late, little of the movement is left to measure. */
    private fun measure(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) speed?.clear()
        (speed ?: VelocityTracker.obtain().also { speed = it }).addMovement(event)
    }

    override fun onDetachedFromWindow() {
        speed?.recycle()
        speed = null
        super.onDetachedFromWindow()
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        measure(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                taken = false
                val edges = ViewCompat.getRootWindowInsets(this)?.getInsets(WindowInsetsCompat.Type.systemGestures())
                tracker.down(event.x, event.y, event.eventTime, (edges?.left ?: 0).toFloat(), (width - (edges?.right ?: 0)).toFloat())
            }
            MotionEvent.ACTION_POINTER_DOWN -> tracker.giveUp()
            MotionEvent.ACTION_MOVE -> if (tracker.move(event.x, event.y, event.eventTime, event.pointerCount) == SwipeTracker.Answer.TAKE) {
                if (pageMoves() || drawer?.begin(tracker.rightwards) != true) {
                    tracker.giveUp()
                } else {
                    taken = true
                    lastX = event.x
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }
            MotionEvent.ACTION_UP -> if (tracker.up(event.eventTime)) openWithoutFinger()
            MotionEvent.ACTION_CANCEL -> tracker.giveUp()
        }
        return taken
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!taken) return super.onTouchEvent(event)
        measure(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                drawer?.drag(event.x - lastX)
                lastX = event.x
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                speed?.computeCurrentVelocity(1_000)
                drawer?.settle(if (event.actionMasked == MotionEvent.ACTION_UP) tracker.speed(speed?.xVelocity ?: 0f, event.x, event.eventTime) else 0f)
                taken = false
            }
        }
        return true
    }
}
