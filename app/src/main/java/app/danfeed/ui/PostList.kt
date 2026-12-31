package app.danfeed.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.danfeed.core.Item
import app.danfeed.data.Danfeed
import coil3.imageLoader
import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** A post in a list. */
class Entry(val item: Item, val order: Int) {
    val post get() = item.post
    var hidden by mutableStateOf(false)
    var lingered = false
    var entered = false // has played its entrance
}

/** An endless list of posts; [load] gives the next batch, or an empty one at the end. */
class PostList(private val app: Danfeed, private val load: suspend (first: Boolean) -> List<Item>) {
    val entries = mutableStateListOf<Entry>()
    val state = LazyListState()
    var error by mutableStateOf<String?>(null); private set
    var ended by mutableStateOf(false); private set
    var refreshing by mutableStateOf(false); private set
    var current by mutableStateOf<Entry?>(null) // the post in the middle of the screen
    private var version by mutableStateOf(0) // so an empty list that is reset still loads
    val shape get() = version to entries.size
    private val ids = HashSet<Int>()
    private var job: Job? = null

    fun reset() {
        job?.cancel()
        entries.clear(); ids.clear()
        ended = false; error = null; refreshing = false; version++
        app.scope.launch { state.scrollToItem(0) }
    }
    fun more() {
        if (job?.isActive == true || ended || error != null) return
        job = app.scope.launch { fetch(entries.isEmpty()) }
    }
    fun retry() { error = null; more() }

    private suspend fun fetch(first: Boolean) {
        try { add(load(first), first) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "Something went wrong" }
    }
    private fun add(found: List<Item>, first: Boolean) {
        val fresh = found.filter { ids.add(it.post.id) }
        if (fresh.isEmpty()) ended = true
        entries += fresh.mapIndexed { i, item -> Entry(item, if (first) i else 99) }
    }
    /** Straight there, without gliding past everything in between. */
    fun toTop() { app.scope.launch { state.scrollToItem(0) } }
    /** Pull to refresh: the old posts stay until the new ones are here. */
    fun refresh(before: suspend () -> Unit = {}) {
        if (refreshing) return
        job?.cancel()
        refreshing = true
        job = app.scope.launch {
            try {
                before()
                val found = load(true)
                entries.clear(); ids.clear(); ended = false; error = null
                add(found, true)
                state.scrollToItem(0)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (entries.isEmpty()) error = e.message else app.say("Couldn’t refresh: ${e.message}") }
            finally { refreshing = false }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PostColumn(list: PostList, active: Boolean, modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(), empty: String = "Nothing here matches your ratings and blacklist.", header: LazyListScope.() -> Unit = {}) {
    val app = LocalApp.current
    val context = LocalContext.current
    LazyColumn(modifier.fillMaxSize(), list.state, padding, horizontalAlignment = Alignment.CenterHorizontally) {
        header()
        items(list.entries, key = { it.post.id }, contentType = { "post" }) { entry -> PostCard(entry, list) }
        item { End(list, empty) } // no key: the list would hold on to it when posts arrive above
    }
    if (active) LaunchedEffect(list) {
        snapshotFlow { list.state.layoutInfo.let { (it.visibleItemsInfo.lastOrNull()?.index ?: 0) >= it.totalItemsCount - 6 } to list.shape }
            .distinctUntilChanged().collect { (near, _) -> if (near) list.more() }
    }
    // Pictures just below the screen load ahead, so scrolling reveals them finished.
    if (active) LaunchedEffect(list) {
        snapshotFlow { list.state.layoutInfo.visibleItemsInfo.lastOrNull()?.key as? Int }.distinctUntilChanged().collect { id ->
            val at = list.entries.indexOfFirst { it.post.id == id }
            if (id != null && at >= 0) for (e in list.entries.subList(at + 1, minOf(at + 4, list.entries.size))) context.imageLoader.enqueue(pictureRequest(context, e.post))
        }
    }
    // Anything that has gone off the top was scrolled past, however fast.
    if (active) LaunchedEffect(list) {
        var passed = 0
        snapshotFlow { list.state.layoutInfo.visibleItemsInfo.firstOrNull { it.key is Int }?.key to list.shape }.distinctUntilChanged().collect { (first, _) ->
            val at = list.entries.indexOfFirst { it.post.id == first }
            if (at < passed) passed = 0 // a refresh, or back up
            while (passed < at) app.markSeen(list.entries[passed++].post)
        }
    }
    // Which post is being looked at, and for how long.
    val owner = LocalLifecycleOwner.current
    if (active) LaunchedEffect(list, owner) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                snapshotFlow {
                    val info = list.state.layoutInfo
                    val middle = (info.viewportStartOffset + info.viewportEndOffset) / 2
                    val id = info.visibleItemsInfo.firstOrNull { it.offset <= middle && it.offset + it.size > middle }?.key as? Int
                    list.entries.firstOrNull { it.post.id == id }
                }.distinctUntilChanged().collectLatest { entry ->
                    list.current = entry
                    if (entry == null) return@collectLatest
                    val since = System.currentTimeMillis()
                    try { delay(1000); app.markSeen(entry.post); awaitCancellation() } finally {
                        val seconds = (System.currentTimeMillis() - since) / 1000.0
                        if (seconds >= 8 && seconds < 180 && !entry.lingered && !entry.hidden) { entry.lingered = true; app.lingered(entry.post) }
                    }
                }
            } finally { list.current = null }
        }
    }
}

@Composable private fun End(list: PostList, empty: String) {
    val look = LocalLook.current
    val app = LocalApp.current
    Column(Modifier.fillMaxWidth().padding(24.dp, 32.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
        val problem = list.error
        when {
            problem != null -> {
                Text("Couldn’t load posts: $problem", color = look.dim, textAlign = TextAlign.Center)
                Pill("Try again") { list.retry() }
            }
            list.ended -> Text(if (list.entries.isEmpty()) empty else "That’s everything.", color = look.dim, textAlign = TextAlign.Center)
            else -> {
                CircularProgressIndicator(Modifier.size(28.dp), look.accent, 3.dp)
                if (list.entries.isEmpty()) Text(app.status, color = look.dim)
            }
        }
    }
}
