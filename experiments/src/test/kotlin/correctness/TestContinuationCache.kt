package correctness

import org.cfl_idr_with_gll.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet

/** A cache keyed only by state, only by position, or using position zero as an empty marker must fail here. */
class TestContinuationCache {
    private data class Fixture(val rsm:RsmState,val graph:CallLoopInputGraph,val source:Int,val targets:Set<Int>)
    private fun edges(g:InputGraph<Int,TerminalInputLabel>)=g.edges.flatMap{(v,es)->es.map{Triple(v,it.label.toString(),it.targetVertex)}}.toSet()
    private fun same(a:InputGraph<Int,TerminalInputLabel>,b:InputGraph<Int,TerminalInputLabel>) {
        assertEquals(edges(a),edges(b))
        for(v in a.vertices+b.vertices)for(open in listOf(false,true))
            assertEquals((a as? CallLoopInputGraph)?.callSites(v,open)?:BitSet(),(b as? CallLoopInputGraph)?.callSites(v,open)?:BitSet())
    }
    private fun fixture(mixed:Boolean=false,signed:Boolean=false):Fixture {
        val vertices=if(signed)intArrayOf(-1000,Int.MIN_VALUE,0,-5,7,900)else IntArray(66){it}
        val s=Nonterminal("CacheS");val a=Nonterminal("CacheA")
        val start=RsmState(s,isStart=true);s.startState=start;val end=RsmState(s,isFinal=true)
        val body=RsmState(a,isStart=true);a.startState=body;val bodyDone=RsmState(a,isFinal=true)
        body.addEdge(Term("normal"),bodyDone);bodyDone.addEdge(Term("normal"),bodyDone)
        val close=RsmState(s);close.addEdge(Term("cp--1"),end)
        val other=RsmState(s);other.addEdge(Term("op--1"),end)
        if(mixed){close.addEdge(Term("literal"),end);other.addEdge(Term("cp--2"),end)}
        repeat(32){val caller=RsmState(s);start.addEdge(Term("entry"),caller);caller.addEdge(a,close);if(mixed)caller.addEdge(a,other)}
        val g=CallLoopInputGraph().apply{
            vertices.forEach(::addVertex);addStartVertex(vertices[0]);addVertex(1234567)
            addEdge(vertices[0],TerminalInputLabel(Term("entry")),vertices[1])
            for(i in 1 until vertices.lastIndex)addEdge(vertices[i],TerminalInputLabel(Term("normal")),vertices[i+1])
            for(i in 2..vertices.lastIndex){
                addCallLoops(vertices[i],false,BitSet().apply{set(if(i%2==0||i==vertices.lastIndex)1 else 2)})
                if(mixed&&i%3==0)addCallLoops(vertices[i],true,BitSet().apply{set(1)})
            }
            if(mixed){addEdge(vertices[2],TerminalInputLabel(Term("literal")),1234567);addEdge(vertices[3],TerminalInputLabel(Term("op--01")),1234567)}
        }
        val wrapper=Nonterminal("CacheWrapper");val root=RsmState(wrapper,isStart=true);wrapper.startState=root;root.addEdge(s,RsmState(wrapper,isFinal=true))
        return Fixture(root,g,vertices[0],vertices.drop(2).toSet()+if(mixed)setOf(1234567)else emptySet())
    }
    private fun verify(f:Fixture,lookahead:Boolean=true,replay:Boolean=true,provenance:Boolean=true):Pair<CompactRsmResult,CompactRsmResult> {
        val roots=Gll.gll(f.rsm,f.graph).parse().filterTo(HashSet()){it.inputFrom==f.source&&it.inputTo in f.targets}
        val expected=extractNonTrivialPaths(roots);assertFalse(expected.isEmpty(),"positive cache fixture has no GLL root")
        val witness=extractGraphFromSppfResults(roots,compactCallLoops=true,source=f.graph)
        fun parse(cache:Boolean)=CompactRsmParser.parse(f.rsm,f.graph,setOf(f.source),f.targets,keepProvenance=provenance,
            replayProvenance=replay,deferredReplayPrefixes=true,terminalLookahead=lookahead,singleTerminalLookahead=true,
            indexedReturns=true,callIndexedReturns=true,callReturnBucketLimit=0,groupedCompletions=false,cacheContinuations=cache)
        val baseline=parse(false);val cached=parse(true)
        assertEquals(expected,baseline.paths);assertEquals(expected,cached.paths)
        same(baseline.graph,cached.graph);if(provenance)same(witness,cached.graph)
        assertEquals(baseline.facts,cached.facts);assertEquals(baseline.returnAttempts,cached.returnAttempts);assertEquals(baseline.rejectedSteps,cached.rejectedSteps)
        assertEquals(0L,baseline.continuationCacheHits);assertEquals(0L,baseline.continuationCachePayloadBytes)
        return baseline to cached
    }
    @Test fun `already registered callers reuse the exact continuation predicate after bucket cap`() {
        val(base,cached)=verify(fixture())
        assertTrue(cached.continuationCacheHits>1000,"repeated waiter predicates did not hit the cache")
        assertTrue(cached.directTerminalChecks*4<base.directTerminalChecks,"actual terminal predicates did not decrease")
        assertTrue(cached.continuationCacheMisses>0);assertTrue(cached.continuationCachePayloadBytes in 1L..10000L)
        println("ContinuationCache returns=${cached.returnAttempts} baselineDirect=${base.directTerminalChecks} cachedDirect=${cached.directTerminalChecks} hits=${cached.continuationCacheHits} misses=${cached.continuationCacheMisses} payload=${cached.continuationCachePayloadBytes}")
    }
    @Test fun `cache keys isolate states positions and both mask polarities on signed and zero vertices`() {
        for(signed in listOf(false,true))for(replay in listOf(false,true))for(provenance in listOf(false,true))verify(fixture(mixed=true,signed=signed),replay=replay,provenance=provenance)
    }
    @Test fun `disabled lookahead allocates no predicate cache and keeps the complete baseline`() {
        val(base,cached)=verify(fixture(mixed=true),lookahead=false)
        assertEquals(0L,cached.continuationCacheHits);assertEquals(0L,cached.continuationCacheMisses);assertEquals(0L,cached.continuationCachePayloadBytes)
        assertEquals(base.directTerminalChecks,cached.directTerminalChecks)
    }

}
