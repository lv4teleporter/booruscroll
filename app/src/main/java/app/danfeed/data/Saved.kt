package app.danfeed.data

import android.content.Context
import app.danfeed.Store
import app.danfeed.core.Doc
import app.danfeed.core.Post
import app.danfeed.core.Signal
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

/** What the app remembers, in the same place and format as the versions before 1.0. Writing never holds up the screen. */
class Saved(context: Context, database: String) {
    private val store = Store(context, database)
    private val pending = ConcurrentHashMap<String, String>()
    private val writer = Executors.newSingleThreadExecutor()

    fun raw(key: String): String? = pending[key].let { if (it == GONE) null else it ?: store.get(key) }
    fun put(key: String, value: String) {
        pending[key] = value
        writer.execute { store.set(key, value); pending.remove(key, value) }
    }
    /** For large values: the text is also put together off the screen's thread. */
    fun putLater(key: String, value: () -> String) = writer.execute { store.set(key, value()) }
    fun delete(key: String) { pending[key] = GONE; writer.execute { store.delete(key); pending.remove(key, GONE) } }
    /** Many at once; returns when they are written. */
    fun putAll(values: Map<String, String>) { writer.submit { store.setAll(values) }.get() }
    fun close() { flush(); writer.shutdown(); store.close() }
    /** Waits until everything so far is written. */
    fun flush() { writer.submit {}.get() }
    private companion object { const val GONE = "\u0000gone" }

    fun list(key: String): JSONArray = try { JSONArray(raw(key) ?: "[]") } catch (e: Exception) { JSONArray() }
    fun obj(key: String): JSONObject? = try { raw(key)?.let(::JSONObject) } catch (e: Exception) { null }
    fun names(key: String): Set<String> = list(key).strings().toCollection(LinkedHashSet())
}

fun Doc.toJson(): JSONObject = JSONObject().put("id", id).put("a", JSONArray(a)).put("ch", JSONArray(ch)).put("co", JSONArray(co)).put("g", JSONArray(g)).put("f", f)
fun toDoc(o: JSONObject): Doc? = try {
    Doc(o.getInt("id"), o.getJSONArray("a").strings(), o.getJSONArray("ch").strings(), o.getJSONArray("co").strings(), o.getJSONArray("g").strings(), o.optInt("f"))
} catch (e: Exception) { null }
/** A whole post, for favorites that are kept in the app. */
fun Post.toJson(): JSONObject = JSONObject().put("id", id).put("at", createdAt).put("score", score).put("favs", favs).put("rating", rating).put("source", source).put("parent", parentId ?: 0)
    .put("ext", ext).put("file", fileUrl ?: "").put("large", largeUrl ?: "").put("w", width).put("h", height).put("tags", JSONArray(tags.toList()))
    .put("a", JSONArray(artists)).put("ch", JSONArray(characters)).put("co", JSONArray(series)).put("g", JSONArray(general)).put("pics", JSONObject(variants))
fun toSavedPost(o: JSONObject): Post? = try {
    Post(o.getInt("id"), o.getLong("at"), o.optInt("score"), o.optInt("favs"), o.getString("rating"), o.optString("source"), o.optInt("parent").takeIf { it > 0 }, 0, o.optString("ext"), 0,
        o.text("file"), o.text("large"), o.optInt("w"), o.optInt("h"), false, false, false, false, o.getJSONArray("tags").strings().toSet(),
        o.getJSONArray("a").strings(), o.getJSONArray("ch").strings(), o.getJSONArray("co").strings(), o.getJSONArray("g").strings(), o.getJSONObject("pics").let { p -> p.keys().asSequence().associateWith { p.getString(it) } })
} catch (e: Exception) { null }
fun List<Signal>.toJson(): String = JSONArray(map { JSONObject().put("doc", it.doc.toJson()).put("w", it.w) }).toString()
fun JSONArray.signals(): List<Signal> = objects().mapNotNull { o -> o.optJSONObject("doc")?.let(::toDoc)?.let { Signal(it, o.optDouble("w", 1.0)) } }
