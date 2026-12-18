package org.wholemachine.tally

import android.accessibilityservice.AccessibilityService
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

// Screenshots for the illustrated phone guide. Fictional letters, every service a fixture.
// Skipped in ordinary runs. To take them, add "-e guide 1" to am instrument for this class.
// The PNGs land in the app's files/guide folder (pull them with run-as).
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class GuideShots {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as Fixtures
    private val db=app.tape
    private val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    private val guide get()=InstrumentationRegistry.getArguments().getString("guide")=="1"

    @Before fun only(){Assume.assumeTrue(guide)}
    // The 0.12 scenes leave a letter by post, errands and kept results behind, and the 0.13 scenes letters waiting
    // to be posted, a look-back and chapter fixtures. Nothing of them may run later.
    private var posted:String?=null
    private var errandsIn:String?=null
    private var postIn:String?=null
    @After fun reset(){
        if(!guide)return
        postIn?.let{id->PostStore(app).let{s->s.list(id).forEach{s.cancel(id,it.id)}}}
        WorkManager.getInstance(app).cancelAllWorkByTag(PostStore.TAG)
        PostSeed.asking=null
        LookbackDesk.picked=null
        ChapterJump.target=null
        ChapterFixture.reply="";ChapterFixture.request=""
        app.e2bServer=null
        app.timingOutput="""{"action":"reply"}"""
        WagerSeed.pending=null;WagerSeed.kept=null
        WorkManager.getInstance(app).cancelAllWorkByTag("wagers")
        posted?.let{Delayed.cancel(app,it)}
        errandsIn?.let{id->ErrandStore(app).let{s->s.list(id).filter{it.open}.forEach{s.cancel(it)}}}
        WorkManager.getInstance(app).cancelAllWorkByTag("errands")
        ErrandSeed.pending=null;ErrandSeed.kept=null;ConsultSeed.pending=null
        app.webPrefs().edit().clear().commit()
        // Quiet hours, the budget and the monthly workshop limit are phone-wide: leave them as a fresh install has them.
        Unattended.configure(app,QuietPlan())
        db.configure("quiet/count","");db.configure("quiet/held","")
        cleanResults()
        app.switches.save(emptySet())
    }
    private fun cleanResults(){
        val w=db.writableDatabase
        resultsReady(w)
        w.execSQL("DELETE FROM workshop_time")
        w.execSQL("DELETE FROM results")
        db.configure(MONTH_KEY,"0")
        File(app.filesDir,RESULTS_DIR).deleteRecursively()
    }

    private fun await(ms:Long=30000L,f:()->Boolean)=ui.waitUntil(ms){f()}
    private fun shows(t:String)=await{ui.onAllNodesWithText(t,substring=true).fetchSemanticsNodes().isNotEmpty()}
    private fun click(m:SemanticsMatcher){
        await{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }
    private fun tap(t:String)=click(hasText(t))
    private fun icon(t:String)=click(hasContentDescription(t))
    private fun scroll(m:SemanticsMatcher){
        await{ui.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()}
        runCatching{ui.onAllNodes(m).onLast().performScrollTo()}
        ui.waitForIdle()
    }
    private fun toEnd(){
        repeat(3){runCatching{ui.onAllNodes(hasScrollAction()).onFirst().performTouchInput{swipeUp(bottom-30f,top+30f,250L)}}}
        ui.waitForIdle()
    }
    private fun shot(name:String){
        ui.runOnIdle{androidx.core.view.WindowCompat.getInsetsController(ui.activity.window,ui.activity.window.decorView).hide(androidx.core.view.WindowInsetsCompat.Type.ime())}
        ui.waitForIdle()
        Thread.sleep(750)
        save(name,ins.uiAutomation.takeScreenshot() ?:return)
    }
    private fun save(name:String,bitmap:Bitmap){
        val dir=File(app.filesDir,"guide").apply{mkdirs()}
        File(dir,"$name.png").outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        bitmap.recycle()
    }

    private fun original()=app.assets.open("tally.txt").bufferedReader().use{it.readText().trimEnd()}
    private fun profile(name:String="Tally",prompt:String=original()):String{
        app.switches.save(emptySet())
        db.configure("typed","0");db.configure("speak","0")
        return db.settings(null,prompt,"test-chat",name)
    }
    private fun show(id:String):HomeModel{
        val model=vm
        app.changed()
        await{model.book?.id==id && model.page==Page.CHAT && !model.busy && !model.sending && app.visibleChat==id}
        return model
    }
    private fun at(daysAgo:Long,hour:Int,minute:Int)=
        LocalDate.now().minusDays(daysAgo).atTime(hour,minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    // One tape entry with an earlier stamp. It is still the next entry, so the hash chain stays whole.
    private fun line(book:String,turn:String,voice:String,kind:String,text:String,stamp:Long,photo:String=""){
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
    private fun past(book:String,stamp:Long,me:String,reply:String,photo:String=""):String{
        val t=UUID.randomUUID().toString()
        line(book,t,"me","ask",me,stamp,photo)
        line(book,t,"agent","reply",reply,stamp+4*60_000L)
        return t
    }
    private fun station(book:String){
        past(book,at(4,19,18),"My sister says the name should be practical, something people can find on a map.",
            "She has a point. A practical name can still carry a mood. What would people say when they give directions to it?")
        past(book,at(3,21,32),"I walked past the old station tonight. The waiting room lamps were on and nobody was there.",
            "Then you have already seen the shop. Write down what the light looked like before you forget it. That is your window display.")
    }
    private fun bookshop(book:String){
        past(book,at(5,20,41),"Help me name a bookshop that only opens after dark. Nothing too cute.",
            "The Night Shelf. I’m picturing a nurse on the second shift finding a good novel at two in the morning.")
        past(book,at(5,21,6),"Keep the nurse. Put the shop inside a railway station. What changes?",
            "Then it becomes The Last Platform. The hours can follow the departures board, and the nurse reads while she waits for the 2:40.")
        station(book)
    }
    private fun hour()=localDate(System.currentTimeMillis()).let{it.hour+it.minute/60f}
    private fun jpeg(b:Bitmap):ByteArray=ByteArrayOutputStream().also{b.compress(Bitmap.CompressFormat.JPEG,88,it);b.recycle()}.toByteArray()
    private fun field(tag:String):SemanticsNodeInteraction{
        await{ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()}
        return ui.onNodeWithTag(tag)
    }
    // Brings a row of a lazy list into being before it is tapped or shown.
    private fun reach(list:String,m:SemanticsMatcher){
        await{ui.onAllNodesWithTag(list).fetchSemanticsNodes().isNotEmpty()}
        await{runCatching{ui.onNodeWithTag(list).performScrollToNode(m)}.isSuccess}
        ui.waitForIdle()
    }
    private fun stamp(day:LocalDate,hour:Int,minute:Int)=day.atTime(hour,minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test fun t1_dates(){
        val id=profile(prompt="You are Tally, an old friend who keeps a bookshop journal. Write back in a few warm sentences.")
        station(id)
        val model=show(id)
        icon("Library")
        shows("The tally")
        shot("200-library")
        icon("Back")
        await{model.page==Page.CHAT}
        icon("Settings");tap("Reply style")
        icon("Date letters after a pause")
        scroll(hasText("After two hours or a new day",substring=true))
        shot("161-dateline-setting")
        tap("Save reply style")
        await{model.page==Page.CHAT && model.book?.replies?.dateline==true && !model.busy}
        ui.onNodeWithTag("letter").performTextReplacement("Still thinking about the name. Would The Lamplight be too plain?")
        icon("Settings")
        scroll(hasText("View context"))
        tap("View context")
        shows("Date line")
        toEnd()
        shot("162-dateline-context")
    }

    @Test fun t2_byPost(){
        val id=profile()
        station(id)
        val model=show(id)
        icon("Settings");tap("Reply style")
        scroll(hasContentDescription("Let the profile choose"))
        icon("Let the profile choose")
        scroll(hasContentDescription("Let the profile write back later"))
        icon("Let the profile write back later")
        scroll(hasText("For a long or reflective letter",substring=true))
        shot("163-later-setting")
        tap("Save reply style")
        shows("Allow quiet turns?")
        shot("164-later-consent")
        tap("Allow quiet turns")
        await{model.page==Page.CHAT && model.book?.replies?.later==true && !model.busy}
        Thread.sleep(2100)
        app.timingOutput="""{"action":"later","hours":4}"""
        val letter="I have been circling the name all week. Tonight I made a list on the back of a receipt: Lamplight, The Late Edition, "+
            "Second Shift Books, The Waiting Room. None of them sound like the place I keep seeing, which is small and warm and open "+
            "when everything else is shut. I want someone coming off a night shift to find it and feel that it was kept open for them. "+
            "My sister thinks I am overthinking a sign. Maybe I am. But the name is the first thing anyone will read, and I would like "+
            "it to be honest about what the shop is for. Take your time with this one. What would you call it?"
        val before=model.book!!.letters.size
        ui.onNodeWithTag("letter").performTextReplacement(letter)
        icon("Send")
        await{model.book!!.letters.size==before+1 && model.book!!.letters.last().pause?.move==Move.LATER && !model.sending && !model.busy}
        shows("Writing back")
        shot("165-writing-back")
        click(hasText("Writing back",substring=true))
        shows("About this letter")
        shot("166-about-letter")
        tap("Close")
        val posted=model.book!!.letters.last()
        Delayed.cancel(app,posted.id)
        Assert.assertTrue(Delayed.attempt(app,id,posted.id,posted.pause!!.due+60_000L,Transport(app.client)){false})
        await{model.book?.letters?.lastOrNull()?.answer!=null && !model.sending && !model.busy}
        shows("By post")
        shot("167-by-post")
    }

    @Test fun t3_tally(){
        val id=profile()
        past(id,at(1,22,10),"The landlord still hasn’t answered about the lease.",
            "Then let’s make the waiting interesting. I’ll bet you a poem the lease is signed before New Year’s Eve.")
        val store=WagerStore(app)
        fun keep(claim:String,backer:String,days:Long,stake:String="")=
            Wager(UUID.randomUUID().toString(),id,claim,backer,0L,wagerDueAt(LocalDate.now().plusDays(days)),stake=stake).also{Assert.assertTrue(store.create(it))}
        store.settle(keep("The station café stays open past midnight","me",10),"held","It does on Fridays.")
        store.settle(keep("It snows before the first of December","agent",20),"missed","Not a flake until the third.")
        store.settle(keep("The sign painter finishes in a week","agent",30),"held","Gold leaf and all.")
        val model=show(id)
        shows("Keep Tally’s bet")
        shot("174-tally-chip")
        tap("Keep Tally’s bet")
        await{model.page==Page.TALLY}
        ui.onNodeWithTag("wager-stake").performTextReplacement("Loser writes a poem")
        shot("171-tally-form")
        tap("Keep this wager")
        await{model.page==Page.CHAT}
        shows("In the tally")
        keep("The landlord says yes before Christmas","me",7,"Loser buys the first coffee")
        icon("Library")
        scroll(hasText("The tally"))
        tap("The tally")
        shows("You 2 · Tally 1")
        shot("172-tally-list")
        tap("The landlord says yes before Christmas")
        shows("Not settled yet?")
        shot("173-tally-dialog")
        icon("Close")
    }

    @Test fun t4_copy(){
        val id=profile()
        bookshop(id)
        show(id)
        icon("Settings")
        scroll(hasText("Usage"))
        shot("180-settings-phone")
        tap("Keep a copy")
        shows("Choose a copy")
        val keeper=ui.runOnIdle{ViewModelProvider(ui.activity)[BackupModel::class.java]}
        val file=File(app.cacheDir,"guide-copy.zip").apply{delete()}
        ui.runOnIdle{keeper.save(Uri.fromFile(file))}
        await(90000L){keeper.outcome.isNotEmpty() && !keeper.working}
        shot("181-copy-saved")
        ui.runOnIdle{keeper.open(Uri.fromFile(file))}
        await(90000L){keeper.staged!=null && !keeper.working}
        scroll(hasText("Replace everything on this phone"))
        shot("182-copy-checked")
        tap("Replace everything on this phone")
        shows("Replace everything on this phone?")
        shot("183-copy-replace")
        // Never confirm: a real restore restarts the app. The dialog closes with the activity.
        ui.runOnIdle{keeper.discard()}
        file.delete()
    }

    @Test fun t5_volume(){
        val id=profile()
        bookshop(id)
        val photo=Pictures(app).store(jpeg(litWindowScene(960,600,19.6f,true,true,2f)))
        past(id,at(2,18,5),"The lake behind the station, from the footbridge.",
            "It looks like it is keeping a secret. Is that the light you meant for the window?",photo)
        past(id,at(1,22,10),"The landlord still hasn’t answered about the lease.",
            "Then we wait the way the lamps do. Some answers only come after dark.")
        val model=show(id)
        icon("Library")
        scroll(hasText("Bound volume"))
        tap("Bound volume")
        shows("Make the book")
        shot("191-volume-options")
        tap("Make the book")
        val volume=ui.runOnIdle{ViewModelProvider(ui.activity)[VolumeModel::class.java]}
        await(120000L){volume.state.value is VolumeState.Done}
        shows("Save PDF")
        await{ui.onAllNodesWithContentDescription("Page 2 preview").fetchSemanticsNodes().isNotEmpty()}
        shot("192-volume-ready")
        val made=(volume.state.value as VolumeState.Done).volume.file
        made.copyTo(File(File(app.filesDir,"guide").apply{mkdirs()},"volume.pdf"),overwrite=true)
        icon("Back")
        await{model.page==Page.CHAT}
    }

    private fun render(views:RemoteViews,wDp:Int,hDp:Int):Bitmap{
        val d=app.resources.displayMetrics.density
        val w=(wDp*d).toInt();val h=(hDp*d).toInt()
        val v=views.apply(app,FrameLayout(app))
        v.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY))
        v.layout(0,0,w,h)
        return Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).also{v.draw(Canvas(it))}
    }
    private fun clickText(label:String):Boolean{
        val roots=buildList{
            ins.uiAutomation.rootInActiveWindow?.let{add(it)}
            runCatching{ins.uiAutomation.windows.mapNotNull{it.root}}.getOrNull()?.let{addAll(it)}
        }
        for(root in roots){
            var node:AccessibilityNodeInfo?=root.findAccessibilityNodeInfosByText(label).firstOrNull() ?:continue
            while(node!=null && !node.isClickable)node=node.parent
            if(node!=null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK))return true
        }
        return false
    }
    // Asks the launcher to place the widget, then presses its own Add button.
    private fun pin():Boolean{
        val manager=AppWidgetManager.getInstance(app)
        val lamp=ComponentName(app,LitWindow::class.java)
        if(manager.getAppWidgetIds(lamp).isNotEmpty())return true
        if(!manager.isRequestPinAppWidgetSupported)return false
        ui.runOnUiThread{manager.requestPinAppWidget(lamp,null,null)}
        repeat(25){
            Thread.sleep(800)
            if(manager.getAppWidgetIds(lamp).isNotEmpty())return true
            clickText("Add to home screen")
        }
        return manager.getAppWidgetIds(lamp).isNotEmpty()
    }

    @Test fun t6_widget(){
        val id=profile()
        bookshop(id)
        val model=show(id)
        // The widget as Tally draws it, at this hour.
        val states=listOf("202-widget-letter" to WindowState(true,false,"A letter is waiting"),
            "203-widget-writing" to WindowState(false,true,"Tally is writing"),
            "204-widget-quiet" to WindowState(false,false,"All quiet"))
        for((name,state) in states)save(name,ui.runOnUiThread{render(litWindowViews(app,state,180,180,hour()),180,180)})
        // Leave the chat, then a letter arrives: the window lights.
        icon("Settings")
        await{model.page==Page.SETTINGS && app.visibleChat==null}
        Thread.sleep(60)
        val t=UUID.randomUUID().toString()
        db.begin(id,t,"Are you still up?",false)
        db.finish(id,t,true,"Yes. The lamp is on, and I have an idea for the sign.")
        app.changed()
        val placed=pin()
        android.util.Log.i("GuideShots","widget placed=$placed")
        Thread.sleep(1500)
        ins.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        Thread.sleep(3000)
        refreshWidgets(app)
        Thread.sleep(3500)
        ins.uiAutomation.takeScreenshot()?.let{save("201-widget-home",it)}
    }

    @Test fun t7_usage(){
        val id=profile()
        show(id)
        settleUsage(app)
        clearUsage(app)
        val today=LocalDate.now()
        fun row(daysAgo:Long,service:String,kind:String,calls:Int,failed:Int,sent:Long,received:Long)=db.writableDatabase.execSQL(
            "INSERT OR REPLACE INTO usage(day,service,kind,calls,failed,sent,received) VALUES(?,?,?,?,?,?,?)",
            arrayOf<Any>(today.minusDays(daysAgo.coerceAtMost(today.dayOfMonth-1L)).toString(),service,kind,calls,failed,sent,received))
        row(0,"Refuseless","letters",14,0,1_180_000,61_000);row(3,"Refuseless","letters",41,1,3_920_000,176_000)
        row(0,"Refuseless","decisions",6,0,92_000,2_400);row(3,"Refuseless","decisions",17,0,251_000,6_800)
        row(3,"Refuseless","calls",1,0,0,9_800)
        row(0,"Deepgram speech","calls",9,0,7_400,2_960_000);row(3,"Deepgram speech","calls",22,0,18_100,7_240_000)
        row(3,"Deepgram listen","calls",11,0,0,0)
        row(0,"JEV","calls",5,0,21_000,1_900);row(3,"JEV","calls",19,1,77_000,7_100)
        row(3,"Web search","calls",4,0,1_600,38_000)
        row(9,"Kernel","calls",6,0,3_100,22_000)
        row(9,"E2B","calls",6,0,4_800,41_000)
        icon("Settings")
        scroll(hasText("Usage"))
        tap("Usage")
        shows("Counted on this phone")
        tap("This month")
        shows("Refuseless")
        shot("205-usage")
    }

    @Test fun t8_workshop(){
        val id=profile()
        val model=show(id)
        app.e2bServer=E2bServer(guide=true)
        ui.onNodeWithTag("letter").performTextReplacement("Use the workshop to chart my running times")
        shows("Open the workshop")
        shot("210-workshop-hint")
        icon("Send")
        shows("Save E2B key")
        ui.onNodeWithTag("e2b-key").performTextReplacement("e2b_fixture")
        tap("Save E2B key")
        shows("E2B · Key saved")
        ui.onNodeWithTag("workshop-input").performTextReplacement("day,minutes\nMon,31\nTue,29\nWed,33\nThu,30\nFri,34")
        shot("211-workshop-setup")
        tap("Draft code")
        val bench=ui.runOnIdle{ViewModelProvider(ui.activity)[WorkshopModel::class.java]}
        await{bench.code.contains("plt.savefig") && bench.idle}
        scroll(hasText("Read the code before you run it",substring=true))
        shot("212-workshop-draft")
        scroll(hasText("Leaving this screen or the app ends it sooner",substring=true))
        shot("212b-workshop-limit")
        tap("Review and run")
        shows("Run in a temporary computer?")
        shot("213-workshop-approve")
        tap("Run")
        await(90000L){bench.finished && bench.idle}
        scroll(hasText("Save to phone"))
        shot("214-workshop-result")
        tap("Preview")
        shows("Checked")
        shot("216-workshop-preview")
        icon("Back")
        scroll(hasTestTag("workshop-question"))
        shot("215-workshop-ask")
        tap("End session")
        await{bench.lease==null && bench.idle}
        shows("Session ended.")
        Assert.assertTrue(model.book?.letters.isNullOrEmpty())
    }

    // ---- 0.12: quiet hours and the budget, a specialist, errands and kept workshop results ----

    @Test fun u1_quiet(){
        val id=profile()
        station(id)
        db.replySettings(id,ReplySettings(chooseTurn=true,later=true))
        // Quiet hours from 9 PM to 9 AM and ten background requests a day, for the whole phone.
        val plan=QuietPlan(on=true,start=21*60,end=9*60,limit=10)
        Unattended.configure(app,plan)
        // Three requests held last night, oldest first. The page lists the newest at the top.
        val book=QuietBook(app)
        Assert.assertFalse(book.ask("first","plan/$id/guide",at(1,21,20)).ok)
        Assert.assertFalse(book.ask("go","go/guide/1",at(1,21,47)).ok)
        Assert.assertFalse(book.ask("errand","errand-guide",at(1,22,30)).ok)
        db.configure("quiet/count","")
        val model=show(id)
        await{model.book?.replies?.let{it.chooseTurn && it.later}==true}
        icon("Settings")
        scroll(hasText("Circuit breakers"))
        shot("220-quiet-settings")
        tap("Quiet hours and budget")
        shows("While you’re away")
        shot("221-quiet-hours")
        scroll(hasText("Each count is one background task",substring=true))
        shot("222-quiet-budget")
        scroll(hasText("Work already held keeps its new time",substring=true))
        shot("223-quiet-held")
        icon("Back")
        await{model.page==Page.SETTINGS}
        icon("Back")
        await{model.page==Page.CHAT && !model.busy}
        Thread.sleep(2100)
        // A letter by post. At its time it asks first, and quiet hours move it to their end.
        app.timingOutput="""{"action":"later","hours":1}"""
        val before=model.book!!.letters.size
        ui.onNodeWithTag("letter").performTextReplacement(GUIDE_SIGN_LETTER)
        icon("Send")
        await{model.book!!.letters.size==before+1 && model.book!!.letters.last().pause?.move==Move.LATER && !model.sending && !model.busy}
        val letter=model.book!!.letters.last()
        posted=letter.id
        Delayed.cancel(app,letter.id)
        val due=letter.pause!!.due
        // Taken in the small hours, the reply is due at 8 AM, inside these quiet hours. Later in the day, end them two hours after it.
        val minute=localDate(due).let{it.hour*60+it.minute}
        if(minute>=9*60)Unattended.configure(app,plan.copy(end=minOf(20*60,(minute/60+2)*60)))
        Assert.assertTrue(Delayed.attempt(app,id,letter.id,due,Transport(app.client)){false})
        Delayed.cancel(app,letter.id)
        await{model.book?.letters?.lastOrNull()?.pause?.let{it.live && it.due>due}==true && !model.busy}
        shows("Writing back")
        shot("224-quiet-letter")
        click(hasText("Writing back",substring=true))
        shows("Moved · ")
        shot("225-quiet-moved")
        tap("Close")
    }

    @Test fun u2_specialist(){
        val prompt=original()
        val id=profile(prompt=prompt)
        station(id)
        // Two saved connections: Refuseless writes as Tally, OpenAI answers as the specialist.
        db.settings(id,prompt,"sk-proj-"+"fixture",route=ModelRoute(ModelHost.OPENAI))
        db.settings(id,prompt,null,route=ModelRoute())
        val model=show(id)
        await{model.latest?.routes?.saved?.size==2 && model.latest?.routes?.active?.host==ModelHost.REFUSELESS}
        val question="Is midnight a sensible closing time for a bookshop inside a station?"
        ui.onNodeWithTag("letter").performTextReplacement("Ask a specialist: "+question+"\nThe last train leaves at 00:20, and the café next door shuts at eleven.")
        shows("Ask a specialist · Nothing is sent")
        shot("230-specialist-draft")
        icon("Send")
        await{model.page==Page.CONSULT}
        val desk=ui.runOnIdle{ViewModelProvider(ui.activity)[ConsultModel::class.java]}
        await{desk.book==id && desk.question==question}
        tap("OpenAI")
        await{desk.host==ModelHost.OPENAI}
        val lamps=db.load(id).letters.first{it.user.startsWith("I walked past the old station")}
        scroll(hasTestTag("consult-exchange-"+lamps.id))
        click(hasTestTag("consult-exchange-"+lamps.id))
        await{desk.picked==listOf(lamps.id)}
        ui.onNodeWithTag("consult-passage").performTextReplacement(GUIDE_LEASE)
        scroll(hasText("Ask another model"))
        shot("231-specialist-form")
        scroll(hasTestTag("consult-passage"))
        shot("232-specialist-evidence")
        tap("Review and ask")
        shows("Ask OpenAI?")
        shot("233-specialist-review")
        tap("Cancel")
        // The OpenAI fixture answers every request with "Still here." The guide shows a written answer instead,
        // kept as an answered consult, and the page reads its list again.
        ConsultStore(db).put(id,Consultation(UUID.randomUUID().toString(),System.currentTimeMillis(),ModelHost.OPENAI,"gpt-6.3-astra",
            "OpenAI",question,"your draft, 1 earlier exchange and a pasted passage","answered",answer=GUIDE_SPECIALIST,draft=true))
        ui.runOnIdle{desk.enter("guide-reload",null);desk.enter(id,null)}
        await{desk.history.isNotEmpty() && desk.book==id}
        click(hasText(question) and !hasSetTextAction())
        shows("Specialist’s answer")
        shot("234-specialist-answer")
        await{desk.excerpt.isNotEmpty()}
        ui.onNodeWithTag("consult-excerpt").performTextReplacement(GUIDE_EXCERPT)
        ui.onNodeWithTag("consult-letter").performTextReplacement(GUIDE_ASK_TALLY)
        scroll(hasText("Ask Tally about this"))
        shot("235-specialist-share")
        tap("Ask Tally about this")
        shows("Ask Tally?")
        shot("236-specialist-confirm")
        tap("Cancel")
        icon("Back")
        await{desk.viewing==null}
        icon("Back")
        await{model.page==Page.CHAT && !model.busy}
        // The reply as Ask Tally about this leaves it: the question, then an answer marked with the specialist.
        ui.onNodeWithTag("letter").performTextReplacement("")
        val t=UUID.randomUUID().toString()
        db.begin(id,t,GUIDE_ASK_TALLY,false,browserTurn=true)
        db.finish(id,t,true,GUIDE_TALLY_REPLY,webRefs=specialistReceipt("OpenAI","gpt-6.3-astra"))
        app.changed()
        await{model.book?.letters?.lastOrNull()?.id==t && !model.busy}
        shows("Specialist · OpenAI gpt-6.3-astra")
        shot("237-specialist-reply")
    }

    @Test fun u3_errands(){
        val id=profile()
        errandsIn=id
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

    @Test fun u4_results(){
        val id=profile()
        val model=show(id)
        cleanResults()
        val server=E2bServer(guide=true)
        app.e2bServer=server
        WorkshopSessions(app).change(id,"e2b_fixture")
        // A 60-minute monthly limit, with two earlier sessions this month.
        db.configure(MONTH_KEY,"60")
        val now=System.currentTimeMillis()
        val w=db.writableDatabase
        resultsReady(w)
        fun earlier(seconds:Long)=w.execSQL("INSERT INTO workshop_time(lease,month,started,limit_s,used_s) VALUES(?,?,?,?,?)",
            arrayOf<Any>(UUID.randomUUID().toString(),monthKey(now),now-3_600_000L,maxOf(300L,seconds),seconds))
        earlier(233L);earlier(300L)
        ui.runOnIdle{model.openWorkshop(null)}
        shows("E2B · Key saved")
        val bench=ui.runOnIdle{ViewModelProvider(ui.activity)[WorkshopModel::class.java]}
        ui.onNodeWithTag("workshop-task").performTextReplacement("chart my running times")
        ui.onNodeWithTag("workshop-input").performTextReplacement("day,minutes\nMon,31\nTue,29\nWed,33\nThu,30\nFri,34")
        tap("Draft code")
        await{bench.code.contains("plt.savefig") && bench.idle}
        shows("Used this month: 9 of 60 minutes")
        scroll(hasText("For every profile on this phone",substring=true))
        shot("250-results-month")
        tap("Review and run")
        shows("Run in a temporary computer?")
        shot("251-results-approve")
        tap("Run")
        await(90000L){bench.finished && bench.idle}
        tap("End session")
        await{bench.lease==null && bench.idle}
        scroll(hasText("Keep this result"))
        shot("252-results-keep")
        tap("Keep this result")
        await{bench.kept.isNotEmpty()}
        shows("Kept · Library")
        shot("253-results-kept")
        ui.runOnIdle{model.closePage()}
        await{model.page==Page.CHAT}
        icon("Library")
        scroll(hasText("Workshop results"))
        tap("Workshop results")
        shows("Results you kept from the workshop")
        shows("1 file")
        shot("254-results-list")
        tap("chart my running times")
        shows("Where it came from")
        shot("255-results-page")
        scroll(hasText("Remove"))
        shot("256-results-files")
        tap("Ask Tally about this")
        shows("Output to share")
        shot("257-results-ask")
        tap("Cancel")
        tap("Run again")
        await{model.page==Page.WORKSHOP && bench.code==server.ran && bench.task=="chart my running times"}
        shows("E2B · Key saved")
        shot("258-results-again")
        Assert.assertEquals(1,server.created)
        // The month fills up: 26 of 30 minutes leaves no room for a 5-minute session, so nothing opens.
        val used=WorkshopMonth.usage(app).used
        if(used<1560L)earlier(1560L-used)
        tap("30 min")
        tap("Review and run")
        shows("Only 4 minutes left")
        scroll(hasText("For every profile on this phone",substring=true))
        shot("259-results-refused")
        Assert.assertEquals(1,server.created)
        Assert.assertTrue(db.load(id).letters.isEmpty())
    }

    // ---- 0.13: try a voice, enclosures, year in letters, post it later and chapters ----

    @Test fun v1_trial(){
        val id=profile()
        bookshop(id)
        // The chat fixture answers this letter in two plain sentences, the voice the draft below asks for.
        val kiosk=past(id,at(1,21,15),GUIDE_KIOSK_LETTER,GUIDE_KIOSK_REPLY)
        val model=show(id)
        // A sentence added at the end of the prompt, where the editor's cursor leaves it in view.
        val draft=original()+"\n\n"+GUIDE_TRIAL_LINE
        icon("Settings")
        tap("Edit prompt")
        await{model.page==Page.PROMPT}
        ui.onNodeWithTag("fullPrompt").performTextReplacement(draft)
        shows("One letter · the reply isn’t saved")
        shot("260-trial-editor")
        tap("Try this voice")
        await{model.page==Page.TRIAL}
        val desk=ui.runOnIdle{ViewModelProvider(ui.activity)[TrialModel::class.java]}
        await{desk.book==id}
        click(hasTestTag("trial-letter-"+kiosk))
        await{desk.past==kiosk && !desk.own}
        shows("The draft prompt and this letter will be sent, and nothing else.")
        shot("261-trial-choose")
        tap("Try it")
        shows("Try this voice?")
        shot("262-trial-confirm")
        click(hasTestTag("trial-confirm"))
        await{desk.reply!=null && !desk.running}
        await{ui.onAllNodesWithTag("trial-original").fetchSemanticsNodes().isNotEmpty()}
        shot("263-trial-result")
        // The switch: the exchanges before the letter go too. Nothing is sent from here.
        tap("Try another letter")
        await{desk.shown==null}
        icon("With the letters before it")
        await{desk.context}
        shows("exchanges before this letter go too")
        shot("264-trial-context")
        icon("Back")
        await{model.page==Page.PROMPT}
        // The draft is still in the editor. Nothing was saved and nothing reached the tape.
        Assert.assertEquals(draft,model.promptEdit)
        Assert.assertEquals(original(),db.load(id).prompt)
        Assert.assertEquals(5,db.load(id).letters.size)
    }

    @Test fun v2_enclose(){
        val id=profile()
        station(id)
        val model=show(id)
        icon("Attach photo")
        shows("Enclose a passage")
        shot("265-enclose-menu")
        tap("Enclose a passage")
        // The review is a dialog window, so the shot can't hide a keyboard there. The passage is put in as a paste
        // leaves it, without focusing a field, so no keyboard opens.
        await{model.enclose.review!=null}
        ui.runOnIdle{model.enclose.review!!.let{it.name=GUIDE_CLAUSE_NAME;it.text=GUIDE_CLAUSE}}
        shows("marked as an enclosure")
        shot("266-enclose-review")
        tap("Attach")
        await{model.enclosing?.name==GUIDE_CLAUSE_NAME && model.enclose.review==null}
        ui.onNodeWithTag("letter").performTextReplacement(GUIDE_CLAUSE_LETTER)
        shows("Enclosed with this letter only, as an ordinary letter")
        shot("267-enclose-chip")
        // The letter as Send leaves it, with a reply written for the guide: the chat fixture answers every letter alike.
        ui.runOnIdle{model.enclose.staged=null}
        ui.onNodeWithTag("letter").performTextReplacement("")
        await{model.enclosing==null && model.draft.isEmpty()}
        val t=UUID.randomUUID().toString()
        val receipt=EnclosureFiles(File(app.filesDir,ENCLOSURES_DIR)).write(t,GUIDE_CLAUSE_NAME,GUIDE_CLAUSE,false)
        db.begin(id,t,GUIDE_CLAUSE_LETTER,false,enclosure=receipt)
        db.finish(id,t,true,GUIDE_CLAUSE_REPLY)
        app.changed()
        await{model.book?.letters?.lastOrNull()?.let{it.id==t && it.enclosure==GUIDE_CLAUSE_NAME && it.answer!=null}==true && !model.busy}
        shows("Enclosure · "+GUIDE_CLAUSE_NAME)
        shot("268-enclose-letter")
        click(hasTestTag("enclosure-"+t))
        shows("Sent once with this letter")
        shot("269-enclose-viewer")
        icon("Back")
        await{model.enclose.viewing==null}
    }

    @Test fun v3_lookback(){
        val today=LocalDate.now()
        Assume.assumeFalse("February 29 has no day a year ago",today.monthValue==2 && today.dayOfMonth==29)
        val id=profile()
        // A year of letters about the shop, most of them written around nine in the evening, and one a year ago today.
        // In November and December the page shows this year. Earlier in the year it shows the last one.
        val year=if(today.monthValue>=11)today.year else today.year-1
        val letters=GUIDE_YEAR.map{Triple(stamp(LocalDate.of(year,it.month,it.day),it.hour,it.minute),it.me,it.reply)}+
            Triple(stamp(today.minusYears(1),21,10),GUIDE_ANNIVERSARY,GUIDE_ANNIVERSARY_REPLY)
        for((at,me,reply) in letters.sortedBy{it.first})past(id,at,me,reply)
        val model=show(id)
        await{model.book?.letters?.size==letters.size}
        shows("A year ago today")
        shot("270-onthisday-chat")
        icon("Library")
        scroll(hasText("Year in letters"))
        LookbackDesk.picked=id to year
        tap("Year in letters")
        await{model.page==Page.YEAR}
        await{ui.onAllNodes(hasTestTag("look-year") and hasText(year.toString())).fetchSemanticsNodes().isNotEmpty()}
        await{ui.onAllNodesWithTag("look-letters").fetchSemanticsNodes().isNotEmpty()}
        shot("271-year-top")
        // Scrolled until the line under the first letter shows, so the whole hour panel is above it.
        scroll(hasText("The year opened",substring=true))
        shot("272-year-hour")
        // Scrolled to the button, so On this day and its switch are whole above it.
        scroll(hasText("Ask Tally to look back"))
        shot("273-year-onthisday")
        scroll(hasText("Ask Tally to look back"))
        tap("Ask Tally to look back")
        shows("Ask now · one paid request")
        shot("274-year-review")
        // The owner keeps one excerpt on the phone.
        click(hasTestTag("look-excerpt-5"))
        shows("5 OF 6")
        scroll(hasTestTag("look-excerpt-5"))
        shot("275-year-excerpts")
        tap("Cancel")
        // The letter as the one paid request brings it back, written for the guide: the chat fixture answers every
        // letter alike. It waits as a written look-back, then goes on the tape between turns.
        val record=LookRecord(LOOKBACK_ID+UUID.randomUUID(),year,System.currentTimeMillis(),"ready",letter=GUIDE_LOOKBACK,sent=lookSent(5))
        LookbackStore(db).put(id,record)
        Assert.assertEquals("done",LookbackDesk.deliver(app,id))
        app.changed()
        shows("Read it in chat")
        tap("Read it in chat")
        await{model.page==Page.CHAT && model.book?.letters?.lastOrNull()?.id==record.id && !model.busy}
        shows("Looking back")
        shot("276-year-letter")
    }

    @Test fun v4_postbox(){
        val id=profile()
        postIn=id
        bookshop(id)
        val model=show(id)
        ui.onNodeWithTag("letter").performTextReplacement(GUIDE_POST_LETTER)
        tap("Post it later")
        shows("as when you tap Send")
        tap("Tomorrow 8 AM")
        shows("Posts tomorrow 8 AM")
        shot("277-post-dialog")
        tap("Post it then")
        val store=PostStore(app)
        await{store.list(id).size==1 && model.draft.isEmpty()}
        val w=store.list(id).single()
        // Nothing posts by itself during the run. The scene runs the worker's own attempt at the end.
        WorkManager.getInstance(app).cancelUniqueWork(Postbox.work(w.id))
        await{ui.onAllNodesWithTag("waiting-letter").fetchSemanticsNodes().isNotEmpty()}
        // The toast "Waiting to be posted · …" fades first.
        Thread.sleep(2600)
        shot("278-post-card")
        icon("Library")
        shows("1 letter · ")
        shot("279-post-library")
        tap("Waiting to be posted")
        await{model.page==Page.OUTBOX}
        shows("They wait on this phone")
        shot("280-post-outbox")
        icon("Back")
        await{model.page==Page.CHAT && !model.busy}
        // At its time the letter goes on the tape and is answered as usual. The guide's chat service writes the reply.
        val chat=GuideChat(GUIDE_POST_REPLY)
        app.writingIn=null
        Assert.assertEquals("posted",Postbox.attempt(app,id,w.id,w.due,Transport(chat.client)){false})
        Assert.assertEquals(1,chat.calls)
        await{model.book?.letters?.lastOrNull()?.let{it.id==w.id && it.answer!=null}==true && !model.busy}
        await{ui.onAllNodesWithTag("waiting-letter").fetchSemanticsNodes().isEmpty()}
        shot("281-post-posted")
        Assert.assertTrue(store.list(id).isEmpty())
    }

    // 0.14 · Tally's world. It runs after the 0.13 scenes (the name sorts last). A bet of hers kept since her last letter,
    // an errand she'll look into tomorrow morning and a letter set to post: Settings → Tally’s world shows a switch per
    // source and the next note; View context shows the same note around the letter in the message box. Nothing is sent.
    @Test fun x1_world(){
        val id=profile()
        bookshop(id)
        val today=LocalDate.now()
        Assert.assertTrue(WagerStore(app).create(Wager(UUID.randomUUID().toString(),id,GUIDE_WORLD_BET,"agent",0,stamp(today.plusDays(3),18,0))))
        errandsIn=id
        val errands=ErrandStore(app)
        errands.enable(id,true)
        val errand=Errand(ERRAND_ID+UUID.randomUUID(),id,0,"look",GUIDE_WORLD_ERRAND,stamp(today.plusDays(1),9,0),web=1)
        Assert.assertTrue(errands.create(errand))
        errands.unschedule(errand.id)
        postIn=id
        val w=PostStore(app).add(id,GUIDE_POST_LETTER,stamp(today.plusDays(1),8,0))!!
        WorkManager.getInstance(app).cancelUniqueWork(Postbox.work(w.id))
        val model=show(id)
        ui.onNodeWithTag("letter").performTextReplacement(GUIDE_WORLD_LETTER)
        icon("Settings")
        scroll(hasText("Tally’s world"))
        tap("Tally’s world")
        await{model.page==Page.WORLD}
        shows("SOURCES FOR THIS PROFILE")   // Label() sets its text in capitals
        shows("Another letter from the writer")
        shot("320-world-page")
        icon("Back")
        await{model.page==Page.SETTINGS}
        scroll(hasText("View context"))
        tap("View context")
        shows("Around this letter")
        toEnd()
        shot("321-world-note")
        icon("Back")
        await{model.page==Page.SETTINGS}
    }

    @Test fun v5_chapters(){
        val id=profile()
        val today=LocalDate.now()
        // Four runs of letters with weeks of quiet between them.
        val firsts=GUIDE_CHAPTERS.map{run->run.map{past(id,stamp(today.minusDays(it.days),it.hour,it.minute),it.me,it.reply)}.first()}
        val model=show(id)
        await{model.book?.letters?.size==GUIDE_CHAPTERS.sumOf{it.size}}
        icon("Library")
        scroll(hasText("Chapters"))
        tap("Chapters")
        await{model.page==Page.CHAPTERS}
        val desk=ui.runOnIdle{ViewModelProvider(ui.activity)[ChaptersModel::class.java]}
        await{desk.book==id && desk.kept!=null}
        shows("No chapters yet")
        reach("chapters",hasText("Start a chapter at a letter"))
        shot("282-chapters-empty")
        tap("Split by pauses")
        await{desk.offers?.map{it.start}==firsts}
        shows("Where the letters went quiet")
        shot("283-chapters-pauses")
        tap("Keep these chapters")
        await{desk.offers==null && desk.kept?.map{it.start}==firsts}
        // Let Tally name them. The chat fixture answers with the guide's titles.
        ChapterFixture.reply=GUIDE_CHAPTER_NAMES
        reach("chapters",hasText("Let Tally name them"))
        tap("Let Tally name them")
        shows("Let Tally name them?")
        shot("284-chapters-ask")
        tap("Send")
        await{desk.offers?.size==firsts.size && !desk.running}
        shows("Titles to look over")
        shot("285-chapters-titles")
        tap("Keep these titles")
        await{desk.offers==null && desk.kept?.map{it.title}==GUIDE_CHAPTER_TITLES}
        shows(GUIDE_CHAPTER_TITLES.last())
        shot("286-chapters-list")
        val third=GUIDE_CHAPTER_TITLES[2]
        icon("Edit $third")
        field("chapter-note").performTextReplacement(GUIDE_CHAPTER_NOTE)
        shot("287-chapters-edit")
        tap("Save")
        await{ChapterStore(db).list(id).getOrNull(2)?.note==GUIDE_CHAPTER_NOTE && !desk.busy}
        // A chapter opens at its first letter in chat, under its quiet line.
        tap(third)
        await{model.page==Page.CHAT && ChapterJump.target==null}
        await{ui.onAllNodes(hasTestTag("chapter-line") and hasAnyDescendant(hasText(third))).fetchSemanticsNodes().isNotEmpty()}
        shot("288-chapters-chat")
        // The bound volume adds a contents page and opens each chapter on a new page under its title.
        icon("Library")
        scroll(hasText("Bound volume"))
        tap("Bound volume")
        shows("Make the book")
        scroll(hasText("A contents page follows the title page",substring=true))
        shot("289-chapters-volume")
        tap("Make the book")
        val volume=ui.runOnIdle{ViewModelProvider(ui.activity)[VolumeModel::class.java]}
        await(120000L){volume.state.value is VolumeState.Done}
        val made=(volume.state.value as VolumeState.Done).volume.file
        made.copyTo(File(File(app.filesDir,"guide").apply{mkdirs()},"chapters.pdf"),overwrite=true)
        icon("Back")
        await{model.page==Page.CHAT}
        Assert.assertEquals(GUIDE_CHAPTER_TITLES,ChapterStore(db).list(id).map{it.title})
    }

    // ---- 0.12.3, first shown in the 0.13 guide: a pasted key, and Go with the conversation ----

    @Test fun w1_keys(){
        val id=profile()
        station(id)
        val model=show(id)
        icon("Settings")
        await{model.page==Page.SETTINGS}
        // OpenRouter, which TallyRunner hands to the fixture in KeyChecks.kt: recognized on the phone, nothing sent yet.
        ui.onNodeWithTag("key").performTextReplacement(openRouterKey)
        await{model.route.host==ModelHost.OPENROUTER}
        shows("OpenRouter · Detected")
        shot("300-keys-detected")
        tap("Save changes")
        shows("Tally first sends this key alone")
        shot("301-keys-confirm")
        tap("Save connection")
        await{model.page==Page.CHAT && !model.busy && db.account()?.route?.host==ModelHost.OPENROUTER}
        shot("302-keys-saved")
        // A key several services issue: Tally lists the ones that fit and you tap the one that issued it.
        icon("Settings")
        await{model.page==Page.SETTINGS}
        ui.onNodeWithTag("key").performTextReplacement("sk-"+"0123456789abcdef".repeat(2))
        shows("Which service issued this key?")
        shot("303-keys-which")
        // Every provider, from the green row.
        ui.onNodeWithTag("key").performTextReplacement("")
        icon("Choose provider and model")
        shows("Who writes back?")
        shot("304-keys-providers")
        icon("Back")
        // The scenes after this one start with profile(), which selects Refuseless again.
    }

    @Test fun w2_go(){
        val id=profile()
        station(id)
        app.goAnswer="""{"move":"C7","minutes":0,"note":"You took the center. I’ll take a corner."}"""
        val model=show(id)
        // The phrase in chat: the board opens and the words still go to Tally. The draft is only shown here.
        ui.onNodeWithTag("letter").performTextReplacement("Let’s play Go")
        shows("Opens the Go board")
        shot("310-go-draft")
        ui.onNodeWithTag("letter").performTextReplacement("")
        ui.runOnIdle{model.openGo(id)}
        await{model.page==Page.GO}
        shows("New game")
        tap("9 × 9")
        shot("311-go-new")
        tap("Start as Black")
        shows("Tap an intersection")
        ui.onNodeWithTag("goban").performTouchInput{click(center)}
        shows("Play E5")
        shot("314-go-preview")
        tap("Play E5")
        await{app.go.games(id).singleOrNull()?.let{it.phase==GoPhase.YOURS && it.moves.size==2}==true}
        // A letter written under the board, with a reply written for the guide (the chat fixture answers every letter
        // alike) and the receipt of the picture she saw with it, as GoTalk keeps it.
        val game=app.go.games(id).single()
        val t=UUID.randomUUID().toString()
        db.begin(id,t,GUIDE_GO_LETTER,false)
        db.finish(id,t,true,GUIDE_GO_REPLY)
        db.configure("go/saw/"+t,BoardSeen(game.id,2,boardPosition(game)).pack())
        app.changed()
        await{model.book?.letters?.lastOrNull()?.id==t && !model.busy}
        // On a phone the letters start folded under the board, with the last lines of her latest reply.
        shows("somewhere to retreat to")
        Assert.assertTrue(ui.onAllNodes(hasContentDescription("Show letters")).fetchSemanticsNodes().isNotEmpty())
        shot("312-go-board")
        ui.runOnIdle{model.closePage()}
        await{model.page==Page.CHAT}
        shows("Go · your move")
        shows("Tally saw the board · move 2")
        shot("313-go-chat")
    }
}

// The guide's fictional run: a bar chart in matplotlib's default look, as runs.plot.bar would save it.
fun guideChart():Bitmap{
    val w=640;val h=480
    val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
    val c=Canvas(bitmap)
    c.drawColor(android.graphics.Color.WHITE)
    val text=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{color=android.graphics.Color.BLACK;textSize=17f}
    val line=android.graphics.Paint().apply{color=android.graphics.Color.BLACK;strokeWidth=1.5f;style=android.graphics.Paint.Style.STROKE}
    val blue=android.graphics.Paint().apply{color=android.graphics.Color.rgb(31,119,180)}
    val left=80f;val right=w-64f;val top=58f;val base=h-82f
    val runs=listOf("Mon" to 31,"Tue" to 29,"Wed" to 33,"Thu" to 30,"Fri" to 34)
    val scale=(base-top)/36f
    val span=(right-left)/runs.size
    for(tick in 0..35 step 5){
        val y=base-tick*scale
        c.drawLine(left-6f,y,left,y,line)
        c.drawText(tick.toString(),left-12f-text.measureText(tick.toString()),y+6f,text)
    }
    runs.forEachIndexed{i,(day,minutes)->
        val x=left+span*i+span*0.25f
        c.drawRect(x,base-minutes*scale,x+span*0.5f,base,blue)
        c.save();c.rotate(-90f,x+span*0.25f+6f,base+44f)
        c.drawText(day,x+span*0.25f+6f-text.measureText(day)/2f,base+44f,text)
        c.restore()
    }
    c.drawRect(left,top,right,base,line)
    c.drawRect(right-122f,top+12f,right-12f,top+46f,line)
    c.drawRect(right-112f,top+22f,right-84f,top+36f,blue)
    c.drawText("minutes",right-76f,top+35f,text)
    c.drawText("day",(left+right)/2f-text.measureText("day")/2f,h-14f,text)
    return bitmap
}

// The 0.12 scenes' fictional words.
private const val GUIDE_SIGN_LETTER="The sign painter came by yesterday with three sketches. One has the name in gold on green, one is all lowercase "+
    "in white, and one has a little lamp drawn where the dot of the i should be. I keep looking at the third and then feeling silly "+
    "about it. My sister says a sign should be read from across the concourse by someone in a hurry, and she is right. But the people "+
    "I want are not in a hurry. They are the ones who have missed something, or are early for something, or have nowhere to be until "+
    "the last train. No rush with this one. Think it over and tell me which sign you would stop for."
private const val GUIDE_LEASE="Lease, clause 7. Retail units may trade until 00:30. Deliveries before 06:00 only, through the east gate."
private const val GUIDE_SPECIALIST="Midnight is a reasonable default, but it isn’t the obvious choice here. The last train leaves at 00:20 [1], "+
    "so a midnight close turns away anyone waiting for it, and the café next door has shut by then [1]. Clause 7 allows trading until "+
    "00:30 [3], which would cover that train. The earlier exchange describes a lit, empty waiting room late at night [2]. That suggests "+
    "few customers after eleven, so each late hour may cost more in staff than it earns.\n\nWorth checking: footfall on the concourse "+
    "after 23:00, whether late trading needs the station’s approval, and how staff get home after the last train. The passages don’t say."
private const val GUIDE_EXCERPT="Midnight is a reasonable default, but it isn’t the obvious choice here. The last train leaves at 00:20, "+
    "so a midnight close turns away anyone waiting for it. Clause 7 allows trading until 00:30, which would cover that train. "+
    "Few customers after eleven, so each late hour may cost more in staff than it earns."
private const val GUIDE_ASK_TALLY="Should we stay open for the last train?"
private const val GUIDE_TALLY_REPLY="Stay open for it. The specialist’s arithmetic holds: the lease runs to 00:30 and the last train leaves "+
    "at 00:20 [1]. Where I part ways is the cost. Those twenty minutes are the reason the shop exists. Someone on that platform has "+
    "nowhere warm to wait, and you would be the one light on the concourse. Close at half past twelve, and put the time on the door."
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

// The chat provider for a scene that shows a written reply: one streamed answer to every letter.
private class GuideChat(val reply:String){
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

// The 0.13 scenes' fictional words.
// Try a voice: the chat fixture answers a letter that ends with this question in two plain sentences.
private const val GUIDE_KIOSK_LETTER="We have the lease on the old kiosk by platform two. Which name would suit a bookshop in a railway station?"
private const val GUIDE_KIOSK_REPLY="A station already has a vocabulary of its own: platforms, departures, the last train, the waiting room. "+
    "I’d borrow from it rather than invent. The Waiting Room has a warmth to it, and it tells people exactly where to find you."
private const val GUIDE_TRIAL_LINE="This month, keep every letter short: two sentences at most, the practical answer first."
// Enclosures.
private const val GUIDE_CLAUSE_NAME="Lease, clause 7"
private const val GUIDE_CLAUSE="Clause 7. Hours of trading.\n7.1 Retail units may trade until 00:30.\n7.2 Deliveries before 06:00 only, through the east gate.\n"+
    "7.3 The tenant keeps the frontage lit during trading hours and clear of stock at all times.\n"+
    "7.4 Signage above the fascia needs the station manager’s written consent."
private const val GUIDE_CLAUSE_LETTER="The landlord sent the lease at last. Is clause 7 as harmless as it looks?"
private const val GUIDE_CLAUSE_REPLY="Mostly. Trading until half past twelve covers your last train, and dawn deliveries suit a shop that sleeps late. "+
    "Read 7.4 twice: the sign above the window needs the station manager’s consent in writing, so ask before the painter starts on the gold leaf."
// Year in letters: one year of the shop, and a letter a year ago today.
private class GuideDated(val month:Int,val day:Int,val hour:Int,val minute:Int,val me:String,val reply:String)
private val GUIDE_YEAR=listOf(
    GuideDated(1,12,21,10,"This is the year I open the bookshop. I have a name, a sister with opinions and no shop.",
        "That’s the right order. The name comes first, and the shop catches up."),
    GuideDated(2,2,20,55,"The station agreed to show me the old kiosk on Saturday.","Measure the window first. The window is the shop."),
    GuideDated(3,7,21,5,"I signed the lease. Twelve feet of counter and a radiator that knocks.","Name the radiator. Every good shop needs a ghost."),
    GuideDated(4,18,21,30,"The shelves came today, an inch too tall.","Then the books get a little headroom, and so do you."),
    GuideDated(5,9,21,15,"Opening night. Eleven customers, and one of them was the nurse.","Of course she came. Did she buy anything, or only read standing up?"),
    GuideDated(5,10,21,40,"She came back tonight and asked whether we’d be open when her shift ends.","Then you know your hours. Stay open for the 2:40."),
    GuideDated(5,11,21,5,"New sign on the door: Open until the last train.","The best sign in the station."),
    GuideDated(6,21,22,5,"The longest day of the year, and I barely saw it from behind the counter.","Then you had the best seat for the longest dusk."),
    GuideDated(7,14,9,20,"A morning letter for once. The delivery came early and I’m wide awake.","Mornings suit you more than you admit."),
    GuideDated(8,3,21,20,"The heat has made everyone strange. A man came in at midnight and asked whether we had anything about lighthouses. "+
        "He stood by the window for an hour reading about the keepers who went mad from the light and the waiting, then put the book back "+
        "and bought a cookbook instead. I keep thinking about him, and about what he was going to cook, and for whom.",
        "He bought it for the keeper who didn’t go mad. Every lighthouse had one."),
    GuideDated(9,14,20,50,"The first cold night. People stay longer when it’s cold.","Put a kettle behind the counter. Warmth sells books."),
    GuideDated(10,31,21,45,"Halloween on the late platform. Three witches bought poetry.","Naturally. Witches read poetry for the meter."))
private const val GUIDE_ANNIVERSARY="The snow came early this year. I keep thinking about a shop of my own."
private const val GUIDE_ANNIVERSARY_REPLY="Then the lamps go on early too. What kind of shop?"
private const val GUIDE_LOOKBACK="What a year to look back on. It opened with a name and no shop, and lately three witches have been buying poetry "+
    "on the late platform. In between came a lease for twelve feet of counter, shelves an inch too tall and an opening night with eleven customers. "+
    "You wrote most often around nine in the evening, which I take to be the hour the shop goes quiet. Your longest letter was about the man who "+
    "read about lighthouse keepers for an hour and bought a cookbook. I still think he bought it for the keeper who didn’t go mad. "+
    "Here’s to another year of late trains."
// Post it later.
private const val GUIDE_POST_LETTER="I finished the window display tonight: the old departures board, with our hours chalked in where the trains used to be. "+
    "Read this with your coffee and tell me honestly whether it’s too clever."
private const val GUIDE_POST_REPLY="Not too clever. A departures board tells people the shop keeps the station’s hours, which is the whole idea. "+
    "I’d chalk one more line under the last train: Still open."
// Tally's world (0.14): a bet of hers, an errand and the letter in the message box.
private const val GUIDE_WORLD_BET="The sign painter finishes before the first snow"
private const val GUIDE_WORLD_ERRAND="the station’s rules for a sign above the shop front"
private const val GUIDE_WORLD_LETTER="The painter came back with the gold leaf. Shall we let him start on the sign this week?"
// Chapters: four runs of letters with weeks of quiet between them, and the titles Tally gives them.
private class GuideAgo(val days:Long,val hour:Int,val minute:Int,val me:String,val reply:String)
private val GUIDE_CHAPTERS=listOf(
    listOf(GuideAgo(130,21,5,"Help me name a bookshop that only opens after dark. Nothing too cute.",
            "The Night Shelf. I’m picturing a nurse on the second shift finding a good novel at two in the morning."),
        GuideAgo(129,21,30,"Keep the nurse. Put the shop inside a railway station. What changes?",
            "Then it becomes The Last Platform. The hours can follow the departures board, and the nurse reads while she waits for the 2:40."),
        GuideAgo(127,20,50,"My sister says the name should be practical, something people can find on a map.",
            "She has a point. A practical name can still carry a mood. What would people say when they give directions to it?"),
        GuideAgo(126,21,15,"They would say: the bookshop by platform two. Maybe that is the name.",
            "Then you already have it. Paint it small, and let the lamp do the rest.")),
    listOf(GuideAgo(95,21,0,"The station showed me the old kiosk today. It still has its ticket window.",
            "Keep the window. People will want to buy a book through it."),
        GuideAgo(94,21,40,"I signed the lease. Twelve feet of counter and a radiator that knocks.","Name the radiator. Every good shop needs a ghost."),
        GuideAgo(92,20,35,"The shelves came, an inch too tall for the ceiling.","Then the books get a little headroom, and so do you."),
        GuideAgo(91,21,20,"The sign painter wants gold on green. I want a lamp over the i.",
            "Have both. Gold for the name, and the lamp for the people who look twice.")),
    listOf(GuideAgo(60,22,10,"We opened tonight. Eleven customers, and one of them was a nurse, I swear.",
            "Of course she came. Did she buy anything, or only read standing up?"),
        GuideAgo(59,21,25,"She bought a novel and asked whether we’d be open when her shift ends.","Then you know your hours. Stay open for the 2:40."),
        GuideAgo(57,21,5,"A man asked for books about lighthouses and bought a cookbook.",
            "He was buying it for the keeper who didn’t go mad. Every lighthouse had one."),
        GuideAgo(56,21,50,"The till balanced on the first try. I may frame the receipt.","Frame it next to the lease. Those two are the whole story so far.")),
    listOf(GuideAgo(20,21,15,"The first cold night. People stay longer when it’s cold.","Put a kettle behind the counter. Warmth sells books."),
        GuideAgo(18,20,40,"The kettle worked. Someone read a whole chapter by the radiator.","The radiator is earning its name."),
        GuideAgo(17,21,35,"Snow on the tracks tonight, and the last train came in late and full.",
            "Then the shop was the warmest room in the station. That was the idea.")))
private val GUIDE_CHAPTER_TITLES=listOf("A shop with no name","The kiosk by platform two","Eleven customers and a nurse","When the cold came")
private val GUIDE_CHAPTER_NAMES="""{"chapters":[{"start":1,"title":"A shop with no name"},{"start":5,"title":"The kiosk by platform two"},"""+
    """{"start":9,"title":"Eleven customers and a nurse"},{"start":13,"title":"When the cold came"}]}"""
private const val GUIDE_CHAPTER_NOTE="The first nights behind the counter."
// Go and the conversation as one.
private const val GUIDE_GO_LETTER="What do you make of my opening?"
private const val GUIDE_GO_REPLY="A sensible start. The center is never wasted on nine by nine. I went to the corner because it’s quieter there, "+
    "and I like to have somewhere to retreat to. Your move, and take your time."
