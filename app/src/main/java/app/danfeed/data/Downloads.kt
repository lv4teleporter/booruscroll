package app.danfeed.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import app.danfeed.BuildConfig
import app.danfeed.core.Post
import java.io.IOException
import okhttp3.Request

/** Puts the original files of posts in the phone's Download folder, where galleries and picture pickers find them, too. Android needs no permission for an app's own files. */
object Downloads {
    private val FOLDER = "${Environment.DIRECTORY_DOWNLOADS}/${BuildConfig.NAME}/"
    private val TYPES = mapOf("jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif", "webp" to "image/webp", "avif" to "image/avif", "mp4" to "video/mp4", "webm" to "video/webm")

    /** False if it was there already. Slow, so not for the main thread. */
    fun save(context: Context, site: Site, post: Post): Boolean {
        val url = post.videoUrl ?: post.fileUrl ?: throw IOException("this post has no file")
        val ext = Uri.parse(url).lastPathSegment.orEmpty().substringAfterLast('.', post.ext).lowercase()
        val type = TYPES[ext] ?: throw IOException("$ext files aren’t supported")
        val name = "${site.id}-${post.id}.$ext"
        val folder = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val files = context.contentResolver
        files.query(folder, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(name, FOLDER), null)?.use { found ->
            // Someone may have deleted the file itself.
            if (found.moveToFirst()) try { files.openFileDescriptor(ContentUris.withAppendedId(folder, found.getLong(0)), "r")?.use { return false } } catch (_: IOException) {}
        }
        Http.plain.newCall(Request.Builder().url(url).build()).execute().use { answer ->
            if (!answer.isSuccessful) throw IOException("${site.title} returned ${answer.code}")
            val place = files.insert(folder, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, type)
                put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER); put(MediaStore.MediaColumns.IS_PENDING, 1) // nobody sees it until it is complete
            }) ?: throw IOException("the phone refused the file")
            try {
                (files.openOutputStream(place) ?: throw IOException("the phone refused the file")).use { out -> answer.body!!.byteStream().copyTo(out, 65536) }
                files.update(place, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) { files.delete(place, null, null); throw e }
        }
        return true
    }
}
