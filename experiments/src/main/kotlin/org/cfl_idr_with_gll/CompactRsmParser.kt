package org.cfl_idr_with_gll

import org.cfl_idr_with_gll.models.Path
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import java.util.BitSet
import java.util.IdentityHashMap

internal data class CompactRsmResult(
    val paths: Set<Path<Int>>, val graph: InputGraph<Int, TerminalInputLabel>,
    val facts: Int, val dependencies: Int, val invocations: Int,
    val rejectedSteps: Long = 0,
    val replayedDependencies: Long = 0,
    /** NT prefix/origin candidates examined on the smaller side during proof recovery; successful proofs are counted separately. */
    val replayNtCandidates: Long = 0,
    val returnAttempts: Long = 0,
    val returnIndexScans: Long = 0,
    val returnCacheRecords: Int = 0,
    val directTerminalChecks: Long = 0,
    val factIndexPayloadBytes: Long = 0,
    val idOnlyFactIndex: Boolean = false,
    val callReturnGroups: Int = 0,
    val callReturnFallbacks: Long = 0,
    val callReturnChecks: Long = 0,
    val factLinkPayloadBytes: Long = 0,
    val replayPointIndexPayloadBytes: Long = 0,
    val parseFactLinkPayloadBytes: Long = 0,
    val rebuiltPrefixFacts: Int = 0,
    val releasedParsePayloadBytes: Long = 0,
    val completionGroups: Int = 0,
    val completionGroupChecks: Long = 0,
    val completionGroupFallbacks: Long = 0,
    val completionFactsSkipped: Long = 0,
    val completionGroupPayloadBytes: Long = 0,
    val completionSignaturePolicy: String = "disabled",
    val completionSignaturePayloadBytes: Long = 0,
    val continuationCacheHits: Long = 0,
    val continuationCacheMisses: Long = 0,
    val continuationCachePayloadBytes: Long = 0,
    val indexedLookaheadChecks: Long = 0,
    val lookaheadEdgesVisited: Long = 0,
    val lookaheadEdgesObserved: Boolean = false,
    val slots: Int = 0,
    val slotIndexPayloadBytes: Long = 0,
    val idOnlySlotIndex: Boolean = false,
    val completionLinkMode: String = "dense",
    val completionLinkPayloadBytes: Long = 0,
    val finalStateFacts: Int = 0,
    val keyRowStorage: String = "columns",
    val keyRowsPayloadBytes: Long = 0,
    val keyRowArrays: Int = 0,
)

/** Seeded RSM tabulation. Forest dependencies use primitive IDs rather than SPPF objects. */
internal object CompactRsmParser {
    fun parse(
        rsm: RsmState, input: InputGraph<Int, TerminalInputLabel>,
        sources: Set<Int>, targets: Set<Int>, allTopLevelRoots: Boolean = false,
        keepProvenance: Boolean = true,
        terminalLookahead: Boolean = false,
        replayProvenance: Boolean = false,
        adaptiveReplayJoin: Boolean = true,
        indexedReturns: Boolean = false,
        returnCacheLimit: Int = 16_777_216,
        singleTerminalLookahead: Boolean = java.lang.Boolean.getBoolean("cflidr.compact.single-terminal-lookahead"),
        idOnlyFactIndex: Boolean = java.lang.Boolean.getBoolean("cflidr.compact.id-only-fact-index"),
        callIndexedReturns: Boolean = java.lang.Boolean.getBoolean("cflidr.compact.call-indexed-returns"),
        callReturnBucketLimit: Int = configuredCallReturnLimit(callIndexedReturns && indexedReturns),
        deferredReplayPrefixes: Boolean = false,
        groupedCompletions: Boolean = java.lang.Boolean.getBoolean("cflidr.compact.grouped-completions"),
        completedGroupLimit: Int = configuredCompletedGroupLimit(groupedCompletions),
        completionSignature: String = configuredCompletionSignature(groupedCompletions && completedGroupLimit > 0),
        cacheContinuations: Boolean = java.lang.Boolean.getBoolean("cflidr.compact.continuation-cache"),
        indexedLookahead: Boolean = java.lang.Boolean.getBoolean("cflidr.compact.indexed-lookahead"),
        countLookaheadEdges: Boolean = java.lang.Boolean.getBoolean("cflidr.compact.count-lookahead-edges"),
        idOnlySlotIndex: Boolean = java.lang.Boolean.getBoolean("cflidr.compact.id-only-slot-index"),
        completionLinkMode: String = System.getProperty("cflidr.compact.completion-links", "dense"),
        keyRowStorage: String = System.getProperty("cflidr.compact.key-row-storage", "columns"),
    ): CompactRsmResult {
        val linkMode = FactCompletionLinks.normalizeMode(completionLinkMode)
        val rowStorage = ParserKeyRows.normalizeMode(keyRowStorage)
        require(returnCacheLimit >= 0) { "negative return cache limit" }
        require(callReturnBucketLimit >= 0) { "negative call return bucket limit" }
        require(completedGroupLimit >= 0) { "negative completed group limit" }
        require(completionSignature == "full" || completionSignature == "continuations") { "invalid completion signature '$completionSignature'" }
        require(input.vertices.containsAll(sources)) { "query source not in graph" }
        require(input.vertices.containsAll(targets)) { "query target not in graph" }
        if (sources.isEmpty() || targets.isEmpty())
            return CompactRsmResult(emptySet(), InputGraph(), 0, 0, 0, completionLinkMode = linkMode, keyRowStorage = rowStorage)
        val direct = terminalLookahead && singleTerminalLookahead
        val callReturns = indexedReturns && callIndexedReturns && callReturnBucketLimit > 0
        return Engine(CompiledRsm(rsm, direct, callReturns), input, sources, targets, allTopLevelRoots, keepProvenance, terminalLookahead, replayProvenance, adaptiveReplayJoin, indexedReturns, returnCacheLimit, direct, idOnlyFactIndex, callReturnBucketLimit, deferredReplayPrefixes, groupedCompletions, completedGroupLimit, completionSignature, cacheContinuations, indexedLookahead, countLookaheadEdges, idOnlySlotIndex, linkMode, rowStorage).run()
    }

    private fun configuredCompletionSignature(active: Boolean): String =
        if (active) System.getProperty("cflidr.compact.completion-signature", "full") else "full"

    private fun configuredCompletedGroupLimit(active: Boolean): Int {
        if (!active) return 1_000_000
        val value = System.getProperty("cflidr.compact.completed-group-limit", "1000000")
        return value.toIntOrNull() ?: throw IllegalArgumentException("invalid completed group limit '$value'")
    }

    private fun configuredCallReturnLimit(active: Boolean): Int {
        if (!active) return 1_000_000
        val value = System.getProperty("cflidr.compact.call-return-bucket-limit", "1000000")
        return value.toIntOrNull() ?: throw IllegalArgumentException("invalid call return bucket limit '$value'")
    }

    private class Engine(
        private val rsm: CompiledRsm, private val input: InputGraph<Int, TerminalInputLabel>,
        private val sources: Set<Int>, private val targets: Set<Int>,
        private val allRoots: Boolean, private val provenance: Boolean,
        private val terminalLookahead: Boolean,
        private val replayProvenance: Boolean,
        private val adaptiveReplayJoin: Boolean,
        indexedReturns: Boolean,
        private val returnCacheLimit: Int,
        private val singleTerminalLookahead: Boolean,
        private val idOnlyFactIndex: Boolean,
        private val callReturnBucketLimit: Int,
        deferredReplayPrefixes: Boolean,
        groupedCompletions: Boolean,
        private val completedGroupLimit: Int,
        completionSignature: String,
        cacheContinuations: Boolean,
        private val indexedLookahead: Boolean,
        private val countLookaheadEdges: Boolean,
        private val idOnlySlotIndex: Boolean,
        private val completionLinkMode: String,
        private val keyRowStorage: String,
    ) {
        private val indexOrdinaryReturns = indexedReturns && rsm.indexedLabels.any { it }
        private val indexCallReturns = indexOrdinaryReturns && rsm.indexedLabels.indices.any {
            rsm.indexedLabels[it] && rsm.callSite[it] >= 0
        }
        private val graph = CompiledInput(input, rsm, provenance && replayProvenance, indexOrdinaryReturns)
        private val symbolic = input is CallLoopInputGraph
        private val invocationIndex = PairIndex()
        private val invStart = IntPages(); private val invOrigin = IntPages()
        private val invWait = IntPages(); private val invDone = IntPages()
        private val slotRows = ParserKeyRows(keyRowStorage)
        private val slotIndex = if (idOnlySlotIndex) null else PairIndex()
        private val slotIds = if (idOnlySlotIndex) FactIdIndex { id -> slotRows.keyOf(id) } else null
        private val slotProofHeads = IntPages(); private val slotProofCounts = IntPages()
        private val factRows = ParserKeyRows(keyRowStorage)
        private val factIndex = if (idOnlyFactIndex) null else PairIndex()
        private val factIds = if (idOnlyFactIndex) FactIdIndex { id -> factRows.keyOf(id) } else null
        private val trackReplayPrefixes = provenance && replayProvenance && adaptiveReplayJoin
        private val deferPrefixes = trackReplayPrefixes && deferredReplayPrefixes
        private val factDeps = IntPages(); private val factDoneNext = FactCompletionLinks(completionLinkMode)
        private val groupCompletions = groupedCompletions && completedGroupLimit > 0
        private val signaturePolicy = if (groupCompletions) completionSignature else "disabled"
        private var continuationPositions = if (cacheContinuations && terminalLookahead) IntArray(rsm.finals.size) else null
        // 0 means unknown, 1 false, 2 true; raw graph positions, including zero and negatives, need no sentinel.
        private var continuationAnswers = if (cacheContinuations && terminalLookahead) ByteArray(rsm.finals.size) else null
        private var continuationCacheHits = 0L
        private var continuationCacheMisses = 0L
        private var indexedLookaheadChecks = 0L
        private var lookaheadEdgesVisited = 0L
        private val continuationCachePayloadBytes get() = (continuationPositions?.size ?: 0) * 4L + (continuationAnswers?.size ?: 0)
        private var completionDemand = if (groupCompletions && completionSignature == "continuations") CompletionDemand() else null
        private data class ContinuationSignature(val ordinary: Set<Int>, val open: Int, val close: Int)
        private val signatures = HashMap<ContinuationSignature, Int>()
        private val positionSignature = PairIndex(); private val completionGroupIndex = PairIndex()
        private val invCompletionGroups = IntPages()
        private val completionHeads = IntPages(); private val completionTails = IntPages()
        private val completionNext = IntPages(); private val completionPrevious = IntPages()
        private val completionSizes = IntPages()
        private var completionGroupChecks = 0L
        /** Callees whose partial grouped view was disabled after exhausting the cap. */
        private var completionGroupFallbacks = 0L
        private var completionFactsSkipped = 0L
        private val completionGroupColumns get() = listOf(invCompletionGroups, completionHeads,
            completionTails, completionNext, completionPrevious, completionSizes)
        private val completionGroupPayloadBytes get() = completionGroupColumns.sumOf { it.payloadBytes } +
            positionSignature.payloadBytes + completionGroupIndex.payloadBytes + (completionDemand?.payloadBytes ?: 0L)
        private val waitPrefix = IntPages(); private val waitReturn = IntPages(); private val waitNext = IntPages()
        private val returnBuckets = PairIndex()
        private val bucketWait = IntPages(); private val bucketDone = IntPages()
        private val invCallBucket = IntPages()
        private val bucketCallLabel = IntPages(); private val bucketCallNext = IntPages()
        private val cachedReturnFact = IntPages(); private val cachedReturnNext = IntPages()
        private val returnLabelStamp = IntArray(if (indexOrdinaryReturns) rsm.labels.size else 0)
        private var returnAttempts = 0L
        private var returnIndexScans = 0L
        private var callReturnGroups = 0
        /** Waiter registrations falling back after the global call-group cap. */
        private var callReturnFallbacks = 0L
        private var callReturnChecks = 0L
        private val depA = IntPages(); private val depB = IntPages(); private val depNext = IntPages()
        private var rejectedSteps = 0L
        private var directTerminalChecks = 0L
        private var replayNtCandidates = 0L
        private lateinit var proofSeen: BitSet
        private lateinit var proofStack: IntPages

        private fun indexedFact(key: Long): Int = factIds?.get(key) ?: factIndex!![key]
        private fun indexFact(key: Long, candidate: Int): Int =
            factIds?.putIfAbsent(key, candidate) ?: factIndex!!.putIfAbsent(key, candidate)
        private val factIndexPayloadBytes: Long get() = factIds?.payloadBytes ?: factIndex!!.payloadBytes
        private val factIndexMode: String get() = if (idOnlyFactIndex) "id-only" else "pairs"
        private fun indexedSlot(key: Long): Int = slotIds?.get(key) ?: slotIndex!![key]
        private fun indexSlot(key: Long, candidate: Int): Int =
            slotIds?.putIfAbsent(key, candidate) ?: slotIndex!!.putIfAbsent(key, candidate)
        private val slotIndexPayloadBytes: Long get() = slotIds?.payloadBytes ?: slotIndex!!.payloadBytes
        private val slotIndexMode: String get() = if (idOnlySlotIndex) "id-only" else "pairs"

        private fun pushProof(id: Int) {
            if (!proofSeen[id]) { proofSeen.set(id); proofStack.add(id) }
        }

        private fun knownFact(inv: Int, state: Int, position: Int): Int {
            val slot = indexedSlot(pair(inv, state))
            return if (slot < 0) -1 else indexedFact(pair(slot, position))
        }

        private fun collectTerminal(from: Int, label: Int, to: Int, collector: TerminalGraphCollector<Int>) {
            collector.acceptWitness(from, rsm.labels[label], to)
        }

        private fun replayTerminal(inv: Int, arc: Int, from: Int, to: Int, collector: TerminalGraphCollector<Int>): Boolean {
            val prefix = knownFact(inv, rsm.termSource[arc], from)
            if (prefix < 0) return false
            pushProof(prefix); collectTerminal(from, rsm.termLabel[arc], to, collector)
            return true
        }

        private fun replaySymbol(inv: Int, state: Int, position: Int, label: Int, collector: TerminalGraphCollector<Int>): Long {
            var count = 0L
            var arc = rsm.termBackByLabel[pair(state, label)]
            while (arc >= 0) {
                if (replayTerminal(inv, arc, position, position, collector)) count++
                arc = rsm.termBackLabelNext[arc]
            }
            return count
        }

        private inner class CompletedIndex {
            val byStartEnd = PairIndex(); val heads = IntPages(); val counts = IntPages()
            val byInvocationEnd = PairIndex(); val facts = IntPages(); val next = IntPages()
            val pointPayloadBytes: Long get() = byInvocationEnd.payloadBytes + facts.payloadBytes + next.payloadBytes

            fun add(inv: Int, id: Int) {
                val end = factRows.second(id); val key = pair(invStart[inv], end)
                var group = byStartEnd[key]
                if (group < 0) {
                    group = heads.size; byStartEnd.putIfAbsent(key, group)
                    heads.add(-1); counts.add(0)
                }
                factDoneNext[id] = heads[group]; heads[group] = id; counts[group] = counts[group] + 1
                if (adaptiveReplayJoin) {
                    val byInv = pair(inv, end); val record = facts.size
                    facts.add(id); next.add(byInvocationEnd[byInv]); byInvocationEnd.set(byInv, record)
                }
            }
        }

        private fun replayFact(id: Int, completedByEnd: CompletedIndex, collector: TerminalGraphCollector<Int>): Long {
            val slot = factRows.first(id); val inv = slotRows.first(slot)
            val state = slotRows.second(slot); val position = factRows.second(id)
            var proofs = 0L
            var edge = graph.reverseHead[position.toLong()]
            while (edge >= 0) {
                var arc = rsm.termBackByLabel[pair(state, graph.label[edge])]
                while (arc >= 0) {
                    if (replayTerminal(inv, arc, graph.from[edge], position, collector)) proofs++
                    arc = rsm.termBackLabelNext[arc]
                }
                edge = graph.reverseNext[edge]
            }
            val row = graph.maskRows[position.toLong()]
            if (row >= 0) {
                val opens = graph.masks[graph.openMask[row]]; val closes = graph.masks[graph.closeMask[row]]
                if (rsm.termBackCount[state] <= opens.count + closes.count) {
                    var arc = rsm.termBackHead[state]
                    while (arc >= 0) {
                        val label = rsm.termLabel[arc]; val site = rsm.callSite[label]
                        if (site >= 0 && (if (rsm.callOpen[label]) opens.bits else closes.bits)[site])
                            if (replayTerminal(inv, arc, position, position, collector)) proofs++
                        arc = rsm.termBackNext[arc]
                    }
                } else {
                    for (open in 0..1) {
                        val bits = if (open == 1) opens.bits else closes.bits
                        var site = bits.nextSetBit(0)
                        while (site >= 0) {
                            var label = rsm.callLabel[pair(open, site)]
                            while (label >= 0) {
                                proofs += replaySymbol(inv, state, position, label, collector)
                                label = rsm.callAliasNext[label]
                            }
                            site = bits.nextSetBit(site + 1)
                        }
                    }
                }
            }
            var arc = rsm.ntBackHead[state]
            while (arc >= 0) {
                val prefixSlot = indexedSlot(pair(inv, rsm.ntSource[arc]))
                val group = completedByEnd.byStartEnd[pair(rsm.ntStart[arc], position)]
                if (prefixSlot >= 0 && group >= 0) {
                    if (adaptiveReplayJoin && slotProofCounts[prefixSlot] <= completedByEnd.counts[group]) {
                        var prefix = slotProofHeads[prefixSlot]
                        while (prefix >= 0) {
                            replayNtCandidates++
                            val callee = invocationIndex[pair(rsm.ntStart[arc], factRows.second(prefix))]
                            if (callee >= 0) {
                                var record = completedByEnd.byInvocationEnd[pair(callee, position)]
                                while (record >= 0) {
                                    pushProof(prefix); pushProof(completedByEnd.facts[record]); proofs++
                                    record = completedByEnd.next[record]
                                }
                            }
                            prefix = factDeps[prefix]
                        }
                    } else {
                        var child = completedByEnd.heads[group]
                        while (child >= 0) {
                            replayNtCandidates++
                            val split = invOrigin[slotRows.first(factRows.first(child))]
                            val prefix = indexedFact(pair(prefixSlot, split))
                            if (prefix >= 0) { pushProof(prefix); pushProof(child); proofs++ }
                            child = factDoneNext[child]
                        }
                    }
                }
                arc = rsm.ntBackNext[arc]
            }
            return proofs
        }

        /** A nonfinal state without NT edges must consume a matching terminal next. */
        private fun canContinue(state: Int, position: Int): Boolean {
            if (rsm.finals[state] || rsm.ntOffsets[state] != rsm.ntOffsets[state + 1]) return true
            val positions = continuationPositions ?: return testContinuation(state, position)
            val answers = continuationAnswers!!
            if (answers[state] != 0.toByte() && positions[state] == position) {
                continuationCacheHits++
                return answers[state] == 2.toByte()
            }
            continuationCacheMisses++
            val answer = testContinuation(state, position)
            positions[state] = position; answers[state] = if (answer) 2 else 1
            return answer
        }

        /** The immutable graph/RSM predicate; only executed on cache misses when enabled. */
        private fun testContinuation(state: Int, position: Int): Boolean {
            val expected = if (singleTerminalLookahead) rsm.singleTerminal[state] else -1
            if (expected >= 0) {
                directTerminalChecks++
                if (indexedLookahead && indexOrdinaryReturns && rsm.indexedLabels[expected]) {
                    // This complete physical index exists independently of the bounded waiter buckets.
                    indexedLookaheadChecks++
                    if (graph.ordinaryReturnLabels[pair(position, expected)] >= 0) return true
                } else {
                    var ordinary = graph.head[position.toLong()]
                    while (ordinary >= 0) {
                        if (countLookaheadEdges) lookaheadEdgesVisited++
                        if (graph.label[ordinary] == expected) return true
                        ordinary = graph.next[ordinary]
                    }
                }
                val row = graph.maskRows[position.toLong()]
                val site = rsm.callSite[expected]
                if (row < 0 || site < 0) return false
                val mask = if (rsm.callOpen[expected]) graph.openMask[row] else graph.closeMask[row]
                return graph.masks[mask].bits[site]
            }
            var edge = graph.head[position.toLong()]
            while (edge >= 0) {
                if (countLookaheadEdges) lookaheadEdgesVisited++
                if (rsm.termHead[pair(state, graph.label[edge])] >= 0) return true
                edge = graph.next[edge]
            }
            val row = graph.maskRows[position.toLong()]
            if (row < 0) return false
            val opens = graph.masks[graph.openMask[row]]
            val closes = graph.masks[graph.closeMask[row]]
            if (rsm.termOffsets[state + 1] - rsm.termOffsets[state] <= opens.count + closes.count) {
                var arc = rsm.termOffsets[state]
                while (arc < rsm.termOffsets[state + 1]) {
                    val label = rsm.termLabel[arc]
                    val site = rsm.callSite[label]
                    if (site >= 0 && (if (rsm.callOpen[label]) opens.bits else closes.bits)[site]) return true
                    arc++
                }
            } else {
                for (open in 0..1) {
                    val bits = if (open == 1) opens.bits else closes.bits
                    var site = bits.nextSetBit(0)
                    while (site >= 0) {
                        var label = rsm.callLabel[pair(open, site)]
                        while (label >= 0) {
                            if (rsm.termHead[pair(state, label)] >= 0) return true
                            label = rsm.callAliasNext[label]
                        }
                        site = bits.nextSetBit(site + 1)
                    }
                }
            }
            return false
        }

        private fun invocation(start: Int, origin: Int): Int {
            val candidate = invStart.size
            val previous = invocationIndex.putIfAbsent(pair(start, origin), candidate)
            if (previous >= 0) return previous
            invStart.add(start); invOrigin.add(origin); invWait.add(-1); invDone.add(-1)
            if (groupCompletions) invCompletionGroups.add(-1)
            if (indexCallReturns) invCallBucket.add(-1)
            fact(candidate, start, origin)
            return candidate
        }

        private fun fact(inv: Int, state: Int, position: Int): Int {
            if (terminalLookahead && !canContinue(state, position)) {
                rejectedSteps++
                return -1
            }
            var slot = indexedSlot(pair(inv, state))
            if (slot < 0) {
                slot = slotRows.size
                indexSlot(pair(inv, state), slot)
                // Publish both immutable key columns before consulting the ID-only index again.
                slotRows.add(inv, state)
                if (trackReplayPrefixes && !deferPrefixes) { slotProofHeads.add(-1); slotProofCounts.add(0) }
            }
            val candidate = factRows.size
            val previous = indexFact(pair(slot, position), candidate)
            if (previous >= 0) return previous
            // The ID-only index must not be consulted again until these immutable
            // key columns have been published. Neither append calls the index.
            factRows.add(slot, position)
            if (provenance) {
                // In replay mode the otherwise unused dependency-head column links
                // facts in the same caller slot; there are still no stored proofs.
                if (replayProvenance) {
                    if (trackReplayPrefixes && !deferPrefixes) {
                        factDeps.add(slotProofHeads[slot]); slotProofHeads[slot] = candidate
                        slotProofCounts[slot] = slotProofCounts[slot] + 1
                    }
                } else factDeps.add(-1)
            }
            factDoneNext.add(rsm.finals[state])
            return candidate
        }

        private fun dependency(parent: Int, a: Int, b: Int) {
            if (!provenance || replayProvenance || parent < 0) return
            val id = depA.size
            depA.add(a); depB.add(b); depNext.add(factDeps[parent]); factDeps[parent] = id
        }

        private fun returned(waiter: Int, completed: Int) {
            returnAttempts++
            val prefix = waitPrefix[waiter]
            val inv = slotRows.first(factRows.first(prefix))
            val result = fact(inv, waitReturn[waiter], factRows.second(completed))
            dependency(result, prefix, completed)
        }

        private fun cacheReturn(bucket: Int, fact: Int) {
            if (bucketDone[bucket] == -2) return
            if (cachedReturnFact.size >= returnCacheLimit) {
                // Partial lists are never used. Late callers fall back to invDone.
                bucketDone[bucket] = -2
                return
            }
            val record = cachedReturnFact.size
            cachedReturnFact.add(fact); cachedReturnNext.add(bucketDone[bucket]); bucketDone[bucket] = record
        }

        /** Union of exactly the predicates a completed group can be asked to satisfy. */
        private inner class CompletionDemand {
            val labels = BooleanArray(rsm.labels.size)
            private val opens: DemandMasks
            private val closes: DemandMasks
            init {
                for (arc in 0 until rsm.ntDestination.size) {
                    val state = rsm.ntDestination[arc]
                    val indexed = if (indexOrdinaryReturns) rsm.returnLabel[state] else -1
                    if (indexed >= 0) labels[indexed] = true
                    if (terminalLookahead && !rsm.finals[state] && rsm.ntOffsets[state] == rsm.ntOffsets[state + 1]) {
                        for (term in rsm.termOffsets[state] until rsm.termOffsets[state + 1]) labels[rsm.termLabel[term]] = true
                    }
                }
                fun sites(open: Boolean): IntArray = labels.indices.asSequence()
                    .filter { labels[it] && rsm.callSite[it] >= 0 && rsm.callOpen[it] == open }
                    .map { rsm.callSite[it] }.distinct().sorted().toList().toIntArray()
                opens = DemandMasks(sites(true)); closes = DemandMasks(sites(false))
            }
            fun mask(raw: Int, open: Boolean): Int = (if (open) opens else closes).project(raw)
            // Primitive arrays only, excluding object headers, boxed signature/pool entries and RSS.
            val payloadBytes get() = labels.size.toLong() + opens.payloadBytes + closes.payloadBytes
        }

        /** Dense site ordinals keep projection allocation independent of the largest raw site ID. */
        private inner class DemandMasks(private val sites: IntArray) {
            private val ordinals = PairIndex()
            private val projected = PairIndex()
            private val pool = HashMap<BitSet, Int>()
            private val masks = ArrayList<BitSet>()
            init {
                for ((ordinal, site) in sites.withIndex()) ordinals.putIfAbsent(site.toLong(), ordinal)
                val empty = BitSet(); pool[empty] = 0; masks.add(empty)
            }
            fun project(raw: Int): Int {
                if (raw == 0 || sites.isEmpty()) return 0
                val previous = projected[raw.toLong()]
                if (previous >= 0) return previous
                val source = graph.masks[raw]
                val bits = BitSet()
                if (source.count < sites.size) {
                    var site = source.bits.nextSetBit(0)
                    while (site >= 0) {
                        val ordinal = ordinals[site.toLong()]
                        if (ordinal >= 0) bits.set(ordinal)
                        if (site == Int.MAX_VALUE) break
                        site = source.bits.nextSetBit(site + 1)
                    }
                } else for ((ordinal, site) in sites.withIndex()) if (source.bits[site]) bits.set(ordinal)
                val id = pool.getOrPut(bits) { masks.size.also { masks.add(bits) } }
                projected.putIfAbsent(raw.toLong(), id)
                return id
            }
            val payloadBytes get() = sites.size * 4L + ordinals.payloadBytes + projected.payloadBytes + masks.sumOf { it.size().toLong() / 8 }
        }

        /** Full baseline or projection onto demanded predicates; destinations remain per-fact. */
        private fun continuationSignature(position: Int): Int {
            val previous = positionSignature[position.toLong()]
            if (previous >= 0) return previous
            val labels = HashSet<Int>()
            var edge = graph.head[position.toLong()]
            while (edge >= 0) {
                val label = graph.label[edge]
                if (completionDemand?.labels?.get(label) != false) labels.add(label)
                edge = graph.next[edge]
            }
            val row = graph.maskRows[position.toLong()]
            val open = if (row < 0) 0 else graph.openMask[row]
            val close = if (row < 0) 0 else graph.closeMask[row]
            val signature = ContinuationSignature(labels,
                completionDemand?.mask(open, true) ?: open, completionDemand?.mask(close, false) ?: close)
            val id = signatures.getOrPut(signature) { signatures.size }
            positionSignature.putIfAbsent(position.toLong(), id)
            return id
        }

        private fun prependCompleted(inv: Int, fact: Int, position: Int) {
            if (!groupCompletions || invCompletionGroups[inv] == -2) {
                factDoneNext[fact] = invDone[inv]; invDone[inv] = fact
                return
            }
            val key = pair(inv, continuationSignature(position))
            val old = completionGroupIndex[key]
            if (old >= 0) {
                factDoneNext[fact] = completionHeads[old]
                val previous = completionPrevious[old]
                if (previous < 0) invDone[inv] = fact else factDoneNext[completionTails[previous]] = fact
                completionHeads[old] = fact; completionSizes[old] = completionSizes[old] + 1
                return
            }
            if (completionHeads.size >= completedGroupLimit) {
                invCompletionGroups[inv] = -2; completionGroupFallbacks++
                factDoneNext[fact] = invDone[inv]; invDone[inv] = fact
                return
            }
            val group = completionHeads.size
            completionGroupIndex.putIfAbsent(key, group)
            val next = invCompletionGroups[inv]
            completionHeads.add(fact); completionTails.add(fact); completionSizes.add(1)
            completionNext.add(next); completionPrevious.add(-1)
            if (next >= 0) completionPrevious[next] = group
            invCompletionGroups[inv] = group
            factDoneNext[fact] = invDone[inv]; invDone[inv] = fact
        }

        /** Only the predicate is shared; all matching final-state IDs are delivered. */
        private inline fun scanCompleted(callee: Int, label: Int, state: Int, indexed: Boolean,
                                         action: (Int) -> Unit) {
            if (!groupCompletions || invCompletionGroups[callee] == -2) {
                var completed = invDone[callee]
                while (completed >= 0) {
                    if (indexed) returnIndexScans++
                    if (label < 0 || returnAvailable(factRows.second(completed), label)) action(completed)
                    completed = factDoneNext[completed]
                }
                return
            }
            var group = invCompletionGroups[callee]
            while (group >= 0) {
                completionGroupChecks++
                var completed = completionHeads[group]
                val position = factRows.second(completed)
                val available = if (label >= 0) returnAvailable(position, label)
                    else state < 0 || !terminalLookahead || canContinue(state, position)
                if (available) {
                    while (true) {
                        if (indexed) returnIndexScans++
                        action(completed)
                        if (completed == completionTails[group]) break
                        completed = factDoneNext[completed]
                    }
                } else completionFactsSkipped += completionSizes[group].toLong()
                group = completionNext[group]
            }
        }

        private fun releaseCompletionGroups() {
            completionGroupColumns.forEach { it.clear() }
            positionSignature.clear(); completionGroupIndex.clear(); signatures.clear(); completionDemand = null
        }

        private fun returnBucket(callee: Int, label: Int): Int {
            val key = pair(callee, label)
            val old = returnBuckets[key]
            if (old >= 0) return old
            val call = rsm.callSite[label] >= 0
            if (call && callReturnGroups >= callReturnBucketLimit) {
                callReturnFallbacks++
                return -1
            }
            val bucket = bucketWait.size
            returnBuckets.putIfAbsent(key, bucket); bucketWait.add(-1); bucketDone.add(-1)
            if (indexCallReturns) {
                bucketCallLabel.add(label)
                bucketCallNext.add(if (call) invCallBucket[callee] else -1)
                if (call) { invCallBucket[callee] = bucket; callReturnGroups++ }
            }
            scanCompleted(callee, label, -1, true) { cacheReturn(bucket, it) }
            return bucket
        }

        private fun returnAvailable(position: Int, label: Int): Boolean {
            if (graph.ordinaryReturnLabels[pair(position, label)] >= 0) return true
            val site = rsm.callSite[label]
            if (site < 0) return false
            val row = graph.maskRows[position.toLong()]
            if (row < 0) return false
            callReturnChecks++
            val mask = if (rsm.callOpen[label]) graph.openMask[row] else graph.closeMask[row]
            return graph.masks[mask].bits[site]
        }

        private fun registerWaiter(prefix: Int, callee: Int, destination: Int) {
            val waiter = waitPrefix.size
            waitPrefix.add(prefix); waitReturn.add(destination)
            val label = if (indexOrdinaryReturns) rsm.returnLabel[destination] else -1
            val bucket = if (label >= 0) returnBucket(callee, label) else -1
            if (bucket >= 0) {
                waitNext.add(bucketWait[bucket]); bucketWait[bucket] = waiter
                if (bucketDone[bucket] == -2) {
                    scanCompleted(callee, label, -1, true) { returned(waiter, it) }
                } else {
                    var record = bucketDone[bucket]
                    while (record >= 0) { returned(waiter, cachedReturnFact[record]); record = cachedReturnNext[record] }
                }
            } else {
                waitNext.add(invWait[callee]); invWait[callee] = waiter
                scanCompleted(callee, -1, destination, false) { returned(waiter, it) }
            }
        }

        private fun deliverIndexedReturn(bucket: Int, fact: Int) {
            cacheReturn(bucket, fact)
            var waiter = bucketWait[bucket]
            while (waiter >= 0) { returned(waiter, fact); waiter = waitNext[waiter] }
        }

        private fun complete(inv: Int, fact: Int, position: Int) {
            prependCompleted(inv, fact, position)
            var waiter = invWait[inv]
            while (waiter >= 0) { returned(waiter, fact); waiter = waitNext[waiter] }
            if (!indexOrdinaryReturns) return
            var edge = graph.head[position.toLong()]
            while (edge >= 0) {
                val label = graph.label[edge]
                if (rsm.indexedLabels[label] && returnLabelStamp[label] != fact + 1) {
                    returnLabelStamp[label] = fact + 1
                    val bucket = returnBuckets[pair(inv, label)]
                    if (bucket >= 0) deliverIndexedReturn(bucket, fact)
                }
                edge = graph.next[edge]
            }
            if (!indexCallReturns) return
            var bucket = invCallBucket[inv]
            if (bucket < 0) return
            val row = graph.maskRows[position.toLong()]
            if (row < 0) return
            // Inspect only registered labels. Never expand the vertex's complete
            // site masks into a vertex×site index; share their immutable bitsets.
            val opens = graph.masks[graph.openMask[row]].bits
            val closes = graph.masks[graph.closeMask[row]].bits
            while (bucket >= 0) {
                val label = bucketCallLabel[bucket]
                if (returnLabelStamp[label] != fact + 1) {
                    callReturnChecks++
                    if ((if (rsm.callOpen[label]) opens else closes)[rsm.callSite[label]]) {
                        returnLabelStamp[label] = fact + 1
                        deliverIndexedReturn(bucket, fact)
                    }
                }
                bucket = bucketCallNext[bucket]
            }
        }

        private fun shift(prefix: Int, invocation: Int, arc: Int, to: Int) {
            val result = fact(invocation, rsm.termDestination[arc], to)
            dependency(result, prefix, -rsm.termLabel[arc] - 1)
        }

        private fun shiftLabel(prefix: Int, inv: Int, state: Int, label: Int, to: Int) {
            var arc = rsm.termHead[pair(state, label)]
            while (arc >= 0) {
                shift(prefix, inv, arc, to)
                arc = rsm.termSameNext[arc]
            }
        }

        /** Only parse-time structures: neither knownFact nor proof joins read these. */
        private fun releaseParseReturns(): Long {
            val columns = listOf(invWait, waitPrefix, waitReturn, waitNext,
                bucketWait, bucketDone, invCallBucket, bucketCallLabel, bucketCallNext,
                cachedReturnFact, cachedReturnNext)
            val bytes = columns.sumOf { it.payloadBytes } + returnBuckets.payloadBytes
            columns.forEach { it.clear() }
            returnBuckets.clear()
            // factDoneNext is deliberately retained: CompletedIndex reuses its links.
            return bytes
        }

        /** Recreate exactly the lists produced by prepending IDs at fact creation. */
        private fun rebuildReplayPrefixes(): Int {
            repeat(slotRows.size) { slotProofHeads.add(-1); slotProofCounts.add(0) }
            for (id in 0 until factRows.size) {
                val slot = factRows.first(id)
                factDeps.add(slotProofHeads[slot]); slotProofHeads[slot] = id
                slotProofCounts[slot] = slotProofCounts[slot] + 1
            }
            return factDeps.size
        }

        fun run(): CompactRsmResult {
            for (source in sources) invocation(rsm.start, source)
            // New facts append once; this cursor is the entire descriptor worklist.
            var cursor = 0
            val reportProgress = java.lang.Boolean.getBoolean("cflidr.compact.progress")
            var nextReport = 5_000_000L
            while (cursor < factRows.size) {
                val id = cursor++
                if (reportProgress && cursor >= nextReport) {
                    System.err.println("#CompactRsmProgress processed=$cursor facts=${factRows.size} " +
                        "dependencies=${depA.size} invocations=${invStart.size} rejectedSteps=$rejectedSteps " +
                        "returnAttempts=$returnAttempts returnIndexScans=$returnIndexScans cachedReturns=${cachedReturnFact.size} directTerminalChecks=$directTerminalChecks " +
                        "factLinkPayloadBytes=${factDeps.payloadBytes} " +
                        "continuationCacheHits=$continuationCacheHits continuationCacheMisses=$continuationCacheMisses " +
                        "indexedLookaheadChecks=$indexedLookaheadChecks lookaheadEdgesVisited=$lookaheadEdgesVisited lookaheadEdgesObserved=$countLookaheadEdges " +
                        "callReturnGroups=$callReturnGroups callReturnFallbacks=$callReturnFallbacks callReturnChecks=$callReturnChecks " +
                        "completionGroups=${completionHeads.size} completionGroupChecks=$completionGroupChecks " +
                        "completionGroupFallbacks=$completionGroupFallbacks completionFactsSkipped=$completionFactsSkipped " +
                        "slots=${slotRows.size} slotIndexMode=$slotIndexMode slotIndexPayloadBytes=$slotIndexPayloadBytes " +
                        "factIndexMode=$factIndexMode factIndexPayloadBytes=$factIndexPayloadBytes " +
                        "completionLinkMode=$completionLinkMode completionLinkPayloadBytes=${factDoneNext.payloadBytes} finalStateFacts=${factDoneNext.finalCount} " +
                        "keyRowStorage=$keyRowStorage keyRowsPayloadBytes=${slotRows.payloadBytes + factRows.payloadBytes} " +
                        "keyRowArrays=${slotRows.backingArrays + factRows.backingArrays}")
                    nextReport += 5_000_000L
                }
                val slot = factRows.first(id)
                val inv = slotRows.first(slot)
                val state = slotRows.second(slot)
                val position = factRows.second(id)
                if (rsm.finals[state]) {
                    complete(inv, id, position)
                }
                var nt = rsm.ntOffsets[state]
                while (nt < rsm.ntOffsets[state + 1]) {
                    val callee = invocation(rsm.ntStart[nt], position)
                    registerWaiter(id, callee, rsm.ntDestination[nt])
                    nt++
                }
                if (rsm.termOffsets[state] == rsm.termOffsets[state + 1]) continue
                var edge = graph.head[position.toLong()]
                while (edge >= 0) {
                    shiftLabel(id, inv, state, graph.label[edge], graph.to[edge])
                    edge = graph.next[edge]
                }
                val row = graph.maskRows[position.toLong()]
                if (row >= 0) {
                    val opens = graph.masks[graph.openMask[row]]
                    val closes = graph.masks[graph.closeMask[row]]
                    val transitions = rsm.termOffsets[state + 1] - rsm.termOffsets[state]
                    if (transitions <= opens.count + closes.count) {
                        var arc = rsm.termOffsets[state]
                        while (arc < rsm.termOffsets[state + 1]) {
                            val label = rsm.termLabel[arc]
                            val site = rsm.callSite[label]
                            if (site >= 0 && (if (rsm.callOpen[label]) opens.bits else closes.bits)[site])
                                shift(id, inv, arc, position)
                            arc++
                        }
                    } else {
                        for (open in 0..1) {
                            val bits = if (open == 1) opens.bits else closes.bits
                            var site = bits.nextSetBit(0)
                            while (site >= 0) {
                                var label = rsm.callLabel[pair(open, site)]
                                while (label >= 0) {
                                    shiftLabel(id, inv, state, label, position)
                                    label = rsm.callAliasNext[label]
                                }
                                site = bits.nextSetBit(site + 1)
                            }
                        }
                    }
                }
            }
            val parseFactLinks = factDeps.payloadBytes
            val returnCacheRecords = cachedReturnFact.size
            val completedGroups = completionHeads.size
            val groupPayload = completionGroupPayloadBytes
            val signaturePayload = completionDemand?.payloadBytes ?: 0L
            val continuationPayload = continuationCachePayloadBytes
            val paths = HashSet<Path<Int>>()
            proofSeen = BitSet()
            proofStack = IntPages()
            for (source in sources) {
                val inv = invocationIndex[pair(rsm.start, source)]
                if (inv < 0) continue
                var id = invDone[inv]
                while (id >= 0) {
                    val to = factRows.second(id)
                    if (slotRows.second(factRows.first(id)) == rsm.finish && source != to) {
                        if (to in targets) paths.add(Path(source, to))
                        if (provenance && (allRoots || to in targets)) pushProof(id)
                    }
                    id = factDoneNext[id]
                }
            }
            releaseCompletionGroups()
            continuationPositions = null; continuationAnswers = null
            val releasedParseBytes = if (deferPrefixes) releaseParseReturns() else 0L
            val rebuiltPrefixes = if (deferPrefixes && proofStack.size > 0) rebuildReplayPrefixes() else 0
            val collector = TerminalGraphCollector<Int>(symbolic, input)
            // Root lists have been consumed: reuse their links for reverse completion joins.
            val completedByEnd = CompletedIndex()
            if (provenance && replayProvenance && proofStack.size > 0) {
                for (inv in 0 until invStart.size) {
                    var id = invDone[inv]
                    while (id >= 0) {
                        val next = factDoneNext[id]
                        completedByEnd.add(inv, id)
                        id = next
                    }
                }
            }
            var replayedDependencies = 0L
            var replayedFacts = 0L
            while (proofStack.size > 0) {
                val id = proofStack.pop()
                if (replayProvenance) {
                    replayedDependencies += replayFact(id, completedByEnd, collector)
                    replayedFacts++
                    if (reportProgress && replayedFacts % 5_000_000L == 0L)
                        System.err.println("#CompactRsmReplay facts=$replayedFacts proofs=$replayedDependencies ntCandidates=$replayNtCandidates")
                    continue
                }
                var dep = factDeps[id]
                while (dep >= 0) {
                    val a = depA[dep]; val b = depB[dep]
                    pushProof(a)
                    if (b >= 0) pushProof(b)
                    else {
                        val label = -b - 1
                        val from = factRows.second(a); val to = factRows.second(id)
                        collectTerminal(from, label, to, collector)
                    }
                    dep = depNext[dep]
                }
            }
            return CompactRsmResult(paths, collector.toGraph(), factRows.size, depA.size, invStart.size, rejectedSteps, replayedDependencies, replayNtCandidates,
                returnAttempts, returnIndexScans, returnCacheRecords, directTerminalChecks, factIndexPayloadBytes, idOnlyFactIndex,
                callReturnGroups, callReturnFallbacks, callReturnChecks, factDeps.payloadBytes, completedByEnd.pointPayloadBytes,
                parseFactLinks, rebuiltPrefixes, releasedParseBytes,
                completedGroups, completionGroupChecks, completionGroupFallbacks, completionFactsSkipped, groupPayload, signaturePolicy, signaturePayload, continuationCacheHits, continuationCacheMisses, continuationPayload, indexedLookaheadChecks, lookaheadEdgesVisited, countLookaheadEdges,
                slotRows.size, slotIndexPayloadBytes, idOnlySlotIndex, completionLinkMode, factDoneNext.payloadBytes, factDoneNext.finalCount, keyRowStorage,
                slotRows.payloadBytes + factRows.payloadBytes, slotRows.backingArrays + factRows.backingArrays)
        }
    }

    private class CompiledRsm(root: RsmState, directLookahead: Boolean, callReturns: Boolean) {
        private val states = ArrayList<RsmState>()
        private val stateIds = IdentityHashMap<RsmState, Int>()
        val labelIds = HashMap<ITerminal, Int>(); val labels = ArrayList<ITerminal>()
        val termHead = PairIndex(); val termLabel = IntPages(); val termDestination = IntPages()
        val termSameNext = IntPages(); val ntStart = IntPages(); val ntDestination = IntPages()
        val termSource = IntPages(); val ntSource = IntPages()
        val termBackByLabel = PairIndex()
        val termBackHead: IntArray; val termBackNext: IntArray; val termBackCount: IntArray
        val termBackLabelNext: IntArray
        val ntBackHead: IntArray; val ntBackNext: IntArray
        val callLabel = PairIndex()
        val start: Int
        val finish: Int
        val finals: BooleanArray
        val termOffsets: IntArray
        val ntOffsets: IntArray
        val callSite: IntArray
        val callOpen: BooleanArray
        val callAliasNext: IntArray
        val returnLabel: IntArray
        val singleTerminal: IntArray
        val indexedLabels: BooleanArray

        private fun state(s: RsmState): Int = stateIds[s] ?: states.size.also { stateIds[s] = it; states.add(s) }
        init {
            start = state(root)
            require(root.outgoingEdges.isNotEmpty()) { "missing fictive RSM wrapper" }
            finish = state(root.outgoingEdges[0].destinationState)
            var i = 0
            while (i < states.size) {
                val s = states[i++]
                for (e in s.terminalEdgesStorage) state(e.destinationState)
                for (e in s.nonterminalEdgesStorage) {
                    state(e.destinationState); state((e.symbol as Nonterminal).startState)
                }
            }
            finals = BooleanArray(states.size) { states[it].isFinal }
            termOffsets = IntArray(states.size + 1); ntOffsets = IntArray(states.size + 1)
            for (id in states.indices) {
                termOffsets[id] = termLabel.size; ntOffsets[id] = ntStart.size
                for (e in states[id].terminalEdgesStorage) {
                    val symbol = e.symbol as ITerminal
                    val label = labelIds.getOrPut(symbol) { labels.size.also { labels.add(symbol) } }
                    val arc = termLabel.size; val key = pair(id, label)
                    termSource.add(id); termLabel.add(label); termDestination.add(stateIds.getValue(e.destinationState))
                    termSameNext.add(termHead[key]); termHead.set(key, arc)
                }
                for (e in states[id].nonterminalEdgesStorage) {
                    ntSource.add(id); ntStart.add(stateIds.getValue((e.symbol as Nonterminal).startState))
                    ntDestination.add(stateIds.getValue(e.destinationState))
                }
            }
            termOffsets[states.size] = termLabel.size; ntOffsets[states.size] = ntStart.size
            // A single arc has one exact literal label. Multiple arcs retain the
            // previous path, even when their labels happen to be identical.
            singleTerminal = if (directLookahead) IntArray(states.size) { state ->
                val first = termOffsets[state]
                if (termOffsets[state + 1] == first + 1) termLabel[first] else -1
            } else IntArray(0)
            termBackHead = IntArray(states.size) { -1 }; termBackCount = IntArray(states.size)
            termBackNext = IntArray(termLabel.size); termBackLabelNext = IntArray(termLabel.size)
            for (arc in 0 until termLabel.size) {
                val state = termDestination[arc]; val key = pair(state, termLabel[arc])
                termBackNext[arc] = termBackHead[state]; termBackHead[state] = arc; termBackCount[state]++
                termBackLabelNext[arc] = termBackByLabel[key]; termBackByLabel.set(key, arc)
            }
            ntBackHead = IntArray(states.size) { -1 }; ntBackNext = IntArray(ntStart.size)
            for (arc in 0 until ntStart.size) {
                val state = ntDestination[arc]
                ntBackNext[arc] = ntBackHead[state]; ntBackHead[state] = arc
            }
            callSite = IntArray(labels.size) { -1 }; callOpen = BooleanArray(labels.size)
            callAliasNext = IntArray(labels.size) { -1 }
            for ((id, terminal) in labels.withIndex()) {
                val text = terminal.toString()
                if (text.startsWith("op--") || text.startsWith("cp--")) {
                    val site = text.substring(4).toIntOrNull() ?: continue
                    if (site < 0) continue
                    callSite[id] = site; callOpen[id] = text[0] == 'o'
                    val key = pair(if (callOpen[id]) 1 else 0, site)
                    callAliasNext[id] = callLabel[key]
                    callLabel.set(key, id)
                }
            }
            returnLabel = IntArray(states.size) { state ->
                val start = termOffsets[state]
                if (!finals[state] && ntOffsets[state] == ntOffsets[state + 1] &&
                    termOffsets[state + 1] == start + 1 && (callReturns || callSite[termLabel[start]] < 0)) termLabel[start] else -1
            }
            indexedLabels = BooleanArray(labels.size)
            for (arc in 0 until ntDestination.size) {
                val label = returnLabel[ntDestination[arc]]
                if (label >= 0) indexedLabels[label] = true
            }
        }
    }

    private data class Mask(val bits: BitSet, val count: Int)
    private class CompiledInput(input: InputGraph<Int, TerminalInputLabel>, rsm: CompiledRsm, reverse: Boolean, indexReturns: Boolean) {
        val head = PairIndex(); val to = IntPages(); val label = IntPages(); val next = IntPages()
        val reverseHead = PairIndex(); val from = IntPages(); val reverseNext = IntPages()
        val ordinaryReturnLabels = PairIndex()
        val maskRows = PairIndex(); val openMask = IntPages(); val closeMask = IntPages()
        val masks = ArrayList<Mask>()
        init {
            for ((from, outgoing) in input.edges) for (e in outgoing) {
                val terminal = rsm.labelIds[e.label.terminal] ?: continue
                if (indexReturns && rsm.indexedLabels[terminal]) ordinaryReturnLabels.putIfAbsent(pair(from, terminal), 0)
                val id = to.size
                to.add(e.targetVertex); label.add(terminal); next.add(head[from.toLong()]); head.set(from.toLong(), id)
                if (reverse) {
                    this.from.add(from); reverseNext.add(reverseHead[e.targetVertex.toLong()])
                    reverseHead.set(e.targetVertex.toLong(), id)
                }
            }
            masks.add(Mask(BitSet(), 0))
            if (input is CallLoopInputGraph) {
                val pool = HashMap<BitSet, Int>()
                pool[masks[0].bits] = 0
                fun intern(bits: BitSet): Int = pool.getOrPut(bits) {
                    masks.size.also { masks.add(Mask(bits, bits.cardinality())) }
                }
                for (vertex in input.vertices) {
                    val opens = input.callSites(vertex, true); val closes = input.callSites(vertex, false)
                    if (opens.isEmpty && closes.isEmpty) continue
                    val row = openMask.size
                    maskRows.putIfAbsent(vertex.toLong(), row)
                    openMask.add(intern(opens)); closeMask.add(intern(closes))
                }
            }
        }
    }

    private fun pair(a: Int, b: Int): Long = (a.toLong() shl 32) or (b.toLong() and 0xffffffffL)

    /** Paged columns avoid a giant old+new allocation on growth. */
    private class IntPages {
        private val pages = ArrayList<IntArray>()
        val payloadBytes: Long get() = pages.size.toLong() * 4096 * 4
        var size = 0
            private set
        fun add(value: Int): Int {
            check(size < Int.MAX_VALUE - 1) { "compact parser integer ID capacity exhausted" }
            val id = size++
            if (id ushr 12 == pages.size) pages.add(IntArray(4096))
            pages[id ushr 12][id and 4095] = value
            return id
        }
        operator fun get(id: Int): Int = pages[id ushr 12][id and 4095]
        operator fun set(id: Int, value: Int) { pages[id ushr 12][id and 4095] = value }
        fun pop(): Int { check(size > 0); return get(--size) }
        fun clear() { pages.clear(); size = 0 }
    }

    /** Primitive sharded index: bounded resize peak, no boxed per-fact keys or values. */
    private class PairIndex {
        private class Bucket {
            var keys = LongArray(16); var values = IntArray(16); var count = 0
        }
        private val buckets = arrayOfNulls<Bucket>(64)
        fun clear() { buckets.fill(null) }
        val payloadBytes: Long get() = buckets.sumOf { b ->
            if (b == null) 0L else b.keys.size * 8L + b.values.size * 4L
        }
        private fun hash(key: Long): Long {
            var h = key
            h = (h xor (h ushr 33)) * -49064778989728563L
            h = (h xor (h ushr 33)) * -4265267296055464877L
            return h xor (h ushr 33)
        }
        operator fun get(key: Long): Int {
            val h = hash(key); val b = buckets[(h ushr 58).toInt()] ?: return -1
            var slot = h.toInt() and (b.keys.size - 1)
            while (b.values[slot] != 0) {
                if (b.keys[slot] == key) return b.values[slot] - 1
                slot = (slot + 1) and (b.keys.size - 1)
            }
            return -1
        }
        fun putIfAbsent(key: Long, value: Int): Int = put(key, value, false)
        fun set(key: Long, value: Int) { put(key, value, true) }
        private fun put(key: Long, value: Int, replace: Boolean): Int {
            require(value >= 0 && value < Int.MAX_VALUE)
            val h = hash(key); val shard = (h ushr 58).toInt()
            val b = buckets[shard] ?: Bucket().also { buckets[shard] = it }
            if (b.count.toLong() * 10 >= b.keys.size.toLong() * 7) {
                val oldKeys = b.keys; val oldValues = b.values
                check(oldKeys.size <= (1 shl 28)) { "compact parser hash shard capacity exhausted" }
                b.keys = LongArray(oldKeys.size * 2); b.values = IntArray(b.keys.size)
                for (i in oldKeys.indices) if (oldValues[i] != 0) {
                    var slot = hash(oldKeys[i]).toInt() and (b.keys.size - 1)
                    while (b.values[slot] != 0) slot = (slot + 1) and (b.keys.size - 1)
                    b.keys[slot] = oldKeys[i]; b.values[slot] = oldValues[i]
                }
            }
            var slot = h.toInt() and (b.keys.size - 1)
            while (b.values[slot] != 0) {
                if (b.keys[slot] == key) {
                    val previous = b.values[slot] - 1
                    if (replace) b.values[slot] = value + 1
                    return previous
                }
                slot = (slot + 1) and (b.keys.size - 1)
            }
            b.keys[slot] = key; b.values[slot] = value + 1; b.count++
            return -1
        }
    }
}
