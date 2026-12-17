package org.wholemachine.tally

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

// The chat model's drafted script. Fixtures serves it for the workshop prompt.
const val WORKSHOP_DRAFT="""{"plan":"Read the runs, report the fastest day and save a bar chart.","code":"import os\nimport pandas as pd\nimport matplotlib.pyplot as plt\nos.makedirs('/home/user/out', exist_ok=True)\nruns = pd.read_csv('/home/user/input/input.txt')\nbest = runs.loc[runs.minutes.idxmin()]\nprint(f'Fastest day: {best.day} ({best.minutes} min)')\nruns.plot.bar(x='day', y='minutes')\nplt.savefig('/home/user/out/chart.png')\nplt.close()","files":["chart.png"]}"""

@RunWith(AndroidJUnit4::class)
class WorkshopChecks {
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
    fun prepare(model:HomeModel):String{
        app.switches.save(emptySet())
        db.configure("typed","0");db.configure("speak","0")
        val id=db.settings(null,model.seed,"test-chat","Tally")
        app.changed()
        await{model.book?.id==id && model.page==Page.CHAT && app.visibleChat==id}
        return id
    }
    @After fun reset(){
        app.e2bServer=null
        app.switches.save(emptySet())
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }
    @Test fun draftRunAndEnd(){
        val model=vm
        val id=prepare(model)
        val server=E2bServer()
        app.e2bServer=server
        val before=app.callsByDestination.size
        ui.onNodeWithTag("letter").performTextReplacement("Use the workshop to chart my running times")
        visible("Open the workshop")
        click(hasContentDescription("Send"))
        visible("Save E2B key")
        val desk=bench
        assertEquals(Page.WORKSHOP,model.page)
        assertEquals("chart my running times",desk.task)
        assertEquals("",model.draft)
        ui.onNodeWithTag("e2b-key").performTextReplacement("e2b_fixture")
        tap("Save E2B key")
        visible("E2B · Key saved")
        ui.onNodeWithTag("workshop-input").performTextReplacement("day,minutes\nMon,31\nTue,29")
        tap("Draft code")
        await{desk.code.contains("plt.savefig")}
        assertTrue(app.workshopRequest.contains("chart my running times") && app.workshopRequest.contains("Tue,29"))
        assertFalse(app.workshopRequest.contains("e2b_fixture"))
        assertEquals(listOf("chart.png"),desk.expected)
        assertEquals(0,server.created)
        tap("Review and run")
        visible("Run in a temporary computer?")
        tap("Cancel")
        assertEquals(0,server.created)
        tap("Review and run")
        tap("Run")
        await{desk.finished}
        visible("Fastest day: Tue")
        visible("Save to phone")
        assertEquals(1,server.created);assertEquals(1,server.executed);assertEquals(1,server.listed);assertEquals(1,server.fetched)
        assertTrue(server.uploaded.contains("Tue,29"))
        assertEquals(desk.code,server.ran)
        // The saved chart came back, checked. The duplicate inline figure was dropped.
        assertEquals(listOf("chart.png"),desk.files.map{it.name})
        assertArrayEquals(server.chart,desk.files.single().data)
        assertEquals(server.id,WorkshopSessions(app).pending(id)?.box)
        assertTrue(desk.share.contains("Fastest day: Tue"))
        assertFalse(desk.share.contains("envd-fixture-secret"))
        tap("End session")
        await{server.killed==1 && WorkshopSessions(app).pending(id)==null && desk.lease==null && desk.idle}
        visible("Session ended.")
        assertTrue(db.load(id).letters.isEmpty())
        val paths=app.callsByDestination.drop(before)
        assertEquals(1,paths.count{it.startsWith("api.refuseless.com/")})
        assertEquals(listOf("api.e2b.app/v2/sandboxes","sandbox.e2b.app/files","sandbox.e2b.app/execute",
            "sandbox.e2b.app/filesystem.Filesystem/ListDir","sandbox.e2b.app/files","api.e2b.app/sandboxes/"+server.id),
            paths.filter{"e2b.app" in it})
        assertEquals("e2b_fixture",WorkshopSessions(app).key(id))
        assertNull(WorkshopSessions(app).key("unrelated"))
    }
    @Test fun askAboutTheOutput(){
        val model=vm
        val id=prepare(model)
        val server=E2bServer()
        app.e2bServer=server
        WorkshopSessions(app).change(id,"e2b_fixture")
        ui.runOnIdle{model.openWorkshop(null)}
        visible("E2B · Key saved")
        ui.onNodeWithTag("workshop-code").performTextReplacement("print('Fastest day: Tue')")
        tap("Review and run")
        tap("Run")
        await{bench.finished}
        assertEquals("",server.uploaded)
        ui.onNodeWithTag("workshop-question").performTextReplacement("Was Tuesday my best day?")
        tap("Ask Tally about this")
        visible("Close and ask?")
        assertTrue(db.load(id).letters.isEmpty())
        tap("Close and ask")
        await{model.page==Page.CHAT && !model.sending && model.book?.letters?.lastOrNull()?.answer!=null}
        assertEquals(1,server.killed)
        assertNull(WorkshopSessions(app).pending(id))
        val turn=db.load(id).letters.single()
        assertEquals("Was Tuesday my best day?",turn.user)
        assertTrue(turn.browserTurn)
        assertEquals("",turn.webRefs)
        assertTrue(app.lastBody.contains("Fastest day: Tue") && app.lastBody.contains("temporary E2B computer"))
        for(value in listOf("envd-fixture-secret","e2b_fixture",server.id,"sandbox.e2b.app"))assertFalse(value,app.lastBody.contains(value))
    }
}

// Answers with the shapes observed live on 2026-12-17 (see the notes in Workshop.kt).
// guide=true gives a clean run with a readable chart, for the phone guide's screenshots (GuideShots).
class E2bServer(private val guide:Boolean=false) {
    @Volatile var created=0
    @Volatile var killed=0
    @Volatile var executed=0
    @Volatile var cleared=0
    @Volatile var listed=0
    @Volatile var fetched=0
    @Volatile var uploaded=""
    @Volatile var ran=""
    // /home/user/out: a run of the drafted script saves chart.png there, and Run again empties it first.
    @Volatile var charted=false
    val id="iwfixture7sandbox2b4q"
    val chart:ByteArray by lazy{
        val bmp=if(guide)guideChart() else Bitmap.createBitmap(64,48,Bitmap.Config.ARGB_8888)
        if(!guide)bmp.eraseColor(android.graphics.Color.rgb(20,62,53))
        val out=java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG,100,out)
        bmp.recycle()
        out.toByteArray()
    }
    private fun text(r:Request)=Buffer().also{r.body!!.writeTo(it)}.readUtf8()
    fun answer(r:Request):Response{
        check(r.url.isHttps && r.url.port==443)
        var status=200
        var type:String?="application/json"
        var bytes:ByteArray?=null
        val body=when(r.url.host){
            "api.e2b.app"->{
                check(r.header("X-API-Key")=="e2b_fixture" && r.header("X-Access-Token")==null)
                when{
                    r.method=="POST" && r.url.encodedPath=="/v2/sandboxes"->{
                        val o=Json.parseToJsonElement(text(r)).jsonObject
                        check(o.word("templateID")=="code-interpreter-v1" && o.word("timeout")=="300")
                        check(o.word("autoPause")=="false" && o.word("allow_internet_access")=="false" && o.size==4)
                        created++;status=201
                        """{"alias":"code-interpreter-v1","clientID":"6532622b","cpuCount":2,"envdAccessToken":"envd-fixture-secret","envdVersion":"0.11.1","memoryMB":2048,"sandboxID":"$id","templateID":"nlhz8vlwyupq845jsdg9"}"""
                    }
                    r.method=="DELETE" && r.url.encodedPath=="/sandboxes/$id"->{
                        if(killed>0){
                            status=404
                            """{"code":404,"message":"Sandbox \"$id\" doesn't exist or you don't have access to it"}"""
                        }else{killed++;status=204;type=null;""}
                    }
                    else->error("Unexpected E2B call "+r.method+" "+r.url.encodedPath)
                }
            }
            "sandbox.e2b.app"->{
                check(r.header("E2b-Sandbox-Id")==id && r.header("X-Access-Token")=="envd-fixture-secret" && r.header("X-API-Key")==null)
                val port=r.header("E2b-Sandbox-Port")
                when(r.url.encodedPath){
                    "/files"->{
                        check(port=="49983" && r.url.queryParameter("username")=="user")
                        val path=r.url.queryParameter("path")
                        if(r.method=="POST"){
                            check(path=="/home/user/input/input.txt" && r.body?.contentType()?.type=="multipart")
                            uploaded=text(r)
                            type="text/plain; charset=utf-8"
                            """[{"name":"input.txt","path":"/home/user/input/input.txt","type":"file"}]"""
                        }else{
                            check(r.method=="GET" && path=="/home/user/out/chart.png")
                            fetched++;type="image/png";bytes=chart
                            ""
                        }
                    }
                    "/execute"->{
                        check(port=="49999" && r.method=="POST")
                        val o=Json.parseToJsonElement(text(r)).jsonObject
                        check(o["context_id"]==JsonNull && o["language"]==JsonNull && o["env_vars"]==JsonNull)
                        type=null
                        val code=o.word("code")
                        val figure=java.util.Base64.getEncoder().encodeToString(chart)
                        // Run again first empties the input and output folders in a separate small run.
                        val clearing="rmtree('/home/user/out'" in code
                        if(clearing){check("rmtree('/home/user/input'" in code);cleared++;charted=false}
                        else{ran=code;executed++;if("/home/user/out/chart.png" in code)charted=true}
                        if(clearing)listOf("""{"type": "number_of_executions", "execution_count": ${executed+cleared}}""",
                            """{"type": "end_of_execution"}""").joinToString("\n")+"\n"
                        else if(guide)listOf("""{"type": "number_of_executions", "execution_count": $executed}""",
                            """{"type": "stdout", "text": "Fastest day: Tue (29 min)\nSlowest day: Fri (34 min)\n", "timestamp": "2026-12-17T06:52:52.518461+00:00"}""",
                            """{"type": "result", "text": "<Figure size 640x480 with 1 Axes>", "png": "$figure", "extra": {}, "is_main_result": false}""",
                            """{"type": "end_of_execution"}""").joinToString("\n")+"\n"
                        else listOf("""{"type": "number_of_executions", "execution_count": $executed}""",
                            """{"type": "stdout", "text": "Fastest day: Tue (29 min)\n", "timestamp": "2026-12-17T06:52:52.518461+00:00"}""",
                            """{"type": "result", "text": "<PIL.Image.Image image mode=RGBA size=640x480>", "png": "$figure", "extra": {}, "is_main_result": false}""",
                            """{"type": "keepalive"}""",
                            """{"type": "stderr", "text": "a warning line\n", "timestamp": "2026-12-17T06:53:12.818816+00:00"}""",
                            """{"type": "result", "text": "np.int64(93)", "extra": {}, "is_main_result": true}""",
                            """{"type": "end_of_execution"}""").joinToString("\n")+"\n"
                    }
                    "/filesystem.Filesystem/ListDir"->{
                        check(port=="49983" && r.method=="POST" && r.header("Connect-Protocol-Version")=="1" && r.header("Authorization")=="Basic dXNlcjo=")
                        check(Json.parseToJsonElement(text(r)).jsonObject.word("path")=="/home/user/out")
                        listed++
                        // Nothing saved yet, or emptied by Run again: the folder is missing, as observed live.
                        if(!charted){status=404;"""{"code":"not_found","message":"path not found"}"""}
                        else """{"entries":[{"name":"chart.png","type":"FILE_TYPE_FILE","path":"/home/user/out/chart.png","size":"${chart.size}","mode":420,"permissions":"-rw-r--r--","owner":"root","group":"root","modifiedTime":"2026-12-17T06:52:52.528553155Z"},{"name":"cache","type":"FILE_TYPE_DIRECTORY","path":"/home/user/out/cache","permissions":"drwxr-xr-x"}]}"""
                    }
                    else->error("Unexpected sandbox path "+r.url.encodedPath)
                }
            }
            else->error("Unexpected E2B host")
        }
        val payload=bytes?.toResponseBody(type?.toMediaType()) ?: body.toResponseBody(type?.toMediaType())
        return Response.Builder().request(r).protocol(Protocol.HTTP_1_1).message("fixture").code(status).body(payload).build()
    }
}
