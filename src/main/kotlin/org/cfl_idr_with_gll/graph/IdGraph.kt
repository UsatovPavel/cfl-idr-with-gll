package org.cfl_idr_with_gll.graph

import org.cfl_idr_with_gll.CallBoundary
import org.cfl_idr_with_gll.terminal.DefaultTerminalFormat
import org.cfl_idr_with_gll.terminal.ITerminalFormat
import org.ucfs.input.ILabel
import org.cfl_idr_with_gll.terminal.ITerminalFormat.BracketType
import org.ucfs.input.InputGraph
import org.ucfs.input.CallLoopInputGraph
import java.util.BitSet

/**
 * Parses a graph to extract Dyck language components using bracket matching.
 *
 * This function processes an [InputGraph] to identify and extract bracket-labeled edges
 * that form valid Dyck language pairs (matching opening and closing brackets).
 *
 * @param graph the input graph to parse
 * @param terminalFormat the format parser for bracket labels (defaults to [DefaultTerminalFormat])
 * @return a [Triple] containing:
 *   - [List] of parenthesis identifiers
 *   - [List] of bracket identifiers
 *   - Filtered [InputGraph] with valid Dyck edges
 */
fun <V, L : ILabel> parseDyckComponent(
	graph: InputGraph<V, L>,
	terminalFormat: ITerminalFormat = DefaultTerminalFormat
): Triple<List<String>, List<String>, InputGraph<V, L>> =
	parseDyckComponent(graph, terminalFormat, CallBoundary.BALANCED)

internal fun <V, L : ILabel> parseDyckComponent(
	graph: InputGraph<V, L>,
	terminalFormat: ITerminalFormat,
	boundary: CallBoundary
): Triple<List<String>, List<String>, InputGraph<V, L>> {
	val processedLabels = HashSet<String>()
	val parIds = mutableListOf<String>()
	val braIds = mutableListOf<String>()

	fun record(label: String) {
		if (label.isEmpty() || label == "normal" || !processedLabels.add(label)) return
		// Supply the mate only in the alphabet. No graph edges are synthesized.
		if (terminalFormat.getType(label) == BracketType.Parentheses &&
			(boundary == CallBoundary.PARTIAL ||
				boundary == CallBoundary.INITIAL_RETURNS && terminalFormat.isOpen(label) == false)
		) {
			processedLabels.add(terminalFormat.matchingLabel(label))
		}
		if (terminalFormat.matchingLabel(label) in processedLabels) {
			when (terminalFormat.getType(label)) {
				BracketType.Parentheses -> parIds.add(terminalFormat.extractId(label))
				BracketType.Brackets -> braIds.add(terminalFormat.extractId(label))
				else -> {}
			}
		}
	}

	for (vertex in graph.vertices) {
		for (edge in graph.getEdges(vertex)) {
			record(edge.label.toString())
		}
	}
	// A physical return can match a masked call (and vice versa).
	val maskedSites = BitSet()
	if (graph is CallLoopInputGraph) {
		require(terminalFormat === DefaultTerminalFormat) { "Call masks require op-- and cp-- labels" }
		for (open in listOf(true, false)) {
			val sites = BitSet()
			for (vertex in graph.vertices) {
				sites.or(graph.callSites(vertex, open))
			}
			maskedSites.or(sites)
			sites.stream().forEach { record(terminalFormat.generateLabel(BracketType.Parentheses, it.toString(), open)) }
		}
	}

	@Suppress("UNCHECKED_CAST")
	val parsedDyckGraph = if (graph is CallLoopInputGraph) {
		CallLoopInputGraph() as InputGraph<V, L>
	} else {
		InputGraph()
	}

	for (sourceV in graph.vertices) {
		val edges = graph.getEdges(sourceV)

		for (edge in edges) {
			val label = edge.label.toString()

			if (label == "normal" || (label.isNotEmpty() && label in processedLabels && terminalFormat.matchingLabel(
					label
				) in processedLabels)
			) {
				parsedDyckGraph.addVertex(sourceV)
				parsedDyckGraph.addVertex(edge.targetVertex)
				parsedDyckGraph.addEdge(sourceV, edge.label, edge.targetVertex)
			}
		}
	}

	if (graph is CallLoopInputGraph) {
		val packed = parsedDyckGraph as CallLoopInputGraph
		val matched = BitSet()
		for (id in parIds) {
			val site = id.toIntOrNull() ?: continue
			if (site >= 0 && id == site.toString() && maskedSites[site]) matched.set(site)
		}
		for (vertex in graph.vertices) {
			for (open in listOf(true, false)) {
				val sites = graph.callSites(vertex, open)
				sites.and(matched)
				packed.addCallLoops(vertex, open, sites)
			}
		}
	}
	return Triple(parIds, braIds, parsedDyckGraph)
}
