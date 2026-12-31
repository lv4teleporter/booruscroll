package app.danfeed.core

/** A post, as much of it as the app uses. */
class Post(
    val id: Int, val createdAt: Long, val score: Int, val favs: Int, val rating: String, val source: String,
    val parentId: Int?, val uploaderId: Int, val ext: String, val fileSize: Long, val fileUrl: String?, val largeUrl: String?,
    val width: Int, val height: Int, val isDeleted: Boolean, val isBanned: Boolean, val isPending: Boolean, val isFlagged: Boolean,
    val tags: Set<String>, val artists: List<String>, val characters: List<String>, val series: List<String>, val general: List<String>,
    val variants: Map<String, String>,
) {
    val isNsfw get() = rating == "q" || rating == "e"
    val family get() = parentId ?: id
    val artist get() = artists.firstOrNull { it != "banned_artist" }
    val ratio get() = if (width > 0 && height > 0) width.toFloat() / height else 1f
    val videoUrl get() = when (ext) { "mp4", "webm" -> fileUrl; "zip" -> largeUrl; else -> null }
    val poster get() = variants["720x720"] ?: variants["360x360"]
    /** The picture for the feed: 850px wide, or the animation itself. */
    val picture get() = if (ext == "gif") fileUrl else variants["sample"] ?: largeUrl ?: poster
    /** Tags about the file and not the picture, such as "highres". */
    val meta get() = tags - artists.toSet() - characters.toSet() - series.toSet() - general.toSet()
    val doc by lazy { Doc(id, artists, characters, series, general, favs) }
}

private val PIXIV_FILE = Regex("^https?://i(?:mg)?\\d*\\.(?:pximg|pixiv)\\.net/(?!novel|user-profile)(?:.+/)?img(?:\\d+|-original|-master|-zip-ugoira)?/(?:.+/)?(\\d+)(?:_(?:big_)?(?:p|ugoira)\\d\\w*|_[ms])?\\.\\w+(?:\\?.*)?$")
/** Where a source link should lead. Pixiv refuses to show its picture files to visitors, but their names tell which page they are from. */
fun sourcePage(source: String) = PIXIV_FILE.find(source)?.let { "https://www.pixiv.net/artworks/" + it.groupValues[1] } ?: source

/** Compact form of a post, used for the taste profile. */
class Doc(val id: Int, val a: List<String>, val ch: List<String>, val co: List<String>, val g: List<String>, val f: Int) {
    inline fun eachTag(use: (String, Kind) -> Unit) {
        for (t in ch) use(t, Kind.CHARACTER)
        for (t in co) use(t, Kind.SERIES)
        for (t in g) use(t, Kind.GENERAL)
    }
}
enum class Kind(val weight: Double) { CHARACTER(1.2), SERIES(0.8), GENERAL(1.0) }

fun pretty(tag: String) = tag.replace('_', ' ')
fun artistName(tag: String) = pretty(tag).replace(Regex(" \\([^)]*\\)$"), "")

// Never shown, whatever the settings are.
val ALWAYS_EXCLUDED = setOf("loli", "shota", "toddlercon", "cub")
// Never shown when the post is Questionable or Explicit.
val EXCLUDED_WHEN_NSFW = setOf("child", "female_child", "male_child", "toddler", "baby", "aged_down",
    "young", "infant", "underage", "adolescent", "teenager", "young_anthro", "young_feral", "young_human", "young_humanoid") // e621's words for it

fun isExcluded(post: Post) = post.tags.any { it in ALWAYS_EXCLUDED || (post.isNsfw && it in EXCLUDED_WHEN_NSFW) }

fun isAllowed(post: Post, ratings: Set<String>, mutes: Set<String>, blacklist: List<Rule>) =
    post.fileUrl != null && !post.isDeleted && !post.isBanned && post.rating in ratings
        && !isExcluded(post) && post.tags.none { it in mutes } && !isBlacklisted(post, blacklist)

/** One line of a Danbooru blacklist: all plain terms must match, no "-" term may, and one "~" term must if there are any. */
class Rule(val all: List<String>, val none: List<String>, val any: List<String>)

fun parseBlacklist(text: String): List<Rule> = text.lowercase().lines()
    .map { it.replace(Regex("(^|\\s)#.*$"), "").trim() }.filter { it.isNotEmpty() }
    .map { line ->
        val (minus, rest) = line.split(Regex("\\s+")).partition { it.length > 1 && it[0] == '-' }
        val (tilde, plain) = rest.partition { it.length > 1 && it[0] == '~' }
        Rule(plain, minus.map { it.drop(1) }, tilde.map { it.drop(1) })
    }

private val META = Regex("(rating|score|user|uploaderid|status|favcount|id|is|filetype):(.+)")
private val COMPARE = Regex("(<=|>=|<|>)?(-?\\d+)")

private fun matches(term: String, post: Post): Boolean {
    META.matchEntire(term)?.destructured?.let { (key, value) ->
        when (key) {
            "rating" -> return value.split(',').any { it.take(1) == post.rating }
            "uploaderid" -> return value.toIntOrNull() == post.uploaderId
            "filetype" -> return post.ext in value.split(',')
            "status", "is" -> return when (value) { "deleted" -> post.isDeleted; "banned" -> post.isBanned; "pending" -> post.isPending; "flagged" -> post.isFlagged; else -> false }
            "user" -> return false // the API gives only an uploader id
        }
        val actual = when (key) { "score" -> post.score; "favcount" -> post.favs; else -> post.id }.toLong()
        val (op, number) = COMPARE.matchEntire(value)?.destructured ?: return false
        val x = number.toLongOrNull() ?: return false
        return when (op) { "<" -> actual < x; ">" -> actual > x; "<=" -> actual <= x; ">=" -> actual >= x; else -> actual == x }
    }
    if ('*' in term) {
        val re = Regex(term.split('*').joinToString(".*") { Regex.escape(it) })
        return post.tags.any { re.matches(it) }
    }
    return term in post.tags
}

fun isBlacklisted(post: Post, rules: List<Rule>) = rules.any { r ->
    (r.all.isNotEmpty() || r.any.isNotEmpty() || r.none.isNotEmpty())
        && r.all.all { matches(it, post) } && r.none.none { matches(it, post) }
        && (r.any.isEmpty() || r.any.any { matches(it, post) })
}

fun onBlacklist(text: String, tag: String) = text.lines().any { it.trim().equals(tag, ignoreCase = true) }

/** Adds or removes a rule that is just this tag. Every other line stays exactly as it was. */
fun editBlacklist(text: String, tag: String, on: Boolean): String = when {
    !on -> text.lines().filterNot { it.trim().equals(tag, ignoreCase = true) }.joinToString("\n")
    onBlacklist(text, tag) -> text
    text.isBlank() -> tag
    else -> text.lines().joinToString("\n") + "\n" + tag
}
