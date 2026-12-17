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
import kotlin.test.assertFailsWith

class UnbatchedIntContractTest {
    @Test fun literalIntRejectsBatchRequestsInsteadOfSilentlyRepeatingParsers() {
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            addStartVertex(0); addVertex(1); addEdge(0, TerminalInputLabel(Term("normal")), 1)
        }
        for (size in listOf(1, 32)) assertFailsWith<IllegalArgumentException> {
            getIntersectionOverApprox(graph, setOf(0), setOf(1), sourceBatchSize = size)
        }
        assertEquals(setOf(0 to 1), getIntersectionOverApprox(graph, setOf(0), setOf(1))
            .mapTo(HashSet()) { it.source to it.target })
    }

    @Test fun relationalIntRejectsBatchRequestsBeforeAnyTransferIsVisited() {
        var visits = 0
        val input = object : FiniteDomainInput<Int> {
            override fun domain(vertex: Int) = BitSet().apply { set(0) }
            override fun forEachMatching(vertex: Int, terminal: ITerminal, visit: (Int, FiniteRelation) -> Unit) {
                visits++
                if (vertex == 0 && terminal == Term("normal")) visit(1, FiniteRelation.identity(domain(0)))
            }
        }
        for (size in listOf(1, 32)) assertFailsWith<IllegalArgumentException> {
            getRelationalIntersectionOverApprox(input, setOf(0), setOf(1), emptyList(), emptyList(), size)
        }
        assertEquals(0, visits)
        assertEquals(setOf(0 to 1), getRelationalIntersectionOverApprox(input, setOf(0), setOf(1),
            emptyList(), emptyList()).keys)
    }
}
