package app.danfeed

import android.app.Application
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import app.danfeed.data.Danfeed
import app.danfeed.data.Http
import app.danfeed.data.Saved
import app.danfeed.data.Site
import app.danfeed.ui.DanfeedTheme
import app.danfeed.ui.Topic
import app.danfeed.ui.lookFor
import app.danfeed.ui.LocalApp
import app.danfeed.ui.LocalNav
import app.danfeed.ui.Nav
import app.danfeed.ui.Root
import app.danfeed.ui.Setup
import app.danfeed.ui.Welcome
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Path.Companion.toOkioPath

class DanfeedApp : Application(), SingletonImageLoader.Factory {
    /** The first site's memory, which also holds what all sites share: the settings and which site is in use. */
    val shared by lazy { Saved(this, Site.DANBOORU.database) }
    var activity: MainActivity? = null
    var previewUser: Int? = null
    private val scope = MainScope()

    /** One site's feed, and where the reader is in it. */
    class Session(val feed: Danfeed, val nav: Nav)
    var session by mutableStateOf<Session?>(null); private set
    var setup by mutableStateOf<Setup?>(null)

    fun open(site: Site): Session {
        val feed = Danfeed(this, site, shared).also { if (site == Site.DANBOORU) it.previewUser = previewUser }
        val nav = Nav(feed) { activity }
        nav.onCheckUpdates = { activity?.checkUpdates() }
        nav.onSwitch = ::switchTo
        nav.onAdd = ::add
        nav.onLogOut = ::logOut
        nav.onLogin = { setup = Setup(this, open(site)) } // a fresh start once that worked
        feed.onAccountChanged = nav::resetLists
        return Session(feed, nav)
    }
    fun begin() {
        if (session != null || setup != null) return
        val site = Site.of(shared.raw("site")) ?: Site.DANBOORU.takeIf { previewUser != null || shared.raw("me") != null || shared.raw("settings") != null } // here before there was a choice
        val next = site?.let(::open)
        if (next == null || next.feed.lockedOut) { next?.feed?.close(); setup = Setup(this) } else use(next)
    }
    /** From here on, the app shows this feed. */
    fun use(next: Session) {
        val old = session
        if (old != null) next.feed.takeOver(old.feed)
        shared.put("site", next.feed.site.id)
        shared.put("app:sites", org.json.JSONArray((shared.names("app:sites") + next.feed.site.id).toList()).toString())
        next.feed.getAhead()
        session = next; setup = null
        if (old != null) scope.launch { delay(1500); old.nav.playback.stop(); old.feed.close() } // once its screens are gone
    }
    private fun switchTo(site: Site) {
        if (site == session?.feed?.site) return
        val next = open(site)
        if (site.needsLogin && !next.feed.hasAccount || site.ownTags && next.feed.isBlank) setup = Setup(this, next) else use(next)
    }
    private fun add(site: Site) {
        val next = open(site)
        if (site.localHearts || next.feed.hasAccount) use(next) else setup = Setup(this, next)
    }
    private fun logOut(site: Site) {
        val here = session?.takeIf { it.feed.site == site }
        scope.launch {
            here?.nav?.playback?.stop()
            val feed = here?.feed ?: open(site).feed
            feed.close() // nothing may be saved after this
            withContext(Dispatchers.IO) { feed.forgetLogin() }
            if (site == Site.DANBOORU) previewUser = null
            val text = "You’re logged out of ${site.title}."
            if (here == null) { session?.nav?.let { it.accounts++; it.app.say(text) }; return@launch }
            // Where nothing works without an account, another site takes over, or the setup.
            val next = (if (site.needsLogin) feed.addedSites().firstOrNull { !it.needsLogin } else site)?.let(::open)
            if (next == null) { session = null; setup = Setup(this@DanfeedApp) }
            else { next.nav.showSettings(null, Topic.ACCOUNTS); use(next); next.feed.say(text) }
        }
    }
    /** A login page moved on to another page: did it work? */
    fun afterLoginPage(status: Int, options: String?, done: java.util.function.Consumer<Boolean>) {
        val feed = (setup?.session ?: session)?.feed ?: return done.accept(false)
        if (options != null) feed.readOptions(status, options)
        scope.launch { done.accept(feed.lookForLogin()) }
    }

    override fun newImageLoader(context: PlatformContext) = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { Http.plain })); add(AnimatedImageDecoder.Factory()) }
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, .3).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("pictures").toOkioPath()).maxSizeBytes(600L * 1024 * 1024).build() }
        .build()
}

class MainActivity : ComponentActivity() {
    private lateinit var updater: Updater
    private val app get() = application as DanfeedApp

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        app.activity = this
        if (BuildConfig.BUILD_TYPE == "preview") intent.getIntExtra("user", 0).takeIf { it > 0 }?.let { app.previewUser = it }
        app.begin()
        updater = Updater(this)
        useFastestDisplay()
        setContent {
            val session = app.session; val setup = app.setup
            val look = session?.feed?.settings?.theme.let { id -> remember(id, LocalConfiguration.current) { lookFor(this, id) } }
            LaunchedEffect(look) {
                val style = if (look.light) SystemBarStyle.light(0, 0) else SystemBarStyle.dark(0)
                enableEdgeToEdge(style, style)
                window.isNavigationBarContrastEnforced = false
                window.setBackgroundDrawable(ColorDrawable(look.bg.toArgb()))
                app.shared.put("app:color", look.hex) // for the web page sheet
                app.shared.put("app:light", look.light.toString())
            }
            DanfeedTheme(look) {
                if (setup != null) key(setup) { Welcome(setup) }
                else if (session != null) key(session) { CompositionLocalProvider(LocalApp provides session.feed, LocalNav provides session.nav) { Root(session.nav) } }
            }
        }
        updater.checkQuietly()
    }

    fun checkUpdates() = updater.checkNow()

    /** Some phones hold apps to 60 frames a second unless they ask. */
    private fun useFastestDisplay() {
        @Suppress("DEPRECATION") val screen = windowManager.defaultDisplay
        val now = screen.mode
        val best = screen.supportedModes.filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }.maxByOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
    }

    override fun onResume() {
        super.onResume()
        updater.resumed()
        app.session?.let { s -> s.feed.scope.launch { if (s.feed.checkLogin()) s.nav.resetLists() } }
    }
    override fun onPause() {
        super.onPause()
        app.session?.feed?.saveSeen()
        CookieManager.getInstance().flush()
    }
    override fun onDestroy() {
        updater.close()
        if (app.activity === this) app.activity = null
        super.onDestroy()
    }
}
