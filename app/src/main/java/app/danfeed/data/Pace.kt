package app.danfeed.data

import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Keeps requests within what a site asks for: so many a second, with short bursts. What the reader waits for goes first. */
class Pace(private val scope: CoroutineScope, private var burst: Double, private var perSecond: Double) {
    private val urgent = ArrayDeque<CompletableDeferred<Unit>>(); private val background = ArrayDeque<CompletableDeferred<Unit>>()
    private var tokens = burst; private var last = System.currentTimeMillis(); private var running = false

    fun set(burst: Double, perSecond: Double) = synchronized(this) { this.burst = burst; this.perSecond = perSecond; tokens = min(tokens, burst) }
    /** The site said it was too much: nothing goes out for a while. */
    fun rest(ms: Long) = synchronized(this) { resting = max(resting, System.currentTimeMillis() + ms) }
    private var resting = 0L
    suspend fun turn(quiet: Boolean, rush: Boolean) {
        val turn = CompletableDeferred<Unit>()
        synchronized(this) {
            if (rush) urgent.addFirst(turn) else (if (quiet) background else urgent).addLast(turn) // rush: a second step that others wait for
            if (!running) { running = true; scope.launch(Dispatchers.Default) { spend() } }
        }
        turn.await()
    }
    private suspend fun spend() {
        while (true) {
            synchronized(this) {
                if (urgent.isEmpty() && background.isEmpty()) { running = false; return }
                val now = System.currentTimeMillis()
                tokens = min(burst, tokens + (now - last) / 1000.0 * perSecond)
                last = now
                // Background work leaves part of the burst allowance free.
                val next = if (now < resting) null else if (tokens >= 1 && urgent.isNotEmpty()) urgent.removeFirst() else if (tokens >= max(1.0, burst / 4) && urgent.isEmpty()) background.removeFirstOrNull() else null
                if (next != null) { tokens--; next.complete(Unit) }
            }
            delay(110)
        }
    }
}
