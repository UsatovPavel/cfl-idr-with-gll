package org.cfl_idr_with_gll.grammar

import org.cfl_idr_with_gll.CallBoundary
import org.cfl_idr_with_gll.terminal.ITerminalFormat
import org.cfl_idr_with_gll.terminal.ITerminalFormat.BracketType
import org.ucfs.grammar.combinator.Grammar
import org.ucfs.grammar.combinator.regexp.Epsilon
import org.ucfs.grammar.combinator.regexp.Nt
import org.ucfs.grammar.combinator.regexp.Regexp
import org.ucfs.grammar.combinator.regexp.or
import org.ucfs.grammar.combinator.regexp.times
import org.ucfs.rsm.symbol.Term

/**
 * Creates an Alpha grammar that precisely tracks parentheses but approximates brackets.
 *
 * Corresponds to the base grammar `D'(Σ_α, Σ_β)` from the article,
 * used as the Alpha grammar in the baseline mutual refinement method.
 *
 * Alpha grammars are used in the mutual refinement algorithm to:
 * 1. Precisely match parentheses (require exact open/close pairs)
 * 2. Approximate brackets (accept any bracket symbol individually)
 *
 * @param terminalFormat the format parser for generating bracket labels
 * @param parenthesesIds list of identifiers for parentheses-type brackets
 * @param bracketsIds list of identifiers for bracket-type brackets
 * @return an Alpha [Grammar] for mutual refinement
 */
internal fun dyckAlphaGrammar(
	terminalFormat: ITerminalFormat,
	parenthesesIds: List<String>,
	bracketsIds: List<String>
): Grammar {
	return object : Grammar() {
		val S by Nt().asStart()

		init {
			var alternatives: Regexp = Epsilon or (Term("normal") * S)

			// labeled parentheses: require exact open/close labels
			for (parId in parenthesesIds) {
				val open = terminalFormat.generateLabel(BracketType.Parentheses, parId, true)
				val close = terminalFormat.generateLabel(BracketType.Parentheses, parId, false)
				alternatives = alternatives or ((Term(open) * S * Term(close)) * S)
			}

			for (brId in bracketsIds) {
				val open = terminalFormat.generateLabel(BracketType.Brackets, brId, true)
				val close = terminalFormat.generateLabel(BracketType.Brackets, brId, false)
				alternatives = alternatives or (Term(open) * S)
				alternatives = alternatives or (Term(close) * S)
			}

			S /= alternatives
		}
	}
}

/**
 * Creates an Alpha grammar with k-parity conditions for enhanced precision.
 *
 * Corresponds to the grammar `D_parᵏ(Σ_α, Σ_β)` from the article (Sect. 4.1).
 * Special cases by k:
 * - k=1 → `D_par(Σ_α, Σ_β)`, used in method **PAR**
 * - k=2 → `D_par²(Σ_α, Σ_β)`, used in method **PAR2**
 * - k=n → `D_parⁿ(Σ_α, Σ_β)`, used in method **PARk** (parameterized)
 *
 * This grammar extends the basic Alpha grammar by tracking parity of bracket counts
 * across k groups.
 *
 * @param terminalFormat the format parser for generating bracket labels
 * @param parenthesesIds list of identifiers for parentheses-type brackets
 * @param bracketsIds list of identifiers for bracket-type brackets
 * @param k the number of parity groups (1 ≤ k ≤ number of bracket types)
 * @return an enhanced Alpha [Grammar] with parity tracking
 */
internal fun dyckAlphaGrammarKParity(
	terminalFormat: ITerminalFormat,
	parenthesesIds: List<String>,
	bracketsIds: List<String>,
	k: Int,
	boundary: CallBoundary = CallBoundary.BALANCED
): Grammar {
	return object : Grammar() {
		val S by Nt().asStart()

		init {
			val grammar = this
			val numStates = 1 shl k // 2^k - Total number of parity states

			// Create 2^k non-terminals (states)
			// Each state S_mask corresponds to a row where the parity
			// of the k brackets is equal to the 'mask'
			val Smap = buildMap<Int, Nt> {
				for (mask in 0 until numStates) {
					val p = maskToParity(mask, k)
					val nt = Nt()
					initNtReflectively(grammar, nt, "S$p")
					put(mask, nt)
				}
			}

			// First the numbers in numerical order, then the remaining strings in lexicographic order
			val sortedB = bracketsIds.sortedWith(
				compareBy(
					{ it.toIntOrNull() == null },
					{ it.toIntOrNull() },
					{ it }
				))
			val labelGroup = mutableMapOf<String, Int>()
			// Assign each group of brackets the corresponding bit (group)
			for ((i, label) in sortedB.withIndex()) {
				labelGroup[label] = i % k
			}

			for (currentMask in 0 until numStates) {
				val currentNt = Smap.getValue(currentMask)
				val alternatives = mutableListOf<Regexp>()

				// Exit Rule (Eq 10)
				if (currentMask == 0) {
					alternatives.add(Epsilon)
				}

				// Rules for BRACKETS - Beta (Eq 12, 13)
				// Brackets consume a token and change state (XOR by 1 bit)
				// Rule: Target -> Terminal * Next, where Target = Bit ^ Next
				for (brId in sortedB) {
					val group = labelGroup.getValue(brId)
					val bit = 1 shl group

					val nextMask = currentMask xor bit
					val nextNt = Smap.getValue(nextMask)

					val open = Term(terminalFormat.generateLabel(BracketType.Brackets, brId, true))
					val close = Term(terminalFormat.generateLabel(BracketType.Brackets, brId, false))

					alternatives.add(open * nextNt)
					alternatives.add(close * nextNt)
				}

				// Rules for PARENTHESES - Alpha (Eq 11 + 14)
				// Parentheses are transparent (do not add their parity) and contain a substring.
				// Rule: Target -> ( Inner ) * Next, where Target = Inner ^ Next
				for (parId in parenthesesIds) {
					val open = Term(terminalFormat.generateLabel(BracketType.Parentheses, parId, true))
					val close = Term(terminalFormat.generateLabel(BracketType.Parentheses, parId, false))

					// We iterate over all possible masks for the content INSIDE the parentheses (innerMask)
					for (innerMask in 0 until numStates) {
						val S_inner = Smap.getValue(innerMask)

						val nextMask = currentMask xor innerMask
						val S_next = Smap.getValue(nextMask)

						alternatives.add((open * S_inner * close) * S_next)
					}
				}

				alternatives.add(Term("normal") * currentNt)

				// Combine all alternatives into one rule for the current non-terminal
				if (alternatives.isNotEmpty()) {
					var combined = alternatives[0]
					for (i in 1 until alternatives.size) {
						combined = combined or alternatives[i]
					}
					currentNt /= combined
				}
			}

			if (boundary != CallBoundary.BALANCED && parenthesesIds.isNotEmpty()) {
				// D is Smap. P = D (return D)* (call D)*. Once a pending call is
				// chosen, only the suffix Q = D (call D)* can follow. An actual
				// matched call still contains only D, so mismatches cannot escape.
				fun site(name: String, open: Boolean): Nt {
					val nt = Nt().also { initNtReflectively(grammar, it, name) }
					nt /= parenthesesIds.map<String, Regexp> {
						Term(terminalFormat.generateLabel(BracketType.Parentheses, it, open))
					}.reduce { a, b -> a or b }
					return nt
				}
				fun states(name: String) = List(numStates) { mask ->
					Nt().also { initNtReflectively(grammar, it, "$name$mask") }
				}
				val ret = site("Return", false)
				val partial = states("P")
				val call = if (boundary == CallBoundary.PARTIAL) site("Call", true) else null
				val suffix = if (call != null) states("Q") else emptyList()
				for (mask in partial.indices) {
					var rule: Regexp = Smap.getValue(mask)
					var tail: Regexp = Smap.getValue(mask)
					for (prefix in partial.indices) {
						val balanced = Smap.getValue(prefix)
						val rest = mask xor prefix
						rule = rule or (balanced * ret * partial[rest])
						if (call != null) {
							val pending = balanced * call * suffix[rest]
							tail = tail or pending
							rule = rule or pending
						}
					}
					if (call != null) suffix[mask] /= tail
					partial[mask] /= rule
				}
				S /= partial[0]
			} else {
				S /= Smap.getValue(0)
			}
		}
	}
}

/**
 * Creates an Alpha grammar with k-parity conditions and label exclusion.
 *
 * Corresponds to the grammar used in the **PARErase** method (Sect. 4.2).
 *
 * This grammar extends [dyckAlphaGrammarKParity] by excluding a specific bracket label
 * from parity tracking. The excluded label does not affect parity states.
 *
 * @param terminalFormat the format parser for generating bracket labels
 * @param parenthesesIds list of identifiers for parentheses-type brackets
 * @param bracketsIds list of identifiers for bracket-type brackets
 * @param k the number of parity groups
 * @param exLabel the bracket identifier to exclude from parity tracking
 * @return an Alpha [Grammar] with parity tracking and label exclusion
 */
internal fun dyckAlphaGrammarKParityExclude(
	terminalFormat: ITerminalFormat,
	parenthesesIds: List<String>,
	bracketsIds: List<String>,
	k: Int,
	exLabel: String
): Grammar {

	return object : Grammar() {
		val S by Nt().asStart()

		init {
			val grammar = this
			val numStates = 1 shl k

			val Smap = buildMap<Int, Nt> {
				for (mask in 0 until numStates) {
					val p = maskToParity(mask, k)
					val nt = Nt()
					initNtReflectively(grammar, nt, "S$p")
					put(mask, nt)
				}
			}

			// First the numbers in numerical order, then the remaining strings in lexicographic order
			val sortedB = bracketsIds.sortedWith(
				compareBy(
					{ it.toIntOrNull() == null },
					{ it.toIntOrNull() },
					{ it }
				))
			val labelGroup = mutableMapOf<String, Int>()
			for ((i, label) in sortedB.withIndex()) {
				labelGroup[label] = i % k
			}

			for (currentMask in 0 until numStates) {
				val currentNt = Smap.getValue(currentMask)
				val alternatives = mutableListOf<Regexp>()

				if (currentMask == 0) {
					alternatives.add(Epsilon)
				}

				for (brId in sortedB) {
					val nextMask = if (brId == exLabel) {
						currentMask
					} else {
						val group = labelGroup.getValue(brId)
						val bit = 1 shl group
						currentMask xor bit
					}

					val nextNt = Smap.getValue(nextMask)

					val open = Term(terminalFormat.generateLabel(BracketType.Brackets, brId, true))
					val close = Term(terminalFormat.generateLabel(BracketType.Brackets, brId, false))

					alternatives.add(open * nextNt)
					alternatives.add(close * nextNt)
				}

				for (parId in parenthesesIds) {
					val open = Term(terminalFormat.generateLabel(BracketType.Parentheses, parId, true))
					val close = Term(terminalFormat.generateLabel(BracketType.Parentheses, parId, false))

					for (innerMask in 0 until numStates) {
						val S_inner = Smap.getValue(innerMask)

						val nextMask = currentMask xor innerMask
						val S_next = Smap.getValue(nextMask)

						alternatives.add((open * S_inner * close) * S_next)
					}
				}

				alternatives.add(Term("normal") * currentNt)

				if (alternatives.isNotEmpty()) {
					var combined = alternatives[0]
					for (i in 1 until alternatives.size) {
						combined = combined or alternatives[i]
					}
					currentNt /= combined
				}
			}

			S /= Smap.getValue(0)
		}
	}
}

/**
 * Creates an Alpha grammar with k-parity conditions and structured equality (valid endpoints).
 *
 * Corresponds to the grammar `D⁺_parᵏ(Σ_α, Σ_β)` from the article (Sect. 4.1),
 * defined as `D_parᵏ(Σ_α, Σ_β) ∩ R'(Σ_β)`, where `R'(Σ_β)` is the regular language
 * accepting only strings that start with an opening bracket and end with a closing bracket.
 * Special cases by k:
 * - k=2 → `D⁺_par²(Σ_α, Σ_β)`, used in methods **PAR2E** (`se`) and **COM** (`all`)
 *
 * This grammar combines parity tracking with the "valid endpoints" condition.
 * It ensures strings start in state QE and end in either QE or QC, improving precision
 * by tracking bracket opening/closing patterns.
 *
 * @param terminalFormat the format parser for generating bracket labels
 * @param parenthesesIds list of identifiers for parentheses-type brackets
 * @param bracketsIds list of identifiers for bracket-type brackets
 * @param k the number of parity groups
 * @return an Alpha [Grammar] with parity and structured equality constraints
 */
internal fun dyckAlphaGrammarKParitySe(
	terminalFormat: ITerminalFormat,
	parenthesesIds: List<String>,
	bracketsIds: List<String>,
	k: Int
): Grammar {
	return object : Grammar() {
		val S by Nt().asStart()

		init {
			val grammar = this
			val numParityStates = 1 shl k // 2^k - Total number of parity states

			// Non-terminals are tracked: (Parity, StartState, EndState)
			// Smask_qStart_qEnd means: "The line takes the automaton from qStart to qEnd with mask parity"
			val SmapProduct = mutableMapOf<Triple<Int, RState, RState>, Nt>()

			// Create 2^k * 3 * 3 non-terminals
			for (mask in 0 until numParityStates) {
				val parityStr = maskToParity(mask, k)
				for (qStart in RState.entries) {
					for (qEnd in RState.entries) {
						val nt = Nt()
						initNtReflectively(grammar, nt, "S${parityStr}_${qStart}_${qEnd}")
						SmapProduct[Triple(mask, qStart, qEnd)] = nt
					}
				}
			}

			// First the numbers in numerical order, then the remaining strings in lexicographic order
			val sortedB = bracketsIds.sortedWith(
				compareBy(
					{ it.toIntOrNull() == null },
					{ it.toIntOrNull() },
					{ it }
				))
			val labelGroup = mutableMapOf<String, Int>()
			for ((i, label) in sortedB.withIndex()) {
				labelGroup[label] = i % k
			}

			for (currentMask in 0 until numParityStates) {
				for (qStart in RState.entries) {
					for (qEnd in RState.entries) {
						val currentNt = SmapProduct.getValue(Triple(currentMask, qStart, qEnd))
						val alternatives = mutableListOf<Regexp>()

						// Exit Rule
						if (currentMask == 0 && qStart == qEnd) {
							alternatives.add(Epsilon)
						}

						for (brId in sortedB) {
							val group = labelGroup.getValue(brId)
							val bit = 1 shl group

							val openTerm = Term(terminalFormat.generateLabel(BracketType.Brackets, brId, true))
							val nextMask = currentMask xor bit
							val nextQOpen = RState.QO
							alternatives.add(openTerm * SmapProduct.getValue(Triple(nextMask, nextQOpen, qEnd)))

							if (qStart != RState.QE) {
								val closeTerm = Term(terminalFormat.generateLabel(BracketType.Brackets, brId, false))
								val nextQClose = RState.QC
								alternatives.add(closeTerm * SmapProduct.getValue(Triple(nextMask, nextQClose, qEnd)))
							}
						}

						for (parId in parenthesesIds) {
							val openTerm = Term(terminalFormat.generateLabel(BracketType.Parentheses, parId, true))
							val closeTerm = Term(terminalFormat.generateLabel(BracketType.Parentheses, parId, false))

							for (innerMask in 0 until numParityStates) {
								// We don't know in what state the internal block will end
								// Therefore, we iterate through all possible intermediate states of qMid
								for (qMid in RState.entries) {
									val S_inner = SmapProduct.getValue(Triple(innerMask, qStart, qMid))

									val nextMask = currentMask xor innerMask
									val S_next = SmapProduct.getValue(Triple(nextMask, qMid, qEnd))

									alternatives.add((openTerm * S_inner * closeTerm) * S_next)
								}
							}
						}

						alternatives.add(Term("normal") * currentNt)

						if (alternatives.isNotEmpty()) {
							var combined = alternatives[0]
							for (i in 1 until alternatives.size) {
								combined = combined or alternatives[i]
							}
							currentNt /= combined
						}
					}
				}
			}

			// Valid lines in PARkE start in QE and end either in QE or in QC
			val S_QE_QE = SmapProduct.getValue(Triple(0, RState.QE, RState.QE))
			val S_QE_QC = SmapProduct.getValue(Triple(0, RState.QE, RState.QC))

			S /= S_QE_QE or S_QE_QC
		}
	}
}
