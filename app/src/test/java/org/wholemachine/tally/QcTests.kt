package org.wholemachine.tally

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

// Regression tests for defects found in the 0.10.0 functional review.
class QcTests {
    @Test fun spokenTimersCoverSeventyAndEighty(){
        assertEquals(4200,secondsFor("Set a timer for seventy minutes"))
        assertEquals(80,secondsFor("Set a timer for eighty seconds."))
        assertEquals(4500,secondsFor("Set a timer for seventy-five minutes"))
        // "an" comes before eight, eleven, eighteen and eighty.
        assertEquals(5100,secondsFor("Start an eighty five minute timer"))
        assertEquals(480,secondsFor("Set an eight minute timer"))
        assertEquals(660,secondsFor("Hey, set an 11 minute timer".removePrefix("Hey, ")))
        assertEquals(1500,secondsFor("Start a twenty-five minute timer"))
        assertEquals(3600,secondsFor("Set a timer for sixty minutes"))
        assertEquals(90,secondsFor("Set a timer for ninety seconds"))
        // One clear duration, said the ordinary way.
        assertEquals(1800,secondsFor("Set a timer for half an hour"))
        assertEquals(30,secondsFor("Set a timer for half a minute"))
        assertEquals(1800,secondsFor("Start a half-hour timer"))
        assertNull(secondsFor("Set a timer for half a second"))
        assertNull(secondsFor("Set a timer for half an hour and ten minutes"))
        assertNull(secondsFor("Set a timer for seventy"))
        assertNull(secondsFor("Don't set a timer for eighty minutes"))
    }

    @Test fun aDayWithoutAYearMeansItsLatestOccurrence(){
        val zone=ZoneId.of("America/Chicago")
        fun at(y:Int,m:Int,d:Int,h:Int=0)=ZonedDateTime.of(y,m,d,h,0,0,0,zone)
        fun ms(z:ZonedDateTime)=z.toInstant().toEpochMilli()
        val january=at(2027,1,5,10)
        archiveQuery("lease offer dec 15",january).let{
            assertEquals(ms(at(2026,12,15)),it.from);assertEquals(ms(at(2026,12,16)),it.until)
        }
        // A range can cross New Year.
        archiveQuery("offer from dec 20 to jan 3",january).let{
            assertEquals(ms(at(2026,12,20)),it.from);assertEquals(ms(at(2027,1,4)),it.until)
        }
        assertEquals(ms(at(2026,11,30)),archiveQuery("what did we say on november 30",at(2027,3,2,10)).from)
        assertEquals(ms(at(2026,12,1)),archiveQuery("lease since dec 1",january).from)
        assertEquals(ms(at(2026,12,20)),archiveQuery("lease before dec 20",january).until)
        assertEquals(ms(at(2026,12,21)),archiveQuery("lease after dec 20",january).from)
        assertEquals(ms(at(2026,12,31,15)),archiveQuery("offer dec 31 at 3pm",january).from)
        // Unchanged within a year, including a range that ends tomorrow.
        archiveQuery("offer nov 30 to dec 2",at(2026,12,1,10)).let{
            assertEquals(ms(at(2026,11,30)),it.from);assertEquals(ms(at(2026,12,3)),it.until)
        }
        assertEquals(ms(at(2027,1,5)),archiveQuery("offer jan 5",january).from)
        assertEquals(ms(at(2026,12,15)),archiveQuery("offer dec 15, 2026",january).from)
        assertEquals(ms(at(2024,2,29)),archiveQuery("offer feb 29",january).from)
        archiveQuery("lease sept 5",at(2026,12,16,10)).let{
            assertEquals(ms(at(2026,9,5)),it.from);assertEquals(listOf("lease"),it.terms)
        }
        assertThrows(Exception::class.java){archiveQuery("Feb 31",january)}
    }

    @Test fun fencedDecisionsStillParse(){
        val now=1_800_000_000_000L
        assertEquals(Move.QUIET,parsePause("```json\n{\"action\":\"quiet\",\"reason\":\"closing\"}\n```",now)?.move)
        assertEquals(now+30000,parsePause("```\n{\"action\":\"wait\",\"reason\":\"more\",\"seconds\":30}\n```",now)?.due)
        assertEquals(Move.WAIT,parsePause("{\"action\":\"wait\",\"reason\":\"more\",\"seconds\":15}",now)?.move)
        // The strict contract still holds inside a fence.
        assertNull(parsePause("```json\n{\"action\":\"reply\"}\n```",now))
        assertNull(parsePause("```json\n{\"action\":\"wait\",\"reason\":\"more\",\"seconds\":45}\n```",now))
        assertNull(parsePause("```json\n{\"action\":\"quiet\",\"reason\":\"closing\",\"note\":\"x\"}\n```",now))
        val line=Moment(3,1000,"line","We moved the deadline to Friday.")
        val brief=Brief("","","","",MeetingMode.CUES,false)
        val cue=parseCue("```\n{\"kind\":\"note\",\"text\":\"The deadline moved to Friday.\",\"source\":3,\"topic\":0}\n```",brief,listOf(line),null)
        assertEquals("note",cue?.kind)
    }

    @Test fun aScoredGameReopensWithoutAnInventedNote(){
        var g=GoGame("book",9,'B').next(1,"")
        g=g.played(StoneMove(vertexPoint("E5",9)!!,"note with ] and \\ and\nnewline",10),"")
        g=g.copy(phase=GoPhase.SEALED,pending=StoneMove(vertexPoint("C7",9)!!,"reply",20),due=20).tick(30)
        g=g.played(StoneMove(PASS,"",40),"")
        g=g.copy(phase=GoPhase.SEALED,pending=StoneMove(PASS,"",50),due=50).tick(60)
        assertEquals(GoPhase.COUNT,g.phase)
        val saved=GoSgf.export(g.copy(dead=setOf(vertexPoint("C7",9)!!)).end("B+74.5"))
        val back=GoSgf.read(saved,"book")
        assertEquals(listOf("E5","C7","Pass","Pass"),back.moves.map{vertex(it.point,9)})
        assertEquals(listOf("note with ] and \\ and\nnewline","reply","",""),back.moves.map{it.note})
        assertEquals("B+74.5",back.result)
        // Someone else's file can still carry a comment on a node of its own.
        val other=GoSgf.read("(;GM[1]FF[4]SZ[9];B[ee];C[nice opening];W[cc])","book")
        assertEquals("nice opening",other.moves[0].note)
    }

    // A photo sent without words is stored as an empty letter. Later requests
    // leave the picture out, and an empty turn is refused by some providers.
    @Test fun aWordlessPhotoNeverLeavesAnEmptyTurnBehind(){
        val history=listOf(Exchange("p","",answer="A brass lamp.",photo="abc"),Exchange("q","And the shade?","Green glass."))
        val f=frame("prompt",history,"What else?")
        val routes=ModelHost.entries.map{when(it){
            ModelHost.CUSTOM->ModelRoute(it,"one","https://site.example/v1")
            ModelHost.AZURE->ModelRoute(it,"deployment","https://site.openai.azure.com")
            else->ModelRoute(it)
        }}
        for(r in routes){
            val sent=Json.parseToJsonElement(f.envelope(r)).jsonObject
            val turns=requireNotNull(sent["messages"]?:sent["input"]?:sent["contents"]).jsonArray
            assertTrue(r.host.name,turns.size>=5)
            for(t in turns){
                when(val body=t.jsonObject["content"]?:t.jsonObject["parts"]){
                    is JsonPrimitive->assertTrue(r.host.name,body.content.isNotBlank())
                    is JsonArray->assertTrue(r.host.name,body.isNotEmpty())
                    else->fail(r.host.name)
                }
            }
        }
        assertEquals(listOf("(Photo)","And the shade?"),f.pairs.map{it.user})
        // Words the writer did send are never replaced, and nothing else changes.
        val captioned=listOf(Exchange("p","the lamp",answer="Nice.",photo="abc"),Exchange("o","",answer="A letter.",outgoing=true))
        assertEquals(listOf("the lamp",""),frame("prompt",captioned,"next").pairs.map{it.user})
    }

    // Turning long memory on must not cost a long letter its follow-up.
    @Test fun writeFirstStillReturnsToALongLetter(){
        val plan=Plan("p","b","the winter question",1_000,"wake",origin="model")
        fun book(last:Exchange,marks:Map<String,Marking> = emptyMap(),on:Boolean=true)=LetterBook("b","prompt",
            listOf(Exchange("a","an early note","an early reply"),last),0,listOf("prompt"),memory=MemoryProfile(enabled=on,marks=marks))
        val short=Exchange("s","How should the garden handle winter?","Shorter days, and leave the snow open.")
        val long=Exchange("l","Tell me everything about winter.","x ".repeat(2000))
        assertEquals("s",linkReturn(plan,book(short),true)?.source)
        // Too long to come back verbatim: still returned to, without the link.
        assertEquals("",linkReturn(plan,book(long),true)?.source)
        assertNotNull(linkReturn(plan,book(Exchange("ph","",answer="A lamp.",photo="abc")),true))
        // Set aside by the writer, or private: no return.
        assertNull(linkReturn(plan,book(long,mapOf("l" to Marking.CLOSED)),true))
        assertNull(linkReturn(plan,book(short,mapOf("s" to Marking.CLOSED)),true))
        assertNull(linkReturn(plan,book(Exchange("k","my password is hunter2, don't save this","ok")),true))
        // Long memory off, or an ordinary reminder: untouched.
        assertSame(plan,linkReturn(plan,book(long,on=false),true))
        assertSame(plan,linkReturn(plan,book(long),false))
        val reminder=plan.copy(mode="alert")
        assertSame(reminder,linkReturn(reminder,book(long),true))
        assertNull(linkReturn(null,book(short),true))
    }

    // A second, deliberately plain board. It shares no code with GoGrid.
    private class PlainBoard(val n:Int){
        val cells=CharArray(n*n){'.'}
        var black=true
        var takenByBlack=0
        var takenByWhite=0
        val seen=hashSetOf(String(cells))
        fun around(p:Int)=buildList{
            val x=p%n;val y=p/n
            if(y>0)add(p-n);if(y<n-1)add(p+n);if(x>0)add(p-1);if(x<n-1)add(p+1)
        }
        fun group(at:Int,on:CharArray):Pair<Set<Int>,Boolean>{
            val colour=on[at]
            val found=hashSetOf(at)
            val stack=ArrayDeque(listOf(at))
            var breathes=false
            while(stack.isNotEmpty())for(q in around(stack.removeLast())){
                if(on[q]=='.')breathes=true
                else if(on[q]==colour && found.add(q))stack.addLast(q)
            }
            return found to breathes
        }
        // The position after a stone at p, or null when the move is not allowed.
        fun after(p:Int):CharArray?{
            if(cells[p]!='.')return null
            val next=cells.copyOf()
            val me=if(black)'B' else 'W'
            next[p]=me
            for(q in around(p))if(next[q]!='.' && next[q]!=me){
                val (stones,alive)=group(q,next)
                if(!alive)for(s in stones)next[s]='.'
            }
            if(!group(p,next).second)return null
            return next.takeIf{String(it) !in seen}
        }
        fun play(p:Int){
            if(p>=0){
                val next=after(p)!!
                val gone=cells.indices.count{cells[it]!='.' && next[it]=='.'}
                if(black)takenByBlack+=gone else takenByWhite+=gone
                next.copyInto(cells)
                seen+=String(cells)
            }
            black=!black
        }
        fun area():Pair<Int,Int>{
            var b=cells.count{it=='B'};var w=cells.count{it=='W'}
            val done=BooleanArray(n*n)
            for(start in cells.indices)if(cells[start]=='.' && !done[start]){
                val region=mutableListOf(start)
                val edge=hashSetOf<Char>()
                done[start]=true
                var i=0
                while(i<region.size){
                    for(q in around(region[i++])){
                        if(cells[q]=='.'){if(!done[q]){done[q]=true;region+=q}}
                        else edge+=cells[q]
                    }
                }
                if(edge.size==1){if(edge.first()=='B')b+=region.size else w+=region.size}
            }
            return b to w
        }
    }

    @Test fun goRefereeMatchesAnIndependentBoard(){
        for(seed in 1..40){
            val n=if(seed%8==0)13 else 9
            val rng=kotlin.random.Random(seed)
            val grid=GoGrid(n)
            val plain=PlainBoard(n)
            repeat(if(n==9)420 else 600){step->
                if(rng.nextInt(40)==0){grid.play(PASS);plain.play(-1);return@repeat}
                val p=rng.nextInt(n*n)
                val allowed=plain.after(p)!=null
                assertEquals("seed $seed step $step point "+vertex(p,n),allowed,grid.issue(p)==null)
                if(allowed){
                    grid.play(p);plain.play(p)
                    assertEquals("seed $seed step $step",String(plain.cells),grid.cells)
                }
            }
            assertEquals(plain.takenByBlack,grid.byBlack)
            assertEquals(plain.takenByWhite,grid.byWhite)
            val score=grid.area()
            assertEquals("seed $seed area",plain.area(),score.black to score.white)
        }
    }

    // Whatever mix of answered, unanswered, set-aside and unprompted letters is on
    // the tape, a request must be system, then user and assistant in strict turn,
    // ending on the new message. Some providers reject anything else.
    @Test fun requestsAlwaysAlternate(){
        for(seed in 1..300){
            val rng=kotlin.random.Random(seed)
            val letters=mutableListOf<Exchange>()
            repeat(rng.nextInt(0,28)){i->
                val id="t$i"
                letters+=when(rng.nextInt(10)){
                    0->Exchange(id,"",answer="unprompted $i",outgoing=true)
                    1->Exchange(id,"set aside $i",abandoned=true)
                    2->Exchange(id,"quiet $i",pause=Pause(Move.QUIET,Basis.CLOSING,1))
                    3->Exchange(id,"no reply $i",pause=Pause(Move.QUIET,Basis.REQUEST,1))
                    4->Exchange(id,"waited $i",pause=Pause(Move.WAIT,Basis.MORE,1,30001,state=PauseState.CONTINUED))
                    else->Exchange(id,"ask $i about lantern garden winter",answer="reply $i about lantern garden winter")
                }
            }
            if(rng.nextBoolean())letters+=Exchange("pending","hello")
            for(recall in listOf(false,true)){
                val book=LetterBook("b","prompt",letters,0,listOf("prompt"),
                    memory=MemoryProfile(enabled=recall,recent=if(recall)4 else 0))
                val sent=conversation(book,"hello lantern garden winter",recall).messages()
                    .map{it.jsonObject.getValue("role").jsonPrimitive.content to it.jsonObject.getValue("content").jsonPrimitive.content}
                assertEquals("seed $seed","system",sent.first().first)
                val turns=sent.drop(1)
                assertTrue("seed $seed",turns.isNotEmpty() && turns.size%2==1)
                turns.forEachIndexed{i,(role,words)->
                    assertEquals("seed $seed turn $i",if(i%2==0)"user" else "assistant",role)
                    assertTrue("seed $seed turn $i is empty",words.isNotBlank())
                }
                assertTrue("seed $seed",turns.last().second.endsWith("hello lantern garden winter"))
                assertTrue("seed $seed",turns.none{"set aside" in it.second || "no reply" in it.second})
            }
        }
    }
}
