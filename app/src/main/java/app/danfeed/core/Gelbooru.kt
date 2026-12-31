package app.danfeed.core

import java.time.LocalDate
import java.time.ZoneOffset

// Gelbooru can't search by date, but its post numbers only go up. These are the first posts of some days.
val GELBOORU_NUMBERS = numbers("2007-07-01" to 1, "2009-05-10" to 499_813, "2012-04-23" to 1_499_984, "2016-01-04" to 2_999_957, "2018-11-25" to 4_499_993,
    "2021-04-02" to 6_000_000, "2022-12-06" to 8_000_000, "2024-05-04" to 9_999_998, "2025-05-26" to 11_999_997, "2026-05-04" to 14_000_000, "2026-12-30" to 15_601_900)
/** The same for safebooru.org, which runs the same software. */
val SAFEBOORU_NUMBERS = numbers("2010-01-29" to 1, "2010-10-21" to 500_000, "2013-03-22" to 1_000_000, "2015-05-25" to 1_500_000, "2016-11-18" to 2_000_000, "2018-04-03" to 2_500_000,
    "2020-02-03" to 3_000_000, "2021-06-05" to 3_500_000, "2022-05-10" to 4_000_000, "2023-08-29" to 4_500_000, "2024-06-16" to 5_000_000, "2025-01-22" to 5_500_000,
    "2025-08-13" to 6_000_000, "2026-02-23" to 6_500_000, "2026-07-28" to 7_000_000, "2026-12-30" to 7_477_000)
private fun numbers(vararg days: Pair<String, Int>) = days.map { (day, id) -> LocalDate.parse(day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() to id }

/** About which number posts had at that moment. [newest] is the latest post seen so far, with its time, if there is one. */
fun gelbooruIdAt(time: Long, newest: Pair<Long, Int>? = null, numbers: List<Pair<Long, Int>> = GELBOORU_NUMBERS): Int {
    val points = numbers + listOfNotNull(newest?.takeIf { it.first > numbers.last().first && it.second > numbers.last().second })
    val i = points.indexOfLast { it.first <= time }
    if (i < 0) return 1
    val (a, b) = if (i == points.lastIndex) points[i - 1] to points[i] else points[i] to points[i + 1] // past the end: as fast as lately
    return (a.second + (time - a.first).toDouble() / (b.first - a.first) * (b.second - a.second)).toInt()
}

private val AGE = Regex("age:([<>])(\\d+)(d|w|mo|y)")
private val DAYS = mapOf("d" to 1, "w" to 7, "mo" to 30, "y" to 365)
private val RATINGS = linkedMapOf("g" to "general", "s" to "sensitive", "q" to "questionable", "e" to "explicit")

/** The feed writes its searches the way Danbooru has them; this says the same to Gelbooru. [safebooru]: no ratings, and ( ) instead of { }. */
fun gelbooruQuery(query: String, user: Int?, now: Long = System.currentTimeMillis(), safebooru: Boolean = false, idAt: (Long) -> Int): String {
    val any = ArrayList<String>(); val out = ArrayList<String>()
    for (w in query.split(' ')) {
        val age = AGE.matchEntire(w)?.destructured
        when {
            w.isEmpty() || w.startsWith("-fav:") -> {}
            w.length > 1 && w[0] == '~' -> any += w.drop(1)
            safebooru && "rating:" in w -> {}
            w.startsWith("rating:") -> {
                val wanted = w.substringAfter(':').split(',').map { it.take(1) }.toSet()
                if (wanted.size == 1) out += "rating:" + (RATINGS[wanted.first()] ?: w.substringAfter(':'))
                else RATINGS.forEach { (letter, name) -> if (letter !in wanted) out += "-rating:$name" } // it can't look for two at once, only leave some out
            }
            w == "order:rank" -> { out += "sort:score"; out += "id:>" + idAt(now - 2 * DAY) }
            w.startsWith("order:") -> out += "sort:" + w.substringAfter(':')
            w.startsWith("fav:") || w.startsWith("ordfav:") -> out += "fav:" + (user ?: 0)
            age != null -> { val (sign, n, unit) = age; out += (if (sign == ">") "id:<" else "id:>") + idAt(now - n.toLong() * DAYS.getValue(unit) * DAY) }
            else -> out += w
        }
    }
    when (any.size) { 0 -> {}; 1 -> out.add(0, any[0]); else -> out.add(0, if (safebooru) any.joinToString(" ~ ", "( ", " )") else any.joinToString(" ~ ", "{", "}")) }
    return out.joinToString(" ")
}
