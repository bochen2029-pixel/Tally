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
import androidx.compose.ui.test.*
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.*
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import java.time.LocalDate
import java.util.UUID

// The guide's scenes of the app's core: dates on letters, Keep a copy, the lit window, usage, pasted keys and Tally's
// world. The kit and how to run them: GuideKit.kt.
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class GuideShots:GuideKit() {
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

    // 0.14 · Tally's world. It runs after the other core scenes (the name sorts last). Each source seeds its own part
    // (GuideFixture.world): a bet of hers kept since her last letter, an errand she'll look into tomorrow morning and a
    // letter set to post. Settings → Tally’s world shows a switch per source and the next note; View context shows the
    // same note around the letter in the message box. Nothing is sent.
    @Test fun x1_world(){
        val id=profile()
        bookshop(id)
        val today=LocalDate.now()
        val seen=guideFixtures().mapNotNull{it.world(this,id,today)}
        val model=show(id)
        ui.onNodeWithTag("letter").performTextReplacement(GUIDE_WORLD_LETTER)
        icon("Settings")
        scroll(hasText("Tally’s world"))
        tap("Tally’s world")
        await{model.page==Page.WORLD}
        shows("SOURCES FOR THIS PROFILE")   // Label() sets its text in capitals
        for(s in seen)shows(s)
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
}

// Tally's world (0.14): the letter in the message box.
private const val GUIDE_WORLD_LETTER="The painter came back with the gold leaf. Shall we let him start on the sign this week?"
