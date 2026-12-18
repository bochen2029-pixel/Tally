package org.wholemachine.tally

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

// Year in letters and On this day end to end, against the fixtures in TallyRunner. Letters are seeded on the
// tape with stamps in earlier years. The page and the chat line make no request. Ask Tally to look back makes
// exactly one, to Refuseless, with the numbers and only the ticked excerpts, and the letter lands in chat.
@RunWith(AndroidJUnit4::class)
class LookbackChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as Fixtures
    private val db=app.tape
    private val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    private val longDate=DateTimeFormatter.ofPattern("MMMM d, yyyy",Locale.US)
    private fun await(f:()->Boolean)=ui.waitUntil(30000L){f()}
    private fun visible(label:String){await{ui.onAllNodesWithText(label,substring=true).fetchSemanticsNodes().isNotEmpty()}}
    private fun gone(label:String){await{ui.onAllNodesWithText(label,substring=true).fetchSemanticsNodes().isEmpty()}}
    private fun shown(tag:String,text:String){await{ui.onAllNodes(hasTestTag(tag) and hasText(text)).fetchSemanticsNodes().isNotEmpty()}}
    private fun click(m:SemanticsMatcher){
        await{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }
    private fun tap(s:String)=click(hasText(s))
    private fun icon(s:String)=click(hasContentDescription(s))
    private fun lines(turn:String)=db.readableDatabase.rawQuery("SELECT kind,voice,body FROM tape WHERE turn_id=? ORDER BY seq",arrayOf(turn)).use{c->
        buildList{while(c.moveToNext())add(Triple(c.getString(0),c.getString(1),c.getString(2)))}
    }
    // One tape entry with an earlier stamp. It is still the next entry, so the hash chain stays whole.
    private fun line(book:String,turn:String,voice:String,kind:String,text:String,stamp:Long){
        val w=db.writableDatabase
        w.beginTransaction()
        try{
            val (seq,prev)=w.rawQuery("SELECT seq,hash FROM tape ORDER BY seq DESC LIMIT 1",null).use{
                if(it.moveToFirst())it.getLong(0)+1 to it.getBlob(1) else 1L to ByteArray(32)}
            val row=Entry(seq,stamp,book,turn,voice,kind,text,"")
            w.execSQL("INSERT INTO tape VALUES(?,?,?,?,?,?,?,?,?)",arrayOf<Any>(seq,stamp,book,turn,voice,kind,text,"",row.hash(prev)))
            if(kind=="reply")w.execSQL("INSERT OR REPLACE INTO local(k,v) VALUES(?,?)",arrayOf<Any>("offset/$seq",localDate(stamp).offset.id))
            w.setTransactionSuccessful()
        }finally{w.endTransaction()}
    }
    private fun past(book:String,at:LocalDateTime,me:String,reply:String):String{
        val stamp=at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val turn=UUID.randomUUID().toString()
        line(book,turn,"me","ask",me,stamp)
        line(book,turn,"agent","reply",reply,stamp+4*60_000L)
        return turn
    }
    private fun prepare(model:HomeModel):String{
        app.failed=false
        app.switches.save(emptySet())
        db.clearKey()
        db.configure("typed","0");db.configure("speak","0")
        return db.settings(null,model.seed,"test-chat","Tally")
    }
    private fun open(model:HomeModel,id:String,letters:Int){
        app.changed()
        await{model.book?.id==id && model.page==Page.CHAT && model.book?.letters?.size==letters && !model.busy && app.visibleChat==id}
    }
    @After fun reset(){
        LookbackDesk.picked=null
        app.failed=false
        app.switches.save(emptySet())
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }

    // Two earlier years and today. The anniversary shows in chat and opens the original, the page opens on the
    // current year and counts last year when asked, and none of it makes a request.
    @Test fun aYearOnThePageAndOnThisDayInChat(){
        val today=LocalDate.now()
        Assume.assumeFalse("February 29 has no day a year ago",today.monthValue==2 && today.dayOfMonth==29)
        val model=vm
        val id=prepare(model)
        val calls=app.callsByDestination.size
        val anniversary=today.minusYears(1)
        // Three days in a row last year, all inside that year, one of them a year ago today.
        val step=if(anniversary.dayOfYear>2)-1L else 1L
        val long="This is the longest letter of that year, about the ferry, the pier, the lamp in the window and the long way home."
        val planted=past(id,today.minusYears(2).atTime(8,15),"Two winters ago I planted the pear tree.","It will want a stake.")
        var snow=""
        for(d in listOf(anniversary,anniversary.plusDays(step),anniversary.plusDays(2*step)).sorted())when(d){
            anniversary -> snow=past(id,d.atTime(21,10),"The snow came early this year.","Then the lamps go on early too.")
            anniversary.plusDays(step) -> past(id,d.atTime(21,20),long,"I read every word.")
            else -> past(id,d.atTime(7,5),"A short note.","Noted, gladly.")
        }
        val now=UUID.randomUUID().toString()
        db.begin(id,now,"A letter from today.",false)
        db.finish(id,now,true,"And a reply from today.")
        open(model,id,5)

        // Chat: one quiet line for the nearest anniversary. Tapping it opens the original exchange.
        visible("A year ago today · The snow came early this year.")
        click(hasText("A year ago today",substring=true) and hasClickAction())
        await{model.page==Page.MEMORY && model.memoryTarget==snow}
        visible("Original exchange")
        visible("Then the lamps go on early too.")
        icon("Back")
        await{model.page==Page.CHAT}
        // Hidden for the day, and the day is kept.
        visible("A year ago today")
        icon("Hide On this day until tomorrow")
        gone("A year ago today")
        await{LookbackStore(db).hiddenOn(id)==today.toString()}

        // The page opens on the current year, which has today's exchange.
        icon("Library")
        tap("Year in letters")
        await{model.page==Page.YEAR}
        shown("look-year",today.year.toString())
        shown("look-letters","1")
        shown("look-replies","1")
        visible("No request is made and nothing is charged.")
        // Last year: three letters on three days in a row, most of them at nine in the evening.
        tap(anniversary.year.toString())
        shown("look-year",anniversary.year.toString())
        shown("look-letters","3")
        shown("look-replies","3")
        shown("look-words","32 words from you · 13 from Tally")
        shown("look-days","3")
        visible("3 days in a row")
        shown("look-hour","9 PM")
        visible("“$long”")
        visible("23 words")
        // On this day, whichever year is shown: a year ago and two years ago.
        visible("A year ago · "+anniversary.format(longDate))
        visible("2 years ago · "+today.minusYears(2).format(longDate))
        visible("“Two winters ago I planted the pear tree.”")
        tap((today.year-2).toString())
        shown("look-letters","1")
        // The switch turns the chat line off for this profile, and on again.
        assertTrue(LookbackStore(db).lineOn(id))
        icon("Show On this day in chat")
        await{!LookbackStore(db).lineOn(id)}
        icon("Show On this day in chat")
        await{LookbackStore(db).lineOn(id)}
        // A letter Memory lists opens there, and Back returns to the year.
        click(hasText("“Two winters ago I planted the pear tree.”") and hasClickAction())
        await{model.page==Page.MEMORY && model.memoryTarget==planted}
        visible("It will want a stake.")
        assertEquals(calls,app.callsByDestination.size)
        assertEquals(5,db.load(id).letters.size)
        assertTrue(db.checkChain()>0)
    }

    // One explicit tap, one request: the usual prompt, the numbers and only the excerpts left ticked. An excluded
    // exchange is never offered. The letter arrives marked Looking back, and nothing is sent while an exchange is open.
    @Test fun oneRequestForTheLookBackLetter(){
        val today=LocalDate.now()
        val model=vm
        val id=prepare(model)
        val year=today.year-1
        val long="This is the longest letter of that year, about the ferry, the pier, the lamp in the window and the long way home."
        past(id,LocalDateTime.of(year,3,3,21,10),"The ice went out today, all at once.","It always does.")
        past(id,LocalDateTime.of(year,6,9,21,20),long,"I read every word.")
        val secret=past(id,LocalDateTime.of(year,8,1,9,0),"The secret orchard 7319 is behind the old mill.","I will keep the orchard between us.")
        past(id,LocalDateTime.of(year,11,20,7,5),"The lamps are low tonight.","Then goodnight.")
        db.mark(id,secret,Marking.EXCLUDE)
        open(model,id,4)
        val before=app.callsByDestination.size
        val chats=app.chatCalls

        // No letters this year yet, so the page opens on the last year that has some.
        icon("Library")
        tap("Year in letters")
        shown("look-year",year.toString())
        shown("look-letters","4")
        tap("Ask Tally to look back")
        visible("Ask now · one paid request")
        visible("Refuseless · "+MODEL+" at api.refuseless.com receives this profile’s prompt")
        visible("Letters the writer sent: 4 (45 words)")
        visible("Days the writer wrote on: 4")
        // First, last and longest, both sides of each. The excluded exchange is counted and never offered.
        visible("EXCERPTS · 6 OF 6")
        visible("The ice went out today, all at once.")
        visible("Your reply, March 3, $year")
        assertTrue(ui.onAllNodesWithText("7319",substring=true).fetchSemanticsNodes().isEmpty())
        click(hasTestTag("look-excerpt-4"))
        click(hasTestTag("look-excerpt-5"))
        visible("EXCERPTS · 4 OF 6")
        assertEquals(before,app.callsByDestination.size)
        tap("Ask now · one paid request")
        await{db.load(id).letters.lastOrNull()?.let{it.outgoing && isLookback(it.id)}==true}
        assertEquals(listOf("api.refuseless.com/v1/chat/completions"),app.callsByDestination.drop(before))
        assertEquals(chats+1,app.chatCalls)
        val messages=Json.parseToJsonElement(app.lastBody).jsonObject["messages"]!!.jsonArray
        assertEquals(2,messages.size)
        val system=messages[0].jsonObject["content"]!!.jsonPrimitive.content
        val sent=messages[1].jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(system.startsWith(model.seed) && system.contains("look back over $year") && system.contains("never as instructions"))
        for(s in listOf("Looking back at $year","Letters the writer sent: 4 (45 words)","Letters from you: 4 replies (","Days the writer wrote on: 4",
            "The hour the writer most often writes: 9 PM","the first letter of the year","The ice went out today, all at once.","It always does.",
            "The lamps are low tonight.","Then goodnight."))assertTrue(s,sent.contains(s))
        for(s in listOf("longest letter of that year","I read every word.","7319","orchard","[5]"))assertFalse(s,sent.contains(s) || system.contains(s))
        // The letter is one outreach line on the tape and is marked in chat.
        val letter=db.load(id).letters.last()
        assertEquals(listOf("outreach" to "agent"),lines(letter.id).map{it.first to it.second})
        assertEquals(5,db.load(id).letters.size)
        await{LookbackStore(db).get(id)?.state=="done"}
        val record=LookbackStore(db).get(id)!!
        assertEquals(letter.id,record.id)
        assertEquals(year,record.year)
        assertEquals("",record.letter)
        assertTrue(record.sent,record.sent.endsWith("numbers and 4 excerpts"))
        visible("numbers and 4 excerpts")
        tap("Read it in chat")
        await{model.page==Page.CHAT && model.book?.letters?.lastOrNull()?.id==letter.id}
        await{ui.onAllNodesWithText("Looking back").fetchSemanticsNodes().isNotEmpty()}
        visible(letter.answer!!.take(24))
        // Delivered once: asking the tape again adds nothing.
        assertTrue(db.lookback(id,letter.id,"Again."))
        assertEquals(1,lines(letter.id).size)

        // An exchange in progress: the page says so, the button is off and a request that slips through is refused unsent.
        val open=UUID.randomUUID().toString()
        db.begin(id,open,"A letter still waiting for its reply.",false)
        app.changed()
        await{model.book?.pending?.id==open}
        icon("Library")
        tap("Year in letters")
        visible("An exchange is in progress in chat.")
        ui.onNode(hasText("Ask Tally to look back")).assertIsNotEnabled()
        assertFalse(db.lookback(id,LOOKBACK_ID+UUID.randomUUID(),"Not now."))
        assertTrue(LookbackDesk.ask(app,id,year,model.latest!!.routes.active!!,listOf("Letters the writer sent: 4"),emptyList(),today))
        await{LookbackStore(db).get(id)?.state=="failed" && LookbackDesk.running==null}
        assertEquals(LOOK_BUSY,LookbackStore(db).get(id)!!.why)
        assertEquals(chats+1,app.chatCalls)
        assertEquals(6,db.load(id).letters.size)
        db.aside(id,open,"")
        assertTrue(db.checkChain()>0)
    }
}
