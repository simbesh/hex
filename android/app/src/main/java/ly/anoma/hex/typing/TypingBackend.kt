package ly.anoma.hex.typing

/** One engine owns tap readings, space corrections, next words and gestures together. */
internal interface TypingBackend {
    data class Tap(val text: String, val x: Double, val y: Double)
    data class Result(val words: List<String> = emptyList(), val correction: String? = null)
    fun words(before: String, token: String, taps: List<Tap>, grid: KeyGrid?, swears: Boolean): Result
    fun swipe(before: String, xs: DoubleArray, ys: DoubleArray, times: DoubleArray?, count: Int,
              grid: KeyGrid, swears: Boolean): List<String>
}
