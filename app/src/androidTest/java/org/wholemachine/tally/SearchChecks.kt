package org.wholemachine.tally

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.*
import java.util.concurrent.*
import java.io.File
import okhttp3.ResponseBody
import okhttp3.MediaType.Companion.toMediaType
import okio.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

class HeldStream(val mislabeled:Boolean=false,holdAnswer:Boolean=false,emphasis:Boolean=false):ResponseBody(){
    val allowAnswer=CountDownLatch(if(holdAnswer)1 else 0)
    val release=CountDownLatch(1)
    val first=if(emphasis)"*done*." else "The first thing I’d check is the date."
    val rest=if(emphasis)" **That’s it.**" else " A release date and a headline date can differ. [1]"
    @Volatile var sentLast=false
    private val stream=object:Source {
        var stage=0
        override fun timeout()=Timeout.NONE
        override fun close(){allowAnswer.countDown();release.countDown()}
        override fun read(sink:Buffer,byteCount:Long):Long{
            val msg=when(stage++){
                0->"""{"choices":[{"delta":{"reasoning_content":"PRIVATE"}}]}"""
                1->{
                    check(allowAnswer.await(22,TimeUnit.SECONDS))
                    """{"choices":[{"delta":{"content":"${first.take(1)}"}}]}"""
                }
                2->"""{"choices":[{"delta":{"content":"${first.drop(1).dropLast(2)}"}}]}"""
                3->"""{"choices":[{"delta":{"content":"${first.takeLast(2)}"}}]}"""
                4->{
                    check(release.await(22,TimeUnit.SECONDS))
                    sentLast=true
                    """{"choices":[{"delta":{"content":"$rest"},"finish_reason":"stop"}]}"""
                }
                5->"[DONE]"
                else->return -1
            }
            val packet="data: $msg\n\n"
            val n=packet.toByteArray().size
            check(n<=byteCount)
            sink.writeUtf8(packet)
            return n.toLong()
        }
    }.buffer()
    override fun contentLength()=-1L
    override fun contentType()=(if(mislabeled)"application/json" else "text/event-stream").toMediaType()
    override fun source()=stream
}
@RunWith(AndroidJUnit4::class)
class SearchChecks{
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    val db=app.tape
    val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    val prompt="Actually, search online and find news about the latest deep seek AI model."
    val historic="At what elapsed time did Apollo 13 report the problem?"
    fun await(f:()->Boolean)=ui.waitUntil(17000L){f()}
    fun tap(m:SemanticsMatcher){
        await{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onLast().performSemanticsAction(SemanticsActions.OnClick)
    }
    fun shot(name:String){
        ui.runOnIdle{androidx.core.view.WindowCompat.getInsetsController(ui.activity.window,ui.activity.window.decorView).hide(androidx.core.view.WindowInsetsCompat.Type.ime())}
        ui.waitForIdle();Thread.sleep(640)
        val bmp=ins.uiAutomation.takeScreenshot()?:return
        File(app.filesDir,"$name.png").outputStream().use{bmp.compress(Bitmap.CompressFormat.PNG,100,it)}
        bmp.recycle()
    }
    fun prepare(model:HomeModel,enabled:Boolean=true,typed:Boolean=false):String{
        app.switches.save(emptySet())
        app.phrases.clear()
        db.configure("typed",if(typed)"1" else "0")
        db.configure("interrupt","0")
        db.setServiceKey("deepgram","test-voice")
        db.setServiceKey("jev","test-evaluator")
        val id=db.settings(null,model.seed,"test-chat","Tally")
        db.keepWebKey("deep-fixture")
        app.webPrefs().edit().putBoolean("search/"+id,enabled).putBoolean("auto/"+id,enabled)
            .putBoolean("judge/"+id,enabled).commit()
        app.changed()
        await{model.book?.id==id && model.page==Page.CHAT && app.visibleChat==id}
        return id
    }
    @After fun clean(){
        app.split?.allowAnswer?.countDown()
        app.split?.release?.countDown()
        app.split=null;app.denyWeb=false;app.webScore=.95;app.webDecision="search";app.webJudgeStatus=200
        app.voiceWords=null;app.fixture=null;app.webJudgeBody=""
        app.webPrefs().edit().clear().commit();app.switches.save(emptySet())
        app.stopService(android.content.Intent(app,VoiceService::class.java))
        db.configure("typed","0");db.configure("speak","0")
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }
    fun send(words:String){
        ui.onNodeWithTag("letter").performTextReplacement(words)
        tap(hasContentDescription("Send"))
    }
    @Test fun starsNeverReachSpeech(){
        val model=vm
        val id=prepare(model,enabled=false,typed=true)
        val held=HeldStream(emphasis=true)
        app.split=held
        send("Finished?")
        try{
            await{model.liveAudioStarted}
            await{ui.onAllNodesWithText("done.").fetchSemanticsNodes().isNotEmpty()}
            assertEquals(listOf("done."),app.phrases.toList())
            assertFalse(held.sentLast)
        }finally{held.release.countDown()}
        await{!model.sending && model.playing==null}
        await{ui.onAllNodesWithText("done. That’s it.").fetchSemanticsNodes().isNotEmpty()}
        assertEquals(held.first+held.rest,db.load(id).letters.single().answer)
        assertEquals(listOf("done.","That’s it."),app.phrases.toList())
        app.spokenAgain=""
        tap(hasContentDescription("Read with Deepgram"))
        await{app.spokenAgain.isNotBlank() && model.playing==null}
        assertEquals("done. That’s it.",app.spokenAgain)
    }
    @Test fun ordinaryChatStreamsOnlyTheAnswer(){
        val model=vm
        val id=prepare(model,enabled=false,typed=true)
        val held=HeldStream(holdAnswer=true)
        app.split=held
        val before=app.callsByDestination.size
        send("What would you check in a news story?")
        try{
            await{ui.onAllNodesWithText("Thinking").fetchSemanticsNodes().isNotEmpty()}
            assertTrue(model.reply.isEmpty())
            assertTrue(app.phrases.isEmpty())
            assertFalse(model.liveAudioStarted)
            assertNull(db.load(id).letters.single().answer)
            ui.onNodeWithText("PRIVATE",substring=true).assertDoesNotExist()
            held.allowAnswer.countDown()
            await{model.liveAudioStarted && model.reply==held.first}
            await{ui.onAllNodesWithText(held.first).fetchSemanticsNodes().isNotEmpty()}
            assertFalse(held.sentLast)
            assertEquals(listOf(held.first),app.phrases.toList())
        }finally{held.allowAnswer.countDown();held.release.countDown()}
        await{!model.sending && model.playing==null}
        assertEquals(held.first+held.rest,db.load(id).letters.single().answer)
        assertEquals(listOf("api.refuseless.com/v1/chat/completions"),app.callsByDestination.drop(before))
    }
    @Test fun directSearchSpeaksBeforeTheFinalPacket(){
        val model=vm
        val id=prepare(model,typed=true)
        db.begin(id,"old-"+id,"Can you search online?",false)
        db.finish(id,"old-"+id,true,"I can't. No browser on this end.")
        app.changed()
        await{model.book?.letters?.size==1}
        val held=HeldStream()
        val before=app.callsByDestination.size
        app.split=held
        send(prompt)
        try{
            await{model.liveAudioStarted && model.reply==held.first}
            await{ui.onAllNodesWithText(held.first).fetchSemanticsNodes().isNotEmpty()}
            assertTrue(model.sending)
            assertFalse(held.sentLast)
            assertNull(db.load(id).letters.last().answer)
            assertEquals(listOf(held.first),app.phrases.toList())
            assertEquals(listOf("api.deepseek.com/v1/tools/search","api.refuseless.com/v1/chat/completions"),app.callsByDestination.drop(before))
            val query=Json.parseToJsonElement(app.webRequest).jsonObject
            assertEquals("news about the latest DeepSeek AI model",query["query"]!!.jsonPrimitive.content)
            assertFalse(app.webRequest.contains("No browser"))
            assertTrue(app.lastBody.contains("completed a live web search"))
            assertTrue(app.lastBody.contains("Sample source"))
            assertTrue(app.lastBody.contains("2026-12-14"))
        }finally{held.release.countDown()}
        await{!model.sending && model.playing==null}
        val b=db.load(id)
        assertEquals(2,b.letters.size)
        assertEquals(model.seed,b.prompt)
        assertEquals(prompt,b.letters.last().user)
        assertEquals(held.first+held.rest,b.letters.last().answer)
        assertEquals("2026-12-14",references(b.letters.last().webRefs).single().date)
        assertEquals(listOf(held.first,spokenWeb(held.rest)),app.phrases.toList())
        assertTrue(db.checkChain()>0)
    }
    @Test fun handsFreeStreamsEvenWithWrongContentType(){
        val model=vm
        val id=prepare(model)
        db.configure("speak","1")
        app.switches.save(setOf(Module.SPOKEN_CHECK.name))
        app.voiceWords="Hey Tally, "+prompt
        val bytes=ins.context.assets.open("Z-Hey_Tallynow.wav").use{it.readBytes()}
        val buf=java.nio.ByteBuffer.wrap(bytes,44,bytes.size-44).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        app.fixture=ShortArray(buf.remaining()+8000).also{buf.get(it,8000,buf.remaining())}
        val held=HeldStream(mislabeled=true)
        val before=app.callsByDestination.size
        app.split=held
        try{
            ui.runOnIdle{ VoiceService.start(ui.activity,VoiceService.HOT) }
            ui.waitUntil(40000L){app.voice.value.answer==held.first && app.phrases.firstOrNull()==held.first}
            await{ui.onAllNodesWithText(held.first).fetchSemanticsNodes().isNotEmpty()}
            assertFalse(held.sentLast)
            assertEquals(listOf("api.deepseek.com/v1/tools/search","api.refuseless.com/v1/chat/completions"),app.callsByDestination.drop(before))
            assertTrue(app.webRequest.contains("news about the latest DeepSeek AI model"))
            assertTrue(app.lastBody.contains("Sample source"))
        }finally{held.release.countDown()}
        await{app.phrases.size==2 && app.recording}
        ui.runOnIdle{VoiceService.start(ui.activity,VoiceService.STOP)}
        await{app.voice.value.mode.isEmpty()}
        val letter=db.load(id).letters.single()
        assertEquals(prompt,letter.user)
        assertEquals(held.first+held.rest,letter.answer)
        assertEquals("Sample source",references(letter.webRefs).single().title)
        assertEquals(listOf(held.first,spokenWeb(held.rest)),app.phrases.toList())
    }
    @Test fun automaticResearchAndFallback(){
        val model=vm
        val id=prepare(model)
        val before=app.webDecisions
        val n=app.callsByDestination.size
        send(historic)
        await{!model.sending && model.book?.letters?.lastOrNull()?.answer!=null}
        assertEquals(before,app.webDecisions)
        assertTrue(app.webJudgeBody.contains(historic))
        assertFalse(app.webJudgeBody.contains(model.seed.take(30)))
        assertEquals(listOf("api.typesafe.ai/v1/systemone","api.deepseek.com/v1/tools/search","api.refuseless.com/v1/chat/completions"),app.callsByDestination.drop(n))
        app.webScore=.52
        send("Which Apollo 13 module was used as a lifeboat?")
        await{!model.sending && model.book?.letters?.size==2}
        assertEquals(before+1,app.webDecisions)
        assertFalse(app.webDecisionBody.contains(historic))
        assertFalse(app.webDecisionBody.contains("Sample source"))
        assertTrue(db.load(id).letters.last().webRefs.isNotBlank())
        app.webJudgeStatus=401
        app.webDecision="chat"
        val old=app.callsByDestination.size
        send("What is a lunar module?")
        await{!model.sending && model.book?.letters?.size==3}
        assertEquals(before+2,app.webDecisions)
        assertFalse(app.callsByDestination.drop(old).any{it.contains("tools/search")})
        val normal=app.callsByDestination.size
        send("Please don't search. What is new in my meeting notes?")
        await{!model.sending && model.book?.letters?.size==4}
        assertEquals(normal+1,app.callsByDestination.size)
        app.webJudgeStatus=200
        app.webScore=.99
        app.denyWeb=true
        send("When did the Apollo 13 crew splash down?")
        await{!model.sending && model.book?.letters?.size==5}
        assertTrue(app.lastBody.contains("optional live web lookup failed"))
        assertTrue(db.load(id).letters.last().webRefs.isEmpty())
        assertNotNull(db.load(id).letters.last().answer)
        assertTrue(db.checkChain()>0)
    }
    @Test fun disabledToolsAndManualLookup(){
        val model=vm
        val id=prepare(model,enabled=false)
        val n=app.callsByDestination.size
        send("Actually, search online and find news about passenger trains.")
        await{model.problem!=null}
        assertEquals(n,app.callsByDestination.size)
        assertTrue(model.draft.startsWith("Actually"))
        assertTrue(db.load(id).letters.isEmpty())
        tap(hasText("OK"))
        tap(hasContentDescription("Web lookup"))
        tap(hasContentDescription("Search the web"))
        tap(hasContentDescription("Let Tally decide"))
        tap(hasContentDescription("Use JEV first"))
        shot("121-auto")
        tap(hasText("Save web access"))
        await{!model.webSettings && !model.busy}
        assertTrue(app.webAccess(id).jev)
        ui.onNodeWithTag("letter").performTextReplacement("The Night Shelf hours")
        tap(hasContentDescription("Web lookup"))
        Thread.sleep(2000)
        shot("122-globe")
        tap(hasText("Use in message"))
        assertTrue(model.draft.startsWith("Search the web for "))
        assertEquals(n,app.callsByDestination.size)
        tap(hasContentDescription("Send"))
        await{!model.sending && model.book?.letters?.firstOrNull()?.answer!=null}
        assertEquals(2,references(db.load(id).letters.single().webRefs).size)
        shot("123-reply")
    }
}
