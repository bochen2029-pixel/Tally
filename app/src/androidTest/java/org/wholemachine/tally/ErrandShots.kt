package org.wholemachine.tally

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkManager
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.*
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.time.LocalDate
import java.util.UUID

// Errands in the illustrated phone guide (GuideKit): the page, Check again, an errand from a draft and its letter.
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class ErrandShots:GuideKit() {
    @Test fun u3_errands(){
        val id=profile()
        ErrandsGuide.book=id
        station(id)
        db.keepWebKey("deep-fixture")
        app.webPrefs().edit().putBoolean("search/"+id,true).commit()
        // A reply that used web search, for Check again.
        val web=UUID.randomUUID().toString()
        db.begin(id,web,"Search the web for night train Sunday timetable",false)
        db.finish(id,web,true,"The Sunday night train leaves at 21:40 all winter [1], and the sleeper keeps its winter timetable [2].",
            webRefs=parseWeb(GUIDE_TIMETABLE,WebIntent(false,"night train Sunday timetable")).references())
        val model=show(id)
        await{model.latest?.routes?.saved?.any{it.host==ModelHost.DEEPSEEK}==true}
        icon("Library")
        scroll(hasText("Errands"))
        shot("229-library")
        tap("Errands")
        shows("Nothing planned")
        icon("Let Tally run errands for this profile")
        val store=ErrandStore(app)
        await{store.enabled(id)}
        shows("Nothing planned")
        shot("240-errands-on")
        icon("Back")
        await{model.page==Page.CHAT}
        // Check again, under the reply with web sources.
        tap("Check again")
        shows("compares what it finds")
        tap("Tomorrow morning")
        shot("247-errand-check")
        tap("Keep this check")
        shows("Check planned")
        val check=store.checking(id,web)!!
        WorkManager.getInstance(app).cancelUniqueWork(check.id)
        // Look into it, from a draft. The draft stays unsent.
        ui.onNodeWithTag("letter").performTextReplacement("Could you find out whether the night train still runs on Sundays?")
        shows("Make this an errand")
        // The toast "Check planned" fades first.
        Thread.sleep(2600)
        shot("241-errand-chip")
        tap("Make this an errand")
        await{model.page==Page.ERRANDS}
        tap("Tomorrow 8 AM")
        shows("DeepSeek receives")
        shot("242-errand-form")
        tap("Keep this errand")
        await{model.page==Page.CHAT}
        shows("Kept as an errand")
        shot("243-errand-kept")
        val look=store.list(id).first{it.kind=="look"}
        WorkManager.getInstance(app).cancelUniqueWork(look.id)
        icon("Library")
        tap("Errands")
        shows("Check again · ")
        shot("244-errands-planned")
        // Both run at their time with the guide's fictional pages: a letter with sources, and no change.
        val services=GuideErrandServices()
        Assert.assertEquals("done",ErrandRunner(app,Transport(services.client)).run(look.id,look.due+5*60_000L))
        Assert.assertEquals("unchanged",ErrandRunner(app,Transport(services.client)).run(check.id,check.due+5*60_000L))
        Assert.assertEquals(listOf(1,1),listOf(services.chats,services.searches-1))
        shows("No change · ")
        shows("Letter sent · ")
        shot("249-errands-done")
        icon("Back")
        await{model.page==Page.CHAT && model.book?.letters?.lastOrNull()?.id==look.id}
        ui.onNodeWithTag("letter").performTextReplacement("")
        shows("Sources · 3")
        shot("245-errand-letter")
        tap("Sources · 3")
        shows("Errand sources")
        shot("246-errand-sources")
        icon("Back")
    }

    // 0.15: her promise to look into something, offered on one line under her reply and kept with one tap.
    @Test fun y1_promise(){
        val id=profile()
        ErrandsGuide.book=id
        station(id)
        db.keepWebKey("deep-fixture")
        app.webPrefs().edit().putBoolean("search/"+id,true).commit()
        val store=ErrandStore(app)
        store.enable(id,true)
        val turn=UUID.randomUUID().toString()
        db.begin(id,turn,GUIDE_PROMISE_LETTER,false)
        db.finish(id,turn,true,GUIDE_PROMISE_REPLY)
        val model=show(id)
        await{model.latest?.routes?.saved?.any{it.host==ModelHost.DEEPSEEK}==true}
        shows("Let Tally look into it · ")
        shot("330-promise-offer")
        click(hasText("Let Tally look into it · ",substring=true))
        await{isErrand(app.errandPromiseReceipt(turn))}
        val e=store.get(app.errandPromiseReceipt(turn))!!
        store.unschedule(e.id)
        shows("Tally writes back about it ")
        shot("331-promise-kept")
    }
}

// Her promise (0.15): a letter, and her reply that promises to look into something.
private const val GUIDE_PROMISE_LETTER="Could you find out when the ferry to the island runs in winter? My sister wants to see the lighthouse before the shop opens."
private const val GUIDE_PROMISE_REPLY="A winter crossing is a good reason to close early for a day. I’ll look into the ferry times and write you in the morning."

// Errands in the scenes every feature shares: the errand the scene of Tally’s world plans, and what a scene leaves.
object ErrandsGuide:GuideFixture {
    @Volatile var book:String?=null
    override fun reset(kit:GuideKit){
        book?.let{id->ErrandStore(kit.app).let{s->s.list(id).filter{it.open}.forEach{s.cancel(it)}}}
        book=null
        WorkManager.getInstance(kit.app).cancelAllWorkByTag("errands")
        ErrandSeed.pending=null;ErrandSeed.kept=null
    }
    override fun world(kit:GuideKit,book:String,today:LocalDate):String?{
        this.book=book
        val errands=ErrandStore(kit.app)
        errands.enable(book,true)
        val errand=Errand(ERRAND_ID+UUID.randomUUID(),book,0,"look",GUIDE_WORLD_ERRAND,kit.stamp(today.plusDays(1),9,0),web=1)
        Assert.assertTrue(errands.create(errand))
        errands.unschedule(errand.id)
        return null
    }
}

// Fictional words.
private const val GUIDE_TIMETABLE="""{"results":[
{"title":"Night train timetable","url":"https://example.net/timetable","summary":"Sunday departures at 21:40 all winter."},
{"title":"Sleeper routes","url":"https://example.org/sleepers","summary":"The Sunday sleeper keeps its winter timetable."}]}"""
// One page twice (www and a tracking tag) and one dated long ago, as a real search can return them.
private const val GUIDE_SUNDAYS="""{"results":[
{"title":"Night trains on Sundays","url":"https://example.org/night-train","summary":"The night train still runs on Sundays through the winter."},
{"title":"Night trains on Sundays (shared)","url":"https://www.example.org/night-train/?utm_source=feed","summary":"The night train still runs on Sundays."},
{"title":"Night train timetable","url":"https://example.net/timetable","summary":"The night train timetable changes in March."},
{"title":"Night train forum","url":"https://example.com/forum","summary":"A traveller says the Sunday night train was full.","date":"2024-03-01T00:00:00Z"}]}"""
private const val GUIDE_ERRAND_LETTER="I looked into it. The night train still runs on Sundays through the winter [1], though the timetable "+
    "changes in March [2]. One traveller says the Sunday train was full, but that note is from 2024 [3], so book a seat if you can."

// The two services an errand calls in the guide's run, answered here: DeepSeek search and the chat provider.
private class GuideErrandServices{
    @Volatile var searches=0
    @Volatile var chats=0
    val client:OkHttpClient=OkHttpClient.Builder().addInterceptor{chain->
        val req=chain.request()
        val buf=Buffer()
        req.body?.writeTo(buf)
        val body=buf.readUtf8()
        val (type,out)=when(req.url.host+req.url.encodedPath){
            "api.deepseek.com/v1/tools/search"->{
                check(req.header("Authorization")=="Bearer deep-fixture")
                searches++
                "application/json" to (if(body.contains("timetable"))GUIDE_TIMETABLE else GUIDE_SUNDAYS)
            }
            "api.refuseless.com/v1/chat/completions"->{
                check(req.header("Authorization")=="Bearer test-chat")
                chats++
                "text/event-stream" to "data: {\"choices\":[{\"delta\":{\"content\":"+JsonPrimitive(GUIDE_ERRAND_LETTER)+"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"
            }
            else->error("No guide fixture for "+req.url)
        }
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
            .body(out.toResponseBody(type.toMediaType())).build()
    }.build()
}

// Tally's world (0.14): an errand she'll look into.
private const val GUIDE_WORLD_ERRAND="the station’s rules for a sign above the shop front"
