package correctness

import org.cfl_idr_with_gll.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.ucfs.grammar.combinator.Grammar
import org.ucfs.grammar.combinator.regexp.*
import org.ucfs.input.CallLoopInputGraph
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet
import kotlin.random.Random

class TestCompletedReturnGroups {
    private fun equalGraph(a:InputGraph<Int,TerminalInputLabel>,b:InputGraph<Int,TerminalInputLabel>) {
        fun edges(g:InputGraph<Int,TerminalInputLabel>)=g.edges.flatMap{(v,es)->es.map{Triple(v,it.label.toString(),it.targetVertex)}}.toSet()
        assertEquals(edges(a),edges(b))
        for(v in a.vertices+b.vertices)for(open in listOf(false,true))
            assertEquals((a as? CallLoopInputGraph)?.callSites(v,open)?:BitSet(),(b as? CallLoopInputGraph)?.callSites(v,open)?:BitSet())
    }
    private fun properties(values:Map<String,String?>,block:()->Unit) {
        val old=values.keys.associateWith(System::getProperty)
        try{values.forEach{(k,v)->if(v==null)System.clearProperty(k)else System.setProperty(k,v)};block()}
        finally{old.forEach{(k,v)->if(v==null)System.clearProperty(k)else System.setProperty(k,v)}}
    }
    private fun verify(rsm:RsmState,g:InputGraph<Int,TerminalInputLabel>,sources:Set<Int>,targets:Set<Int>,all:Boolean,
        limit:Int=1000,indexed:Boolean=false,cache:Int=0,lookahead:Boolean=true,replay:Boolean=true,deferred:Boolean=false,provenance:Boolean=true,callCap:Int=0):Pair<CompactRsmResult,CompactRsmResult> {
        assertEquals(1,rsm.outgoingEdges.size,"GLL oracle requires a fictive wrapper")
        assertTrue(rsm.outgoingEdges.single().symbol is Nonterminal,"wrapper must enter the actual start nonterminal")
        assertTrue(rsm.outgoingEdges.single().destinationState.isFinal,"wrapper destination must be final")
        sources.forEach(g::addStartVertex)
        val roots=Gll.gll(rsm,g).parse().filterTo(HashSet()){it.inputFrom in sources&&it.inputFrom!=it.inputTo&&(all||it.inputTo in targets)}
        val expected=extractNonTrivialPaths(roots).filterTo(HashSet()){it.target in targets}
        assertFalse(expected.isEmpty(),"these fixtures must exercise nonempty selected GLL roots")
        val witness=extractGraphFromSppfResults(roots,compactCallLoops=g is CallLoopInputGraph,source=g)
        val a=CompactRsmParser.parse(rsm,g,sources,targets,all,keepProvenance=provenance,replayProvenance=replay,
            terminalLookahead=lookahead,indexedReturns=indexed,callIndexedReturns=true,callReturnBucketLimit=callCap,
            returnCacheLimit=cache,deferredReplayPrefixes=deferred,groupedCompletions=false)
        val b=CompactRsmParser.parse(rsm,g,sources,targets,all,keepProvenance=provenance,replayProvenance=replay,
            terminalLookahead=lookahead,indexedReturns=indexed,callIndexedReturns=true,callReturnBucketLimit=callCap,
            returnCacheLimit=cache,deferredReplayPrefixes=deferred,groupedCompletions=true,completedGroupLimit=limit)
        assertEquals(expected,a.paths);assertEquals(expected,b.paths);equalGraph(a.graph,b.graph)
        if(provenance)equalGraph(witness,b.graph)
        if(lookahead)assertEquals(a.facts,b.facts)
        assertTrue(b.completionGroups<=limit)
        return a to b
    }
    private fun wrapped(start:RsmState):RsmState {
        val wrapper=Nonterminal("CompletedGroupsWrapper_${start.nonterminal.name}")
        val root=RsmState(wrapper,isStart=true);wrapper.startState=root
        root.addEdge(start.nonterminal,RsmState(wrapper,isFinal=true))
        return root
    }
    private fun lateFixture(interleaved:Boolean=false):Pair<RsmState,CallLoopInputGraph> {
        val s=Nonterminal("LateGroupsS");val a=Nonterminal("LateGroupsA")
        val root=RsmState(s,isStart=true);s.startState=root;val end=RsmState(s,isFinal=true)
        val aStart=RsmState(a,isStart=true);a.startState=aStart;val aDone=RsmState(a,isFinal=true)
        aStart.addEdge(Term("normal"),aDone);aDone.addEdge(Term("normal"),aDone)
        val early=RsmState(s);val close=RsmState(s);val dead=RsmState(s)
        root.addEdge(Term("op--1"),early);early.addEdge(a,close);close.addEdge(Term("cp--1"),dead)
        dead.addEdge(Term(if(interleaved)"junk" else"dead"),end)
        var at=root
        repeat(128){val next=RsmState(s);at.addEdge(Term("normal"),next);at=next}
        repeat(32){val call=RsmState(s);val tail=RsmState(s);at.addEdge(Term("op--1"),call);call.addEdge(a,tail);tail.addEdge(Term("cp--1"),end)}
        val g=CallLoopInputGraph().apply {
            (0..34).forEach(::addVertex);addVertex(500);(1000..1127).forEach(::addVertex)
            addEdge(0,TerminalInputLabel(Term("op--1")),1);addEdge(0,TerminalInputLabel(Term("normal")),1000)
            for(v in 1000 until 1127)addEdge(v,TerminalInputLabel(Term("normal")),v+1)
            addEdge(1127,TerminalInputLabel(Term("op--1")),1)
            for(v in 1 until 34)addEdge(v,TerminalInputLabel(Term("normal")),v+1)
            if(interleaved)for(v in 3 until 34 step 2)addEdge(v,TerminalInputLabel(Term("junk")),500)
            addCallLoops(34,false,BitSet().apply{set(1)})
        }
        return wrapped(root) to g
    }
    @Test fun `late fallback skips entire unavailable completed groups without a return cache`() {
        val(rsm,g)=lateFixture();val(a,b)=verify(rsm,g,setOf(0),setOf(34),false)
        assertTrue(b.completionGroups>0);assertTrue(b.completionGroupChecks>0)
        assertTrue(b.completionFactsSkipped>0);assertTrue(b.returnAttempts<a.returnAttempts,"baseline=${a.returnAttempts} grouped=${b.returnAttempts}")
        assertEquals(0,b.returnCacheRecords)
        val(cacheBase,cacheGrouped)=verify(rsm,g,setOf(0),setOf(34),false,indexed=true,cache=0,callCap=1000)
        assertEquals(0,cacheGrouped.returnCacheRecords)
        assertTrue(cacheGrouped.returnIndexScans<cacheBase.returnIndexScans,"overflow must scan fewer completed facts")
        println("CompletedGroups baselineReturns=${a.returnAttempts} groupedReturns=${b.returnAttempts} groups=${b.completionGroups} checks=${b.completionGroupChecks} skipped=${b.completionFactsSkipped}")
    }
    @Test fun `middle group insertions and partial-index disabling preserve every final fact`() {
        val(rsm,g)=lateFixture(true)
        for(limit in listOf(1,2,1000))for(replay in listOf(false,true))for(deferred in listOf(false,true)) {
            val(_,b)=verify(rsm,g,setOf(0),setOf(34),true,limit=limit,replay=replay,deferred=deferred)
            if(limit==1)assertTrue(b.completionGroupFallbacks>0,"must disable an already partially grouped callee")
        }
    }
    @Test fun `cyclic physical and symbolic paths retain all GLL witnesses across lookahead modes`() {
        val grammar=object:Grammar(){val S by Nt().asStart();init{S/=Epsilon or(Term("normal")*S)or(Term("op--1")*S*Term("cp--1")*S)or(Term("ob--f")*S*Term("cb--f")*S)}}
        for(symbolic in listOf(false,true))for(seed in 0..5) {
            val vs=listOf(-5,0,2,9,100,900);val random=Random(seed)
            val g:InputGraph<Int,TerminalInputLabel> = if(symbolic)CallLoopInputGraph()else InputGraph()
            vs.forEach(g::addVertex);val labels=listOf("normal","op--1","cp--1","ob--f","cb--f")
            repeat(20){g.addEdge(vs[random.nextInt(vs.size)],TerminalInputLabel(Term(labels[random.nextInt(labels.size)])),vs[random.nextInt(vs.size)])}
            g.addEdge(-5,TerminalInputLabel(Term("normal")),900)
            if(g is CallLoopInputGraph)for(v in vs)for(open in listOf(false,true))if(random.nextBoolean())g.addCallLoops(v,open,BitSet().apply{set(1)})
            for(all in listOf(false,true))for(lookahead in listOf(false,true))for(limit in listOf(1,1000))
                verify(grammar.rsm,g,setOf(-5),setOf(900),all,limit=limit,lookahead=lookahead,indexed=true,deferred=true)
        }
    }
    @Test fun `distinct final states at the same position survive grouped proof recovery`() {
        val s=Nonterminal("MultiGroupsS");val a=Nonterminal("MultiGroupsA")
        val root=RsmState(s,isStart=true);s.startState=root;val end=RsmState(s,isFinal=true)
        val call=RsmState(s);val tail=RsmState(s);root.addEdge(Term("op--1"),call);call.addEdge(a,tail);tail.addEdge(Term("cp--1"),end)
        val start=RsmState(a,isStart=true);a.startState=start
        start.addEdge(Term("a"),RsmState(a,isFinal=true));start.addEdge(Term("b"),RsmState(a,isFinal=true))
        val g=CallLoopInputGraph().apply{(0..2).forEach(::addVertex);addEdge(0,TerminalInputLabel(Term("op--1")),1);addEdge(1,TerminalInputLabel(Term("a")),2);addEdge(1,TerminalInputLabel(Term("b")),2);addCallLoops(2,false,BitSet().apply{set(1)})}
        val wrappedRoot=wrapped(root)
        for(replay in listOf(false,true))for(provenance in listOf(false,true))for(limit in listOf(1,100))
            verify(wrappedRoot,g,setOf(0),setOf(2),false,replay=replay,provenance=provenance,limit=limit,deferred=true)
    }
    @Test fun `ordinary raw aliases and both masks have distinct continuation signatures`() {
        val grammar=object:Grammar(){val S by Nt().asStart();val A by Nt();init{S/=(Term("cp--1")*A*Term("op--01")*Term("a"))or(Term("cp--1")*A*Term("op--+1")*Term("b"));A/=Term("normal")}}
        val g=CallLoopInputGraph().apply {
            (0..8).forEach(::addVertex);addEdge(0,TerminalInputLabel(Term("cp--1")),1)
            addEdge(1,TerminalInputLabel(Term("normal")),2);addEdge(1,TerminalInputLabel(Term("normal")),3)
            addCallLoops(2,true,BitSet().apply{set(1)});addCallLoops(3,false,BitSet().apply{set(1)})
            addEdge(2,TerminalInputLabel(Term("op--01")),2);addEdge(2,TerminalInputLabel(Term("op--01")),5)
            addEdge(2,TerminalInputLabel(Term("a")),6);addEdge(2,TerminalInputLabel(Term("b")),7);addEdge(3,TerminalInputLabel(Term("a")),8);addEdge(5,TerminalInputLabel(Term("a")),8)
        }
        for(lookahead in listOf(false,true))for(limit in listOf(1,100))verify(grammar.rsm,g,setOf(0),setOf(6,7,8),true,lookahead=lookahead,limit=limit,indexed=true)
    }
    @Test fun `zero group limit is the complete baseline without index payload`() {
        val(rsm,g)=lateFixture();val(a,b)=verify(rsm,g,setOf(0),setOf(34),false,limit=0)
        assertEquals(a.returnAttempts,b.returnAttempts);assertEquals(0,b.completionGroups);assertEquals(0L,b.completionGroupPayloadBytes)
    }
    @Test fun `invalid configured group limit is rejected only with active grouping`() {
        val grammar=object:Grammar(){val S by Nt().asStart();init{S/=Term("normal")}}
        val g=InputGraph<Int,TerminalInputLabel>().apply{addVertex(0);addVertex(1);addEdge(0,TerminalInputLabel(Term("normal")),1)}
        assertThrows(IllegalArgumentException::class.java){CompactRsmParser.parse(grammar.rsm,g,setOf(0),setOf(1),groupedCompletions=true,completedGroupLimit=-1)}
        properties(mapOf("cflidr.compact.grouped-completions" to "false","cflidr.compact.completed-group-limit" to "bad")) {
            assertEquals(1,CompactRsmParser.parse(grammar.rsm,g,setOf(0),setOf(1)).paths.size)
            properties(mapOf("cflidr.compact.grouped-completions" to "true")){assertThrows(IllegalArgumentException::class.java){CompactRsmParser.parse(grammar.rsm,g,setOf(0),setOf(1))}}
        }
    }
    @Test fun `interleaved root completion groups retain every selected endpoint`() {
        val grammar=object:Grammar(){val S by Nt().asStart();init{S/=Epsilon or(Term("normal")*S)or(Term("dead")*Term("junk"))}}
        val g=InputGraph<Int,TerminalInputLabel>().apply {
            (0..8).forEach(::addVertex);addVertex(100)
            for(v in 0 until 8)addEdge(v,TerminalInputLabel(Term("normal")),v+1)
            for(v in 1 until 8 step 2)addEdge(v,TerminalInputLabel(Term("junk")),100)
        }
        for(replay in listOf(false,true))for(deferred in listOf(false,true))for(all in listOf(false,true)) {
            val(_,result)=verify(grammar.rsm,g,setOf(0),(1..8).toSet(),all,replay=replay,deferred=deferred)
            assertEquals(8,result.paths.size)
        }
    }
}
