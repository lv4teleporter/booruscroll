package app.danfeed.data

import app.danfeed.core.Doc
import app.danfeed.core.Post
import app.danfeed.core.Tag
import app.danfeed.core.e621Query
import app.danfeed.core.isHidden
import app.danfeed.core.realArtists
import java.time.OffsetDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** e621's API. It asks for no more than one request a second, so everything here goes one at a time. */
class E621(scope: CoroutineScope) : Booru {
    private val api = Api(scope, Site.E621, Pace(scope, 1.0, 1.0))

    override suspend fun account(): Me {
        val p = api.one("/users/me")
        val id = p.optInt("id").takeIf { !p.isNull("id") && it > 0 }
        return Me(id, if (id == null) "guest" else p.optString("name"), TAG_LIMIT, if (id == null) "" else p.text("blacklisted_tags") ?: "")
    }
    override suspend fun posts(tags: String, limit: Int, page: Any?, quiet: Boolean, rush: Boolean): List<Post> = withContext(Dispatchers.Default) {
        // Its favorites have a page of their own, in the order they were added.
        val found = if (tags.startsWith("ordfav:")) api.list("/favorites", "limit" to limit, "page" to page, "mode" to "extended", quiet = quiet, rush = rush)
            else api.list("/posts", "tags" to e621Query(tags), "limit" to limit, "page" to page, "mode" to "extended", quiet = quiet, rush = rush)
        found.mapNotNull(::toPost)
    }
    override suspend fun favorites(user: Int, most: Int, quiet: Boolean): List<Doc> {
        val out = ArrayList<Doc>()
        for (page in 1..(most + 299) / 300) {
            val found = api.list("/favorites", "user_id" to user, "limit" to 300, "page" to page, "mode" to "extended", quiet = quiet, rush = !quiet)
            out += found.mapNotNull(::toPost).map { it.doc }
            if (found.size < 300) break
        }
        return out
    }
    override suspend fun favoriteTotal(user: Int): Int? = api.one("/users/me").let { if (it.optInt("id") != user || it.isNull("favorite_count")) null else it.optInt("favorite_count") }
    override suspend fun tagCounts(names: List<String>, rough: Boolean, quiet: Boolean): Map<String, Int> {
        val out = HashMap<String, Int>()
        for (part in names.filter { ',' !in it }.take(if (rough) 450 else 150).chunked(150))
            for (t in api.list("/tags", "search[name]" to part.joinToString(","), "limit" to 150, quiet = quiet)) out[t.getString("name")] = t.optInt("post_count")
        return out
    }
    override suspend fun favorite(post: Int, on: Boolean): Int {
        val status = if (on) api.write("POST", "/favorites.json?post_id=$post") else api.write("DELETE", "/favorites/$post.json")
        return if (status == 422) 200 else status // it was like that already
    }
    override suspend fun autocomplete(text: String): List<Tag> = if (text.length < 3) emptyList() else
        api.list("/tags/autocomplete", "search[name_matches]" to text, "expiry" to 7, rush = true).map { Tag(it.getString("name"), category(it.optInt("category")), it.optInt("post_count")) }.filter { !isHidden(it.name, it.category) }.sortedByDescending { it.count }
    override fun forgetSession() = api.forgetSession()

    /** An artist's pages elsewhere. */
    suspend fun artistUrls(name: String): List<Pair<String, Boolean>> = api.list("/artists", "search[name]" to name, "limit" to 1, quiet = true).firstOrNull()
        ?.optJSONArray("urls")?.objects()?.map { it.optString("url") to it.optBoolean("is_active", true) } ?: emptyList()

    private fun category(theirs: Int) = when (theirs) { 1, 3, 4 -> theirs; 5 -> 2; 7 -> 5; else -> 0 }

    private fun toPost(o: JSONObject): Post? = try {
        val files = o.getJSONObject("files"); val meta = files.getJSONObject("meta"); val original = files.optJSONObject("original")
        val video = files.optJSONObject("video"); val stats = o.optJSONObject("stats"); val flags = o.optJSONObject("flags")
        val tags = o.getJSONObject("tags"); fun of(kind: String) = tags.optJSONArray(kind)?.strings() ?: emptyList()
        val ext = meta.optString("ext"); val moving = ext == "webm" || ext == "mp4"
        val sample = files.optJSONObject("sample")?.text("jpg"); val small = files.optJSONObject("preview")?.text("jpg")
        // Videos come in lighter versions, too.
        val file = (if (moving) video?.optJSONObject("samples")?.optJSONObject("720p")?.text("url") ?: video?.optJSONObject("variants")?.optJSONObject("mp4")?.text("url") else null) ?: original?.text("url")
        val general = of("species") + of("general")
        if (ext == "swf") null else Post(
            o.getInt("id"), OffsetDateTime.parse(o.getString("created_at")).toInstant().toEpochMilli(), stats?.optJSONObject("score")?.optInt("total") ?: 0, stats?.optInt("fav_count") ?: 0,
            o.optString("rating").let { if (it == "s") "g" else if (it == "q") "q" else "e" }, o.optJSONArray("sources")?.strings()?.firstOrNull { it.startsWith("http") } ?: "",
            o.optJSONObject("relationships")?.let { if (it.isNull("parent_id")) null else it.optInt("parent_id") }?.takeIf { it > 0 }, o.optInt("uploader_id"),
            ext, meta.optLong("size"), file, sample ?: file, original?.optInt("width") ?: 0, original?.optInt("height") ?: 0,
            flags?.optBoolean("deleted") == true, false, flags?.optBoolean("pending") == true, flags?.optBoolean("flagged") == true,
            tags.keys().asSequence().flatMap { of(it) }.toSet(), realArtists(of("artist")), of("character"), of("copyright"), general,
            listOfNotNull((sample ?: file.takeIf { !moving })?.let { "sample" to it }, small?.let { "360x360" to it }).toMap(),
        )
    } catch (e: Exception) { null }

    private companion object { const val TAG_LIMIT = 40 }
}
