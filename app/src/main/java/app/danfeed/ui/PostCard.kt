package app.danfeed.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.danfeed.core.Post
import app.danfeed.core.artistName
import app.danfeed.core.pretty
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.launch

/** The same request everywhere, so the viewer and the preloading share the feed's copy. */
fun pictureRequest(context: Context, post: Post): ImageRequest {
    val url = if (post.videoUrl != null) post.poster else post.picture
    return ImageRequest.Builder(context).data(url).memoryCacheKey(url).crossfade(180).build()
}

@Composable fun PostCard(entry: Entry, list: PostList) {
    val look = LocalLook.current
    val scope = rememberCoroutineScope()
    // The first posts ease in one after another.
    val rise = remember(entry) { Animatable(if (entry.order < 5 && !entry.entered) 1f else 0f) }
    if (!entry.entered) LaunchedEffect(entry) { entry.entered = true; scope.launch { rise.animateTo(0f, tween(360, entry.order * 45, Ease)) } }
    Column(Modifier.fillMaxWidth().widthIn(max = 600.dp).graphicsLayer { alpha = 1 - rise.value; translationY = rise.value * 28.dp.toPx() }) {
        if (entry.hidden) Gone(entry) else Live(entry, list)
        HorizontalDivider(color = look.line)
    }
}

@Composable private fun Gone(entry: Entry) {
    val look = LocalLook.current; val app = LocalApp.current
    var muted by remember { mutableStateOf(false) }
    val artist = entry.post.artist
    Column(Modifier.padding(16.dp, 14.dp), Arrangement.spacedBy(10.dp)) {
        Text(if (muted) "You won’t see ${artistName(artist!!)} again." else "You’ll see fewer posts like this.", color = look.dim)
        if (!muted) Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Text("Undo", Modifier.clickable { app.dislike(entry.post, false); entry.hidden = false }, look.accent)
            if (artist != null) Text("Never show ${artistName(artist)}", Modifier.clickable { app.mute(artist, true); muted = true }, look.accent)
        }
    }
}

@Composable private fun Live(entry: Entry, list: PostList) {
    val look = LocalLook.current; val nav = LocalNav.current
    val post = entry.post; val artist = post.artist
    val openArtist = { if (artist != null) nav.openTag(artist, TagKind.ARTIST) }
    val why = entry.item.why.takeIf { LocalApp.current.settings.reasons }
    Row(Modifier.clickable(onClickLabel = "Open post") { nav.openPost(entry) }.padding(start = 14.dp, end = 12.5.dp, top = 11.dp, bottom = 2.dp)) {
        Box(Modifier.padding(top = if (why != null) 20.dp else 0.dp).clip(CircleShape).clickable(onClick = openArtist).semantics { contentDescription = if (artist != null) "About ${artistName(artist)}" else "Unknown artist" }) { Avatar(artist, 40.dp) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            why?.let { Text(it, color = look.dim, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = 2.dp)) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(artist?.let(::artistName) ?: "Unknown artist", Modifier.weight(1f, false).clickable(onClick = openArtist), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (artist != null) Text("@$artist", Modifier.weight(1f, false).padding(start = 5.dp), look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(" · " + remember(post) { ago(post.createdAt) }, color = look.dim, maxLines = 1)
            }
            TagLine(post)
            Media(entry, playing = list.current === entry)
            Actions(entry, Modifier.fillMaxWidth())
        }
    }
}

@Composable private fun TagLine(post: Post) {
    val look = LocalLook.current; val nav = LocalNav.current
    if (post.characters.isEmpty() && post.series.isEmpty()) { Spacer(Modifier.size(8.dp)); return }
    val text = remember(post, look) {
        buildAnnotatedString {
            val style = TextLinkStyles(SpanStyle(color = look.accent), pressedStyle = SpanStyle(background = look.lit))
            fun tag(t: String, kind: TagKind) { withLink(LinkAnnotation.Clickable(t, style) { nav.openTag(t, kind) }) { append(pretty(t).replace(' ', '\u00A0')) }; append("  ") }
            post.characters.take(4).forEach { tag(it, TagKind.CHARACTER) }
            if (post.characters.size > 4) append("and ${post.characters.size - 4} more  ")
            post.series.take(2).forEach { tag(it, TagKind.SERIES) }
        }
    }
    Text(text, Modifier.padding(top = 1.dp, bottom = 9.dp), look.dim, lineHeight = 21.sp)
}

/** The picture. [whole] shows all of it; otherwise very tall ones are cropped. */
@Composable fun Media(entry: Entry, playing: Boolean, whole: Boolean = false) {
    val look = LocalLook.current; val nav = LocalNav.current; val app = LocalApp.current; val context = LocalContext.current
    val post = entry.post
    var bounds by remember { mutableStateOf<Rect?>(null) }
    val label = "Post ${post.id}: " + pretty(post.characters.take(3).joinToString(", ").ifEmpty { "artwork" })
    // Tall pictures are cropped to 3:4. Videos keep their own shape up to 9:16, as long as that leaves some screen around them.
    val screen = LocalConfiguration.current
    val tallest = if (post.videoUrl == null) .75f else maxOf(9f / 16, (minOf(screen.screenWidthDp, 600) - 78) / (screen.screenHeightDp * .75f))
    val shape = if (whole) post.ratio.coerceIn(.4f, 6f) else post.ratio.coerceIn(minOf(tallest, 4f), 4f)
    Box(Modifier.fillMaxWidth().aspectRatio(shape).onGloballyPositioned { bounds = it.boundsInRoot() }
        .graphicsLayer { alpha = if (nav.viewer?.entry === entry) 0f else 1f } // it's the one that has grown into the viewer
        .clip(RoundedCornerShape(16.dp)).background(look.raise).border(1.dp, look.line, RoundedCornerShape(16.dp))
        .clickable(onClickLabel = "Open picture") { post.videoUrl?.let { nav.playback.find(it)?.keepFrame() }; nav.viewer = Nav.Viewer(entry, bounds) }.semantics { contentDescription = label }) {
        AsyncImage(remember(post) { pictureRequest(context, post) }, null, Modifier.fillMaxSize(), alignment = BiasAlignment(0f, -.6f), contentScale = ContentScale.Crop)
        val video = post.videoUrl
        if (video != null) {
            if (app.settings.autoplay && playing && nav.viewer == null) FeedVideo(video, post.ratio)
            else Box(Modifier.align(Alignment.Center).size(56.dp).clip(CircleShape).background(Color.Black.copy(alpha = .55f)), Alignment.Center) { Icon(Icons.Play, "Video", Modifier.size(28.dp), Color.White) }
        }
    }
}

/** Plays in the feed: looping, silent until the sound is turned on, and only for the post in the middle of the screen. */
@Composable private fun FeedVideo(url: String, ratio: Float) {
    val nav = LocalNav.current
    val playing = rememberPlaying(nav, url)
    LaunchedEffect(playing, nav.sound) { playing.sound(nav.sound) }
    VideoPicture(playing, ratio, Modifier.fillMaxSize())
    if (playing.hasSound) Box(Modifier.fillMaxSize().wrapContentSize(Alignment.BottomEnd).size(48.dp).clickable(remember { MutableInteractionSource() }, null, role = Role.Button) { nav.sound = !nav.sound }, Alignment.Center) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(Color.Black.copy(alpha = .6f)), Alignment.Center) { Icon(if (nav.sound) Icons.Sound else Icons.Muted, if (nav.sound) "Mute" else "Unmute", Modifier.size(18.dp), Color.White) }
    }
}

/** Where the middle of each button is, from the left edge of the picture (0) to its right edge (1): the same places as on X. */
private val PLACES = floatArrayOf(.0237f, .2645f, .5052f, .746f, .849f, .974f)
/** Not for me, open post, favorite, bookmark, share, download. */
@Composable fun Actions(entry: Entry, modifier: Modifier = Modifier, tint: Color = LocalLook.current.dim, big: Boolean = false, onHide: () -> Unit = {}) {
    val nav = LocalNav.current; val app = LocalApp.current
    val post = entry.post
    val size = if (big) 24.dp else 18.5.dp
    var sharing by remember { mutableStateOf(false) }
    Layout({
        Act(Icons.Hide, "Not for me", tint, size) { onHide(); app.markSeen(post); app.dislike(post, true); entry.hidden = true }
        Act(Icons.Open, "Open on ${app.site.title}", tint, size) { nav.openUrl(app.site.postUrl(post.id)) }
        LikeButton(post, tint, size)
        MarkButton(post, tint, size)
        IconButton(Icons.Share, "Share", tint = tint, size = size + 20.dp, iconSize = size, circle = false) { sharing = true }
        DownloadButton(post, tint, size)
    }, modifier) { buttons, limits ->
        val width = limits.maxWidth; val icon = (size + 20.dp).roundToPx()
        val narrow = minOf(icon, (width * (PLACES[4] - PLACES[3])).toInt()) // bookmark and share touch, but don't overlap
        val parts = buttons.mapIndexed { i, it -> it.measure(if (i == 3 || i == 4) Constraints(maxWidth = narrow) else Constraints()) }
        val height = parts.maxOf { it.height }
        layout(width, height) {
            parts.forEachIndexed { i, it ->
                val half = if (i == 2) icon / 2 else it.width / 2 // the heart has a number after it
                it.placeRelative((width * PLACES[i]).roundToInt() - half, (height - it.height) / 2)
            }
        }
    }
    if (sharing) ShareSheet(app.site.postUrl(post.id), app.site.title) { sharing = false }
}
@Composable private fun Act(icon: ImageVector, label: String, tint: Color, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) = IconButton(icon, label, tint = tint, size = size + 20.dp, iconSize = size, onClick = onClick)

/** What to do with the link to a post on its site. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun ShareSheet(link: String, site: String, onClose: () -> Unit) {
    val look = LocalLook.current; val app = LocalApp.current; val context = LocalContext.current
    ModalBottomSheet(onClose, containerColor = look.raise, contentColor = look.text, dragHandle = null) {
        @Composable fun choice(icon: ImageVector, text: String, onClick: () -> Unit) =
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { onClose(); onClick() }.padding(24.dp, 16.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(24.dp), look.text); Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        Column(Modifier.padding(top = 20.dp, bottom = 12.dp)) {
            Text("Share this post", Modifier.padding(horizontal = 24.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(link.substringAfter("://"), Modifier.padding(24.dp, 4.dp, 24.dp, 10.dp), look.dim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            choice(Icons.Copy, "Copy $site link") {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Link", link))
                if (Build.VERSION.SDK_INT < 33) app.say("Link copied.") // newer ones say so themselves
            }
            choice(Icons.Share, "Share with an app") {
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link), null))
            }
        }
    }
}

/** Pulses while the file is on its way. */
@Composable private fun DownloadButton(post: Post, tint: Color, size: androidx.compose.ui.unit.Dp) {
    val app = LocalApp.current; val look = LocalLook.current
    val busy = post.id in app.downloading
    val pulse = remember { Animatable(1f) }
    LaunchedEffect(busy) { if (busy) while (true) { pulse.animateTo(.3f, tween(450)); pulse.animateTo(1f, tween(450)) } else pulse.snapTo(1f) }
    IconButton(Icons.Download, "Download", Modifier.graphicsLayer { alpha = pulse.value }.semantics { if (busy) stateDescription = "Downloading" }, if (busy) look.accent else tint, size + 20.dp, size) { app.download(post) }
}

@Composable private fun MarkButton(post: Post, tint: Color, size: androidx.compose.ui.unit.Dp) {
    val app = LocalApp.current; val look = LocalLook.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val on = app.isMarked(post)
    val pop = remember { Animatable(1f) }
    IconButton(if (on) Icons.MarkFilled else Icons.Mark, "Bookmark", Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value }.semantics { stateDescription = if (on) "Bookmarked" else "Not bookmarked" },
        if (on) look.accent else tint, size + 20.dp, size, circle = false) {
        app.toggleMark(post)
        haptics.performHapticFeedback(if (on) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
        if (!on) scope.launch { pop.snapTo(.5f); pop.animateTo(1f, spring(.38f, Spring.StiffnessMediumLow)) }
    }
}

@Composable fun LikeButton(post: Post, tint: Color, size: androidx.compose.ui.unit.Dp) {
    val app = LocalApp.current; val look = LocalLook.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val on = app.isLiked(post)
    val pop = remember { Animatable(1f) }; val burst = remember { Animatable(1f) }
    val color = if (on) look.like else tint
    val source = remember { MutableInteractionSource() }
    Row(Modifier.clip(CircleShape).clickable(source, ripple(), role = Role.Button) {
        val turningOn = !on
        if (app.toggleLike(post)) {
            haptics.performHapticFeedback(if (turningOn) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
            if (turningOn) {
                scope.launch { pop.snapTo(.3f); pop.animateTo(1f, spring(.38f, Spring.StiffnessMediumLow)) }
                scope.launch { burst.snapTo(0f); burst.animateTo(1f, tween(520, easing = Ease)) }
            }
        }
    }.semantics { stateDescription = if (on) "Favorited" else "Not favorited" }.padding(horizontal = 10.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (on) Icons.HeartFilled else Icons.Heart, "Favorite", Modifier.size(size).drawBehind {
            val t = burst.value
            if (t < 1f) {
                val r = this.size.minDimension
                drawCircle(look.like, r * (.35f + .65f * t), alpha = .5f * (1 - t), style = Stroke(r * .4f * (1 - t)))
                for (i in 0 until 8) {
                    val a = i * PI / 4 - PI / 2
                    drawCircle(if (i % 2 == 0) look.like else look.accent, r * .11f * (1 - t), Offset(center.x + (cos(a) * r * (.5 + .9 * t)).toFloat(), center.y + (sin(a) * r * (.5 + .9 * t)).toFloat()))
                }
            }
        }.graphicsLayer { scaleX = pop.value; scaleY = pop.value }, color)
        AnimatedContent(app.likeCount(post), Modifier.padding(start = 5.dp), transitionSpec = {
            if (targetState > initialState) slideInVertically { it } togetherWith slideOutVertically { -it } else slideInVertically { -it } togetherWith slideOutVertically { it }
        }, label = "count") { Text(short(it), color = color, fontSize = if (size > 20.dp) 15.sp else 14.sp) }
    }
}
