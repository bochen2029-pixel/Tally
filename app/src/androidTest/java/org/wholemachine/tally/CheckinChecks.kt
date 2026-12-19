package org.wholemachine.tally

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.util.UUID

// Check-ins on a phone (design-checkin §4, the lead's device checks), against the chat fixture. Picking a rhythm arms a
// minute inside the hours with its OnTime work, and Off cancels it. The minute's decision hands one letter to Write
// first, which writes it as a check-in letter of hers (the fixture answers a scheduled check with "Did he come back?").
// Three unanswered letters of hers leave nothing armed. Another profile open lets the window pass. The breaker off
// cancels the work and keeps the settings. The minute itself is run directly (checkinNow), with no wait for the alarm.
@RunWith(AndroidJUnit4::class)
class CheckinChecks {
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as Fixtures
    private val db=app.tape
    private val hour=3_600_000L
    private val made=mutableListOf<String>()

    private fun work(book:String)=WorkManager.getInstance(app).getWorkInfosForUniqueWork("checkin-"+book).get()
    private fun waitFor(ms:Long,f:()->Boolean){
        val until=System.currentTimeMillis()+ms
        while(!f()){
            check(System.currentTimeMillis()<until){"timed out"}
            Thread.sleep(200)
        }
    }
    // One tape entry stamped earlier. It is still the next entry, so the hash chain stays whole.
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
    private fun exchange(book:String,stamp:Long,me:String,reply:String){
        val t=UUID.randomUUID().toString()
        line(book,t,"me","ask",me,stamp)
        line(book,t,"agent","reply",reply,stamp+60_000L)
    }
    // A profile with three answered exchanges, the last a day ago, Write first on, open in Tally.
    private fun profile(name:String="Check-ins"):String{
        app.switches.save(emptySet())
        val id=db.settings(null,"A patient correspondent who writes short letters.","test-chat",name)
        made+=id
        val now=System.currentTimeMillis()
        exchange(id,now-50*hour,"Started the game.","Then I'll pretend I've read two.")
        exchange(id,now-30*hour,"Your corner stone worried me.","Solid, I think, though it leans timid.")
        exchange(id,now-26*hour,"Exam tomorrow at ten.","Then go to bed. The arrows will still point the same way.")
        db.setAwake(id,true)
        db.switch(id)
        app.changed()
        return id
    }
    private fun inside()=localDate(System.currentTimeMillis()).let{it.hour*60+it.minute in 9*60+5..21*60-15}

    @After fun clean(){
        for(id in made)runCatching{
            checkinChoose(app,id,CheckinPlan())
            db.setAwake(id,false)
        }
        app.switches.save(emptySet())
    }

    @Test fun aRhythmArmsAMinuteInsideTheHoursAndOffCancelsIt(){
        val id=profile()
        val slot=checkinChoose(app,id,CheckinPlan(CheckinRhythm.FEW))
        assertNotNull("armed",slot)
        assertEquals(slot,checkinArmed(app,id))
        assertTrue(work(id).any{it.state==WorkInfo.State.ENQUEUED})
        val t=localDate(slot!!.at)
        assertTrue("inside 9 AM to 9 PM: $t",t.hour*60+t.minute in 9*60..21*60-10)
        assertNotEquals("never round: $t",0,t.minute%15)
        assertTrue(slot.at>System.currentTimeMillis())
        assertEquals("few|540|1260",db.setting(checkinKey(id)))
        checkinChoose(app,id,CheckinPlan())
        assertTrue(work(id).all{it.state.isFinished})
        assertNull(checkinArmed(app,id))
        assertFalse(checkinPlanOf(app,id).on)
    }

    @Test fun threeUnansweredLettersOfHersLeaveNothingArmed(){
        val id=profile()
        val now=System.currentTimeMillis()
        for(i in 1..3)line(id,"checkin-"+UUID.randomUUID(),"agent","outreach","A letter of hers, number $i.",now-(20-i)*hour)
        assertEquals(3,db.load(id).letters.takeLastWhile{it.outgoing}.size)
        assertNull(checkinChoose(app,id,CheckinPlan(CheckinRhythm.FEW)))
        assertTrue(work(id).all{it.state.isFinished})
        assertEquals("Waiting for your letter.",checkinState(app,id).let{checkinNext(checkinArmed(app,id),it.facts,it.plan)})
    }

    @Test fun theMinuteHandsOneLetterToWriteFirst(){
        Assume.assumeTrue("inside the hours",inside())
        Assume.assumeFalse("Tally not on screen",Unattended.present())
        val id=profile()
        // The JEV initiative review is a separate check; this one is about the hand-over.
        app.switches.save(setOf(Module.NOTE_CHECK.name))
        val armed=checkinChoose(app,id,CheckinPlan(CheckinRhythm.FEW))!!
        minuteCame(id,armed)
        checkinNow(app,id)
        val entry=checkinLog(db.setting(checkinLogKey(id))).last()
        val handed=entry.what
        assertTrue(handed,isCheckin(handed))
        waitFor(60_000L){db.agenda(id).any{it.id==handed && it.state!="open"}}
        assertEquals("written",db.agenda(id).single{it.id==handed}.state)
        val letter=db.load(id).letters.last()
        assertTrue(letter.outgoing)
        assertEquals(handed,letter.id)
        assertEquals("Did he come back?",letter.answer)
        val s=checkinState(app,id)
        assertEquals(1,s.facts.unanswered)
        assertTrue(checkinLately(s.log,s.outcomes,checkinDrops(app,id)).first().label.endsWith("Written"))
        // Its window passed: the next minute is armed in a later one, past the doubled gap.
        val next=checkinArmed(app,id)
        assertNotNull(next)
        assertTrue(next!!.windowStart>=armed.windowEnd)
        assertTrue(next.at>=entry.at+checkinGap(CheckinRhythm.FEW,1))
    }

    // The armed minute as it is when its alarm fires: now.
    private fun minuteCame(id:String,slot:CheckinSlot)=
        db.configure(checkinNextKey(id),checkinPacked(slot.copy(at=System.currentTimeMillis()-1_000L)))

    @Test fun anotherProfileOpenLetsTheWindowPass(){
        Assume.assumeTrue("inside the hours",inside())
        val id=profile()
        val first=checkinChoose(app,id,CheckinPlan(CheckinRhythm.FEW))!!
        val other=db.settings(null,"Another voice.","test-chat","Another")
        made+=other
        db.switch(other)
        minuteCame(id,first)
        checkinNow(app,id)
        assertEquals("Passed: another profile was open in Tally",checkinLog(db.setting(checkinLogKey(id))).last().what)
        assertTrue(db.agenda(id).none{isCheckin(it.id)})
        val next=checkinArmed(app,id)
        assertNotNull(next)
        assertTrue("a later window",next!!.windowStart>=first.windowEnd)
    }

    @Test fun theBreakerOffCancelsTheWorkAndKeepsTheSettings(){
        val id=profile()
        assertNotNull(checkinChoose(app,id,CheckinPlan(CheckinRhythm.NOW_AND_THEN)))
        app.switches.save(setOf(Module.CHECKIN.name))
        CheckinFeature.disarm(app)
        assertTrue(work(id).all{it.state.isFinished})
        assertTrue(checkinPlanOf(app,id).on)
        app.switches.save(emptySet())
        CheckinFeature.recover(app)
        assertTrue(work(id).any{it.state==WorkInfo.State.ENQUEUED})
    }
}
