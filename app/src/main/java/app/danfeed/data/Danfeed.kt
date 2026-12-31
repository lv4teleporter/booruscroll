package app.danfeed.data

import android.content.Context
import android.util.Log
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.AndroidUiDispatcher
import app.danfeed.Store
import app.danfeed.core.pretty
import app.danfeed.core.*
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

data class Settings(
    val ratings: Set<String> = setOf("g", "s"), val preferNsfw: Boolean = false, val autoplay: Boolean = true,
    val avatars: Boolean = true, val theme: String = "gray",
    val bars: Boolean = false, // bars of frosted glass instead of the floating dock
    val reasons: Boolean = true, // "Because you like …" above posts
)

private const val BACKUP = "booruscrollBackup" // marks a backup file as one

/** Who is logged in, and what that allows. tagLimit is how many tags one search may have. */
data class Me(val id: Int? = null, val name: String = "", val tagLimit: Int = 2, val blacklistText: String = "") {
    val blacklist by lazy { parseBlacklist(blacklistText) }
}

/**
 * The app's memory and recommendations. Everything about the feed runs one step at a time on [engine],
 * away from the screen; the screen reads the state below.
 */
class Danfeed(private val context: Context, val site: Site, private val shared: Saved) {
    /** With the display's clock, because page animations run here, too. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + AndroidUiDispatcher.Main[MonotonicFrameClock]!!)
    @OptIn(ExperimentalCoroutinesApi::class) val engine = Dispatchers.Default.limitedParallelism(1)
    /** This site's own memory. The settings are [shared]. */
    val saved = if (site == Site.DANBOORU) shared else Saved(context, site.database)
    /** Also used beside other sites: only Danbooru knows where artists post. */
    val danbooru = Api(scope)
    private val booru: Booru = when (site) { Site.DANBOORU -> danbooru; Site.E621 -> E621(scope); else -> Gelbooru(site, scope, saved, danbooru) { tagMap.await() } }
    private val ratings get() = site.ratings(settings.ratings)
    val avatars = Avatars(this)

    var settings by mutableStateOf(readSettings()); private set
    var follows by mutableStateOf(saved.names("follows")); private set       // artists
    var followTags by mutableStateOf(saved.names("followTags")); private set // characters and series
    var mutes by mutableStateOf(saved.names("mutes")); private set           // any of them
    var me by mutableStateOf(Me()); private set
    var status by mutableStateOf("Finding posts…"); private set
    var favoriteCount by mutableStateOf(0); private set // how many favorites the taste profile is based on
    private var totalOnSite by mutableStateOf(saved.raw("favTotal")?.toIntOrNull())
    /** How many favorites there are in all, also the ones the taste profile leaves out; null while that isn't known. */
    val favoriteTotal get() = if (site.localHearts) favoriteCount else totalOnSite
    private fun countFavorites(n: Int?) { totalOnSite = n; if (n == null) saved.delete("favTotal") else saved.put("favTotal", "$n") }
    var message by mutableStateOf<Message?>(null)
    class Message(val text: String)
    fun say(text: String) { scope.launch { message = Message(text) } }

    /** Preview builds only: whose public favorites to use. Likes and account changes are then simulated. */
    var previewUser: Int? by danbooru::previewUser

    private fun readSettings(): Settings {
        val o = shared.obj("settings") ?: return Settings()
        return Settings(o.optJSONArray("ratings")?.strings()?.toSet()?.takeIf { it.isNotEmpty() } ?: setOf("g", "s"), o.optBoolean("preferNsfw"),
            o.optBoolean("autoplay", true), o.optBoolean("avatars", true), o.optString("theme", "gray"), o.optBoolean("bars"), o.optBoolean("reasons", true))
    }
    fun update(new: Settings) {
        settings = new
        shared.put("settings", JSONObject().put("ratings", JSONArray(new.ratings.toList())).put("preferNsfw", new.preferNsfw)
            .put("autoplay", new.autoplay).put("avatars", new.avatars).put("theme", new.theme).put("bars", new.bars).put("reasons", new.reasons).toString())
    }

    // ------------------------------------------------------------ taste

    @Volatile private var docs = emptyList<Doc>()             // the account's favorites, newest first
    @Volatile private var tagCounts = emptyMap<String, Int>()
    @Volatile private var likes = saved.list("likes").signals() // from this app, newest first: likes and long looks
    @Volatile private var dislikes = saved.list("dislikes").signals()
    @Volatile private var taste = Taste()
    /** Posts that were scrolled past, and the day that happened. They stay out of For you for a month. */
    private val seen = SeenPosts().apply {
        val today = System.currentTimeMillis() / DAY
        saved.list("seen").let { a -> for (i in 0 until a.length()) add(a.optInt(i), today) } // versions before 1.0.1 kept no days
        read("seenDays")
    }
    /** Posts that were put in For you, reached or not. They sit out a few days, so every visit and refresh brings different ones. */
    private val offered = SeenPosts(keepDays = 3, most = 5000).apply { read("offered") }
    private fun SeenPosts.read(key: String) = saved.list(key).let { a -> for (i in 0 until a.length()) a.optJSONArray(i)?.let { add(it.getInt(0), it.getLong(1)) } }
    private fun SeenPosts.save(key: String) { val now = all(); saved.putLater(key) { JSONArray(now.map { (id, day) -> JSONArray().put(id).put(day) }).toString() } }
    private var saving: Job? = null; private var learning: Job? = null

    fun markSeen(post: Post) {
        val today = System.currentTimeMillis() / DAY
        // The whole group of versions counts, because an alternate edit feels like the same post again.
        if (!(seen.add(post.id, today) or seen.add(post.family, today))) return
        saving?.cancel()
        saving = scope.launch { delay(1500); saveSeen() }
    }
    fun saveSeen() {
        seen.save("seenDays")
        saved.delete("seen")
    }

    private fun rebuildTaste() {
        taste = buildTaste(signals(docs, markDocs, likes), dislikes, markCounts + tagCounts)
    }
    /** Learns from a like or dislike a moment later, so the tap itself stays instant. */
    private fun signalsChanged() {
        learning?.cancel()
        learning = scope.launch {
            delay(900)
            val l = likes; val d = dislikes
            saved.putLater("likes") { l.toJson() }
            saved.putLater("dislikes") { d.toJson() }
            withContext(engine) { rebuildTaste() }
        }
    }
    private fun addLike(doc: Doc, w: Double) { likes = (listOf(Signal(doc, w)) + likes.filter { it.doc.id != doc.id }).take(500); signalsChanged() }
    private fun removeLike(id: Int) { likes = likes.filter { it.doc.id != id }; docs = docs.filter { it.id != id }; signalsChanged() }
    fun lingered(post: Post) { if (!isLiked(post)) addLike(post.doc, 0.15) }
    fun dislike(post: Post, on: Boolean) {
        dislikes = ((if (on) listOf(Signal(post.doc, 1.0)) else emptyList()) + dislikes.filter { it.doc.id != post.id }).take(500)
        signalsChanged()
    }
    fun forgetHistory() {
        likes = emptyList(); dislikes = emptyList(); seen.clear(); offered.clear(); offered.save("offered")
        saveSeen(); signalsChanged()
        say("Feed history cleared.")
    }

    /** What the reader favorites most, with counts. */
    fun topFavorites(n: Int, of: (Doc) -> List<String>): List<Pair<String, Int>> {
        val counts = LinkedHashMap<String, Int>()
        for (d in docs) for (t in of(d)) counts[t] = (counts[t] ?: 0) + 1
        return counts.entries.filter { (t, c) -> c > 1 && t != "banned_artist" && t != "original" && t !in mutes }.sortedByDescending { it.value }.take(n).map { it.key to it.value }
    }
    fun timesFavorited(tag: String) = docs.count { tag in it.a || tag in it.ch || tag in it.co || tag in it.g }

    // ------------------------------------------------------------ start and account

    private var starting: Deferred<Unit>? = null
    /** Loads the account and its taste once; a failed start is tried again on the next call. */
    suspend fun start() {
        val job = starting ?: scope.async(Dispatchers.Default) { load() }.also { starting = it }
        try { job.await() } catch (e: Exception) { if (starting === job) starting = null; throw e }
    }
    /** Begins looking for posts as the app launches, while its first screen is still being drawn. */
    fun getAhead() {
        if (starting != null) return
        val job = scope.async(Dispatchers.Default) { load() }.also { starting = it }
        scope.launch(engine) { try { job.await(); if (dealt == 0) topUp() } catch (_: java.io.IOException) {} } // the feed reports the problem
    }
    /**
     * Starts from what is known about the account and its taste, so posts can be looked up right away.
     * Anything out of date is refreshed behind the scenes.
     */
    private suspend fun load() {
        status = "Finding posts…"
        readMarks()
        val known = savedMe()
        me = known ?: fetchMe().also(::saveMe)
        val id = me.id
        val cached = if (id == null) null else withContext(Dispatchers.IO) { saved.obj("profile") }?.takeIf { it.optInt("user") == id }
        if (cached != null) withContext(engine) {
            useProfile(cached.getJSONArray("docs").objects().mapNotNull(::toDoc), cached.getJSONObject("tagCounts").let { o -> o.keys().asSequence().associateWith { o.optInt(it) } })
        } else if (id != null) { // new here: the latest favorites are enough to begin with
            status = "Reading your favorites…"
            val (docs, counts) = readProfile(id, 200)
            withContext(engine) { useProfile(docs, counts) }
            saveProfile(id, docs, counts, at = 0) // out of date at once, so the rest is read soon
        } else if (site.localHearts) {
            val docs = withContext(Dispatchers.IO) { hearts.take(600).mapNotNull { heart(it)?.doc } }
            val counts = countTags(docs, 600, quiet = false)
            withContext(engine) { useProfile(docs, counts) }
            favoriteCount = hearts.size
        } else withContext(engine) { useProfile(emptyList(), emptyMap()) }
        val current = generation
        scope.launch {
            try {
                if (known != null) { delay(700); if (!confirmAccount(current)) return@launch } // after the first searches
                while (dealt == 0 && lastError == null) delay(200) // the first posts go first
                if (id != null && System.currentTimeMillis() - (cached?.optLong("at") ?: 0) > DAY) {
                    val (docs, counts) = readProfile(id, 600, quiet = true)
                    if (generation != current) return@launch
                    withContext(engine) { useProfile(docs, counts) }
                    saveProfile(id, docs, counts, System.currentTimeMillis())
                }
            } catch (e: java.io.IOException) { Log.w("danfeed", "refreshing the account failed: ${e.message}") } // next time, then
        }
        scope.launch {
            while (dealt == 0 && lastError == null) delay(200)
            val user = me.id
            if (user != null) try { booru.favoriteTotal(user)?.let { if (generation == current) countFavorites(it) } } catch (e: java.io.IOException) { Log.w("danfeed", "counting favorites failed: ${e.message}") } // the last known one stays
            learnMarks()
        }
        scope.launch { drainLikes() }
    }
    private fun saveProfile(id: Int, docs: List<Doc>, counts: Map<String, Int>, at: Long) =
        saved.putLater("profile") { JSONObject().put("user", id).put("docs", JSONArray(docs.map { it.toJson() })).put("tagCounts", JSONObject(counts)).put("at", at).toString() }
    private fun useProfile(favorites: List<Doc>, counts: Map<String, Int>) {
        docs = favorites; tagCounts = counts
        rebuildTaste()
        favoriteCount = favorites.size
    }
    private suspend fun readProfile(id: Int, favorites: Int, quiet: Boolean = false): Pair<List<Doc>, Map<String, Int>> {
        val docs = booru.favorites(id, favorites, quiet)
        return docs to countTags(docs, favorites, quiet)
    }
    private suspend fun countTags(docs: List<Doc>, most: Int, quiet: Boolean): Map<String, Int> {
        val freq = HashMap<String, Double>()
        for (d in docs) d.eachTag { t, k -> freq[t] = (freq[t] ?: 0.0) + if (k == Kind.GENERAL) 1.0 else 1.5 }
        val common = freq.entries.filter { it.value > 1 && ',' !in it.key }.sortedByDescending { it.value }.take(most).map { it.key }
        return booru.tagCounts(common, rough = true, quiet = quiet)
    }

    private suspend fun fetchMe() = booru.account()
    private fun saveMe(m: Me) = saved.put("me", JSONObject().put("id", m.id ?: 0).put("name", m.name).put("tagLimit", m.tagLimit).put("blacklist", m.blacklistText).toString())
    private fun savedMe(): Me? = saved.obj("me")?.let { Me(it.optInt("id").takeIf { id -> id > 0 }, it.optString("name"), it.optInt("tagLimit", 2), it.optString("blacklist")) }?.takeIf { previewUser == null || it.id == previewUser }
    /** Is it still the same account, with the same blacklist? If not, the feed starts over. */
    private suspend fun confirmAccount(current: Int): Boolean {
        val now = fetchMe()
        if (generation != current) return false
        val before = me
        if (now.id == before.id) { me = now; saveMe(now) }
        if (now.id == before.id && now.blacklistText == before.blacklistText) return true
        if (now.id != before.id) restart()
        onAccountChanged()
        return now.id == before.id
    }
    var onAccountChanged: () -> Unit = {}
    /** After logging in or asking for a fresh taste profile: start over. */
    fun restart() {
        saved.delete("profile"); saved.delete("me"); countFavorites(null)
        booru.forgetSession()
        starting = null
        votes.clear(); hydrated.clear(); neighbors = emptyList(); peopleRun = null
        pool.clear()
        generation++
    }
    /** Coming back to the app: did someone log in? */
    suspend fun checkLogin(): Boolean {
        if (me.id != null || starting?.isCompleted != true || previewUser != null) return false
        if (!lookForLogin()) return false
        restart()
        return true
    }
    val loginRefused get() = booru.refused
    /** Nobody is logged in where posts can't be read without that. */
    val lockedOut get() = site.needsLogin && saved.raw("key") == null
    fun isLoggedIn(other: Site): Boolean {
        if (other == site) return me.id != null
        if (other.localHearts) return false
        val known = if (other == Site.DANBOORU) shared.raw("me") else Store(context, other.database).use { it.get("me") }
        return try { JSONObject(known ?: "{}").optInt("id") > 0 } catch (e: org.json.JSONException) { false }
    }
    /** Logs out, for good once this returns. Call it after [close], away from the screen; a new [Danfeed] goes on from there. */
    fun forgetLogin() {
        Http.forgetLogin(site)
        for (key in listOf("me", "profile", "key", "keyRefused", "likeQueue", "favTotal")) saved.delete(key)
        if (!site.localHearts) rememberWho("Not logged in")
        saved.flush(); shared.flush()
    }
    /** The sites in the drawer: every one that was used so far. */
    fun addedSites(): List<Site> { val ids = shared.names("app:sites"); return Site.entries.filter { it == site || it.id in ids || it == Site.DANBOORU && shared.raw("me") != null } }
    fun rememberWho(text: String) = shared.put("app:who:${site.id}", text)
    fun whoOn(other: Site) = shared.raw("app:who:${other.id}") ?: shared.obj("me")?.takeIf { other == Site.DANBOORU }?.let { if (it.optInt("id") > 0) pretty(it.optString("name")) else "Not logged in" } ?: ""
    /** Nothing is known here yet that could shape a feed. */
    val isBlank get() = !hasAccount && follows.isEmpty() && followTags.isEmpty() && hearts.isEmpty() && marks.isEmpty() && saved.raw("introduced") == null
    fun introduced() = saved.put("introduced", "1")
    val hasAccount get() = (saved.obj("me")?.optInt("id") ?: 0) > 0 && !booru.refused
    suspend fun lookForLogin(): Boolean = try {
        val now = booru.account()
        if (now.id != null && starting == null) { me = now; saveMe(now) } // nothing is loaded yet, so there is nothing to start over
        now.id != null && !booru.refused
    } catch (e: java.io.IOException) { false }
    /** Gelbooru only: the options page, as the login page itself could read it. */
    fun readOptions(status: Int, page: String) = (booru as? Gelbooru)?.readOptions(status, page) == true
    /** Gelbooru only: the key its options page shows, typed in by hand. */
    suspend fun useKey(text: String) = (booru as? Gelbooru)?.useKey(text) == true && lookForLogin()

    /** When this site is new here: keep who was followed and muted on the other one. Names are nearly always the same. */
    fun takeOver(other: Danfeed) {
        if (site.ownTags || other.site.ownTags) return
        if (saved.raw("follows") != null || other.follows.isEmpty() && other.followTags.isEmpty() && other.mutes.isEmpty()) return
        follows = other.follows; followTags = other.followTags; mutes = other.mutes
        saveFollows()
    }
    /** For good: another site takes over. */
    fun close() { saveSeen(); scope.cancel() }
    /** Changes whenever lists should be loaded anew. */
    var generation by mutableStateOf(0); private set

    // ------------------------------------------------------------ follow, mute, blacklist

    private fun saveFollows() {
        saved.put("follows", JSONArray(follows.toList()).toString())
        saved.put("followTags", JSONArray(followTags.toList()).toString())
        saved.put("mutes", JSONArray(mutes.toList()).toString())
    }
    fun isFollowed(name: String, artist: Boolean) = name in if (artist) follows else followTags
    fun follow(name: String, artist: Boolean, on: Boolean) {
        if (artist) follows = if (on) follows + name else follows - name else followTags = if (on) followTags + name else followTags - name
        if (on) mutes = mutes - name
        saveFollows()
        if (on && !artist) scope.launch(engine) { attempt { followedTag(name) } } // so it shows in the next posts
    }
    fun mute(name: String, on: Boolean) {
        mutes = if (on) mutes + name else mutes - name
        if (on) { follows = follows - name; followTags = followTags - name }
        saveFollows()
    }
    /** The blacklist as it is written, without empty lines and comments. */
    val blacklistRules get() = me.blacklistText.lines().map { it.trim() }.filter { it.isNotEmpty() && it[0] != '#' }.distinct()
    fun isBlacklisted(tag: String) = onBlacklist(me.blacklistText, tag)
    /** Changes the blacklist on the Danbooru account itself, starting from a fresh copy so rules added elsewhere aren't lost. */
    suspend fun setBlacklisted(tag: String, on: Boolean) {
        val id = me.id ?: throw ApiError("you’re not logged in", 403, null)
        val current = if (previewUser != null) me.blacklistText else {
            val p = danbooru.one("/profile")
            if (p.optInt("id") != id || p.isNull("blacklisted_tags")) throw ApiError("your current blacklist couldn’t be read", 200, null)
            p.getString("blacklisted_tags")
        }
        val text = editBlacklist(current, tag, on)
        if (previewUser == null && text != current) {
            val status = danbooru.write("PUT", "/users/$id.json", mapOf("user[blacklisted_tags]" to text))
            if (status !in 200..299) throw ApiError("Danbooru returned $status", status, null)
        }
        me = me.copy(blacklistText = text)
        saveMe(me)
        if (on && tag in followTags) { followTags = followTags - tag; saveFollows() }
    }

    // ------------------------------------------------------------ likes

    private val liked = mutableStateMapOf<Int, Boolean>() // changed in this session
    private val baseLiked = ConcurrentHashMap<Int, Boolean>() // as it was when first shown
    var favoritesChanged = false
    fun wasLiked(post: Post) = baseLiked.getOrPut(post.id) { post.id in hearts || likes.any { it.w == 1.0 && it.doc.id == post.id } || docs.any { it.id == post.id } }
    fun knownFavorite(post: Post) { baseLiked.putIfAbsent(post.id, true) }
    fun isLiked(post: Post) = liked[post.id] ?: wasLiked(post)
    fun likeCount(post: Post) = post.favs + (if (isLiked(post)) 1 else 0) - (if (wasLiked(post) && !site.localHearts) 1 else 0) // a site counts its own already

    // Where there is no account, favorites are kept here: the newest first, each with everything needed to show it.
    private var hearts = if (site.localHearts) saved.list("hearts").let { a -> List(a.length()) { a.getInt(it) } } else emptyList()
    private fun heart(id: Int) = saved.obj("heart:$id")?.let(::toSavedPost)
    private fun keepHeart(post: Post, on: Boolean) {
        hearts = (if (on) listOf(post.id) else emptyList()) + (hearts - post.id)
        if (on) saved.put("heart:${post.id}", post.toJson().toString()) else saved.delete("heart:${post.id}")
        saved.put("hearts", JSONArray(hearts).toString())
        favoriteCount = hearts.size
    }
    /** One page of the favorites, from the site or from the app. */
    suspend fun favoritesPage(query: String, limit: Int, page: Int): List<Post> {
        if (!site.localHearts) return search(query, limit, page)
        val ids = hearts
        return withContext(Dispatchers.IO) {
            if ("order:score" in query) ids.mapNotNull(::heart).sortedByDescending { it.score }.drop((page - 1) * limit).take(limit)
            else ids.drop((page - 1) * limit).take(limit).mapNotNull(::heart)
        }
    }

    // ------------------------------------------------------------ bookmarks

    // On every site they are kept in the app, the way favorites are where there is no account.
    var marks by mutableStateOf(saved.list("marks").let { a -> List(a.length()) { a.getInt(it) }.toSet() }); private set // newest first
    var marksChanged = false
    @Volatile private var markDocs = emptyList<Doc>()
    /** How many posts the tags of bookmarks have, so common ones don't look special. The profile only knows the tags of favorites. */
    @Volatile private var markCounts = saved.obj("markCounts")?.let { o -> o.keys().asSequence().associateWith { o.optInt(it) } } ?: emptyMap()
    fun isMarked(post: Post) = post.id in marks
    fun toggleMark(post: Post) {
        val on = post.id !in marks
        marks = if (on) setOf(post.id) + marks else marks - post.id
        if (on) saved.put("mark:${post.id}", post.toJson().toString()) else saved.delete("mark:${post.id}")
        saved.put("marks", JSONArray(marks.toList()).toString())
        marksChanged = true
        markDocs = (if (on) listOf(post.doc) else emptyList()) + markDocs.filter { it.id != post.id }
        signalsChanged()
        if (on) scope.launch { learnMarks() }
    }
    /** The posts whose files are being downloaded. */
    var downloading by mutableStateOf(emptySet<Int>()); private set
    fun download(post: Post) {
        if (post.id in downloading) return
        downloading += post.id
        scope.launch {
            val video = post.videoUrl != null
            try {
                // One that has begun is finished, also when the reader switches to another site.
                val new = withContext(NonCancellable + Dispatchers.IO) { Downloads.save(context, site, post) }
                say(if (new) "${if (video) "Video" else "Picture"} saved to your Downloads." else "This one is already in your Downloads.")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                say("Couldn’t download it: ${e.message ?: "something went wrong"}.")
            } finally { downloading -= post.id }
        }
    }
    /** The bookmarked posts with these numbers. */
    suspend fun marked(ids: List<Int>): List<Post> = withContext(Dispatchers.IO) { ids.mapNotNull { saved.obj("mark:$it")?.let(::toSavedPost) } }
    private suspend fun readMarks() {
        val found = marked(marks.take(300)).associateBy { it.id }
        withContext(Dispatchers.Main) { val now = markDocs.associateBy { it.id }; markDocs = marks.mapNotNull { found[it]?.doc ?: now[it] } }
    }
    private suspend fun learnMarks() {
        val often = HashMap<String, Int>()
        for (d in markDocs) d.eachTag { t, _ -> if (t !in tagCounts && t !in markCounts && ',' !in t) often.merge(t, 1, Int::plus) }
        val names = often.entries.sortedByDescending { it.value }.take(400).map { it.key }
        if (names.isEmpty()) return
        try {
            val counts = booru.tagCounts(names, rough = true, quiet = true)
            markCounts = markCounts + names.associateWith { counts[it] ?: 1000 } // unknown ones are rare
            saved.put("markCounts", JSONObject(markCounts).toString())
            withContext(engine) { rebuildTaste() }
        } catch (e: java.io.IOException) { Log.w("danfeed", "counting tags failed: ${e.message}") } // at the next start, then
    }

    // ------------------------------------------------------------ backup

    /** Another site's memory, or this one's. */
    private fun <T> memoryOf(other: Site, use: (Saved) -> T): T = when (other) {
        site -> use(saved); Site.DANBOORU -> use(shared)
        else -> Saved(context, other.database).let { try { use(it) } finally { it.close() } }
    }
    class Kept(val marks: Int, val favorites: Int)
    /** Everything that exists in this app only, for a file: the bookmarks of all sites, and favorites where there is no account. */
    suspend fun backUp(out: () -> java.io.OutputStream): Kept = withContext(Dispatchers.IO) {
        var marks = 0; var favorites = 0
        val sites = JSONObject()
        for (s in Site.entries) if (s == site || context.getDatabasePath(s.database).exists()) memoryOf(s) { memory ->
            fun posts(list: String, one: String) = JSONArray().also { a -> memory.list(list).let { ids -> for (i in 0 until ids.length()) memory.obj(one + ids.getInt(i))?.let(a::put) } }
            val mine = posts("marks", "mark:"); val hearts = if (s.localHearts) posts("hearts", "heart:") else JSONArray()
            marks += mine.length(); favorites += hearts.length()
            if (mine.length() + hearts.length() > 0) sites.put(s.id, JSONObject().put("bookmarks", mine).put("favorites", hearts))
        }
        val text = JSONObject().put(BACKUP, 1).put("sites", sites).toString()
        out().use { it.write(text.toByteArray()) }
        Kept(marks, favorites)
    }
    /** Adds what is in such a file to what is here already, and returns how many of them are new; null if it isn't one. */
    suspend fun restore(text: String): Kept? {
        var newMarks = 0; var newFavorites = 0
        val sites = try { JSONObject(text).takeIf { it.has(BACKUP) }?.getJSONObject("sites") } catch (e: org.json.JSONException) { null } ?: return null
        withContext(Dispatchers.IO) {
            for (s in Site.entries) sites.optJSONObject(s.id)?.let { from -> memoryOf(s) { memory ->
                val values = HashMap<String, String>()
                fun add(name: String, list: String, one: String): Int {
                    val here = memory.list(list).let { a -> List(a.length()) { a.getInt(it) } }.toSet()
                    val new = (from.optJSONArray(name) ?: JSONArray()).objects().mapNotNull(::toSavedPost).filter { it.id !in here && it.fileUrl?.startsWith("http") == true }.distinctBy { it.id }
                    for (p in new) values[one + p.id] = p.toJson().toString()
                    if (new.isNotEmpty()) values[list] = JSONArray(here.toList() + new.map { it.id }).toString()
                    return new.size
                }
                newMarks += add("bookmarks", "marks", "mark:")
                if (s.localHearts) newFavorites += add("favorites", "hearts", "heart:")
                memory.flush(); memory.putAll(values)
            } }
        }
        // What is on the screen now, and the taste. The feed itself stays as it is.
        marks = saved.list("marks").let { a -> List(a.length()) { a.getInt(it) } }.toSet(); marksChanged = true
        readMarks()
        if (site.localHearts && newFavorites > 0) {
            hearts = saved.list("hearts").let { a -> List(a.length()) { a.getInt(it) } }; favoriteCount = hearts.size
            baseLiked.clear(); favoritesChanged = true
            docs = withContext(Dispatchers.IO) { hearts.take(600).mapNotNull { heart(it)?.doc } }
        }
        withContext(engine) { rebuildTaste() }
        scope.launch { learnMarks() }
        return Kept(newMarks, newFavorites)
    }

    /** Returns false if nobody is logged in. */
    fun toggleLike(post: Post): Boolean {
        if (site.localHearts) {
            val on = !isLiked(post)
            liked[post.id] = on
            favoritesChanged = true
            keepHeart(post, on)
            if (on) addLike(post.doc, 1.0) else removeLike(post.id)
            return true
        }
        if (me.id == null) { say("Log in to ${site.title} to favorite posts."); return false }
        val on = !isLiked(post)
        liked[post.id] = on
        favoritesChanged = true
        if (on) addLike(post.doc, 1.0) else removeLike(post.id)
        totalOnSite?.let { countFavorites((it + if (on) 1 else -1).coerceAtLeast(0)) }
        likeQueue.remove(post.id); likeQueue[post.id] = on
        saveQueue()
        scope.launch { drainLikes() }
        return true
    }
    // Favorites have their own write limit, so they go through a queue that survives closing the app.
    private val likeQueue = LinkedHashMap<Int, Boolean>().apply {
        val a = saved.list("likeQueue")
        for (i in 0 until a.length()) a.optJSONArray(i)?.let { put(it.getInt(0), it.getBoolean(1)) }
    }
    val waitingLikes get() = likeQueue.size
    private var draining = false
    private fun saveQueue() = saved.put("likeQueue", JSONArray(likeQueue.map { (id, on) -> JSONArray().put(id).put(on) }).toString())
    private suspend fun drainLikes() {
        if (draining || me.id == null) return
        draining = true
        try {
            while (likeQueue.isNotEmpty()) {
                val (id, on) = likeQueue.entries.first().let { it.key to it.value }
                val status = if (previewUser != null) 200 else try {
                    booru.favorite(id, on)
                } catch (e: java.io.IOException) { 0 }
                if (status == 429 || status == 0 || status >= 500) { delay(8000); continue }
                if (likeQueue[id] == on) likeQueue.remove(id)
                saveQueue()
                if (status >= 400) {
                    liked[id] = !on
                    if (on) removeLike(id)
                    totalOnSite?.let { countFavorites((it + if (on) -1 else 1).coerceAtLeast(0)) }
                    say(if (status == 403 || status == 401) if (booru.refused) "Log in to ${site.title} again in Settings to favorite posts." else "${site.title} refused that favorite. Are you logged in?" else "That favorite didn’t save (error $status).")
                }
                delay(1100)
            }
        } finally { draining = false }
    }

    // ------------------------------------------------------------ searching

    private fun rating(only: Set<String> = ratings) = "rating:" + only.joinToString(",")
    /** These only fit in the search when the account has tags to spare; everything is checked again afterwards either way. */
    private fun exclusions(): String {
        if (me.tagLimit < 40) return ""
        val simple = me.blacklist.filter { it.all.size == 1 && it.none.isEmpty() && it.any.isEmpty() && it.all[0].none { c -> c == ':' || c == '*' } }
        val never = if (site == Site.E621) ALWAYS_EXCLUDED + (if ("q" in ratings || "e" in ratings) setOf("young") else emptySet()) else ALWAYS_EXCLUDED - "cub" // a tag only e621 has
        return (never + simple.map { it.all[0] }.take(if (site == Site.E621) 8 else 15)).joinToString(" ") { "-$it" }
    }
    suspend fun search(tags: String, limit: Int = 60, page: Any? = null, rating: String = rating(), rush: Boolean = false) =
        booru.posts(listOf(tags, rating, exclusions()).filter { it.isNotEmpty() }.joinToString(" "), limit, page, rush = rush)
    /** For search, artist, tag and favorites pages, where muted posts still show. */
    fun allowedOnPage(post: Post) = isAllowed(post, ratings, emptySet(), me.blacklist)
    fun allowedInFeed(post: Post) = allowed(post)
    private fun allowed(post: Post) = isAllowed(post, ratings, mutes, me.blacklist)

    /** "Prefer NSFW": most searches for the main feed ask only for those ratings, and they score higher. */
    private suspend fun feedSearch(tags: String, page: Any? = null, limit: Int = 60, rush: Boolean = false): List<Post> {
        val only = if (settings.preferNsfw) ratings.filter { it == "q" || it == "e" }.toSet() else emptySet()
        return search("$tags $notMine", limit, page, if (only.isNotEmpty() && Random.nextDouble() < 0.65) rating(only) else rating(), rush)
    }
    /** Leaves out favorites, where the account's tag limit has room for that. */
    private val notMine get() = if ((site.sharesFavorites || site == Site.E621) && me.id != null && me.name.isNotEmpty() && me.tagLimit >= 40) "-fav:${me.name}" else ""
    private fun feedScore(item: Item): Double {
        val f = followTags
        return scoreItem(item, taste, follows) + (if (settings.preferNsfw && item.post.isNsfw) 1.0 else 0.0) +
            (if (f.isNotEmpty() && (item.doc.ch.any { it in f } || item.doc.co.any { it in f } || site.ownTags && item.doc.g.any { it in f })) 0.7 else 0.0)
    }
    /** An artist the reader hasn't favorited or followed. */
    private fun isNew(item: Item) = item.doc.a.none { it in follows || (taste.artists[it] ?: 0.0) > 0 }
    /** How many posts to ask for. The first screen needs only a few of each, and small answers come sooner. */
    private fun quick(usual: Int) = if (dealt == 0) 40 else usual
    private fun either(tags: List<String>) = if (tags.size == 1) tags[0] else tags.joinToString(" ") { "~$it" }

    // ------------------------------------------------------------ For you (all of it on the engine thread)

    private val pool = ConcurrentHashMap<Int, Item>()
    private val shown = ConcurrentHashMap.newKeySet<Int>()
    private val families = ConcurrentHashMap.newKeySet<Int>() // parent/child groups already shown
    private var artistCursor = 0; private var artistStart = Random.nextDouble(); private var popularPage = Random.nextInt(1, 4); private val tagPages = HashMap<String, Int>()
    private var neighbors = emptyList<Neighbor>(); private var neighborCursor = 0
    private val votes = HashMap<Int, Double>(); private val hydrated = HashSet<Int>()
    private var peopleRun: Job? = null
    private val recent = ArrayList<Item>(); private var dealt = 0
    var lastError: Exception? = null; private set

    private suspend fun admit(found: List<Post>, source: String, similar: Map<Int, Double>? = null, reason: (Post) -> String) {
        if (dealt == 0 && PREVIEW) Log.i("danfeed", "arrived|$source|found ${found.size}|${android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()}")
        val fresh = found.filter { allowed(it) && it.id !in shown && it.id !in offered && it.id !in seen && it.family !in seen && it.family !in families }
        val known = docs.mapTo(HashSet(marks)) { it.id }
        var posts = when (source) {
            "artist" -> spread(fresh, 2, 3, 30)
            "tags", "people" -> spread(fresh, 2, 3, 60)
            "popular" -> spread(fresh, 1, 2, 25)
            "older" -> spread(fresh, 1, 1, 5) // the feed shows few of them
            else -> spread(fresh.shuffled(), 1, 5, 8) // all about one tag, so a few will do
        }
        posts = posts.filter { it.id !in known }
        if (me.id != null && notMine.isEmpty() && posts.isNotEmpty()) { val mine = favoritesAmong(posts.map { it.id }); posts = posts.filter { it.id !in mine } }
        if (dealt == 0 && PREVIEW) Log.i("danfeed", "arrived|$source|${posts.size}|${android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()}")
        for (p in posts) {
            if (p.id in shown) continue
            val item = pool.getOrPut(p.id) { Item(p, Random.nextDouble() * 0.2) }
            val kind = if (source == "single") "tags" else source
            item.sources += kind
            if (kind !in item.reasons) item.reasons[kind] = reason(p)
            if (similar != null) item.similar = similar[p.id] ?: 0.0
        }
    }
    /** Which of these are favorites already. Searches that finish together share one request. */
    private suspend fun favoritesAmong(ids: List<Int>): Set<Int> {
        if (!site.sharesFavorites) return emptySet() // the ones read at the start have to do
        val batch = checking ?: Check().also { new ->
            checking = new
            scope.launch(engine) {
                delay(60)
                checking = null
                try {
                    new.result.complete(new.ids.distinct().chunked(200).flatMap { part ->
                        danbooru.list("/favorites", "search[user_id]" to me.id, "search[post_id]" to part.joinToString(","), "limit" to 200, "only" to "post_id", rush = true)
                    }.mapTo(HashSet()) { it.getInt("post_id") })
                } catch (e: java.io.IOException) { new.result.completeExceptionally(e) }
            }
        }
        batch.ids += ids
        return batch.result.await()
    }
    private class Check { val ids = ArrayList<Int>(); val result = CompletableDeferred<Set<Int>>() }
    private var checking: Check? = null

    private fun likedArtists() = (follows + taste.artists.entries.filter { it.value > 0 && it.key != "banned_artist" }.sortedByDescending { it.value }.map { it.key }).filter { it !in mutes }

    private suspend fun byArtist() {
        val groups = likedArtists().take(450).chunked(if (me.tagLimit < 40) min(me.tagLimit, 2) else 15)
        if (groups.isEmpty()) return
        val i = artistCursor++
        // Starts somewhere else each time, though more often near the best-liked.
        val group = groups[((artistStart.pow(1.7) * groups.size).toInt() + i) % groups.size]
        admit(feedSearch(either(group) + anyTime(), 1 + i / groups.size, quick(150)), "artist") { p -> "You like " + pretty(p.artists.firstOrNull { it in group } ?: group[0]) }
    }
    /** Half the searches look at some earlier stretch of time, so it isn't always the latest posts. */
    private fun anyTime() = if (me.tagLimit < 40 || Random.nextBoolean()) "" else " age:>${1 + (Random.nextDouble().pow(2) * 48).toInt()}mo"

    private val recentLeads = ArrayDeque<String>()
    /** The most telling tags of some of your favorites, leaving out what the last searches were about. */
    private fun leads(n: Int): List<Pair<String, Doc>> {
        val from = likes.filter { it.w == 1.0 }.map { it.doc } + docs
        val out = LinkedHashMap<String, Doc>()
        // A bookmark gets picked as often as a favorite does.
        val liked = from.mapTo(HashSet()) { it.id }; val marked = markDocs.filter { it.id !in liked }; val share = marked.size.toDouble() / max(1, marked.size + from.size)
        if (from.isNotEmpty() || marked.isNotEmpty()) for (tries in 0 until n * 4) {
            if (out.size == n) break
            val some = if (marked.isNotEmpty() && Random.nextDouble() < share) marked else from
            val doc = some[(Random.nextDouble().pow(1.3) * some.size).toInt()]
            var lead: String? = null; var best = 0.0
            doc.eachTag { t, _ -> val w = (taste.weights[t] ?: 0.0) * (0.4 + Random.nextDouble()); if (w > best && t !in recentLeads && t !in out && t !in mutes) { best = w; lead = t } }
            lead?.let { out[it] = doc }
        }
        recentLeads += out.keys
        while (recentLeads.size > 40) recentLeads.removeFirst()
        return out.map { it.key to it.value }
    }
    /** One search about many of the things you like, a few posts from each. */
    private suspend fun byManyTags() {
        val limited = me.tagLimit < 40
        // The very common ones would crowd out the rest; those get a search of their own below.
        val names = leads(if (limited) 4 else 16).map { it.first }.sortedBy { tagCounts[it] ?: 0 }.take(if (limited) min(me.tagLimit, 2) else 12)
        if (names.isEmpty()) return
        val found = feedSearch(either(names) + (if (limited) "" else " score:>=${site.goodScore}") + anyTime(), limit = quick(200))
        val about = HashMap<Int, String>(); val each = HashMap<String, Int>()
        val picked = found.map { it to contentScore(it.doc, taste) + Random.nextDouble() * 0.6 }.sortedByDescending { it.second }.map { it.first }.filter { p ->
            val lead = names.filter { it in p.tags }.minByOrNull { each[it] ?: 0 } ?: return@filter false
            about[p.id] = lead
            each.merge(lead, 1, Int::plus)!! <= 6
        }
        admit(picked, "tags") { "Because you like " + pretty(about.getValue(it.id)) }
    }
    /** Posts resembling one of your favorites: its most telling tag plus some of the next ones. */
    private suspend fun byTags() {
        val (lead, doc) = leads(1).firstOrNull() ?: return
        val top = ArrayList<Pair<String, Double>>()
        doc.eachTag { t, _ -> val w = taste.weights[t] ?: 0.0; if (w > 0 && t != lead) top += t to w * (0.6 + Random.nextDouble() * 0.8) }
        val rest = top.sortedByDescending { it.second }.map { it.first }
        val query = if (me.tagLimit < 40) (listOf(lead) + rest.take(if (me.tagLimit >= 3 && Random.nextBoolean()) 2 else 1)).joinToString(" ")
        else lead + " " + (if (rest.size > 1) rest.take(5).joinToString(" ") { "~$it" } else rest.joinToString(" ")) + " " +
            site.goodScore.let { listOf("score:>=$it", "score:>=${it * 3} age:<1y", "order:score age:<3mo", "score:>=${it * 5} age:>1y") }.random()
        admit(feedSearch(query), "single") { "Because you like " + pretty(lead) }
    }
    private suspend fun followedTag(wanted: String? = null) {
        val t = wanted ?: followTags.filter { it !in mutes }.randomOrNull() ?: return
        val page = (tagPages[t] ?: 0) + 1
        tagPages[t] = page
        admit(feedSearch(t, page, 40), "followedTag") { "You follow " + pretty(t) }
    }
    /** Now and then something from years ago, if it fits the reader's taste well. */
    private suspend fun byOlder() {
        for (tries in 0 until 3) { // many tags are younger than the year it picks
            val names = leads(if (me.tagLimit < 40) 1 else 12).map { it.first }
            if (names.isEmpty()) return
            val months = OLD_YEARS * 12 + (Random.nextDouble().pow(1.3) * 190).toInt() // back to the first years
            val found = feedSearch(either(names) + (if (me.tagLimit < 40) "" else " score:>=${site.goodScore}") + " age:>${months}mo", limit = 100)
            val about = HashMap<Int, String>(); val each = HashMap<String, Int>()
            val fits = found.filter { it.score >= site.goodScore }.map { it to contentScore(it.doc, taste) + 0.4 * artistScore(it.doc, taste, follows) }.filter { it.second >= 0.6 }
                .map { it.first to it.second + Random.nextDouble() * 0.3 }.sortedByDescending { it.second }.map { it.first }.filter { p ->
                    val lead = names.filter { it in p.tags }.maxByOrNull { taste.weights[it] ?: 0.0 } ?: return@filter false
                    about[p.id] = lead
                    p.id !in offered && p.id !in seen && allowed(p) && each.merge(lead, 1, Int::plus)!! <= 2
                }
            if (PREVIEW) Log.i("danfeed", "older|${names.size} tags|$months months|found ${found.size}|fit ${fits.size}")
            admit(fits, "older") { p ->
                val year = java.util.Calendar.getInstance().apply { timeInMillis = p.createdAt }.get(java.util.Calendar.YEAR)
                "From $year, because you like " + pretty(about.getValue(p.id))
            }
            if (olderWaiting() >= 3) return
        }
    }
    private fun olderWaiting() = pool.values.count { "older" in it.sources }
    private var olderRun: Job? = null
    private suspend fun popular() = admit(feedSearch("order:rank", popularPage++, quick(100)), "popular") { POPULAR }

    private suspend fun byPeople() {
        if (neighbors.isEmpty()) loadNeighbors()
        if (neighbors.isEmpty()) return
        val hurry = dealt == 0 // the first posts are waiting for this
        val group = List(min(if (hurry) 3 else 8, neighbors.size)) { neighbors[neighborCursor++ % neighbors.size] }
        coroutineScope {
            group.map { u -> async {
                val favs = try { danbooru.list("/favorites", "search[user_id]" to u.id, "limit" to 200, "only" to "id,post_id", "page" to u.before?.let { "b$it" }, quiet = !hurry) } catch (e: java.io.IOException) { emptyList() }
                if (favs.isEmpty()) return@async
                val last = favs.last().getLong("id")
                u.before = last
                // Favorite ids are site-wide and sequential, so their spacing shows how freely someone favorites.
                val perMillion = favs.size / max(1.0, (favs.first().getLong("id") - last).toDouble()) * 1e6
                val w = u.weight ?: (u.overlap / sqrt(1 + perMillion / 50)).also { u.weight = it }
                for (f in favs) f.getInt("post_id").let { votes[it] = (votes[it] ?: 0.0) + w }
            } }.awaitAll()
        }
        val mine = docs.mapTo(HashSet()) { it.id }
        val best = votes.entries.filter { it.key !in mine && it.key !in seen && it.key !in offered && it.key !in shown && it.key !in hydrated }.sortedByDescending { it.value }.take(200).map { it.key }
        if (best.isEmpty()) return
        hydrated += best
        val posts = danbooru.postsById(best, also = notMine, rush = true)
        // Discount posts everybody favorites; keep the ones this group favorites unusually often.
        val raw = posts.associate { it.id to (votes[it.id] ?: 0.0) / ln(10.0 + it.favs) }
        val top = max(raw.values.maxOrNull() ?: 0.0, 1e-9)
        admit(posts, "people", raw.mapValues { sqrt(it.value / top) }) { PEOPLE }
    }
    /** Who they are is worked out every few days; what they like is looked up fresh each time. */
    private suspend fun loadNeighbors() {
        val today = System.currentTimeMillis() / DAY
        val old = withContext(Dispatchers.IO) { saved.obj("neighbors") }?.takeIf { it.optInt("user") == me.id && today - it.optLong("day") < 4 }?.optJSONArray("people")
        if (old != null && old.length() > 0) { neighbors = List(old.length()) { i -> old.getJSONArray(i).let { p -> Neighbor(p.getInt(0)).apply { overlap = p.getDouble(1) } } }.shuffled(); return }
        val latest = docs.take(250)
        val niche = latest.filter { it.f in 3..300 }
        val seeds = if (niche.size >= 20) niche.shuffled().take(40) else latest.sortedBy { it.f }.take(40)
        if (seeds.isEmpty()) return
        val favs = coroutineScope {
            seeds.map { it.id }.chunked(8).map { ids -> async {
                try { danbooru.list("/favorites", "search[post_id]" to ids.joinToString(","), "limit" to 1000, "only" to "user_id,post_id", quiet = true) } catch (e: java.io.IOException) { emptyList() }
            } }.awaitAll().flatten()
        }
        neighbors = findNeighbors(favs.map { Favorite(0, it.getInt("user_id"), it.getInt("post_id")) }, seeds.associate { it.id to it.f }, me.id, 40)
        if (neighbors.isNotEmpty()) saved.put("neighbors", JSONObject().put("user", me.id).put("day", today).put("people", JSONArray(neighbors.map { JSONArray().put(it.id).put(it.overlap) })).toString())
    }

    private suspend fun attempt(source: suspend () -> Unit) {
        try { source() } catch (e: java.io.IOException) {
            Log.w("danfeed", "search failed: ${e.message}")
            if (e is ApiError && e.kind == "PostQuery::TagLimitError") me = me.copy(tagLimit = 2)
            lastError = e
        }
    }
    val isPersonal get() = docs.isNotEmpty() || marks.isNotEmpty() || likes.isNotEmpty() || follows.isNotEmpty() || followTags.isNotEmpty()
    private suspend fun refill(first: Boolean) = coroutineScope {
        val personal = isPersonal
        val jobs = ArrayList<suspend () -> Unit>()
        if (personal) { jobs += this@Danfeed::byArtist; jobs += this@Danfeed::byManyTags }
        if (!personal || first || Random.nextDouble() < 0.5) jobs += this@Danfeed::popular
        if (followTags.isNotEmpty()) jobs += { followedTag() }
        if (personal) { jobs += this@Danfeed::byTags; if (!first || me.tagLimit < 40) jobs += this@Danfeed::byArtist }
        // At the start the quickest searches go out first; similar people's picks take two steps and are ready for the posts after that.
        jobs.forEachIndexed { i, job -> if (first && i == 3) { askPeople(); yield() }; launch { attempt(job) }; if (first) yield() }
        if (!first) askPeople()
    }
    private fun askPeople() { if (site.sharesFavorites && docs.isNotEmpty() && peopleRun?.isActive != true) peopleRun = scope.launch(engine) { attempt(this@Danfeed::byPeople) } }

    /** Enough different things to choose from? */
    private fun isVaried() = pool.size >= 50 && pool.values.mapNotNullTo(HashSet()) { it.why }.size >= 8
    private var filling: Job? = null
    private fun topUp(): Job = filling?.takeIf { it.isActive } ?: scope.launch(engine) {
        for (tries in 0 until 4) {
            refill(dealt == 0 && tries == 0)
            if (isVaried()) break
        }
    }.also { filling = it }
    /** Waits for enough posts from different sources to choose [n] from, not for every search to finish. */
    private suspend fun awaitMix(search: Job, n: Int, old: Set<Int>) {
        var enough = 0L
        while (search.isActive) {
            val found = pool.values.filter { it.post.id !in old }
            if (found.size >= n) {
                val now = System.currentTimeMillis()
                if (enough == 0L) enough = now
                val own = found.filter { it.source != "popular" } // the popular posts alone aren't a mix, unless nothing else is coming
                val mixed = own.size >= n * 6 / 10 || !isPersonal
                if ((mixed && now - enough > 250) || now - enough > 2000 || (own.size >= n && found.mapNotNullTo(HashSet()) { it.why }.size >= 6 && found.any { "people" in it.sources && isNew(it) })) return
            }
            delay(25)
        }
    }

    suspend fun nextForYou(n: Int = 10): List<Item> = withContext(engine) {
        lastError = null
        if (pool.size < 2 * n) awaitMix(topUp(), n, emptySet())
        pool.values.filter { it.post.family in families || !allowed(it.post) }.forEach { pool.remove(it.post.id) }
        val out = ArrayList<Item>()
        for (item in mixFeed(pool.values, n, recent, dealt, ::isNew, 12, ::feedScore)) {
            if (families.add(item.post.family)) out += item
            shown += item.post.id
            offered.add(item.post.id, System.currentTimeMillis() / DAY)
            pool.remove(item.post.id)
        }
        if (dealt == 0) Log.i("danfeed", "first ${out.size} posts after ${android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()} ms, chosen from ${pool.size}: ${out.joinToString(" ") { it.post.id.toString() }}")
        if (PREVIEW) for (i in out) Log.i("danfeed", "dealt|${i.post.artist}|${i.post.characters.joinToString(" ")}|${i.post.series.joinToString(" ")}|${i.why}")
        if (PREVIEW) for (i in out) Log.i("danfeed", "age|${i.post.createdAt}|${"%.2f".format(contentScore(i.doc, taste))}|${i.source}|${i.post.score}")
        offered.save("offered")
        dealt += out.size
        if (recent.size > 50) recent.subList(0, recent.size - 20).clear()
        if (pool.size > 1200) pool.values.map { it to feedScore(it) }.sortedBy { it.second }.take(pool.size - 800).forEach { pool.remove(it.first.post.id) }
        if (pool.size < 80 || !isVaried()) topUp() // for the next ones
        else if (pool.values.count { "people" in it.sources && isNew(it) } < 10) askPeople()
        if (isPersonal && olderWaiting() < 2 && olderRun?.isActive != true) olderRun = scope.launch(engine) { attempt(this@Danfeed::byOlder) }
        out
    }

    /** Looks for new posts before a refresh. */
    suspend fun freshen() = withContext(engine) {
        artistCursor = 0; artistStart = Random.nextDouble(); popularPage = Random.nextInt(1, 4); tagPages.clear() // the first pages again, where the new posts are
        val old = pool.keys.toSet()
        withTimeoutOrNull(3000) { awaitMix(scope.launch(engine) { refill(true) }, 10, old) }
        Unit
    }

    // ------------------------------------------------------------ For you, within one tag

    /** The posts of one tag, artist or whole search, the ones most like the reader's favorites first. */
    inner class TagFeed(private val tag: String, private val byArtist: Boolean) {
        private val terms = tag.split(' ').filter { it.isNotEmpty() }
        private val own = terms.toSet()
        /** How many more tags a search may have. Where there's no room, the feed still chooses from the latest posts. */
        private val room get() = if (terms.any { it.startsWith("~") }) 0 else me.tagLimit - terms.size // "either" would mix with theirs
        private val found = LinkedHashMap<Int, Item>(); private val taken = HashSet<Int>()
        private val before = ArrayList<Item>(); private var count = 0
        private var round = 0; private var done = false; private var more: Deferred<Unit>? = null
        private var tastes = emptyList<List<String>>(); private var artists = emptyList<List<String>>()

        suspend fun next(first: Boolean, n: Int = 12): List<Item> = withContext(engine) {
            if (first) {
                more?.cancel(); more = null
                found.clear(); taken.clear(); before.clear(); count = 0; round = 0; done = false
                val limited = me.tagLimit < 40
                // What else the reader likes, in a new order each time, so the page isn't the same twice.
                tastes = if (room < 1) emptyList() else taste.weights.entries.filter { it.value > 0 && it.key !in own }.sortedByDescending { it.value }.take(90).map { it.key }.shuffled().chunked(if (limited) 1 else 15)
                artists = if (limited || byArtist || room < 1) emptyList() else likedArtists().filter { it !in own }.chunked(min(40, site.orSize))
            }
            val began = System.currentTimeMillis()
            enough(n)
            val out = mixFeed(found.values, n, before, count, ::isNew) { feedScore(it) - if (it.post.id in seen) 2.5 else 0.0 } // seen ones come later, not never
            if (PREVIEW) Log.i("danfeed", "tagfeed|$tag|after ${System.currentTimeMillis() - began} ms|round $round|from ${found.size}|chosen ${"%.2f".format(out.map { contentScore(it.doc, taste) }.average())} vs all ${"%.2f".format(found.values.map { contentScore(it.doc, taste) }.average())}|${out.groupingBy { it.source ?: it.sources.first() }.eachCount()}")
            count += out.size
            out.forEach { found.remove(it.post.id) }
            if (before.size > 50) before.subList(0, before.size - 20).clear()
            // Choosing well takes plenty to choose from.
            if (found.size < 120 && !done && more == null) more = scope.async(engine) { gather() }
            out.filter { taken.add(it.post.family) }.ifEmpty { if (done && found.isEmpty()) emptyList() else next(false, n) }
        }
        /** Looks until there is enough to choose from, but doesn't wait long for the slowest searches. */
        private suspend fun enough(n: Int) {
            while (true) {
                if (done || (more == null && found.size >= n)) return
                val search = more ?: scope.async(engine) { gather() }.also { more = it }
                val since = System.currentTimeMillis()
                while (search.isActive) {
                    if (done) return
                    if (found.size >= 4 * n && System.currentTimeMillis() - since > 700) return // the rest joins in later
                    delay(25)
                }
                more = null
                try { search.await() } catch (e: java.io.IOException) { if (found.size < n) throw e else return }
            }
        }
        private suspend fun gather(): Unit = coroutineScope {
            val i = round; val rush = i == 0 // the reader is waiting, so these go ahead of the main feed's; the last one asked goes first
            val searches = ArrayList<Deferred<Result<Int>>>()
            fun ask(query: String, source: String, page: Int = 1, limit: Int = 100, reason: (Post) -> String?) {
                searches += async { try { Result.success(add(feedSearch(query, page, limit, rush), source, reason)) } catch (e: java.io.IOException) { Result.failure(e) } }
            }
            artists.getOrNull(i)?.let { names -> ask("$tag " + either(names), "artist") { p -> p.artists.firstOrNull { it in names }?.let { "You like " + pretty(it) } } }
            val per = if (me.tagLimit < 40) 3 else 1 // one at a time there, so a few of them
            for (names in tastes.drop(i * per).take(per)) ask("$tag " + either(names), "tags") { p -> names.filter { it in p.tags }.maxByOrNull { taste.weights[it] ?: 0.0 }?.let { "Because you like " + pretty(it) } }
            if (room >= 1 && terms.none { it.startsWith("order:") }) ask("$tag order:score", "popular", i + 1) { null }
            searches += async {
                try {
                    val posts = search("$tag $notMine", 100, i + 1, rush = rush)
                    val size = add(posts, "latest") { null }
                    if (size < 100) done = true // that was the last page, so this is everything there is
                    Result.success(size)
                } catch (e: java.io.IOException) { Result.failure(e) }
            }
            val results = searches.awaitAll()
            if (results.all { it.isFailure }) throw results[0].exceptionOrNull()!!
            round++
            if (results.sumOf { it.getOrDefault(0) } == 0 || round >= 10) done = true
        }
        /** Returns how many posts the search itself had. */
        private fun add(posts: List<Post>, source: String, reason: (Post) -> String?): Int {
            val known = docs.mapTo(HashSet(marks)) { it.id }
            for (p in posts) {
                if (p.family in taken || p.id in known || !isAllowed(p, ratings, mutes - own, me.blacklist)) continue
                val item = found.getOrPut(p.id) { Item(p, Random.nextDouble() * 0.4) }
                item.sources += source
                if (source !in item.reasons) reason(p)?.let { item.reasons[source] = it }
            }
            return posts.size
        }
    }

    // ------------------------------------------------------------ Following: only what the reader chose, newest first

    val followed get() = (followTags + follows).filter { it !in mutes }
    private var followBefore: Int? = null
    suspend fun nextFollowing(first: Boolean): List<Item> = withContext(engine) {
        lastError = null
        if (first) followBefore = null
        // One search holds up to 80 names (2 on accounts with a tag limit), so ask in groups and merge by date.
        val groups = followed.chunked(if (me.tagLimit < 40) min(me.tagLimit, 2) else site.orSize).take(10)
        repeat(6) {
            val found = coroutineScope { groups.map { g -> async { search(either(g), 20, followBefore?.let { "b$it" }) } }.awaitAll() }
                .flatten().distinctBy { it.id }.sortedByDescending { it.id }.take(20)
            if (found.isEmpty()) return@withContext emptyList()
            followBefore = found.last().id
            val items = found.filter(::allowed).map(::pageItem)
            if (items.isNotEmpty()) return@withContext items
        }
        emptyList()
    }
    fun pageItem(post: Post) = Item(post).apply { sources += "following" }

    // ------------------------------------------------------------ trending

    var trends by mutableStateOf(emptyList<Trend>()); private set
    private var trendsAt = 0L
    /** Worked out from the most popular posts of the last day; kept for half an hour. */
    suspend fun findTrends(again: Boolean = false) {
        if (!again && System.currentTimeMillis() - trendsAt < 30 * 60_000) return
        start()
        val popular = coroutineScope { (1..2).map { page -> async { search(site.popularToday, 200, page) } }.awaitAll() }.flatten().distinctBy { it.id }.filter(::allowed)
        val names = trendCandidates(popular)
        val totals = if (names.isEmpty()) emptyMap() else booru.tagCounts(names)
        trends = withContext(Dispatchers.Default) { trending(popular, totals) }
        trendsAt = System.currentTimeMillis()
    }
    fun forgetTrends() { trends = emptyList(); trendsAt = 0 }

    // ------------------------------------------------------------ autocomplete

    private val tagList = scope.async(Dispatchers.Default, start = kotlinx.coroutines.CoroutineStart.LAZY) {
        if (site.ownTags) emptyList() else context.assets.open("tags.tsv").bufferedReader().useLines(::parseTags) // the list is Danbooru's
    }
    private val tagMap = scope.async(Dispatchers.Default, start = kotlinx.coroutines.CoroutineStart.LAZY) { tagList.await().associateBy { it.name } }
    fun warmTags() { tagList.start() }
    suspend fun countPosts(tag: String) = booru.tagCounts(listOf(tag))[tag] ?: 0
    /** Well-known things to choose from, for someone who has no favorites yet. */
    suspend fun picks(): List<Pair<String, List<String>>> = if (site.ownTags) E621_PICKS else listOf("Series" to wellKnown(3, 24), "Characters" to KNOWN_CHARACTERS)
    /** Where an artist posts, or null to ask Danbooru, which knows many at once. */
    suspend fun artistUrls(name: String) = (booru as? E621)?.artistUrls(name)
    private suspend fun wellKnown(category: Int, n: Int): List<String> = tagList.await().asSequence().filter { it.category == category && it.name != "original" && !isHidden(it.name, 0) }.take(n).map { it.name }.toList()
    suspend fun suggest(text: String, n: Int = 10): List<Suggestion> { val all = tagList.await(); return withContext(Dispatchers.Default) { suggestTags(all, text, n) } }
    /** Newer and rarer tags aren't in the list, so ask the site. */
    suspend fun suggestLive(text: String): List<Suggestion> = booru.autocomplete(text.trim().replace(Regex("\\s+"), "_")).map { Suggestion(it, null) }
    var searches by mutableStateOf(saved.list("searches").strings()); private set
    fun rememberSearch(text: String?) {
        searches = if (text == null) emptyList() else (listOf(text) + searches.filter { it != text }).take(8)
        saved.put("searches", JSONArray(searches).toString())
    }
}

private const val PREVIEW = app.danfeed.BuildConfig.BUILD_TYPE == "preview"
