package org.wholemachine.tally

import android.app.AlarmManager
import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

// A harmless worker: it only notes when it ran.
class OnTimeProbe(ctx:Context,params:WorkerParameters):Worker(ctx,params){
    override fun doWork():Result{
        inputData.getString("token")?.let{ran.putIfAbsent(it,System.currentTimeMillis())}
        return Result.success()
    }
    companion object{val ran=ConcurrentHashMap<String,Long>()}
}

// OnTime.kt in Doze. The device is forced idle, a probe is timed 20 s ahead through OnTime.enqueue, and it must run
// within about 30 s, moved by its alarm. Under instrumentation this process stays awake, so WorkManager's in-process
// timer would run the probe at its time even in Doze, which a sleeping phone's process doesn't. So the check moves
// WorkManager's own time to 45 s (25 s past the alarm, still the alarm's own work: ONTIME_EARLY) and only the alarm can
// run it at 20 s. Run it alone: in Doze Android allows an app about seven allow-while-idle alarms an hour.
@RunWith(AndroidJUnit4::class)
class OnTimeChecks {
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as TallyApp
    private fun shell(cmd:String)=ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(cmd))
        .bufferedReader().use{it.readText()}

    @Test fun aTimedWorkRunsAtItsAlarmInDoze(){
        Assume.assumeTrue("Alarms move timed work from Android 12",Build.VERSION.SDK_INT>=Build.VERSION_CODES.S)
        assertTrue("USE_EXACT_ALARM (Android 13+) or SCHEDULE_EXACT_ALARM (12) is granted",
            app.getSystemService(AlarmManager::class.java).canScheduleExactAlarms())
        val token=UUID.randomUUID().toString()
        val name="ontime-check-$token"
        val work=WorkManager.getInstance(app)
        val deep=shell("dumpsys deviceidle enabled deep").trim()=="1"
        try{
            if(!deep)shell("dumpsys deviceidle enable deep")
            shell("dumpsys battery unplug")
            val idle=shell("dumpsys deviceidle force-idle")
            assertTrue(idle,idle.contains("deep idle",true) && !idle.contains("Unable",true))
            val start=System.currentTimeMillis()
            val t=Timed(name,OnTimeProbe::class.java,workDataOf("token" to token),start+20_000L)
            OnTime.enqueue(app,t)
            val id=work.getWorkInfosForUniqueWork(name).get().single().id
            assertEquals(WorkManager.UpdateResult.APPLIED_IMMEDIATELY,
                work.updateWork(t.copy(at=start+45_000L).request(System.currentTimeMillis(),Build.VERSION.SDK_INT,id=id)).get())
            while(System.currentTimeMillis()-start<40_000L && OnTimeProbe.ran[token]==null)Thread.sleep(200)
            val ran=OnTimeProbe.ran[token]
            assertNotNull("The probe didn't run within 40 s in Doze. If this app's allow-while-idle alarms used up their "+
                "allowance (about seven an hour in Doze), run OnTimeChecks alone.",ran)
            val after=ran!!-start
            assertTrue("The probe ran $after ms after it was timed, not at its alarm (20 s)",after in 19_500L..32_000L)
            // The check's own update, then the alarm's.
            assertEquals(2,work.getWorkInfosForUniqueWork(name).get().single().generation)
        }finally{
            shell("dumpsys deviceidle unforce")
            shell("dumpsys battery reset")
            if(!deep)shell("dumpsys deviceidle disable deep")
            OnTime.cancel(app,name)
        }
    }
}
