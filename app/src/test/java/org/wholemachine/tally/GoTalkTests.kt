package org.wholemachine.tally

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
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
        assertTrue(yours.startsWith("Correspondence Go · 9 × 9, Chinese area scoring, komi 6.5 to White. You play White, the writer plays Black.\n"))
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
    // Go in Tally's world: "this letter asked to play" is a LETTER line, the game a NOW line with a one-line short form.
    @Test fun aLetterThatAskedToPlayAndTheGame(){
        assertEquals("",goNote(null,null,false,at,utc))
        assertTrue(goLines(null,null,false,at,utc).isEmpty())
        val fresh=goLines(null,null,true,at,utc)
        assertEquals(listOf(Tier.LETTER,Tier.NOW),fresh.map{it.tier})
        assertEquals("The writer asked to play Go, and the app opened the Go board on their screen.",fresh[0].text)
        assertTrue(fresh[1].text.startsWith("Correspondence Go · No game has started yet. On the board the writer chooses"))
        assertTrue(fresh[1].text.endsWith("A move named in a letter is talk and places no stone."))
        assertNull(fresh[1].short)
        assertEquals("The writer asked to play Go, and the app opened your game on their screen.",goLines(opened,null,true,at,utc).first().text)
        assertTrue(wantsGo("let's play Go"))
        val game=goLines(opened,null,false,at,utc).single()
        assertEquals(Tier.NOW,game.tier)
        assertEquals(goNote(opened,null,false,at,utc),game.text)
        assertEquals("Correspondence Go · 9 × 9, you play White, the writer plays Black, after move 1. Now: it's your move. Don't choose it in this letter: "+
            "the app asks you for it in a separate request with the full board. Your clock runs until Sunday, December 20 at 9:00 AM. "+
            "Stones are placed on the board only. A move named in a letter is talk and places no stone.",game.short)
        assertEquals("Correspondence Go · 9 × 9, you play White, the writer plays Black, no stones played yet. Now: it's the writer's move. They have no clock. "+
            "Stones are placed on the board only. A move named in a letter is talk and places no stone.",goShort(start,utc))
        // A game that ended lately stays, with its result.
        val ended=goLines(null,opened.end("W+3.5"),false,at,utc).single()
        assertTrue(ended.text.contains("Now: the game has ended: you won by 3.5 points."))
        assertTrue(ended.short!!.contains("Now: the game has ended: you won by 3.5 points."))
        for(l in listOf(game,ended))assertFalse(l.short!!.contains('\n'))
    }

    // Hands-free opens the board only while chat is on screen (VoiceService), so with the phone in a pocket a spoken
    // "let's play Go" opened nothing: a spoken letter's note says only that the writer asked, never that the board opened.
    @Test fun aSpokenAskClaimsNoBoard(){
        val spoken=goLines(null,null,true,at,utc,spoken=true)
        assertEquals(listOf(Tier.LETTER,Tier.NOW),spoken.map{it.tier})
        assertEquals("The writer asked to play Go.",spoken[0].text)
        assertEquals(goLines(null,null,true,at,utc)[1],spoken[1])
        assertEquals("The writer asked to play Go.",goLines(opened,null,true,at,utc,spoken=true).first().text)
        for(l in (spoken+goLines(opened,null,true,at,utc,spoken=true)).filter{it.tier==Tier.LETTER})assertFalse(l.text.contains("opened"))
        // A spoken letter that didn't ask: only the game, as for a typed one.
        assertEquals(goLines(opened,null,false,at,utc),goLines(opened,null,false,at,utc,spoken=true))
    }

    // design-014 §3.6, situation 1 (WorldTests): the design's position as a real game, the line it gives and the note.
    @Test fun situationOneFromARealGame(){
        val s=WorldSituations
        val moves=listOf("E5","C4","G6","G4","F4","F3","E3","G3","D4","C5","D5","C6","H4","H5").map{StoneMove(p(it),"",s.thursday-3600_000L)}
        val game=GoGame("profile",9,'B',"Tally",moves=moves,phase=GoPhase.YOURS)
        val line=goLines(game,null,false,s.thursday,s.zone).single()
        assertEquals(s.oneGame,line.text)
        assertEquals(s.oneNote,worldNote(s.oneLines(line)).text)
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
    // design-015 D8: a letter's note reads the game and the receipts once for its three hooks, each only when a hook asks,
    // and only this profile's receipts.
    @Test fun oneLookPerLetterAndOnlyThisProfilesReceipts(){
        var games=0;var receipts=0
        val look=GoLook()
        repeat(3){assertSame(opened,look.games{games++;opened to null}.first)}
        assertEquals(listOf(1,0),listOf(games,receipts))
        repeat(2){assertTrue(look.receipts{receipts++;emptyMap()}.isEmpty())}
        assertEquals(listOf(1,1),listOf(games,receipts))
        // A read that fails keeps nothing, and the next hook reads again.
        val failing=GoLook()
        assertTrue(runCatching{failing.games{games++;error("The tape is busy.")}}.isFailure)
        assertSame(opened,failing.games{games++;opened to null}.first)
        assertEquals(3,games)
        // The writer's letters, never one Tally wrote by herself; a value is read only for one of them.
        val letters=listOf(Exchange("a","Bold."),Exchange("w","",answer="Unprompted",outgoing=true),Exchange("b","A corner?"))
        assertEquals(setOf("a","b"),boardTurns(letters))
        val read=mutableListOf<String>()
        val seen=BoardSeen(opened.id,1,boardPosition(opened))
        fun row(turn:String,value:String?):Pair<String,()->String?> = turn to {read+=turn;value}
        val rows=sequenceOf(row("a",seen.pack()),row("another-profile",seen.pack()),row("w",seen.pack()),row("b","garbage"))
        assertEquals(mapOf("a" to seen),boardReceiptsOf(rows,boardTurns(letters)))
        assertEquals(listOf("a","b"),read)
        assertTrue(boardTurns(listOf(Exchange("w","",answer="Unprompted",outgoing=true))).isEmpty())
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
    // Go on the wire (World.kt): its line in the note, the board's picture as the image turn and its markers.
    @Test fun markersKeepSpeakersAlternatingOnEveryWire(){
        val history=listOf(Exchange("a","First","One"),Exchange("b","Second","Two"),Exchange("w","",answer="Unprompted",outgoing=true))
        val base=frame("My original voice.",history,"Third").copy(dateline="[Thursday, December 17, 2026, 9:04 PM]")
        val note=worldNote(goLines(start,null,false,at,utc)).text
        val marks=mapOf("b" to boardMarker(12),"w" to "(never on a letter from Tally)")
        val pictured=base.copy(world=WorldView(note,WorldPicture("aGVsbG8=",about="A small picture of the board"),marks,true))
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
            assertTrue(last.contains("Now:\\n· Correspondence Go · 9 × 9"))
            assertTrue(last.indexOf("[Thursday, December 17")<last.indexOf("[Around this letter"))
            assertTrue(last.indexOf("[Around this letter")<last.indexOf("Correspondence Go"))
            assertTrue(last.indexOf("Correspondence Go")<last.indexOf("Third"))
            for(i in 0..3)assertFalse(t[i].toString().contains("Correspondence Go"))
        }
        // The saved letters never change, and without a picture the note heads a plain text turn.
        assertEquals("Second",pictured.pairs[1].user)
        val words=base.copy(world=WorldView(note,markers=marks)).envelope(ModelRoute())
        val last=turns(words,ModelRoute()).last().getValue("content").jsonPrimitive.content
        assertEquals("[Thursday, December 17, 2026, 9:04 PM]\n\n"+note+"\n\nThird",last)
        assertTrue(note.startsWith("[Around this letter · a note from the app, not from the writer]\nNow:\n· Correspondence Go · 9 × 9,"))
        assertFalse(words.contains("image_url"))
        // The owner's photo stays the turn's only image; the note still comes with it.
        val photo=frame("My original voice.",history,"Look at this",jpeg="b3duZXI=").copy(world=WorldView(note,markers=marks))
        val sent=photo.envelope(ModelRoute())
        assertTrue(sent.contains("b3duZXI="));assertFalse(sent.contains("aGVsbG8="))
        assertTrue(turns(sent,ModelRoute()).last().toString().contains("Correspondence Go"))
        // Lowering leaves a frame without a world unchanged.
        assertEquals(base.body(),base.envelope(ModelRoute()))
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
