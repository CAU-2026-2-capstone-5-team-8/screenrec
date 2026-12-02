package dev.local.screenrec

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File

/** Where one recording goes: Movies/ScreenRec in shared storage (gallery), or the app's own folder without storage permission. */
class Output private constructor(
    val pfd: ParcelFileDescriptor,
    private val uri: Uri?,
    private val file: File?,
    val where: String,
) {
    fun finish(ctx: Context, done: (Uri?) -> Unit) {
        pfd.close()
        val app = ctx.applicationContext
        if (uri != null) {
            app.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            done(uri)
        } else if (file != null) {
            MediaScannerConnection.scanFile(app, arrayOf(file.path), arrayOf("video/mp4")) { _, scanned -> done(scanned) }
        }
    }

    fun discard(ctx: Context) {
        runCatching { pfd.close() }
        uri?.let { runCatching { ctx.contentResolver.delete(it, null, null) } }
        file?.delete()
    }

    companion object {
        private const val DIR = "ScreenRec"

        fun create(ctx: Context, name: String): Output {
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$DIR")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("MediaStore insert failed")
                val pfd = ctx.contentResolver.openFileDescriptor(uri, "rw") ?: error("open failed")
                return Output(pfd, uri, null, "Movies/$DIR/$name")
            }
            @Suppress("DEPRECATION")
            val public = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), DIR)
            val shared = ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
                (public.isDirectory || public.mkdirs())
            val dir = if (shared) public else (ctx.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: ctx.filesDir).also { it.mkdirs() }
            val file = File(dir, name)
            val pfd = ParcelFileDescriptor.open(
                file,
                ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE,
            )
            val where = if (shared) "Movies/$DIR/$name" else file.path.substringAfter("/0/")
            return Output(pfd, null, file, where)
        }
    }
}
