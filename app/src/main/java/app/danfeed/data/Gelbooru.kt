package app.danfeed.data

import android.text.Html
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.danfeed.BuildConfig
import app.danfeed.core.Doc
import app.danfeed.core.GELBOORU_NUMBERS
import app.danfeed.core.Post
import app.danfeed.core.SAFEBOORU_NUMBERS
import app.danfeed.core.Tag
import app.danfeed.core.gelbooruIdAt
import app.danfeed.core.gelbooruQuery
import app.danfeed.core.isHidden
import java.io.IOException
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import android.webkit.CookieManager
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Gelbooru's API. It answers only with an account's API key, which the app reads from the account's own options page
 * after logging in. The key stays in the app's private storage and goes to gelbooru.com only.
 * safebooru.org runs the same software, but needs no account; its posts and tags are copies of Danbooru's.
 */
class Gelbooru(private val site: Site, scope: CoroutineScope, private val saved: Saved, private val danbooru: Api, private val dictionary: suspend () -> Map<String, Tag>) : Booru {
    private class Key(val key: String, val user: Int, val requests: Int, val seconds: Int, val blacklist: String)
    @Volatile private var key: Key? = saved.obj("key")?.let { Key(it.optString("key"), it.optInt("user"), it.optInt("requests"), it.optInt("seconds"), it.optString("blacklist")) }?.takeIf { it.key.isNotEmpty() && it.user > 0 }
    override var refused by mutableStateOf(saved.raw("keyRefused") != null); private set
    private val renewing = Mutex()
    private fun refuse(on: Boolean) { if (on != refused) { refused = on; if (on) saved.put("keyRefused", "1") else saved.delete("keyRefused") } }
    /** The key was refused. Maybe the account has another one by now, which can be read if the web login still works. */
    private suspend fun renewed(old: Key): Boolean = renewing.withLock {
        if (key?.key != old.key) return true
        if (refused) return false
        try { askWebsite() } catch (e: IOException) { return false }
        (key?.key != old.key).also { if (!it) refuse(true) }
    }
    private val pace = Pace(scope, 6.0, 2.0).also { p -> key?.let { p.suit(it) } }
    /** The options page says how much this account may ask. Stay a bit below that. */
    private fun Pace.suit(k: Key) {
        if (k.requests <= 0 || k.seconds <= 0) return
        val perSecond = (k.requests * .8 / k.seconds).coerceIn(.2, 4.0)
        set((k.requests * .5).coerceIn(1.0, 12.0), perSecond)
    }

    // ------------------------------------------------------------ account

    private val open = site == Site.SAFEBOORU
    override suspend fun account(): Me {
        if (open) return Me(null, "guest", Int.MAX_VALUE, "")
        try { askWebsite() } catch (e: IOException) { if (key == null) throw e }
        // Logged out on the web? The key still works for reading.
        val k = key ?: return Me(null, "guest", Int.MAX_VALUE, "")
        return Me(k.user, "#${k.user}", Int.MAX_VALUE, k.blacklist)
    }
    /** Reads the options page with the login page's cookies. Without any there is nothing to find. */
    private suspend fun askWebsite() {
        if (CookieManager.getInstance().getCookie(site.base).isNullOrBlank()) return
        val (status, page) = call("${site.base}/index.php?page=account&s=options")
        readOptions(status, page)
    }
    /** The options page, fetched here or by the login page itself. True when it had the account's key. */
    fun readOptions(status: Int, page: String): Boolean {
        val found = CREDENTIALS.find(page)?.destructured
        if (status == 200 && found != null) {
            val (value, user) = found
            val limit = LIMIT.find(page)?.destructured
            val list = BLACKLIST.find(page)?.groupValues?.get(1)?.let { Html.fromHtml(it, Html.FROM_HTML_MODE_LEGACY).toString() } ?: ""
            refuse(false)
            keep(Key(value, user.toInt(), limit?.component1()?.toIntOrNull() ?: 0, limit?.component2()?.toIntOrNull() ?: 0, list.trim().split(Regex("\\s+")).joinToString("\n"))) // one tag per line, as Danbooru has them
        }
        Log.i("danfeed", "login|options page|$status|${page.length} characters|key ${if (found != null) "found" else "not found"}|mentions it: ${"api_key" in page}")
        return status == 200 && found != null
    }
    private fun keep(k: Key) {
        key = k; pace.suit(k)
        saved.put("key", JSONObject().put("key", k.key).put("user", k.user).put("requests", k.requests).put("seconds", k.seconds).put("blacklist", k.blacklist).toString())
    }
    /** From the text Gelbooru shows on the options page, in case it couldn't be read from there. Tries it out before keeping it. */
    suspend fun useKey(text: String): Boolean {
        val (value, user) = CREDENTIALS.find("&" + text.trim().removePrefix("&"))?.destructured ?: return false
        val before = key
        key = Key(value, user.toInt(), 0, 0, before?.blacklist ?: "")
        try { get("s" to "post", "limit" to 1, quiet = false, rush = true, renew = false) } catch (e: ApiError) { key = before; if (e.status == 401 || e.status == 403) return false; throw e } catch (e: IOException) { key = before; throw e }
        refuse(false)
        keep(key!!)
        return true
    }
    override fun forgetSession() {}

    // ------------------------------------------------------------ asking

    private suspend fun get(vararg params: Pair<String, Any?>, quiet: Boolean, rush: Boolean, renew: Boolean = true): Any? = withContext(Dispatchers.Default) {
        for (attempt in 0..1) {
            val k = if (open) null else key ?: throw ApiError("log in to Gelbooru first", 401, null)
            val url = "${site.base}/index.php".toHttpUrl().newBuilder().addQueryParameter("page", "dapi").addQueryParameter("q", "index").addQueryParameter("json", "1")
                .apply { for ((name, v) in params) if (v != null) addQueryParameter(name, v.toString()) }
                .apply { if (k != null) addQueryParameter("api_key", k.key).addQueryParameter("user_id", k.user.toString()) }.build().toString()
            pace.turn(quiet, rush)
            val went = System.currentTimeMillis()
            val (status, body) = call(url)
            Log.i("danfeed", "asked|${site.id} ${params[0].second}|$status|${System.currentTimeMillis() - went} ms")
            if ((status == 429 || status == 503) && attempt == 0) { pace.rest(5000); delay(5000); continue }
            if (status == 401 && k != null && renew && attempt == 0 && renewed(k)) continue
            if (k != null && (status == 401 || status == 403)) throw ApiError("Gelbooru didn’t accept your login. Log in again in Settings", status, null)
            if (status !in 200..299) throw ApiError("${site.title} returned $status", status, null)
            if (body.isBlank()) return@withContext null // how it says "nothing"
            return@withContext try { JSONTokener(body).nextValue() } catch (e: JSONException) { throw ApiError("${site.title} sent an unexpected answer", status, null) }
        }
        error("unreachable")
    }
    private suspend fun call(url: String): Pair<Int, String> = runInterruptible(Dispatchers.IO) {
        try { Http.boorus.newCall(Request.Builder().url(url).build()).execute().use { it.code to (it.body?.string() ?: "") } }
        catch (e: IOException) { throw IOException(e.message?.replace(Regex("api_key=\\w+"), "api_key=…") ?: "no connection") }
    }
    private fun items(answer: Any?, name: String) = ((answer as? JSONObject)?.let { it.optJSONArray(name) ?: it.optJSONObject(name)?.let { one -> JSONArray().put(one) } } ?: answer as? JSONArray)?.objects() ?: emptyList()

    // ------------------------------------------------------------ posts

    @Volatile private var newest: Pair<Long, Int>? = null
    override suspend fun posts(tags: String, limit: Int, page: Any?, quiet: Boolean, rush: Boolean): List<Post> = withContext(Dispatchers.Default) {
        var query = gelbooruQuery(tags, key?.user, safebooru = open) { gelbooruIdAt(it, newest, if (open) SAFEBOORU_NUMBERS else GELBOORU_NUMBERS) }
        if (page is String && page.startsWith("b")) query += " id:<" + page.drop(1) // the posts before that one
        val found = items(get("s" to "post", "tags" to query, "limit" to min(limit, if (open) 200 else 100), "pid" to ((page as? Int ?: 1) - 1).takeIf { it > 0 }, quiet = quiet, rush = rush), "post")
        val words = found.map { Html.fromHtml(it.optString("tags"), Html.FROM_HTML_MODE_LEGACY).toString().split(' ').filter { t -> t.isNotEmpty() } }
        sort(words, quiet)
        val posts = found.mapIndexedNotNull { i, o -> toPost(o, words[i]) }
        posts.maxByOrNull { it.id }?.let { p -> if (p.id > (newest?.second ?: 0)) newest = p.createdAt to p.id }
        posts
    }
    override suspend fun favorites(user: Int, most: Int, quiet: Boolean): List<Doc> {
        val out = ArrayList<Doc>()
        for (page in 1..(most + 99) / 100) {
            val found = posts("fav:$user", 100, page, quiet, rush = !quiet)
            out += found.map { it.doc }
            if (found.size < 100) break
        }
        return out
    }

    override suspend fun favoriteTotal(user: Int): Int? =
        (get("s" to "post", "tags" to "fav:$user", "limit" to 1, quiet = true, rush = false) as? JSONObject)?.optJSONObject("@attributes")?.let { if (it.has("count")) it.optInt("count") else null }

    // ------------------------------------------------------------ tags: a post's come without saying which is the artist

    private val kinds = ConcurrentHashMap<String, Int>().apply { saved.obj("tagKinds")?.let { o -> for (k in o.keys()) put(k, o.optInt(k)) } }
    private lateinit var known: Map<String, Tag>
    private fun kind(tag: String) = known[tag]?.category ?: kinds[tag]
    /** The app's own tag list knows nearly all of them. The rest is looked up only for posts whose artist is still missing. */
    private suspend fun sort(posts: List<List<String>>, quiet: Boolean) {
        if (!::known.isInitialized) known = dictionary()
        val open = posts.filter { p -> p.none { kind(it) == 1 } }.flatMap { p -> p.filter { kind(it) == null } }.distinct()
        if (open.isEmpty()) return
        try {
            coroutineScope { open.take(400).chunked(100).map { async { lookUp(it, quiet) } }.awaitAll() }
            if (kinds.size > 30_000) kinds.clear()
            saved.putLater("tagKinds") { JSONObject(kinds as Map<*, *>).toString() }
        } catch (e: IOException) { Log.w("danfeed", "looking up tags failed: ${e.message}") } // those posts have an unknown artist, then
    }
    private suspend fun lookUp(names: List<String>, quiet: Boolean): Map<String, Int> {
        if (open) { // Danbooru, where these tags come from, knows them best
            val found = danbooru.list("/tags", "search[name_comma]" to names.filter { ',' !in it }.joinToString(","), "limit" to 100, "only" to "name,category,post_count", quiet = quiet, rush = !quiet).associateBy { it.getString("name") }
            for (n in names) kinds[n] = found[n]?.optInt("category")?.takeIf { it in setOf(1, 3, 4, 5) } ?: 0
            return found.mapValues { it.value.optInt("post_count") }
        }
        val found = items(get("s" to "tag", "names" to names.joinToString(" "), "limit" to 100, quiet = quiet, rush = !quiet), "tag")
            .associate { Html.fromHtml(it.optString("name"), Html.FROM_HTML_MODE_LEGACY).toString() to (it.optInt("type") to it.optInt("count")) }
        for (n in names) kinds[n] = found[n]?.first?.takeIf { it in setOf(1, 3, 4, 5) } ?: 0
        return found.mapValues { it.value.second }
    }
    override suspend fun tagCounts(names: List<String>, rough: Boolean, quiet: Boolean): Map<String, Int> {
        if (!::known.isInitialized) known = dictionary()
        if (open && !rough && names.size == 1) ownCount(names[0])?.let { return mapOf(names[0] to it) }
        if (rough) return names.mapNotNull { n -> known[n]?.let { n to it.count } }.toMap()
        return coroutineScope { names.chunked(100).map { async { lookUp(it, quiet) } }.awaitAll() }.fold(emptyMap()) { a, b -> a + b }
    }
    /** How many posts safebooru.org itself has with a tag; it only says so among its suggestions. */
    private suspend fun ownCount(name: String): Int? = withContext(Dispatchers.Default) {
        pace.turn(quiet = false, rush = false)
        val (status, body) = call("${site.base}/autocomplete.php".toHttpUrl().newBuilder().addQueryParameter("q", name).build().toString())
        if (status != 200) null else try { JSONArray(body).objects().firstOrNull { it.optString("value") == name }?.optString("label")?.let { Regex("\\((\\d+)\\)$").find(it)?.groupValues?.get(1)?.toInt() } } catch (e: JSONException) { null }
    }
    override suspend fun autocomplete(text: String): List<Tag> = if (open) danbooru.autocomplete(text) else withContext(Dispatchers.Default) {
        val url = "${site.base}/index.php".toHttpUrl().newBuilder().addQueryParameter("page", "autocomplete2").addQueryParameter("term", text)
            .addQueryParameter("type", "tag_query").addQueryParameter("limit", "10").build().toString()
        pace.turn(quiet = false, rush = true)
        val (status, body) = call(url)
        if (status != 200) return@withContext emptyList()
        try { JSONArray(body).objects() } catch (e: JSONException) { emptyList() }.map {
            Tag(it.optString("value"), when (it.optString("category")) { "artist" -> 1; "copyright" -> 3; "character" -> 4; "metadata" -> 5; else -> 0 }, it.optInt("post_count"))
        }.filter { it.name.isNotEmpty() && !isHidden(it.name, it.category) }
    }

    private fun toPost(o: JSONObject, tags: List<String>): Post? = try {
        val file = o.text("file_url"); val sample = o.text("sample_url"); val small = o.text("preview_url")
        val ext = (o.text("image") ?: file ?: "").substringAfterLast('.', "").substringBefore('?').lowercase()
        val picture = ext in setOf("jpg", "jpeg", "png", "webp", "gif", "avif")
        val sorted = tags.groupBy { kind(it) ?: 0 }
        val score = o.optInt("score")
        Post(
            o.getInt("id"), OffsetDateTime.parse(o.getString("created_at"), TIME).toInstant().toEpochMilli(), score, score, // it doesn't tell how many favorites
            o.optString("rating").take(1).let { if (it in setOf("g", "s", "q", "e")) it else "e" }, o.text("source") ?: "", o.optInt("parent_id").takeIf { it > 0 }, o.optInt("creator_id"),
            if (ext == "jpeg") "jpg" else ext, 0, file, sample?.takeIf { picture } ?: file, o.optInt("width"), o.optInt("height"),
            o.optString("status") == "deleted", false, o.optString("status") == "pending", o.optString("status") == "flagged",
            tags.toSet(), sorted[1] ?: emptyList(), sorted[4] ?: emptyList(), sorted[3] ?: emptyList(), sorted[0] ?: emptyList(),
            listOfNotNull((if (picture) sample ?: file else null)?.let { "sample" to it }, small?.let { "360x360" to it }).toMap(),
        )
    } catch (e: Exception) { null }
    private fun JSONObject.text(name: String) = if (isNull(name)) null else optString(name).takeIf { it.isNotEmpty() }

    // ------------------------------------------------------------ favorites

    /** The same addresses the site's own buttons use, with the login from its web pages. */
    override suspend fun favorite(post: Int, on: Boolean): Int {
        if (open) return 200 // those stay in the app
        if (BuildConfig.BUILD_TYPE == "preview" && !Site.GELBOORU.base.startsWith("http://localhost")) return 200 // the test version never changes anything on a real account
        pace.turn(quiet = false, rush = false)
        if (on) {
            val (status, answer) = call("${site.base}/public/addfav.php?id=$post")
            return if (status == 200 && answer.trim() == "2") 401.also { refuse(true) } else status // 1: it already was one; 2: not logged in
        }
        val (status, page) = call("${site.base}/index.php?page=favorites&s=delete&id=$post")
        return if (status == 200 && "name=\"pass\"" in page) 401.also { refuse(true) } else status // the login page came back
    }

    private companion object {
        val CREDENTIALS = Regex("&(?:amp;)?api_key=(\\w{16,})&(?:amp;)?user_id=(\\d+)")
        val LIMIT = Regex("limit of <b>(\\d+)</b> requests every <b>(\\d+)</b>")
        val BLACKLIST = Regex("<textarea[^>]* name=\"tags\"[^>]*>([^<]*)</textarea>")
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE MMM dd HH:mm:ss Z yyyy", Locale.US)
    }
}
