package correctness

import org.cfl_idr_with_gll.getFlareRelationalIntersectionOverApprox
import org.cfl_idr_with_gll.FlareIntersectionStats
import org.cfl_idr_with_gll.RelationalIntersectionPhaseStats
import org.junit.jupiter.api.Test
import org.ucfs.input.FiniteDomainInput
import org.ucfs.input.relation.FiniteRelation
import org.ucfs.parser.relation.flare.FlareCallArc
import org.ucfs.parser.relation.flare.FlareGraph
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import java.util.function.Consumer
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Literal base-INT controls; alpha and beta are allowed to have different physical witnesses. */
class FlareIntersectionTest {
    private fun bits(vararg values: Int) = BitSet().apply { values.forEach(::set) }
    private fun relation(from: Int, to: Int) = FiniteRelation.Builder().apply { addRow(from, bits(to)) }.build()
    private data class Arc(val from: Int, val label: String, val to: Int, val transfer: FiniteRelation)
    private class Input(val domains: List<BitSet>, val arcs: List<Arc>) : FiniteDomainInput<Int> {
        override fun domain(vertex: Int) = domains[vertex].clone() as BitSet
        override fun forEachMatching(vertex: Int, terminal: ITerminal, visit: (Int, FiniteRelation) -> Unit) {
            arcs.filter { it.from == vertex && Term(it.label) == terminal }.forEach { visit(it.to, it.transfer) }
        }
    }
    private fun graph(input: Input, calls: List<String> = emptyList(), reset: Set<Int> = emptySet()): FlareGraph<Int> {
        val callArcs = input.arcs.filter { it.label.startsWith("op--") || it.label.startsWith("cp--") }
        return FlareGraph(input.domains.indices.toSet(), calls.size, input::domain,
            { from, visit -> input.arcs.filter { it.from == from && it !in callArcs }
                .forEach { visit(it.to, it.transfer) } },
            callArcs.map { FlareCallArc(it.from, it.to, calls.indexOf(it.label.substring(4)),
                it.label.startsWith("op--"), it.transfer) },
            reset.associateWith { bits(*calls.indices.toList().toIntArray()) },
            reset.associateWith { bits(*calls.indices.toList().toIntArray()) })
    }
    private fun solve(input: Input, sources: Set<Int>, targets: Set<Int>, calls: List<String> = emptyList(),
                      fields: List<String> = emptyList(), reset: Set<Int> = emptySet(), batch: Int = 0) =
        getFlareRelationalIntersectionOverApprox(graph(input, calls, reset), input,
            sources.associateWith { bits() }, targets.associateWith { bits() }, calls, fields, batch)
            .mapValues { it.value.pairs().toSet() }

    @Test fun independentAlphaAndBetaWitnessesProduceTheSameEndpointAndDomainPair() {
        val a = listOf(Arc(0, "op--c", 1, relation(0, 0)), Arc(1, "ob--f", 2, relation(0, 1)),
            Arc(2, "cp--c", 3, relation(1, 1)))
        val b = listOf(Arc(0, "ob--f", 4, relation(0, 1)), Arc(4, "op--c", 5, relation(1, 1)),
            Arc(5, "cb--f", 3, relation(1, 1)))
        fun fixture(arcs: List<Arc>) = Input(List(6) { bits(0, 1) }, arcs)
        assertEquals(emptyMap(), solve(fixture(a), setOf(0), setOf(3), listOf("c"), listOf("f")))
        assertEquals(emptyMap(), solve(fixture(b), setOf(0), setOf(3), listOf("c"), listOf("f")))
        assertEquals(mapOf((0 to 3) to setOf(0 to 1)),
            solve(fixture(a + b), setOf(0), setOf(3), listOf("c"), listOf("f")))
    }

    @Test fun disjointAlphaAndBetaDomainPairsDoNotBecomeBooleanIntersection() {
        val input = Input(List(6) { bits(0, 1) }, listOf(
            Arc(0, "op--c", 1, relation(0, 0)), Arc(1, "ob--f", 2, relation(0, 1)),
            Arc(2, "cp--c", 3, relation(1, 1)), Arc(0, "ob--f", 4, relation(1, 0)),
            Arc(4, "op--c", 5, relation(0, 0)), Arc(5, "cb--f", 3, relation(0, 0))))
        assertEquals(emptyMap(), solve(input, setOf(0), setOf(3), listOf("c"), listOf("f")))
    }

    @Test fun fieldBracketsRemainMatchedAcrossAnInternalCallReset() {
        for (closing in listOf("f", "g")) {
            val input = Input(List(5) { bits(0) }, listOf(
                Arc(0, "op--a", 1, relation(0, 0)), Arc(1, "ob--f", 2, relation(0, 0)),
                Arc(2, "cp--b", 3, relation(0, 0)), Arc(3, "cb--$closing", 4, relation(0, 0))))
            val expected = if (closing == "f") mapOf((0 to 4) to setOf(0 to 0)) else emptyMap()
            assertEquals(expected, solve(input, setOf(0), setOf(4), listOf("a", "b"), listOf("f", "g"), setOf(2)))
        }
    }

    @Test fun onlyEqualProductPositionsAreRemovedFromSameVertexAnswers() {
        val input = Input(listOf(bits(0, 1)), listOf(Arc(0, "normal", 0, relation(0, 1))))
        assertEquals(mapOf((0 to 0) to setOf(0 to 1)), solve(input, setOf(0), setOf(0)))
        assertEquals(emptyMap(), solve(Input(listOf(bits(0, 1)), emptyList()), setOf(0), setOf(0)))
    }

    @Test fun multipleSourcesPreserveNonidentityTransfers() {
        val input = Input(List(4) { bits(0, 1) }, listOf(
            Arc(0, "normal", 1, relation(0, 1)), Arc(1, "normal", 2, relation(1, 0)),
            Arc(3, "normal", 1, relation(1, 1))))
        for (batch in listOf(0)) assertEquals(
            mapOf((0 to 2) to setOf(0 to 0), (3 to 2) to setOf(1 to 0)),
            solve(input, setOf(0, 3), setOf(2), batch = batch))
    }

    @Test fun endpointPoolsControlUnmatchedCallsWithoutChangingBeta() {
        val input = Input(List(2) { bits(0, 1) }, listOf(Arc(0, "cp--c", 1, relation(0, 1))))
        assertEquals(emptyMap(), solve(input, setOf(0), setOf(1), listOf("c")))
        val result = getFlareRelationalIntersectionOverApprox(graph(input, listOf("c")), input,
            mapOf(0 to bits(0)), mapOf(1 to bits()), listOf("c"), emptyList())
        assertEquals(mapOf((0 to 1) to setOf(0 to 1)), result.mapValues { it.value.pairs().toSet() })
    }

    @Test fun receiptsReportFlareAlphaAndOneWholeSourceBetaParser() {
        val input = Input(List(3) { bits(0) }, listOf(Arc(0, "normal", 2, relation(0, 0)),
            Arc(1, "normal", 2, relation(0, 0))))
        val phases = ArrayList<RelationalIntersectionPhaseStats>()
        val alpha = ArrayList<FlareIntersectionStats>()
        val order = ArrayList<String>()
        getFlareRelationalIntersectionOverApprox(graph(input), input,
            mapOf(0 to bits(), 1 to bits()), mapOf(2 to bits()), emptyList(), emptyList(), 0,
            onPhase = Consumer { phases.add(it); order.add(it.phase) },
            onFlare = Consumer { alpha.add(it); order.add("flare") })
        assertEquals(listOf("flare", "beta"), order)
        assertEquals(listOf(1), phases.map { it.batch })
        assertEquals(listOf(2), phases.map { it.sources })
        assertEquals(listOf(2), phases.map { it.endpointPairs })
        assertEquals(2, alpha.single().alphaEndpointPairs)
        assertEquals(1, alpha.single().queries.groups)
    }

    @Test fun emptyEndpointSelectionSkipsAllPhasesButStillRejectsInvalidBatchSize() {
        val input = Input(listOf(bits(0)), emptyList())
        var callbacks = 0
        for ((sources, targets) in listOf(emptyMap<Int, BitSet>() to mapOf(0 to bits()),
            mapOf(0 to bits()) to emptyMap<Int, BitSet>())) {
            assertTrue(getFlareRelationalIntersectionOverApprox(graph(input), input, sources, targets,
                emptyList(), emptyList(), onPhase = Consumer { callbacks++ }, onFlare = Consumer { callbacks++ }).isEmpty())
        }
        assertEquals(0, callbacks)
        assertFailsWith<IllegalArgumentException> { solve(input, emptySet(), emptySet(), batch = -1) }
        assertFailsWith<IllegalArgumentException> { solve(input, emptySet(), emptySet(), batch = 1) }
    }

    @Test fun callbackExceptionsPropagateWithoutStartingLaterPhases() {
        val input = Input(List(2) { bits(0) }, listOf(Arc(0, "normal", 1, relation(0, 0))))
        val failure = IllegalStateException("observer failed")
        var betaCalls = 0
        val thrown = assertFailsWith<IllegalStateException> {
            getFlareRelationalIntersectionOverApprox(graph(input), input, mapOf(0 to bits()), mapOf(1 to bits()),
                emptyList(), emptyList(), onPhase = Consumer { betaCalls++ }, onFlare = Consumer { throw failure })
        }
        assertSame(failure, thrown)
        assertEquals(0, betaCalls)
        assertSame(failure, assertFailsWith<IllegalStateException> {
            getFlareRelationalIntersectionOverApprox(graph(input), input, mapOf(0 to bits()), mapOf(1 to bits()),
                emptyList(), emptyList(), onPhase = Consumer { throw failure })
        })
    }
}
