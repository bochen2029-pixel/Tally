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
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

// Letters keep their dates (Dateline.kt), end to end against the fixture provider in TallyRunner. Letters are seeded on
// the tape days ago, with a letter she wrote first between them. A typed letter after that pause goes with its date line,
// and the earlier letters in its request carry their stamps: the first of them, and the one after her letter, which it
// names. The tape keeps every letter's words undated.
@RunWith(AndroidJUnit4::class)
class DatelineChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as Fixtures
    private val db=app.tape
    private val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    private val stampFormat=DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy, h:mm a",Locale.US)
    private val weekClock=DateTimeFormatter.ofPattern("EEEE h:mm a",Locale.US)
    private fun await(f:()->Boolean)=ui.waitUntil(30000L){f()}
    private fun click(m:SemanticsMatcher){
        await{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }
    private fun at(daysAgo:Long,hour:Int,minute:Int)=
        LocalDate.now().minusDays(daysAgo).atTime(hour,minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun local(t:Long)=Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault())
    // One tape entry with an earlier stamp. It is still the next entry, so the hash chain stays whole.
    private fun line(book:String,turn:String,voice:String,kind:String,text:String,stamp:Long){
        val w=db.writableDatabase
        w.beginTransaction()
        try{
            val (seq,prev)=w.rawQuery("SELECT seq,hash FROM tape ORDER BY seq DESC LIMIT 1",null).use{
                if(it.moveToFirst())it.getLong(0)+1 to it.getBlob(1) else 1L to ByteArray(32)}
            val row=Entry(seq,stamp,book,turn,voice,kind,text,"")
            w.execSQL("INSERT INTO tape VALUES(?,?,?,?,?,?,?,?,?)",arrayOf<Any>(seq,stamp,book,turn,voice,kind,text,"",row.hash(prev)))
            if(kind=="reply" || kind=="outreach")
                w.execSQL("INSERT OR REPLACE INTO local(k,v) VALUES(?,?)",arrayOf<Any>("offset/$seq",localDate(stamp).offset.id))
            w.setTransactionSuccessful()
        }finally{w.endTransaction()}
    }
    // A letter and its reply four minutes later. A letter that didn't wait is dated by its reply (Exchange.posted).
    private fun past(book:String,stamp:Long,me:String,reply:String){
        val turn=UUID.randomUUID().toString()
        line(book,turn,"me","ask",me,stamp)
        line(book,turn,"agent","reply",reply,stamp+4*60_000L)
    }
    @After fun reset(){
        app.failed=false
        app.switches.save(emptySet())
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }

    @Test fun aLetterAfterDaysOfQuietCarriesStamps(){
        val model=vm
        app.failed=false
        app.switches.save(emptySet())
        db.configure("typed","0");db.configure("speak","0")
        val id=db.settings(null,model.seed,"test-chat","Tally",ReplySettings(LengthMode.AUTO,dateline=true))
        val first=at(5,20,41)
        past(id,first,"Help me name a bookshop that only opens after dark.","The Night Shelf.")
        past(id,at(5,21,6),"Keep the nurse. Put the shop inside a railway station.","Then it becomes The Last Platform.")
        val wrote=at(4,9,4)
        line(id,UUID.randomUUID().toString(),"agent","outreach","Did you walk past the station again?",wrote)
        val after=at(3,21,32)
        past(id,after,"I walked past the old station tonight.","Then you have already seen the shop.")
        app.changed()
        await{model.book?.id==id && model.page==Page.CHAT && model.book?.letters?.size==4 && !model.busy && app.visibleChat==id}
        val before=app.chatBodies.size
        ui.onNodeWithTag("letter").performTextReplacement("Still there?")
        click(hasContentDescription("Send"))
        await{db.load(id).letters.size==5 && db.load(id).letters.last().answer!=null}
        val sent=app.chatBodies.drop(before).filter{!it.contains("\"response_format\"")}.single()
        val users=Json.parseToJsonElement(sent).jsonObject.getValue("messages").jsonArray.map{it.jsonObject}
            .filter{it.getValue("role").jsonPrimitive.content=="user"}.map{it.getValue("content").jsonPrimitive.content}
        assertEquals(sent,4,users.size)
        // The first earlier letter carries its date. The next, twenty-five minutes on, goes without.
        assertEquals("["+local(first+4*60_000L).format(stampFormat)+"]\n\nHelp me name a bookshop that only opens after dark.",users[0])
        assertEquals("Keep the nurse. Put the shop inside a railway station.",users[1])
        // The letter after hers names it, and her letter rides with her reply before it.
        assertEquals("["+local(after+4*60_000L).format(stampFormat)+" · after your letter of "+local(wrote).format(weekClock)+
            ", which you wrote first]\n\nI walked past the old station tonight.",users[2])
        assertTrue(sent,sent.contains("Then it becomes The Last Platform.\\n\\nDid you walk past the station again?"))
        // This letter has its date line: her last reply was three days ago.
        assertTrue(users[3],users[3].startsWith("[") && users[3].contains(" · your last reply was 3 days ago, on "))
        assertTrue(users[3],users[3].endsWith("Still there?"))
        // The tape keeps the words undated.
        val saved=db.load(id).letters
        assertEquals("Help me name a bookshop that only opens after dark.",saved.first().user)
        assertEquals("Still there?",saved.last().user)
        assertTrue(db.checkChain()>0)
    }
}
