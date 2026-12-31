package app.danfeed

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Finds, downloads and installs new versions. The banner, the dots and the Update page show what it knows. */
class Updates(private val context: Context) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val scope = MainScope()
    private val file = File(context.cacheDir, "update.apk")

    /** A newer version than this one. It is remembered, so the dots are still there the next time. */
    var found by mutableStateOf(remembered()); private set
    /** Shown until it is tapped or sent away, or for a while each time the app opens. */
    var banner by mutableStateOf(false); private set
    /** How the last thing the reader asked for went. */
    var note by mutableStateOf<String?>(null); private set
    /** 0 to 100 while downloading. */
    var progress by mutableStateOf<Int?>(null); private set
    private var busy = false
    private var waiting = false // for Android's "install unknown apps" setting

    init {
        file.delete()
        if (prefs.contains("key")) prefs.edit().remove("key").apply() // earlier versions needed a GitHub key
        banner = isNews()
    }

    private fun isNews() = found.let { it != null && it.code != prefs.getInt("dismissed", 0) }
    private fun remembered() = prefs.getString("found", null)?.let { try { Releases.parse(it, BuildConfig.UPDATES) } catch (_: IOException) { null } }?.takeIf { it.code > BuildConfig.VERSION_CODE }
    private suspend fun look(): Releases.Release? {
        if (BuildConfig.UPDATES.isEmpty()) throw Releases.Problem("This build doesn’t update itself.")
        val latest = withContext(Dispatchers.IO) { Releases.latest(BuildConfig.UPDATES) }
        val json = JSONObject().put("code", latest.code).put("size", latest.size).put("version", latest.version).put("notes", latest.notes).put("sha256", latest.sha256)
        prefs.edit().putLong("checked", System.currentTimeMillis()).putString("found", json.toString()).apply()
        found = latest.takeIf { it.code > BuildConfig.VERSION_CODE }
        return found
    }

    /** The app is on screen (again). Looks for a new version by itself a couple of times a day. */
    fun resumed() {
        if (waiting) { waiting = false; if (context.packageManager.canRequestPackageInstalls()) return install() }
        if (busy || System.currentTimeMillis() - prefs.getLong("checked", 0) < 12 * 3600_000L) return
        busy = true
        scope.launch {
            try { look(); banner = isNews() } catch (_: IOException) { /* next time */ } finally { busy = false }
        }
    }
    /** From the Update page. */
    fun check() {
        if (busy) return
        busy = true; note = "Checking for updates…"
        scope.launch {
            note = try { if (look() == null) "${BuildConfig.NAME} is up to date." else null } catch (e: IOException) { explain(e) } finally { busy = false }
        }
    }
    /** The reader has seen the banner for this version; it doesn't come back. */
    fun dismiss() { banner = false; found?.let { prefs.edit().putInt("dismissed", it.code).apply() } }
    /** Nobody reacted. It shows up again the next time the app opens. */
    fun hideBanner() { banner = false }

    fun install() {
        if (busy) return
        if (!context.packageManager.canRequestPackageInstalls()) {
            waiting = true
            note = "Turn on “Allow from this source”, then come back."
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        busy = true; note = null; progress = 0
        scope.launch {
            try {
                val r = look() ?: throw Releases.Problem("There is nothing to update to.") // an even newer one may be out by now
                withContext(Dispatchers.IO) {
                    Releases.download(r, file) { progress = it }
                    val info = context.packageManager.getPackageArchiveInfo(file.path, 0)
                    if (info == null || info.packageName != context.packageName || info.longVersionCode != r.code.toLong()) throw Releases.Problem("The downloaded file isn’t the expected update.")
                    handOver(file)
                }
                note = "Installing…"
            } catch (e: IOException) { note = explain(e) }
            catch (e: RuntimeException) { if (e is kotlinx.coroutines.CancellationException) throw e; note = explain(e) }
            finally { progress = null; busy = false; file.delete() }
        }
    }
    /** What Android said in the end; null if the reader changed their mind. */
    fun ended(problem: String?) { note = problem }

    /** Hands the file to Android, which refuses it unless it's signed with the same key as this app. */
    private fun handOver(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        params.setSize(apk.length())
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("danfeed", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out, 65536) }; session.fsync(out) }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0 // Android adds the result
                session.commit(PendingIntent.getBroadcast(context, id, Intent(context, InstallResult::class.java), flags).intentSender)
            }
        } catch (e: Exception) {
            try { installer.abandonSession(id) } catch (_: RuntimeException) { /* already gone */ }
            throw e
        }
    }

    private fun explain(e: Exception) = if (e is Releases.Problem) e.message!! else if (e is IOException) "Couldn’t reach the update page. Check your connection." else "The update didn’t work: ${e.message}"
}
