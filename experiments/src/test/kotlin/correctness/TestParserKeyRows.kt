package correctness

import org.cfl_idr_with_gll.ParserKeyRows
import org.cfl_idr_with_gll.FactIdIndex
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import kotlin.random.Random

class TestParserKeyRows {
    private fun oracle(a: Int, b: Int): Long = ByteBuffer.allocate(8).putInt(a).putInt(b).getLong(0)

    @Test fun `full signed pairs retain stable IDs across page growth in both layouts`() {
        val random = Random(1621711)
        val special = listOf(0 to 0, Int.MIN_VALUE to Int.MAX_VALUE, -1 to Int.MIN_VALUE,
            Int.MAX_VALUE to -1, 0 to -1, 1 to 0, -1 to 0)
        val pairs = special + List(50000) { random.nextInt() to random.nextInt() }
        val arrayCounts = HashMap<String, Int>()
        for (mode in listOf("columns", "interleaved")) {
            val rows = ParserKeyRows(mode)
            assertEquals(0, rows.size); assertEquals(0L, rows.payloadBytes)
            for ((id, pair) in pairs.withIndex()) assertEquals(id, rows.add(pair.first, pair.second))
            assertEquals(pairs.size, rows.size)
            for ((id, pair) in pairs.withIndex()) {
                assertEquals(pair.first, rows.first(id)); assertEquals(pair.second, rows.second(id))
                assertEquals(oracle(pair.first, pair.second), rows.keyOf(id), "$mode row $id")
            }
            assertTrue(rows.payloadBytes >= pairs.size * 8L)
            assertTrue(rows.payloadBytes < pairs.size * 8L + 32768L)
            arrayCounts[mode] = rows.backingArrays
        }
        assertEquals(2 * arrayCounts.getValue("interleaved"), arrayCounts.getValue("columns"))
    }

    @Test fun `ID index rehashes see only fully published immutable row keys`() {
        val random = Random(70162)
        for (mode in listOf("columns", "interleaved")) {
            val rows = ParserKeyRows(mode)
            val index = FactIdIndex { id ->
                assertTrue(id in 0 until rows.size, "read unpublished row $id")
                rows.keyOf(id)
            }
            val expected = LinkedHashMap<Long, Int>()
            repeat(60000) { operation ->
                val a = if (operation % 7 == 0) Int.MIN_VALUE else random.nextInt()
                val b = if (operation % 5 == 0) -1 else random.nextInt()
                val key = oracle(a, b)
                val prior = expected[key] ?: -1
                val candidate = rows.size
                assertEquals(prior, index.putIfAbsent(key, candidate))
                if (prior < 0) { assertEquals(candidate, rows.add(a, b)); expected[key] = candidate }
                assertEquals(expected[key], index[key])
                assertEquals(expected[key], index.putIfAbsent(key, rows.size))
            }
            expected.forEach { (key, id) -> assertEquals(id, index[key]) }
            assertEquals(expected.size, rows.size)
        }
    }

    @Test fun `mode is explicit and unknown storage is rejected`() {
        assertEquals("columns", ParserKeyRows("columns").mode)
        assertEquals("interleaved", ParserKeyRows("INTERLEAVED").mode)
        assertThrows(IllegalArgumentException::class.java) { ParserKeyRows("interlevad") }
    }
}
