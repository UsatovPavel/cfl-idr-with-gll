package correctness

import org.cfl_idr_with_gll.getIntersectionOverApprox
import org.cfl_idr_with_gll.models.Path
import org.cfl_idr_with_gll.terminal.DefaultTerminalFormat
import org.junit.jupiter.api.Test
import org.ucfs.input.InputGraph
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.rsm.symbol.Term
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.util.BitSet
import kotlin.test.*

class TestComponentIntersection {
    private fun <T> component(action: () -> T): T {
        val properties = listOf("cflidr.int.component-epochs", "ucfs.gll.progress")
        val old = properties.associateWith { System.getProperty(it) }
        try {
            properties.forEach { System.setProperty(it, "true") }
            return action()
        } finally { old.forEach { (k, v) -> if (v == null) System.clearProperty(k) else System.setProperty(k, v) } }
    }

    @Test fun componentModeRejectsAnAccidentalFullForestConfiguration() = component {
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            addVertex(0); addVertex(1); addEdge(0, TerminalInputLabel(Term("normal")), 1)
        }
        val failure = assertFailsWith<IllegalArgumentException> {
            getIntersectionOverApprox(graph, setOf(0), setOf(1), 0, DefaultTerminalFormat, false)
        }
        assertTrue(failure.message.orEmpty().contains("reachability"))
    }

    @Test fun eachSourceBatchPreservesSelectedIntAndRecordsTheActualComponentEngine() = component {
        val graph = InputGraph<Int, TerminalInputLabel>().apply {
            for ((a, t, b) in listOf(Triple(0,"op--1",1),Triple(1,"ob--2",2),
                Triple(2,"cp--1",3),Triple(3,"cb--2",4),Triple(10,"normal",11))) {
                addVertex(a); addVertex(b); addEdge(a, TerminalInputLabel(Term(t)), b)
            }
            addStartVertex(10)
        }
        val previous = System.err
        val captured = ByteArrayOutputStream()
        try {
            System.setErr(PrintStream(captured))
            for (batch in listOf(0, 1, 2)) {
                assertEquals(setOf(Path(0,4),Path(10,11)),
                    getIntersectionOverApprox(graph,setOf(0,10),setOf(4,11),batch,DefaultTerminalFormat,true))
            }
        } finally { System.setErr(previous) }
        assertEquals(setOf(10), graph.getInputStartVertices())
        val log = captured.toString()
        assertTrue(log.contains("mode=component-epochs"), "scientific mode record missing: $log")
        assertTrue(log.contains("retainedRootRanges=0"), "streamed roots record missing: $log")
    }

    @Test fun symbolicCallMasksRemainVisibleToBothProjectedLanguages() = component {
        val graph = CallLoopInputGraph().apply {
            (0..2).forEach(::addVertex)
            addEdge(0, TerminalInputLabel(Term("op--7")), 1)
            addEdge(1, TerminalInputLabel(Term("normal")), 2)
            addCallLoops(1, false, BitSet().apply { set(7) })
        }
        assertEquals(setOf(Path(0,2)),
            getIntersectionOverApprox(graph,setOf(0),setOf(2),0,DefaultTerminalFormat,true))
        assertTrue(graph.getInputStartVertices().isEmpty())
    }

    @Test fun fiftyActualProjectionQueriesMatchDefaultFullForestOnOrdinaryAndVirtualInputs() = component {
        val random = java.util.Random(20261123)
        val labels = listOf("normal", "op--0", "cp--0", "ob--0", "cb--0")
        repeat(50) { case ->
            val graph: InputGraph<Int, TerminalInputLabel> = if (case % 2 == 0) InputGraph() else CallLoopInputGraph()
            repeat(4) { graph.addVertex(it) }
            repeat(9) {
                graph.addEdge(random.nextInt(4), TerminalInputLabel(Term(labels[random.nextInt(labels.size)])), random.nextInt(4))
            }
            if (graph is CallLoopInputGraph) {
                graph.addCallLoops(random.nextInt(4), true, BitSet().apply { set(0) })
                graph.addCallLoops(random.nextInt(4), false, BitSet().apply { set(0) })
            }
            graph.addStartVertex(3)
            val expected = try {
                System.setProperty("cflidr.int.component-epochs", "false")
                getIntersectionOverApprox(graph,setOf(0,1),setOf(2,3),0,DefaultTerminalFormat,false)
            } finally { System.setProperty("cflidr.int.component-epochs", "true") }
            for (batch in listOf(0,1)) assertEquals(expected,
                getIntersectionOverApprox(graph,setOf(0,1),setOf(2,3),batch,DefaultTerminalFormat,true),
                "projection case $case/batch$batch")
            assertEquals(setOf(3),graph.getInputStartVertices())
        }
    }
}
