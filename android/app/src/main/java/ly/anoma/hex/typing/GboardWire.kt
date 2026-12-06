package ly.anoma.hex.typing

import java.io.ByteArrayOutputStream

/** The small protobuf subset used by the pinned decoder ABI. Unknown response fields are skipped. */
internal class GboardWire {
    private val output = ByteArrayOutputStream()
    private fun varint(value: Long) {
        var v = value
        while (v and -128L != 0L) { output.write((v.toInt() and 127) or 128); v = v ushr 7 }
        output.write(v.toInt())
    }
    fun number(field: Int, value: Long) { varint((field * 8).toLong()); varint(value) }
    fun number(field: Int, value: Int) = number(field, value.toLong())
    fun flag(field: Int, value: Boolean) = number(field, if (value) 1 else 0)
    fun bytes(field: Int, value: ByteArray) {
        varint((field * 8 + 2).toLong()); varint(value.size.toLong()); output.write(value)
    }
    fun text(field: Int, value: String) = bytes(field, value.toByteArray(Charsets.UTF_8))
    fun message(field: Int, build: GboardWire.() -> Unit) = bytes(field, encode(build))
    fun float(field: Int, value: Double) {
        varint((field * 8 + 5).toLong())
        val bits = value.toFloat().toRawBits()
        repeat(4) { output.write(bits ushr (it * 8) and 255) }
    }
    companion object {
        fun encode(build: GboardWire.() -> Unit) = GboardWire().apply(build).output.toByteArray()
        fun read(data: ByteArray): Message {
            require(data.size <= 1024 * 1024)
            var p = 0
            fun varint(): Long {
                var value = 0L
                for (shift in 0..63 step 7) {
                    require(p < data.size)
                    val b = data[p++].toInt() and 255
                    value = value or ((b and 127).toLong() shl shift)
                    if (b and 128 == 0) return value
                }
                error("Invalid varint")
            }
            val values = mutableMapOf<Int, MutableList<Any>>()
            while (p < data.size) {
                val tag = varint().toInt(); val field = tag ushr 3
                require(field > 0)
                val value: Any = when (tag and 7) {
                    0 -> varint()
                    2 -> { val n = varint(); require(n in 0..(data.size - p).toLong());
                        data.copyOfRange(p, p + n.toInt()).also { p += n.toInt() } }
                    1, 5 -> { val n = if (tag and 7 == 1) 8 else 4; require(p + n <= data.size);
                        data.copyOfRange(p, p + n).also { p += n } }
                    else -> error("Unsupported wire type")
                }
                values.getOrPut(field) { mutableListOf() }.add(value)
            }
            return Message(values)
        }
    }
    class Message(private val values: Map<Int, List<Any>>) {
        fun number(field: Int) = (values[field]?.firstOrNull() as? Long) ?: 0L
        fun text(field: Int) = (values[field]?.firstOrNull() as? ByteArray)?.toString(Charsets.UTF_8).orEmpty()
        fun messages(field: Int) = values[field].orEmpty().mapNotNull { (it as? ByteArray)?.let(::read) }
        fun message(field: Int) = messages(field).firstOrNull() ?: Message(emptyMap())
    }
}
