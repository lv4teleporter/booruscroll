package app.danfeed.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.danfeed.BuildConfig
import app.danfeed.DanfeedApp
import app.danfeed.core.pretty
import app.danfeed.data.Danfeed
import app.danfeed.data.Site
import java.io.IOException
import kotlinx.coroutines.launch

/** Setting up a feed: at the very first start, or for a site that is new here. It outlives the screens, like [Nav]. */
class Setup(private val app: DanfeedApp, start: DanfeedApp.Session? = null) {
    enum class Step { SITE, LOGIN, RATINGS, PICKS }
    var session by mutableStateOf(start); private set
    val switching = start != null
    private val steps = mutableStateOf(listOf(if (switching) Step.LOGIN else Step.SITE))
    val step get() = steps.value.last()
    val canGoBack get() = steps.value.size > 1 || switching
    var chosen by mutableStateOf<Site?>(null)
    val site get() = chosen ?: Site.DANBOORU

    fun back() { if (steps.value.size > 1) steps.value = steps.value.dropLast(1) else if (switching) { session?.feed?.close(); app.setup = null } }
    private fun go(next: Step) { if (next != step) steps.value += next }
    fun confirmSite(other: Site = site) {
        chosen = other
        if (session?.feed?.site != other) { session?.feed?.close(); session = app.open(other) }
        if (step == Step.SITE) go(if (other.localHearts) Step.RATINGS else Step.LOGIN)
    }
    fun loggedIn() { if (step == Step.LOGIN) go(Step.RATINGS) }
    /** Reads the account's favorites. Someone without any picks a few things instead. */
    suspend fun load() {
        val feed = session!!.feed
        feed.start()
        if (feed.favoriteCount < 10 && feed.followed.isEmpty() && (feed.site.ownTags || app.session?.feed?.followed.isNullOrEmpty())) go(Step.PICKS) else finish()
    }
    fun finish() { session?.let { it.feed.introduced(); app.use(it) } }
}

@Composable fun Welcome(setup: Setup) {
    val look = LocalLook.current
    BackHandler(setup.canGoBack) { setup.back() }
    Box(Modifier.fillMaxSize().background(look.bg).statusBarsPadding().navigationBarsPadding().imePadding(), Alignment.TopCenter) {
        AnimatedContent(setup.step, Modifier.widthIn(max = 560.dp), transitionSpec = {
            val way = if (targetState > initialState) 1 else -1
            fadeIn(tween(220)) + slideInHorizontally(tween(320, easing = Ease)) { it / 6 * way } togetherWith fadeOut(tween(100))
        }, label = "step") { step ->
            when (step) {
                Setup.Step.SITE -> ChooseSite(setup)
                Setup.Step.LOGIN -> LogIn(setup)
                Setup.Step.RATINGS -> ChooseRatings(setup)
                Setup.Step.PICKS -> Picks(setup)
            }
        }
    }
}

/** One step: what it is about, its choices, and what to do next at the bottom. */
@Composable private fun Page(setup: Setup, title: String, text: String, next: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val look = LocalLook.current
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.padding(6.dp).size(44.dp)) { if (setup.canGoBack) IconButton(Icons.Back, "Back", tint = look.text) { setup.back() } }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(24.dp, 8.dp, 24.dp, 20.dp)) {
            Text(title, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold)
            Text(text, Modifier.padding(top = 10.dp, bottom = 24.dp), look.dim, fontSize = 16.sp, lineHeight = 23.sp)
            content()
        }
        Column(Modifier.fillMaxWidth().padding(24.dp, 10.dp, 24.dp, 18.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally, next)
    }
}
@Composable private fun Big(text: String, solid: Boolean = true, onClick: () -> Unit) = Pill(text, Modifier.fillMaxWidth(), solid, onClick)

@Composable private fun ChooseSite(setup: Setup) {
    val look = LocalLook.current
    Page(setup, "Welcome to ${BuildConfig.NAME}", "A feed of art that learns from your favorites. It can use any of these sites.", { Big("Continue with ${setup.site.title}") { setup.confirmSite() } }) {
        for (site in Site.entries) {
            val on = site == setup.site
            Column(Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(look.raise).border(if (on) 2.dp else 1.dp, if (on) look.accent else look.line, RoundedCornerShape(18.dp))
                .clickable(role = Role.RadioButton) { setup.chosen = site }.semantics { selected = on }.padding(18.dp, 16.dp)) {
                Text(site.title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                val about = when (site) {
                    Site.GELBOORU -> "Account required. Slightly lower quality control and moderation, but more images."
                    Site.SAFEBOORU -> "Safe posts only, and no account needed. Your favorites are saved in the app."
                    Site.E621 -> "Furry art focused booru site. Account recommended."
                    Site.DANBOORU -> "General high-quality anime image website. Stronger image moderation and quality control. Best used with a gold or higher account."
                }
                Text(about, Modifier.padding(top = 8.dp), look.dim, fontSize = 15.sp, lineHeight = 21.sp)
            }
        }
        Text("You can add the others later, from the menu at the top left.", Modifier.padding(top = 16.dp), look.dim, fontSize = 14.sp)
    }
}

@Composable private fun LogIn(setup: Setup) {
    val session = setup.session ?: return; val feed = session.feed; val site = feed.site; val look = LocalLook.current
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf(feed.hasAccount && feed.me.id != null) }; var checking by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }; var visits by remember { mutableStateOf(0) }
    val owner = LocalLifecycleOwner.current
    // Coming back from the login page.
    LaunchedEffect(feed) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
        if (!found && visits > 0 && feed.hasAccount && feed.me.id != null) found = true // the login screen already saw to it
        if (!found) { checking = true; found = feed.lookForLogin(); checking = false }
        if (found && visits > 0) setup.loggedIn()
    } }
    fun open(page: () -> Unit) { visits++; page() }
    when {
        found -> Page(setup, "You’re logged in", "${site.title} knows who you are. Your favorites there will shape the feed.", { Big("Continue") { setup.loggedIn() } }) {}
        else -> Page(setup, "Log in to ${site.title}", (if (site.needsLogin) "Gelbooru only answers apps for people with an account. If you make one, that opens in your browser; come back here to log in with it." else "Your favorites will shape the feed, and hearts you tap are saved to your account.") +
            "\n\nYour password goes straight to ${site.title}. ${BuildConfig.NAME} doesn’t save it.", {
                Big("Log in") { open(session.nav::logIn) }
                if (site.signUpUrl != null) Big("Create a free account", solid = false) { if (site.signUpOutside) session.nav.signUp() else open(session.nav::signUp) }
                if (site.needsLogin) Text("Use an API key instead", Modifier.clip(CircleShape).clickable(role = Role.Button) { typing = true }.padding(16.dp, 10.dp), look.accent)
                else Text("Continue without an account", Modifier.clip(CircleShape).clickable(role = Role.Button) { setup.loggedIn() }.padding(16.dp, 10.dp), look.accent)
            }) {
            if (checking && visits > 0) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(20.dp), look.accent, 2.dp); Text("Checking your login…", color = look.dim) }
            else if (visits > 0) Text(if (site.needsLogin) "You’re not logged in yet. If it works in your browser but not here, use an API key instead." else "You’re not logged in yet.", color = look.dim)
        }
    }
    if (typing) {
        var text by remember { mutableStateOf("") }; var problem by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }
        AlertDialog({ typing = false }, {
            Pill(if (busy) "Checking…" else "Use it", solid = true) {
                if (!busy) { busy = true; problem = null; scope.launch {
                    try { if (feed.useKey(text)) { typing = false; found = true; setup.loggedIn() } else problem = "Gelbooru didn’t accept that. Copy the whole line, with both the key and the user number." }
                    catch (e: IOException) { problem = "Couldn’t check it: ${e.message}." }
                    busy = false
                } }
            }
        }, dismissButton = { Pill("Cancel") { typing = false } }, title = { Text("API key", fontSize = 20.sp, fontWeight = FontWeight.Bold) }, text = {
            Column {
                Text("Log in to Gelbooru in your browser, open its account options, and copy everything under “API Access Credentials”.")
                Text("Open the account options", Modifier.padding(top = 6.dp).clip(CircleShape).clickable(role = Role.Button) { session.nav.openOutside(site.keyUrl) }.padding(vertical = 8.dp), look.accent)
                BasicTextField(text, { text = it }, Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(look.bg).padding(14.dp, 12.dp).semantics { contentDescription = "API key" },
                    textStyle = TextStyle(look.text, 15.sp), cursorBrush = SolidColor(look.accent), maxLines = 4,
                    decorationBox = { field -> if (text.isEmpty()) Text("&api_key=…&user_id=…", color = look.dim, fontSize = 15.sp); field() })
                problem?.let { Text(it, Modifier.padding(top = 10.dp), look.like) }
            }
        }, containerColor = look.raise, titleContentColor = look.text, textContentColor = look.dim)
    }
}

@Composable private fun ChooseRatings(setup: Setup) {
    val feed = setup.session?.feed ?: return; val look = LocalLook.current; val s = feed.settings
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }; var problem by remember { mutableStateOf<String?>(null) }
    val reading = if (feed.hasAccount) "Reading your favorites" else "Getting your feed ready"
    if (setup.switching || feed.site.safeOnly) { // chosen long ago, or nothing to choose, so only the reading is left
        LaunchedEffect(problem) { if (problem == null) try { setup.load() } catch (e: IOException) { problem = e.message ?: "no connection" } }
        return Page(setup, reading, "This takes a few seconds.", { if (problem != null) Big("Try again") { problem = null } }) {
            if (problem == null) CircularProgressIndicator(Modifier.size(28.dp), look.accent, 3.dp) else Text("That didn’t work: $problem.", color = look.like)
        }
    }
    Page(setup, "What do you want to see?", "Questionable and Explicit are for adults only. Turn them on only if you’re 18 or older.", {
        problem?.let { Text("That didn’t work: $it.", color = look.like, textAlign = TextAlign.Center) }
        Big(if (busy) "$reading…" else "Continue") {
            if (!busy) { busy = true; problem = null; scope.launch { try { setup.load() } catch (e: IOException) { problem = e.message }; busy = false } }
        }
    }) {
        RatingToggles(feed, hints = true)
    }
}

/** The ratings this site has. e621's single safe one stands for both General and Sensitive. */
@Composable fun RatingToggles(feed: Danfeed, hints: Boolean = false) {
    val s = feed.settings
    val safe = if (feed.site == Site.E621) listOf(Triple("gs", "Safe", "Nothing sexual")) else listOf(Triple("g", "General", "Safe for everyone"), Triple("s", "Sensitive", "Swimsuits and the like"))
    for ((ids, name, hint) in safe + listOf(Triple("q", "Questionable", "Suggestive, some nudity"), Triple("e", "Explicit", "Sexual content"))) {
        val these = ids.map { it.toString() }.toSet()
        Box(Modifier.padding(vertical = if (hints) 4.dp else 0.dp)) {
            Toggle(name, these.any { it in s.ratings }, hint.takeIf { hints }) { on ->
                val next = if (on) s.ratings + these else s.ratings - these
                if (next.isNotEmpty()) feed.update(feed.settings.copy(ratings = listOf("g", "s", "q", "e").filter { it in next }.toSet())) else feed.say("At least one rating has to stay on.")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun Picks(setup: Setup) {
    val feed = setup.session?.feed ?: return; val look = LocalLook.current
    var picks by remember { mutableStateOf(emptyList<Pair<String, List<String>>>()) }
    LaunchedEffect(feed) { picks = feed.picks() }
    val n = feed.followTags.size
    Page(setup, "Pick a few things you like", "There aren’t many favorites to go by yet, so this gives the feed a start. It learns more from every heart you tap.", { Big(if (n == 0) "Skip" else "Start with $n", solid = n > 0) { setup.finish() } }) {
        for ((title, names) in picks) if (names.isNotEmpty()) {
            Text(title, Modifier.padding(top = 6.dp, bottom = 10.dp), fontWeight = FontWeight.SemiBold)
            FlowRow(Modifier.padding(bottom = 16.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                for (t in names) { val on = t in feed.followTags
                    Text(pretty(t), Modifier.clip(CircleShape).background(if (on) look.text else look.raise).clickable(role = Role.Checkbox) { feed.follow(t, false, !on) }.semantics { selected = on }.padding(14.dp, 9.dp), if (on) look.bg else look.text, fontSize = 15.sp)
                }
            }
        }
    }
}
