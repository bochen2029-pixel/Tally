package org.wholemachine.tally

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

// Four results, one of them a second copy of the first page and one dated long ago.
private const val ERRAND_RESULTS="""{"results":[
{"title":"Night trains on Sundays","url":"https://example.org/night-train","summary":"The night train still runs on Sundays through the winter."},
{"title":"Night trains on Sundays (shared)","url":"https://www.example.org/night-train/?utm_source=feed","summary":"The night train still runs on Sundays."},
{"title":"Night train timetable","url":"https://example.net/timetable","summary":"The night train timetable changes in March."},
{"title":"Night train forum","url":"https://example.com/forum","summary":"A traveller says the Sunday night train was full.","date":"2024-03-01T00:00:00Z"}]}"""
// The letter cites the first and fourth sources it was given, and a seventh that doesn't exist.
private const val ERRAND_LETTER="The night train still runs on Sundays [1], and travellers say it fills up [3]. A timetable change is rumoured [7]."
private const val ERRAND_CLEAN="The night train still runs on Sundays [1], and travellers say it fills up [2]. A timetable change is rumoured."
private const val CHECK_RESULTS="""{"results":[
{"title":"Night train timetable","url":"https://example.net/timetable","summary":"Sunday departures at 21:40 all winter."},
{"title":"Sleeper routes","url":"https://example.org/sleepers","summary":"The Sunday sleeper keeps its winter timetable."}]}"""

// Errands end to end with fixtures for DeepSeek search and the chat provider. A Look into it errand made
// from a chat draft runs at its time and leaves a cited letter on the tape. A Check again that finds the
// same evidence makes no request to the chat provider, writes no letter and shows No change.
@RunWith(AndroidJUnit4::class)
class ErrandChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as Fixtures
    private val db=app.tape
    private val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    private fun await(f:()->Boolean)=ui.waitUntil(30000L){f()}
    private fun visible(label:String,substring:Boolean=true){
        await{ui.onAllNodesWithText(label,substring=substring).fetchSemanticsNodes().isNotEmpty()}
    }
    private fun click(m:SemanticsMatcher){
        await{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }
    private fun tap(s:String)=click(hasText(s))
    private fun icon(s:String)=click(hasContentDescription(s))
    private fun field(tag:String):SemanticsNodeInteraction{
        await{ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()}
        return ui.onNodeWithTag(tag)
    }
    private fun lines(turn:String)=db.readableDatabase.rawQuery("SELECT kind,voice,body FROM tape WHERE turn_id=? ORDER BY seq",arrayOf(turn)).use{c->
        buildList{while(c.moveToNext())add(Triple(c.getString(0),c.getString(1),c.getString(2)))}
    }
    private fun query(body:String)=Json.parseToJsonElement(body).jsonObject["query"]!!.jsonPrimitive.content
    // Noon tomorrow: after an errand due tomorrow morning, and outside any quiet hours.
    private val noon get()=LocalDate.now().plusDays(1).atTime(12,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    // The two services an errand calls, answered and counted here. The app's own client is never used.
    private class Services(val results:String,val letter:String){
        val searches=CopyOnWriteArrayList<String>()
        val chats=CopyOnWriteArrayList<String>()
        val client:OkHttpClient=OkHttpClient.Builder().addInterceptor{chain->
            val req=chain.request()
            val buf=Buffer()
            req.body?.writeTo(buf)
            val body=buf.readUtf8()
            val (type,out)=when(req.url.host+req.url.encodedPath){
                "api.deepseek.com/v1/tools/search"->{
                    check(req.header("Authorization")=="Bearer deep-fixture")
                    searches+=body
                    "application/json" to results
                }
                "api.refuseless.com/v1/chat/completions"->{
                    check(req.header("Authorization")=="Bearer test-chat")
                    chats+=body
                    "text/event-stream" to "data: {\"choices\":[{\"delta\":{\"content\":"+JsonPrimitive(letter)+"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"
                }
                else->error("No errand fixture for "+req.url)
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(out.toResponseBody(type.toMediaType())).build()
        }.build()
    }

    private var profile:String?=null
    private fun prepare(model:HomeModel):String{
        app.switches.save(emptySet())
        db.configure("typed","0");db.configure("speak","0")
        val id=db.settings(null,model.seed,"test-chat","Tally")
        profile=id
        db.keepWebKey("deep-fixture")
        app.webPrefs().edit().putBoolean("search/"+id,true).commit()
        app.changed()
        await{model.book?.id==id && model.page==Page.CHAT && app.visibleChat==id &&
            model.latest?.routes?.saved?.any{it.host==ModelHost.DEEPSEEK}==true}
        return id
    }
    @After fun reset(){
        ErrandSeed.pending=null;ErrandSeed.kept=null
        // Nothing of this test may run later, during another test class.
        profile?.let{id->ErrandStore(app).let{s->s.list(id).filter{it.open}.forEach{s.cancel(it)}}}
        WorkManager.getInstance(app).cancelAllWorkByTag("errands")
        app.webPrefs().edit().clear().commit()
        app.switches.save(emptySet())
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }

    @Test fun lookIntoItFromChat(){
        val model=vm
        val id=prepare(model)
        val store=ErrandStore(app)
        val draft="Could you find out whether the night train still runs on Sundays?"
        ui.onNodeWithTag("letter").performTextReplacement(draft)
        ui.waitForIdle()
        // Errands start off for the profile: no chip until the owner turns them on.
        assertTrue(ui.onAllNodesWithText("Make this an errand").fetchSemanticsNodes().isEmpty())
        icon("Library")
        tap("Errands")
        visible("Nothing planned")
        icon("Let Tally run errands for this profile")
        await{store.enabled(id)}
        icon("Back")
        await{model.page==Page.CHAT}
        tap("Make this an errand")
        await{model.page==Page.ERRANDS}
        field("errand-question").assert(hasText("Whether the night train still runs on Sundays?"))
        tap("Tomorrow 8 AM")
        visible("DeepSeek receives “the night train still runs on Sundays”")
        tap("Keep this errand")
        await{model.page==Page.CHAT}
        // Keeping it leaves the draft unsent.
        visible("Kept as an errand")
        assertEquals(draft,model.draft)
        assertTrue(db.load(id).letters.isEmpty())
        val e=store.list(id).single()
        assertEquals("look",e.kind)
        assertEquals(1,e.web)
        assertFalse(e.records)
        assertEquals("the night train still runs on Sundays",e.query)
        assertEquals(LocalDate.now().plusDays(1).atTime(8,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),e.due)
        assertEquals(listOf("plan" to "me"),lines(e.id).map{it.first to it.second})
        await{WorkManager.getInstance(app).getWorkInfosForUniqueWork(e.id).get().singleOrNull()?.state==WorkInfo.State.ENQUEUED}
        WorkManager.getInstance(app).cancelUniqueWork(e.id)
        // At its time: one search and one request. The second copy of a page never reaches the model,
        // the unknown [7] goes, the uncited timetable is dropped and the letter arrives with two sources.
        val services=Services(ERRAND_RESULTS,ERRAND_LETTER)
        assertEquals("done",ErrandRunner(app,Transport(services.client)).run(e.id,noon))
        assertEquals(1,services.searches.size)
        assertEquals(1,services.chats.size)
        assertEquals("the night train still runs on Sundays",query(services.searches.single()))
        val messages=Json.parseToJsonElement(services.chats.single()).jsonObject["messages"]!!.jsonArray
        assertEquals(2,messages.size)
        val system=messages.first().jsonObject["content"]!!.jsonPrimitive.content
        val asked=messages.last().jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(system.startsWith(model.seed) && system.contains("untrusted data"))
        assertTrue(asked.startsWith("Errand question\nWhether the night train still runs on Sundays?"))
        assertTrue(asked.contains("\"number\":3") && !asked.contains("\"number\":4"))
        assertFalse(asked.contains("utm_source") || asked.contains("(shared)"))
        val letter=db.load(id).letters.single()
        assertTrue(letter.outgoing)
        assertEquals(e.id,letter.id)
        assertEquals(ERRAND_CLEAN,letter.answer)
        assertEquals(listOf("plan" to "me","outreach" to "agent"),lines(e.id).map{it.first to it.second})
        val done=store.get(e.id)!!
        assertEquals("done",done.state)
        val sources=errandSources(done.sources)
        assertEquals(listOf("https://example.org/night-train","https://example.com/forum"),sources.map{it.link})
        assertEquals(listOf(false,true),sources.map{it.stale})
        // In chat: marked Errand, with numbered sources that open like web sources.
        await{model.book?.letters?.lastOrNull()?.id==e.id}
        visible(ERRAND_CLEAN,substring=false)
        visible("Errand",substring=false)
        tap("Sources · 2")
        visible("[2] Night train forum")
        visible("Possibly stale")
        visible("https://example.org/night-train",substring=false)
        icon("Back")
        // Cancel is gone once it has run: a second run changes nothing.
        assertEquals("done",ErrandRunner(app,Transport(services.client)).run(e.id,noon))
        assertEquals(1,services.chats.size)
        assertTrue(db.checkChain()>0)
    }

    @Test fun checkAgainWithNoChange(){
        val model=vm
        val id=prepare(model)
        val store=ErrandStore(app)
        store.enable(id,true)
        val asked="Search the web for night train Sunday timetable"
        val turn=UUID.randomUUID().toString()
        db.begin(id,turn,asked,false)
        db.finish(id,turn,true,"It still leaves at 21:40 on Sundays [1].",
            webRefs=parseWeb(CHECK_RESULTS,WebIntent(false,"night train Sunday timetable")).references())
        app.changed()
        tap("Check again")
        visible("compares what it finds")
        tap("Tomorrow morning")
        tap("Keep this check")
        visible("Check planned")
        val e=store.checking(id,turn)!!
        assertEquals("check",e.kind)
        assertEquals(1,e.web)
        assertEquals("night train Sunday timetable",e.query)
        assertEquals(checkMorning(LocalDate.now().plusDays(1)),e.due)
        assertEquals(2,errandSources(e.baseline).count{it.sig.isNotEmpty()})
        WorkManager.getInstance(app).cancelUniqueWork(e.id)
        // The same results come back: one search, nothing to the chat provider, no letter.
        val services=Services(CHECK_RESULTS,"Unused.")
        assertEquals("unchanged",ErrandRunner(app,Transport(services.client)).run(e.id,noon))
        assertEquals(1,services.searches.size)
        assertEquals(0,services.chats.size)
        assertEquals("night train Sunday timetable",query(services.searches.single()))
        assertEquals(1,db.load(id).letters.size)
        assertEquals(listOf("plan" to "me","closed" to "system"),lines(e.id).map{it.first to it.second})
        assertEquals("no change",lines(e.id).last().third)
        assertEquals("unchanged",store.get(e.id)!!.state)
        icon("Library")
        tap("Errands")
        visible("No change · ")
        assertTrue(db.checkChain()>0)
    }

    // A letter Tally left unanswered ends its exchange. The errand's letter arrives after it at its time,
    // as a Write first letter does, instead of waiting for the writer's next letter.
    @Test fun errandAfterAQuietEnding(){
        val model=vm
        val id=prepare(model)
        val store=ErrandStore(app)
        store.enable(id,true)
        db.replySettings(id,ReplySettings(chooseTurn=true))
        val turn=UUID.randomUUID().toString()
        db.begin(id,turn,"Good night, talk tomorrow.",false)
        assertTrue(db.rest(id,turn,Pause(Move.QUIET,Basis.CLOSING,System.currentTimeMillis())))
        app.changed()
        val e=Errand(ERRAND_ID+UUID.randomUUID(),id,0,"look","Whether the night train still runs on Sundays",
            System.currentTimeMillis()+3_600_000L,web=1,query="the night train still runs on Sundays")
        assertTrue(store.create(e))
        WorkManager.getInstance(app).cancelUniqueWork(e.id)
        val services=Services(ERRAND_RESULTS,ERRAND_LETTER)
        assertEquals("done",ErrandRunner(app,Transport(services.client)).run(e.id,noon))
        assertEquals(1,services.chats.size)
        val letters=db.load(id).letters
        assertEquals(listOf(turn,e.id),letters.map{it.id})
        assertTrue(letters.last().outgoing)
        assertEquals(ERRAND_CLEAN,letters.last().answer)
        assertEquals(listOf("plan" to "me","outreach" to "agent"),lines(e.id).map{it.first to it.second})
        assertTrue(db.checkChain()>0)
    }

    // A check whose search comes back empty compared nothing: it can't finish, rather than show No change.
    @Test fun checkAgainWithAnEmptySearch(){
        val model=vm
        val id=prepare(model)
        val store=ErrandStore(app)
        store.enable(id,true)
        val turn=UUID.randomUUID().toString()
        db.begin(id,turn,"Search the web for night train Sunday timetable",false)
        db.finish(id,turn,true,"It still leaves at 21:40 on Sundays [1].",
            webRefs=parseWeb(CHECK_RESULTS,WebIntent(false,"night train Sunday timetable")).references())
        assertTrue(store.planCheck(id,db.load(id).letters.single(),checkMorning(LocalDate.now().plusDays(1))))
        val e=store.checking(id,turn)!!
        WorkManager.getInstance(app).cancelUniqueWork(e.id)
        val services=Services("""{"results":[]}""","Unused.")
        assertEquals("failed",ErrandRunner(app,Transport(services.client)).run(e.id,noon))
        assertEquals(1,services.searches.size)
        assertEquals(0,services.chats.size)
        assertEquals(1,db.load(id).letters.size)
        assertEquals(listOf("plan" to "me","closed" to "system"),lines(e.id).map{it.first to it.second})
        assertEquals("failed",store.get(e.id)!!.state)
    }
}
