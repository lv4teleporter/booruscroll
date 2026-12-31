package app.danfeed.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.danfeed.R
import app.danfeed.core.pretty
import app.danfeed.data.Danfeed
import app.danfeed.data.Site

/** The site's own logo. Danbooru's has a shape of its own; the others fill a square. */
@Composable fun SiteMark(site: Site, size: Dp, modifier: Modifier = Modifier) {
    val logo = when (site) {
        Site.DANBOORU -> R.drawable.site_danbooru; Site.GELBOORU -> R.drawable.site_gelbooru
        Site.SAFEBOORU -> R.drawable.site_safebooru; Site.E621 -> R.drawable.site_e621
    }
    Image(painterResource(logo), null, modifier.size(size).then(if (site == Site.DANBOORU) Modifier else Modifier.clip(RoundedCornerShape(24))))
}
/** Shows which site this is, and opens the drawer. */
@Composable fun SiteButton(nav: Nav, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    Box(modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { nav.drawer = true }.semantics { contentDescription = "Switch site" }, Alignment.Center) { SiteMark(app.site, 30.dp) }
}
/** Swiping right where there is nothing further left opens the drawer, too. */
@Composable fun Modifier.opensDrawer(nav: Nav) = nestedScroll(remember(nav) { object : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && consumed.x == 0f && available.x > 6f) nav.drawer = true
        return Offset.Zero
    }
} })

/** Who the reader is on this site, in a few words; null while that isn't known yet. */
fun who(app: Danfeed): String? = when {
    app.site.localHearts -> "${app.favoriteCount} ${if (app.favoriteCount == 1) "favorite" else "favorites"} in this app".takeIf { app.me.name.isNotEmpty() }
    app.loginRefused -> "Login needed again"
    app.me.name.isEmpty() -> null
    app.me.id == null -> "Not logged in"
    app.site == Site.GELBOORU -> "User ${app.me.name}"
    else -> pretty(app.me.name)
}

@Composable fun Drawer(nav: Nav) {
    val app = LocalApp.current; val look = LocalLook.current
    val now = who(app)
    LaunchedEffect(now) { now?.let(app::rememberWho) } // for when another site is in use
    BackHandler(nav.drawer) { nav.drawer = false }
    AnimatedVisibility(nav.drawer, enter = fadeIn(tween(220)), exit = fadeOut(tween(180))) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .55f)).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close") { nav.drawer = false })
    }
    AnimatedVisibility(nav.drawer, enter = slideInHorizontally(tween(280, easing = Ease)) { -it }, exit = slideOutHorizontally(tween(200)) { -it }) {
        val added = remember { app.addedSites() }; val more = added.size < Site.entries.size
        fun go(site: Site) { nav.drawer = false; if (site != app.site) nav.onSwitch(site) }
        Column(Modifier.fillMaxHeight().width(304.dp).clip(RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp)).background(look.raise).clickable(remember { MutableInteractionSource() }, null) {}
            .draggable(rememberDraggableState { if (it < -6f) nav.drawer = false }, Orientation.Horizontal).statusBarsPadding().navigationBarsPadding()) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(12.dp, 18.dp)) {
                Text("Your sites", Modifier.padding(start = 12.dp, bottom = 12.dp), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                for (site in added) { val on = site == app.site
                    SiteRow(site, if (on) now ?: "" else app.whoOn(site), Modifier.background(if (on) look.lit else Color.Transparent).semantics { selected = on }) { go(site) }
                }
                if (more) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button) { nav.drawer = false; nav.openSettings(Topic.ACCOUNTS) }.padding(12.dp, 11.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).clip(RoundedCornerShape(24)).background(look.lit), Alignment.Center) { Icon(Icons.Plus, null, Modifier.size(20.dp), look.text) }
                    Text("Add a site", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            HorizontalDivider(color = look.line)
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { nav.drawer = false; nav.openSettings() }.padding(24.dp, 18.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Icon(Icons.Gear, null, Modifier.size(24.dp), look.text); Text("Settings", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
/** What to know before adding a site. */
fun about(site: Site) = when (site) { Site.DANBOORU -> "Best with an account"; Site.GELBOORU -> "Account needed"; Site.SAFEBOORU -> "Safe posts, no account"; Site.E621 -> "Furry art, account optional" }
@Composable fun SiteRow(site: Site, about: String, modifier: Modifier = Modifier, end: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).then(modifier).clickable(role = Role.Button, onClick = onClick).padding(12.dp, 11.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        SiteMark(site, 42.dp)
        Column(Modifier.weight(1f)) {
            Text(site.title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            if (about.isNotEmpty()) Text(about, color = LocalLook.current.dim, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        end?.invoke()
    }
}
