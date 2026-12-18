package org.wholemachine.tally

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.*
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.*
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import java.util.UUID

// The workshop and its kept results in the illustrated phone guide (GuideKit), with the guide's fictional chart.
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class WorkshopShots:GuideKit() {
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

    @Test fun u4_results(){
        val id=profile()
        val model=show(id)
        WorkshopGuide.clean(this)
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
}

// The workshop in the scenes every feature shares: the E2B fixture and the kept results a scene leaves.
object WorkshopGuide:GuideFixture {
    override fun reset(kit:GuideKit){
        kit.app.e2bServer=null
        clean(kit)
    }
    // The results and the monthly limit as a fresh install has them.
    fun clean(kit:GuideKit){
        val w=kit.db.writableDatabase
        resultsReady(w)
        w.execSQL("DELETE FROM workshop_time")
        w.execSQL("DELETE FROM results")
        kit.db.configure(MONTH_KEY,"0")
        File(kit.app.filesDir,RESULTS_DIR).deleteRecursively()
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
