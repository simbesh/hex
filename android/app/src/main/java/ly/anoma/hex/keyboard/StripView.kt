package ly.anoma.hex.keyboard

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.TextPaint
import android.text.TextUtils
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import ly.anoma.hex.R
import ly.anoma.hex.speech.SpeechPhase
import ly.anoma.hex.typing.Suggestion
import ly.anoma.hex.useInter
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

/** The strip above the keys, with the Hex mark at its trailing end where Gboard has its mic (its leading end
 * with Labs › Keyboard › Hex key on the left).
 * Idle it shows three suggestions (the likeliest, or the autocorrection in a small chip, in the
 * middle) or a hint and the Hex menu button. Dictating, the mark becomes ✓ and the strip becomes
 * the recording bar: the dot waveform's well grows out of it, with ✕ beside ✓.
 * [compact] is Labs › Keyboard › Hardware keyboard's strip without keys: no Hex menu key, and no tools or emoji
 * panel whose page the keys are needed for. */
internal class StripView(context: Context, private val ime: HexKeyboard, private val host: KeyboardView,
                         private val compact: Boolean = false) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).roundToInt()
    private fun px(value: Float) = (value * density).roundToInt()
    private fun color(id: Int) = context.getColor(id)
    private val ink = color(R.color.ink)
    private val quiet = color(R.color.quiet)
    private val key = color(R.color.key)
    private val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val stripHeight = px(if (landscape) KeyboardMetrics.STRIP_LANDSCAPE else KeyboardMetrics.STRIP)
    private val centre = px(if (landscape) KeyboardMetrics.STRIP_CENTER_LANDSCAPE else KeyboardMetrics.STRIP_CENTER)
    private val side = px(KeyboardMetrics.SIDE)
    private val hexWidth = px(KeyboardMetrics.HEX_KEY)
    private val pill = px(KeyboardMetrics.PILL)
    private val cancelWidth = dp(40)

    private val idleRow = LinearLayout(context)
    private val statusText = TextView(context)
    private val slotRow = LinearLayout(context)
    // Android's inline autofill suggestions (Labs › Keyboard › Password manager suggestions), in the
    // slots' place while the service has any: its own chips, which Hex lays out and never reads.
    private val inlineArea = LinearLayout(context)
    private val inlineRow = HorizontalScrollView(context)
    private val inlineChips = LinearLayout(context)
    // Pinned suggestions may not scroll (Android's inline contract), so they sit at the area's edge.
    private val inlinePinned = LinearLayout(context)
    private val slotViews = List(3) { FrameLayout(context) }
    private val words = List(3) { Word(context) }
    private val measurePaint = TextPaint()
    private val dividers = List(2) { View(context) }
    private var offered = arrayOfNulls<String>(3)
    private val menuKey = TextView(context)
    private val clearClipboardKey = TextView(context)
    // The tools in the hint's place while the strip has nothing else to show (Labs › Keyboard ›
    // Keyboard tools): emoji, paste, Hex's Keyboard settings and undo of the last autocorrection.
    private val toolsRow = LinearLayout(context)
    private val toolEmoji = toolButton(R.drawable.ic_emoji, R.string.keyboard_emoji) { host.openEmoji() }
    private var partSource: ClipboardPreview.Text? = null
    private val partChip = TextView(context).apply {
        useInter(500); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); setTextColor(ink)
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER; includeFontPadding = false; isFocusable = true
        background = shape(key, dp(6).toFloat()); setPadding(dp(5), 0, dp(5), 0)
        visibility = GONE
        setOnClickListener {
            val source = partSource ?: return@setOnClickListener
            host.flushRollover()
            ime.pasteCopiedPart(source)
        }
    }
    private val toolPaste = PasteButton(wideText = true)
    private val suggestionTextPaste = PasteButton()
    private val suggestionPaste = PasteButton()
    private val toolClipboard = toolButton(R.drawable.ic_clipboard, R.string.keyboard_menu_clipboard) { host.openClipboard() }
    private val toolSettings = toolButton(R.drawable.ic_settings, R.string.keyboard_tool_settings) { ime.openKeyboardSettings() }
    private val toolUndo = toolButton(R.drawable.ic_undo, R.string.keyboard_tool_undo) { ime.engine.undoAutocorrection() }
    // Labs › Keyboard › Keyboard tools between words: a key at the line's start that swaps the suggestions for the
    // tools and back. The tools stay until the suggestions change (typing, a pick, another field).
    private val toolsKey = toolButton(R.drawable.ic_tools, R.string.keyboard_tools_show) { toolsPinned = !toolsPinned; update() }
    private var toolsPinned = false
    // Labs › Keyboard › Clipboard keys: Copy, Paste and Clipboard right beside the Hex key while the strip is idle.
    private val clipKeysRow = LinearLayout(context)
    private val clipCopy = toolButton(R.drawable.ic_copy, R.string.keyboard_tool_copy) { ime.copyField() }
    private val clipPaste = toolButton(R.drawable.ic_paste, R.string.keyboard_tool_paste) { ime.pasteClipboard() }
    private val clipHistory = toolButton(R.drawable.ic_clipboard, R.string.keyboard_menu_clipboard) { host.openClipboard() }
    // Undo dictation, in the slots' place after a dictation (iPhone Hex's chip).
    private val undoChip = TextView(context)
    private val undoBox = FrameLayout(context)
    private var undoing = false
    /** The hint line holds a dictation's note ("No speech heard", "Stopped at 1 minute"), not the idle hint. */
    private var noting = false
    // A dismissible line in the hint's place (Hex Preview's update): it goes for this field once typing starts.
    private val noticeRow = LinearLayout(context)
    private val noticeText = TextView(context)
    private val noticeClose = FrameLayout(context)
    private var notice: StripNotice? = null
    private val well = FrameLayout(context)
    private val scope = DotScopeView(context)
    private val cancelKey = FrameLayout(context)
    private val hexKey = FrameLayout(context)
    private val hexFace = View(context)
    private val mark = ImageView(context)
    private val check = ImageView(context)
    private val spinner = ProgressBar(context, null, 0, android.R.style.Widget_Material_ProgressBar_Small)

    private var idle = true
    /** Labs › Keyboard › Hex key on the left, as [placeHexKey] last laid the strip out. */
    private var hexKeyLeft = false
    private var reveal: ValueAnimator? = null
    private val holdHint = context.getString(R.string.keyboard_hint_hold)
    var hint = holdHint
        private set
    /** The Hex menu replaces the keys. */
    var choosing = false
    val recording get() = !idle

    // The Hex key: a tap dictates (✓ then finishes), a still hold starts push-to-talk, and
    // a slide of 10 dp opens the menu, as on iPhone. It stays mounted while it turns into ✓, so
    // a hold's own finger-up finishes the dictation it started.
    private var held = false
    private var tracking = false
    private var originX = 0f
    private var originY = 0f
    private val slide = 10 * density
    private val hold = Runnable { if (tracking) held = ime.beginSpeech() }

    init {
        // Everything centres on the line Gboard's toolbar icons sit on, a little above the middle.
        setPadding(0, 0, 0, (stripHeight - 2 * centre).coerceAtLeast(0))
        clipChildren = false

        statusText.apply {
            useInter(500); setTextColor(quiet); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), 0, dp(4), 0)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setOnClickListener { if (choosing) host.backInMenu() }
        }
        toolsKey.visibility = GONE
        idleRow.addView(toolsKey, LinearLayout.LayoutParams(dp(40), -1))
        idleRow.addView(statusText, LinearLayout.LayoutParams(0, -1, 1f))
        noticeText.apply {
            // Two lines when it must, shrinking from 14 dp down to 10 only as far as it must, as a dictation's note beside
            // the ↶ chip does: "Swipe typing isn’t available in Nederlands yet" names its language even at 360 dp.
            useInter(500); setTextColor(ink); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false; setLineSpacing(0f, 0.85f)
            setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, TypedValue.COMPLEX_UNIT_DIP)
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), 0, dp(4), 0); isFocusable = true
            setOnClickListener { notice?.let { notice = null; update(); it.tap() } }
        }
        noticeClose.apply {
            isFocusable = true
            addView(icon(R.drawable.ic_cancel), LayoutParams(dp(16), dp(16), Gravity.CENTER))
            setOnClickListener { notice?.let { notice = null; update(); it.dismiss() } }
        }
        noticeRow.addView(noticeText, LinearLayout.LayoutParams(0, -1, 1f))
        noticeRow.addView(noticeClose, LinearLayout.LayoutParams(dp(40), -1))
        noticeRow.visibility = GONE
        idleRow.addView(noticeRow, LinearLayout.LayoutParams(0, -1, 1f))
        idleRow.addView(suggestionTextPaste, LinearLayout.LayoutParams(dp(56), -1))
        for (i in 0..2) {
            if (i > 0) slotRow.addView(dividers[i - 1].apply { setBackgroundColor(color(R.color.rule)) },
                LinearLayout.LayoutParams(maxOf(1, dp(1) / 2 + 1), dp(20)).apply { gravity = Gravity.CENTER_VERTICAL })
            words[i].apply {
                useInter(450); gravity = Gravity.CENTER; setTextColor(ink); setTextSize(TypedValue.COMPLEX_UNIT_DIP, StripText.SIZE)
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false
                setPadding(dp(10), 0, dp(10), 0); importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            slotViews[i].apply {
                isFocusable = true
                setOnClickListener { host.flushRollover(); offered[i]?.let(ime.engine::pickSuggestion) }
                addView(words[i], LayoutParams(LayoutParams.WRAP_CONTENT, dp(30), Gravity.CENTER))
            }
            slotRow.addView(slotViews[i], LinearLayout.LayoutParams(0, -1, 1f))
        }
        idleRow.addView(slotRow, LinearLayout.LayoutParams(0, -1, 1f))
        inlineArea.orientation = LinearLayout.HORIZONTAL
        inlineArea.gravity = Gravity.CENTER_VERTICAL
        inlineChips.gravity = Gravity.CENTER_VERTICAL
        inlineRow.isHorizontalScrollBarEnabled = false
        inlineRow.addView(inlineChips, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, -1))
        inlineArea.addView(inlineRow, LinearLayout.LayoutParams(0, -1, 1f))
        inlinePinned.gravity = Gravity.CENTER_VERTICAL
        inlineArea.addView(inlinePinned, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, -1))
        inlineArea.visibility = GONE
        idleRow.addView(inlineArea, LinearLayout.LayoutParams(0, -1, 1f))
        toolsRow.gravity = Gravity.CENTER_VERTICAL
        toolsRow.addView(toolEmoji, LinearLayout.LayoutParams(dp(40), -1))
        toolsRow.addView(partChip, LinearLayout.LayoutParams(dp(76), dp(26)))
        listOf(toolPaste, toolClipboard, toolSettings, toolUndo).forEach {
            toolsRow.addView(it, LinearLayout.LayoutParams(dp(40), -1))
        }
        toolsRow.visibility = GONE
        idleRow.addView(toolsRow, LinearLayout.LayoutParams(0, -1, 1f))
        undoBox.apply {
            undoChip.apply {
                text = context.getString(R.string.keyboard_undo_dictation); useInter(500); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); setTextColor(ink)
                gravity = Gravity.CENTER; includeFontPadding = false; isFocusable = true
                background = shape(key, dp(15).toFloat()); setPadding(dp(12), 0, dp(14), 0)
                compoundDrawablePadding = dp(6)
                setCompoundDrawablesRelativeWithIntrinsicBounds(context.getDrawable(R.drawable.ic_undo)?.mutate()?.apply {
                    setTint(ink); setBounds(0, 0, dp(16), dp(16))
                }, null, null, null)
                setOnClickListener { host.flushRollover(); ime.engine.undoDictation() }
            }
            addView(undoChip, LayoutParams(LayoutParams.WRAP_CONTENT, dp(30), Gravity.CENTER))
            visibility = GONE
        }
        idleRow.addView(undoBox, LinearLayout.LayoutParams(0, -1, 1f))
        idleRow.addView(suggestionPaste, LinearLayout.LayoutParams(dp(44), -1))
        clearClipboardKey.text = context.getString(R.string.keyboard_clipboard_clear)
        clearClipboardKey.visibility = GONE
        clearClipboardKey.setOnClickListener { host.askToClearClipboard() }
        menuKey.setOnClickListener { host.flushRollover(); if (choosing) host.closeMenu() else host.openMenu() }
        listOf(clearClipboardKey, menuKey).forEach { button ->
            button.useInter(550); button.gravity = Gravity.CENTER
            button.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); button.setTextColor(ink)
            button.setPadding(dp(8), 0, dp(8), 0); button.isFocusable = true; button.minimumWidth = dp(40)
            idleRow.addView(button, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, -1))
        }
        if (compact) menuKey.visibility = GONE
        clipKeysRow.gravity = Gravity.CENTER_VERTICAL
        listOf(clipCopy, clipPaste, clipHistory).forEach { clipKeysRow.addView(it, LinearLayout.LayoutParams(dp(36), -1)) }
        clipKeysRow.visibility = GONE
        idleRow.addView(clipKeysRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, -1))
        addView(idleRow, LayoutParams(-1, -1))

        well.background = shape(color(R.color.sheet), pill / 2f)
        well.clipToOutline = true
        well.addView(scope, LayoutParams(-1, -1).apply { marginStart = dp(10); marginEnd = dp(10) })
        // TalkBack says "Recording" as the bar appears and "Transcribing" when it changes (a live region:
        // a pane title would stay behind as the keyboard window's name).
        scope.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        scope.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        addView(well, LayoutParams(-1, pill, Gravity.CENTER_VERTICAL))

        cancelKey.apply {
            contentDescription = context.getString(R.string.keyboard_cancel_dictation); isFocusable = true
            setOnClickListener { ime.cancelSpeech() }
            addView(View(context).apply { isDuplicateParentStateEnabled = true; background = pressable(color(R.color.modifier)) },
                LayoutParams(pill, pill, Gravity.CENTER))
            addView(icon(R.drawable.ic_cancel), LayoutParams(dp(19), dp(19), Gravity.CENTER))
        }
        addView(cancelKey, LayoutParams(cancelWidth, -1))

        hexKey.apply {
            isFocusable = true
            hexFace.isDuplicateParentStateEnabled = true
            addView(hexFace, LayoutParams(pill, pill, Gravity.CENTER))
            mark.setImageResource(R.drawable.hex_mark); mark.imageTintList = ColorStateList.valueOf(ink)
            addView(mark, LayoutParams(px(KeyboardMetrics.MARK), px(KeyboardMetrics.MARK), Gravity.CENTER))
            check.setImageResource(R.drawable.ic_check); check.imageTintList = ColorStateList.valueOf(ink)
            addView(check, LayoutParams(dp(19), dp(19), Gravity.CENTER))
            spinner.indeterminateTintList = ColorStateList.valueOf(ink)
            spinner.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(spinner, LayoutParams(dp(18), dp(18), Gravity.CENTER))
            setOnClickListener { ime.toggleSpeech() }
            setOnTouchListener { v, e -> hexTouch(v, e) }
        }
        addView(hexKey, LayoutParams(hexWidth, -1))
        placeHexKey()
        showIdle(true)
    }

    /** The Hex key's end of the strip: the right, where Gboard has its mic, or the left with Labs › Keyboard ›
     * Hex key on the left. ✕ sits beside it and the recording well grows out of it towards the other end; the
     * idle row (hint, suggestions, menu key) keeps its order in the rest. The keyboard is always laid out
     * left to right, so start is the left. */
    fun placeHexKey() {
        val left = ime.feedback.hexKeyLeft
        hexKeyLeft = left
        val edge = if (left) Gravity.START else Gravity.END
        fun FrameLayout.LayoutParams.ends(hexEnd: Int, otherEnd: Int) = apply {
            marginStart = if (left) hexEnd else otherEnd; marginEnd = if (left) otherEnd else hexEnd
        }
        idleRow.layoutParams = (idleRow.layoutParams as LayoutParams).ends(side + hexWidth, side)
        well.layoutParams = (well.layoutParams as LayoutParams).ends(
            side + hexWidth + cancelWidth - (cancelWidth - pill) / 2 + dp(6), side + px(KeyboardMetrics.GAP / 2))
        cancelKey.layoutParams = (cancelKey.layoutParams as LayoutParams).apply { gravity = edge }.ends(side + hexWidth, 0)
        hexKey.layoutParams = (hexKey.layoutParams as LayoutParams).apply { gravity = edge }.ends(side, 0)
        // Labs › Keyboard › Clipboard keys sit next to the Hex key: the idle row's end, or its start with the key on the left.
        val params = clipKeysRow.layoutParams
        idleRow.removeView(clipKeysRow)
        if (left) idleRow.addView(clipKeysRow, 0, params) else idleRow.addView(clipKeysRow, params)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (idleRow.visibility == VISIBLE && toolPaste.showsText &&
            MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            val rowParams = idleRow.layoutParams as LayoutParams
            val rowWidth = (MeasureSpec.getSize(widthMeasureSpec) - rowParams.marginStart - rowParams.marginEnd -
                paddingLeft - paddingRight).coerceAtLeast(0)
            menuKey.measure(MeasureSpec.makeMeasureSpec(rowWidth, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
            val available = rowWidth - (if (compact) 0 else menuKey.measuredWidth) -
                (if (toolsKey.visibility == VISIBLE) toolsKey.layoutParams.width else 0)
            val otherTools = listOf(toolEmoji, toolClipboard, toolSettings, toolUndo)
                .sumOf { if (it.visibility == VISIBLE) it.layoutParams.width else 0 }
            val space = available - otherTools
            // Keep the whole-copy target available even on a narrow keyboard.
            val partWidth = if (partChip.text.isNotEmpty() && space >= dp(124)) dp(76) else 0
            partChip.visibility = if (partWidth > 0) VISIBLE else GONE
            toolPaste.fitTextWidth(space - partWidth)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun hexTouch(v: View, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                host.flushRollover()
                held = false; tracking = true; originX = e.x; originY = e.y; v.isPressed = true
                if (!recording) postDelayed(hold, ime.feedback.fork.pushToTalkDelayMs)
            }
            MotionEvent.ACTION_MOVE -> if (tracking) {
                if (recording) {
                    val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
                    if (e.x < -slop || e.x > v.width + slop || e.y < -slop || e.y > v.height + slop) {
                        tracking = false; v.isPressed = false
                    }
                } else if (!held && hypot(originX - e.x, originY - e.y) > slide) {
                    removeCallbacks(hold); host.openMenu()
                    tracking = false; v.isPressed = false
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(hold); v.isPressed = false
                if (held) ime.finishSpeech() else if (tracking) v.performClick()
                held = false; tracking = false
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                // A cancelled hold that discards plays Labs › Dictation sounds' cancel sound, as ✕ does: it is a discard.
                if (held) { if (DictationField.cancelledHoldFinishes(ime.isInputViewShown && isShown)) ime.finishSpeech() else ime.cancelSpeech() }
                held = false; tracking = false; v.isPressed = false
            }
        }
        return true
    }

    /** The slots left to right, as placed ([Suggestion.place], [SteadyStrip]): with what was typed among
     * them, typed in quotes on the left then the fix (in a chip) or the likeliest word in the middle;
     * otherwise the likeliest word in the middle and the next on the left, as Gboard and iPhone place
     * them. The emoji always keeps the last slot (Labs › Keyboard › Emoji suggestions). */
    fun suggestions(slots: List<Suggestion?>) {
        // Typing or swiping started: the suggestions (a swipe's word so far) matter more than the notice, which comes
        // back in the next field.
        if (slots.any { it?.kind == Suggestion.Kind.Typed } || ime.engine.swiping) notice = null
        val shown = List(Suggestion.SLOTS) { slots.getOrNull(it) }
        val next = Array(Suggestion.SLOTS) { shown[it]?.text }
        // New suggestions (a letter typed, a word picked, another field) bring them back from the tools key's swap.
        if (!next.contentEquals(offered)) toolsPinned = false
        offered = next
        var chip = -1
        for (i in 0..2) {
            val slot = shown[i]
            val s = slot?.text.orEmpty()
            val typed = slot?.kind == Suggestion.Kind.Typed
            val fix = slot?.kind == Suggestion.Kind.Fix
            val emoji = slot?.kind == Suggestion.Kind.Emoji
            if (fix) chip = i
            this.words[i].text = if (typed) context.getString(R.string.keyboard_literal, s) else s
            this.words[i].background = if (fix) shape(key, dp(15).toFloat()) else null
            slotViews[i].contentDescription = when {
                s.isEmpty() -> null
                typed -> context.getString(R.string.keyboard_keep, s)
                fix -> context.getString(R.string.keyboard_correction, s)
                emoji -> context.getString(R.string.keyboard_suggest_emoji, s)
                else -> context.getString(R.string.keyboard_suggest, s)
            }
            slotViews[i].isEnabled = s.isNotEmpty()
        }
        // A divider only between two filled slots, and never beside the chip.
        val filled = (0..2).map { words[it].text.isNotEmpty() }
        dividers[0].visibility = if (chip == 0 || chip == 1 || !filled[0] || !filled[1]) INVISIBLE else VISIBLE
        dividers[1].visibility = if (chip == 1 || chip == 2 || !filled[1] || !filled[2]) INVISIBLE else VISIBLE
        weigh()
        update()
    }
    /** Each slot's share of the row follows its word's width, so a short word leaves the room a long
     * one needs; a word still wider than its share shrinks ([Word]) before it is ellipsized. A slot
     * never falls below a tappable width. */
    private fun weigh() {
        for (i in 0..2) {
            val word = words[i]
            val params = slotViews[i].layoutParams as LinearLayout.LayoutParams
            val weight = if (word.text.isEmpty()) 0f else maxOf(
                naturalWidth(word) + word.paddingLeft + word.paddingRight, dp(56).toFloat())
            if (params.weight == weight) continue
            params.weight = weight; slotViews[i].layoutParams = params
        }
    }
    /** [word]'s width at the strip's own size, whatever size it shrank to for its last slot. */
    private fun naturalWidth(word: TextView): Float {
        measurePaint.set(word.paint)
        measurePaint.textSize = dpToPx(StripText.SIZE, resources.displayMetrics)
        return measurePaint.measureText(word.text, 0, word.text.length)
    }
    /** Undo dictation shows in the slots' place, or goes. */
    fun undo(shown: Boolean) { undoing = shown; update() }
    /** The notice showing now, if any. */
    val shownNotice get() = notice
    /** Shows [notice] (or none) in the hint's place until typing starts, a tap or its ✕. */
    fun notice(notice: StripNotice?) {
        this.notice = notice
        noticeText.text = notice?.text; noticeText.contentDescription = notice?.text
        noticeClose.contentDescription = notice?.dismissLabel
        update()
    }
    /** Android's inline autofill suggestions in the slots' place: the service's own views, in its
     * order, which Hex lays out and never reads. [unpinned] scroll and [pinned] stay at their edge.
     * Two empty lists bring the slots and their words back; a note or notice still has the line to
     * itself, and the chips return after it. */
    fun inlineSuggestions(unpinned: List<View>, pinned: List<View>) {
        fillInline(inlineChips, unpinned)
        fillInline(inlinePinned, pinned)
        update()
    }
    /** A chip keeps the size Android inflated it at: InlineContentView has no onMeasure, so its
     * content would measure nothing if this row wrapped it. */
    private fun fillInline(row: LinearLayout, views: List<View>) {
        row.removeAllViews()
        for (view in views) {
            val params = LinearLayout.LayoutParams(view.layoutParams
                ?: ViewGroup.LayoutParams(dp(56), dp(30)))
            params.marginEnd = dp(6)
            row.addView(view, params)
        }
    }
    fun update() {
        // A dictation's note wins over the notice (Hex Preview's update line), which returns with the idle hint:
        // after typing, a tap or the next dictation.
        val spoken = idle && !choosing && noting
        val noted = idle && !choosing && notice != null && !spoken
        val undo = idle && !choosing && undoing && !noted
        // The service's own chips take the slots' place while it has any, and the strip shows nothing
        // else beside them.
        val chips = idle && !choosing && !spoken && !noted && !undo &&
            (inlineChips.childCount > 0 || inlinePinned.childCount > 0)
        val line = idle && !choosing && !chips && !undo && !noted && offered.any { it != null }
        val swap = line && ime.feedback.toolsBetweenWords && ime.feedback.keyboardTools && !ime.engine.secure && !compact
        val pinned = swap && toolsPinned
        val show = line && !pinned
        val passwordHint = ime.engine.secure && hint == context.getString(R.string.keyboard_hint_password)
        val toolsEnabled = ime.feedback.keyboardTools
        val busy = !idle || choosing || show || chips || undo || noted || (hint != holdHint && !passwordHint)
        val tools = KeyboardTools.tools(enabled = toolsEnabled, busy = busy, secure = { ime.engine.secure },
            emoji = { !compact && ime.engine.emojiAvailable }, canUndo = { ime.engine.canUndoAutocorrection },
            clipboard = { ime.hasPasteContent() }, history = { !compact && ime.feedback.clipboardHistory })
        val preview = if (ime.engine.secure) null else ime.clipboardPreview
        val pasteInTools = StripTool.Paste in tools
        val pasteBesideWords = !pasteInTools && idle && !choosing && !spoken && !noted && !undo && !chips &&
            ((show && toolsEnabled) || preview is ClipboardPreview.Image)
        val canPasteBesideWords = pasteBesideWords && (preview != null || ime.hasPasteContent())
        // Keep the fork's preview and Paste slot beside suggestions when it already occupies the strip.
        val clipKeys = ClipboardKeys.keys(enabled = ime.feedback.clipboardKeys && !compact,
            free = idle && !choosing && !spoken && !noted && !chips && tools.isEmpty() && !pasteBesideWords,
            secure = { ime.engine.secure }, history = { ime.feedback.clipboardHistory })
        clipKeysRow.visibility = if (clipKeys.isNotEmpty()) VISIBLE else GONE
        clipCopy.visibility = if (ClipKey.Copy in clipKeys) VISIBLE else GONE
        clipPaste.visibility = if (ClipKey.Paste in clipKeys) VISIBLE else GONE
        clipHistory.visibility = if (ClipKey.Clipboard in clipKeys) VISIBLE else GONE
        noticeRow.visibility = if (noted) VISIBLE else GONE
        undoBox.visibility = if (undo) VISIBLE else GONE
        // A note that came with text ("Stopped at 1 minute") shares the line with Undo, which then takes only its width,
        // and the menu key shrinks to ⋯ as it does beside suggestions, so the note isn't cut short.
        val shared = undo && spoken
        (undoBox.layoutParams as LinearLayout.LayoutParams).apply {
            if ((weight == 0f) != shared) { width = if (shared) LinearLayout.LayoutParams.WRAP_CONTENT else 0; weight = if (shared) 0f else 1f; undoBox.layoutParams = this }
        }
        // Beside a note, Undo is its ↶ alone, named for TalkBack, so the note can be read whole (on two lines if it
        // needs them) at 360 dp and large text; once the note goes, the chip has its words again.
        val look = undoLook(shared)
        if (undoChip.text.isEmpty() == look.label) {
            undoChip.text = if (look.label) context.getString(R.string.keyboard_undo_dictation) else ""
            undoChip.contentDescription = if (look.label) null else context.getString(R.string.keyboard_undo_dictation)
            undoChip.compoundDrawablePadding = if (look.label) dp(6) else 0
            undoChip.setPadding(dp(if (look.label) 12 else 13), 0, dp(if (look.label) 14 else 13), 0)
        }
        if (statusText.maxLines != look.noteLines) {
            // Two lines of 14 dp fit the strip's 44 dp only set close together, and Chinese's taller lines only a little
            // smaller: the note shrinks, down to 10 dp, only as far as it must. In dp as the strip's other words.
            statusText.maxLines = look.noteLines
            statusText.includeFontPadding = look.noteLines == 1
            statusText.setLineSpacing(0f, if (look.noteLines == 1) 1f else 0.85f)
            if (look.noteLines == 1) {
                statusText.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE)
                statusText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            } else statusText.setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, TypedValue.COMPLEX_UNIT_DIP)
        }
        inlineArea.visibility = if (chips) VISIBLE else GONE
        toolsKey.visibility = if (swap) VISIBLE else GONE
        toolsKey.isActivated = pinned
        toolsKey.contentDescription = context.getString(if (pinned) R.string.keyboard_tools_hide else R.string.keyboard_tools_show)
        slotRow.visibility = if (show) VISIBLE else GONE
        toolsRow.visibility = if (tools.isNotEmpty()) VISIBLE else GONE
        toolEmoji.visibility = if (StripTool.Emoji in tools) VISIBLE else GONE
        val textPreview = preview is ClipboardPreview.Text
        val source = (preview as? ClipboardPreview.Text)?.takeIf { pasteInTools && ime.feedback.offerCopiedParts }
        if (source != partSource) {
            partSource = source
            val part = source?.let { CopiedParts.find(it.text) }
            partChip.text = part
            partChip.contentDescription = part?.let { context.getString(R.string.keyboard_paste_copied, it) }
            if (part == null) partChip.visibility = GONE
        }
        toolPaste.draw(pasteInTools, preview, defaultWidth = 40)
        suggestionTextPaste.draw(pasteBesideWords && textPreview, preview, defaultWidth = 56)
        suggestionPaste.draw(pasteBesideWords && !textPreview, preview, defaultWidth = 44, enabled = canPasteBesideWords)
        toolSettings.visibility = if (StripTool.Settings in tools) VISIBLE else GONE
        toolClipboard.visibility = if (StripTool.Clipboard in tools) VISIBLE else GONE
        toolUndo.visibility = if (StripTool.Undo in tools) VISIBLE else GONE
        statusText.visibility = if (idle && !show && !chips && (!undo || spoken) && !noted && tools.isEmpty() && (!pasteBesideWords || preview == null || hint != holdHint)) VISIBLE else GONE
        menuKey.text = context.getString(when {
            choosing -> R.string.keyboard_menu_done
            show || shared || chips || clipKeys.isNotEmpty() || partChip.text.isNotEmpty() -> R.string.keyboard_menu_more
            else -> R.string.keyboard_menu_open
        })
        menuKey.contentDescription = context.getString(if (choosing) R.string.keyboard_menu_done else R.string.keyboard_menu)
    }
    /** The menu opened: the hint line shows its page's title and goes back a page when tapped. */
    fun menuOpened() { statusText.isClickable = true }
    fun menuClosed() {
        statusText.isClickable = false
        menuKey.text = context.getString(R.string.keyboard_menu_open)
        title(hint, false)
    }
    fun title(text: String, showClipboardClear: Boolean) {
        statusText.text = text
        clearClipboardKey.visibility = if (showClipboardClear) VISIBLE else GONE
    }

    /** Shows [phase]'s strip; [note] says [hint] is a dictation's note. The caller has already closed the menu if
     * dictation is running. */
    fun status(phase: SpeechPhase, hint: String, menuVisible: Boolean, note: Boolean = false) {
        this.hint = hint
        noting = note && phase == SpeechPhase.Idle
        val wasIdle = idleRow.visibility == VISIBLE
        idle = phase == SpeechPhase.Idle
        val processing = phase == SpeechPhase.Transcribing
        if (!menuVisible) { statusText.isClickable = false; menuKey.text = context.getString(R.string.keyboard_menu_open); statusText.text = hint }
        if (idle != wasIdle) showIdle(idle)
        spinner.visibility = if (processing) VISIBLE else GONE
        check.visibility = if (!idle && !processing) VISIBLE else GONE
        hexKey.contentDescription = context.getString(when {
            idle -> R.string.keyboard_hex
            processing -> R.string.keyboard_transcribing
            else -> R.string.keyboard_finish_dictation
        })
        // Set just after the bar shows, so the live region announces it.
        val state = context.getString(if (processing) R.string.keyboard_transcribing else R.string.keyboard_recording)
        if (idle) scope.contentDescription = null else scope.postDelayed({ if (!this.idle) scope.contentDescription = state }, 200)
        if (idle || phase == SpeechPhase.Opening) scope.clear()
    }
    /** Before [status]: this phase's hint and whether it is idle, so the caller can close the menu first. */
    fun prepare(phase: SpeechPhase, hint: String) { this.hint = hint; idle = phase == SpeechPhase.Idle }
    fun setLevel(value: Float) = scope.push(value)

    /** Idle: suggestions and the Hex mark. Dictating: the mark is ✓ and the well grows out of it, leftwards (or
     * rightwards with the Hex key on the left). */
    private fun showIdle(idle: Boolean) {
        reveal?.cancel(); reveal = null
        idleRow.visibility = if (idle) VISIBLE else GONE
        well.visibility = if (idle) GONE else VISIBLE
        cancelKey.visibility = if (idle) GONE else VISIBLE
        mark.visibility = if (idle) VISIBLE else GONE
        hexFace.background = if (idle) pressable(android.graphics.Color.TRANSPARENT) else pressable(key)
        well.clipBounds = null
        if (idle || !ValueAnimator.areAnimatorsEnabled()) return
        cancelKey.alpha = 0f
        reveal = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240; interpolator = DecelerateInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                val w = well.width
                if (w > 0) well.clipBounds = if (hexKeyLeft) Rect(0, 0, (w * f).roundToInt(), well.height)
                    else Rect((w * (1 - f)).roundToInt(), 0, w, well.height)
                cancelKey.alpha = f
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (reveal === animation) { well.clipBounds = null; cancelKey.alpha = 1f; reveal = null }
                }
            })
            start()
        }
    }

    fun cancelGestures() {
        removeCallbacks(hold)
        held = false; tracking = false
        hexKey.isPressed = false
    }

    override fun onDetachedFromWindow() {
        cancelGestures()
        reveal?.cancel(); reveal = null; well.clipBounds = null
        super.onDetachedFromWindow()
    }

    /** A slot's word: [StripText.SIZE] when it fits, smaller (down to [StripText.MIN]) before the
     * strip ellipsizes it. The slot's width arrives as the measure spec, so nothing waits for layout. */
    private class Word(context: Context) : TextView(context) {
        private val measure = TextPaint()

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
                val available = MeasureSpec.getSize(widthMeasureSpec) - compoundPaddingLeft - compoundPaddingRight
                measure.set(paint)
                val fitted = fitTextSize(available.toFloat(), StripText.SIZE, StripText.MIN) { sp ->
                    measure.textSize = dpToPx(sp, resources.displayMetrics)
                    ceil(measure.measureText(text, 0, text.length))
                }
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, fitted)
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    private inner class PasteButton(wideText: Boolean = false) : FrameLayout(context) {
        private val iconView = icon(R.drawable.ic_paste)
        private val thumbnail = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = shape(key, dp(6).toFloat())
            clipToOutline = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        private val excerpt = TextView(context).apply {
            useInter(500)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
            setTextColor(ink)
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(5), 0, dp(5), 0)
            background = shape(key, dp(6).toFloat())
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        private var drawn: ClipboardPreview? = null
        val showsText get() = visibility == VISIBLE && excerpt.visibility == VISIBLE

        init {
            isFocusable = true
            addView(View(context).apply {
                isDuplicateParentStateEnabled = true
                background = pressable(android.graphics.Color.TRANSPARENT)
            }, LayoutParams(pill, pill, Gravity.CENTER))
            addView(iconView, LayoutParams(dp(19), dp(19), Gravity.CENTER))
            addView(thumbnail, LayoutParams(dp(26), dp(26), Gravity.CENTER))
            val textWidth = if (wideText) LayoutParams.MATCH_PARENT else dp(50)
            addView(excerpt, LayoutParams(textWidth, dp(26), Gravity.CENTER).apply {
                if (wideText) {
                    leftMargin = dp(9)
                    rightMargin = dp(9)
                }
            })
            setOnClickListener { host.flushRollover(); ime.pasteClipboard() }
        }

        fun fitTextWidth(available: Int) {
            layoutParams.width = available.coerceIn(0, dp(168))
        }

        fun draw(shown: Boolean, preview: ClipboardPreview?, defaultWidth: Int, enabled: Boolean = true) {
            val item = if (shown) preview else null
            visibility = if (shown) VISIBLE else GONE
            isEnabled = enabled
            alpha = if (enabled) 1f else 0.45f
            iconView.visibility = if (item == null) VISIBLE else GONE
            thumbnail.visibility = if (item is ClipboardPreview.Image) VISIBLE else GONE
            excerpt.visibility = if (item is ClipboardPreview.Text) VISIBLE else GONE
            if (item !is ClipboardPreview.Text && layoutParams.width != dp(defaultWidth)) {
                layoutParams = layoutParams.apply { width = dp(defaultWidth) }
            }
            if (item != drawn) {
                drawn = item
                thumbnail.setImageBitmap((item as? ClipboardPreview.Image)?.thumbnail)
                excerpt.text = (item as? ClipboardPreview.Text)?.let { JustCopied.label(it.text).take(120) }.orEmpty()
            }
            contentDescription = when (item) {
                is ClipboardPreview.Image -> context.getString(R.string.keyboard_paste_image)
                is ClipboardPreview.Text -> context.getString(R.string.keyboard_paste_copied, excerpt.text)
                null -> context.getString(R.string.keyboard_tool_paste)
            }
            if (item != null && !isLongClickable) {
                setOnLongClickListener { ime.dismissClipboardPreview(); true }
                ViewCompat.replaceAccessibilityAction(this,
                    AccessibilityActionCompat.ACTION_LONG_CLICK,
                    context.getString(R.string.keyboard_note_dismiss)) { _, _ -> ime.dismissClipboardPreview(); true }
            } else if (item == null && isLongClickable) {
                setOnLongClickListener(null)
                isLongClickable = false
                ViewCompat.removeAccessibilityAction(this, android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK)
            }
        }
    }

    /** One of the strip's tools: its icon on the strip's line, with the cancel key's round press. */
    private fun toolButton(res: Int, label: Int, action: () -> Unit) = FrameLayout(context).apply {
        isFocusable = true; contentDescription = context.getString(label)
        addView(View(context).apply { isDuplicateParentStateEnabled = true; background = pressable(android.graphics.Color.TRANSPARENT) },
            LayoutParams(pill, pill, Gravity.CENTER))
        addView(icon(res), LayoutParams(dp(19), dp(19), Gravity.CENTER))
        setOnClickListener { host.flushRollover(); action() }
    }
    private fun icon(res: Int) = ImageView(context).apply { setImageResource(res); imageTintList = ColorStateList.valueOf(ink) }
    private fun shape(fill: Int, radius: Float) = GradientDrawable().apply { setColor(fill); cornerRadius = radius }
    private fun pressable(fill: Int) = android.graphics.drawable.StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color(R.color.pressed)) })
        addState(intArrayOf(), GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(fill) })
    }
}

/** [size] in dp as pixels. The strip's words are in dp, not sp: as Gboard's suggestions (Gboard 15.1, emulator),
 * they keep their size whatever the system font size, so a larger font never crowds the strip. */
private fun dpToPx(size: Float, metrics: DisplayMetrics): Float =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, size, metrics)

/** How Undo dictation looks beside the hint line: while a dictation's note shares the line ([shared]) the chip is its
 * ↶ alone and the note may take two lines; otherwise the chip says "Undo dictation" and the line is one. */
internal data class UndoLook(val label: Boolean, val noteLines: Int)
internal fun undoLook(shared: Boolean) = if (shared) UndoLook(label = false, noteLines = 2) else UndoLook(label = true, noteLines = 1)
