package app.danfeed.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.ln1p
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

private const val TOTAL_POSTS = 11.5e6 // rough size of Danbooru; only used to judge how rare a tag is
const val DAY = 86_400_000L

/** A liked (or disliked) post and how much it counts. */
class Signal(val doc: Doc, val w: Double)

class Taste(val weights: Map<String, Double> = emptyMap(), val artists: Map<String, Double> = emptyMap(), val norm: Double = 1.0)

/** What the reader's taste is made of. The newest count the most, and a bookmark twice as much as a favorite. A post counts once, however it was kept. */
fun signals(favorites: List<Doc>, marked: List<Doc>, likes: List<Signal>): List<Signal> {
    fun fade(i: Int) = 0.3 + 0.7 * 0.5.pow(i / 200.0)
    val marks = marked.mapTo(HashSet()) { it.id }; val known = favorites.mapTo(HashSet(marks)) { it.id }
    return marked.mapIndexed { i, d -> Signal(d, 2 * fade(i)) } + favorites.mapIndexed { i, d -> Signal(d, fade(i)) }.filter { it.doc.id !in marks } + likes.filter { it.doc.id !in known }
}

/** Weight per tag: how much more often it shows up in liked posts than on the site overall. */
fun buildTaste(likes: List<Signal>, dislikes: List<Signal>, tagCounts: Map<String, Int>): Taste {
    val liked = HashMap<String, Double>(); val disliked = HashMap<String, Double>()
    val artists = LinkedHashMap<String, Double>(); val kinds = HashMap<String, Kind>()
    var total = 0.0
    fun HashMap<String, Double>.bump(k: String, w: Double) { this[k] = (this[k] ?: 0.0) + w }
    for (s in likes) {
        total += s.w
        s.doc.eachTag { t, k -> liked.bump(t, s.w); kinds[t] = k }
        for (a in s.doc.a) artists.bump(a, s.w)
    }
    for (s in dislikes) {
        s.doc.eachTag { t, k -> disliked.bump(t, s.w); kinds.putIfAbsent(t, k) }
        for (a in s.doc.a) artists.bump(a, -s.w)
    }
    fun siteShare(t: String) = ((tagCounts[t] ?: 1000) / TOTAL_POSTS).coerceIn(1e-6, 1.0)
    val weights = HashMap<String, Double>()
    for ((t, c) in liked) {
        val share = c / max(total, 1.0)
        val lift = ln(share / siteShare(t))
        if (lift > 0) weights[t] = min(lift, 8.0) * sqrt(share) * (c / (c + 2)) * kinds.getValue(t).weight
    }
    for ((t, d) in disliked) {
        val c = liked[t] ?: 0.0
        val blame = d / (d + 2) * (d * 3 / (d * 3 + c)) // tags you often like take little blame
        weights[t] = (weights[t] ?: 0.0) - 0.12 * -ln(siteShare(t)) * blame
    }
    // Scale so that 1.0 means "about as on-taste as a typical favorite".
    val own = likes.filter { it.w >= 0.3 }.map { rawContent(it.doc, weights) }.sorted()
    return Taste(weights, artists, if (own.isEmpty()) 1.0 else max(own[own.size / 2], 0.05))
}

private fun rawContent(doc: Doc, weights: Map<String, Double>): Double {
    var sum = 0.0; var n = 0
    doc.eachTag { t, _ -> sum += weights[t] ?: 0.0; n++ }
    return sum / sqrt(n + 10.0) // heavily tagged posts shouldn't win just by having more tags
}
fun contentScore(doc: Doc, taste: Taste) = (rawContent(doc, taste.weights) / taste.norm).coerceIn(-2.0, 2.5)

fun artistScore(doc: Doc, taste: Taste, follows: Set<String>): Double {
    var best = 0.0
    for (a in doc.a) {
        if (a in follows) return 1.0
        val c = taste.artists[a] ?: 0.0
        val s = if (c >= 0) min(1.0, ln1p(c) / ln(8.0)) else -min(1.0, -c / 2)
        if (abs(s) > abs(best)) best = s
    }
    return best
}

const val POPULAR = "Popular right now"
const val PEOPLE = "Liked by people with similar taste"
/** From here on a post counts as an old one. The usual searches rarely go back this far. */
const val OLD_YEARS = 4
fun Post.isOld(now: Long = System.currentTimeMillis()) = now - createdAt > OLD_YEARS * 365L * DAY

/** A post in the running for the feed, and why. */
class Item(val post: Post, var jitter: Double = 0.0) {
    val sources = HashSet<String>()
    val reasons = HashMap<String, String>()
    var similar = 0.0 // how much people with similar taste like it
    var explore = false
    var peoplesPick = false // chosen because of them
    val doc get() = post.doc
    /** The source that explains it best. */
    val source: String? get() = listOf("followedTag", "older", "artist").firstOrNull { it in reasons } ?: "people".takeIf { similar > 0.45 && it in reasons } ?: listOf("tags", "people", "popular").firstOrNull { it in reasons }
    val why: String? get() = when {
        "following" in sources -> null
        explore -> "Something different"
        peoplesPick -> PEOPLE
        else -> reasons[source]
    }
}

fun scoreItem(item: Item, taste: Taste, follows: Set<String>, now: Long = System.currentTimeMillis()): Double {
    val age = max(0L, now - item.post.createdAt).toDouble() / DAY
    return contentScore(item.doc, taste) + item.similar + 0.8 * artistScore(item.doc, taste, follows) +
        0.25 * exp(-age / 14) + 0.3 * min(1.0, ln1p(max(0, item.post.score).toDouble()) / ln(300.0)) + item.jitter -
        min(1.5, 0.12 * max(0, item.doc.ch.size - 6)) // crowds match a bit of everything
}

/**
 * Picks n items: the best first, but spaced out. An artist, character, series or reason that was just shown
 * has to wait, and comes sooner only when there is nothing else. Half of the slots are for artists the reader hasn't favorited yet:
 * of every 8, two are for the favorites of people with similar taste, one for any new artist, and one for a popular post outside the usual taste.
 * With [oldEvery], about one in that many is an old post, and never more.
 */
fun mixFeed(pool: Collection<Item>, n: Int, recent: MutableList<Item>, position: Int, isNew: (Item) -> Boolean = { false }, oldEvery: Int = 0, score: (Item) -> Double): List<Item> {
    val left = pool.map { it to score(it) }.toMutableList()
    val new = pool.filterTo(HashSet(), isNew)
    val old = if (oldEvery > 0) pool.filterTo(HashSet()) { it.post.isOld() } else emptySet()
    val out = ArrayList<Item>()
    while (out.size < n && left.isNotEmpty()) {
        val slot = (position + out.size) % 8
        val explore = slot == 7; val people = slot == 1 || slot == 5
        val oldTurn = oldEvery > 0 && (position + out.size) % oldEvery == oldEvery / 2
        val oldLately = oldEvery > 0 && recent.takeLast(oldEvery - 2).any { it.post.isOld() }
        fun soon(item: Item) = repetition(item, recent) + if (oldLately && item in old) 30.0 else 0.0
        var best = -1; var bestScore = Double.NEGATIVE_INFINITY
        left.forEachIndexed { i, (item, base) ->
            var s = base
            if (explore) {
                if ("popular" !in item.sources) return@forEachIndexed
                s = ln1p(max(0, item.post.score).toDouble()) - abs(s)
            }
            if (!explore && slot % 2 == 1 && item in new) s += if (people && "people" in item.sources) 6.0 else if (item.source != "popular") 3.0 else 1.0
            if (oldTurn && !oldLately && item in old && "older" in item.sources) s += 6.0
            s -= soon(item)
            if (s > bestScore) { bestScore = s; best = i }
        }
        if (best < 0) best = left.indices.maxBy { left[it].second - soon(left[it].first) } // no popular post left for the explore slot
        val item = left.removeAt(best).first
        item.explore = explore && "popular" in item.sources
        item.peoplesPick = people && item in new && "people" in item.sources
        out += item
        recent += item
    }
    return out
}

/** How much a post would feel like more of the same. Scores differ by a few points at most, so anything above that is close to a rule. */
private fun repetition(item: Item, recent: List<Item>): Double {
    var sum = 0.0
    val d = item.doc; val why = item.why; val series = d.co.filter { it != "original" }
    for (back in 1..min(15, recent.size)) {
        val before = recent[recent.size - back]; val b = before.doc
        if (d.a.any { it in b.a && it != "banned_artist" }) sum += 10
        if (back <= 10 && d.ch.any { it in b.ch }) sum += 7
        if (back <= 8 && series.any { it in b.co }) sum += if (back <= 2) 4.0 else 1.2
        if (why != null && why == before.why) sum += when (why) { POPULAR -> if (back <= 6) 4.0 else 0.0; PEOPLE -> if (back <= 2) 2.5 else 0.0; else -> if (back <= 10) 6.0 else 0.0 }
        if (back <= 2 && item.source == before.source) sum += 0.8 // not three "You like …" in a row
    }
    return sum
}

/** Keeps a search from filling the feed with one artist or character: only the first few of each go in the running. */
fun spread(posts: List<Post>, perArtist: Int, perCharacter: Int, most: Int): List<Post> {
    val artists = HashMap<String, Int>(); val characters = HashMap<String, Int>()
    return posts.filter { p ->
        val fits = p.artists.none { (artists[it] ?: 0) >= perArtist } && p.characters.none { (characters[it] ?: 0) >= perCharacter }
        if (fits) { p.artists.forEach { artists.merge(it, 1, Int::plus) }; p.characters.forEach { characters.merge(it, 1, Int::plus) } }
        fits
    }.take(most)
}

class Favorite(val id: Long, val user: Int, val post: Int)
class Neighbor(val id: Int) { var overlap = 0.0; var hits = 0; var before: Long? = null; var weight: Double? = null }

/** People who favorited the same (preferably obscure) posts. */
fun findNeighbors(favorites: List<Favorite>, favCount: Map<Int, Int>, me: Int?, n: Int): List<Neighbor> {
    val users = LinkedHashMap<Int, Neighbor>()
    for (f in favorites) {
        if (f.user == me) continue
        val u = users.getOrPut(f.user) { Neighbor(f.user) }
        u.overlap += 1 / ln(3.0 + (favCount[f.post] ?: 0))
        u.hits++
    }
    val all = users.values.sortedByDescending { it.overlap }
    val shared = all.filter { it.hits >= 2 }
    return (if (shared.size >= 5) shared else all).take(n)
}
