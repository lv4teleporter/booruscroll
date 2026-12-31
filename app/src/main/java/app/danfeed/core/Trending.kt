package app.danfeed.core

import kotlin.math.sqrt

/** A character or series showing up in more popular posts than it normally would. */
class Trend(val name: String, val kind: Kind, val posts: Int)

private const val MIN_ARTISTS = 3 // fewer is one artist's series, not a trend

/** Names worth looking up total post counts for, most drawn first. */
fun trendCandidates(popular: List<Post>): List<String> = tally(popular).entries.sortedByDescending { it.value.artists.size }.take(100).map { it.key }

private class Tally(val kind: Kind) { val artists = HashSet<String>(); val posts = HashSet<Int>() }
private fun tally(popular: List<Post>): Map<String, Tally> {
    val found = LinkedHashMap<String, Tally>()
    for (p in popular) for ((names, kind) in listOf(p.characters to Kind.CHARACTER, p.series to Kind.SERIES)) for (t in names) {
        if (t == "original" || ',' in t) continue
        found.getOrPut(t) { Tally(kind) }.let { it.posts += p.id; it.artists += p.artist ?: "" }
    }
    return found.filterValues { it.artists.size >= MIN_ARTISTS }
}

/** [totals] is how many posts each name has on the whole site: a big name needs more posts to count as trending. */
fun trending(popular: List<Post>, totals: Map<String, Int>, n: Int = 10): List<Trend> {
    val found = tally(popular)
    val out = ArrayList<Trend>()
    for ((name, t) in found.entries.filter { it.key in totals }.sortedByDescending { it.value.artists.size / sqrt(totals.getValue(it.key) + 2000.0) }) {
        // "ashley (some outfit) (game)" next to "ashley (game)", or a game next to its only trending character, says the same thing twice.
        val repeats = out.any { o -> val a = t.posts; val b = found.getValue(o.name).posts; a.count { it in b } >= .8 * minOf(a.size, b.size) && (t.kind == o.kind || a.size <= b.size * 1.5 && b.size <= a.size * 1.5) }
        if (!repeats) out += Trend(name, t.kind, t.posts.size)
        if (out.size == n) break
    }
    return out
}
