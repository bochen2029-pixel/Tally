package org.wholemachine.tally

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException
import java.time.Instant
import java.time.ZoneId

class GoTalkTests {
    private val utc=ZoneId.of("UTC")
    private val at=Instant.parse("2026-12-17T09:00:00Z").toEpochMilli()
    private fun p(v:String)=vertexPoint(v,9)!!
    private val start=GoGame("profile",9,'B',"Tally").next(at,"route")
    private val opened=start.played(StoneMove(p("E5"),"Hello from the middle.",at),"route")

    @Test fun noteNamesEveryPhase(){
        val yours=goNote(start,null,false,at,utc)
        assertTrue(yours.startsWith("[Correspondence Go · a note from the app, not from the writer]"))
        assertTrue(yours.contains("9 × 9, Chinese area scoring, komi 6.5 to White. You play White, the writer plays Black."))
        assertTrue(yours.contains("No stones have been played yet."))
        assertTrue(yours.contains("Now: it's the writer's move."))
        val ready=goNote(opened,null,false,at,utc)
        assertTrue(ready.contains("Position after move 1"))
        assertTrue(ready.contains(" 5 . . . . X . . . . 5"))
        assertTrue(ready.contains("Last moves, newest last: 1 B E5."))
        assertTrue(ready.contains("Black (the writer), move 1 at E5: \"Hello from the middle.\""))
        assertTrue(ready.contains("Now: it's your move. Don't choose it in this letter"))
        assertTrue(ready.contains("Sunday, December 20 at 9:00 AM"))
        val asking=opened.copy(phase=GoPhase.ASKING,due=at)
        assertTrue(goNote(asking,null,false,at,utc).contains("asking you for it right now in a separate request"))
        val sealed=asking.seal(GoOrder(StoneMove(p("C3"),"A corner for me."),30),at+5)
        assertEquals(GoPhase.SEALED,sealed.phase)
        val chosen=goNote(sealed,null,false,at+5,utc)
        assertTrue(chosen.contains("you have already chosen your next move, C3, with the note \"A corner for me.\", and it goes on the board on Thursday, December 17 at 9:30 AM."))
        assertTrue(chosen.contains("You may mention it or keep it to yourself, but it can't be changed."))
        // Chosen, not played: the stone is in neither the diagram nor the moves.
        assertTrue(chosen.contains("Last moves, newest last: 1 B E5."))
        assertFalse(chosen.contains(" 3 . . X") || chosen.contains(" 3 . . O"))
        val failed=opened.copy(phase=GoPhase.FAILED,problem="The provider timed out. Your message is still here.")
        assertTrue(goNote(failed,null,false,at,utc).contains("the request for it failed (The provider timed out. Your message is still here). The writer can retry on the board."))
        val passed=start.played(StoneMove(PASS,"",at),"route").copy(phase=GoPhase.SEALED,pending=StoneMove(PASS),due=at+1).tick(at+2)
        assertEquals(GoPhase.COUNT,passed.phase)
        assertTrue(goNote(passed,null,false,at,utc).contains("both sides passed and the board is being counted"))
        assertTrue(goNote(null,opened.end("B+R"),false,at,utc).contains("Now: the game has ended: you resigned."))
        assertTrue(goNote(null,opened.end("W+3.5"),false,at,utc).contains("you won by 3.5 points"))
        assertTrue(goNote(null,opened.end("B+T"),false,at,utc).contains("you ran out of time"))
        for(n in listOf(yours,ready,chosen))assertTrue(n.endsWith("Stones are placed on the board only. A move named in a letter is talk and places no stone."))
    }
    @Test fun noteSaysTheBoardJustOpened(){
        assertEquals("",goNote(null,null,false,at,utc))
        val fresh=goNote(null,null,true,at,utc)
        assertTrue(fresh.contains("With this letter the writer asked to play Go, and the app opened the Go board on their screen."))
        assertTrue(fresh.contains("No game has started yet."))
        assertTrue(goNote(opened,null,true,at,utc).contains("the app opened your game on their screen"))
        assertTrue(wantsGo("let's play Go"))
    }
    @Test fun pictureOncePerPositionAndNeverOverThePhoto(){
        val letters=listOf(Exchange("a","What do you think?","Bold."))
        assertTrue(pictureDue(opened,null,false,true,false))
        val receipts=mapOf("a" to BoardSeen(opened.id,1,boardPosition(opened)))
        val shown=lastShown(letters,receipts)
        assertEquals(1,shown!!.move)
        assertFalse(pictureDue(opened,shown,false,true,false))
        val next=opened.copy(phase=GoPhase.SEALED,pending=StoneMove(p("C3")),due=at+1).tick(at+2)
        assertEquals(2,next.moves.size)
        assertTrue(pictureDue(next,shown,false,true,false))
        assertFalse(pictureDue(next,shown,true,true,false))
        assertFalse(pictureDue(next,shown,false,false,false))
        assertFalse(pictureDue(next,shown,false,true,true))
        assertFalse(pictureDue(next.end("B+R"),shown,false,true,false))
        assertFalse(pictureDue(null,null,false,true,false))
        // A letter that was never answered, or was set aside, didn't show the board to anyone.
        assertNull(lastShown(listOf(Exchange("a","Hm")),receipts))
        assertNull(lastShown(listOf(Exchange("a","Hm","Yes",abandoned=true)),receipts))
        val seen=BoardSeen(opened.id,1,boardPosition(opened))
        assertEquals(seen,BoardSeen.read(seen.pack()))
        assertNull(BoardSeen.read(null));assertNull(BoardSeen.read("{}"));assertNull(BoardSeen.read("garbage"))
        assertEquals("(Board shown at move 12)",boardMarker(12))
    }
    private fun turns(raw:String,r:ModelRoute):List<JsonObject>{
        val o=Json.parseToJsonElement(raw).jsonObject
        val list=when(r.protocol){
            Wire.CHAT->o.getValue("messages").jsonArray.drop(1)
            Wire.RESPONSES->o.getValue("input").jsonArray.toList()
            Wire.MESSAGES->o.getValue("messages").jsonArray.toList()
            Wire.GEMINI->o.getValue("contents").jsonArray.toList()
        }
        return list.map{it.jsonObject}
    }
    @Test fun markersKeepSpeakersAlternatingOnEveryWire(){
        val history=listOf(Exchange("a","First","One"),Exchange("b","Second","Two"),Exchange("w","",answer="Unprompted",outgoing=true))
        val base=frame("My original voice.",history,"Third").copy(dateline="[Thursday, December 17, 2026, 9:04 PM]")
        val note="[Correspondence Go · a note from the app, not from the writer]\nNow: it's the writer's move."
        val marks=mapOf("b" to boardMarker(12),"w" to "(never on a letter from Tally)")
        val pictured=base.copy(board=BoardView(note,"aGVsbG8=",BoardSeen("g",12,"g|12|0"),marks))
        val routes=ModelHost.entries.map{when(it){
            ModelHost.CUSTOM->ModelRoute(it,"one","https://site.example/v1")
            ModelHost.AZURE->ModelRoute(it,"deployment","https://site.openai.azure.com")
            else->ModelRoute(it)
        }}
        for(r in routes){
            val raw=pictured.envelope(r)
            val t=turns(raw,r)
            val roles=t.map{it.stringAt("role")}
            val reply=if(r.protocol==Wire.GEMINI)"model" else "assistant"
            assertEquals(r.host.name,listOf("user",reply,"user",reply,"user"),roles)
            assertFalse(t[0].toString().contains("Board shown"))
            assertTrue(r.host.name,t[2].toString().contains("Second\\n\\n(Board shown at move 12)"))
            assertTrue(t[3].toString().contains("Unprompted"))
            assertFalse(raw.contains("never on a letter from Tally"))
            assertEquals(1,Regex("aGVsbG8=").findAll(raw).count())
            assertTrue(t[4].toString().contains("aGVsbG8="))
            val last=t[4].toString()
            assertTrue(last.contains("Correspondence Go · a note from the app"))
            assertTrue(last.indexOf("[Thursday, December 17")<last.indexOf("[Correspondence Go"))
            assertTrue(last.indexOf("[Correspondence Go")<last.indexOf("Third"))
            for(i in 0..3)assertFalse(t[i].toString().contains("Correspondence Go"))
        }
        // The saved letters never change, and without a picture the note heads a plain text turn.
        assertEquals("Second",pictured.pairs[1].user)
        val words=base.copy(board=BoardView(note,markers=marks)).envelope(ModelRoute())
        val last=turns(words,ModelRoute()).last().getValue("content").jsonPrimitive.content
        assertEquals("[Thursday, December 17, 2026, 9:04 PM]\n\n"+note+"\n\nThird",last)
        assertFalse(words.contains("image_url"))
        // The owner's photo stays the turn's only image; the note still comes with it.
        val photo=frame("My original voice.",history,"Look at this",jpeg="b3duZXI=").copy(board=BoardView(note,markers=marks))
        val sent=photo.envelope(ModelRoute())
        assertTrue(sent.contains("b3duZXI="));assertFalse(sent.contains("aGVsbG8="))
        assertTrue(turns(sent,ModelRoute()).last().toString().contains("Correspondence Go"))
        // Lowering leaves a frame without a board unchanged.
        assertEquals(base.body(),base.envelope(ModelRoute()))
    }
    @Test fun retryOnlyWhenThePictureMayBeTheReason(){
        for(code in listOf(400,404,413,422,500,503))assertTrue(code.toString(),pictureRefused(rejection(code,"Refuseless"),"Refuseless"))
        assertTrue(pictureRefused(RequestIssue("The model returned no text. You can retry."),"Refuseless"))
        assertTrue(pictureRefused(RequestIssue("The provider interrupted the reply. Try again."),"Refuseless"))
        for(code in listOf(401,402,403,429))assertFalse(code.toString(),pictureRefused(rejection(code,"OpenAI"),"OpenAI"))
        assertFalse(pictureRefused(RequestIssue("Reply stopped."),"Refuseless"))
        assertFalse(pictureRefused(java.io.IOException("Connection reset"),"Refuseless"))
        assertFalse(pictureRefused(SocketTimeoutException("timeout"),"Refuseless"))
    }
    @Test fun moveRequestHearsTheLatestLetters(){
        val long="x".repeat(500)
        val talk=listOf(Exchange("1","The oldest letter","Old reply"),Exchange("2","Shall we play?",long),
            Exchange("3","",answer="I kept thinking about your corner.",outgoing=true),Exchange("4","Your move, take your time.","I will."))
        val f=goFrame(opened,"My voice",talk.takeLast(3))
        assertTrue(f.jsonOnly && f.pairs.isEmpty())
        assertTrue(f.fresh.contains("Your latest letters with the writer"))
        assertFalse(f.fresh.contains("The oldest letter"))
        assertTrue(f.fresh.contains("Writer: \"Shall we play?\""))
        assertTrue(f.fresh.contains("You: \""+"x".repeat(299)+"…\""))
        assertFalse(f.fresh.contains("x".repeat(300)))
        assertTrue(f.fresh.contains("You: \"I kept thinking about your corner.\""))
        assertTrue(f.fresh.contains("Writer: \"Your move, take your time.\""))
        assertFalse(goFrame(opened,"My voice").fresh.contains("Your latest letters"))
        // The note in a letter shows the same diagram the move request reads.
        assertTrue(goFrame(opened,"My voice").fresh.contains(opened.grid.diagram()))
    }
}
