package app.danfeed.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.danfeed.R
import kotlinx.coroutines.delay

/** Looks like a notification, inside the app. Tapping it opens the Update page; swiping it up or the cross sends it away. */
@Composable fun UpdateBanner(nav: Nav, modifier: Modifier = Modifier) {
    val updates = nav.updates; val look = LocalLook.current
    val shown = updates.banner && nav.viewer == null && !nav.drawer
    LaunchedEffect(shown) { if (shown) { delay(12_000); updates.hideBanner() } }
    AnimatedVisibility(shown, modifier, enter = slideInVertically(tween(380, delayMillis = 500, easing = Ease)) { -it } + fadeIn(tween(200, 500)), exit = slideOutVertically(tween(240)) { -it } + fadeOut(tween(240))) {
        val shape = RoundedCornerShape(20.dp)
        Row(Modifier.statusBarsPadding().padding(10.dp, 6.dp, 10.dp, 16.dp).widthIn(max = 520.dp).fillMaxWidth().shadow(12.dp, shape).clip(shape).background(look.raise).border(1.dp, look.line, shape)
            .draggable(rememberDraggableState { if (it < -5f) updates.dismiss() }, Orientation.Vertical)
            .clickable(role = Role.Button) { updates.dismiss(); nav.openSettings(Topic.UPDATE) }.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(Modifier.size(42.dp).clip(CircleShape).background(colorResource(R.color.icon_background)), Alignment.Center) { Image(painterResource(R.drawable.icon_image), null, Modifier.requiredSize(63.dp)) }
            Column(Modifier.weight(1f)) {
                Text("An update is available!", fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold)
                Text("Version ${updates.found?.version ?: ""} · See what’s new", color = look.dim, fontSize = 14.sp, lineHeight = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(Icons.Close, "Dismiss", size = 40.dp, iconSize = 18.dp) { updates.dismiss() }
        }
    }
}

/** Leads the way to a waiting update. */
@Composable fun UpdateDot(nav: Nav, modifier: Modifier = Modifier) {
    if (nav.updates.found != null) Box(modifier.size(10.dp).clip(CircleShape).background(LocalLook.current.accent).semantics { contentDescription = "Update available" })
}
