package correctness.boundary

import org.cfl_idr_with_gll.RelationalIntersectionPhaseStats
import org.cfl_idr_with_gll.getRelationalIntersectionOverApprox
import org.ucfs.input.relation.FiniteRelation
import org.ucfs.parser.relation.boundary.BoundaryAlphabet
import org.ucfs.parser.relation.boundary.BoundaryInput
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import java.util.function.Consumer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TestRelationalBoundaryMetrics {
    @Test fun bothActualIntPhasesReportBoundaryCounters() {
        val domain = BitSet().apply { set(0) }
        val identity = FiniteRelation.identity(domain)
        val input = object : BoundaryInput<Int> {
            override val boundaryContextEnabled = true
            override fun domain(vertex: Int) = domain.clone() as BitSet
            override fun initialBoundary(vertex: Int) =
                if (vertex == 0) BoundaryAlphabet(listOf(Term("op--0"))) else null
            override fun finalBoundary(vertex: Int) =
                if (vertex == 2) BoundaryAlphabet(emptyList()) else null
            override fun forEachMatching(vertex: Int, terminal: ITerminal,
                                         visit: (Int, FiniteRelation) -> Unit) {
                if (vertex == 0 && terminal == Term("normal")) visit(1, identity)
                if (vertex == 1 && terminal == Term("cp--0")) visit(2, identity)
            }
        }
        val phases = ArrayList<RelationalIntersectionPhaseStats>()
        val result = getRelationalIntersectionOverApprox(input, setOf(0), setOf(2),
            listOf("0"), emptyList(), onPhase = Consumer { phases.add(it) })
        assertEquals(setOf(0 to 2), result.keys)
        assertEquals(listOf("alpha", "beta"), phases.map { it.phase })
        assertTrue(phases.all { it.boundary.enabled })
        assertEquals(1L, phases.first().boundary.prefixTransfers)
        assertTrue(phases.sumOf { it.boundary.tailAccepted } > 0)
    }
}
