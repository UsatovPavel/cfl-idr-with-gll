package org.cfl_idr_with_gll

import org.cfl_idr_with_gll.models.Path
import org.cfl_idr_with_gll.models.SppfEdge
import org.ucfs.input.InputGraph
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.sppf.node.*
import java.util.BitSet

/**
 * Extracts all terminal-labeled edges from an SPPF (Shared Packed Parse Forest) structure.
 *
 * This function traverses the SPPF graph and extracts edges that represent terminal symbols
 * in the parse forest. It can optionally filter edges to only those that belong
 * to a specific source-target path.
 *
 * @param sppf a set of root nodes of the SPPF structure
 * @param targetPath an optional path constraint; if specified, only edges within this
 *                   source-target range are extracted
 * @return a set of [SppfEdge] objects representing all terminal-labeled edges
 *         (or those within the target path if specified)
 */
internal fun <VertexType> extractEdgesFromSppfResults(
	sppf: Set<RangeSppfNode<VertexType>>,
	targetPath: Path<VertexType>? = null
): Set<SppfEdge<VertexType>> {
	val edges = mutableSetOf<SppfEdge<VertexType>>()
	visitTerminalEdges(sppf, targetPath) { from, label, to -> edges.add(SppfEdge(from, label, to)) }
	return edges
}

/** Rebuilds a compact graph directly from visited terminals, without one SppfEdge per call loop. */
internal fun <V> extractGraphFromSppfResults(
	sppf: Set<RangeSppfNode<V>>,
	targetPath: Path<V>? = null,
	compactCallLoops: Boolean = false,
	source: InputGraph<V, *>? = null,
): InputGraph<V, TerminalInputLabel> {
	val collector = TerminalGraphCollector<V>(compactCallLoops, source)
	visitTerminalEdges(sppf, targetPath) { from, label, to -> collector.acceptWitness(from, label, to) }
	return collector.toGraph()
}

/** Receives terminals while GLL runs, so accepted SPPF children can be released immediately. */
internal class TerminalGraphCollector<V>(
    private val compactCallLoops: Boolean,
    private val source: InputGraph<V, *>? = null,
) {
	private val ordinary = HashSet<SppfEdge<V>>()
	private val masks = HashMap<Pair<Int, Boolean>, BitSet>()
    // Index physical call self-edges once. A terminal lookup on CallLoopInputGraph
    // expands virtual masks and therefore cannot establish an ordinary origin.
    private val ordinaryCallLoops: Map<V, Set<String>> by lazy {
        val input = checkNotNull(source) { "ambiguous call witness requires its phase input" }
        val result = HashMap<V, MutableSet<String>>()
        for ((from, edges) in input.edges) for (edge in edges) {
            if (from != edge.targetVertex) continue
            val text = edge.label.toString()
            if (!text.startsWith("op--") && !text.startsWith("cp--")) continue
            if (text.substring(4).toIntOrNull()?.let { it >= 0 } != true) continue
            result.getOrPut(from) { HashSet() }.add(text)
        }
        result
    }

    fun acceptCallLoop(vertex: Int, open: Boolean, site: Int) {
        require(compactCallLoops && site >= 0)
        masks.getOrPut(vertex to open) { BitSet() }.set(site)
    }

    fun acceptCallLoops(vertex: Int, open: Boolean, sites: BitSet) {
        require(compactCallLoops)
        if (!sites.isEmpty) masks.getOrPut(vertex to open) { BitSet() }.or(sites)
    }

    fun acceptOrdinary(from: V, label: ITerminal, to: V) {
        ordinary.add(SppfEdge(from, label, to))
    }

    /** Recover every physical/virtual alternative from the current phase input. */
	fun acceptWitness(from: V, label: ITerminal, to: V) {
		val value = label.toString()
		val open = when {
			value.startsWith("op--") -> true
			value.startsWith("cp--") -> false
			else -> null
		}
		val site = value.substringAfter("--", "").toIntOrNull()
		if (compactCallLoops && from == to && from is Int && open != null && site != null && site >= 0) {
            checkNotNull(source) { "ambiguous call witness requires its phase input" }
            val physical = ordinaryCallLoops[from]?.contains(value) == true
            val virtual = (source as? CallLoopInputGraph)?.hasCallLoop(from, open, site) == true
            check(physical || virtual) { "call witness has no source alternative: $from $value $to" }
            if (physical) acceptOrdinary(from, label, to)
            if (virtual) acceptCallLoop(from, open, site)
		} else {
			acceptOrdinary(from, label, to)
		}
	}

	fun toGraph(): InputGraph<V, TerminalInputLabel> {
		if (!compactCallLoops) return createGraphFromEdges(ordinary)
		@Suppress("UNCHECKED_CAST")
		val graph = CallLoopInputGraph() as InputGraph<V, TerminalInputLabel>
		for (edge in ordinary) {
			graph.addVertex(edge.from)
			graph.addVertex(edge.to)
			graph.addEdge(edge.from, TerminalInputLabel(edge.label), edge.to)
		}
		val compact = graph as CallLoopInputGraph
		for ((key, sites) in masks) compact.addCallLoops(key.first, key.second, sites)
		return graph
	}
}

private inline fun <V> visitTerminalEdges(
	sppf: Set<RangeSppfNode<V>>,
	targetPath: Path<V>?,
	emit: (V, ITerminal, V) -> Unit
) {
	val visited = mutableSetOf<RangeSppfNode<V>>()
	val stack = ArrayDeque<RangeSppfNode<V>>()

	for (root in sppf) {
		if (root.inputRange?.from == root.inputRange?.to) continue

		if (targetPath == null ||
			(root.inputRange?.from == targetPath.source && root.inputRange?.to == targetPath.target)
		) {
			stack.add(root)
		}
	}

	while (stack.isNotEmpty()) {
		val node = stack.removeLast()

		if (!visited.add(node)) continue

		when (val nodeType = node.type) {
			is TerminalType<*> -> {
				emit(node.inputRange!!.from, nodeType.terminal, node.inputRange!!.to)
			}

			is IntermediateType<*>,
			is Range,
			is NonterminalType,
			is EpsilonNonterminalType,
			is EmptyType -> {
				for (child in node.children) {
					stack.add(child)
				}
			}
		}
	}

}

/**
 * Extracts non-trivial paths from SPPF parse results.
 *
 * A non-trivial path is defined as a path where the source and target vertices
 * are different.
 *
 * @param sppf a set of SPPF nodes containing input range information
 * @return a set of [Path] objects representing non-trivial paths found in the SPPF
 */
internal fun <V> extractNonTrivialPaths(sppf: Set<RangeSppfNode<V>>): Set<Path<V>> {
	return buildSet {
		for (node in sppf) {
			node.inputRange?.let { range ->
				val path = Path(range.from, range.to)
				if (path.source != path.target) {
					add(path)
				}
			}
		}
	}
}

/**
 * Creates an [InputGraph] from a set of SPPF edges.
 *
 * This function converts a collection of [SppfEdge] objects into a directed graph
 * where each edge's label is wrapped in a [TerminalInputLabel]. All vertices
 * referenced in the edges are automatically added to the graph.
 *
 * @param edges a set of SPPF edges to convert
 * @return an [InputGraph] containing all vertices and edges from the input
 */
internal fun <V> createGraphFromEdges(
	edges: Set<SppfEdge<V>>,
	compactCallLoops: Boolean = false
): InputGraph<V, TerminalInputLabel> {
	@Suppress("UNCHECKED_CAST")
	val graph = if (compactCallLoops) CallLoopInputGraph() as InputGraph<V, TerminalInputLabel>
		else InputGraph()
	val masks = HashMap<Pair<Int, Boolean>, BitSet>()

	for (edge in edges) {
		if (compactCallLoops && edge.from == edge.to && edge.from is Int) {
			val label = edge.label.toString()
			val open = when {
				label.startsWith("op--") -> true
				label.startsWith("cp--") -> false
				else -> null
			}
			val site = label.substringAfter("--", "").toIntOrNull()
			if (open != null && site != null && site >= 0) {
				masks.getOrPut(edge.from to open) { BitSet() }.set(site)
				continue
			}
		}
		graph.addVertex(edge.from)
		graph.addVertex(edge.to)
		graph.addEdge(edge.from, TerminalInputLabel(edge.label), edge.to)
	}
	if (compactCallLoops) {
		val compact = graph as CallLoopInputGraph
		for ((key, sites) in masks) compact.addCallLoops(key.first, key.second, sites)
	}

	return graph
}
