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
    @After fun reset(){
        if(!guide)return
        app.e2bServer=null
        app.timingOutput="""{"action":"reply"}"""
        WagerSeed.pending=null;WagerSeed.kept=null
        WorkManager.getInstance(app).cancelAllWorkByTag("wagers")
        app.switches.save(emptySet())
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
