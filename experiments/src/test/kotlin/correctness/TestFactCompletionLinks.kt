package correctness

import org.cfl_idr_with_gll.FactCompletionLinks
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.lang.management.ManagementFactory
import kotlin.random.Random

class TestFactCompletionLinks {
    @Test fun `rank keeps every fact ID and mutable final link stable across all page boundaries`() {
        val count=300003
        for(pattern in 0..3) {
            val final=BooleanArray(count) { when(pattern) { 0->false;1->true;2->it%2==0;else->it%127==0 } }
            val random=Random(162117+pattern);val expected=IntArray(count) { random.nextInt() }
            for(mode in listOf("dense","ranked")) {
                val links=FactCompletionLinks(mode)
                assertEquals(0,links.size);assertEquals(0,links.finalCount);assertEquals(0L,links.payloadBytes)
                for(id in 0 until count) {
                    assertEquals(id,links.add(final[id]))
                    if(final[id]) { assertEquals(-1,links[id]);links[id]=expected[id] }
                }
                assertEquals(count,links.size);assertEquals(final.count { it },links.finalCount)
                for(id in 0 until count)if(final[id])assertEquals(expected[id],links[id],"$mode pattern=$pattern id=$id")
                for(id in 0 until count)if(final[id])links[id]=if(id%2==0)Int.MIN_VALUE else Int.MAX_VALUE
                for(id in 0 until count)if(final[id])assertEquals(if(id%2==0)Int.MIN_VALUE else Int.MAX_VALUE,links[id])
            }
        }
    }
    @Test fun `dense and ranked payloads obey the declared page cost including all-final inputs`() {
        for(count in listOf(1,63,64,65,4095,4096,4097,262143,262144,262145)) {
            for(pattern in 0..2) {
                val dense=FactCompletionLinks("dense");val ranked=FactCompletionLinks("ranked")
                repeat(count) { val final=when(pattern) { 0->false;1->true;else->it%127==0 };dense.add(final);ranked.add(final) }
                assertEquals(dense.finalCount,ranked.finalCount)
                assertTrue(ranked.payloadBytes*64<=dense.payloadBytes*67,"count=$count pattern=$pattern")
                if(count>=4096 && pattern==0)assertTrue(ranked.payloadBytes*16<dense.payloadBytes)
            }
        }
        assertEquals("ranked",FactCompletionLinks("RaNkEd").mode)
        assertThrows(IllegalArgumentException::class.java) { FactCompletionLinks("typo") }
    }
    @Test fun `sparse final facts do not allocate a next-link integer for every parser fact`() {
        repeat(3) { val warm=FactCompletionLinks("ranked");repeat(30000) { warm.add(it%1024==0) } }
        val bean=ManagementFactory.getThreadMXBean()
        assumeTrue(bean is com.sun.management.ThreadMXBean);bean as com.sun.management.ThreadMXBean
        assumeTrue(bean.isThreadAllocatedMemorySupported);bean.isThreadAllocatedMemoryEnabled=true
        val thread=Thread.currentThread().id;val before=bean.getThreadAllocatedBytes(thread)
        val links=FactCompletionLinks("ranked")
        repeat(8000000) { if(links.add(it%1024==0)!=it)fail<Unit>("fact ID changed") }
        val allocated=bean.getThreadAllocatedBytes(thread)-before
        assertEquals(8000000,links.size);assertEquals(7813,links.finalCount)
        assertTrue(allocated<4L*1024*1024,"allocated $allocated bytes")
        assertTrue(links.payloadBytes<4L*1024*1024)
        assertEquals(-1,links[7999488]);links[7999488]=123;assertEquals(123,links[7999488])
    }
}
