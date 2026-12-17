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
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

// Workshop results and the monthly limit with the E2B fixture from WorkshopChecks: draft, run and keep
// a result, check the kept chart against provenance.json, count the session, export the .zip, open the
// result, run it again (prefilled, nothing runs) and ask Tally about it; then refuse a run once the
// month is used up.
@RunWith(AndroidJUnit4::class)
class ResultsChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    val db=app.tape
    val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    val bench get()=ui.runOnIdle{ViewModelProvider(ui.activity)[WorkshopModel::class.java]}
    fun await(f:()->Boolean)=ui.waitUntil(30000L){f()}
    fun visible(label:String){await{ui.onAllNodesWithText(label,substring=true).fetchSemanticsNodes().isNotEmpty()}}
    fun click(m:SemanticsMatcher){
        await{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }
    fun tap(s:String)=click(hasText(s))
    fun JsonObject.text(vararg path:String):String{
        var o=this
        for(k in path.dropLast(1))o=o[k]!!.jsonObject
        return o[path.last()]!!.jsonPrimitive.content
    }
    // The phone-wide state this class touches: the month's sessions, its limit and kept results.
    fun clean(){
        val w=db.writableDatabase
        resultsReady(w)
        w.execSQL("DELETE FROM workshop_time")
        w.execSQL("DELETE FROM results")
        db.configure(MONTH_KEY,"0")
        File(app.filesDir,RESULTS_DIR).deleteRecursively()
    }
    fun prepare(model:HomeModel):String{
        app.switches.save(emptySet())
        db.configure("typed","0");db.configure("speak","0")
        clean()
        val id=db.settings(null,model.seed,"test-chat","Tally")
        app.changed()
        await{model.book?.id==id && model.page==Page.CHAT && app.visibleChat==id}
        return id
    }
    @After fun reset(){
        app.e2bServer=null
        clean()
        app.switches.save(emptySet())
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }

    @Test fun keepCheckExportAndRunAgain(){
        val model=vm
        val id=prepare(model)
        val server=E2bServer()
        app.e2bServer=server
        WorkshopSessions(app).change(id,"e2b_fixture")
        ui.runOnIdle{model.openWorkshop(null)}
        visible("E2B · Key saved")
        val desk=bench
        ui.onNodeWithTag("workshop-task").performTextReplacement("chart my running times")
        ui.onNodeWithTag("workshop-input").performTextReplacement("day,minutes\nMon,31\nTue,29")
        tap("Draft code")
        await{desk.code.contains("plt.savefig") && desk.idle}
        tap("Review and run")
        tap("Run")
        await{desk.finished && desk.idle}
        tap("Keep this result")
        await{desk.kept.isNotEmpty()}
        visible("Kept · Library")
        val rid=desk.kept

        // The chart sits in app storage and its SHA-256 matches provenance.json beside it.
        val dir=File(app.filesDir,"$RESULTS_DIR/$rid")
        val written=File(dir,"provenance.json").readText()
        val prov=Json.parseToJsonElement(written).jsonObject
        val chart=prov["files"]!!.jsonArray.map{it.jsonObject}.single{it.text("name")=="chart.png"}
        val copy=File(dir,chart.text("path"))
        assertEquals("files/chart.png",chart.text("path"))
        assertEquals(chart.text("sha256"),sha256Hex(copy.readBytes()))
        assertEquals(sha256Hex(server.chart),chart.text("sha256"))
        assertEquals(server.chart.size.toLong(),chart["size"]!!.jsonPrimitive.long)
        assertEquals("passed",chart.text("check"))
        assertEquals("image/png",chart.text("type"))
        assertEquals("chart my running times",prov.text("task"))
        assertEquals(sha256Hex(server.ran.toByteArray()),prov.text("code","sha256"))
        assertEquals("drafted",prov.text("code","origin"))
        assertEquals("Refuseless",prov.text("code","provider"))
        assertEquals(MODEL,prov.text("code","model"))
        assertEquals("false",prov.text("code","editedAfterDraft"))
        assertEquals("input.txt",prov.text("input","name"))
        assertEquals(sha256Hex("day,minutes\nMon,31\nTue,29".toByteArray()),prov.text("input","sha256"))
        assertEquals(E2B_TEMPLATE,prov.text("computer","template"))
        assertEquals("5",prov.text("computer","sessionLimitMinutes"))
        for(secret in listOf("envd-fixture-secret","e2b_fixture",server.id))assertFalse(secret,written.contains(secret))

        // The session counts from its start to the confirmed kill, within its 5 minutes.
        tap("End session")
        await{server.killed==1 && desk.lease==null && desk.idle}
        db.readableDatabase.rawQuery("SELECT used_s,limit_s FROM workshop_time",null).use{c->
            assertTrue(c.moveToFirst() && c.count==1 && !c.isNull(0))
            assertTrue(c.getLong(0).toString(),c.getLong(0) in 0L..300L)
            assertEquals(300L,c.getLong(1))
        }

        // One .zip with the code, the input, the output, the chart and provenance.json.
        val zip=File(app.cacheDir,"results-check-$rid.zip")
        assertEquals(0,zip.outputStream().use{ResultStore(app).export(rid,it)})
        ZipFile(zip).use{z->
            assertEquals(listOf("code.py","input/input.txt","output.txt","files/chart.png","provenance.json"),z.entries().toList().map{it.name})
            fun bytes(name:String)=z.getInputStream(z.getEntry(name)).use{it.readBytes()}
            assertEquals(server.ran,bytes("code.py").decodeToString())
            assertEquals("day,minutes\nMon,31\nTue,29",bytes("input/input.txt").decodeToString())
            assertArrayEquals(server.chart,bytes("files/chart.png"))
            val out=bytes("output.txt")
            assertTrue(out.decodeToString().contains("Fastest day: Tue"))
            assertEquals(prov.text("output","sha256"),sha256Hex(out))
            assertEquals(written,bytes("provenance.json").decodeToString())
        }
        zip.delete()

        // Library → Workshop results: open it, read where it came from, run it again.
        ui.runOnIdle{model.closePage()}
        await{model.page==Page.CHAT}
        ui.runOnIdle{model.page=Page.RESULTS}
        visible("1 file")
        tap("chart my running times")
        visible("Where it came from")
        visible("The code was drafted by Refuseless")
        visible("1 file came back and passed its type check.")
        tap("Run again")
        await{model.page==Page.WORKSHOP && desk.code==server.ran && desk.task=="chart my running times" &&
            desk.input=="day,minutes\nMon,31\nTue,29"}
        visible("E2B · Key saved")
        assertEquals(1,server.created)
        assertTrue(db.load(id).letters.isEmpty())

        // Ask Tally about it: one line of provenance and the saved output, through the workshop's quote path.
        ui.runOnIdle{model.closePage()}
        await{model.page==Page.CHAT}
        ui.runOnIdle{model.page=Page.RESULTS}
        tap("chart my running times")
        tap("Ask Tally about this")
        visible("Output to share")
        ui.onNodeWithTag("result-question").performTextReplacement("Was Tuesday my best day?")
        tap("Ask")
        await{model.page==Page.CHAT && !model.sending && model.book?.letters?.lastOrNull()?.answer!=null}
        val turn=db.load(id).letters.single()
        assertEquals("Was Tuesday my best day?",turn.user)
        assertTrue(turn.browserTurn)
        assertTrue(app.lastBody.contains("Kept workshop result from") && app.lastBody.contains("Fastest day: Tue"))
        for(value in listOf("envd-fixture-secret","e2b_fixture",server.id))assertFalse(value,app.lastBody.contains(value))
        assertEquals(1,server.created)
    }

    // Run again in the same session empties /home/user/input and /home/user/out first, so the first run's
    // chart and input can't pass for the second run's, on the page or in a kept result.
    @Test fun runAgainKeepsOnlyItsOwnFiles(){
        val model=vm
        val id=prepare(model)
        val server=E2bServer()
        app.e2bServer=server
        WorkshopSessions(app).change(id,"e2b_fixture")
        ui.runOnIdle{model.openWorkshop(null)}
        visible("E2B · Key saved")
        val desk=bench
        ui.onNodeWithTag("workshop-task").performTextReplacement("chart my running times")
        ui.onNodeWithTag("workshop-input").performTextReplacement("day,minutes\nMon,31\nTue,29")
        tap("Draft code")
        await{desk.code.contains("plt.savefig") && desk.idle}
        tap("Review and run")
        tap("Run")
        await{desk.finished && desk.idle}
        assertEquals(listOf("chart.png"),desk.files.map{it.name})
        val before=app.callsByDestination.size
        // The second run has no input and saves nothing.
        ui.onNodeWithTag("workshop-input").performTextReplacement("")
        ui.onNodeWithTag("workshop-code").performTextReplacement("print('Second look')")
        tap("Run again")
        await{server.executed==2 && desk.finished && desk.idle}
        assertEquals(1,server.cleared)
        assertEquals("print('Second look')",server.ran)
        // Cleared first, then the run and the listing. No upload, and no chart to fetch again.
        assertEquals(listOf("sandbox.e2b.app/execute","sandbox.e2b.app/execute","sandbox.e2b.app/filesystem.Filesystem/ListDir"),
            app.callsByDestination.drop(before).filter{"e2b.app" in it})
        assertEquals(1,server.fetched)
        assertFalse(desk.files.any{it.name=="chart.png"})
        tap("Keep this result")
        await{desk.kept.isNotEmpty()}
        val prov=Json.parseToJsonElement(File(app.filesDir,"$RESULTS_DIR/${desk.kept}/provenance.json").readText()).jsonObject
        assertFalse(prov["files"]!!.jsonArray.any{it.jsonObject.text("name")=="chart.png"})
        assertEquals(JsonNull,prov["input"])
        assertEquals(sha256Hex("print('Second look')".toByteArray()),prov.text("code","sha256"))
        tap("End session")
        await{server.killed==1 && desk.lease==null && desk.idle}
        assertEquals(1,server.created)
    }

    @Test fun monthlyLimitRefusesARun(){
        val model=vm
        val id=prepare(model)
        val server=E2bServer()
        app.e2bServer=server
        WorkshopSessions(app).change(id,"e2b_fixture")
        ui.runOnIdle{model.openWorkshop(null)}
        visible("E2B · Key saved")
        visible("Used this month: 0 minutes")
        tap("30 min")
        visible("Used this month: 0 of 30 minutes")
        assertEquals("30",db.setting(MONTH_KEY))
        // Earlier sessions on this phone used 26 minutes this month.
        val now=System.currentTimeMillis()
        db.writableDatabase.execSQL("INSERT INTO workshop_time(lease,month,started,limit_s,used_s) VALUES(?,?,?,?,?)",
            arrayOf<Any>(UUID.randomUUID().toString(),monthKey(now),now-3_600_000L,1560L,1560L))
        ui.onNodeWithTag("workshop-code").performTextReplacement("print('Fastest day: Tue')")
        tap("Review and run")
        visible("Only 4 minutes left of this month’s workshop limit, fewer than the 5-minute session limit.")
        visible("Used this month: 26 of 30 minutes")
        assertTrue(ui.onAllNodesWithText("Run in a temporary computer?").fetchSemanticsNodes().isEmpty())
        assertEquals(0,server.created)
        assertNull(WorkshopSessions(app).pending(id))
        // The same rule holds below the page.
        val refused=assertThrows(RequestIssue::class.java){
            WorkshopSessions(app).reserve(WorkshopLease(id,until=System.currentTimeMillis()+5*60_000L))
        }
        assertTrue(refused.human,refused.human.contains("monthly limit"))
        assertNull(WorkshopSessions(app).pending(id))
        // A 2-minute session still fits in the 4 minutes left.
        tap("2 min")
        tap("Review and run")
        visible("Run in a temporary computer?")
        visible("Used this month: 26 of 30 minutes.")
        tap("Cancel")
        assertEquals(0,server.created)
        assertEquals("",bench.warning)
    }
}
