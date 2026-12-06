package ly.anoma.hex.typing

import com.google.android.keyboard.client.delight5.Decoder
import com.google.android.keyboard.client.delight5.JniUtil
import java.io.File
import ly.anoma.hex.typing.GboardWire.Companion.encode
import ly.anoma.hex.typing.GboardWire.Companion.read

/** Lives only in the decoder service process. Each query has its own synthetic editor session. */
internal class GboardNative @JvmOverloads constructor(private val directory: File, private val personal: GboardPersonalModel? = null) {
    private var version = 1
    init {
        require(GboardModelFile.verified(directory))
        System.load(File(directory, "decoder.so").absolutePath)
        // Disable native tracing and crash files. Only the explicit personal models persist words.
        JniUtil.init("/dev/null".toByteArray(), false, false)
    }

    private fun start(before: String, token: String, grid: KeyGrid, swears: Boolean) {
        // The native gesture decoder retains its previous trace even after ending a
        // session or aborting composition. Reset it before replaying a full query.
        version = 1
        run {
            Decoder.createOrResetDecoderNative(encode {
                message(1) {
                    message(1) {
                        text(1, "en"); text(2, "US"); text(3, "!?;,:\"()'-/@_")
                        text(4, "([{&«„“"); text(5, "।॥.,;:!?‽)]}%&»”")
                        text(7, " \t\n.,;:!?()[]{}\"/\\|<>+=*&^%$#@~`।॥。？！")
                        text(8, "'-"); text(9, "#@&._*"); text(10, " ")
                        text(11, "؟।॥.?‽!\n。？！"); text(17, "¡¿\n"); text(22, ". "); text(23, ".")
                    }
                    text(3, "/dev/null")
                }
            })
            check(Decoder.loadLanguageModelNative(encode {
                message(1) { number(1, 1); text(4, File(directory, "english.dict").absolutePath); text(7, "en"); text(8, "US") }
            }))
            Decoder.beginSessionNative(byteArrayOf())
        }
        personal?.load()
        Decoder.setKeyboardLayoutNative(encode { message(1) {
            float(1, grid.pitchX); float(2, grid.pitchY)
            float(3, grid.centres.values.maxOf { it.x } + grid.pitchX / 2)
            float(4, grid.space?.bottom ?: (grid.bottomY + grid.pitchY * 1.5))
            for ((letter, point) in grid.centres) message(5) {
                number(1, letter.code); float(2, point.x); float(3, point.y)
                float(4, grid.pitchX); float(5, grid.pitchY); text(9, letter.toString())
            }
            val space = grid.space
            if (space != null) message(5) {
                number(1, 32); float(2, (space.left + space.right) / 2); float(3, space.centreY)
                float(4, space.right - space.left); float(5, space.bottom - space.top); text(9, " "); number(10, 62)
            }
        } })
        Decoder.setRuntimeParamsNative(encode { message(1) {
            flag(1, true); flag(2, false) // Queries never learn; only confirmed-word updates write personal history.
            flag(4, !swears) // Native block_offensive_words preference.
            flag(6, true); number(7, 1)
            number(16, 120); number(17, 15); number(18, 40); number(19, 2)
            flag(26, true); flag(37, true); flag(38, true); flag(39, true)
            message(55) { flag(1, true); flag(2, true) }
        } })
        Decoder.setDecodeModeNative(encode { number(2, 1) })
        val context = read(Decoder.parseInputContextNative(encode {
            text(1, before.takeLast(1024)); text(2, token); text(3, ""); message(7) { number(2, version) }
        }))
        version = context.number(5).toInt()
    }

    fun words(before: String, token: String, taps: List<TypingBackend.Tap>, grid: KeyGrid?, swears: Boolean): TypingBackend.Result {
        val keys = grid ?: defaultGrid
        val replay = taps.isNotEmpty() && taps.joinToString("") { it.text } == token
        start(before, if (replay) "" else token, keys, swears)
        if (replay) taps.forEachIndexed { index, tap ->
            val pressed = read(Decoder.onKeyPressNative(encode {
                message(1) { message(1) { tap(tap.text, tap.x, tap.y, index * 100) } }
                message(2) { number(2, version) }
            })).message(2)
            version = pressed.number(1).toInt()
        }
        val state = read(Decoder.decodeNative(encode { number(1, 10); message(7) { number(2, version) } })).message(2)
        version = state.number(1).toInt()
        val candidates = state.message(3).messages(1).map { it.text(2) }.filter { it.isNotBlank() }.distinct()
        var correction: String? = null
        if (replay) {
            // Ask the decoder what a space would commit; never infer correction from candidate order.
            val point = keys.space
            val committed = read(Decoder.onKeyPressNative(encode {
                message(1) { message(1) { tap(" ", ((point?.left ?: 0.0) + (point?.right ?: keys.pitchX * 10)) / 2,
                    point?.centreY ?: (keys.bottomY + keys.pitchY), taps.size * 100) } }
                message(2) { number(2, version) }
            })).message(2)
            version = committed.number(1).toInt()
            val commit = committed.message(2).text(3)
            correction = commit.takeIf { it.endsWith(' ') }?.dropLast(1)?.takeIf { it.isNotEmpty() && it != token }
        }
        return TypingBackend.Result(candidates, correction)
    }

    fun swipe(before: String, xs: DoubleArray, ys: DoubleArray, times: DoubleArray?, count: Int,
              grid: KeyGrid, swears: Boolean): List<String> {
        require(count in 2..2048 && count <= xs.size && count <= ys.size)
        start(before, "", grid, swears)
        val state = read(Decoder.decodeNative(encode {
            number(1, 10); flag(6, true); message(7) { number(2, version) }
            message(2) {
                flag(2, true)
                repeat(count) { index -> message(1) {
                    number(1, if (index == 0) 3 else if (index == count - 1) 1 else 2)
                    number(2, 0); float(3, xs[index]); float(4, ys[index])
                    val elapsed = times?.getOrNull(index)?.let { ((it - times[0]) * 1000).toLong().coerceIn(0, 60000) } ?: (index * 16L)
                    number(5, elapsed); number(25, elapsed)
                } }
            }
        })).message(2)
        version = state.number(1).toInt()
        return (listOf(state.message(2).text(6)) + state.message(3).messages(1).map { it.text(2) })
            .filter { it.isNotBlank() }.distinct()
    }

    private fun GboardWire.tap(text: String, x: Double, y: Double, time: Int) {
        number(1, 0); float(3, x); float(4, y); number(5, time); number(25, time)
        // The native virtual-key event takes a Unicode codepoint, not an Android keycode.
        number(6, text.first().code)
    }

    companion object {
        val defaultGrid = KeyGrid(buildMap {
            listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").forEachIndexed { row, letters ->
                letters.forEachIndexed { col, ch -> put(ch, KeyPoint((col + (10 - letters.length) / 2.0 + .5) * 40, (row + .5) * 56)) }
            }
        }, 40.0, 56.0, KeyRect(80.0, 168.0, 320.0, 224.0))
    }
}
