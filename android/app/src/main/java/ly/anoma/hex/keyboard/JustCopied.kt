package ly.anoma.hex.keyboard

internal object JustCopied {
    const val FRESH_MS = 2 * 60 * 1000L

    /** The first nonblank line fits the single-line clipboard preview. */
    fun label(text: String) = ClipboardRules.preview(text).lineSequence().first()
}
