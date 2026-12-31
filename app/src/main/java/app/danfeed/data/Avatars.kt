package app.danfeed.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.danfeed.core.DAY
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject

class ArtistLink(val url: String, val label: String, val handle: String?, val active: Boolean)

/** Artists' accounts elsewhere, and their real profile pictures from those. */
class Avatars(private val app: Danfeed) {
    // ------------------------------------------------------------ links, looked up in batches

    private val links = ConcurrentHashMap<String, Deferred<List<ArtistLink>>>()
    private class Batch { val names = ArrayList<String>(); val result = CompletableDeferred<Map<String, List<ArtistLink>>>() }
    private var batch: Batch? = null

    suspend fun links(name: String): List<ArtistLink> = links.getOrPut(name) { app.scope.async { lookUp(name) } }.await()
    private suspend fun lookUp(name: String): List<ArtistLink> {
        if (app.site.ownTags) return try { socialLinks(app.artistUrls(name) ?: emptyList()) } catch (e: IOException) { links.remove(name); failedLookups += name; emptyList() }
        val b = batch ?: Batch().also { new ->
            batch = new
            app.scope.launch {
                delay(150)
                batch = null
                try {
                    val params = new.names.map { "search[name_array][]" to it as Any? } + listOf("limit" to 100, "only" to "id,name,urls[url,is_active]")
                    new.result.complete(app.danbooru.list("/artists", *params.toTypedArray()).associate { a ->
                        a.getString("name") to socialLinks(a.optJSONArray("urls")?.objects()?.map { it.optString("url") to it.optBoolean("is_active") } ?: emptyList())
                    })
                } catch (e: Exception) { new.result.completeExceptionally(e) }
            }
        }
        b.names += name
        return try { b.result.await()[name] ?: emptyList() } catch (e: IOException) { links.remove(name); failedLookups += name; emptyList() }
    }
    private val failedLookups: MutableSet<String> = ConcurrentHashMap.newKeySet()

    // ------------------------------------------------------------ pictures

    private val pictures = ConcurrentHashMap<String, Deferred<ImageBitmap?>>()
    private val slots = Semaphore(3)

    /** Already loaded? Then there's no need to show the initial first. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun ready(name: String): ImageBitmap? = pictures[name]?.takeIf { it.isCompleted && !it.isCancelled && it.getCompletionExceptionOrNull() == null }?.getCompleted()
    suspend fun picture(name: String): ImageBitmap? {
        if (!app.settings.avatars) return null
        return pictures.getOrPut(name) { app.scope.async(Dispatchers.IO) { try { load(name) } catch (e: Exception) { null } } }.await()
    }
    private suspend fun load(name: String): ImageBitmap? {
        app.saved.obj("avatar:$name")?.let { cached ->
            val data = if (cached.isNull("data")) null else cached.optString("data")
            if (System.currentTimeMillis() - cached.optLong("at") < (if (data != null) 30 else 3) * DAY) return data?.let(::decode)
        }
        return slots.withPermit {
            val links = links(name)
            var failed = failedLookups.remove(name)
            var data: String? = null
            for ((site, find) in SOURCES) {
                val handle = links.firstOrNull { it.label == site && it.active && it.handle != null }?.handle ?: continue
                try {
                    val (url, referer) = find(handle)
                    if (!url.isNullOrEmpty() && "no_profile" !in url && "default_profile" !in url) data = shrink(fetch(url, referer))?.takeIf { decode(it) != null }
                } catch (e: Exception) {
                    if (e !is NotThere) failed = true // a hiccup rather than a missing account
                    Log.d("danfeed", "no picture from $site for $name: ${e.message}")
                }
                if (data != null) break
            }
            // Remember "has no picture" only when every site actually answered.
            if (data != null || !failed) app.saved.put("avatar:$name", JSONObject().put("at", System.currentTimeMillis()).put("data", data ?: JSONObject.NULL).toString())
            data?.let(::decode)
        }
    }
    private fun decode(data: String): ImageBitmap? {
        val bytes = Base64.decode(data.substringAfter(','), Base64.DEFAULT)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.takeIf { !isBlank(it) }?.asImageBitmap()
    }
    /** Some accounts have a single flat color for a picture; the initial says more. */
    private fun isBlank(b: Bitmap): Boolean {
        val pixels = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return listOf(16, 8, 0).all { shift -> var low = 255; var high = 0; for (p in pixels) { val v = p shr shift and 255; if (v < low) low = v; if (v > high) high = v }; high - low < 12 }
    }
    private suspend fun shrink(bytes: ByteArray): String? = withContext(Dispatchers.Default) {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        val side = min(size.outWidth, size.outHeight)
        if (side <= 0) return@withContext null
        val full = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit((side / 168).coerceAtLeast(1)) }) ?: return@withContext null
        val s = min(full.width, full.height)
        val small = Bitmap.createScaledBitmap(Bitmap.createBitmap(full, (full.width - s) / 2, (full.height - s) / 2, s, s), 168, 168, true)
        val out = ByteArrayOutputStream()
        @Suppress("DEPRECATION") small.compress(Bitmap.CompressFormat.WEBP, 85, out)
        "data:image/webp;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private class NotThere : IOException("404")
    private suspend fun fetch(url: String, referer: String? = null): ByteArray = runInterruptible(Dispatchers.IO) {
        val address = url.toHttpUrl()
        if (!address.isHttps || address.host !in HOSTS) throw IOException("host not allowed: ${address.host}")
        val request = Request.Builder().url(address).apply { if (referer != null) header("Referer", referer) }.build()
        Http.plain.newBuilder().followRedirects(false).build().newCall(request).execute().use {
            if (it.code == 404) throw NotThere()
            if (it.code != 200) throw IOException("status ${it.code}")
            val body = it.body ?: throw IOException("empty")
            if (body.contentLength() > 8_000_000) throw IOException("too large")
            body.bytes()
        }
    }
    private suspend fun json(url: String) = JSONObject(String(fetch(url)))

    private val SOURCES: List<Pair<String, suspend (String) -> Pair<String?, String?>>> = listOf(
        "Pixiv" to { id -> json("https://www.pixiv.net/ajax/user/$id").getJSONObject("body").optString("imageBig") to "https://www.pixiv.net/" },
        "Bluesky" to { h -> json("https://public.api.bsky.app/xrpc/app.bsky.actor.getProfile?actor=" + URLEncoder.encode(h, "UTF-8")).optString("avatar") to null },
        "DeviantArt" to { h -> h.lowercase().replace('-', '_').let { "https://a.deviantart.net/avatars-big/${it[0]}/${it.getOrElse(1) { '_' }}/$it.jpg" } to null },
        "X / Twitter" to { h -> "https://unavatar.io/x/$h?fallback=false" to null }, // X has no public way to ask
    )
    private companion object {
        val HOSTS = setOf("www.pixiv.net", "i.pximg.net", "public.api.bsky.app", "cdn.bsky.app", "a.deviantart.net", "unavatar.io")
    }
}

private val SITES = listOf(
    "X / Twitter" to "^https?://(?:www\\.)?(?:x|twitter)\\.com/(?!i/|intent)(\\w+)/?$", "Pixiv" to "^https?://www\\.pixiv\\.net/(?:en/)?users/(\\d+)/?$",
    "Bluesky" to "^https?://bsky\\.app/profile/([\\w.:-]+)/?$", "Instagram" to "instagram\\.com/([\\w.]+)", "Tumblr" to "^https?://([\\w-]+)\\.tumblr\\.com",
    "DeviantArt" to "deviantart\\.com/([\\w-]+)", "ArtStation" to "artstation\\.com/([\\w-]+)", "Fanbox" to "fanbox\\.cc", "Fantia" to "fantia\\.jp", "Patreon" to "patreon\\.com",
    "Ko-fi" to "ko-fi\\.com", "Skeb" to "skeb\\.jp", "Weibo" to "weibo\\.(?:com|cn)/", "Xiaohongshu" to "xiaohongshu\\.com/", "YouTube" to "youtube\\.com/",
).map { (name, re) -> name to Regex(re) }
// Alternate id-style addresses of accounts already listed.
private val REDUNDANT = Regex("(?:x|twitter)\\.com/(?:i/user|intent)|pixiv\\.net/stacc|tumblr\\.com/blog/view/t:|bsky\\.app/profile/did:")

fun socialLinks(urls: List<Pair<String, Boolean>>): List<ArtistLink> = urls.filter { (url, _) -> url.startsWith("http") && !REDUNDANT.containsMatchIn(url) }.map { (url, active) ->
    val i = SITES.indexOfFirst { it.second.containsMatchIn(url) }
    val handle = SITES.getOrNull(i)?.second?.find(url)?.groupValues?.getOrNull(1)
    (if (i < 0) 99 else i) to ArtistLink(url, SITES.getOrNull(i)?.first ?: url.substringAfter("://").substringBefore('/').removePrefix("www."), handle, active)
}.sortedWith(compareBy({ !it.second.active }, { it.first })).map { it.second }
