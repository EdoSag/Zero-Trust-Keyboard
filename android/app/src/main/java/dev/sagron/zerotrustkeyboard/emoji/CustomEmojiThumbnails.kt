// SPDX-License-Identifier: AGPL-3.0-only
package dev.sagron.zerotrustkeyboard.emoji

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.util.concurrent.Executors

/** Small previews of the custom emoji, read in the background so the keyboard never waits for them. */
object CustomEmojiThumbnails {
    private const val SIDE = 192
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val reader = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun show(file: File, view: ImageView) {
        view.tag = file.name
        val ready = cache.get(file.name)
        if (ready != null) {
            view.setImageBitmap(ready)
            return
        }
        view.setImageDrawable(null)
        reader.execute {
            val bitmap = (try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                val options = BitmapFactory.Options().apply {
                    inSampleSize = CustomEmojiStore.sampleSize(bounds.outWidth, bounds.outHeight, SIDE)
                }
                BitmapFactory.decodeFile(file.path, options)
            } catch (e: Throwable) {
                null
            }) ?: return@execute
            cache.put(file.name, bitmap)
            // The view may show another emoji by now.
            main.post { if (view.tag == file.name) view.setImageBitmap(bitmap) }
        }
    }

    fun forget(name: String) {
        cache.remove(name)
    }
}
