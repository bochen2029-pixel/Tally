package org.wholemachine.tally

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class RecordsChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    val db=app.tape
    val cache=app.records
    val server=RecordServer()
    val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    fun await(f:()->Boolean)=ui.waitUntil(20000L){f()}
    fun waitFor(label:String){
        await{ui.onAllNodesWithText(label,substring=true).fetchSemanticsNodes().isNotEmpty()}
    }
    fun click(m:SemanticsMatcher){
        await{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }
    fun tap(s:String)=click(hasText(s))
    fun shot(s:String){
        ui.runOnIdle{androidx.core.view.WindowCompat.getInsetsController(ui.activity.window,ui.activity.window.decorView)
            .hide(androidx.core.view.WindowInsetsCompat.Type.ime())}
        ui.waitForIdle();Thread.sleep(600)
        val bmp=ins.uiAutomation.takeScreenshot()?:return
        File(app.filesDir,"$s.png").outputStream().use{bmp.compress(Bitmap.CompressFormat.PNG,100,it)}
        bmp.recycle()
    }
    private fun prepare(model:HomeModel):String{
        app.recordServer=server
        app.switches.save(emptySet())
        db.configure("typed","0");db.configure("speak","0")
        val id=db.settings(null,model.seed,"test-chat","Tally")
        app.changed()
        await{model.book?.id==id && model.page==Page.CHAT && app.visibleChat==id}
        return id
    }
    @After fun reset(){
        app.stopService(android.content.Intent(app,VoiceService::class.java))
        app.recordServer=null;app.voiceWords=null;app.fixture=null
        app.switches.save(emptySet());app.webPrefs().edit().clear().commit()
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }
    // Tables, indexes and triggers by name, to compare an upgraded database with a fresh one.
    private fun layout(t:Tape)=t.readableDatabase.rawQuery("SELECT type||' '||name FROM sqlite_master WHERE name NOT LIKE 'sqlite%' ORDER BY 1",null)
        .use{c->buildList{while(c.moveToNext())add(c.getString(0))}}
    @Test fun migrateAndGuardSnapshots(){
        val name="qa-records-"+java.util.UUID.randomUUID()+".db"
        try {
            val old=Tape(app,name)
            val b=old.settings(null,"A familiar voice",null)
            old.begin(b,"test","Hello",false)
            old.finish(b,"test",true,"Hi.")
            old.putDraft(b,"A thought")
            val count=old.checkChain()
            val base=old.writableDatabase
            val fresh=layout(old)
            // Turn this disposable database into a genuine schema 2 one: drop every table added since
            // (records 3, Go 4, wagers and usage 5) so each upgrade step really runs. Their indexes go with them.
            val later=fresh.filter{it.startsWith("table ")}.map{it.removePrefix("table ")}-
                setOf("tape","agenda","local","memory_marks","recall_log","android_metadata")
            assertTrue(later.containsAll(listOf("record_item","record_owner","record_stream","go_games","wagers","usage")))
            for(table in later)base.execSQL("DROP TABLE "+table)
            base.version=2
            old.close()
            val upgraded=Tape(app,name)
            assertEquals(TAPE_VERSION,upgraded.readableDatabase.version)
            assertEquals(fresh,layout(upgraded))
            assertEquals(count,upgraded.checkChain())
            assertEquals("A thought",upgraded.load(b).draft)
            assertEquals("Hi.",upgraded.load(b).letters.single().answer)
            val local=RecordCache(upgraded)
            val owner=local.configure(b,null,"night-shelf","test-connector")
            upgraded.readableDatabase.rawQuery("SELECT sealed FROM record_owner",null).use{
                assertTrue(it.moveToFirst());assertFalse(it.getString(0).contains("test-connector"))
            }
            val first=SourceAccount(RecordSource.CALENDAR,"ca_first","First")
            val second=SourceAccount(RecordSource.CALENDAR,"ca_second","Second")
            val row=RecordItem(first.kind,first.id,"one","Original",modified=20)
            local.commit(owner,null,first,RecordBatch(listOf(row,row.copy(title="Outdated",modified=10)),null,50))
            val s=local.shelf(b)
            assertEquals("Original",s.rows.single().title)
            val new=row.copy(title="Changed",modified=30)
            val batch=RecordBatch(listOf(new),null,60)
            local.commit(owner,s.streams.single(),first,batch)
            assertThrows(RequestIssue::class.java){local.commit(owner,s.streams.single(),first,batch)}
            val stream=local.shelf(b).streams.single()
            val switched=batch.copy(items=listOf(new.copy(account=second.id,title="Different")))
            var check=0
            assertThrows(RequestIssue::class.java){
                local.commit(owner,stream,second,switched){if(++check==2)throw RequestIssue("Cancelled")}
            }
            assertEquals("Changed",local.shelf(b).rows.single().title)
            local.commit(owner,stream,second,switched)
            assertEquals("Different",local.shelf(b).rows.single().title)
            assertEquals(count,upgraded.checkChain())
            val other=upgraded.settings(null,"Other voice",null)
            assertTrue(local.shelf(other).rows.isEmpty())
            assertNull(local.owner(other))
            assertThrows(RequestIssue::class.java){local.commit(owner,null,first,batch)}
            upgraded.switch(b)
            val last=local.shelf(b).streams.single()
            local.detach(owner,last)
            assertThrows(RequestIssue::class.java){local.commit(owner,last,second,switched)}
            local.forget(owner)
            assertNull(local.owner(b))
            assertTrue(local.shelf(b).rows.isEmpty())
            assertTrue(upgraded.checkChain()>0)
            upgraded.close()
        }finally{app.deleteDatabase(name)}
    }
    @Test fun offlineEditsAndRemovals(){
        val id=prepare(vm)
        val binding=cache.configure(id,null,"night-shelf","test-connector")
        val reader=cache.reader(app,binding)
        assertTrue(reader.connect(RecordSource.MAIL).startsWith("https://app.composio.dev/link/"))
        val accounts=reader.list()
        assertEquals(3,accounts.size)
        val mail=accounts.first{it.kind==RecordSource.MAIL}
        val calendar=accounts.first{it.kind==RecordSource.CALENDAR}
        cache.sync(reader,binding,null,mail,false)
        cache.sync(reader,binding,cache.shelf(id).streams.single(),mail,true)
        cache.sync(reader,binding,null,calendar,false)
        val full=cache.shelf(id)
        assertEquals(3,full.rows.size)
        assertTrue(full.rows.any{it.title=="Lamp inventory"})
        fun refresh(a:SourceAccount)=cache.sync(reader,binding,cache.shelf(id).streams.single{it.account==a},a,false)
        server.fail=true
        assertThrows(RequestIssue::class.java){refresh(mail)}
        assertEquals(full,cache.shelf(id))
        server.fail=false
        server.inactive=true
        val reads=server.reads
        assertThrows(RequestIssue::class.java){refresh(calendar)}
        assertEquals(reads,server.reads)
        server.inactive=false
        server.changed=true
        refresh(mail);refresh(calendar)
        assertEquals("Accepted",cache.shelf(id).rows.single().state)
        app.switches.save(setOf(Module.CONNECTED.name))
        assertThrows(RequestIssue::class.java){refresh(calendar)}
        assertEquals("Accepted",cache.shelf(id).rows.single().state)
        cache.forget(binding)
        assertTrue(cache.shelf(id).rows.isEmpty())
    }
    @Test fun spokenQuestionStaysForReviewAndToDoIsLocal(){
        val model=vm
        val id=prepare(model)
        db.setServiceKey("deepgram","test-voice")
        db.setServiceKey("jev","test-evaluator")
        val owner=cache.configure(id,null,"night-shelf","test-connector")
        val account=SourceAccount(RecordSource.MAIL,"ca_gmail","Bookshop")
        cache.sync(cache.reader(app,owner),owner,null,account,false)
        app.changed()
        val question="What did my inbox say about the bookshop?"
        app.voiceWords="Hey Tally, "+question
        val bytes=ins.context.assets.open("Z-Hey_Tallynow.wav").use{it.readBytes()}
        val buf=java.nio.ByteBuffer.wrap(bytes,44,bytes.size-44).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        app.fixture=ShortArray(buf.remaining()+8000).also{buf.get(it,8000,buf.remaining())}
        val n=app.callsByDestination.size
        ui.runOnIdle{VoiceService.start(ui.activity,VoiceService.HOT)}
        ui.waitUntil(40000L){model.recordsWindow?.book==id}
        waitFor("Bookshop delivery")
        assertEquals(question,model.draft)
        assertTrue(db.load(id).letters.isEmpty())
        tap("Details")
        tap("Make to-do")
        tap("Cancel")
        assertTrue(db.agenda(id).isEmpty())
        tap("Make to-do")
        ui.onNodeWithTag("local-title").performTextReplacement("Check the bookshop delivery date")
        tap("Add to Agenda")
        waitFor("Added to Agenda.")
        assertEquals("Check the bookshop delivery date",db.agenda(id).single().topic)
        assertEquals(n,app.callsByDestination.size)
        assertTrue(db.checkChain()>0)
    }
    @Test fun oneQuestionAcrossSources(){
        val model=vm
        val id=prepare(model)
        db.add(Plan.manual(id,"Bookshop opening checklist",null,"todo"))
        val n=app.callsByDestination.size
        click(hasContentDescription("Settings"))
        ui.onNodeWithText("Connected records").performScrollTo()
        tap("Connected records")
        waitFor("Composio user ID")
        ui.onNodeWithTag("record-owner").performTextReplacement("night-shelf")
        shot("131-connect")
        ui.onNodeWithTag("record-key").performTextReplacement("test-connector")
        tap("Save connection")
        tap("Check accounts")
        for(kind in RecordSource.connected){
            val s=when(kind){
                RecordSource.MAIL->"Use Bookshop"
                RecordSource.CALENDAR->"Use Shop calendar"
                else->"Use Opening list"
            }
            click(hasText(s,substring=true))
            if(kind==RecordSource.MAIL){
                tap("Cancel")
                assertEquals(0,server.reads)
                click(hasText(s,substring=true))
            }
            tap("Save a copy")
            waitFor(kind.title+" updated.")
            tap("OK")
        }
        assertEquals(3,server.reads)
        assertEquals(4,cache.shelf(id).rows.size)
        shot("132-accounts")
        click(hasContentDescription("Back") and hasAnyAncestor(isDialog()))
        click(hasContentDescription("Back"))
        await{model.page==Page.CHAT}
        assertTrue(app.callsByDestination.drop(n).all{it.startsWith("backend.composio.dev/")})
        val before=app.callsByDestination.size
        val q="What did my email and calendar say about the bookshop?"
        ui.onNodeWithTag("letter").performTextReplacement(q)
        click(hasContentDescription("Send"))
        waitFor("Bookshop delivery")
        ui.onNodeWithTag("record-query").performTextReplacement("Bookshop")
        ui.onNodeWithTag("record-query").performImeAction()
        waitFor("4 results")
        Thread.sleep(550)
        shot("133-records")
        assertEquals(before,app.callsByDestination.size)
        for(title in listOf("Bookshop delivery","Bookshop delivery window")){
            ui.onNodeWithTag("record-results").performScrollToNode(hasText(title))
            tap(title)
        }
        tap("Review with Tally")
        waitFor("Ask with 2 records")
        shot("134-preview")
        assertEquals(before,app.callsByDestination.size)
        tap("Ask with 2 records")
        await{!model.sending && model.book?.letters?.lastOrNull()?.answer!=null}
        assertEquals(listOf("api.refuseless.com/v1/chat/completions"),app.callsByDestination.drop(before))
        assertTrue(app.lastBody.contains("bring the shelves"))
        assertTrue(app.lastBody.contains("North entrance"))
        assertFalse(app.lastBody.contains("ca_gmail"))
        assertFalse(app.lastBody.contains("test-connector"))
        assertFalse(app.lastBody.contains("van rental"))
        assertFalse(app.lastBody.contains("opening checklist"))
        val item=db.load(id).letters.single()
        assertEquals(q,item.user)
        assertEquals(2,item.recordRefs.split('|').size)
        assertEquals(model.seed,db.load(id).prompt)
        waitFor("My sources · 2")
        shot("135-sourced")
        tap("My sources · 2")
        waitFor("Bookshop delivery window")
        shot("136-receipt")
        click(hasContentDescription("Back") and hasAnyAncestor(isDialog()))
        val who=cache.shelf(id).owner!!
        cache.forget(who)
        tap("My sources · 2")
        waitFor("Changed or no longer saved")
        assertTrue(db.checkChain()>0)
    }
}
