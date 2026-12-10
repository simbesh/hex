package ly.anoma.hex.keyboard

internal object JustCopied {
    /** The first nonblank line fits the single-line clipboard preview. */
    fun label(text: String) = ClipboardRules.preview(text).lineSequence().first()
}
