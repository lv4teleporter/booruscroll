package app.danfeed.ui

import android.content.Context
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.danfeed.data.Http
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A video that is playing. The feed, a post's page and the full screen view hand it to each other, so it never starts over. */
@OptIn(UnstableApi::class)
class Playing(context: Context, val url: String) {
    var hasSound by mutableStateOf(false); private set
    var frame by mutableStateOf<ImageBitmap?>(null) // what was on screen, shown until the next place has drawn its first frame
    var view: TextureView? = null
    var users = 0
    val player: ExoPlayer = ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(DefaultDataSource.Factory(context,
        DefaultHttpDataSource.Factory().setUserAgent(Http.AGENT).setDefaultRequestProperties(listOfNotNull(Http.referer(android.net.Uri.parse(url).host)?.let { "Referer" to it }).toMap())))).build().apply {
        setMediaItem(MediaItem.fromUri(url)); volume = 0f; repeatMode = Player.REPEAT_MODE_ONE; playWhenReady = true
        addListener(object : Player.Listener { override fun onTracksChanged(tracks: Tracks) { hasSound = tracks.containsType(C.TRACK_TYPE_AUDIO) } })
        prepare()
    }
    fun sound(on: Boolean) {
        player.volume = if (on) 1f else 0f
        // With sound on, other apps' music pauses; a muted video leaves it alone.
        player.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), on)
    }
    /** Call right before the video moves somewhere else on screen. */
    fun keepFrame() { frame = view?.takeIf { it.isAvailable && it.alpha > 0 && drawn }?.bitmap?.asImageBitmap() }
    var drawn = false
}

class Playback(private val scope: CoroutineScope) {
    private val all = HashMap<String, Playing>()
    fun find(url: String) = all[url]
    /** For good: these players belong to a feed that is gone. */
    fun stop() { all.values.forEach { it.player.release() }; all.clear() }
    fun take(context: Context, url: String) = all.getOrPut(url) { Playing(context.applicationContext, url) }.also { it.users++; it.player.play() }
    fun leave(p: Playing) {
        if (--p.users > 0) return
        p.player.pause() // nobody shows it; it is kept a moment in case it is only moving
        scope.launch { delay(1000); if (p.users == 0 && all[p.url] === p) { all.remove(p.url); p.player.release() } }
    }
}

@Composable fun rememberPlaying(nav: Nav, url: String): Playing {
    val context = LocalContext.current
    val playing = remember(url) { nav.playback.take(context, url) }
    DisposableEffect(playing) { onDispose { nav.playback.leave(playing) } }
    return playing
}

/** The picture of a video. Fills its space like the still pictures do: too much is cropped, never squeezed. */
@OptIn(UnstableApi::class)
@Composable fun VideoPicture(playing: Playing, ratio: Float, modifier: Modifier = Modifier) {
    var drawn by remember(playing) { mutableStateOf(false) }
    DisposableEffect(playing) {
        val listener = object : Player.Listener { override fun onRenderedFirstFrame() {
            drawn = true; playing.drawn = true
            if (app.danfeed.BuildConfig.BUILD_TYPE == "preview") android.util.Log.i("danfeed", "video|${playing.hashCode()}|at ${playing.player.currentPosition} ms|playing ${playing.player.playWhenReady}|volume ${playing.player.volume}")
        } }
        playing.player.addListener(listener)
        onDispose { playing.player.removeListener(listener) }
    }
    LaunchedEffect(drawn) { if (drawn) { delay(100); playing.frame = null } }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(playing, owner) { // nothing plays in an app that isn't on screen
        var resume = false
        val watch = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_PAUSE) { resume = playing.player.playWhenReady; playing.player.pause() }
            else if (e == Lifecycle.Event.ON_RESUME && resume) { resume = false; playing.player.play() }
        }
        owner.lifecycle.addObserver(watch); onDispose { owner.lifecycle.removeObserver(watch) }
    }
    Box(modifier) {
        playing.frame?.let { Image(it, null, Modifier.cover(ratio), contentScale = ContentScale.FillBounds) }
        AndroidView({ TextureView(it).also { v -> playing.view = v; playing.player.setVideoTextureView(v) } }, Modifier.cover(ratio).graphicsLayer { alpha = if (drawn) 1f else 0f },
            onRelease = { playing.player.clearVideoTextureView(it); if (playing.view === it) playing.view = null })
    }
}
private fun Modifier.cover(ratio: Float) = layout { m, c ->
    val w = c.maxWidth; val h = c.maxHeight
    val wide = maxOf(w, Math.round(h * ratio)); val tall = maxOf(h, Math.round(w / ratio))
    val p = m.measure(Constraints.fixed(wide, tall))
    layout(w, h) { p.place((w - wide) / 2, Math.round((h - tall) * .2f)) }
}
