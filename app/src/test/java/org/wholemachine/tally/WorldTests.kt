package org.wholemachine.tally

import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.time.*

// design-014 §3.6, the three situations in the design's words, with its dates moved back a day (December 18, 2026 is a
// Friday), zone America/Chicago. Each source's lines are literal here and given in registry order, as worldly() gathers
// them; GoTalkTests builds situation 1's game line from a real game.
internal object WorldSituations {
    val zone:ZoneId=ZoneId.of("America/Chicago")
    fun at(m:Int,d:Int,h:Int,min:Int=0)=ZonedDateTime.of(2026,m,d,h,min,0,0,zone).toInstant().toEpochMilli()
    const val HEAD="[Around this letter · a note from the app, not from the writer]"
    const val CLOSE="Mention any of this only where it belongs in your letter. Never quote this note."

    // 1 · Typed, Thursday 9:12 PM: a game open, a bet settled and an errand made from a draft since her last letter.
    val thursday=at(12,17,21,12)
    val oneGame=listOf(
        "Correspondence Go · 9 × 9, Chinese area scoring, komi 6.5 to White. You play White, the writer plays Black.",
        "Position after move 14 (X is Black, O is White, columns skip I):",
        "   A B C D E F G H J",
        " 9 . . . . . . . . . 9",
        " 8 . . . . . . . . . 8",
        " 7 . . . . . . . . . 7",
        " 6 . . O . . . X . . 6",
        " 5 . . O X X . . O . 5",
        " 4 . . O X . X O X . 4",
        " 3 . . . . X O O . . 3",
        " 2 . . . . . . . . . 2",
        " 1 . . . . . . . . . 1",
        "   A B C D E F G H J",
        "Captured so far: Black has taken 0, White has taken 0.",
        "Last moves, newest last: 3 B G6, 4 W G4, 5 B F4, 6 W F3, 7 B E3, 8 W G3, 9 B D4, 10 W C5, 11 B D5, 12 W C6, 13 B H4, 14 W H5.",
        "Now: it's the writer's move. They have no clock.",
        "Stones are placed on the board only. A move named in a letter is talk and places no stone.").joinToString("\n")
    // The tally, chapters, errands, then the game.
    fun oneLines(game:WorldLine=WorldLine(Tier.NOW,oneGame))=listOf(
        WorldLine(Tier.NEWS,"The writer settled your bet \"The first real snow comes before the 15th\": it held, a point to you. The tally: you 4, the writer 3.",at=at(12,17,18,40)),
        WorldLine(Tier.NOW,"The writer's bet \"The package from Duluth arrives by Saturday\" is due Saturday at 6 PM."),
        WorldLine(Tier.AMBIENT,"This part of your correspondence is the chapter \"The winter of the lake house\", since December 2."),
        WorldLine(Tier.NEWS,"The writer made an errand of a question for you: \"ferry times between Bayfield and Madeline Island over the holidays\". You'll look into it with a web search; the app asks you for that letter tomorrow at 8 AM, so don't answer it here.",at=at(12,17,20,5)),
        game)
    val oneNote=listOf(HEAD,
        "Since your last letter:",
        "· The writer settled your bet \"The first real snow comes before the 15th\": it held, a point to you. The tally: you 4, the writer 3.",
        "· The writer made an errand of a question for you: \"ferry times between Bayfield and Madeline Island over the holidays\". You'll look into it with a web search; the app asks you for that letter tomorrow at 8 AM, so don't answer it here.",
        "Now:",
        "· The writer's bet \"The package from Duluth arrives by Saturday\" is due Saturday at 6 PM.",
        "· "+oneGame,
        "· This part of your correspondence is the chapter \"The winter of the lake house\", since December 2.",
        CLOSE).joinToString("\n")
    const val ONE_DATE="[Thursday, December 17, 2026, 9:12 PM · your last reply was 4 hours ago]"
    const val ONE_LETTER="So the snow held. Fine, a point to you. The package is still coming by Saturday."

    // 2 · Post it later, Saturday 7:30 AM: written at 11:42 PM; a bet due tonight, a second opinion pending, an errand
    // due at 9, quiet hours. Post it later, the tally, specialists, errands, quiet hours.
    val saturday=at(12,19,7,30)
    val twoLines=listOf(
        WorldLine(Tier.LETTER,"The writer wrote it last night at 11:42 PM and set it to post at 7:30 AM."),
        WorldLine(Tier.NOW,"The writer's bet \"The new kettle arrives before the weekend\" is due today at 6 PM."),
        WorldLine(Tier.NOW,"The writer is asking a second model (Mistral · mistral-large-latest) a question. Its answer reaches you only if they share it."),
        WorldLine(Tier.NOW,"You're looking into \"the aquarium's Sunday hours in winter\" for the writer, with a web search. The app asks you for that letter today at 9 AM, so don't answer it here."),
        WorldLine(Tier.AMBIENT,"Quiet hours on the writer's phone until 8 AM: anything you'd start by yourself waits until then. This reply goes now."))
    val twoNote=listOf(HEAD,
        "This letter: The writer wrote it last night at 11:42 PM and set it to post at 7:30 AM.",
        "Now:",
        "· The writer's bet \"The new kettle arrives before the weekend\" is due today at 6 PM.",
        "· The writer is asking a second model (Mistral · mistral-large-latest) a question. Its answer reaches you only if they share it.",
        "· You're looking into \"the aquarium's Sunday hours in winter\" for the writer, with a web search. The app asks you for that letter today at 9 AM, so don't answer it here.",
        "· Quiet hours on the writer's phone until 8 AM: anything you'd start by yourself waits until then. This reply goes now.",
        CLOSE).joinToString("\n")
    const val TWO_DATE="[Saturday, December 19, 2026, 7:30 AM · your last reply was yesterday]"
    const val TWO_LETTER="Couldn't sleep. Is the aquarium even open on Sundays this time of year?"

    // 3 · By post, Sunday 7:05 PM: she chose to take her time over a letter that came at 1:20 PM. Post it later, the
    // tally (its news is newer than the errand's, so it comes second), year in letters, errands, by post, the agenda.
    val sunday=at(12,20,19,5)
    val threeLines=listOf(
        WorldLine(Tier.NOW,"Another letter from the writer is set to post tomorrow at 8 AM. You'll read it then."),
        WorldLine(Tier.NEWS,"The writer kept your bet \"The lake freezes over before New Year's\" as a wager, due Wednesday, December 30.",at=at(12,19,20,15)),
        WorldLine(Tier.NOW,"The writer's bet \"The new kettle arrives before the weekend\" was due yesterday at 6 PM and isn't settled yet."),
        WorldLine(Tier.AMBIENT,"On this day in 2025 the writer wrote: \"The first snow is on the dock, and the kettle won't stop singing…\""),
        WorldLine(Tier.NEWS,"Your errand letter about \"the aquarium's Sunday hours in winter\" reached the writer yesterday at 9:04 AM, with 2 sources. It's among your letters above.",at=at(12,19,9,4)),
        WorldLine(Tier.LETTER,"You chose to take your time over it. It came today at 1:20 PM, and this is your reply by post."),
        WorldLine(Tier.NOW,"You plan to write first on Tuesday at 9 AM about \"how the interview went\" (the writer asked you to)."))
    val threeNote=listOf(HEAD,
        "This letter: You chose to take your time over it. It came today at 1:20 PM, and this is your reply by post.",
        "Since your last letter:",
        "· Your errand letter about \"the aquarium's Sunday hours in winter\" reached the writer yesterday at 9:04 AM, with 2 sources. It's among your letters above.",
        "· The writer kept your bet \"The lake freezes over before New Year's\" as a wager, due Wednesday, December 30.",
        "Now:",
        "· Another letter from the writer is set to post tomorrow at 8 AM. You'll read it then.",
        "· The writer's bet \"The new kettle arrives before the weekend\" was due yesterday at 6 PM and isn't settled yet.",
        "· You plan to write first on Tuesday at 9 AM about \"how the interview went\" (the writer asked you to).",
        "· On this day in 2025 the writer wrote: \"The first snow is on the dock, and the kettle won't stop singing…\"",
        CLOSE).joinToString("\n")
    const val THREE_DATE="[Sunday, December 20, 2026, 7:05 PM · your last reply was yesterday]"
    const val THREE_LETTER="<the writer's letter of 1:20 PM>"
}

// Tally's world (World.kt). Core only: notes here are built from literal WorldLines, never from a feature's code
// (that goes in the feature's own test file, ModuleFenceTests).
class WorldTests {
    private val zone=ZoneId.of("America/Chicago")
    private fun at(y:Int,m:Int,d:Int,h:Int,min:Int=0)=ZonedDateTime.of(y,m,d,h,min,0,0,zone).toInstant().toEpochMilli()

    // The phrases of design-014 §3.6, from the moment each situation's letter is written. The design's weekdays are a
    // day off the calendar (December 18, 2026 is a Friday), so these dates move back a day to keep its words.
    @Test fun whenReadsAsTheSituationsSayIt(){
        val thursday=at(2026,12,17,21,12)
        assertEquals("Saturday at 6 PM",worldWhen(at(2026,12,19,18),thursday,zone))
        assertEquals("today at 9:12 PM",worldWhen(thursday,thursday,zone))
        val saturday=at(2026,12,19,7,30)
        assertEquals("last night at 11:42 PM",worldWhen(at(2026,12,18,23,42),saturday,zone))
        assertEquals("today at 6 PM",worldWhen(at(2026,12,19,18),saturday,zone))
        assertEquals("today at 9 AM",worldWhen(at(2026,12,19,9),saturday,zone))
        val sunday=at(2026,12,20,19,5)
        assertEquals("today at 1:20 PM",worldWhen(at(2026,12,20,13,20),sunday,zone))
        assertEquals("yesterday at 9:04 AM",worldWhen(at(2026,12,19,9,4),sunday,zone))
        assertEquals("yesterday at 6 PM",worldWhen(at(2026,12,19,18),sunday,zone))
        assertEquals("tomorrow at 8 AM",worldWhen(at(2026,12,21,8),sunday,zone))
        assertEquals("Tuesday at 9 AM",worldWhen(at(2026,12,22,9),sunday,zone))
        // Beyond six days: the date, never a time. Another year says which.
        assertEquals("Wednesday, December 30",worldWhen(at(2026,12,30,18),sunday,zone))
        assertEquals("Tuesday, January 5, 2027",worldWhen(at(2027,1,5,9),sunday,zone))
        assertEquals("Tuesday",worldWhen(at(2026,12,22,9),sunday,zone,time=false))
        // Late last night is only "last night" in the morning after.
        assertEquals("yesterday at 11:42 PM",worldWhen(at(2026,12,18,23,42),at(2026,12,19,15),zone))
    }

    @Test fun newsIsToldOnceAndNeverStale(){
        val told=at(2026,12,18,17)
        val now=at(2026,12,18,21,12)
        assertTrue(worldNews(at(2026,12,18,18),told,now))
        assertTrue(worldNews(now,told,now))
        assertFalse(worldNews(told,told,now))
        assertFalse(worldNews(at(2026,12,18,16),told,now))
        assertFalse(worldNews(now+1,told,now))
        // A profile that never had a note told: a week back at most.
        assertTrue(worldNews(at(2026,12,12,9),0L,now))
        assertFalse(worldNews(at(2026,12,11,9),0L,now))
    }

    @Test fun ownerWordsAreQuotedOnOneLine(){
        assertEquals("\"The first real snow comes before the 15th\"",worldQuote("  The first real snow comes before the 15th "))
        assertEquals("\"ferry times between Bayfield and Madeline Island\"",worldQuote("ferry times between\n  Bayfield and Madeline Island"))
        assertEquals("\"She said \\\"no\\\"\"",worldQuote("She said \"no\""))
        assertEquals("\"aaaaaaaaa…\"",worldQuote("a".repeat(30),10))
    }

    // A letter that isn't on the tape yet (hands-free, View context's next letter) joins the profile's letters last, as a
    // letter of the current prompt, so the sources see it as it will be written; one already there isn't added again.
    @Test fun aLetterNotYetOnTheTapeComesLast(){
        val book=LetterBook("b","Second prompt.",listOf(Exchange("a","First","One",generation=2)),1L,listOf("First prompt.","Second prompt."))
        val next=book.around(Exchange("t","Hello"))
        assertEquals(listOf("a","t"),next.letters.map{it.id})
        assertEquals(2,next.letters.last().generation)
        assertEquals("t",next.pending?.id)
        assertSame(book,book.around(book.letters.single()))
        assertSame(book,book.around(null))
    }

    @Test fun aFrameCarriesNoWorldUntilOneIsBuilt(){
        val f=frame("My original voice.",listOf(Exchange("1","My question","An answer")),"New message")
        assertNull(f.world)
        assertEquals(f.body(),f.copy(world=null).body())
    }

    // design-014 §3.2: sections in order, NEWS oldest first, NOW then AMBIENT each in the order given; blank lines dropped.
    @Test fun linesFallIntoTheirSectionsInOrder(){
        val note=worldNote(listOf(
            WorldLine(Tier.AMBIENT,"Ambient one."),
            WorldLine(Tier.NOW,"Now one."),
            WorldLine(Tier.NEWS,"Later news.",at=20),
            WorldLine(Tier.LETTER,"First fact."),
            WorldLine(Tier.NEWS,"Earlier news.",at=10),
            WorldLine(Tier.NOW,"Now two."),
            WorldLine(Tier.LETTER,"Second fact."),
            WorldLine(Tier.AMBIENT,"Ambient two."),
            WorldLine(Tier.NOW,"  ")))
        assertEquals(listOf(WORLD_HEAD,"This letter: First fact. Second fact.","Since your last letter:","· Earlier news.","· Later news.",
            "Now:","· Now one.","· Now two.","· Ambient one.","· Ambient two.",WORLD_CLOSE).joinToString("\n"),note.text)
        assertTrue(note.blind)
        assertTrue(note.left.isEmpty())
        // Empty sections are left out; no lines, no note.
        assertEquals(WORLD_HEAD+"\nNow:\n· Quiet until 8 AM.\n"+WORLD_CLOSE,worldNote(listOf(WorldLine(Tier.AMBIENT,"Quiet until 8 AM."))).text)
        assertEquals(WORLD_HEAD+"\nSince your last letter:\n· A bet was settled.\n"+WORLD_CLOSE,worldNote(listOf(WorldLine(Tier.NEWS,"A bet was settled.",at=1))).text)
        assertEquals(WorldNote("",false,emptyList()),worldNote(emptyList()))
        assertEquals(WorldNote("",false,emptyList()),worldNote(listOf(WorldLine(Tier.NOW," "))))
    }

    @Test fun theBudgetDropsAmbientLinesFirstThenWidens(){
        val letter=WorldLine(Tier.LETTER,"This letter asked to play.")
        val news=WorldLine(Tier.NEWS,"A bet was settled.",at=5)
        val game=WorldLine(Tier.NOW,"G".repeat(900),short="The game, in one line.")
        val bet=WorldLine(Tier.NOW,"B".repeat(300),short="A bet is due.")
        val ambient=WorldLine(Tier.AMBIENT,"The current part of the correspondence.")
        val lines=listOf(ambient,game,news,bet,letter)
        // The note with the lines named in full and every other in its short form.
        fun widened(vararg full:WorldLine)=worldNote(lines.map{if(it in full || it.short==null)it else it.copy(text=it.short!!,short=null)},100_000).text
        val tight=widened()
        // Room for every short form and nothing more.
        assertEquals(WorldNote(tight,true,emptyList()),worldNote(lines,tight.length))
        // The first to widen is the first in order (the game), and a line that can't widen leaves the room to a later one.
        val gameWide=widened(game)
        val betWide=widened(bet)
        assertTrue(betWide.length<gameWide.length)
        assertEquals(gameWide,worldNote(lines,gameWide.length).text)
        assertEquals(betWide,worldNote(lines,betWide.length).text)
        assertEquals(widened(game,bet),worldNote(lines).text)
        // One character short: the last line in order goes, an ambient one.
        val tighter=worldNote(lines,tight.length-1)
        assertEquals(listOf(ambient),tighter.left)
        assertFalse(tighter.text.contains("current part"))
        assertTrue(tighter.text.length<tight.length && tighter.blind)
        // A line too long even in short form is left out, and the next ones still go.
        val huge=WorldLine(Tier.NOW,"H".repeat(5000))
        val crowded=worldNote(listOf(huge)+lines)
        assertEquals(listOf(huge),crowded.left)
        assertEquals(widened(game,bet),crowded.text)
        // No room even for the frame: no note.
        assertEquals(WorldNote("",false,listOf(letter,news,game,bet,ambient)),worldNote(lines,40))
        // A whole note keeps within the default budget.
        assertTrue(worldNote(lines+(1..30).map{WorldLine(Tier.NOW,"Fact $it. "+"x".repeat(150))}).text.length<=WORLD_BUDGET)
    }

    // blind: the optional review skips a letter whose note has any line but an ambient one.
    @Test fun onlyAmbientLinesLeaveTheReviewOn(){
        val quiet=WorldLine(Tier.AMBIENT,"Quiet hours until 8 AM.")
        assertFalse(worldNote(listOf(quiet)).blind)
        for(t in listOf(Tier.LETTER,Tier.NEWS,Tier.NOW))assertTrue(t.name,worldNote(listOf(quiet,WorldLine(t,"Something happened."))).blind)
        // A line that didn't fit doesn't count.
        val big=WorldLine(Tier.NOW,"N".repeat(3000))
        val note=worldNote(listOf(big,quiet))
        assertEquals(listOf(big),note.left)
        assertFalse(note.blind)
    }

    @Test fun theThreeSituationsReadAsDesigned(){
        val s=WorldSituations
        val one=worldNote(s.oneLines())
        assertEquals(s.oneNote,one.text)
        assertEquals(s.twoNote,worldNote(s.twoLines).text)
        assertEquals(s.threeNote,worldNote(s.threeLines).text)
        for(n in listOf(one,worldNote(s.twoLines),worldNote(s.threeLines))){
            assertTrue(n.blind && n.left.isEmpty())
            assertTrue(n.text.length in 300..WORLD_BUDGET)
        }
        // The date lines are Dateline.kt's.
        assertEquals(s.ONE_DATE,datelineFor(s.at(12,17,17,12),s.thursday,s.zone))
        assertEquals(s.TWO_DATE,datelineFor(s.at(12,18,22,30),s.saturday,s.zone))
        assertEquals(s.THREE_DATE,datelineFor(s.at(12,19,21,0),s.sunday,s.zone))
        // The request: the date line, the note, then the writer's words.
        assertEquals(s.ONE_DATE+"\n\n"+s.oneNote+"\n\n"+s.ONE_LETTER,request(s.ONE_DATE,s.oneNote,s.ONE_LETTER))
        assertEquals(s.TWO_DATE+"\n\n"+s.twoNote+"\n\n"+s.TWO_LETTER,request(s.TWO_DATE,s.twoNote,s.TWO_LETTER))
        assertEquals(s.THREE_DATE+"\n\n"+s.threeNote+"\n\n"+s.THREE_LETTER,request(s.THREE_DATE,s.threeNote,s.THREE_LETTER))
        // Short of room, the game goes as its one line.
        val tight=worldNote(s.oneLines(WorldLine(Tier.NOW,s.oneGame,short="Correspondence Go · 9 × 9, after move 14. Now: it's the writer's move.")),900)
        assertTrue(tight.text.contains("· Correspondence Go · 9 × 9, after move 14. Now: it's the writer's move.\n"))
        assertTrue(tight.text.length<=900)
    }
    private fun request(dateline:String,note:String,letter:String):String{
        val f=frame("My original voice.",listOf(Exchange("p","An earlier letter","An earlier reply")),letter)
            .copy(dateline=dateline,world=WorldView(note,blind=true))
        return Json.parseToJsonElement(f.envelope(ModelRoute())).jsonObject.getValue("messages").jsonArray.last()
            .jsonObject.getValue("content").jsonPrimitive.content
    }

    private val routes=ModelHost.entries.map{when(it){
        ModelHost.CUSTOM->ModelRoute(it,"one","https://site.example/v1")
        ModelHost.AZURE->ModelRoute(it,"deployment","https://site.openai.azure.com")
        else->ModelRoute(it)
    }}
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
    private val note=worldNote(listOf(WorldLine(Tier.NOW,"A game is open: it's the writer's move."))).text

    // Frame.lowered on every wire: the note after the date line and before the letter, a picture as the image turn,
    // markers on earlier letters only, turns never added, the saved letters unchanged.
    @Test fun theNoteRidesEveryWire(){
        val history=listOf(Exchange("a","First","One"),Exchange("b","Second","Two"),Exchange("w","",answer="Unprompted",outgoing=true))
        val base=frame("My original voice.",history,"Third").copy(dateline="[Thursday, December 17, 2026, 9:04 PM]")
        val marks=mapOf("b" to "(Shown at move 12)","w" to "(never on a letter from Tally)")
        val pictured=base.copy(world=WorldView(note,WorldPicture("aGVsbG8="),marks,true))
        for(r in routes){
            val raw=pictured.envelope(r)
            val t=turns(raw,r)
            val reply=if(r.protocol==Wire.GEMINI)"model" else "assistant"
            assertEquals(r.host.name,listOf("user",reply,"user",reply,"user"),t.map{it.stringAt("role")})
            assertFalse(t[0].toString().contains("Shown at"))
            assertTrue(r.host.name,t[2].toString().contains("Second\\n\\n(Shown at move 12)"))
            assertTrue(t[3].toString().contains("Unprompted"))
            assertFalse(raw.contains("never on a letter from Tally"))
            assertEquals(1,Regex("aGVsbG8=").findAll(raw).count())
            val last=t[4].toString()
            assertTrue(r.host.name,last.contains("aGVsbG8="))
            assertTrue(last.indexOf("[Thursday, December 17")<last.indexOf("[Around this letter"))
            assertTrue(last.indexOf("[Around this letter")<last.indexOf("Third"))
            for(i in 0..3)assertFalse(t[i].toString().contains("Around this letter"))
        }
        assertEquals("Second",pictured.pairs[1].user)
        // Without a picture the note heads a plain text turn, after the date line.
        val words=base.copy(world=WorldView(note,markers=marks)).envelope(ModelRoute())
        assertEquals("[Thursday, December 17, 2026, 9:04 PM]\n\n"+note+"\n\nThird",turns(words,ModelRoute()).last().getValue("content").jsonPrimitive.content)
        assertFalse(words.contains("image_url"))
        // A picture View context named but never drew isn't sent.
        assertFalse(base.copy(world=WorldView(note,WorldPicture(""))).envelope(ModelRoute()).contains("image_url"))
        // The owner's photo stays the turn's only image; the note still comes with it, even with no words.
        val photo=frame("My original voice.",history,"Look at this",jpeg="b3duZXI=").copy(world=WorldView(note,WorldPicture("aGVsbG8="),marks))
        val sent=photo.envelope(ModelRoute())
        assertTrue(sent.contains("b3duZXI="));assertFalse(sent.contains("aGVsbG8="))
        assertTrue(turns(sent,ModelRoute()).last().toString().contains("Around this letter"))
        val bare=frame("My original voice.",history,"",jpeg="b3duZXI=").copy(world=WorldView(note)).envelope(ModelRoute())
        val parts=turns(bare,ModelRoute()).last().getValue("content").jsonArray.map{it.jsonObject}
        assertEquals(note,parts.first().getValue("text").jsonPrimitive.content)
        assertEquals("image_url",parts.last().stringAt("type"))
        // Lowering leaves a frame without a world as it was.
        assertSame(base,base.lowered())
        assertEquals(base.body(),base.envelope(ModelRoute()))
    }

    @Test fun retryOnlyWhenThePictureMayBeTheReason(){
        for(code in listOf(400,404,413,422,500,503))assertTrue(code.toString(),pictureRefused(rejection(code,"Refuseless"),"Refuseless"))
        assertTrue(pictureRefused(RequestIssue("The model returned no text. You can retry."),"Refuseless"))
        assertTrue(pictureRefused(RequestIssue("The provider interrupted the reply. Try again."),"Refuseless"))
        for(code in listOf(401,402,403,429))assertFalse(code.toString(),pictureRefused(rejection(code,"OpenAI"),"OpenAI"))
        assertFalse(pictureRefused(RequestIssue("Reply stopped."),"Refuseless"))
        assertFalse(pictureRefused(java.io.IOException("Connection reset"),"Refuseless"))
        assertFalse(pictureRefused(java.net.SocketTimeoutException("timeout"),"Refuseless"))
    }

    private fun client(answer:(String)->Pair<Int,String>)=OkHttpClient.Builder().addInterceptor{chain->
        val r=chain.request()
        val b=Buffer()
        r.body!!.writeTo(b)
        val (code,text)=answer(b.readUtf8())
        Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
            .body(text.toResponseBody((if(code==200)"text/event-stream" else "application/json").toMediaType())).build()
    }.build()
    private fun streamed(s:String)="data: "+buildJsonObject{putJsonArray("choices"){addJsonObject{
        putJsonObject("delta"){put("content",s)};put("finish_reason","stop")}}}+"\n\ndata: [DONE]\n\n"

    // Transport.letter: a picture refused before any text costs one quiet retry in words, then refused(); a picture that
    // went through with a reply is kept(turn); a refused key retries nothing.
    @Test fun aRefusedPictureCostsOneQuietRetry(){
        val account=ChatAccount(ModelRoute(),"test-key")
        var kept=""
        var refused=0
        val f=frame("My original voice.",emptyList(),"Hello").copy(world=WorldView(note,WorldPicture("aGVsbG8=",{kept=it},{refused++}),blind=true))
        val bodies=mutableListOf<String>()
        val refusing=client{b->bodies+=b;if(b.contains("image_url"))400 to """{"error":{"message":"No images."}}""" else 200 to streamed("Hi.")}
        val shown=StringBuilder()
        assertEquals("Hi.",Transport(refusing).letter("t1",f,account){shown.append(it)})
        assertEquals("Hi.",shown.toString())
        assertEquals(2,bodies.size)
        assertTrue(bodies[0].contains("aGVsbG8="))
        assertFalse(bodies[1].contains("aGVsbG8="))
        assertTrue(bodies[1].contains("Around this letter"))
        assertEquals(1,refused)
        assertEquals("",kept)
        bodies.clear()
        val taking=client{b->bodies+=b;200 to streamed("Bold.")}
        assertEquals("Bold.",Transport(taking).letter("t2",f,account){})
        assertEquals(1,bodies.size)
        assertEquals("t2",kept)
        assertEquals(1,refused)
        bodies.clear()
        kept=""
        val denied=client{b->bodies+=b;401 to """{"error":{"message":"Bad key."}}"""}
        assertThrows(RequestIssue::class.java){Transport(denied).letter("t3",f,account){}}
        assertEquals(1,bodies.size)
        assertEquals(1,refused)
        assertEquals("",kept)
        // A letter without a picture is one plain request, with nothing to keep.
        bodies.clear()
        assertEquals("Hi.",Transport(refusing).letter("t4",f.copy(world=WorldView(note)),account){})
        assertEquals(1,bodies.size)
        assertTrue(bodies.single().contains("Around this letter"))
        assertEquals("",kept)
    }
}
