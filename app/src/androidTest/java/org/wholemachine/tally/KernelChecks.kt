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
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

@RunWith(AndroidJUnit4::class)
class KernelChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    val db=app.tape
    val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    fun await(f:()->Boolean)=ui.waitUntil(30000L){f()}
    fun visible(label:String){await{ui.onAllNodesWithText(label,substring=true).fetchSemanticsNodes().isNotEmpty()}}
    fun click(m:SemanticsMatcher){
        await{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }
    fun tap(s:String)=click(hasText(s))
    fun icon(s:String)=click(hasContentDescription(s))
    fun shot(s:String){
        ui.waitForIdle();Thread.sleep(660)
        val bmp=ins.uiAutomation.takeScreenshot()?:return
        File(app.filesDir,"$s.png").outputStream().use{bmp.compress(Bitmap.CompressFormat.PNG,100,it)}
        bmp.recycle()
    }
    fun prepare(model:HomeModel):String{
        app.switches.save(emptySet())
        db.configure("typed","0");db.configure("speak","0")
        val id=db.settings(null,model.seed,"test-chat","Tally")
        app.changed()
        await{model.book?.id==id && model.page==Page.CHAT && app.visibleChat==id}
        return id
    }
    @After fun reset(){
        app.stopService(android.content.Intent(app,VoiceService::class.java))
        app.voiceWords=null;app.fixture=null
        app.kernelServer=null
        app.switches.save(emptySet())
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }
    @Test fun approveReviewAndSend(){
        val model=vm
        val id=prepare(model)
        val server=KernelServer()
        app.kernelServer=server
        val before=app.callsByDestination.size
        ui.onNodeWithTag("letter").performTextReplacement("Open https://example.org/shop in Kernel")
        icon("Send")
        visible("Save Kernel key")
        ui.onNodeWithTag("kernel-key").performTextReplacement("test-browser")
        tap("Save Kernel key")
        visible("Kernel · Key saved")
        shot("151-browser")
        tap("Review destination")
        visible("Start browser?")
        shot("152-destination")
        tap("Cancel")
        assertEquals(before,app.callsByDestination.size)
        tap("Review destination");tap("Start browser")
        visible("Read page text")
        assertEquals(1,server.started)
        shot("153-controls")
        tap("Read page text")
        visible("Private note")
        assertTrue(db.load(id).letters.isEmpty())
        ui.onNodeWithTag("browser-passage").performTextReplacement("The shop closes at midnight.")
        ui.onNodeWithTag("browser-question").performTextReplacement("How late can I visit?")
        ui.onNodeWithText("Ask Tally about this").performScrollTo()
        tap("Ask Tally about this")
        visible("Close and ask?")
        shot("154-approve")
        assertTrue(db.load(id).letters.isEmpty())
        tap("Close and ask")
        await{model.page==Page.CHAT && !model.sending && model.book?.letters?.lastOrNull()?.answer!=null}
        val paths=app.callsByDestination.drop(before)
        assertEquals(4,paths.size)
        assertTrue(paths.last().startsWith("api.refuseless.com/"))
        assertEquals(1,server.closed)
        val turn=db.load(id).letters.single()
        assertTrue(turn.browserTurn)
        assertEquals("https://example.org/",references(turn.webRefs).single().url)
        assertNull(app.browsers.pending(id))
        assertTrue(app.lastBody.contains("midnight"))
        for(value in listOf("Private note","test-browser","live-secret","socket-secret","/shop","api.onkernel.com")){
            assertFalse(value,app.lastBody.contains(value))
            assertFalse(value,turn.webRefs.contains(value))
        }
        assertEquals("test-browser",app.browsers.key(id))
        assertNull(app.browsers.key("unrelated"))
        assertTrue(db.checkChain()>0)
        shot("155-answered")
    }
    @Test fun controlScopeAndCleanup(){
        val id=prepare(vm)
        val server=KernelServer()
        app.kernelServer=server
        val sessions=app.browsers
        sessions.change(id,"test-browser")
        val lease=BrowserLease(id,until=System.currentTimeMillis()+60000)
        val api=KernelApi(app.client,"test-browser")
        sessions.reserve(lease)
        api.create(lease,kernelSite("https://example.org/shop")!!,listOf("example.org"))
        assertTrue(safeViewer(api.view(lease,false)))
        assertEquals("read",server.scope)
        assertTrue(safeViewer(api.view(lease,true)))
        assertEquals("control",server.scope)
        server.badScope=true
        assertThrows(RequestIssue::class.java){api.view(lease,true)}
        server.badHost=true
        assertThrows(RequestIssue::class.java){api.read(lease,listOf("example.org"))}
        server.rejectDelete=true
        assertFalse(sessions.close(lease))
        assertNotNull(sessions.pending(id))
        assertThrows(IllegalArgumentException::class.java){sessions.change(id,"test-other")}
        server.rejectDelete=false
        app.switches.save(setOf(Module.BROWSER.name))
        assertTrue(sessions.close(lease))
        assertNull(sessions.pending(id))
        assertTrue(sessions.close(lease))
        assertEquals(1,server.closed)
        sessions.change(id,"")
        assertNull(sessions.key(id))
    }
}
class KernelServer {
    @Volatile var started=0
    @Volatile var closed=0
    @Volatile var name=""
    @Volatile var scope=""
    @Volatile var rejectDelete=false
    @Volatile var badScope=false
    @Volatile var badHost=false
    fun answer(r:Request):Response{
        check(r.header("Authorization")=="Bearer test-browser" && r.url.host=="api.onkernel.com" && r.url.isHttps)
        val body=r.body?.takeIf{it.contentLength()>0L}?.let{
            val b=Buffer()
            it.writeTo(b)
            Json.parseToJsonElement(b.readUtf8()).jsonObject
        }
        var status=200
        val data=when(r.url.encodedPath){
            "/browsers"->{
                check(r.method=="POST" && body!!.word("timeout_seconds")=="120" && body.word("start_url")=="https://example.org/shop")
                check(body.child("network")["allowed_hosts"].toString()=="""["example.org"]""")
                check(body.word("start_replay")=="false" && "profile" !in body)
                started++;name=body.word("name")
                """{"name":"$name","session_id":"fixture-one","browser_live_view_url":"live-secret","cdp_ws_url":"socket-secret"}"""
            }
            "/browsers/$name/live_view"->{
                scope=body!!.word("scope")
                check(body.word("ttl_seconds").toLong() in 1..180)
                val sent=if(badScope)"read" else scope
                """{"scope":"$sent","url":"https://proxy.test.onkernel.com:8443/browser/live?jwt=live-secret"}"""
            }
            "/browsers/$name/playwright/execute"->{
                check(body!!.word("code")==PAGE_READER)
                val host=if(badHost)"another.example" else "example.org"
                """{"success":true,"result":{"host":"$host","text":"The shop closes at midnight.\nPrivate note"},"stdout":"OMIT"}"""
            }
            "/browsers/$name"->{
                check(r.method=="DELETE")
                if(rejectDelete)status=503 else {closed++;status=204}
                ""
            }
            else->error("Unexpected browser path")
        }
        return Response.Builder().request(r).protocol(Protocol.HTTP_1_1).message("fixture").code(status)
            .body(data.toResponseBody("application/json".toMediaType())).build()
    }
}
