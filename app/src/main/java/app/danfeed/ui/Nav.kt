package app.danfeed.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import app.danfeed.BrowserActivity
import app.danfeed.Links
import app.danfeed.core.Item
import app.danfeed.core.Post
import app.danfeed.data.ApiError
import app.danfeed.data.Danfeed
import app.danfeed.data.Site
import kotlinx.coroutines.launch

enum class Section { HOME, SEARCH, FAVORITES }
enum class TagKind(val label: String) { ARTIST("Artist"), CHARACTER("Character"), SERIES("Series"), SPECIES("Species"), GENERAL("Tag") }

/** Where the reader is. It outlives the screens, so coming back finds everything in place. */
class Nav(val app: Danfeed, val updates: app.danfeed.Updates, private val activity: () -> Activity?) {
    var section by mutableStateOf(Section.HOME)
    var drawer by mutableStateOf(false)
    var homeTab by mutableStateOf(0)
    var focusSearch by mutableStateOf(0)       // goes up to put the cursor in the search box
    var pickingFollows by mutableStateOf(false) // the suggestions stay up while choosing
    var followedShown: List<String>? = null
    fun refreshHome(list: PostList) = list.refresh { if (list === forYou) app.freshen() }
    fun scrollHomeUp(collapse: Collapse) { collapse.show(); (if (homeTab == 0) forYou else following).toTop() }

    // ---- pages that slide in over the rest, stacked: one post, or everything with some tag
    sealed class Page { val slide = Animatable(1f) } // 0 = in place, 1 = off to the right
    class PostPage(val entry: Entry) : Page() { val scroll = LazyListState() }
    inner class TagPage(val name: String, val kind: TagKind) : Page() {
        var order by mutableStateOf(0)
        var banner by mutableStateOf<String?>(null)
        var total by mutableStateOf(0)
        private val onFound = { found: List<Post> -> if (banner == null) banner = found.maxByOrNull { it.ratio }?.poster }
        private val feed = if (app.isPersonal) app.TagFeed(name, kind == TagKind.ARTIST) else null
        val tabs = listOfNotNull("For you".takeIf { feed != null }, "Latest", "Top")
        val lists = listOfNotNull(feed?.let { f -> PostList(app) { first -> app.start(); f.next(first).also { found -> onFound(found.map { it.post }) } } }) + listOf("", " order:score").map { extra -> pages(name + extra, onFound) }
    }
    /** The settings, or one [topic] of them. */
    inner class SettingsPage(val topic: Topic?) : Page() {
        private fun now() = app.settings.let { Triple(it.ratings, it.preferNsfw, it.avatars) }
        private val before = now()
        val changedPosts get() = now() != before
    }
    class BookmarksPage : Page()
    val pages = mutableStateListOf<Page>()
    fun openBookmarks() {
        if (pages.lastOrNull() is BookmarksPage) return
        if (app.marksChanged) { app.marksChanged = false; bookmarks.reset() }
        open(BookmarksPage())
    }
    fun openSettings(topic: Topic? = null) {
        if ((pages.lastOrNull() as? SettingsPage)?.let { it.topic == topic } == true) return
        app.warmTags()
        open(SettingsPage(topic))
    }
    /** The same, but there from the start. */
    suspend fun showSettings(vararg topics: Topic?) { for (t in topics) pages += SettingsPage(t).also { it.slide.snapTo(0f) } }
    fun openTag(name: String, kind: TagKind) {
        if ((pages.lastOrNull() as? TagPage)?.name == name) return
        open(TagPage(name, kind))
    }
    fun openPost(entry: Entry) {
        if ((pages.lastOrNull() as? PostPage)?.entry === entry) return
        app.markSeen(entry.post)
        open(PostPage(entry))
    }
    private fun open(page: Page) {
        pages += page
        app.scope.launch { page.slide.animateTo(0f, tween(320, easing = Ease)) }
    }
    fun closePage() {
        val page = pages.lastOrNull() ?: return
        app.scope.launch { page.slide.animateTo(1f, tween(230)); if (pages.remove(page) && page is SettingsPage && page.changedPosts) resetLists() }
    }

    // ---- the picture viewer
    class Viewer(val entry: Entry, val from: Rect?) { val open = Animatable(0f); var closing by mutableStateOf(false) }
    var viewer by mutableStateOf<Viewer?>(null)
    val playback = Playback(app.scope)
    var viewerMuted by mutableStateOf(false) // full screen videos have sound unless it is turned off there; kept until the app closes
    var sound by mutableStateOf(false) // for videos playing in the feed; off again whenever the app starts

    // ---- lists of posts
    val forYou = PostList(app) { first -> app.start(); app.nextForYou().also { if (first && it.isEmpty()) app.lastError?.let { e -> throw e } } }
    val following = PostList(app) { first -> app.start(); if (app.followed.isEmpty()) emptyList() else app.nextFollowing(first) }
    val favorites = listOf<() -> String>({ "ordfav:${app.me.name}" }, { "fav:${app.me.name} order:score" }).map { pages(it, favorites = true) }
    var favoritesOrder by mutableStateOf(0)
    private var marksLeft = emptyList<Int>() // the ones the list below hasn't reached yet
    val bookmarks = PostList(app) { first ->
        app.start() // for the blacklist
        if (first) marksLeft = app.marks.toList()
        var out = emptyList<Item>()
        while (out.isEmpty() && marksLeft.isNotEmpty()) {
            out = app.marked(marksLeft.take(20)).filter(app::allowedOnPage).map(app::pageItem)
            marksLeft = marksLeft.drop(20)
        }
        out
    }

    val popular = pages({ app.site.popularToday }, allowed = app::allowedInFeed)
    var terms by mutableStateOf(emptyList<String>())
    var searchText by mutableStateOf("")
    var searchOrder by mutableStateOf(0)
    private var searchFeed = app.TagFeed("", false)
    var personalResults by mutableStateOf(false); private set // whether they start with "For you", as on a tag's page
    val resultTabs get() = listOfNotNull("For you".takeIf { personalResults }, "Latest", "Top")
    val shownResults get() = if (personalResults) results else results.drop(1)
    private val results = listOf(PostList(app) { first -> app.start(); checkLimit(terms.joinToString(" ")); searchFeed.next(first) }) + listOf<() -> String>({ terms.joinToString(" ") }, { (terms + listOfNotNull("order:score".takeIf { terms.none { t -> t.startsWith("order:") } })).joinToString(" ") }).map { pages(it) }
    fun search(next: List<String>) {
        val new = terms.isEmpty()
        terms = next.distinct()
        searchFeed = app.TagFeed(terms.joinToString(" "), false)
        // A search starts on Latest (a tag's own page on "For you"), and stays on the chosen tab while it is being refined.
        if (new || personalResults != app.isPersonal) { personalResults = app.isPersonal; searchOrder = resultTabs.indexOf("Latest") }
        searchText = ""
        results.forEach { it.reset() }
        if (terms.isNotEmpty()) app.rememberSearch(terms.joinToString(" "))
    }

    private fun pages(tags: String, onFound: (List<Post>) -> Unit) = pages({ tags }, onFound = onFound)
    private fun pages(tags: () -> String, favorites: Boolean = false, allowed: (Post) -> Boolean = app::allowedOnPage, onFound: (List<Post>) -> Unit = {}): PostList {
        var next = 1
        return PostList(app) { first ->
            app.start()
            if (first) next = 1
            val out = ArrayList<Item>()
            while (out.isEmpty()) { // a page can be all filtered out; look further, but not forever
                val wanted = tags()
                checkLimit(wanted)
                val found = if (favorites) app.favoritesPage(wanted, 20, next) else app.search(wanted, 20, next, rush = true) // what was just opened goes before everything else
                if (found.isEmpty()) break
                next++
                out += found.filter(allowed).map(app::pageItem)
                if (next > 8 && out.isEmpty()) break
            }
            if (favorites) out.forEach { app.knownFavorite(it.post) }
            if (out.isNotEmpty()) onFound(out.map { it.post })
            out
        }
    }
    private fun checkLimit(wanted: String) {
        // Sorting counts as a tag, so on a free account "Top" leaves room for one other.
        val limit = app.me.tagLimit; val count = wanted.split(' ').count { it.isNotEmpty() }
        if (count > limit) throw ApiError("your ${app.site.title} account can search $limit tags at once" + if (wanted.endsWith(" order:score")) ", and sorting by Top uses one of them. Try Latest, or remove a tag." else ". Remove a tag to search.", 422, null)
    }
    fun resetLists() {
        app.forgetTrends()
        (listOf(forYou, following, popular, bookmarks) + favorites + results + pages.filterIsInstance<TagPage>().flatMap { it.lists }).forEach { it.reset() }
    }

    fun openUrl(url: String, login: Boolean = false) {
        val from = activity() ?: return
        val uri = Uri.parse(url)
        if (Links.isBooru(uri)) from.startActivity(Intent(from, BrowserActivity::class.java).setData(uri).putExtra("login", login)) else Links.openOutside(from, uri)
    }
    var onSwitch: (Site) -> Unit = {}
    /** Sets up a site that is new here, or that nobody is logged in to. */
    var onAdd: (Site) -> Unit = {}
    var onLogOut: (Site) -> Unit = {}
    var accounts by mutableStateOf(0) // goes up when something about another site's account changed
    /** Shows the setup's login step, for a site that needs more than its web page. */
    var onLogin: () -> Unit = {}
    /** The page closes by itself once that worked. */
    fun logIn() { app.site.loginUrl?.let { openUrl(it, login = true) } }
    fun signUp() { app.site.signUpUrl?.let { if (app.site.signUpOutside) openOutside(it) else openUrl(it, login = true) } }
    /** In the phone's own browser. */
    fun openOutside(url: String) { activity()?.let { Links.openOutside(it, Uri.parse(url)) } }
}
