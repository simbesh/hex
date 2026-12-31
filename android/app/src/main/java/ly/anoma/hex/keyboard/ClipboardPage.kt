package ly.anoma.hex.keyboard

import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ly.anoma.hex.R
import ly.anoma.hex.useInter
import kotlin.math.roundToInt

/** Pack in history order. A text excerpt gets the width of two image thumbnails. */
internal object ClipboardGrid {
    fun columns(widthDp: Int) = 2 * (widthDp / 160).coerceAtLeast(1)
    fun span(item: ClipboardEntry) = if (item.content is StoredClipboardImage) 1 else 2

    fun rows(items: List<ClipboardEntry>, columns: Int): List<List<ClipboardEntry>> = buildList {
        var start = 0
        var used = 0
        items.forEachIndexed { index, item ->
            if (used + span(item) > columns) {
                add(items.subList(start, index))
                start = index
                used = 0
            }
            used += span(item)
        }
        if (start < items.size) add(items.subList(start, items.size))
    }
}

/** Copied text and images, pinned first. A tap pastes the item. A hold shows Pin, Delete and Cancel. */
internal class ClipboardPage(private val context: Context, private val body: LinearLayout,
                             private val paste: (ClipboardContent) -> Unit, private val redraw: () -> Unit,
                             private val deleteAll: () -> Boolean) {
    /** The item held for Pin and Delete, and whether Clear is asking. */
    var holding: ClipboardContent? = null
    var clearing = false
    var deletingAll = false
    private val density = context.resources.displayMetrics.density
    private fun dp(n: Float) = (density * n).roundToInt()
    private fun s(id: Int) = context.getString(id)
    private fun color(id: Int) = context.getColor(id)
    private val decoder = Dispatchers.IO.limitedParallelism(1)

    fun askToClear() {
        deletingAll = false
        clearing = true
        holding = null
        redraw()
    }

    /** Returns whether the toolbar should offer Clear. */
    fun fill(): Boolean {
        val items = ClipboardHistory.items(context)
        val unpinned = items.count { !it.pinned }
        if (unpinned == 0) clearing = false
        val canDeleteAll = ClipboardRules.canDeleteAll(deleteAll(), items)
        if (!canDeleteAll) deletingAll = false
        if (items.isEmpty()) {
            body.addView(text(s(R.string.keyboard_clipboard_empty), 14f, 450, R.color.quiet).apply {
                gravity = Gravity.CENTER; setPadding(dp(16f), dp(28f), dp(16f), dp(28f))
            }, LinearLayout.LayoutParams(-1, -2))
            return false
        }
        if (clearing) confirmClear(unpinned)
        val columns = ClipboardGrid.columns(context.resources.configuration.screenWidthDp)
        val rows = ClipboardGrid.rows(items, columns)
        val inset = dp(KeyboardMetrics.GAP / 2)
        rows.forEachIndexed { index, entries ->
            val row = LinearLayout(context).apply {
                // Fill a short row before a text clip, but keep the final thumbnails at their normal size.
                if (index == rows.lastIndex) weightSum = columns.toFloat()
            }
            entries.forEach { item ->
                // Include the gap inside each slot so columns align across mixed and incomplete rows.
                val slot = FrameLayout(context).apply {
                    setPadding(inset, 0, inset, 0)
                    addView(tile(item))
                }
                row.addView(slot, LinearLayout.LayoutParams(0, -1, ClipboardGrid.span(item).toFloat()))
            }
            body.addView(row, rowParams())
            entries.firstOrNull { it.content == holding }?.let { showActions(it, row) }
        }
        if (canDeleteAll) deleteAllLine(items.count { it.content is ClipboardContent.Text })
        body.addView(View(context), LinearLayout.LayoutParams(-1, dp(KeyboardMetrics.GAP)))
        return unpinned > 0 && !clearing
    }

    /** The line under the tiles, away from Clear: Delete all, and once tapped its question with Cancel in its place. */
    private fun deleteAllLine(count: Int) {
        val line = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.END; minimumHeight = dp(44f); setPadding(dp(16f), 0, dp(4f), 0)
        }
        if (deletingAll) {
            line.addView(text(context.resources.getQuantityString(R.plurals.keyboard_clipboard_delete_all_confirm, count, count),
                13f, 500, R.color.ink).apply { maxLines = 2 }, LinearLayout.LayoutParams(0, -2, 1f))
            line.addView(action(R.string.keyboard_clipboard_cancel) { deletingAll = false; redraw() })
            line.addView(action(R.string.keyboard_clipboard_delete) {
                if (deleteAll()) ClipboardHistory.clearTexts(context); deletingAll = false; redraw()
            })
        } else line.addView(action(R.string.keyboard_clipboard_delete_all) {
            deletingAll = true; clearing = false; holding = null; redraw()
        })
        body.addView(line, LinearLayout.LayoutParams(-1, -2))
    }

    private fun confirmClear(unpinned: Int) {
        val line = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(40f); setPadding(dp(16f), 0, dp(4f), 0)
        }
        line.addView(text(context.resources.getQuantityString(R.plurals.keyboard_clipboard_clear_confirm, unpinned, unpinned),
            13f, 500, R.color.ink).apply { maxLines = 2 }, LinearLayout.LayoutParams(0, -2, 1f))
        line.addView(action(R.string.keyboard_clipboard_cancel) { clearing = false; redraw() })
        line.addView(action(R.string.keyboard_clipboard_clear) {
            ClipboardHistory.clearUnpinned(context); clearing = false; redraw()
        })
        body.addView(line, LinearLayout.LayoutParams(-1, -2))
    }

    private fun rowParams(inset: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply {
        val side = dp(KeyboardMetrics.SIDE) + inset
        marginStart = side; marginEnd = side; topMargin = dp(KeyboardMetrics.GAP)
    }

    private fun tile(item: ClipboardEntry): View {
        val content = item.content
        val held = content == holding
        val face = FrameLayout(context).apply {
            minimumHeight = dp(48f)
            background = shape(if (held) R.color.modifier else R.color.key)
            clipToOutline = true
            foreground = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), shape(R.color.emoji_pressed))
                if (held) addState(intArrayOf(), GradientDrawable().apply {
                    cornerRadius = KeyboardMetrics.CORNER * density
                    setStroke(dp(2f), color(R.color.ink))
                })
            }
            isFocusable = true; contentDescription = (item.text ?: s(R.string.keyboard_clipboard_image)) +
                if (item.pinned) ", " + s(R.string.keyboard_clipboard_pinned) else ""
            setOnClickListener { holding = null; clearing = false; deletingAll = false; paste(content) }
            setOnLongClickListener { holding = if (held) null else content; clearing = false; deletingAll = false; redraw(); true }
            // TalkBack's actions in place of the hold.
            ViewCompat.addAccessibilityAction(this, s(if (item.pinned) R.string.keyboard_clipboard_unpin else R.string.keyboard_clipboard_pin)) { _, _ ->
                ClipboardHistory.pin(context, content, !item.pinned); redraw(); true
            }
            ViewCompat.addAccessibilityAction(this, s(R.string.keyboard_clipboard_delete)) { _, _ ->
                ClipboardHistory.delete(context, content); redraw(); true
            }
        }
        when (content) {
            is ClipboardContent.Text -> face.addView(text(ClipboardRules.preview(content.value), 14f, 450, R.color.ink).apply {
                maxLines = 3; ellipsize = TextUtils.TruncateAt.END
                setPaddingRelative(dp(10f), dp(6f), dp(if (item.pinned) 28f else 10f), dp(6f))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
            is StoredClipboardImage -> face.addView(imageTile(content), FrameLayout.LayoutParams(-1, -1))
        }
        if (item.pinned) face.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_clipboard_pin)
            setColorFilter(color(R.color.ink))
            background = shape(R.color.key).apply { shape = GradientDrawable.OVAL }
            val pad = dp(3f)
            setPadding(pad, pad, pad, pad)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(dp(22f), dp(22f), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(5f); marginEnd = dp(5f)
        })
        return face
    }

    private fun showActions(item: ClipboardEntry, row: View) {
        val content = item.content
        val actions = LinearLayout(context).apply { background = shape(R.color.modifier) }
        fun add(label: Int, act: () -> Unit) = actions.addView(action(label) { act(); holding = null; redraw() },
            LinearLayout.LayoutParams(0, dp(44f), 1f))
        add(if (item.pinned) R.string.keyboard_clipboard_unpin else R.string.keyboard_clipboard_pin) {
            ClipboardHistory.pin(context, content, !item.pinned)
        }
        add(R.string.keyboard_clipboard_delete) { ClipboardHistory.delete(context, content) }
        add(R.string.keyboard_clipboard_cancel) { }
        body.addView(actions, rowParams(dp(KeyboardMetrics.GAP / 2)))
        // Keep the selected tile and all three actions visible, even at the bottom of the panel.
        actions.post { body.requestRectangleOnScreen(Rect(0, row.top, body.width, actions.bottom)) }
    }

    private fun imageTile(image: StoredClipboardImage) = object : ImageView(context) {
        private var load: Job? = null

        init {
            scaleType = ScaleType.CENTER_CROP
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        // Loading a bitmap must not resize the row. A taller text neighbour can still set its height.
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), resolveSize(dp(62f), heightMeasureSpec))
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            load = CoroutineScope(Dispatchers.Main).launch {
                val bitmap = withContext(decoder) {
                    runCatching {
                        val file = ClipboardImageFiles.file(context, image.id) ?: return@runCatching null
                        ClipboardImageFiles.thumbnail(224, square = true) { file.inputStream() }?.second
                    }.getOrNull()
                }
                setImageBitmap(bitmap)
            }
        }

        override fun onDetachedFromWindow() {
            load?.cancel()
            super.onDetachedFromWindow()
        }
    }

    private fun shape(c: Int) = GradientDrawable().apply {
        cornerRadius = KeyboardMetrics.CORNER * density
        setColor(color(c))
    }

    private fun action(label: Int, act: () -> Unit) = text(s(label), 15f, 500, R.color.ink).apply {
        gravity = Gravity.CENTER; minWidth = dp(48f); minHeight = dp(44f); setPadding(dp(12f), 0, dp(12f), 0)
        isFocusable = true; setOnClickListener { act() }
    }

    private fun text(value: String, size: Float, weight: Int, color: Int) = TextView(context).apply {
        text = value; setTextSize(TypedValue.COMPLEX_UNIT_DIP, size); useInter(weight); includeFontPadding = false
        setTextColor(color(color))
    }
}
