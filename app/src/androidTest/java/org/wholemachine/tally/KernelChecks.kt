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
        for(value in listOf("Private note","test-browser","live-secret","socket-secret","/shop","api.onkernel.com","kernel.sh")){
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
        val site=kernelSite("https://example.org/shop")!!
        sessions.reserve(lease)
        api.create(lease,site,listOf("example.org"))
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
        assertEquals("This browser has expired. End the session and start again.",
            assertThrows(RequestIssue::class.java){api.view(lease,false)}.human)
        api.delete(lease)
        assertEquals(1,server.missing)
        server.dropAllowlist=true
        val unconfirmed=BrowserLease(id,until=System.currentTimeMillis()+60000)
        assertThrows(RequestIssue::class.java){api.create(unconfirmed,site,listOf("example.org"))}
        api.delete(unconfirmed)
        assertEquals(2,server.closed)
        sessions.change(id,"")
        assertNull(sessions.key(id))
    }
}
// Answers with the shapes api.onkernel.com returned on 2026-12-17 (see KernelBrowser.kt), secrets
// replaced by markers. A deleted or unknown browser answers 404 on every path, as the service does.
class KernelServer {
    @Volatile var started=0
    @Volatile var closed=0
    @Volatile var missing=0
    @Volatile var scope=""
    @Volatile var rejectDelete=false
    @Volatile var badScope=false
    @Volatile var badHost=false
    @Volatile var dropAllowlist=false
    private val live=java.util.concurrent.CopyOnWriteArraySet<String>()
    private val node="prod-jfk-fixture-1.kernel.sh"
    fun answer(r:Request):Response{
        check(r.header("Authorization")=="Bearer test-browser" && r.url.host=="api.onkernel.com" && r.url.isHttps)
        val body=r.body?.takeIf{it.contentLength()>0L}?.let{
            val b=Buffer()
            it.writeTo(b)
            Json.parseToJsonElement(b.readUtf8()).jsonObject
        }
        val path=r.url.pathSegments
        check(path.first()=="browsers")
        val target=path.getOrNull(1)
        val action=path.drop(2).joinToString("/")
        var status=200
        val data=when{
            target==null->{
                check(r.method=="POST" && body!!.word("timeout_seconds")=="120" && body.word("start_url")=="https://example.org/shop")
                check(body.child("network")["allowed_hosts"].toString()=="""["example.org"]""")
                check(body.word("headless")=="false" && body.word("start_replay")=="false" && "profile" !in body)
                val name=body.word("name")
                started++;live.add(name)
                val network=if(dropAllowlist)"" else ""","network":{"allowed_hosts":${body.child("network")["allowed_hosts"]}}"""
                """{"base_url":"https://$node/browser/kernel","browser_live_view_url":"https://$node/browser/live/live-secret","captcha_solver":{"enabled":false},"cdp_ws_url":"wss://$node/browser/cdp?jwt=socket-secret","challenge_handling":{"enabled":false},"created_at":"2026-12-17T07:09:57.176745129Z","gpu":false,"headless":false,"kiosk_mode":false,"location":{"locale":"en-US","locale_source":"default","timezone":"America/New_York","timezone_source":"default"},"memory":"8GiB","name":"$name"$network,"platform":{"os":"linux"},"proxy":{"mode":"direct"},"region":"us-east","session_id":"q0fixture0session0000one","start_url":"https://example.org/shop","stealth":false,"timeout_seconds":120,"webdriver_ws_url":"wss://$node/browser/webdriver/session?jwt=socket-secret"}"""
            }
            target !in live->{
                if(r.method=="DELETE")missing++
                status=404
                """{"code":"not_found","message":"browser not found"}"""
            }
            action=="live_view"->{
                check(r.method=="POST")
                scope=body!!.word("scope")
                check(scope in setOf("read","control") && body.word("ttl_seconds").toLong() in 1..180)
                val sent=if(badScope)"read" else scope
                """{"expires_at":"2026-12-17T07:10:57Z","scope":"$sent","url":"https://$node/browser/live?jwt=live-secret"}"""
            }
            action=="playwright/execute"->{
                check(r.method=="POST" && body!!.word("code")==PAGE_READER && body.word("timeout_sec")=="24")
                val host=if(badHost)"another.example" else "example.org"
                """{"result":{"host":"$host","text":"The shop closes at midnight.\nPrivate note"},"success":true,"tab":{"created":false,"target_id":"9A539B3E82FFEE1B04C0127501184FBD"}}"""
            }
            action.isEmpty() && r.method=="DELETE"->{
                if(rejectDelete){status=503;"""{"code":"unavailable","message":"simulated outage"}"""}
                else{live.remove(target);closed++;status=204;""}
            }
            else->error("Unexpected browser path")
        }
        return Response.Builder().request(r).protocol(Protocol.HTTP_1_1).message("fixture").code(status)
            .body(data.toResponseBody("application/json".toMediaType())).build()
    }
}
