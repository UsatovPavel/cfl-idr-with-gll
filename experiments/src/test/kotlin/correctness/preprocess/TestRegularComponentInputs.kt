package correctness.preprocess

import org.cfl_idr_with_gll.getRelationalIntersectionOverApprox
import org.cfl_idr_with_gll.getRelationalIntersectionOverApproxWithInputs
import org.cfl_idr_with_gll.grammar.regular.AdjacentDyckAutomaton
import org.ucfs.input.FiniteDomainInput
import org.ucfs.input.relation.FiniteRelation
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.test.*

class TestRegularComponentInputs {
    private fun relation(from:Int,to:Int)=FiniteRelation.Builder().apply{addRow(from,BitSet().apply{set(to)})}.build()
    private data class Arc(val from:Int,val to:Int,val label:String,val transfer:FiniteRelation)
    private class Input(val arcs:List<Arc>):FiniteDomainInput<Int>{
        override fun domain(vertex:Int)=BitSet().apply{set(0,2)}
        override fun forEachMatching(vertex:Int,terminal:ITerminal,visit:(Int,FiniteRelation)->Unit){
            arcs.filter{it.from==vertex && Term(it.label)==terminal}.forEach{visit(it.to,it.transfer)}
        }
    }
    @Test fun legacyTrailingPhaseLambdaStillCompilesAndObservesBothPhases(){
        val input=Input(listOf(Arc(0,1,"normal",relation(0,1))))
        var phases=0
        val result=getRelationalIntersectionOverApprox(input,setOf(0),setOf(1),emptyList(),emptyList()){ phases++ }
        assertEquals(2,phases)
        assertEquals(setOf(0 to 1),result[0 to 1]?.pairs()?.toSet())
    }
    @Test fun separateInputsPreserveDifferentWitnessesAndCorrelatedTags(){
        for(commonTagPair in listOf(false,true)){
            val field=Arc(0,1,"ob--0",relation(0,1))
            val call=Arc(0,1,"op--0",if(commonTagPair)relation(0,1) else relation(1,0))
            val input=Input(listOf(field,call))
            val expected=getRelationalIntersectionOverApprox(input,setOf(0),setOf(1),listOf("0"),listOf("0"))
            val actual=getRelationalIntersectionOverApproxWithInputs(input,setOf(0),setOf(1),listOf("0"),listOf("0"),
                componentInputs=mapOf("alpha" to Input(listOf(field)),"beta" to Input(listOf(call))))
            assertEquals(expected,actual)
            assertEquals(if(commonTagPair)setOf(0 to 1) else emptySet(),actual[0 to 1]?.pairs()?.toSet()?:emptySet())
            // Intersection of useful edge sets would lose the independently witnessed positive case.
            val wrong=getRelationalIntersectionOverApprox(Input(emptyList()),setOf(0),setOf(1),listOf("0"),listOf("0"))
            if(commonTagPair)assertNotEquals(expected,wrong)
        }
    }
    @Test fun partialOverridesAndBatchesKeepOriginalSourcesAndSameVertexRule(){
        val input=Input(listOf(Arc(0,1,"normal",relation(0,1)),Arc(2,1,"normal",relation(1,0)),
            Arc(0,0,"normal",relation(0,1))))
        for(batch in listOf(0,1,2)){
            val expected=getRelationalIntersectionOverApprox(input,setOf(0,2),setOf(0,1),emptyList(),emptyList(),batch)
            val actual=getRelationalIntersectionOverApproxWithInputs(input,setOf(0,2),setOf(0,1),emptyList(),emptyList(),batch,
                componentInputs=mapOf("alpha" to input))
            assertEquals(expected,actual)
            assertEquals(setOf(0 to 1),actual[0 to 0]?.pairs()?.toSet())
        }
    }
    @Test fun unknownPhaseCannotSilentlyFallBackToTheUnprocessedInput(){
        val input=Input(emptyList())
        assertFailsWith<IllegalArgumentException>{getRelationalIntersectionOverApproxWithInputs(input,setOf(0),setOf(1),
            emptyList(),emptyList(),componentInputs=mapOf("aplha" to input))}
    }
    @Test fun automatonRejectsLocalMismatchButLeavesFullNestingToGll(){
        val abstraction=AdjacentDyckAutomaton(2);val dfa=abstraction.automaton
        fun accepts(vararg symbols:Int):Boolean{
            var q=dfa.initialState
            for(s in symbols){q=dfa.next(q,s);if(q<0)return false}
            return dfa.acceptingStates and (1L shl q)!=0L
        }
        val o0=abstraction.symbol(true,0);val o1=abstraction.symbol(true,1)
        val c0=abstraction.symbol(false,0);val c1=abstraction.symbol(false,1)
        assertTrue(accepts());assertTrue(accepts(0,o0,0,c0))
        assertFalse(accepts(c0));assertFalse(accepts(o0));assertFalse(accepts(o0,0,c1))
        assertTrue(accepts(o0,o1,c1,c1)) // Intentionally weak: outer mismatch remains GLL's job.
        assertFailsWith<IllegalArgumentException>{AdjacentDyckAutomaton(32)}
        assertFailsWith<IllegalArgumentException>{abstraction.symbol(true,2)}
    }
    @Test fun everySmallDyckWordIsInTheRegularOverapproximation(){
        val dfa=AdjacentDyckAutomaton(2).automaton;var dyckWords=0
        for(length in 0..8){
            var count=1;repeat(length){count*=5}
            for(code in 0 until count){
                var number=code;var q=0;var depth=0;var valid=true;val stack=IntArray(length)
                repeat(length){
                    val s=number%5;number/=5
                    if(q>=0)q=dfa.next(q,s)
                    if(valid)when(s){
                        1,2->stack[depth++]=s
                        3,4->if(depth==0 || stack[--depth]!=s-2)valid=false
                    }
                }
                if(valid && depth==0){dyckWords++;assertTrue(q>=0 && dfa.acceptingStates and (1L shl q)!=0L)}
            }
        }
        assertEquals(2849,dyckWords)
    }
}
