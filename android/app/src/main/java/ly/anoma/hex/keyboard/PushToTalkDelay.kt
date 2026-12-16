package ly.anoma.hex.keyboard

/** The Hex logo's hold threshold is independent of typing keys and the SwiftKey comma. */
internal object PushToTalkDelay {
    const val DEFAULT_MS = 350L
    val choices = listOf(100L, 150L, 200L, 250L, DEFAULT_MS)
}
