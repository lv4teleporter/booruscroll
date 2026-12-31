package app.danfeed.core

import java.util.concurrent.ConcurrentHashMap

/** Which posts were seen on which day. After [keepDays] a post may show up again. */
class SeenPosts(private val keepDays: Int = 30, private val most: Int = 20000, private val today: () -> Long = { System.currentTimeMillis() / DAY }) {
    private val days = ConcurrentHashMap<Int, Long>()

    /** True if this is news. */
    fun add(id: Int, day: Long): Boolean {
        val before = days[id]
        if (before != null && before >= day) return false
        days[id] = day
        if (days.size > most + 1000) days.entries.sortedBy { it.value }.take(days.size - most).forEach { days.remove(it.key) }
        return true
    }
    operator fun contains(id: Int): Boolean { val day = days[id] ?: return false; return today() - day < keepDays }
    /** What still matters, to save. */
    fun all(): List<Pair<Int, Long>> = days.entries.filter { today() - it.value < keepDays }.map { it.key to it.value }
    fun clear() = days.clear()
}
