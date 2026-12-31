package ly.anoma.hex.keyboard

import android.content.ClipboardManager

/** Watches only while a strip is visible. Persistent history and remote sync have independent lifetimes. */
internal class StripClipboard(private val ime: HexKeyboard, private val clipboard: ClipboardManager,
                              private val inField: () -> Boolean) {
    private val feedback get() = ime.feedback
    private val engine get() = ime.engine
    private val clipboardPreviews by lazy { ClipboardPreviews(ime, clipboard) { engine.clipboardChanged() } }
    private val clipboardPaster by lazy { ClipboardPaster(ime, clipboard) }
    val clipboardPreview get() = clipboardPreviews.preview
    private var hasClip = false
    private var savedPaste: ClipboardEntry? = null
    private val clipboardChanged = ClipboardManager.OnPrimaryClipChangedListener { refreshClipboard() }
    private var watchingClipboard = false

    private fun refreshClipboard() {
        val oldClip = hasClip
        val oldSaved = savedPaste
        hasClip = watchingClipboard && clipboard.hasPrimaryClip()
        val allowed = watchingClipboard && inField() && !engine.secure
        savedPaste = if (allowed && !hasClip && feedback.clipboardHistory)
            ClipboardRules.latestCopy(ClipboardHistory.items(ime)) else null
        val images = allowed && (feedback.fork.pasteCopiedImages || feedback.keyboardTools ||
            (feedback.fork.screenshotFolder != null && clipboard.primaryClipDescription?.isScreenshot() == true))
        clipboardPreviews.refresh(images = images,
            text = allowed && feedback.keyboardTools && feedback.offerCopied, saved = savedPaste)
        if (oldClip != hasClip || oldSaved?.content != savedPaste?.content) engine.clipboardChanged()
    }

    fun watch(visible: Boolean) {
        val watch = visible && (feedback.keyboardTools || feedback.fork.pasteCopiedImages || feedback.fork.screenshotFolder != null)
        if (watch != watchingClipboard) {
            watchingClipboard = watch
            if (watch) clipboard.addPrimaryClipChangedListener(clipboardChanged)
            else clipboard.removePrimaryClipChangedListener(clipboardChanged)
        }
        refreshClipboard()
    }

    fun hasPasteContent() = if (watchingClipboard) hasClip || savedPaste != null else clipboard.hasPrimaryClip()
    fun dismissClipboardPreview() { clipboardPreview?.let(clipboardPreviews::dismiss) }

    fun pasteClipboard() {
        val shown = clipboardPreview
        val saved = savedPaste?.content
        refreshClipboard()
        if ((shown != null && shown != clipboardPreview) || saved != savedPaste?.content) return
        if (saved != null) clipboardPaster.pasteSaved(saved)
        else clipboardPaster.pasteCurrent(clipboardPreview)
    }

    fun pastePart(source: ClipboardPreview.Text) {
        if (!feedback.offerCopiedParts || !feedback.offerCopied || !feedback.keyboardTools || engine.secure) return
        refreshClipboard()
        if (source != clipboardPreview) return
        val part = CopiedParts.find(source.text) ?: return
        if (ime.currentInputConnection?.commitText(part, 1) == true) {
            engine.pasted()
            clipboardPreviews.dismiss(source)
        }
    }

    fun historyChanged() {
        if (watchingClipboard && !hasClip) refreshClipboard()
    }

    fun pasteSaved(content: ClipboardContent) = clipboardPaster.pasteSaved(content)
    fun close() = clipboardPreviews.close()
}
