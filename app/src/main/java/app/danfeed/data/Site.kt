package app.danfeed.data

import android.net.Uri
import app.danfeed.BuildConfig
import app.danfeed.core.Doc
import app.danfeed.core.Post
import app.danfeed.core.Tag

/** The sites a feed can come from. Each keeps its own favorites, history and follows, because post numbers mean something else on each. */
enum class Site(
    val id: String, val title: String, val base: String, val database: String,
    val goodScore: Int,         // what a decent post reaches; people vote much less on some sites
    val orSize: Int,            // how many names one search may choose between
    val needsLogin: Boolean = false,      // to read posts at all
    val sharesFavorites: Boolean = false, // tells who favorited what, for "people with similar taste"
    val editsBlacklist: Boolean = false,
    val localHearts: Boolean = false,     // no account: favorites stay in the app
    val safeOnly: Boolean = false,
    val ownTags: Boolean = false,         // its artists and tags aren't the ones Danbooru has
) {
    DANBOORU("danbooru", "Danbooru", "https://danbooru.donmai.us", "feed.db", 10, 80, sharesFavorites = true, editsBlacklist = true),
    GELBOORU("gelbooru", "Gelbooru", BuildConfig.GELBOORU, "gelbooru.db", 3, 20, needsLogin = true),
    SAFEBOORU("safebooru", "Safebooru", "https://safebooru.org", "safebooru.db", 2, 20, localHearts = true, safeOnly = true),
    E621("e621", "e621", "https://e621.net", "e621.db", 50, 20, ownTags = true);

    /** Danbooru's relatives and Gelbooru's have different addresses. */
    private val rails get() = this == DANBOORU || this == E621
    val popularToday get() = if (rails) "age:<1d order:score" else "age:<2d order:score"
    val loginUrl get() = when (this) { DANBOORU -> "$base/login"; GELBOORU -> "$base/index.php?page=account&s=login&code=00"; E621 -> "$base/session/new"; SAFEBOORU -> null }
    val signUpUrl get() = when (this) { SAFEBOORU -> null; GELBOORU -> "$base/index.php?page=account&s=reg"; else -> "$base/users/new" }
    /** Gelbooru's sign-up page came without its form in anything but a real browser (December 2026). */
    val signUpOutside get() = this == GELBOORU
    /** Where Gelbooru shows the account's API key. */
    val keyUrl get() = "$base/index.php?page=account&s=options"
    /** Where the account's blacklist is changed on the site. */
    val accountUrl get() = when (this) { DANBOORU -> "$base/profile"; E621 -> "$base/users/settings"; else -> keyUrl }
    fun postUrl(id: Int) = if (rails) "$base/posts/$id" else "$base/index.php?page=post&s=view&id=$id"
    fun searchUrl(tags: String) = (if (rails) "$base/posts?tags=" else "$base/index.php?page=post&s=list&tags=") + Uri.encode(tags)
    fun wikiUrl(tag: String) = when (this) { DANBOORU -> "$base/wiki_pages/"; E621 -> "$base/wiki_pages/show_or_new?title="; else -> "$base/index.php?page=wiki&s=list&search=" } + Uri.encode(tag)
    /** The chosen ratings, as far as this site has them. e621 has a single safe one, which counts as General here. */
    fun ratings(chosen: Set<String>) = when { safeOnly -> setOf("g", "s"); this == E621 && "s" in chosen -> chosen + "g"; else -> chosen }

    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } }
}

/** What the feed needs from a site. Searches are written the way Danbooru has them. */
interface Booru {
    /** The login that is saved doesn't work any more. */
    val refused: Boolean get() = false
    /** Who is logged in, asked anew. */
    suspend fun account(): Me
    suspend fun posts(tags: String, limit: Int = 60, page: Any? = null, quiet: Boolean = false, rush: Boolean = false): List<Post>
    /** The account's favorites, newest first. */
    suspend fun favorites(user: Int, most: Int, quiet: Boolean): List<Doc>
    /** How many favorites the account has in all; null if the site doesn't tell. */
    suspend fun favoriteTotal(user: Int): Int? = null
    /** How many posts these tags have. [rough] is good enough for judging how rare something is. */
    suspend fun tagCounts(names: List<String>, rough: Boolean = false, quiet: Boolean = false): Map<String, Int>
    /** Adds or removes a favorite; returns an HTTP status. */
    suspend fun favorite(post: Int, on: Boolean): Int
    suspend fun autocomplete(text: String): List<Tag>
    fun forgetSession()
}
