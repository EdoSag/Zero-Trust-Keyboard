// SPDX-License-Identifier: AGPL-3.0-only
package dev.sagron.zerotrustkeyboard.emoji

import android.content.ClipDescription
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.view.inputmethod.InputContentInfoCompat
import helium314.keyboard.latin.R
import helium314.keyboard.latin.utils.Log
import java.io.File
import java.util.Locale

/**
 * The user's own emoji, made from pictures. Each one is a small image file in the app's
 * private folder on this phone. A picture cannot be a real character, so the keyboard sends
 * it as a small image, which works in apps that take images from a keyboard (most chat apps).
 * The files never leave the phone unless the user sends them in a message.
 */
object CustomEmojiStore {
    /** Longest side of a stored emoji, in pixels. Chat apps show stickers at this size or smaller. */
    const val MAX_SIDE = 512
    const val MAX_COUNT = 200
    /** A moving picture (GIF) is kept as it is, up to this size. Larger ones become a still picture. */
    const val MAX_GIF_BYTES = 2L * 1024 * 1024

    private const val TAG = "CustomEmojiStore"
    private const val FOLDER = "custom_emoji"

    enum class Added { YES, FULL, FAILED }

    fun dir(context: Context) = File(context.applicationContext.filesDir, FOLDER)

    /** In the order they were added. */
    fun list(context: Context): List<File> = sorted(dir(context).listFiles())

    fun sorted(files: Array<File>?): List<File> =
        files.orEmpty().filter { mimeOf(it.name) != null }.sortedBy { it.name }

    fun mimeOf(name: String): String? = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "png" -> "image/png"
        "gif" -> "image/gif"
        else -> null
    }

    /** File names sort by the time they were added, then by their place in one batch. */
    fun fileName(timeMillis: Long, index: Int, extension: String) =
        String.format(Locale.ROOT, "%013d-%03d.%s", timeMillis, index, extension)

    /** The size to store a picture at: the same shape, the longest side at most [max], never larger than it was. */
    fun targetSize(width: Int, height: Int, max: Int = MAX_SIDE): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 0 to 0
        val longest = maxOf(width, height)
        if (longest <= max) return width to height
        val w = maxOf(1, Math.round(width.toDouble() * max / longest).toInt())
        val h = maxOf(1, Math.round(height.toDouble() * max / longest).toInt())
        return w to h
    }

    /** How much to shrink while reading, in powers of two, so that a huge photo never fills the memory. */
    fun sampleSize(width: Int, height: Int, max: Int = MAX_SIDE): Int {
        var sample = 1
        while (maxOf(width, height) / (sample * 2) >= max) sample *= 2
        return sample
    }

    /** True when an app that takes [accepted] image types can take a file of type [mime]. */
    fun accepts(accepted: Array<String>?, mime: String): Boolean =
        accepted.orEmpty().any { ClipDescription.compareMimeTypes(mime, it) }

    /** Reads the picked picture, shrinks it and keeps it. Slow: call it off the main thread. */
    fun add(context: Context, uri: Uri, index: Int = 0, now: Long = System.currentTimeMillis()): Added {
        val folder = dir(context)
        if (list(context).size >= MAX_COUNT) return Added.FULL
        return try {
            folder.mkdirs()
            val resolver = context.contentResolver
            if (resolver.getType(uri) == "image/gif" && copyGif(context, uri, File(folder, fileName(now, index, "gif"))))
                return Added.YES
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return Added.FAILED
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }
            val read = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                ?: return Added.FAILED
            val (w, h) = targetSize(read.width, read.height)
            val matrix = Matrix()
            matrix.postScale(w.toFloat() / read.width, h.toFloat() / read.height)
            val turn = rotation(context, uri)
            if (turn != 0) matrix.postRotate(turn.toFloat())
            val small = Bitmap.createBitmap(read, 0, 0, read.width, read.height, matrix, true)
            val temp = File(folder, "adding.tmp")
            temp.outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (small !== read) small.recycle()
            read.recycle()
            if (temp.renameTo(File(folder, fileName(now, index, "png")))) Added.YES else Added.FAILED
        } catch (e: Throwable) { // also OutOfMemoryError and SecurityException
            Log.w(TAG, "could not add a custom emoji", e)
            Added.FAILED
        }
    }

    private fun copyGif(context: Context, uri: Uri, target: File): Boolean {
        val temp = File(target.parentFile, "adding.tmp")
        var total = 0L
        context.contentResolver.openInputStream(uri)?.use { input ->
            temp.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_GIF_BYTES) break
                    output.write(buffer, 0, n)
                }
            }
        } ?: return false
        if (total == 0L || total > MAX_GIF_BYTES) {
            temp.delete()
            return false
        }
        return temp.renameTo(target)
    }

    /** Phone cameras store a photo lying on its side with a note on how to turn it. */
    private fun rotation(context: Context, uri: Uri): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return 0
        return try {
            context.contentResolver.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        } catch (e: Exception) {
            0
        }
    }

    fun remove(file: File) {
        file.delete()
        CustomEmojiThumbnails.forget(file.name)
    }

    /** What the keyboard hands to the app that is being typed in. */
    fun contentInfo(context: Context, file: File): InputContentInfoCompat {
        val uri = FileProvider.getUriForFile(context, context.getString(R.string.clipboard_provider_authority), file)
        val mime = mimeOf(file.name) ?: "image/png"
        return InputContentInfoCompat(uri, ClipDescription(context.getString(R.string.zt_custom_emoji), arrayOf(mime)), null)
    }
}
