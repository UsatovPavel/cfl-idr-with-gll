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
import org.ucfs.parser.Gll
import org.ucfs.parser.ComponentGll
import java.util.BitSet

/**
 * INT: intersect the two projected Dyck reachability relations on the original
 * graph. The components may have different witness paths; this is an over-
 * approximation of interleaved Dyck reachability, not an exact IDR solver.
 *
 * All selected sources are activated in one ordinary GLL context per component.
 * The legacy [sourceBatchSize] parameter accepts only zero on dev; source batching
 * is maintained separately on feature/gll-batching.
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
    require(sourceBatchSize == 0) { "source batching is available only on feature/gll-batching; use sourceBatchSize=0 on dev" }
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
    val alpha = intersectionComponent(graph, sources, targets,
        dyckAlphaGrammar(terminalFormat, calls.toList(), fields.toList()), reachabilityOnly, componentEpochs)
    if (alpha.isEmpty()) return emptySet()
    return intersectionComponent(graph, sources, targets,
        dyckBetaGrammar(terminalFormat, calls.toList(), fields.toList()), reachabilityOnly, componentEpochs, alpha)
}

private fun <V, L : ILabel> intersectionComponent(
    graph: InputGraph<V, L>, sources: Set<V>, targets: Set<V>,
    grammar: Grammar, reachabilityOnly: Boolean, componentEpochs: Boolean, retain: Set<Path<V>>? = null,
): Set<Path<V>> {
    val result = HashSet<Path<V>>()
    if (componentEpochs) {
        val summary = ComponentGll.forEachPair(grammar.rsm, graph, targets, sources) { from, to ->
            if (from != to) {
                val pair = Path(from, to)
                if (retain == null || pair in retain) result.add(pair)
            }
        }
        if (java.lang.Boolean.getBoolean("ucfs.gll.progress"))
            System.err.println("#UCFS-GLL-component-summary: $summary")
        return result
    }
    val roots = Gll.gllWithSources(grammar.rsm, graph, sources, reachabilityOnly).parse()
    for (root in roots) {
        if (root.inputFrom != root.inputTo && root.inputTo in targets) {
            val pair = Path(root.inputFrom, root.inputTo)
            if (retain == null || pair in retain) result.add(pair)
        }
    }
    return result
}
