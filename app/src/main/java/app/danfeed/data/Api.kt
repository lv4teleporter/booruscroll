package app.danfeed.data

import android.webkit.CookieManager
import app.danfeed.BuildConfig
import app.danfeed.core.Doc
import app.danfeed.core.Post
import app.danfeed.core.Tag
import app.danfeed.core.isHidden
import java.io.IOException
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

class ApiError(message: String, val status: Int, val kind: String?) : IOException(message)

/** The login sessions of the web pages, shared with the app's own requests to those same sites (and nowhere else). */
private object SessionCookies : CookieJar {
    private val hosts = Site.entries.map { it.base.toHttpUrl().host }.toSet()
    override fun loadForRequest(url: HttpUrl): List<Cookie> =
        if (url.host !in hosts) emptyList()
        else CookieManager.getInstance().getCookie(url.toString())?.split(';')?.mapNotNull { Cookie.parse(url, it.trim()) } ?: emptyList()
    /** Answers to requests from before logging out mustn't bring the login back. */
    private val deaf = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** Ends the login on this phone. */
    fun forget(site: Site) {
        val url = site.base.toHttpUrl(); val jar = CookieManager.getInstance()
        deaf[url.host] = System.currentTimeMillis() + 35_000 // longer than any request takes
        val domains = listOf("", "; Domain=${url.host}") + listOfNotNull(url.topPrivateDomain()?.takeIf { it != url.host }?.let { "; Domain=$it" })
        fun names() = jar.getCookie(site.base)?.split(';')?.map { it.substringBefore('=').trim() }?.filter { it.isNotEmpty() } ?: emptyList()
        for (name in names()) for (d in domains) jar.setCookie(site.base, "$name=; Max-Age=0; Path=/$d" + if (url.isHttps) "; Secure" else "")
        jar.flush()
        android.util.Log.i("danfeed", "login|logged out of ${site.id}|cookies left: ${names().joinToString(" ")}")
    }
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (System.currentTimeMillis() < (deaf[url.host] ?: 0)) return
        // Gelbooru's belong to the login page alone: a session begun by the app's own requests could get in its way.
        if (url.host in hosts && url.host != Site.GELBOORU.base.toHttpUrl().host) cookies.forEach { CookieManager.getInstance().setCookie(url.toString(), it.toString()) }
    }
}

object Http {
    const val AGENT = "Danfeed/" + BuildConfig.VERSION_NAME
    /** Gelbooru's picture servers answer only requests that say they come from its pages. */
    fun referer(host: String?) = if (host == "gelbooru.com" || host?.endsWith(".gelbooru.com") == true) "https://gelbooru.com/" else null
    private val base = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { it.proceed(it.request().newBuilder().header("User-Agent", AGENT).apply { referer(it.request().url.host)?.let { r -> header("Referer", r) } }.build()) }.build()
    /** For pictures and other sites: no cookies. */
    val plain = base
    fun forgetLogin(site: Site) = SessionCookies.forget(site)
    val boorus = base.newBuilder().cookieJar(SessionCookies).build()
}

/** Danbooru's API (and the basics of e621's, which grew from it), kept within what it asks of clients: about four requests a second, with short bursts (it allows ten). */
class Api(scope: CoroutineScope, private val site: Site = Site.DANBOORU, private val pace: Pace = Pace(scope, 16.0, 4.0)) : Booru {
    /** Preview builds only: whose public favorites to use. */
    var previewUser: Int? = null

    suspend fun get(path: String, vararg params: Pair<String, Any?>, quiet: Boolean = false, rush: Boolean = false): Any = withContext(Dispatchers.Default) { // reading the answer is work, too
        val url = "${site.base}$path.json".toHttpUrl().newBuilder().apply { for ((k, v) in params) if (v != null) addQueryParameter(k, v.toString()) }.build()
        for (attempt in 0..1) {
            pace.turn(quiet, rush)
            val went = System.currentTimeMillis()
            val (status, body) = call(Request.Builder().url(url).build())
            android.util.Log.i("danfeed", "asked|${if (site == Site.DANBOORU) "" else site.id + " "}${path}|$status|${System.currentTimeMillis() - went} ms")
            if ((status == 429 || status == 503) && attempt == 0) { pace.rest(5000); delay(5000); continue }
            val json = try { JSONTokener(body).nextValue() } catch (e: JSONException) { null }
            if (status !in 200..299 || json == null) {
                val error = json as? JSONObject
                throw ApiError(error?.optString("message")?.takeIf { it.isNotEmpty() } ?: "${site.title} returned $status", status, error?.optString("error"))
            }
            return@withContext json
        }
        error("unreachable")
    }
    suspend fun list(path: String, vararg params: Pair<String, Any?>, quiet: Boolean = false, rush: Boolean = false) = (get(path, *params, quiet = quiet, rush = rush) as? JSONArray)?.objects() ?: emptyList()
    suspend fun one(path: String, vararg params: Pair<String, Any?>) = get(path, *params) as? JSONObject ?: throw ApiError("${site.title} sent an unexpected answer", 200, null)

    override suspend fun posts(tags: String, limit: Int, page: Any?, quiet: Boolean, rush: Boolean): List<Post> = withContext(Dispatchers.Default) {
        list("/posts", "tags" to tags, "limit" to limit, "page" to page, "only" to POST_FIELDS, quiet = quiet, rush = rush).mapNotNull(::toPost)
    }

    suspend fun postsById(ids: List<Int>, quiet: Boolean = false, also: String = "", rush: Boolean = false): List<Post> {
        val found = coroutineScope { ids.chunked(200).map { async { posts("id:" + it.joinToString(",") + " " + also, 200, quiet = quiet, rush = rush) } }.awaitAll() }.flatten().associateBy { it.id }
        return ids.mapNotNull { found[it] }
    }

    private var csrf: String? = null
    /** A change to the account. Danbooru wants a token from one of its own pages along with the session. */
    suspend fun write(method: String, path: String, form: Map<String, String> = emptyMap()): Int {
        if (BuildConfig.BUILD_TYPE == "preview") return 200 // the test version never changes anything on an account
        for (attempt in 0..1) {
            if (site != Site.DANBOORU) pace.turn(quiet = false, rush = false)
            val token = csrf ?: call(Request.Builder().url(site.base + if (site == Site.DANBOORU) "/login" else "/users/new").build()).second
                .let { Regex("name=\"csrf-token\" content=\"([^\"]+)\"").find(it)?.groupValues?.get(1) ?: throw IOException("no session token") }.also { csrf = it }
            val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
            val (status, answer) = call(Request.Builder().url("${site.base}$path").method(method, body)
                .header("X-CSRF-Token", token.replace("&#43;", "+").replace("&#x2B;", "+")).header("Accept", "application/json").build())
            if (status == 403 && ("InvalidAuthenticityToken" in answer || site != Site.DANBOORU) && attempt == 0) { csrf = null; continue }
            return status
        }
        error("unreachable")
    }
    override fun forgetSession() { csrf = null }

    override suspend fun account(): Me {
        val p = one("/profile"); val preview = previewUser
        return Me(preview ?: p.optInt("id").takeIf { !p.isNull("id") && it > 0 },
            if (preview != null) one("/users/$preview", "only" to "name").getString("name") else p.optString("name"),
            if (p.isNull("tag_query_limit")) Int.MAX_VALUE else p.optInt("tag_query_limit", 2), if (p.isNull("blacklisted_tags")) "" else p.optString("blacklisted_tags"))
    }
    override suspend fun favorites(user: Int, most: Int, quiet: Boolean): List<Doc> {
        val favs = list("/favorites", "search[user_id]" to user, "limit" to most, "only" to "id,post_id", quiet = quiet)
        return postsById(favs.map { it.getInt("post_id") }, quiet).map { it.doc }
    }
    override suspend fun favoriteTotal(user: Int): Int? = if (previewUser != null) one("/counts/posts", "tags" to "fav:" + one("/users/$user", "only" to "name").getString("name")).optJSONObject("counts")?.optInt("posts")
        else one("/profile", "only" to "id,favorite_count").let { if (it.optInt("id") != user || it.isNull("favorite_count")) null else it.optInt("favorite_count") }
    override suspend fun tagCounts(names: List<String>, rough: Boolean, quiet: Boolean): Map<String, Int> = coroutineScope {
        names.filter { ',' !in it }.chunked(100).map { async { list("/tags", "search[name_comma]" to it.joinToString(","), "limit" to 100, "only" to "name,post_count", quiet = quiet) } }.awaitAll()
    }.flatten().associate { it.getString("name") to it.getInt("post_count") }
    override suspend fun favorite(post: Int, on: Boolean): Int {
        val status = if (on) write("POST", "/favorites.json?post_id=$post") else write("DELETE", "/favorites/$post.json")
        return if ((status == 404 && !on) || (status == 422 && on)) 200 else status // it was like that already
    }
    /** Newer and rarer tags than the app's own list has. */
    override suspend fun autocomplete(text: String): List<Tag> =
        list("/autocomplete", "search[query]" to text, "search[type]" to "tag_query", "limit" to 10)
            .filter { it.has("category") && !it.isNull("category") && !isHidden(it.getString("value"), it.getInt("category")) }
            .map { Tag(it.getString("value"), it.getInt("category"), it.optInt("post_count")) }

    private suspend fun call(request: Request): Pair<Int, String> = runInterruptible(Dispatchers.IO) {
        Http.boorus.newCall(request).execute().use { it.code to (it.body?.string() ?: "") }
    }
}

private const val POST_FIELDS = "id,created_at,score,fav_count,rating,source,parent_id,uploader_id,file_ext,file_size,file_url,large_file_url," +
    "image_width,image_height,is_deleted,is_banned,is_pending,is_flagged,tag_string,tag_string_artist,tag_string_character," +
    "tag_string_copyright,tag_string_general,media_asset[variants]"

fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }
fun JSONObject.text(key: String) = if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
private fun JSONObject.words(key: String) = text(key)?.split(' ')?.filter { it.isNotEmpty() } ?: emptyList()

private fun toPost(o: JSONObject): Post? = try {
    Post(
        o.getInt("id"), OffsetDateTime.parse(o.getString("created_at")).toInstant().toEpochMilli(), o.optInt("score"), o.optInt("fav_count"),
        o.optString("rating"), o.text("source") ?: "", o.text("parent_id")?.toIntOrNull(), o.optInt("uploader_id"), o.optString("file_ext"),
        o.optLong("file_size"), o.text("file_url"), o.text("large_file_url"), o.optInt("image_width"), o.optInt("image_height"),
        o.optBoolean("is_deleted"), o.optBoolean("is_banned"), o.optBoolean("is_pending"), o.optBoolean("is_flagged"),
        o.words("tag_string").toSet(), o.words("tag_string_artist"), o.words("tag_string_character"), o.words("tag_string_copyright"), o.words("tag_string_general"),
        o.optJSONObject("media_asset")?.optJSONArray("variants")?.objects()?.mapNotNull { v -> v.text("url")?.let { v.optString("type") to it } }?.toMap() ?: emptyMap(),
    )
} catch (e: Exception) { null }
