package org.cfl_idr_with_gll

import org.cfl_idr_with_gll.grammar.dyckAlphaGrammar
import org.cfl_idr_with_gll.grammar.dyckBetaGrammar
import org.cfl_idr_with_gll.terminal.DefaultTerminalFormat
import org.cfl_idr_with_gll.terminal.ITerminalFormat
import org.ucfs.input.FiniteDomainInput
import org.ucfs.parser.Gll
import org.ucfs.parser.RelationalGllStats
import org.ucfs.parser.relation.boundary.BoundaryStats
import org.ucfs.input.relation.FiniteRelation
import org.ucfs.rsm.RsmState
import java.util.function.Consumer

/** Component counters count original endpoint pairs, not scalar domain pairs or Java points-to. */
data class RelationalIntersectionPhaseStats(
    val phase: String,
    val batch: Int,
    val sources: Int,
    val endpointPairs: Int,
    val parser: RelationalGllStats,
    val boundary: BoundaryStats = BoundaryStats(),
)

/**
 * Base INT on a finite-domain graph, using the common UCFS GLL for both components.
 * The caller supplies the complete original alphabet; the input stays fixed throughout this call.
 * Alpha and beta can use different paths, but their original endpoints AND domain pairs must agree.
 * This is recognition only, without SPPF, mutual-refinement witnesses or specialized Dyck engines.
 * A positive batch size bounds active original sources without removing intermediate vertices.
 * Optional component inputs must preserve the same original IDs/domains and each component relation;
 * independently filtered views are not intersected into one shared graph.
 */
fun <V> getRelationalIntersectionOverApprox(
    input: FiniteDomainInput<V>,
    sources: Set<V>,
    targets: Set<V>,
    callIds: List<String>,
    fieldIds: List<String>,
    sourceBatchSize: Int = 0,
    terminalFormat: ITerminalFormat = DefaultTerminalFormat,
    onPhase: Consumer<RelationalIntersectionPhaseStats>? = null,
): Map<Pair<V, V>, FiniteRelation> = getRelationalIntersectionOverApproxWithInputs(
    input, sources, targets, callIds, fieldIds, sourceBatchSize, terminalFormat, onPhase, emptyMap())

/** Explicit phase-view entry point; the original API/default bridge and trailing consumer remain intact. */
fun <V> getRelationalIntersectionOverApproxWithInputs(
    input: FiniteDomainInput<V>,
    sources: Set<V>,
    targets: Set<V>,
    callIds: List<String>,
    fieldIds: List<String>,
    sourceBatchSize: Int = 0,
    terminalFormat: ITerminalFormat = DefaultTerminalFormat,
    onPhase: Consumer<RelationalIntersectionPhaseStats>? = null,
    componentInputs: Map<String, FiniteDomainInput<V>>,
): Map<Pair<V, V>, FiniteRelation> {
    require(sourceBatchSize >= 0) { "sourceBatchSize must be nonnegative" }
    require(componentInputs.keys.all { it == "alpha" || it == "beta" }) { "unknown INT component input" }
    if (sources.isEmpty() || targets.isEmpty()) return emptyMap()
    val selected = sources.toList()
    val selectedTargets = targets.toSet()
    val calls = callIds.distinct()
    val fields = fieldIds.distinct()
    val batchSize = if (sourceBatchSize == 0) selected.size else sourceBatchSize

    fun component(start: RsmState, phase: String,
                  retain: Map<Pair<V, V>, FiniteRelation>? = null): Map<Pair<V, V>, FiniteRelation> {
        val answers = HashMap<Pair<V, V>, FiniteRelation>()
        for ((index, part) in selected.chunked(batchSize).withIndex()) {
            val parser = Gll.gllWithRelations(start, componentInputs[phase] ?: input, part.toSet(), selectedTargets)
            val ranges = parser.parse()
            for ((pair, relation) in ranges) {
                var value = if (retain == null) relation else {
                    val alpha = retain[pair] ?: continue
                    alpha.intersect(relation)
                }
                // The scalar Path API omits equal product positions, not every same-original pair.
                if (retain != null && pair.first == pair.second) value = value.withoutDiagonal()
                if (!value.isEmpty) answers[pair] = (answers[pair] ?: FiniteRelation.EMPTY).union(value)
            }
            onPhase?.accept(RelationalIntersectionPhaseStats(phase, index + 1, part.size,
                ranges.size, parser.stats, parser.boundaryStats))
        }
        return answers
    }

    // QueryRefinement's KParity1 constructors define another relation. Preserve base INT here.
    val alpha = component(dyckAlphaGrammar(terminalFormat, calls, fields).rsm, "alpha")
    if (alpha.isEmpty()) return emptyMap()
    return component(dyckBetaGrammar(terminalFormat, calls, fields).rsm, "beta", alpha)
}
