package org.cfl_idr_with_gll

import org.cfl_idr_with_gll.grammar.dyckAlphaGrammar
import org.cfl_idr_with_gll.grammar.dyckBetaGrammar
import org.cfl_idr_with_gll.models.Path
import org.cfl_idr_with_gll.terminal.DefaultTerminalFormat
import org.cfl_idr_with_gll.terminal.ITerminalFormat
import org.cfl_idr_with_gll.terminal.ITerminalFormat.BracketType
import org.ucfs.grammar.combinator.Grammar
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.ILabel
import org.ucfs.input.InputGraph
import org.ucfs.input.ITerminalIndexedInputGraph
import org.ucfs.parser.BatchedGll
import org.ucfs.parser.ComponentGll
import java.util.BitSet

/**
 * INT: intersect the two projected Dyck reachability relations on the original
 * graph. The components may have different witness paths; this is an over-
 * approximation of interleaved Dyck reachability, not an exact IDR solver.
 *
 * A zero [sourceBatchSize] activates all selected sources in one ordinary GLL
 * context per component. A positive value releases each group's GLL forest
 * before activating the next group. Both modes retain the in-memory graph and
 * selected output pairs. One source's forest can still exhaust memory.
 *
 * Neither the input nor its start vertices are modified. Query endpoints must
 * be registered in [InputGraph.vertices]. Ordinary labels are discovered via
 * getEdges; virtual alphabets are supported for [CallLoopInputGraph]. Other
 * indexed graph implementations are rejected because this API cannot discover
 * their hidden alphabet. Reflexive pairs are omitted, as in the other Path
 * APIs. Unknown non-neutral labels are rejected.
 */
fun <V, L : ILabel> getIntersectionOverApprox(
    graph: InputGraph<V, L>,
    sources: Set<V>,
    targets: Set<V>,
    sourceBatchSize: Int = 0,
    terminalFormat: ITerminalFormat = DefaultTerminalFormat,
): Set<Path<V>> = getIntersectionOverApprox(graph, sources, targets, sourceBatchSize, terminalFormat, false)

/** Same INT relation, optionally retaining only GLL recognition state. */
fun <V, L : ILabel> getIntersectionOverApprox(
    graph: InputGraph<V, L>,
    sources: Set<V>,
    targets: Set<V>,
    sourceBatchSize: Int,
    terminalFormat: ITerminalFormat,
    reachabilityOnly: Boolean,
): Set<Path<V>> {
    val componentEpochs = java.lang.Boolean.getBoolean("cflidr.int.component-epochs")
    require(!componentEpochs || reachabilityOnly) {
        "component epochs require reachability-only INT; full forest mode uses ordinary GLL"
    }
    require(sourceBatchSize >= 0) { "sourceBatchSize must be nonnegative" }
    require(graph.vertices.containsAll(sources)) { "Unknown query source" }
    require(graph.vertices.containsAll(targets)) { "Unknown query target" }
    require(graph !is ITerminalIndexedInputGraph<*, *> || graph is CallLoopInputGraph) {
        "INT cannot discover the virtual alphabet of this indexed graph implementation"
    }
    if (sources.isEmpty() || targets.isEmpty()) return emptySet()

    val calls = LinkedHashSet<String>()
    val fields = LinkedHashSet<String>()
    fun include(label: String) {
        if (label == "normal") return
        try {
            val type = requireNotNull(terminalFormat.getType(label)) { "Unknown terminal: $label" }
            val open = requireNotNull(terminalFormat.isOpen(label)) { "Unknown terminal: $label" }
            val id = terminalFormat.extractId(label)
            require(terminalFormat.generateLabel(type, id, open) == label) { "Invalid terminal: $label" }
            (if (type == BracketType.Parentheses) calls else fields).add(id)
        } catch (e: IndexOutOfBoundsException) {
            throw IllegalArgumentException("Invalid terminal: $label", e)
        }
    }
    // Do not use matching-only graph preparation here: unmatched symbols of
    // the OTHER component are legitimate neutral steps in this approximation.
    for (vertex in graph.vertices) for (edge in graph.getEdges(vertex)) {
        include(requireNotNull(edge.label.terminal) { "INT requires terminal-labelled edges" }.toString())
    }
    if (graph is CallLoopInputGraph) {
        // Virtual edges are absent from edges/getEdges. Retain literal numeric
        // aliases above as well as the canonical alphabet of these masks.
        val sites = BitSet()
        for (vertex in graph.vertices) {
            sites.or(graph.callSites(vertex, true))
            sites.or(graph.callSites(vertex, false))
        }
        var site = sites.nextSetBit(0)
        while (site >= 0) {
            include(DefaultTerminalFormat.generateLabel(BracketType.Parentheses, site.toString(), true))
            include(DefaultTerminalFormat.generateLabel(BracketType.Parentheses, site.toString(), false))
            site = if (site == Int.MAX_VALUE) -1 else sites.nextSetBit(site + 1)
        }
    }
    val batch = if (sourceBatchSize == 0) Int.MAX_VALUE else sourceBatchSize
    val alpha = intersectionComponent(graph, sources, targets, batch,
        dyckAlphaGrammar(terminalFormat, calls.toList(), fields.toList()), reachabilityOnly, componentEpochs)
    if (alpha.isEmpty()) return emptySet()
    return intersectionComponent(graph, sources, targets, batch,
        dyckBetaGrammar(terminalFormat, calls.toList(), fields.toList()), reachabilityOnly, componentEpochs, alpha)
}

private fun <V, L : ILabel> intersectionComponent(
    graph: InputGraph<V, L>, sources: Set<V>, targets: Set<V>, batch: Int,
    grammar: Grammar, reachabilityOnly: Boolean, componentEpochs: Boolean, retain: Set<Path<V>>? = null,
): Set<Path<V>> {
    val result = HashSet<Path<V>>()
    if (componentEpochs) {
        val progress = java.lang.Boolean.getBoolean("ucfs.gll.progress")
        if (progress) System.err.println("#UCFS-GLL-source-count: ${sources.size}; batch-size: $batch")
        val iterator = sources.iterator()
        var index = 0
        while (iterator.hasNext()) {
            val active = LinkedHashSet<V>()
            while (active.size < batch && iterator.hasNext()) active.add(iterator.next())
            index++
            if (progress) System.err.println("#UCFS-GLL-batch-begin: $index; active-sources: ${active.size}")
            val summary = ComponentGll.forEachPair(grammar.rsm, graph, targets, active) { from, to ->
                if (from != to) {
                    val pair = Path(from, to)
                    if (retain == null || pair in retain) result.add(pair)
                }
            }
            if (progress) {
                System.err.println("#UCFS-GLL-component-summary: $summary")
                System.err.println("#UCFS-GLL-batch-end: $index")
            }
        }
        return result
    }
    BatchedGll.forEachBatch(grammar.rsm, graph, sources, batch, reachabilityOnly = reachabilityOnly) { roots ->
        for (root in roots) {
            if (root.inputFrom != root.inputTo && root.inputTo in targets) {
                val pair = Path(root.inputFrom, root.inputTo)
                if (retain == null || pair in retain) result.add(pair)
            }
        }
    }
    return result
}
