// SPDX-License-Identifier: AGPL-3.0-only
package dev.sagron.zerotrustkeyboard.emoji

import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import java.io.File

/**
 * The "My emoji" page of the emoji keyboard: the user's own emoji, then a plus tile that
 * opens the screen for adding more. A long press on an emoji opens that screen as well.
 */
class CustomEmojiAdapter(context: Context, private val listener: Listener) :
    RecyclerView.Adapter<CustomEmojiAdapter.Holder>() {

    interface Listener {
        fun onCustomEmojiPicked(file: File)
        /** [add] is true for the plus tile, which goes straight to choosing pictures. */
        fun onCustomEmojiManage(add: Boolean)
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view)

    private val files = CustomEmojiStore.list(context)
    private var tileSide = dp(context, 64)

    override fun getItemCount() = files.size + 1 + (if (files.isEmpty()) 1 else 0)

    override fun getItemViewType(position: Int) = when {
        position < files.size -> EMOJI
        position == files.size -> ADD
        else -> HINT
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val context = parent.context
        val colors = Settings.getValues().mColors
        if (viewType == HINT) {
            val text = TextView(context)
            text.setText(R.string.zt_custom_emoji_empty)
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            text.setTextColor(colors.get(ColorType.KEY_TEXT))
            text.gravity = Gravity.CENTER_VERTICAL
            val pad = dp(context, 12)
            text.setPadding(pad, pad, pad, pad)
            text.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            return Holder(text)
        }
        val image = ImageView(context)
        // Square tiles: as high as one column is wide.
        image.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, tileSide)
        if (viewType == ADD) {
            val pad = dp(context, 18)
            image.setPadding(pad, pad, pad, pad)
            image.scaleType = ImageView.ScaleType.FIT_CENTER
            image.setImageResource(R.drawable.ic_plus)
            colors.setColor(image, ColorType.EMOJI_CATEGORY)
            image.contentDescription = context.getString(R.string.zt_custom_emoji_add)
            image.setOnClickListener { listener.onCustomEmojiManage(true) }
        } else {
            val pad = dp(context, 6)
            image.setPadding(pad, pad, pad, pad)
            image.scaleType = ImageView.ScaleType.FIT_CENTER
            image.contentDescription = context.getString(R.string.zt_custom_emoji)
        }
        return Holder(image)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        if (position >= files.size) return
        val file = files[position]
        val image = holder.itemView as ImageView
        CustomEmojiThumbnails.show(file, image)
        image.setOnClickListener { listener.onCustomEmojiPicked(file) }
        image.setOnLongClickListener {
            listener.onCustomEmojiManage(false)
            true
        }
    }

    companion object {
        private const val EMOJI = 0
        private const val ADD = 1
        private const val HINT = 2

        private fun dp(context: Context, value: Int) =
            (value * context.resources.displayMetrics.density).toInt()

        /** How many emoji fit side by side: each about 64 dp wide, at least four. */
        @JvmStatic
        fun columns(widthPx: Int, density: Float): Int = maxOf(4, (widthPx / (64 * density)).toInt())
    }

    /** Puts this page in [list] as a grid. The hint shown while there are no emoji yet takes the rest of its row. */
    fun attachTo(list: RecyclerView, widthPx: Int) {
        val columns = columns(widthPx, list.resources.displayMetrics.density)
        tileSide = maxOf(1, widthPx / columns)
        val manager = GridLayoutManager(list.context, columns)
        manager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) = if (this@CustomEmojiAdapter.getItemViewType(position) == HINT) columns - 1 else 1
        }
        list.layoutManager = manager
        list.adapter = this
    }
}
