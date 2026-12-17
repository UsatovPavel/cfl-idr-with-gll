package correctness

import org.cfl_idr_with_gll.getIntersectionOverApprox
import org.cfl_idr_with_gll.models.Path
import org.junit.jupiter.api.Test
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.InputGraph
import org.ucfs.input.Edge
import org.ucfs.input.ITerminalIndexedInputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.rsm.symbol.Term
import org.ucfs.rsm.symbol.ITerminal
import java.util.BitSet
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TestIntersectionApproximation {
    private fun graph(vararg edges: Triple<Int, String, Int>) = InputGraph<Int, TerminalInputLabel>().apply {
        edges.forEach { (from, label, to) ->
            addVertex(from)
            addVertex(to)
            addEdge(from, TerminalInputLabel(Term(label)), to)
        }
    }

    @Test
    fun crossingInterleavingIsAcceptedByBothComponents() {
        val input = graph(Triple(0, "op--1", 1), Triple(1, "ob--1", 2),
            Triple(2, "cp--1", 3), Triple(3, "cb--1", 4))
        for (batch in listOf(0, 1, 2)) {
            assertEquals(setOf(Path(0, 4)), getIntersectionOverApprox(input, setOf(0), setOf(4), batch))
        }
    }

    @Test
    fun mismatchedParenthesisIsRejected() {
        val input = graph(Triple(0, "op--1", 1), Triple(1, "ob--1", 2),
            Triple(2, "cp--2", 3), Triple(3, "cb--1", 4))
        for (batch in listOf(0, 1)) {
            assertEquals(emptySet(), getIntersectionOverApprox(input, setOf(0), setOf(4), batch))
        }
    }

    @Test
    fun differentWitnessesAndUnmatchedForeignSymbolsRemainAnIntFalsePositive() {
        // P balances parentheses but has unmatched ob--2; Q balances brackets but has unmatched op--4.
        // Neither path is interleaved Dyck, but the intersection of the two reachability relations admits (0,4).
        val input = graph(Triple(0, "op--1", 1), Triple(1, "ob--2", 2), Triple(2, "cp--1", 4),
            Triple(0, "ob--3", 5), Triple(5, "op--4", 6), Triple(6, "cb--3", 4))
        for (batch in listOf(0, 1, 8)) {
            assertEquals(setOf(Path(0, 4)), getIntersectionOverApprox(input, setOf(0), setOf(4), batch))
        }
    }

    @Test
    fun emptyQuerySetsAndReflexivePairsAreExcluded() {
        val input = graph(Triple(0, "normal", 1))
        assertEquals(emptySet(), getIntersectionOverApprox(input, emptySet(), setOf(1)))
        assertEquals(emptySet(), getIntersectionOverApprox(input, setOf(0), emptySet()))
        assertEquals(emptySet(), getIntersectionOverApprox(input, setOf(0), setOf(0)))
    }

    @Test
    fun invalidBatchSizeAndUnknownEndpointsAreRejected() {
        val input = graph(Triple(0, "normal", 1))
        assertFailsWith<IllegalArgumentException> { getIntersectionOverApprox(input, setOf(0), setOf(1), -1) }
        assertFailsWith<IllegalArgumentException> { getIntersectionOverApprox(input, setOf(9), setOf(1)) }
        assertFailsWith<IllegalArgumentException> { getIntersectionOverApprox(input, setOf(0), setOf(9)) }
    }

    @Test
    fun querySelectionPreservesOriginalStartsAndEdges() {
        val input = graph(Triple(0, "normal", 1), Triple(2, "normal", 3))
        input.addStartVertex(2)
        val before = input.edges.mapValues { it.value.toList() }
        for (batch in listOf(0, 1, 8)) {
            assertEquals(setOf(Path(0, 1)), getIntersectionOverApprox(input, setOf(0), setOf(1, 3), batch))
            assertEquals(setOf(2), input.startVertices)
            assertEquals(before, input.edges)
        }
    }

    @Test
    fun symbolicClosingLoopsAreNecessaryForAcceptedEndpoints() {
        val input = CallLoopInputGraph()
        for ((source, middle, target, site) in listOf(listOf(0, 1, 2, 7), listOf(3, 4, 5, 8))) {
            listOf(source, middle, target).forEach(input::addVertex)
            input.addEdge(source, TerminalInputLabel(Term("op--$site")), middle)
            input.addEdge(middle, TerminalInputLabel(Term("normal")), target)
            input.addCallLoops(middle, false, BitSet().apply { set(site) })
        }
        for (batch in listOf(0, 1, 2)) {
            assertEquals(setOf(Path(0, 2), Path(3, 5)),
                getIntersectionOverApprox(input, setOf(0, 3), setOf(2, 5), batch))
        }
    }

    @Test
    fun symbolicNumericAliasIsNotDiscardedByMatchedOnlyAlphabetDiscovery() {
        val input = CallLoopInputGraph()
        listOf(0, 1, 2).forEach(input::addVertex)
        input.addEdge(0, TerminalInputLabel(Term("op--07")), 1)
        input.addEdge(1, TerminalInputLabel(Term("normal")), 2)
        input.addCallLoops(1, false, BitSet().apply { set(7) })
        for (batch in listOf(0, 1)) {
            assertEquals(setOf(Path(0, 2)), getIntersectionOverApprox(input, setOf(0), setOf(2), batch))
        }
    }

    @Test
    fun malformedNonNeutralLabelIsRejectedInsteadOfSilentlyDroppingIt() {
        val input = graph(Triple(0, "?", 1))
        assertFailsWith<IllegalArgumentException> { getIntersectionOverApprox(input, setOf(0), setOf(1)) }
    }

    @Test
    fun ordinaryGraphAlphabetUsesThePublicAdjacencyAccessor() {
        val adjacency = mapOf(0 to mutableListOf(Edge(TerminalInputLabel(Term("op--1")), 1)),
            1 to mutableListOf(Edge(TerminalInputLabel(Term("cp--1")), 2)))
        val input = object : InputGraph<Int, TerminalInputLabel>() {
            override fun getEdges(from: Int): MutableList<Edge<Int, TerminalInputLabel>> =
                adjacency[from] ?: mutableListOf()
        }.apply { (0..2).forEach(::addVertex) }
        assertEquals(emptyMap(), input.edges)
        for (batch in listOf(0, 1)) {
            assertEquals(setOf(Path(0, 2)), getIntersectionOverApprox(input, setOf(0), setOf(2), batch))
        }
    }

    @Test
    fun unknownVirtualAlphabetIsRejectedInsteadOfReturningAnIncompleteAnswer() {
        val input = object : InputGraph<Int, TerminalInputLabel>(),
            ITerminalIndexedInputGraph<Int, TerminalInputLabel> {
            override fun getEdgesMatching(from: Int, terminal: ITerminal): List<Edge<Int, TerminalInputLabel>> =
                when {
                    from == 0 && terminal.toString() == "op--1" -> listOf(Edge(TerminalInputLabel(terminal), 1))
                    from == 1 && terminal.toString() == "cp--1" -> listOf(Edge(TerminalInputLabel(terminal), 2))
                    else -> emptyList()
                }
        }.apply { (0..2).forEach(::addVertex) }
        assertFailsWith<IllegalArgumentException> { getIntersectionOverApprox(input, setOf(0), setOf(2)) }
    }

    @Test
    fun reachabilityModeUsesTheActualRangeOnlyGllPath() {
        val input = graph(Triple(0, "normal", 1))
        val property = "ucfs.reach.probe.nodes"
        val previous = System.getProperty(property)
        try {
            System.setProperty(property, "1")
            assertEquals(setOf(Path(0, 1)), getIntersectionOverApprox(input, setOf(0), setOf(1),
                0, org.cfl_idr_with_gll.terminal.DefaultTerminalFormat, false))
            assertFailsWith<org.ucfs.sppf.StateProbeLimitReached> {
                getIntersectionOverApprox(input, setOf(0), setOf(1),
                    0, org.cfl_idr_with_gll.terminal.DefaultTerminalFormat, true)
            }
        } finally {
            if (previous == null) System.clearProperty(property) else System.setProperty(property, previous)
        }
    }

    @Test
    fun virtualNumericAliasesHaveTheSamePairsInFullAndReachabilityModes() {
        val input = CallLoopInputGraph()
        listOf(0, 1, 2).forEach(input::addVertex)
        input.addEdge(0, TerminalInputLabel(Term("op--07")), 1)
        input.addEdge(1, TerminalInputLabel(Term("normal")), 2)
        input.addCallLoops(1, false, BitSet().apply { set(7) })
        for (reach in listOf(false, true)) for (batch in listOf(0, 1)) {
            assertEquals(setOf(Path(0, 2)), getIntersectionOverApprox(input, setOf(0), setOf(2),
                batch, org.cfl_idr_with_gll.terminal.DefaultTerminalFormat, reach))
        }
    }

    @Test
    fun fullAndReachabilityModesMatchIndependentOracleOnCyclicGraphs() {
        val random = Random(67)
        val labels = listOf("normal", "op--1", "cp--1", "op--2", "cp--2",
            "ob--1", "cb--1", "ob--2", "cb--2")
        repeat(20) { case ->
            val input = graph().apply { (0..3).forEach(::addVertex) }
            repeat(15) {
                input.addEdge(random.nextInt(4), TerminalInputLabel(Term(labels.random(random))), random.nextInt(4))
            }
            val sources = setOf(0, 1)
            val targets = setOf(2, 3)
            val expected = componentOracle(input, true).intersect(componentOracle(input, false))
                .filter { it.first in sources && it.second in targets && it.first != it.second }
                .map { Path(it.first, it.second) }.toSet()
            for (reach in listOf(false, true)) for (batch in listOf(0, 1, 2, 8)) {
                assertEquals(expected, getIntersectionOverApprox(input, sources, targets,
                    batch, org.cfl_idr_with_gll.terminal.DefaultTerminalFormat, reach),
                    "case=$case reach=$reach batch=$batch")
            }
        }
    }

    private fun componentOracle(input: InputGraph<Int, TerminalInputLabel>, calls: Boolean): Set<Pair<Int, Int>> {
        val edges = input.edges.flatMap { (from, outgoing) ->
            outgoing.map { Triple(from, it.label.terminal.toString(), it.targetVertex) }
        }
        val openPrefix = if (calls) "op--" else "ob--"
        val closePrefix = if (calls) "cp--" else "cb--"
        val relation = input.vertices.mapTo(mutableSetOf()) { it to it }
        edges.filter { it.second == "normal" ||
            (!it.second.startsWith(openPrefix) && !it.second.startsWith(closePrefix)) }
            .forEach { relation.add(it.first to it.third) }
        var changed: Boolean
        do {
            changed = false
            val previous = relation.toSet()
            for (left in previous) for (right in previous) {
                if (left.second == right.first && relation.add(left.first to right.second)) changed = true
            }
            for (open in edges.filter { it.second.startsWith(openPrefix) }) {
                for (close in edges.filter { it.second == closePrefix + open.second.substringAfter("--") }) {
                    if ((open.third to close.first) in previous && relation.add(open.first to close.third)) changed = true
                }
            }
        } while (changed)
        return relation
    }

    @Test
    fun ordinaryCyclicGraphsMatchIndependentIntersectionOracle() {
        val random = Random(41)
        val labels = listOf("normal", "op--1", "cp--1", "op--2", "cp--2",
            "ob--1", "cb--1", "ob--2", "cb--2")
        repeat(12) { case ->
            val input = graph().apply { (0..3).forEach(::addVertex) }
            repeat(15) {
                input.addEdge(random.nextInt(4), TerminalInputLabel(Term(labels.random(random))), random.nextInt(4))
            }
            val sources = setOf(0, 1)
            val targets = setOf(2, 3)
            val expected = componentOracle(input, calls = true).intersect(componentOracle(input, calls = false))
                .filter { it.first in sources && it.second in targets && it.first != it.second }
                .map { Path(it.first, it.second) }.toSet()
            for (batch in listOf(0, 1, 2, 8)) {
                assertEquals(expected, getIntersectionOverApprox(input, sources, targets, batch), "case=$case batch=$batch")
            }
        }
    }
}
