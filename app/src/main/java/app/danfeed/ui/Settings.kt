package app.danfeed.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.danfeed.BuildConfig
import app.danfeed.core.Suggestion
import app.danfeed.core.pretty
import app.danfeed.data.Danfeed
import app.danfeed.data.Site
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class Topic(val title: String) { THEME("Theme"), CONTENT("Content"), HIDDEN("Hidden tags"), ACCOUNTS("Accounts"), UPDATE("Update") }

/** The settings, or one topic of them, as a page of its own. */
@Composable fun SettingsPage(nav: Nav, page: Nav.SettingsPage) {
    val look = LocalLook.current
    // The empty pointerInput keeps taps from reaching the page underneath.
    Column(Modifier.fillMaxSize().background(look.bg).pointerInput(Unit) {}, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(horizontal = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            IconButton(Icons.Back, "Back", tint = look.text) { nav.closePage() }
            Text(page.topic?.title ?: "Settings", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        HorizontalDivider(color = look.line)
        Box(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
            when (page.topic) {
                null -> Topics(nav)
                Topic.THEME -> Themes()
                Topic.CONTENT -> Content(nav)
                Topic.HIDDEN -> Hidden(nav)
                Topic.ACCOUNTS -> Accounts(nav)
                Topic.UPDATE -> Update(nav)
            }
        }
    }
}

private val below @Composable get() = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 28.dp
@Composable private fun Scrolling(content: LazyListScope.() -> Unit) = LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(20.dp, 0.dp, 20.dp, below), content = content)
@Composable private fun Heading(text: String) = Text(text, Modifier.padding(top = 24.dp, bottom = 10.dp), LocalLook.current.dim, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)

// ---------------------------------------------------------------- the list of topics

@Composable private fun Topics(nav: Nav) {
    val app = LocalApp.current; val look = LocalLook.current; val s = app.settings
    val ratings = listOf("g" to if (app.site == Site.E621) "Safe" else "General", "s" to "Sensitive", "q" to "Questionable", "e" to "Explicit")
        .filter { (id, _) -> if (app.site == Site.E621) id != "s" && (id in s.ratings || id == "g" && "s" in s.ratings) else id in s.ratings }.joinToString(", ") { it.second }
    val rules = if (app.me.id == null) 0 else app.blacklistRules.size
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = below)) {
        item { TopicRow(nav, Topic.THEME, Icons.Palette, look.name) }
        item { TopicRow(nav, Topic.CONTENT, Icons.Picture, if (app.site.safeOnly) "Videos, pictures, recommendations" else ratings) }
        item { TopicRow(nav, Topic.HIDDEN, Icons.Hide, listOfNotNull("${app.mutes.size} muted".takeIf { app.mutes.isNotEmpty() }, "$rules on your blacklist".takeIf { rules > 0 }).joinToString(", ").ifEmpty { "Muted and blacklisted tags" }) }
        item { TopicRow(nav, Topic.ACCOUNTS, Icons.Person, app.site.title + (who(app)?.let { " · $it" } ?: "")) }
        item { TopicRow(nav, Topic.UPDATE, Icons.Download, "Version ${BuildConfig.VERSION_NAME}") }
    }
}
@Composable private fun TopicRow(nav: Nav, topic: Topic, icon: ImageVector, about: String) {
    val look = LocalLook.current
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { nav.openSettings(topic) }.padding(20.dp, 15.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(24.dp), look.text)
        Column(Modifier.weight(1f)) {
            Text(topic.title, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
            Text(about, color = look.dim, fontSize = 14.sp, lineHeight = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Forward, null, Modifier.size(18.dp), look.dim)
    }
}

// ---------------------------------------------------------------- theme

@Composable private fun Themes() {
    val context = LocalContext.current
    val all = remember { phoneLooks(context) + LOOKS }
    LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 0.dp, 20.dp, below), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for ((title, looks) in listOf("Dark" to all.filter { !it.light }, "Light" to all.filter { it.light })) {
            item(span = { GridItemSpan(maxLineSpan) }) { Heading(title) }
            items(looks, key = { it.id }) { ThemeTile(it) }
        }
    }
}
/** A theme's own colors, on something like a post. */
@Composable private fun ThemeTile(l: Look) {
    val app = LocalApp.current; val look = LocalLook.current; val on = l.id == look.id
    @Composable fun bar(width: Dp, color: Color) = Box(Modifier.size(width, 6.dp).clip(CircleShape).background(color))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(l.bg).border(if (on) 2.dp else 1.dp, if (on) look.accent else look.line, RoundedCornerShape(14.dp))
        .clickable(role = Role.RadioButton) { app.update(app.settings.copy(theme = l.id)) }.semantics { selected = on }.padding(13.dp, 12.dp), Arrangement.spacedBy(11.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(26.dp).clip(CircleShape).background(l.accent))
            Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                bar(56.dp, l.text)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { bar(22.dp, l.artist); bar(16.dp, l.character); bar(20.dp, l.series) }
            }
        }
        Text(l.name, color = l.text, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---------------------------------------------------------------- content

@Composable private fun Content(nav: Nav) {
    val app = LocalApp.current; val look = LocalLook.current; val s = app.settings
    var forgetting by remember { mutableStateOf(false) }
    val possible = "q" in s.ratings || "e" in s.ratings
    Scrolling {
        item { Heading("Ratings to show") }
        if (app.site.safeOnly) item { Text("${app.site.title} has safe posts only, so there is nothing to choose here.", color = look.dim) }
        else item {
            RatingToggles(app)
            Toggle("Prefer NSFW", s.preferNsfw && possible, if (possible) "Shows Questionable and Explicit posts more often than the rest." else "Turn on Questionable or Explicit first.", possible) { app.update(app.settings.copy(preferNsfw = it)) }
        }
        item {
            Heading("Display")
            Toggle("Play videos automatically", s.autoplay, "Muted in the feed until you turn the sound on.") { app.update(app.settings.copy(autoplay = it)) }
            Toggle("Artists’ real profile pictures", s.avatars, "Asks Pixiv, Bluesky, DeviantArt, or Unavatar (a third-party service, for X accounts) for the picture.") { app.update(app.settings.copy(avatars = it)) }
        }
        item {
            Heading("Recommendations")
            Text(if (app.site.localHearts) "Based on the ${counted(app.favoriteCount, "favorite")} you have in this app." else if (app.me.id != null) "Based on ${counted(app.favoriteCount, "favorite")} from your ${app.site.title} account, updated daily." else "Log in under Accounts so your favorites can shape the feed.", color = look.dim)
            @OptIn(ExperimentalLayoutApi::class) FlowRow(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                if (app.site.localHearts || app.me.id != null) Pill("Update now") { app.restart(); nav.resetLists(); app.say("Reading your favorites again.") }
                Pill("Forget feed history") { forgetting = true }
            }
        }
    }
    if (forgetting) Ask("Forget feed history?", "This clears what the feed learned from browsing. Your ${app.site.title} favorites aren’t affected.", "Forget", { forgetting = false }) { forgetting = false; app.forgetHistory() }
}
private fun counted(n: Int, word: String) = "%,d %s".format(n, if (n == 1) word else word + "s")

// ---------------------------------------------------------------- hidden tags

@Composable private fun Hidden(nav: Nav) {
    val app = LocalApp.current; val look = LocalLook.current
    val scope = rememberCoroutineScope(); val focus = LocalFocusManager.current
    // What gets unmuted stays listed until this is closed, in case it was a slip.
    val names = remember { app.mutes.sortedBy { pretty(it).lowercase() }.toMutableStateList() }
    var text by remember { mutableStateOf("") }; var found by remember { mutableStateOf(emptyList<Suggestion>()) }
    var removing by remember { mutableStateOf<String?>(null) }; var changing by remember { mutableStateOf(false) }
    LaunchedEffect(text) {
        val typed = text.trim()
        if (typed.isEmpty()) { found = emptyList(); return@LaunchedEffect }
        val local = app.suggest(typed, 6); found = local
        if (local.size >= 4 || typed.length < 2) return@LaunchedEffect
        delay(300)
        val live = try { app.suggestLive(typed) } catch (e: java.io.IOException) { emptyList() }
        found = (local + live.filter { l -> local.none { it.tag.name == l.tag.name } }).take(6)
    }
    Scrolling {
        item {
            Heading("Muted")
            Text("Posts with these never show up in For you, Following or Popular today. This stays in the app.", color = look.dim)
            BasicTextField(text, { text = it }, Modifier.padding(top = 14.dp, bottom = 6.dp).fillMaxWidth().semantics { contentDescription = "Mute an artist or tag" }, singleLine = true, textStyle = TextStyle(look.text, 16.sp), cursorBrush = SolidColor(look.accent),
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, false, KeyboardType.Text, ImeAction.Done),
                decorationBox = { field -> Row(Modifier.fillMaxWidth().height(46.dp).clip(CircleShape).background(look.raise).padding(horizontal = 16.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Icon(Icons.Plus, null, Modifier.size(20.dp), look.dim)
                    Box(Modifier.weight(1f), Alignment.CenterStart) { if (text.isEmpty()) Text("Mute an artist or tag", color = look.dim, fontSize = 16.sp); field() }
                } })
        }
        items(found, key = { "found:" + it.tag.name }) { s -> val muted = s.tag.name in app.mutes
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(!muted, role = Role.Button) {
                app.mute(s.tag.name, true); if (s.tag.name !in names) names.add(0, s.tag.name)
                text = ""; focus.clearFocus(); app.say("${pretty(s.tag.name)} is muted.")
            }.padding(16.dp, 11.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Text(pretty(s.tag.name), Modifier.weight(1f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (muted) "Muted" else short(s.tag.count), color = look.dim, fontSize = 14.sp)
            }
        }
        items(names, key = { "muted:$it" }) { name -> val on = name in app.mutes
            HiddenRow(pretty(name), if (on) "Unmute" else "Mute", on) { app.mute(name, !on) }
        }
        if (names.isEmpty() && text.isBlank()) item { Text("Nothing is muted yet.", Modifier.padding(top = 8.dp), look.dim) }

        if (!app.site.localHearts) {
            val rules = app.blacklistRules
            item {
                Heading("${app.site.title} blacklist")
                Text(when {
                    app.me.id == null -> "Log in under Accounts to use your blacklist here."
                    app.site.editsBlacklist -> "This is part of your Danbooru account, so it hides posts on the site, too. To add a tag, open its page and tap “Add to blacklist”."
                    else -> "This is part of your ${app.site.title} account. You can change it on the site, and the feed follows it."
                } + if (app.me.id != null && rules.isEmpty()) " It’s empty." else "", color = look.dim)
                if (app.me.id != null && !app.site.editsBlacklist) Pill("Edit on ${app.site.title}", Modifier.padding(top = 12.dp)) { nav.openUrl(app.site.accountUrl) }
                Spacer(Modifier.height(6.dp))
            }
            if (app.me.id != null) items(rules, key = { "rule:$it" }) { rule ->
                val shown = if (' ' in rule || ':' in rule) rule else pretty(rule)
                if (app.site.editsBlacklist) HiddenRow(shown, "Remove", true) { if (!changing) removing = rule } else Text(shown, Modifier.padding(vertical = 8.dp), fontSize = 16.sp)
            }
        }
    }
    removing?.let { rule ->
        Ask("Take it off your blacklist?", "This changes your Danbooru account. Posts matching “$rule” can show up again on the site and in this feed.", "Remove", { removing = null }) {
            removing = null; changing = true
            scope.launch {
                try { app.setBlacklisted(rule, false); app.say("It’s off your blacklist.") } catch (e: java.io.IOException) { app.say("Your blacklist wasn’t changed: ${e.message}.") }
                changing = false
            }
        }
    }
}
@Composable private fun HiddenRow(text: String, action: String, on: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).alpha(if (on) 1f else .5f), fontSize = 16.sp)
        Pill(action, solid = !on, onClick = onClick)
    }

// ---------------------------------------------------------------- accounts

@Composable private fun Accounts(nav: Nav) {
    val app = LocalApp.current; val look = LocalLook.current
    LaunchedEffect(app.generation) { try { app.start() } catch (_: java.io.IOException) {} } // shows who it is right after logging in
    val added = remember { app.addedSites() }; val others = Site.entries - added.toSet()
    val loggedIn = remember(nav.accounts, app.me.id) { added.associateWith(app::isLoggedIn) }
    var leaving by remember { mutableStateOf<Site?>(null) }
    Scrolling {
        item { Heading("Your sites") }
        items(added, key = { it.id }) { site -> val here = site == app.site
            Column(Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(look.raise).border(if (here) 2.dp else 1.dp, if (here) look.accent else look.line, RoundedCornerShape(18.dp)).padding(16.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    SiteMark(site, 42.dp)
                    Column(Modifier.weight(1f)) {
                        Text(site.title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text((if (here) who(app) else remember(nav.accounts) { app.whoOn(site) }) ?: "", color = look.dim, fontSize = 14.sp, lineHeight = 18.sp)
                    }
                    if (here) Text("In use", color = look.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                if (site.localHearts) Text("No account needed. Your favorites here are saved in this app only, so uninstalling it deletes them.", Modifier.padding(top = 12.dp), look.dim, fontSize = 14.sp, lineHeight = 19.sp)
                val needed = !site.localHearts && (loggedIn[site] != true || here && app.loginRefused)
                if (!here || !site.localHearts) @OptIn(ExperimentalLayoutApi::class) FlowRow(Modifier.padding(top = 14.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                    if (needed) Pill("Log in", solid = true) { if (!here) nav.onAdd(site) else if (site.needsLogin) nav.onLogin() else nav.logIn() }
                    if (!here && !(needed && site.needsLogin)) Pill("Switch to this") { nav.onSwitch(site) }
                    if (loggedIn[site] == true) Pill("Log out") { leaving = site }
                }
            }
        }
        if (others.isNotEmpty()) {
            item { Heading("Add a site") }
            items(others, key = { it.id }) { site -> SiteRow(site, about(site), end = { Icon(Icons.Plus, "Add", Modifier.size(20.dp), look.dim) }) { nav.onAdd(site) } }
        }
    }
    leaving?.let { site ->
        val waiting = if (site == app.site) app.waitingLikes else 0
        Ask("Log out of ${site.title}?", "${BuildConfig.NAME} forgets this account on this phone. What you follow and mute stays in the app, and your favorites stay on ${site.title}." +
            if (waiting > 0) " ${counted(waiting, "heart")} still being saved to your account will be lost." else "", "Log out", { leaving = null }) { leaving = null; nav.onLogOut(site) }
    }
}

// ---------------------------------------------------------------- update

@Composable private fun Update(nav: Nav) {
    val look = LocalLook.current
    Scrolling {
        item {
            Heading("This version")
            Text("${BuildConfig.NAME} ${BuildConfig.VERSION_NAME}", fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
            Text("Build ${BuildConfig.VERSION_CODE}", Modifier.padding(top = 2.dp), look.dim)
            Pill("Check for updates", Modifier.padding(top = 18.dp), solid = true) { nav.onCheckUpdates() }
            Text("${BuildConfig.NAME} also looks for a new version by itself when you open it, about twice a day. It always asks before installing.", Modifier.padding(top = 18.dp), look.dim)
        }
    }
}

@Composable fun Toggle(text: String, on: Boolean, hint: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val look = LocalLook.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled, role = Role.Switch) { onChange(!on) }.alpha(if (enabled) 1f else .5f).padding(vertical = 5.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(text, fontSize = 16.sp); if (hint != null) Text(hint, color = look.dim, fontSize = 13.sp, lineHeight = 17.sp) }
        Switch(on, null, enabled = enabled, colors = SwitchDefaults.colors(checkedTrackColor = look.accent, uncheckedTrackColor = look.lit, uncheckedBorderColor = look.lit, uncheckedThumbColor = look.dim))
    }
}
