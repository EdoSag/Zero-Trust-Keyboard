// SPDX-License-Identifier: AGPL-3.0-only
package dev.sagron.zerotrustkeyboard.emoji

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import helium314.keyboard.latin.R
import java.io.File
import java.util.concurrent.Executors

/**
 * The "My emoji" screen: add emoji from pictures and remove them. It is opened from the
 * keyboard's settings, and from the emoji keyboard, which cannot open the picture chooser
 * by itself. It asks for no permission: the phone's own picture chooser hands over only
 * the pictures the user picks.
 */
class CustomEmojiActivity : Activity() {
    private var files: List<File> = emptyList()
    private lateinit var grid: GridView
    private lateinit var empty: TextView
    private lateinit var addButton: Button
    private val worker = Executors.newSingleThreadExecutor()

    private val adapter = object : BaseAdapter() {
        override fun getCount() = files.size
        override fun getItem(position: Int) = files[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val image = convertView as? ImageView ?: ImageView(this@CustomEmojiActivity).apply {
                val side = dp(88)
                layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, side)
                scaleType = ImageView.ScaleType.FIT_CENTER
                val pad = dp(8)
                setPadding(pad, pad, pad, pad)
                contentDescription = getString(R.string.zt_custom_emoji)
            }
            CustomEmojiThumbnails.show(files[position], image)
            return image
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.zt_custom_emoji)
        val pad = dp(16)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.fitsSystemWindows = true
        root.setPadding(pad, pad, pad, pad)

        val title = TextView(this)
        title.setText(R.string.zt_custom_emoji)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        root.addView(title)

        val about = TextView(this)
        about.setText(R.string.zt_custom_emoji_about)
        about.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        about.setPadding(0, dp(8), 0, dp(12))
        root.addView(about)

        addButton = Button(this)
        addButton.setText(R.string.zt_custom_emoji_add)
        addButton.setOnClickListener { choosePictures() }
        root.addView(addButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        empty = TextView(this)
        empty.setText(R.string.zt_custom_emoji_none)
        empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        empty.setPadding(0, dp(24), 0, 0)
        root.addView(empty)

        grid = GridView(this)
        grid.numColumns = GridView.AUTO_FIT
        grid.columnWidth = dp(88)
        grid.stretchMode = GridView.STRETCH_COLUMN_WIDTH
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, position, _ -> askToRemove(files[position]) }
        val gridParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        gridParams.topMargin = dp(12)
        root.addView(grid, gridParams)

        setContentView(root)
        reload()
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_ADD, false)) choosePictures()
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    private fun reload() {
        files = CustomEmojiStore.list(this)
        adapter.notifyDataSetChanged()
        empty.visibility = if (files.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun askToRemove(file: File) {
        AlertDialog.Builder(this)
            .setMessage(R.string.zt_custom_emoji_remove_question)
            .setPositiveButton(R.string.zt_custom_emoji_remove) { _, _ ->
                CustomEmojiStore.remove(file)
                reload()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun choosePictures() {
        val room = CustomEmojiStore.MAX_COUNT - files.size
        if (room <= 0) {
            Toast.makeText(this, getString(R.string.zt_custom_emoji_full, CustomEmojiStore.MAX_COUNT), Toast.LENGTH_LONG).show()
            return
        }
        val anyChooser = Intent(Intent.ACTION_GET_CONTENT)
            .setType("image/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // The phone's own photo chooser: the keyboard sees only what is picked.
                val photos = Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*")
                val most = minOf(room, MediaStore.getPickImagesMaxLimit())
                if (most > 1) photos.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, most)
                try {
                    startActivityForResult(photos, PICK)
                    return
                } catch (e: ActivityNotFoundException) {
                    // fall through to the general chooser
                }
            }
            startActivityForResult(anyChooser, PICK)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.zt_custom_emoji_no_chooser, Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK || resultCode != RESULT_OK || data == null) return
        val picked = mutableListOf<Uri>()
        val clip = data.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { picked.add(it) }
        } else {
            data.data?.let { picked.add(it) }
        }
        if (picked.isEmpty()) return
        addButton.isEnabled = false
        val now = System.currentTimeMillis()
        val app = applicationContext
        worker.execute {
            // Big photos take a moment to shrink, so this runs beside the screen, not in it.
            val results = picked.mapIndexed { index, uri -> CustomEmojiStore.add(app, uri, index, now) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                addButton.isEnabled = true
                reload()
                val message = when {
                    results.any { it == CustomEmojiStore.Added.FULL } ->
                        getString(R.string.zt_custom_emoji_full, CustomEmojiStore.MAX_COUNT)
                    results.any { it == CustomEmojiStore.Added.FAILED } -> getString(R.string.zt_custom_emoji_failed)
                    else -> null
                }
                if (message != null) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val PICK = 1
        private const val EXTRA_ADD = "add"

        @JvmStatic
        fun intent(context: Context, add: Boolean): Intent =
            Intent(context, CustomEmojiActivity::class.java)
                .putExtra(EXTRA_ADD, add)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
