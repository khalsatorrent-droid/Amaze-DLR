package com.khalsatorrent.amazedlr.stream

/** Removes what some servers put in front of the parts of a stream. */
object StreamCleaner {
    private const val PACKET = 188
    private const val SYNC = 0x47.toByte()

    fun clean(data: ByteArray): ByteArray = when {
        data.size < 10 || data[0] == SYNC -> data
        startsWith(data, "ID3") -> data.copyOfRange(tagLength(data).coerceAtMost(data.size), data.size)
        // Some sites hide video parts behind a tiny picture so that they look like images.
        data[0] == 0x89.toByte() || data[0] == 0xFF.toByte() && data[1] == 0xD8.toByte() || startsWith(data, "GIF8") || startsWith(data, "BM") -> {
            val start = (1 until (data.size - 2 * PACKET).coerceAtMost(256 * 1024)).firstOrNull {
                data[it] == SYNC && data[it + PACKET] == SYNC && data[it + 2 * PACKET] == SYNC
            }
            if (start == null) data else data.copyOfRange(start, data.size)
        }
        else -> data
    }

    private fun startsWith(data: ByteArray, text: String) = text.indices.all { data[it] == text[it].code.toByte() }

    /** Length of a time stamp tag in front of sound; each byte of the size carries seven bits. */
    private fun tagLength(data: ByteArray): Int = 10 + (6..9).fold(0) { sum, i -> (sum shl 7) or (data[i].toInt() and 0x7F) }
}
