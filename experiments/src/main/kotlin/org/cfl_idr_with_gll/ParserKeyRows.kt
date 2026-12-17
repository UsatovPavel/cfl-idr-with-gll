package org.cfl_idr_with_gll

/** Append-only immutable parser keys. Integer IDs are published after both components. */
internal class ParserKeyRows(requestedMode: String) {
    val mode: String = normalizeMode(requestedMode)
    private val interleaved = mode == "interleaved"
    private val firstPages = ArrayList<IntArray>()
    private val secondPages = ArrayList<IntArray>()
    private val pairPages = ArrayList<LongArray>()
    var size: Int = 0
        private set
    val backingArrays: Int get() = if (interleaved) pairPages.size else firstPages.size + secondPages.size
    val payloadBytes: Long get() = if (interleaved) pairPages.size.toLong() * 4096 * Long.SIZE_BYTES
        else (firstPages.size.toLong() + secondPages.size) * 4096 * Int.SIZE_BYTES

    fun add(first: Int, second: Int): Int {
        check(size < Int.MAX_VALUE - 1) { "compact parser integer ID capacity exhausted" }
        val id = size
        if (interleaved) {
            if (id ushr 12 == pairPages.size) pairPages.add(LongArray(4096))
            pairPages[id ushr 12][id and 4095] = pair(first, second)
        } else {
            if (id ushr 12 == firstPages.size) {
                firstPages.add(IntArray(4096)); secondPages.add(IntArray(4096))
            }
            firstPages[id ushr 12][id and 4095] = first
            secondPages[id ushr 12][id and 4095] = second
        }
        // Rehash may read this row only after both immutable components exist.
        size++
        return id
    }
    fun first(id: Int): Int = if (interleaved) (pairPages[id ushr 12][id and 4095] ushr 32).toInt()
        else firstPages[id ushr 12][id and 4095]
    fun second(id: Int): Int = if (interleaved) pairPages[id ushr 12][id and 4095].toInt()
        else secondPages[id ushr 12][id and 4095]
    fun keyOf(id: Int): Long = if (interleaved) pairPages[id ushr 12][id and 4095]
        else pair(firstPages[id ushr 12][id and 4095], secondPages[id ushr 12][id and 4095])

    companion object {
        fun normalizeMode(value: String): String = value.lowercase().also {
            require(it == "columns" || it == "interleaved") { "invalid compact key-row storage '$value'" }
        }
        private fun pair(first: Int, second: Int): Long =
            (first.toLong() shl 32) or (second.toLong() and 0xffffffffL)
    }
}
