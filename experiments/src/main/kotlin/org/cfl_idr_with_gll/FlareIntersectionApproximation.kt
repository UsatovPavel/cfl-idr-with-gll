package org.cfl_idr_with_gll

import org.cfl_idr_with_gll.grammar.dyckBetaGrammar
import org.cfl_idr_with_gll.terminal.DefaultTerminalFormat
import org.cfl_idr_with_gll.terminal.ITerminalFormat
import org.ucfs.input.FiniteDomainInput
import org.ucfs.input.relation.FiniteRelation
import org.ucfs.parser.Gll
import org.ucfs.parser.relation.flare.FlareGraph
import org.ucfs.parser.relation.flare.FlareQueryStats
import org.ucfs.parser.relation.flare.FlareReachability
import org.ucfs.parser.relation.flare.FlareSummaryStats
import java.util.BitSet
import java.util.function.Consumer

/** Alpha counters describe original endpoint pairs, with full finite-domain relation payloads. */
data class FlareIntersectionStats(
    val summaries: FlareSummaryStats,
    val queries: FlareQueryStats,
    val alphaEndpointPairs: Int,
)

/**
 * Base INT with the generic FLARE reduction for alpha and the existing field-Dyck GLL for beta.
 * The two projections must describe the same original vertices/domains and exact transfers.
 * They may recognize different physical paths; intersection requires matching endpoints AND tags.
 * Endpoint pools describe alpha's permitted unmatched calls. Beta retains its original field labels.
 * Beta activates the complete selected source set once. Source batching is a separate feature.
 * [onFlare] reports the complete alpha work; [onPhase] reports the single beta parser.
 */
fun <V : Any> getFlareRelationalIntersectionOverApprox(
    alphaGraph: FlareGraph<V>,
    betaInput: FiniteDomainInput<V>,
    sourceOpeningPools: Map<V, BitSet>,
    targetClosingPools: Map<V, BitSet>,
    callIds: List<String>,
    fieldIds: List<String>,
    sourceBatchSize: Int = 0,
    terminalFormat: ITerminalFormat = DefaultTerminalFormat,
    onPhase: Consumer<RelationalIntersectionPhaseStats>? = null,
    onFlare: Consumer<FlareIntersectionStats>? = null,
): Map<Pair<V, V>, FiniteRelation> {
    require(sourceBatchSize == 0) { "source batching is available only on feature/gll-batching; use sourceBatchSize=0" }
    if (sourceOpeningPools.isEmpty() || targetClosingPools.isEmpty()) return emptyMap()

    val index = FlareReachability.build(alphaGraph)
    val alpha = index.query(sourceOpeningPools, targetClosingPools)
    onFlare?.accept(FlareIntersectionStats(index.summaryStats, index.queryStats, alpha.size))
    if (alpha.isEmpty()) return emptyMap()

    val selected = sourceOpeningPools.keys.toList()
    val targets = targetClosingPools.keys.toSet()
    val start = dyckBetaGrammar(terminalFormat, callIds.distinct(), fieldIds.distinct()).rsm
    val answers = HashMap<Pair<V, V>, FiniteRelation>()
    val parser = Gll.gllWithRelations(start, betaInput, selected.toSet(), targets)
    val ranges = parser.parse()
    for ((pair, beta) in ranges) {
        var value = (alpha[pair] ?: continue).intersect(beta)
        // Match base INT: remove equal product positions, not all same-original answers.
        if (pair.first == pair.second) value = value.withoutDiagonal()
        if (!value.isEmpty) answers[pair] = (answers[pair] ?: FiniteRelation.EMPTY).union(value)
    }
    onPhase?.accept(RelationalIntersectionPhaseStats("beta", 1, selected.size,
        ranges.size, parser.stats, parser.boundaryStats))
    return answers
}
