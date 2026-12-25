package correctness

import org.cfl_idr_with_gll.QueryPhaseStats
import org.cfl_idr_with_gll.getQueryMROverApproxStreaming
import org.cfl_idr_with_gll.getQueryMRWithInitialReturns
import org.cfl_idr_with_gll.getQueryMRWithPartialCalls
import org.cfl_idr_with_gll.models.Path
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TestQueryRefinement {
	private fun InputGraph<Int, TerminalInputLabel>.edge(from: Int, label: String, to: Int) {
		addVertex(from)
		addVertex(to)
		addEdge(from, TerminalInputLabel(Term(label)), to)
	}

	@Test
	fun `masks match explicit call loops on both ends across multiple rounds`() {
		val packed = CallLoopInputGraph()
		val plain = InputGraph<Int, TerminalInputLabel>()
		for (graph in listOf(plain, packed)) {
			graph.edge(1, "cp--7", 2)
			graph.edge(2, "op--9", 3)
			graph.edge(4, "normal", 5)
			graph.addStartVertex(4)
		}
		plain.edge(1, "op--7", 1)
		plain.edge(3, "cp--9", 3)
		packed.addCallLoops(1, true, BitSet().apply { set(7) })
		packed.addCallLoops(3, false, BitSet().apply { set(9) })
		val stats = mutableListOf<QueryPhaseStats>()
		val explicit = getQueryMROverApproxStreaming(plain, setOf(1), setOf(3, 5))
		val actual = getQueryMROverApproxStreaming(packed, setOf(1), setOf(3, 5)) { stats.add(it) }
		assertEquals(setOf(Path(1, 3)), explicit)
		assertEquals(explicit, actual)
		assertEquals(listOf("alpha", "beta", "alpha", "beta"), stats.map { it.phase })
		assertEquals(listOf(5L, 4L, 4L, 4L), stats.map { it.logicalEdges })
		assertEquals(setOf(4), packed.startVertices)
		assertEquals(3, packed.edges.values.sumOf { it.size })
	}

	@Test
	fun `physical and masked copies of a call survive together`() {
		val graph = CallLoopInputGraph()
		graph.edge(1, "op--4", 1)
		graph.addCallLoops(1, true, BitSet().apply { set(4) })
		graph.edge(1, "cp--4", 2)
		val sizes = mutableListOf<Long>()
		val paths = getQueryMROverApproxStreaming(graph, setOf(1), setOf(2)) { sizes.add(it.logicalEdges) }
		assertEquals(setOf(Path(1, 2)), paths)
		assertEquals(listOf(3L, 3L), sizes)
	}

	@Test
	fun `reject mismatched calls and fields even when their mates exist elsewhere`() {
		for (kind in listOf("p", "b")) {
			val graph = InputGraph<Int, TerminalInputLabel>()
			graph.edge(1, "o$kind--1", 2)
			graph.edge(2, "c$kind--2", 3)
			graph.edge(4, "o$kind--2", 5)
			graph.edge(5, "c$kind--1", 6)
			assertTrue(getQueryMROverApproxStreaming(graph, setOf(1, 4), setOf(3, 6)).isEmpty())
		}
	}

	@Test
	fun `return only requested distinct endpoints and validate vertices`() {
		val graph = InputGraph<Int, TerminalInputLabel>()
		graph.edge(1, "normal", 2)
		graph.edge(2, "normal", 3)
		graph.edge(4, "normal", 3)
		assertEquals(setOf(Path(1, 3), Path(4, 3)), getQueryMROverApproxStreaming(graph, setOf(1, 4), setOf(1, 3)))
		assertTrue(getQueryMROverApproxStreaming(graph, emptySet(), setOf(3)).isEmpty())
		assertFailsWith<IllegalArgumentException> { getQueryMROverApproxStreaming(graph, setOf(1), setOf(9)) }
	}

	private fun accepts(vararg labels: String): Boolean {
		val graph = InputGraph<Int, TerminalInputLabel>()
		labels.forEachIndexed { i, label -> graph.edge(i, label, i + 1) }
		return Path(0, labels.size) in getQueryMRWithInitialReturns(graph, setOf(0), setOf(labels.size))
	}

	@Test
	fun `initial returns may be repeated or separated by balanced calls`() {
		assertTrue(accepts("cp--7"))
		assertTrue(accepts("cp--7", "cp--7", "normal", "op--9", "cp--9", "cp--4"))
		assertTrue(accepts("op--1", "op--2", "cp--2", "cp--1", "cp--3"))
		assertTrue(!accepts("op--1", "cp--2", "cp--1"))
		assertTrue(!accepts("op--1", "cp--2", "op--2", "cp--1"))
		assertTrue(!accepts("cp--1", "op--1"))
	}

	@Test
	fun `field matching spans an unmatched return and balanced calls`() {
		assertTrue(accepts("ob--3", "cp--7", "cb--3"))
		assertTrue(accepts("op--7", "ob--3", "cp--7", "cp--2", "cb--3"))
		assertTrue(!accepts("ob--3", "cp--7", "cb--4"))
		assertTrue(!accepts("ob--3", "ob--4", "cp--7", "cb--3", "cb--4"))
	}

	@Test
	fun `unmatched returns at a shared vertex are allowed only on empty stack`() {
		val graph = CallLoopInputGraph()
		graph.edge(0, "op--1", 1)
		graph.edge(1, "cp--2", 2)
		graph.edge(2, "cp--1", 3)
		graph.edge(3, "op--3", 4)
		graph.addCallLoops(4, false, BitSet().apply { set(3) })
		val result = getQueryMRWithInitialReturns(graph, setOf(0, 1), setOf(4))
		assertEquals(setOf(Path(1, 4)), result)
		assertTrue(getQueryMROverApproxStreaming(graph, setOf(0, 1), setOf(4)).isEmpty())
	}

	@Test
	fun `partial calls allow pending opens but cannot bypass a mismatched return`() {
		fun accepted(vararg labels: String): Boolean {
			val graph = InputGraph<Int, TerminalInputLabel>()
			labels.forEachIndexed { i, label -> graph.edge(i, label, i + 1) }
			return Path(0, labels.size) in getQueryMRWithPartialCalls(graph, setOf(0), setOf(labels.size))
		}
		assertTrue(accepted("op--7"))
		assertTrue(accepted("cp--7", "op--9", "cp--9", "op--1", "op--1"))
		assertTrue(accepted("op--1", "op--2", "cp--2", "normal"))
		assertTrue(accepted("ob--3", "cp--7", "op--8", "cb--3"))
		assertTrue(!accepted("op--1", "cp--2"))
		assertTrue(!accepted("op--1", "cp--2", "op--2", "cp--1"))
		assertTrue(!accepted("ob--1", "op--2", "cb--3"))
		assertTrue(!accepted("ob--1", "ob--2", "op--2", "cb--1", "cb--2"))
		assertTrue(!accepted("op--7", "ob--3"))
		assertTrue(!accepts("op--7"))
	}

	@Test
	fun `targets inside callees do not reset later paths`() {
		val graph = CallLoopInputGraph()
		graph.edge(0, "op--1", 1)
		graph.edge(1, "cp--2", 2)
		graph.edge(1, "cp--1", 3)
		val paths = getQueryMRWithPartialCalls(graph, setOf(0, 1), setOf(1, 2, 3))
		assertEquals(setOf(Path(0, 1), Path(0, 3), Path(1, 2), Path(1, 3)), paths)
	}
}
