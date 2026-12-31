package app.danfeed.ui

import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import app.danfeed.R
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerControlView
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlin.math.abs
import kotlinx.coroutines.launch
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.DoubleClickToZoomListener
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.ZoomableState

/** Double-tap: twice as large as it fits on screen, and back. */
private object Twice : DoubleClickToZoomListener {
    override suspend fun onDoubleClick(state: ZoomableState, centroid: Offset) {
        if ((state.zoomFraction ?: 0f) > .02f) state.resetZoom() else state.zoomBy(2f, centroid)
    }
}

private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

/**
 * A picture, full screen. It grows out of the post that was tapped and shrinks back into it.
 * Tap hides the buttons, double-tap and pinch zoom, and a swipe up or down closes it.
 */
@Composable fun Viewer(nav: Nav, v: Nav.Viewer) {
    val context = LocalContext.current; val scope = rememberCoroutineScope()
    val post = v.entry.post
    val drag = remember { Animatable(0f) }
    var bare by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) } // the zoomable copy is up
    // The original, unless it is enormous.
    val original = post.fileSize < 25_000_000 || post.ext == "gif" || post.largeUrl == null
    // The zoom library counts from the picture's own size, so work out what "five times what's on screen" is for this one.
    val window = LocalWindowInfo.current.containerSize
    val limit = remember(window) {
        val shrunk = if (original || post.width <= 850) 1f else 850f / post.width
        val fits = minOf(window.width / (post.width * shrunk).coerceAtLeast(1f), window.height / (post.height * shrunk).coerceAtLeast(1f))
        maxOf(5 * fits, 1.5f) // very long pictures still zoom far enough to read
    }
    val zoom = rememberZoomableState(ZoomSpec(maxZoomFactor = limit))
    val playing = post.videoUrl?.let { rememberPlaying(nav, it) }
    if (playing != null) LaunchedEffect(playing, nav.viewerMuted) { playing.sound(!nav.viewerMuted) }
    fun close() {
        if (v.closing) return
        v.closing = true
        scope.launch {
            if ((zoom.zoomFraction ?: 0f) > 0f) zoom.resetZoom(androidx.compose.animation.core.snap()) // it would wait forever without a loaded picture
            v.open.animateTo(0f, tween(230, easing = Ease)); playing?.keepFrame(); nav.viewer = null
        }
    }
    BackHandler { close() }
    LaunchedEffect(v) { v.open.animateTo(1f, tween(300, easing = Ease)) }

    BoxWithConstraints(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) {}) {
        val density = LocalDensity.current
        val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat()
        val fit = post.ratio.let { r -> if (w / h > r) Rect(androidx.compose.ui.geometry.Offset((w - h * r) / 2, 0f), androidx.compose.ui.geometry.Size(h * r, h)) else Rect(androidx.compose.ui.geometry.Offset(0f, (h - w / r) / 2), androidx.compose.ui.geometry.Size(w, w / r)) }
        // Off-screen or unknown starting spots fade in place instead.
        val from = v.from?.takeIf { it.bottom > 0 && it.top < h && it.width > 0 } ?: fit
        val still = v.open.value == 1f && !v.closing
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = v.open.value * (1 - (abs(drag.value) / h * 1.4f).coerceAtMost(.7f)) }.background(Color.Black))

        val zoomed = (zoom.zoomFraction ?: 0f) > .01f
        Box(Modifier.fillMaxSize().draggable(rememberDraggableState { d -> scope.launch { drag.snapTo(drag.value + d) } }, Orientation.Vertical, enabled = still && !zoomed, onDragStopped = { speed ->
            if (abs(drag.value) > with(density) { 90.dp.toPx() } || abs(speed) > 2200) close() else drag.animateTo(0f, tween(200, easing = Ease))
        })) {
            // Between its place in the post and the full screen.
            val moving = Modifier.layout { m, _ ->
                val t = v.open.value
                val width = mix(from.width, fit.width, t).toInt().coerceAtLeast(1); val height = mix(from.height, fit.height, t).toInt().coerceAtLeast(1)
                val p = m.measure(Constraints.fixed(width, height))
                layout(w.toInt(), h.toInt()) { p.place(mix(from.left, fit.left, t).toInt(), (mix(from.top, fit.top, t) + drag.value * t).toInt()) }
            }.graphicsLayer { if (from === fit) alpha = v.open.value }.clip(RoundedCornerShape(with(density) { (16 * (1 - v.open.value)).dp }))
            // The feed's own copy of the picture. A video stays in here the whole time and just keeps playing.
            if (playing != null || !still || !ready) Box(moving) {
                AsyncImage(remember { pictureRequest(context, post) }, null, Modifier.fillMaxSize(), alignment = BiasAlignment(0f, -.6f), contentScale = ContentScale.Crop)
                if (playing != null) VideoPicture(playing, post.ratio, Modifier.fillMaxSize())
            }
            if (still) {
                if (playing != null) VideoControls(nav, playing) { bare = !it }
                else {
                    val full = if (original) post.fileUrl else post.largeUrl
                    val state = rememberZoomableImageState(zoom)
                    LaunchedEffect(state.isImageDisplayed) { if (state.isImageDisplayed) ready = true }
                    ZoomableAsyncImage(remember { ImageRequest.Builder(context).data(full).placeholderMemoryCacheKey(post.picture).build() }, "Post ${post.id}",
                        Modifier.fillMaxSize().graphicsLayer { translationY = drag.value }, state = state, onClick = { bare = !bare },
                        onDoubleClick = Twice)
                }
            }
        }

        val show = !bare && still
        AnimatedVisibility(show, enter = fadeIn(tween(160)), exit = fadeOut(tween(120))) {
            Box(Modifier.statusBarsPadding().padding(12.dp, 8.dp).size(40.dp).clip(CircleShape).background(Color.Black.copy(alpha = .6f)).clickable { close() }, Alignment.Center) { Icon(Icons.Close, "Close picture", Modifier.size(20.dp), Color.White) }
        }
        AnimatedVisibility(show, Modifier.align(Alignment.BottomCenter), enter = fadeIn(tween(160)), exit = fadeOut(tween(120))) {
            Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .75f)))).navigationBarsPadding().padding(24.dp, 26.dp, 24.dp, 10.dp), Alignment.Center) {
                Actions(v.entry, Modifier.widthIn(max = 420.dp).fillMaxWidth(), Color.White, big = true) { close() }
            }
        }
    }
}

/** The player's buttons and time bar. A tap brings them up or puts them away. */
@OptIn(UnstableApi::class)
@Composable private fun VideoControls(nav: Nav, playing: Playing, onControls: (Boolean) -> Unit) {
    var controls by remember { mutableStateOf<PlayerControlView?>(null) }
    Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Show controls") { controls?.let { if (it.isVisible) it.hide() else it.show() } }) {
        AndroidView({ PlayerControlView(it).apply {
            controls = this
            player = playing.player; setShowNextButton(false); setShowPreviousButton(false); showTimeoutMs = 4000
            hideImmediately()
            addVisibilityListener { seen -> onControls(seen == View.VISIBLE) }
            setPadding(0, 0, 0, (72 * resources.displayMetrics.density).toInt())
            // The mute button goes in the player's own row of buttons, just before the cogwheel, and looks like it.
            val gear = findViewById<View>(androidx.media3.ui.R.id.exo_settings)
            (gear?.parent as? ViewGroup)?.let { row ->
                row.addView(ImageButton(it).apply {
                    id = R.id.mute
                    setPadding(gear.paddingLeft, gear.paddingTop, gear.paddingRight, gear.paddingBottom)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    background = gear.background?.constantState?.newDrawable(resources)?.mutate()
                    setOnClickListener { nav.viewerMuted = !nav.viewerMuted }
                }, row.indexOfChild(gear), LinearLayout.LayoutParams(gear.layoutParams as ViewGroup.MarginLayoutParams))
            }
        } }, Modifier.fillMaxSize(), onRelease = { it.player = null }) { view ->
            view.findViewById<ImageButton>(R.id.mute)?.apply {
                visibility = if (playing.hasSound) View.VISIBLE else View.GONE
                setImageResource(if (nav.viewerMuted) R.drawable.muted else R.drawable.sound)
                contentDescription = if (nav.viewerMuted) "Unmute" else "Mute"
            }
        }
    }
}
