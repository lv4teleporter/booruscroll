package app.danfeed.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import app.danfeed.core.EXCLUDED_WHEN_NSFW
import app.danfeed.core.Kind
import app.danfeed.core.Suggestion
import app.danfeed.core.Tag
import app.danfeed.core.artistName
import app.danfeed.core.pretty
import app.danfeed.core.sourcePage
import app.danfeed.data.ArtistLink
import app.danfeed.data.Danfeed
import coil3.compose.AsyncImage
import kotlin.math.absoluteValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val statusBar @Composable get() = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
private val navBar @Composable get() = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
private val underDock @Composable get() = navBar + if (LocalApp.current.settings.bars) 72.dp else 92.dp

/** A header that follows the finger: it slides away while scrolling down and returns on the way up. */
class Collapse {
    var height by mutableFloatStateOf(1f)
    var offset by mutableFloatStateOf(0f)
    val hidden get() = (-offset / height).coerceIn(0f, 1f)
    var moved by mutableIntStateOf(0); private set // goes up with every scroll
    var snaps = false // never stays halfway: the bars either show or don't
    private var down = 0f // how far down it is at least
    fun show() { moved++; down = 0f; offset = 0f }
    val connection = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (consumed.y == 0f) return Offset.Zero
            moved++
            down = (down - consumed.y).coerceIn(0f, 100_000f)
            offset = (offset + consumed.y).coerceIn(-height, 0f)
            return Offset.Zero
        }
        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            if (snaps && offset < 0f && offset > -height) {
                val now = moved
                val to = if (hidden > .5f && down >= height) -height else 0f // at the very top, hiding would leave a gap
                animate(offset, to, animationSpec = tween(160)) { at, _ -> if (moved == now) offset = at } // until the next touch
            }
            return Velocity.Zero
        }
    }
}

@Composable fun Root(nav: Nav) {
    val app = LocalApp.current; val look = LocalLook.current
    val collapses = remember { Section.entries.associateWith { Collapse() } }
    val top = nav.pages.lastOrNull()
    val bars = app.settings.bars
    LaunchedEffect(bars) { collapses.values.forEach { it.snaps = bars; it.show() } }
    LaunchedEffect(nav.section) { if (bars) collapses.getValue(nav.section).show() }
    val behind = rememberBehind(bars)
    Box(Modifier.fillMaxSize().background(look.bg)) {
        // The screens under the dock. An open page pushes them slightly to the left.
        Box(Modifier.fillMaxSize().graphicsLayer { nav.pages.firstOrNull()?.let { translationX = -size.width * .22f * (1 - it.slide.value) } }.drawWithContent {
            drawContent()
            nav.pages.firstOrNull()?.let { drawRect(Color.Black, alpha = .45f * (1 - it.slide.value)) }
        }) {
            AnimatedContent(nav.section, Modifier.behindGlass(behind), transitionSpec = { fadeIn(tween(200)) + slideInVertically(tween(260, easing = Ease)) { it / 40 } togetherWith fadeOut(tween(90)) }, label = "section") { section ->
                val active = top == null && section == nav.section
                when (section) {
                    Section.HOME -> Home(nav, active, collapses.getValue(section))
                    Section.SEARCH -> Search(nav, active, collapses.getValue(section))
                    Section.FAVORITES -> Favorites(nav, active, collapses.getValue(section))
                }
            }
            Dock(nav, collapses.getValue(nav.section), behind, Modifier.align(Alignment.BottomCenter))
        }
        nav.pages.forEachIndexed { i, page ->
            key(page) {
                val above = nav.pages.getOrNull(i + 1)
                Box(Modifier.fillMaxSize().graphicsLayer { translationX = size.width * (page.slide.value - .22f * (1 - (above?.slide?.value ?: 1f))) }.background(look.bg)) {
                    when (page) {
                        is Nav.TagPage -> TagPage(nav, page, active = page === top)
                        is Nav.SettingsPage -> SettingsPage(nav, page)
                        is Nav.BookmarksPage -> BookmarksPage(nav, page, active = page === top)
                        is Nav.PostPage -> PostPage(nav, page, active = page === top)
                    }
                }
            }
        }
        // Back: the viewer has its own; then pages, search results, and finally home.
        BackHandler(top == null && nav.section != Section.HOME) {
            if (nav.section == Section.SEARCH && (nav.terms.isNotEmpty() || nav.searchText.isNotEmpty())) nav.search(emptyList()) else nav.section = Section.HOME
        }
        PredictiveBackHandler(top != null) { progress ->
            val page = nav.pages.lastOrNull() ?: return@PredictiveBackHandler
            try {
                progress.collect { page.slide.snapTo(it.progress * .35f) }
                nav.closePage()
            } catch (e: CancellationException) { app.scope.launch { page.slide.animateTo(0f, tween(180)) } }
        }
        Drawer(nav)
        nav.viewer?.let { key(it) { Viewer(nav, it) } }
        Toast(Modifier.align(Alignment.BottomCenter))
        UpdateBanner(nav, Modifier.align(Alignment.TopCenter))
    }
}

@Composable private fun Toast(modifier: Modifier) {
    val app = LocalApp.current; val look = LocalLook.current
    val message = app.message
    var last by remember { mutableStateOf("") }
    if (message != null) { last = message.text; LaunchedEffect(message) { delay(3500); if (app.message === message) app.message = null } }
    AnimatedVisibility(message != null, modifier.padding(bottom = underDock, start = 20.dp, end = 20.dp), enter = fadeIn() + slideInVertically(tween(280, easing = Ease)) { it }, exit = fadeOut() + slideOutVertically { it / 2 }) {
        Text(last, Modifier.shadow(8.dp, CircleShape).clip(RoundedCornerShape(24.dp)).background(look.text).padding(18.dp, 12.dp), look.bg, textAlign = TextAlign.Center)
    }
}

// ---------------------------------------------------------------- dock

/** The three places: a floating dock, or a bar of glass along the bottom. */
@Composable private fun Dock(nav: Nav, collapse: Collapse, behind: GraphicsLayer?, modifier: Modifier) {
    val look = LocalLook.current; val app = LocalApp.current
    val at by animateFloatAsState(nav.section.ordinal.toFloat(), spring(.78f, 420f), label = "dock")
    // Pressed again, a button only goes back to the top, at once. Refreshing is for pulling down.
    fun again(list: PostList) { collapse.show(); list.toTop() }
    @Composable fun buttons(size: Dp, shape: @Composable () -> Modifier) {
        @Composable fun button(on: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
            val source = remember { MutableInteractionSource() }
            Box(shape().clickable(source, null, role = Role.Tab, onClick = onClick).semantics { selected = on }.press(source), Alignment.Center) { Icon(icon, label, Modifier.size(size), look.text) }
        }
        val s = nav.section
        button(s == Section.HOME, if (s == Section.HOME) Icons.HomeFilled else Icons.Home, "Home") {
            if (s != Section.HOME) nav.section = Section.HOME
            else again(if (nav.homeTab == 0) nav.forYou else nav.following)
        }
        button(s == Section.SEARCH, if (s == Section.SEARCH) Icons.SearchBold else Icons.Search, "Search") {
            // Again: back to the top first, then to the search box.
            if (s != Section.SEARCH) nav.section = Section.SEARCH
            else if (nav.terms.isEmpty() && nav.searchText.isEmpty() && nav.popular.state.firstVisibleItemIndex > 0) again(nav.popular)
            else nav.focusSearch++
        }
        button(s == Section.FAVORITES, if (s == Section.FAVORITES) Icons.HeartFilled else Icons.Heart, "Favorites") {
            if (s != Section.FAVORITES) nav.section = Section.FAVORITES else again(nav.favorites[nav.favoritesOrder])
        }
    }
    if (app.settings.bars) Column(modifier.fillMaxWidth().graphicsLayer { translationY = size.height * collapse.hidden; alpha = 1 - collapse.hidden }
        .glass(behind, look, { collapse.moved }, top = { (behind?.size?.height ?: 0) - it * (1 - collapse.hidden) }).clickable(remember { MutableInteractionSource() }, null) {}) {
        HorizontalDivider(color = look.line)
        Row(Modifier.fillMaxWidth().padding(bottom = navBar)) { buttons(27.dp) { Modifier.weight(1f).height(54.dp) } }
    } else Row(modifier.padding(bottom = navBar + 14.dp).graphicsLayer { val s = 1 - .13f * collapse.hidden; scaleX = s; scaleY = s; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, 1f) }
        .shadow(14.dp, CircleShape).clip(CircleShape).background(look.dock).border(1.dp, look.lit, CircleShape).padding(5.dp)
        .drawBehind { val w = 68.dp.toPx(); drawRoundRect(look.lit, Offset(at * w, 0f), Size(w, size.height), CornerRadius(size.height / 2)) }) {
        buttons(25.dp) { Modifier.size(68.dp, 48.dp).clip(CircleShape) }
    }
}

// ---------------------------------------------------------------- headers and tabs

/** Tabs whose underline follows the finger while swiping between pages. With glass bars it is as wide as the tab. */
@Composable fun Tabs(names: List<String>, pager: PagerState, modifier: Modifier = Modifier, onAgain: () -> Unit = {}) {
    val look = LocalLook.current; val wide = LocalApp.current.settings.bars
    val scope = rememberCoroutineScope()
    val spots = remember { mutableStateMapOf<Int, Pair<Float, Float>>() } // each word's left edge and width
    Row(modifier.fillMaxWidth().height(48.dp).drawBehind {
        val p = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, names.size - 1f)
        if (wide) {
            val w = size.width / names.size; val gap = 8.dp.toPx(); val h = 3.dp.toPx()
            return@drawBehind drawRoundRect(look.text, Offset(p * w + gap, size.height - h), Size(w - 2 * gap, h), CornerRadius(h))
        }
        val a = spots[p.toInt()] ?: return@drawBehind; val b = spots[(p.toInt() + 1).coerceAtMost(names.size - 1)] ?: a
        val f = p - p.toInt(); val h = 4.dp.toPx()
        drawRoundRect(look.accent, Offset(a.first + (b.first - a.first) * f, size.height - h), Size(a.second + (b.second - a.second) * f, h), CornerRadius(h))
    }) {
        names.forEachIndexed { i, name ->
            val on = pager.targetPage == i
            Box(Modifier.weight(1f).fillMaxHeight().clickable { if (on) onAgain() else scope.launch { pager.animateScrollToPage(i, animationSpec = tween(320, easing = Ease)) } }
                .semantics { role = Role.Tab; selected = on }.onGloballyPositioned { box -> spots[i]?.let { (_, w) -> spots[i] = box.positionInParent().x + (box.size.width - w) / 2 to w } ?: run { spots[i] = box.positionInParent().x + box.size.width / 2f to 0f } }, Alignment.Center) {
                Text(name, Modifier.onSizeChanged { spots[i] = (spots[i]?.let { (x, w) -> x + (w - it.width) / 2 } ?: 0f) to it.width.toFloat() },
                    if (on || wide) look.text else look.dim, fontWeight = if (on || wide) FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
}

/** The part of the screen that slides away while scrolling down. [behind] is what its glass shows. */
@Composable private fun Header(collapse: Collapse, behind: GraphicsLayer?, line: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val look = LocalLook.current
    val bars = LocalApp.current.settings.bars
    if (bars) Box(Modifier.fillMaxWidth().onSizeChanged { collapse.height = it.height.toFloat().coerceAtLeast(1f) }) {
        // All of it leaves. The posts behind the clock are only darkened a little, so it stays readable.
        Box(Modifier.fillMaxWidth().height(statusBar * 1.4f).background(Brush.verticalGradient(listOf(look.bg.copy(alpha = .9f), look.bg.copy(alpha = .6f), look.bg.copy(alpha = 0f)))))
        Box(Modifier.matchParentSize().glass(behind, look, { collapse.moved }, height = { it + collapse.offset }))
        Column(Modifier.graphicsLayer { translationY = collapse.offset }.clickable(remember { MutableInteractionSource() }, null) {}.padding(top = statusBar)) {
            content()
            HorizontalDivider(color = look.line)
        }
    } else Box(Modifier.fillMaxWidth().clipToBounds()) {
        Column(Modifier.padding(top = statusBar).onSizeChanged { collapse.height = it.height.toFloat().coerceAtLeast(1f) }.graphicsLayer { translationY = collapse.offset }.background(look.glass).clickable(remember { MutableInteractionSource() }, null) {}) {
            content()
            if (line) HorizontalDivider(color = look.line)
        }
        Spacer(Modifier.fillMaxWidth().height(statusBar).background(look.glass))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun Refreshable(list: PostList, below: Dp, onRefresh: () -> Unit, content: @Composable () -> Unit) {
    val look = LocalLook.current
    val state = rememberPullToRefreshState()
    // A light bump once letting go would refresh. Pulling back and forth over that point bumps each time.
    val view = androidx.compose.ui.platform.LocalView.current
    LaunchedEffect(state) {
        snapshotFlow { state.distanceFraction >= 1f }.collect { far ->
            if (far && !list.refreshing) androidx.core.view.ViewCompat.performHapticFeedback(view, androidx.core.view.HapticFeedbackConstantsCompat.GESTURE_THRESHOLD_ACTIVATE)
        }
    }
    PullToRefreshBox(list.refreshing, onRefresh, Modifier.fillMaxSize(), state, indicator = {
        PullToRefreshDefaults.Indicator(state, list.refreshing, Modifier.align(Alignment.TopCenter).padding(top = below), look.raise, look.accent)
    }) { content() }
}

// ---------------------------------------------------------------- home

@Composable private fun Home(nav: Nav, active: Boolean, collapse: Collapse) {
    val app = LocalApp.current
    val pager = rememberPagerState(nav.homeTab) { 2 }
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { nav.homeTab = it; collapse.show() } }
    val lists = listOf(nav.forYou, nav.following)
    val bars = app.settings.bars; val behind = rememberBehind(bars)
    val top = statusBar + if (bars) 99.dp else 49.dp
    // Following or muting someone elsewhere updates the Following tab.
    val chosen = app.followed
    LaunchedEffect(chosen) { if (nav.followedShown != null && nav.followedShown != chosen && !nav.pickingFollows) nav.following.reset(); nav.followedShown = chosen }
    Box(Modifier.fillMaxSize().nestedScroll(collapse.connection).opensDrawer(nav)) {
        HorizontalPager(pager, Modifier.fillMaxSize().behindGlass(behind), beyondViewportPageCount = 1, key = { it }) { i ->
            val list = lists[i]
            if (i == 1 && (chosen.isEmpty() || nav.pickingFollows)) { FollowSomeone(nav, top); return@HorizontalPager }
            Refreshable(list, top, { nav.refreshHome(list) }) {
                PostColumn(list, active && (pager.settledPage == i || (i == 0 && list.entries.isEmpty())), padding = PaddingValues(top = top, bottom = underDock),
                    empty = if (i == 0) "Nothing new right now. Allowing more ratings in Settings gives the feed more to choose from." else "Nothing from who you follow matches your ratings and blacklist.")
            }
        }
        Header(collapse, behind) {
            if (bars) {
                Row(Modifier.fillMaxWidth().height(50.dp).padding(start = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) { SiteButton(nav) }
                Tabs(listOf("For you", "Following"), pager) { nav.scrollHomeUp(collapse) }
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                SiteButton(nav, Modifier.padding(start = 8.dp))
                Tabs(listOf("For you", "Following"), pager, Modifier.weight(1f).padding(end = 52.dp)) { nav.scrollHomeUp(collapse) } // the names stay in the middle
            }
        }
    }
}

/** Shown while nothing is followed: the reader's most-favorited artists and characters. */
@Composable private fun FollowSomeone(nav: Nav, top: Dp) {
    val app = LocalApp.current; val look = LocalLook.current
    val (artists, characters) = remember(app.favoriteCount) { app.topFavorites(8) { it.a } to app.topFavorites(6) { it.ch } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, top + 18.dp, 16.dp, underDock + 60.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Text("Follow someone", fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Text("New posts from anyone you follow show up here, newest first. " + if (artists.isNotEmpty()) "These are the ones you favorite most." else "Tap an artist or a tag in For you to follow them.", color = look.dim, modifier = Modifier.padding(top = 6.dp))
            }
            items(artists) { (name, n) -> FollowRow(nav, name, n, true) }
            if (characters.isNotEmpty()) item { Text("Characters", color = look.dim, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp)) }
            items(characters) { (name, n) -> FollowRow(nav, name, n, false) }
        }
        AnimatedVisibility(app.followed.isNotEmpty(), Modifier.align(Alignment.BottomCenter).padding(bottom = underDock), enter = fadeIn() + slideInVertically { it }, exit = fadeOut()) {
            Pill("Show their posts", solid = true) { nav.pickingFollows = false; nav.following.reset() }
        }
    }
}
@Composable private fun FollowRow(nav: Nav, name: String, count: Int, artist: Boolean) {
    val app = LocalApp.current; val look = LocalLook.current
    val on = app.isFollowed(name, artist)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (artist) Avatar(name, 42.dp)
        Column(Modifier.weight(1f)) { Text(if (artist) artistName(name) else pretty(name), fontWeight = FontWeight.Bold); Text("$count in your favorites", color = look.dim, fontSize = 14.sp) }
        Pill(if (on) "Following" else "Follow", solid = !on) { nav.pickingFollows = true; app.follow(name, artist, !on) }
    }
}

// ---------------------------------------------------------------- favorites

@Composable private fun Favorites(nav: Nav, active: Boolean, collapse: Collapse) {
    val app = LocalApp.current; val look = LocalLook.current
    LaunchedEffect(Unit) {
        try { app.start() } catch (e: Exception) { return@LaunchedEffect }
        if (app.favoritesChanged) {
            for (i in 0 until 12) { if (app.waitingLikes == 0) break; delay(300) } // let new favorites reach the site first
            app.favoritesChanged = false
            nav.favorites.forEach { it.reset() }
        }
    }
    val pager = rememberPagerState(nav.favoritesOrder) { 2 }
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { nav.favoritesOrder = it; collapse.show() } }
    val top = statusBar + 49.dp + 50.dp; val behind = rememberBehind(app.settings.bars)
    Box(Modifier.fillMaxSize().nestedScroll(collapse.connection).opensDrawer(nav)) {
        if (app.me.id == null && app.me.name.isNotEmpty() && !app.site.localHearts) Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Text("Log in to ${app.site.title} to see your favorites here.", color = look.dim, textAlign = TextAlign.Center)
            Pill("Log in", solid = true) { nav.logIn() }
        } else HorizontalPager(pager, Modifier.fillMaxSize().behindGlass(behind), key = { it }) { i ->
            val list = nav.favorites[i]
            Refreshable(list, top, { list.refresh() }) { PostColumn(list, active && pager.settledPage == i, padding = PaddingValues(top = top, bottom = underDock), empty = if (app.site.localHearts && app.favoriteCount == 0) "Tap the heart on a post to keep it here. Your ${app.site.title} favorites are saved in the app." else "None of your favorites match your ratings and blacklist.") }
        }
        Header(collapse, behind) {
            Row(Modifier.height(50.dp).padding(start = 8.dp, top = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { SiteButton(nav); Text("Favorites", fontSize = 25.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold) }
            Tabs(listOf("Recent", "Top"), pager) { collapse.show(); nav.favorites[pager.currentPage].toTop() }
        }
    }
}

// ---------------------------------------------------------------- bookmarks, from the drawer

@Composable private fun BookmarksPage(nav: Nav, page: Nav.BookmarksPage, active: Boolean) {
    val app = LocalApp.current; val look = LocalLook.current; val list = nav.bookmarks
    val settled = page.slide.value == 0f || list.entries.isNotEmpty()
    // The empty pointerInput keeps taps from reaching the page underneath.
    Column(Modifier.fillMaxSize().background(look.bg).pointerInput(Unit) {}) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(horizontal = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            IconButton(Icons.Back, "Back", tint = look.text) { nav.closePage() }
            Column(Modifier.weight(1f).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "To the top") { list.toTop() }) {
                Text("Bookmarks", fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold)
                Text((if (app.marks.isEmpty()) "" else "%,d on ".format(app.marks.size)) + app.site.title, color = look.dim, fontSize = 13.sp, lineHeight = 17.sp)
            }
        }
        HorizontalDivider(color = look.line)
        Refreshable(list, 0.dp, { list.refresh() }) {
            PostColumn(list, active && settled, padding = PaddingValues(bottom = navBar + 24.dp),
                empty = if (app.marks.isEmpty()) "Tap the bookmark on a post to keep it here. Only you can see these, and they’re saved in this app." else "None of your bookmarks match your ratings and blacklist.")
        }
    }
}

// ---------------------------------------------------------------- search

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun Search(nav: Nav, active: Boolean, collapse: Collapse) {
    val app = LocalApp.current; val look = LocalLook.current
    val focus = remember { FocusRequester() }; val manager = LocalFocusManager.current; val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    var typing by remember { mutableStateOf(false) }
    // Results, a page or a picture showing up means typing is over.
    val done = nav.viewer != null || nav.pages.isNotEmpty()
    LaunchedEffect(nav.terms, done) { if (done || (nav.terms.isNotEmpty() && nav.searchText.isEmpty())) { keyboard?.hide(); manager.clearFocus(true) } }
    LaunchedEffect(Unit) { app.warmTags(); try { app.start() } catch (_: Exception) {} }
    var seenFocus by remember { mutableIntStateOf(nav.focusSearch) }
    LaunchedEffect(nav.focusSearch) { if (seenFocus != nav.focusSearch) { seenFocus = nav.focusSearch; collapse.show(); focus.requestFocus() } }

    val text = nav.searchText
    var found by remember { mutableStateOf<List<Suggestion>?>(null) }
    LaunchedEffect(text) {
        val bare = text.trim().removePrefix("-").removePrefix("~")
        if (bare.isEmpty()) { found = null; return@LaunchedEffect }
        val local = app.suggest(bare)
        if (local.isNotEmpty()) found = local
        if (local.size >= 5 || bare.length < 2) return@LaunchedEffect
        delay(300)
        val live = try { app.suggestLive(bare) } catch (e: java.io.IOException) { emptyList() }
        found = local + live.filter { l -> local.none { it.tag.name == l.tag.name } }
    }
    fun choose(s: Suggestion, combine: Boolean) {
        val sign = text.trim().firstOrNull()?.takeIf { it == '-' || it == '~' }?.toString() ?: ""
        if (!combine) manager.clearFocus()
        if (combine || sign.isNotEmpty() || nav.terms.isNotEmpty()) nav.search(nav.terms + (sign + s.tag.name))
        else { nav.searchText = ""; app.rememberSearch(s.tag.name); nav.openTag(s.tag.name, kindOf(s.tag)) }
    }
    fun submit() {
        val typed = text.trim().lowercase()
        manager.clearFocus()
        if (typed.isEmpty()) return
        val bare = typed.removePrefix("-").removePrefix("~"); val name = bare.replace(Regex("\\s+"), "_")
        scope.launch {
            val best = app.suggest(bare, 1).firstOrNull()
            if (best != null && (best.tag.name == name || best.via == name || (' ' in bare && best.tag.name.startsWith(name)))) choose(best, false)
            else exactTag(app, name)?.let { choose(it, false) } ?: nav.search(nav.terms + typed.split(Regex("\\s+")))
        }
    }

    var barHeight by remember { mutableIntStateOf(0) }
    val top = with(LocalDensity.current) { barHeight.toDp() }
    // With glass bars the search box slides away like the other headers; otherwise it stays on screen.
    val bars = app.settings.bars; val behind = rememberBehind(bars)
    LaunchedEffect(text.isBlank(), nav.terms, typing) { collapse.show() }
    val pager = if (nav.terms.isEmpty()) null else key(nav.shownResults.size) { rememberPagerState(nav.searchOrder) { nav.shownResults.size } }
    if (pager != null) LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { nav.searchOrder = it; collapse.show() } }
    Box(Modifier.fillMaxSize().imePadding().then(if (bars) Modifier.nestedScroll(collapse.connection) else Modifier)) {
        Box(Modifier.fillMaxSize().behindGlass(behind)) { when {
            text.isNotBlank() -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = top, bottom = underDock)) {
                items(found ?: emptyList(), key = { it.tag.name }) { s -> SuggestionRow(s, Modifier.animateItem(), { choose(s, false) }, { choose(s, true) }) }
                if (found?.isEmpty() == true) item { Text("No tags match that.", Modifier.fillMaxWidth().padding(32.dp), look.dim, textAlign = TextAlign.Center) }
            }
            pager != null -> { val lists = nav.shownResults
                HorizontalPager(pager, Modifier.fillMaxSize(), key = { it }) { i -> PostColumn(lists[i], active && pager.settledPage == i, padding = PaddingValues(top = top, bottom = underDock), empty = "No posts match. Try fewer tags, or allow more ratings in Settings.") }
            }
            else -> {
                LaunchedEffect(app.trends.isEmpty(), app.settings.ratings) { try { app.findTrends() } catch (_: java.io.IOException) {} } // the posts below report the problem
                Refreshable(nav.popular, top, { nav.popular.refresh { try { app.findTrends(again = true) } catch (_: java.io.IOException) {} } }) {
                    PostColumn(nav.popular, active, padding = PaddingValues(top = top, bottom = underDock), empty = "No popular posts match your ratings and blacklist today.") {
                        // One item that is always there, so what loads into it appears on screen and not above it.
                        item(key = "top") {
                            Column(Modifier.fillMaxWidth().heightIn(min = 1.dp)) {
                                if (typing) Recent(nav, app.searches)
                                Trending(nav)
                                if (!typing) Recent(nav, app.searches.take(3))
                            }
                        }
                        item(key = "popular") { Column(Modifier.fillMaxWidth().animateItem()) { HorizontalDivider(color = look.line); Title("Popular today", Modifier.padding(16.dp, 14.dp, 16.dp, 6.dp)) } }
                    }
                }
            }
        }
        } // the posts, behind the glass
        val tabs = pager != null && text.isBlank()
        Box(Modifier.onSizeChanged { barHeight = it.height }) { Header(collapse, behind, line = tabs) { Column(Modifier.fillMaxWidth().padding(start = 14.dp, top = 10.dp, end = 14.dp, bottom = if (tabs) 0.dp else 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { if (!typing) SiteButton(nav, Modifier.padding(end = 6.dp).offset(x = (-6).dp))
            Row(Modifier.weight(1f).height(46.dp).clip(CircleShape).background(look.raise).padding(start = 16.dp, end = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Icon(Icons.Search, null, Modifier.size(20.dp), look.dim)
                BasicTextField(text, { nav.searchText = it }, Modifier.weight(1f).focusRequester(focus).onFocusChanged { typing = it.isFocused }.semantics { contentDescription = "Search tags" }, singleLine = true,
                    textStyle = TextStyle(look.text, 16.sp), cursorBrush = SolidColor(look.accent),
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, false, KeyboardType.Text, ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { submit() }),
                    decorationBox = { field -> Box(contentAlignment = Alignment.CenterStart) { if (text.isEmpty()) Text("Search tags", color = look.dim, fontSize = 16.sp); field() } })
                if (text.isNotEmpty() || nav.terms.isNotEmpty()) IconButton(Icons.Close, "Clear search", size = 38.dp, iconSize = 18.dp) { if (text.isNotEmpty()) nav.searchText = "" else nav.search(emptyList()) }
            } }
            if (nav.terms.isNotEmpty()) FlowRow(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                for (t in nav.terms) Text(pretty(t) + "  ×", Modifier.clip(CircleShape).background(look.lit).clickable(onClickLabel = "Remove") { nav.search(nav.terms - t) }.padding(14.dp, 7.dp), fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
        if (tabs && pager != null) Tabs(nav.resultTabs, pager, Modifier.padding(top = 6.dp)) { collapse.show(); nav.shownResults[pager.currentPage].toTop() }
        } }
    }
}
/** A single tag has a page of its own, with "For you". Searches are for everything else. */
private fun kindOf(tag: Tag) = when (tag.category) { 1 -> TagKind.ARTIST; 3 -> TagKind.SERIES; 4 -> TagKind.CHARACTER; 2 -> TagKind.SPECIES; else -> TagKind.GENERAL }
/** The tag with this very name, also when it is too rare for the list in the app. */
private suspend fun exactTag(app: Danfeed, name: String): Suggestion? {
    if (' ' in name || name.startsWith('-') || name.startsWith('~') || '*' in name) return null
    return app.suggest(name, 1).firstOrNull { it.tag.name == name } ?: try { app.suggestLive(name).firstOrNull { it.tag.name == name } } catch (e: java.io.IOException) { null }
}
@Composable private fun Recent(nav: Nav, searches: List<String>) {
    val scope = rememberCoroutineScope()
    val app = LocalApp.current; val look = LocalLook.current
    if (searches.isEmpty()) return
    Row(Modifier.fillMaxWidth().padding(16.dp, 14.dp, 16.dp, 4.dp), Arrangement.SpaceBetween) { Title("Recent"); Text("Clear", Modifier.clickable { app.rememberSearch(null) }, look.accent) }
    for (o in searches) Row(Modifier.fillMaxWidth().clickable { scope.launch { exactTag(app, o)?.let { nav.openTag(o, kindOf(it.tag)) } ?: nav.search(o.split(' ')) } }.padding(16.dp, 11.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { Icon(Icons.Clock, null, Modifier.size(20.dp), look.dim); Text(pretty(o)) }
}
/** The characters and series that stand out among today's popular posts. */
@Composable private fun Trending(nav: Nav) {
    val app = LocalApp.current; val look = LocalLook.current
    var all by rememberSaveable { mutableStateOf(false) }
    if (app.trends.isEmpty()) return
    Title("Trending", Modifier.padding(16.dp, 14.dp, 16.dp, 4.dp))
    for (t in if (all) app.trends else app.trends.take(5)) {
        val kind = if (t.kind == Kind.CHARACTER) TagKind.CHARACTER else TagKind.SERIES
        Column(Modifier.fillMaxWidth().clickable { nav.openTag(t.name, kind) }.padding(16.dp, 8.dp)) {
            Text(pretty(t.name), color = if (t.kind == Kind.CHARACTER) look.character else look.series, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("${kind.label} · ${t.posts} popular posts today", color = look.dim, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
    if (app.trends.size > 5) Text(if (all) "Show less" else "Show more", Modifier.fillMaxWidth().clickable { all = !all }.padding(16.dp, 12.dp), look.accent)
}
@Composable private fun Title(text: String, modifier: Modifier = Modifier) = Text(text, modifier, fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)
@Composable private fun SuggestionRow(s: Suggestion, modifier: Modifier, onOpen: () -> Unit, onAdd: () -> Unit) {
    val look = LocalLook.current
    val (kind, color) = when (s.tag.category) { 1 -> "Artist" to look.artist; 3 -> "Series" to look.series; 4 -> "Character" to look.character; 5 -> "Meta" to look.text; 2 -> "Species" to look.text; else -> "General" to look.text }
    Row(modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 18.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 9.dp)) {
            Text(pretty(s.tag.name), color = color, fontWeight = FontWeight.Medium)
            Text(listOfNotNull(kind, s.via?.let { "also “${pretty(it)}”" }).joinToString(" · "), color = look.dim, fontSize = 13.sp)
        }
        Text(short(s.tag.count), Modifier.padding(horizontal = 8.dp), look.dim, fontSize = 13.sp)
        IconButton(Icons.Plus, "Add ${pretty(s.tag.name)} to this search", size = 46.dp, iconSize = 20.dp, onClick = onAdd)
    }
}

// ---------------------------------------------------------------- one post

/** A post by itself: the whole picture, and all of its tags underneath. */
@Composable private fun PostPage(nav: Nav, page: Nav.PostPage, active: Boolean) {
    val app = LocalApp.current; val look = LocalLook.current
    val entry = page.entry; val post = entry.post; val artist = post.artist
    LaunchedEffect(entry.hidden) { if (entry.hidden) nav.closePage() } // "Not for me"; the list offers to undo it
    val openArtist = { if (artist != null) nav.openTag(artist, TagKind.ARTIST) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().height(50.dp).padding(horizontal = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            IconButton(Icons.Back, "Back", tint = look.text) { nav.closePage() }
            Text("Post", fontSize = 19.sp, fontWeight = FontWeight.Bold)
        }
        LazyColumn(Modifier.fillMaxSize(), page.scroll, PaddingValues(bottom = navBar + 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            item {
                Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 14.dp)) {
                    Row(Modifier.padding(top = 8.dp, bottom = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Avatar(artist, 44.dp, Modifier.clip(CircleShape).clickable(onClick = openArtist))
                        Column(Modifier.weight(1f).clickable(remember { MutableInteractionSource() }, null, onClick = openArtist)) {
                            Text(artist?.let(::artistName) ?: "Unknown artist", fontWeight = FontWeight.Bold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            if (artist != null) Text("@$artist", color = look.dim, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                        if (artist != null) { val on = app.isFollowed(artist, true); Pill(if (on) "Following" else "Follow", solid = !on) { app.follow(artist, true, !on) } }
                    }
                    Media(entry, playing = active, whole = true)
                    Text(remember(post) { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(post.createdAt)) } +
                        " · ${post.width} × ${post.height}", Modifier.padding(top = 12.dp), look.dim)
                    val rating = when (post.rating) { "g" -> "General"; "s" -> "Sensitive"; "q" -> "Questionable"; else -> "Explicit" }
                    Text("Score ${post.score} · $rating", Modifier.padding(top = 2.dp, bottom = 10.dp), look.dim)
                    if (post.source.isNotBlank()) { val page = sourcePage(post.source); val web = page.startsWith("http")
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).then(if (web) Modifier.clickable(onClickLabel = "Open the source") { nav.openUrl(page) } else Modifier).padding(bottom = 10.dp, top = 2.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Icon(Icons.Link, "Source", Modifier.size(17.dp), look.dim)
                            Text(if (web) page.substringAfter("://").removePrefix("www.") else page, color = if (web) look.accent else look.dim, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                    }
                }
                HorizontalDivider(color = look.line)
                Actions(entry, Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 18.dp, vertical = 2.dp), big = true)
                HorizontalDivider(color = look.line)
            }
            val groups = listOf(
                Triple(if (post.artists.size > 1) "Artists" else "Artist", post.artists.filter { it != "banned_artist" }, TagKind.ARTIST),
                Triple(if (post.characters.size > 1) "Characters" else "Character", post.characters, TagKind.CHARACTER),
                Triple("Series", post.series, TagKind.SERIES), Triple("Tags", post.general.filter { it !in EXCLUDED_WHEN_NSFW }, TagKind.GENERAL), Triple("About the file", post.meta.toList(), TagKind.GENERAL))
            for ((title, tags, kind) in groups) if (tags.isNotEmpty()) item(key = title) {
                Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(14.dp, 16.dp, 14.dp, 0.dp)) {
                    Text(title, color = look.dim, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    TagChips(tags, when (kind) { TagKind.ARTIST -> look.artist; TagKind.CHARACTER -> look.character; TagKind.SERIES -> look.series; else -> look.text }) { nav.openTag(it, kind) }
                }
            }
        }
    }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun TagChips(tags: List<String>, color: Color, onOpen: (String) -> Unit) {
    val look = LocalLook.current
    FlowRow(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        for (t in tags) Text(pretty(t), Modifier.clip(CircleShape).background(look.raise).clickable(role = Role.Button) { onOpen(t) }.padding(14.dp, 8.dp), color, fontSize = 15.sp, lineHeight = 20.sp)
    }
}

// ---------------------------------------------------------------- artist, character, series and other tag pages

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun TagPage(nav: Nav, page: Nav.TagPage, active: Boolean) {
    val app = LocalApp.current; val look = LocalLook.current
    val artist = page.kind == TagKind.ARTIST
    val title = if (artist) artistName(page.name) else pretty(page.name)
    val pager = rememberPagerState(page.order) { page.lists.size }
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { page.order = it } }
    var links by remember { mutableStateOf<List<ArtistLink>?>(null) }; var allLinks by remember { mutableStateOf(false) }
    val times = remember(app.favoriteCount) { app.timesFavorited(page.name) }
    var asking by remember { mutableStateOf(false) }; var changing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(page) {
        try { app.start(); page.total = app.countPosts(page.name) } catch (_: java.io.IOException) {}
        if (artist) links = app.avatars.links(page.name).filter { it.active }
    }

    @Composable fun chip(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, color: Color = look.accent, onClick: () -> Unit) =
        Row(Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(vertical = 5.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) { Icon(icon, null, Modifier.size(16.dp), if (color == look.accent) look.dim else color); Text(text, color = color) }
    // The page slides in first; its posts start loading once it's there.
    val settled = page.slide.value == 0f || page.lists[0].entries.isNotEmpty()
    // Both lists leave room for the header at their top. It moves with whichever is on screen, and between the two during a swipe.
    val density = LocalDensity.current
    var headerHeight by remember { mutableIntStateOf(0) }
    val barHeight = statusBar + 40.dp
    val most = (headerHeight - with(density) { (barHeight + 49.dp).toPx() }).coerceAtLeast(0f) // then only the name and the tabs are left
    fun up(i: Int) = page.lists[i].state.let { if (it.firstVisibleItemIndex > 0) most else minOf(it.firstVisibleItemScrollOffset.toFloat(), most) }
    fun up(): Float {
        val p = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, page.lists.size - 1f); val i = p.toInt()
        return up(i) * (1 - (p - i)) + up(minOf(i + 1, page.lists.size - 1)) * (p - i)
    }
    val scrolled by remember(most) { derivedStateOf { most > 0 && up() >= minOf(most, with(density) { 150.dp.toPx() }) } }
    HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { it }) { i ->
        PostColumn(page.lists[i], active && settled && pager.currentPage == i, padding = PaddingValues(bottom = navBar + 24.dp),
            empty = if (!artist && app.isBlacklisted(page.name)) "This tag is on your blacklist." else "Nothing here matches your ratings and blacklist.") {
            item(key = "top") { Spacer(Modifier.fillMaxWidth().height(with(density) { headerHeight.toDp() })) }
        }
    }
            // Dragging the header scrolls or swipes the posts below it.
            Column(Modifier.fillMaxWidth().onSizeChanged { headerHeight = it.height }.graphicsLayer { translationY = -up() }.background(look.bg)
                .scrollable(pager, Orientation.Horizontal, reverseDirection = true, flingBehavior = PagerDefaults.flingBehavior(pager))
                .scrollable(page.lists[pager.currentPage].state, Orientation.Vertical, reverseDirection = true)) {
                Box {
                    Box(Modifier.fillMaxWidth().height(130.dp + statusBar).clipToBounds().background(look.raise)) {
                        page.banner?.let { AsyncImage(coil3.request.ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current).data(it).build(), null, Modifier.fillMaxSize().graphicsLayer { translationY = up() * .4f }, alignment = BiasAlignment(0f, -.5f), contentScale = ContentScale.Crop) }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 130.dp + statusBar).padding(horizontal = 14.dp), Arrangement.SpaceBetween) {
                        if (artist) Spacer(Modifier.size(84.dp, 46.dp)) else Text(page.kind.label, Modifier.padding(top = 18.dp), look.dim, fontWeight = FontWeight.Medium)
                        Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                            val muted = page.name in app.mutes; val on = app.isFollowed(page.name, artist)
                            Box(Modifier.size(39.dp).clip(CircleShape).background(if (muted) look.text else Color.Transparent).border(1.dp, look.line, CircleShape).clickable {
                                app.mute(page.name, !muted)
                                app.say(if (muted) "$title can appear in your feed again." else "$title won’t appear in your feed.")
                            }, Alignment.Center) { Icon(Icons.Hide, if (muted) "Unmute" else "Mute", Modifier.size(18.dp), if (muted) look.bg else look.text) }
                            Pill(if (on) "Following" else "Follow", solid = !on) { app.follow(page.name, artist, !on); if (!on && !artist) app.say("You’ll see more $title in For you.") }
                        }
                    }
                    if (artist) Avatar(page.name, 84.dp, Modifier.padding(start = 12.dp).offset(y = 130.dp + statusBar - 42.dp).border(4.dp, look.bg, CircleShape).padding(4.dp))
                }
                Column(Modifier.padding(14.dp, 8.dp)) {
                    Text(title, fontSize = 22.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold)
                    if (artist) Text("@" + page.name, color = look.dim)
                    Text(buildAnnotatedString {
                        for ((n, words) in listOf(page.total to "posts", times to "in your recent favorites")) if (n > 0) { withStyle(SpanStyle(look.text, fontWeight = FontWeight.Bold)) { append("%,d".format(n)) }; append(" $words     ") }
                    }, Modifier.padding(top = 10.dp), look.dim)
                    FlowRow(Modifier.padding(top = 6.dp), Arrangement.spacedBy(16.dp)) {
                        if (artist) {
                            val shown = links?.let { if (allLinks) it else it.take(5) } ?: emptyList()
                            for (l in shown) chip(Icons.Link, l.label) { nav.openUrl(l.url) }
                            links?.let { if (!allLinks && it.size > 5) chip(Icons.Plus, "${it.size - 5} more") { allLinks = true } }
                        } else {
                            chip(Icons.Link, app.site.title) { nav.openUrl(app.site.searchUrl(page.name)) }
                            chip(Icons.Link, "Wiki") { nav.openUrl(app.site.wikiUrl(page.name)) }
                            if (app.site.editsBlacklist) chip(Icons.Ban, if (app.isBlacklisted(page.name)) "Remove from blacklist" else "Add to blacklist", look.like) { if (app.me.id == null) app.say("Log in to Danbooru to change your blacklist.") else if (!changing) asking = true }
                        }
                    }
                }
                Tabs(page.tabs, pager) { page.lists[pager.currentPage].toTop() }
                HorizontalDivider(color = look.line)
            }
    // Once the banner has scrolled away, a bar with the name covers what is left of it, above the tabs.
    AnimatedVisibility(scrolled, enter = fadeIn(tween(160)) + slideInVertically(tween(220, easing = Ease)) { -it / 3 }, exit = fadeOut(tween(140))) {
        Box(Modifier.fillMaxWidth().height(barHeight).background(look.bg).statusBarsPadding(), Alignment.CenterStart) {
            Text(title, Modifier.padding(start = 64.dp, end = 16.dp), fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
    val shade by animateFloatAsState(if (scrolled) 0f else .6f, label = "back")
    Box(Modifier.statusBarsPadding().padding(10.dp, 3.dp).size(40.dp).clip(CircleShape).background(Color.Black.copy(alpha = shade)).clickable { nav.closePage() }, Alignment.Center) { Icon(Icons.Back, "Back", Modifier.size(22.dp), if (scrolled) look.text else Color.White) }

    if (asking) {
        val on = !app.isBlacklisted(page.name)
        Ask(if (on) "Blacklist $title?" else "Take $title off your blacklist?",
            "This changes your Danbooru account. Posts with this tag " + if (on) "will be hidden on the site and in this feed." else "can show up again on the site and in this feed.", if (on) "Blacklist" else "Remove", { asking = false }) {
            asking = false; changing = true
            scope.launch {
                try { app.setBlacklisted(page.name, on); app.say(if (on) "$title is on your Danbooru blacklist." else "$title is off your blacklist.") }
                catch (e: java.io.IOException) { app.say("Your blacklist wasn’t changed: ${e.message}.") }
                changing = false
            }
        }
    }
}

@Composable fun Ask(title: String, text: String, yes: String, onClose: () -> Unit, onYes: () -> Unit) {
    val look = LocalLook.current
    AlertDialog(onClose, { Pill(yes, solid = true, onClick = onYes) }, dismissButton = { Pill("Cancel", onClick = onClose) }, title = { Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold) }, text = { Text(text) },
        containerColor = look.raise, titleContentColor = look.text, textContentColor = look.dim)
}
