package dev.olympus.desk

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.sin

/*
 * Movement on the glance always means something: the minute changed, all is well, something broke, something
 * was fixed, or night fell. It plays once and then holds still. Android's "Remove animations" turns it all off.
 */

/** The day turns into night, and night into day, too slowly to notice. */
internal const val NIGHT_FADE_MS = 60_000L
/** The phone was touched at night and is left alone again. */
internal const val NIGHT_RETURN_MS = 1_500L
private const val DAY_RETURN_MS = 400L
private const val RING_TRAVEL_MS = 700
private const val BREATH_STEPS = 40
private const val BREATH_REST_MS = 6_000L

/** How long the change between the day and night views takes. The clock is slow; a touch or a critical problem is not. */
internal fun nightFadeMs(dark: Boolean, byClock: Boolean, urgent: Boolean): Long = when {
    urgent -> DAY_RETURN_MS
    byClock -> NIGHT_FADE_MS
    dark -> NIGHT_RETURN_MS
    else -> DAY_RETURN_MS
}

/** Good news is worth a sweep only when the last problem was really fixed: not snoozed, and not just unheard of for a while. */
internal fun wasFixed(before: Verdict?, now: Verdict, snoozed: Boolean): Boolean =
    now == Verdict.Calm && !snoozed && (before == Verdict.Attention || before == Verdict.Critical)

private suspend fun motionAllowed() = coroutineContext[MotionDurationScale]?.scaleFactor != 0f

/** The ring's glow and the heart's size: one slow breath with one heartbeat, then a rest. */
@Stable
internal class Pulse {
    var glow by mutableFloatStateOf(0f)
    val beat = Animatable(1f)

    suspend fun run() {
        try {
            if (!motionAllowed()) return
            while (true) coroutineScope {
                delay(BREATH_REST_MS)
                launch {
                    beat.animateTo(1f, keyframes {
                        durationMillis = 900
                        1f at 0; 1.16f at 130; 1f at 300; 1.1f at 430; 1f at 700
                    })
                }
                // Ten steps a second look smooth on a glow this faint, and let an old phone idle in between.
                for (step in 1..BREATH_STEPS) {
                    withFrameNanos { }
                    glow = sin(PI * step / BREATH_STEPS).toFloat().let { it * it }
                    delay(100)
                }
            }
        } finally { glow = 0f; beat.snapTo(1f) }
    }
}

@Composable
internal fun rememberPulse(alive: Boolean): Pulse {
    val pulse = remember { Pulse() }
    LaunchedEffect(alive) { if (alive) pulse.run() }
    return pulse
}

/** A heart in a square of [side], drawn around its middle. */
internal fun heartPath(side: Float, left: Float = 0f, top: Float = 0f) = Path().apply {
    fun x(value: Float) = left + side * value
    fun y(value: Float) = top + side * value
    moveTo(x(.5f), y(.9f))
    cubicTo(x(.2f), y(.68f), x(.05f), y(.5f), x(.05f), y(.33f))
    cubicTo(x(.05f), y(.18f), x(.16f), y(.09f), x(.28f), y(.09f))
    cubicTo(x(.38f), y(.09f), x(.46f), y(.15f), x(.5f), y(.24f))
    cubicTo(x(.54f), y(.15f), x(.62f), y(.09f), x(.72f), y(.09f))
    cubicTo(x(.84f), y(.09f), x(.95f), y(.18f), x(.95f), y(.33f))
    cubicTo(x(.95f), y(.5f), x(.8f), y(.68f), x(.5f), y(.9f))
    close()
}

/** The time, with the digits that changed rolling up, the last one first. */
@Composable
internal fun RollingClock(clock: String, moving: Boolean, style: TextStyle, color: ColorProducer) {
    val inherited = LocalTextStyle.current
    Row(Modifier.clearAndSetSemantics { text = AnnotatedString(clock) }) {
        clock.forEachIndexed { index, digit ->
            val wait = (clock.lastIndex - index) * 80
            AnimatedContent(digit, Modifier.clipToBounds(), transitionSpec = {
                if (!moving) EnterTransition.None togetherWith ExitTransition.None
                else (slideInVertically(tween(480, wait)) { it } + fadeIn(tween(480, wait))) togetherWith
                    (slideOutVertically(tween(480, wait)) { -it } + fadeOut(tween(480, wait)))
            }, label = "digit") { shown -> BasicText(shown.toString(), style = inherited.merge(style), color = color, maxLines = 1, softWrap = false) }
        }
    }
}

private fun ringLinks(from: String, to: String) = from != to && setOf(from, to) == setOf("", "cluster")

/**
 * Shows one screen per route. Between the glance ("") and the cluster the ring travels, so [content] gets the
 * modifier that marks the ring and how far its screen has arrived; every other change is immediate. The two
 * screens fade their own parts, because fading a whole screen costs an old phone half its frames.
 */
@Composable
internal fun RingScreens(route: String, content: @Composable (shown: String, ring: Modifier, arrival: () -> Float) -> Unit) {
    SharedTransitionLayout(Modifier.fillMaxSize()) {
        val screens = updateTransition(route, label = "screen")
        screens.AnimatedContent(Modifier.fillMaxSize(), transitionSpec = {
            if (ringLinks(initialState, targetState)) EnterTransition.None togetherWith ExitTransition.KeepUntilTransitionsFinished
            else EnterTransition.None togetherWith ExitTransition.None
        }) { shown ->
            val ring = if (shown.isEmpty() || shown == "cluster") Modifier.sharedBounds(
                rememberSharedContentState("ring"), this,
                // The big ring does the travelling; the small one takes over where both are the same size.
                enter = fadeIn(if (shown.isEmpty()) tween(120) else tween(200, RING_TRAVEL_MS - 200)), exit = fadeOut(if (shown.isEmpty()) tween(200, RING_TRAVEL_MS - 200) else tween(120)),
                boundsTransform = { _, _ -> tween(RING_TRAVEL_MS, easing = FastOutSlowInEasing) }
            ) else Modifier
            val linked = ringLinks(screens.currentState, screens.targetState)
            val arrival = if (linked)
                transition.animateFloat({ tween(RING_TRAVEL_MS, easing = LinearEasing) }, label = "arrival") { if (it == EnterExitState.Visible) 1f else 0f } else null
            Box(if (linked) Modifier.fillMaxSize() else Modifier.fillMaxSize().background(Glance.ground)) { content(shown, ring) { arrival?.value ?: 1f } }
        }
    }
}

/** Rises into place, each [index] a little after the one before. */
internal fun Modifier.rise(index: Int, arrival: () -> Float, distance: Dp = 32.dp) = graphicsLayer {
    val part = FastOutSlowInEasing.transform(((arrival() - .15f - index.coerceAtMost(4) * .08f) / .5f).coerceIn(0f, 1f))
    alpha = part
    // Fades each piece by itself instead of through a layer in between.
    compositingStrategy = CompositingStrategy.ModulateAlpha
    translationY = (1 - part) * distance.toPx()
}
