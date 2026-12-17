package org.cfl_idr_with_gll.grammar.regular

import org.ucfs.parser.relation.preprocess.FiniteAutomaton

/**
 * A regular overapproximation, not a Dyck solver: reject a first close, a last open, and a
 * mismatched adjacent projected open/close. Every balanced Dyck word survives any consistent
 * bucket map. Outer mismatches and full nesting remain the responsibility of the original GLL.
 * Symbol 0 is neutral; matching exact open/close IDs must use the same caller-supplied bucket.
 */
class AdjacentDyckAutomaton @JvmOverloads constructor(val buckets: Int = 8) {
    init { require(buckets in 1..31) }
    val automaton: FiniteAutomaton = run {
        val closed = buckets + 1
        val table = Array(buckets + 2) { state ->
            IntArray(2 * buckets + 1) { symbol ->
                when {
                    symbol == 0 -> state
                    symbol <= buckets -> symbol
                    state == 0 -> -1
                    state == closed -> closed
                    state == symbol - buckets -> closed
                    else -> -1
                }
            }
        }
        FiniteAutomaton(buckets + 2, 2 * buckets + 1, 0, 1L or (1L shl closed), table)
    }
    fun symbol(open: Boolean, bucket: Int): Int {
        require(bucket in 0 until buckets)
        return 1 + bucket + if (open) 0 else buckets
    }
}
