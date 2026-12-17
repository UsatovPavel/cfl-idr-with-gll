package org.cfl_idr_with_gll

/** Source IDs stay stable; the next link is used only for immutable final-state facts. */
internal class FactCompletionLinks(requestedMode: String) {
    val mode: String = normalizeMode(requestedMode)
    private val ranked = mode == "ranked"
    private val pages = ArrayList<IntArray>()
    private val finalFlags = ArrayList<LongArray>()
    private val wordPrefixes = ArrayList<IntArray>()
    var size = 0
        private set
    var finalCount = 0
        private set
    val payloadBytes: Long get() = pages.size.toLong() * 4096 * Int.SIZE_BYTES +
        finalFlags.size.toLong() * 64 * Long.SIZE_BYTES + wordPrefixes.size.toLong() * 64 * Int.SIZE_BYTES

    fun add(isFinal: Boolean): Int {
        check(size < Int.MAX_VALUE - 1) { "compact parser integer ID capacity exhausted" }
        val id = size
        if (ranked) {
            val page = id ushr 12
            if (page == finalFlags.size) {
                finalFlags.add(LongArray(64))
                wordPrefixes.add(IntArray(64))
            }
            val word = (id and 4095) ushr 6
            val bit = id and 63
            // Global rank before this word. Later appends only set higher bits,
            // so the address of any already-published final fact stays stable.
            if (bit == 0) wordPrefixes[page][word] = finalCount
            if (isFinal) {
                finalFlags[page][word] = finalFlags[page][word] or (1L shl bit)
                appendLink(finalCount)
            }
        } else appendLink(id)
        if (isFinal) finalCount++
        size++
        return id
    }

    private fun appendLink(index: Int) {
        if (index ushr 12 == pages.size) pages.add(IntArray(4096))
        pages[index ushr 12][index and 4095] = -1
    }

    private fun linkIndex(id: Int): Int {
        if (!ranked) return id
        val page = id ushr 12
        val word = (id and 4095) ushr 6
        val bit = id and 63
        val flags = finalFlags[page][word]
        check(flags and (1L shl bit) != 0L) { "completion link requested for a nonfinal fact" }
        // For bit 63, subtraction wraps to Long.MAX_VALUE: exactly the lower bits.
        return wordPrefixes[page][word] + java.lang.Long.bitCount(flags and ((1L shl bit) - 1L))
    }

    operator fun get(id: Int): Int {
        val index = linkIndex(id)
        return pages[index ushr 12][index and 4095]
    }

    operator fun set(id: Int, next: Int) {
        val index = linkIndex(id)
        pages[index ushr 12][index and 4095] = next
    }
    companion object {
        fun normalizeMode(value: String): String = value.lowercase().also {
            require(it == "dense" || it == "ranked") { "invalid completion-link storage '$value'" }
        }
    }
}
