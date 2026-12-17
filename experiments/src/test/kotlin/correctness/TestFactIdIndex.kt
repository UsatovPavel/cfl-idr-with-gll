package correctness

import org.cfl_idr_with_gll.FactIdIndex
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import kotlin.random.Random

/** Catches hash collisions, lost IDs on resize, and premature reads of unpublished facts. */
class TestFactIdIndex {
    @Test fun `full keys and original fact IDs survive collisions and many shard resizes`() {
        val keys=ArrayList<Long>()
        val index=FactIdIndex { id->keys[id] }
        val expected=HashMap<Long,Int>()
        val random=Random(184162)
        val special=listOf(0L,-1L,Long.MIN_VALUE,Long.MAX_VALUE,1L shl 32,0xffffffffL)
        repeat(160_000) { operation ->
            val key=when {
                operation<special.size -> special[operation]
                operation%3==0 -> keys[random.nextInt(keys.size)]
                else -> random.nextLong()
            }
            val previous=expected[key]?:-1
            assertEquals(previous,index[key],"before insert $operation")
            val candidate=keys.size
            assertEquals(previous,index.putIfAbsent(key,candidate),"insert $operation")
            // The production parser publishes the columns immediately after insertion.
            // A resize must read existing IDs only, never this not-yet-published candidate.
            if(previous<0) { keys.add(key);expected[key]=candidate }
            assertEquals(expected[key],index[key])
            if(operation%1000==0)assertEquals(-1,index[0x1620000000000000L+operation])
        }
        assertEquals(expected.size,index.size)
        expected.forEach { (key,id)->assertEquals(id,index[key],"final key=$key") }
        assertTrue(index.payloadBytes<12L*keys.size,"index payload=${index.payloadBytes} facts=${keys.size}")
    }

    @Test fun `zero and maximum supported fact IDs are distinct from empty slots`() {
        val keys=mapOf(0 to Long.MIN_VALUE,(Int.MAX_VALUE-1) to Long.MAX_VALUE)
        val index=FactIdIndex { id->keys.getValue(id) }
        assertEquals(-1,index.putIfAbsent(Long.MIN_VALUE,0))
        assertEquals(-1,index.putIfAbsent(Long.MAX_VALUE,Int.MAX_VALUE-1))
        assertEquals(0,index[Long.MIN_VALUE]);assertEquals(Int.MAX_VALUE-1,index[Long.MAX_VALUE])
        assertEquals(0,index.putIfAbsent(Long.MIN_VALUE,17))
        assertEquals(2,index.size)
        assertThrows(IllegalArgumentException::class.java){index.putIfAbsent(5L,-1)}
        assertThrows(IllegalArgumentException::class.java){index.putIfAbsent(5L,Int.MAX_VALUE)}
        assertEquals(-1,index[5L])
    }

    @Test fun `repeated duplicate insertion preserves the first ID across resize thresholds`() {
        val keys=ArrayList<Long>()
        val index=FactIdIndex { id->keys[id] }
        repeat(20_000) { id->
            val key=(id.toLong() shl 32) or (id xor 0x7fffffff).toLong()
            assertEquals(-1,index.putIfAbsent(key,id));keys.add(key)
            repeat(5){assertEquals(id,index.putIfAbsent(key,keys.size))}
        }
        assertEquals(20_000,index.size)
        keys.forEachIndexed { id,key->assertEquals(id,index[key]) }
    }
}
