package correctness

import org.cfl_idr_with_gll.getIntersectionOverApprox
import org.cfl_idr_with_gll.getRelationalIntersectionOverApprox
import org.junit.jupiter.api.Test
import org.ucfs.input.FiniteDomainInput
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.input.relation.FiniteRelation
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.assertEquals

/** Prepared CFL library tests, outside active sourceSets; not compiled or run. */
class RelationalIntersectionTest {
    private fun tags(vararg values: Int) = BitSet().apply { values.forEach(::set) }
    private fun relation(from: Int, to: Int) = FiniteRelation.Builder().apply { addRow(from, tags(to)) }.build()
    private data class Arc(val from: Int, val label: String, val to: Int, val relation: FiniteRelation)
    private class Input(val domains: List<BitSet>, val arcs: List<Arc>) : FiniteDomainInput<Int> {
        override fun domain(vertex: Int) = domains[vertex].clone() as BitSet
        override fun forEachMatching(vertex: Int, terminal: ITerminal, visit: (Int, FiniteRelation) -> Unit) {
            arcs.filter { it.from == vertex && Term(it.label) == terminal }.forEach { visit(it.to, it.relation) }
        }
    }
    private fun scalar(input: Input, sources: Set<Int>, targets: Set<Int>): Map<Pair<Int, Int>, Set<Pair<Int, Int>>> {
        val graph = InputGraph<Pair<Int, Int>, TerminalInputLabel>()
        val sourcePositions = HashSet<Pair<Int, Int>>(); val targetPositions = HashSet<Pair<Int, Int>>()
        for ((vertex, domain) in input.domains.withIndex()) {
            var tag = domain.nextSetBit(0)
            while (tag >= 0) {
                val position = vertex to tag
                if (vertex in sources) { graph.addStartVertex(position); sourcePositions.add(position) }
                else graph.addVertex(position)
                if (vertex in targets) targetPositions.add(position)
                tag = domain.nextSetBit(tag + 1)
            }
        }
        for (arc in input.arcs) for ((from, to) in arc.relation.pairs()) {
            graph.addEdge(arc.from to from, TerminalInputLabel(Term(arc.label)), arc.to to to)
        }
        val paths = getIntersectionOverApprox(graph, sourcePositions, targetPositions)
        return paths.groupBy { it.source.first to it.target.first }
            .mapValues { (_, values) -> values.map { it.source.second to it.target.second }.toSet() }
    }
    private fun solve(input: Input, sources: Set<Int>, targets: Set<Int>, calls: List<String> = emptyList(),
                      fields: List<String> = emptyList(), batch: Int = 0) =
        getRelationalIntersectionOverApprox(input, sources, targets, calls, fields, sourceBatchSize = batch)
            .mapValues { it.value.pairs().toSet() }

    @Test fun sameOriginalVertexDoesNotMakeDifferentProductPositionsReflexive() {
        val input = Input(listOf(tags(0, 1)), listOf(Arc(0, "normal", 0, relation(0, 1))))
        val expected = mapOf((0 to 0) to setOf(0 to 1))
        assertEquals(expected, scalar(input, setOf(0), setOf(0)))
        assertEquals(expected, solve(input, setOf(0), setOf(0)))
    }

    @Test fun onlyTheDiagonalOfASameVertexNullableAnswerIsOmitted() {
        val input = Input(listOf(tags(0, 1)), emptyList())
        assertEquals(emptyMap(), scalar(input, setOf(0), setOf(0)))
        assertEquals(emptyMap(), solve(input, setOf(0), setOf(0)))
    }

    @Test fun componentIntersectionRequiresCommonTagPairsButMayUseDifferentWitnessPaths() {
        for (sameTags in listOf(false, true)) {
            val input = Input(List(2) { tags(0, 1) }, listOf(
                Arc(0, "ob--f", 1, relation(0, 1)),
                Arc(0, "op--c", 1, if (sameTags) relation(0, 1) else relation(1, 0))))
            val expected = if (sameTags) mapOf((0 to 1) to setOf(0 to 1)) else emptyMap()
            // Alpha can use only the field edge; beta can use only the call edge.
            // The matching tag-pair control is INT overapproximation, not exact IDR.
            assertEquals(expected, scalar(input, setOf(0), setOf(1)))
            assertEquals(expected, solve(input, setOf(0), setOf(1), listOf("c"), listOf("f")))
        }
    }

    @Test fun sourceBatchingPreservesWholeRelationsAndDoesNotRemoveIntermediateNodes() {
        val input = Input(List(4) { tags(0, 1) }, listOf(
            Arc(0, "normal", 1, relation(0, 1)), Arc(1, "normal", 2, relation(1, 0)),
            Arc(3, "normal", 1, relation(1, 1))))
        val expected = mapOf((0 to 2) to setOf(0 to 0), (3 to 2) to setOf(1 to 0))
        assertEquals(expected, scalar(input, setOf(0, 3), setOf(2)))
        for (batch in listOf(0, 1, 2)) assertEquals(expected,
            solve(input, setOf(0, 3), setOf(2), batch = batch))
    }
}
