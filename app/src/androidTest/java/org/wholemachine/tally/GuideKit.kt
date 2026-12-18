package org.wholemachine.tally

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.annotation.Inherited
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

// The kit of the screenshots for the illustrated phone guide: the rule, the helpers and what every scene shares. Each
// feature keeps its scenes in its own shot file, named by its fence prefix (GoShots.kt, WagerShots.kt, ErrandShots.kt…),
// and the app's core keeps its own in GuideShots.kt. Fictional letters, every service a fixture. Skipped in ordinary
// runs: to take them, add "-e guide 1" to am instrument for the shot classes. The PNGs land in the app's files/guide
// folder (pull them with run-as).
@GuideScene abstract class GuideKit {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    val db=app.tape
    val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    val guide get()=InstrumentationRegistry.getArguments().getString("guide")=="1"

    @Before fun only(){Assume.assumeTrue(guide)}
    // A scene may leave a letter by post, errands, kept results, letters waiting to be posted, a look-back or chapter
    // fixtures behind. Nothing of them may run later: after every scene each feature puts its own part back (GuideFixture),
    // then the kit puts back what the app shares.
    @After fun reset(){
        if(!guide)return
        for(f in guideFixtures())f.reset(this)
        app.timingOutput="""{"action":"reply"}"""
        app.webPrefs().edit().clear().commit()
        app.switches.save(emptySet())
    }

    fun await(ms:Long=30000L,f:()->Boolean)=ui.waitUntil(ms){f()}
    fun shows(t:String)=await{ui.onAllNodesWithText(t,substring=true).fetchSemanticsNodes().isNotEmpty()}
    fun click(m:SemanticsMatcher){
        await{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }
    fun tap(t:String)=click(hasText(t))
    fun icon(t:String)=click(hasContentDescription(t))
    fun scroll(m:SemanticsMatcher){
        await{ui.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()}
        runCatching{ui.onAllNodes(m).onLast().performScrollTo()}
        ui.waitForIdle()
    }
    fun toEnd(){
        repeat(3){runCatching{ui.onAllNodes(hasScrollAction()).onFirst().performTouchInput{swipeUp(bottom-30f,top+30f,250L)}}}
        ui.waitForIdle()
    }
    fun shot(name:String){
        ui.runOnIdle{androidx.core.view.WindowCompat.getInsetsController(ui.activity.window,ui.activity.window.decorView).hide(androidx.core.view.WindowInsetsCompat.Type.ime())}
        ui.waitForIdle()
        Thread.sleep(750)
        save(name,ins.uiAutomation.takeScreenshot() ?:return)
    }
    fun save(name:String,bitmap:Bitmap){
        val dir=File(app.filesDir,"guide").apply{mkdirs()}
        File(dir,"$name.png").outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        bitmap.recycle()
    }

    fun original()=app.assets.open("tally.txt").bufferedReader().use{it.readText().trimEnd()}
    fun profile(name:String="Tally",prompt:String=original()):String{
        app.switches.save(emptySet())
        db.configure("typed","0");db.configure("speak","0")
        return db.settings(null,prompt,"test-chat",name)
    }
    fun show(id:String):HomeModel{
        val model=vm
        app.changed()
        await{model.book?.id==id && model.page==Page.CHAT && !model.busy && !model.sending && app.visibleChat==id}
        return model
    }
    fun at(daysAgo:Long,hour:Int,minute:Int)=
        LocalDate.now().minusDays(daysAgo).atTime(hour,minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    // One tape entry with an earlier stamp. It is still the next entry, so the hash chain stays whole.
    fun line(book:String,turn:String,voice:String,kind:String,text:String,stamp:Long,photo:String=""){
        val w=db.writableDatabase
        w.beginTransaction()
        try{
            val (seq,prev)=w.rawQuery("SELECT seq,hash FROM tape ORDER BY seq DESC LIMIT 1",null).use{
                if(it.moveToFirst())it.getLong(0)+1 to it.getBlob(1) else 1L to ByteArray(32)}
            val row=Entry(seq,stamp,book,turn,voice,kind,text,photo)
            w.execSQL("INSERT INTO tape VALUES(?,?,?,?,?,?,?,?,?)",arrayOf<Any>(seq,stamp,book,turn,voice,kind,text,photo,row.hash(prev)))
            if(kind=="reply")w.execSQL("INSERT OR REPLACE INTO local(k,v) VALUES(?,?)",arrayOf<Any>("offset/$seq",localDate(stamp).offset.id))
            w.setTransactionSuccessful()
        }finally{w.endTransaction()}
    }
    fun past(book:String,stamp:Long,me:String,reply:String,photo:String=""):String{
        val t=UUID.randomUUID().toString()
        line(book,t,"me","ask",me,stamp,photo)
        line(book,t,"agent","reply",reply,stamp+4*60_000L)
        return t
    }
    fun station(book:String){
        past(book,at(4,19,18),"My sister says the name should be practical, something people can find on a map.",
            "She has a point. A practical name can still carry a mood. What would people say when they give directions to it?")
        past(book,at(3,21,32),"I walked past the old station tonight. The waiting room lamps were on and nobody was there.",
            "Then you have already seen the shop. Write down what the light looked like before you forget it. That is your window display.")
    }
    fun bookshop(book:String){
        past(book,at(5,20,41),"Help me name a bookshop that only opens after dark. Nothing too cute.",
            "The Night Shelf. I’m picturing a nurse on the second shift finding a good novel at two in the morning.")
        past(book,at(5,21,6),"Keep the nurse. Put the shop inside a railway station. What changes?",
            "Then it becomes The Last Platform. The hours can follow the departures board, and the nurse reads while she waits for the 2:40.")
        station(book)
    }
    fun hour()=localDate(System.currentTimeMillis()).let{it.hour+it.minute/60f}
    fun jpeg(b:Bitmap):ByteArray=ByteArrayOutputStream().also{b.compress(Bitmap.CompressFormat.JPEG,88,it);b.recycle()}.toByteArray()
    fun field(tag:String):SemanticsNodeInteraction{
        await{ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()}
        return ui.onNodeWithTag(tag)
    }
    // Brings a row of a lazy list into being before it is tapped or shown.
    fun reach(list:String,m:SemanticsMatcher){
        await{ui.onAllNodesWithTag(list).fetchSemanticsNodes().isNotEmpty()}
        await{runCatching{ui.onNodeWithTag(list).performScrollToNode(m)}.isSuccess}
        ui.waitForIdle()
    }
    fun stamp(day:LocalDate,hour:Int,minute:Int)=day.atTime(hour,minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
}

// Every scene of the guide, in whichever shot file: "-e annotation org.wholemachine.tally.GuideScene -e guide 1" runs
// them all, "-e class org.wholemachine.tally.ErrandShots#u3_errands -e guide 1" one.
@Inherited @Retention(AnnotationRetention.RUNTIME) @Target(AnnotationTarget.CLASS) annotation class GuideScene

// A feature's part of what the scenes share: an object in its own shot file, named after its registry object with Guide
// for Feature (WagersFeature: WagersGuide). Found through Features.all, so a feature deleted with its files leaves the
// others' parts as they were, and this file and GuideShots.kt untouched.
interface GuideFixture {
    // What a scene leaves behind of this feature, put back after every scene.
    fun reset(kit:GuideKit){}
    // This feature's part of the scene of Tally's world (GuideShots.x1_world), seeded in the profile: words the World page
    // shows once it has read them, or null.
    fun world(kit:GuideKit,book:String,today:LocalDate):String?=null
    // This feature's part of the bound volume's plate scene (VolumeShots.y3_foreword): a finished game in the profile,
    // ended last night. False when the feature has no such part.
    fun finishedGame(kit:GuideKit,book:String):Boolean=false
}
fun guideFixtures():List<GuideFixture> = Features.all.mapNotNull{f->runCatching{
    Class.forName(GuideKit::class.java.name.substringBeforeLast('.')+"."+f::class.java.simpleName.removeSuffix("Feature")+"Guide")
        .getField("INSTANCE").get(null) as GuideFixture
}.getOrNull()}

// The chat provider for a scene that shows a written reply: one streamed answer to every letter.
class GuideChat(val reply:String){
    @Volatile var calls=0
    val client:OkHttpClient=OkHttpClient.Builder().addInterceptor{chain->
        val req=chain.request()
        check(req.url.host+req.url.encodedPath=="api.refuseless.com/v1/chat/completions"){"No guide fixture for "+req.url}
        check(req.header("Authorization")=="Bearer test-chat")
        calls++
        val out="data: {\"choices\":[{\"delta\":{\"content\":"+JsonPrimitive(reply)+"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
            .body(out.toResponseBody("text/event-stream".toMediaType())).build()
    }.build()
}
