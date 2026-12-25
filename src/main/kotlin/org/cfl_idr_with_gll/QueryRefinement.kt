package org.cfl_idr_with_gll

import org.cfl_idr_with_gll.grammar.dyckAlphaGrammarKParity
import org.cfl_idr_with_gll.grammar.dyckBetaGrammar
import org.cfl_idr_with_gll.grammar.dyckBetaGrammarKParity
import org.cfl_idr_with_gll.graph.parseDyckComponent
import org.cfl_idr_with_gll.models.Path
import org.cfl_idr_with_gll.terminal.DefaultTerminalFormat
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import java.util.Collections
import java.util.function.Consumer

data class QueryPhaseStats(
	val phase: String,
	val starts: Set<Int>,
	val vertices: Int,
	val logicalEdges: Long,
	val roots: Int
)

private typealias QueryGraph = InputGraph<Int, TerminalInputLabel>

private data class QuerySummary(val paths: Set<Path<Int>>, val graph: QueryGraph)

/**
 * Run PAR (k = 1) with full GLL forests. Only the requested sources seed the parser.
 * Pass every successful nontrivial root's terminal edges to the next phase. Filtering
 * those witnesses by target would also remove paths ending at intermediate vertices.
 * Only the returned pairs and the reported root count are restricted to the targets.
 */
@JvmOverloads
fun getQueryMROverApproxStreaming(
	graph: InputGraph<Int, TerminalInputLabel>,
	sources: Set<Int>,
	targets: Set<Int>,
	onPhase: Consumer<QueryPhaseStats>? = null
): Set<Path<Int>> = refineQueries(graph, sources, targets, onPhase, initialReturns = false)

/**
 * Query variant for object sources with an unknown incoming call stack.
 * Unmatched returns may precede or separate balanced fragments. Pending calls
 * must still be closed, e.g. by explicit END loops. Field matching is unchanged.
 * This assumes unrestricted incoming contexts, not arbitrary per-source masks.
 */
@JvmOverloads
fun getQueryMRWithInitialReturns(
	graph: InputGraph<Int, TerminalInputLabel>,
	sources: Set<Int>,
	targets: Set<Int>,
	onPhase: Consumer<QueryPhaseStats>? = null
): Set<Path<Int>> = refineQueries(graph, sources, targets, onPhase, initialReturns = true)

private fun refineQueries(
	graph: QueryGraph,
	sources: Set<Int>,
	targets: Set<Int>,
	onPhase: Consumer<QueryPhaseStats>?,
	initialReturns: Boolean
): Set<Path<Int>> {
	require(graph.vertices.containsAll(sources)) { "query source not in graph" }
	require(graph.vertices.containsAll(targets)) { "query target not in graph" }
	if (sources.isEmpty() || targets.isEmpty()) return emptySet()
	var current = graph
	while (true) {
		val before = logicalEdgeCount(current)
		val alpha = parseQueryPhase(current, sources, targets, true, initialReturns, onPhase)
		if (alpha.paths.isEmpty()) return emptySet()
		val beta = parseQueryPhase(alpha.graph, sources, targets, false, initialReturns, onPhase)
		if (beta.paths.isEmpty()) return emptySet()
		// Each phase retains a subset of the input edges, including each mask bit.
		val after = logicalEdgeCount(beta.graph)
		check(after <= before) { "query refinement introduced edges" }
		if (after == before) return alpha.paths intersect beta.paths
		current = beta.graph
	}
}

private fun parseQueryPhase(
	input: QueryGraph,
	sources: Set<Int>,
	targets: Set<Int>,
	alpha: Boolean,
	initialReturns: Boolean,
	onPhase: Consumer<QueryPhaseStats>?
): QuerySummary {
	val (calls, fields, graph) = parseDyckComponent(input, DefaultTerminalFormat, initialReturns)
	val starts = sources.filterTo(HashSet()) { it in graph.vertices }
	if (starts.isEmpty() || targets.none { it in graph.vertices }) {
		return QuerySummary(emptySet(), InputGraph())
	}
	starts.forEach(graph::addStartVertex)
	val grammar = if (alpha) {
		dyckAlphaGrammarKParity(DefaultTerminalFormat, calls, fields, 1, initialReturns)
	} else if (initialReturns) {
		// The omitted prefix of opens may have either parity. Requiring even
		// parity of the visible calls would reject a single valid return.
		dyckBetaGrammar(DefaultTerminalFormat, calls, fields)
	} else {
		dyckBetaGrammarKParity(DefaultTerminalFormat, calls, fields, 1)
	}
	val completed = Gll.gll(grammar.rsm, graph).parse()
	val roots = completed.filterTo(HashSet()) {
		val range = checkNotNull(it.inputRange)
		range.from in starts && range.to in targets && range.from != range.to
	}
	onPhase?.accept(
		QueryPhaseStats(
			if (alpha) "alpha" else "beta", Collections.unmodifiableSet(starts),
			graph.vertices.size, logicalEdgeCount(graph), roots.size
		)
	)
	return QuerySummary(extractNonTrivialPaths(roots), extractWitnessGraph(completed, graph))
}

private fun logicalEdgeCount(graph: QueryGraph): Long {
	var count = graph.edges.values.sumOf { it.size.toLong() }
	if (graph is CallLoopInputGraph) {
		for (vertex in graph.vertices) {
			count += graph.callSites(vertex, true).cardinality().toLong()
			count += graph.callSites(vertex, false).cardinality().toLong()
		}
	}
	return count
}
