package org.wholemachine.tally

import android.content.Context
import androidx.work.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

// A worker the decisions name. It never runs here.
class OnTimeTestWorker(ctx:Context,params:WorkerParameters):Worker(ctx,params){override fun doWork()=Result.success()}

// OnTime.kt's pure decisions: how a timed work is enqueued (due now or later, by Android version), what its alarm
// carries, and what the alarm does with each state of its unique work, from fake WorkInfos.
class OnTimeTests {
    private val now=1_766_052_000_000L
    private val input=workDataOf("book" to "b1","turn" to "t1","owner" to true,"seq" to 12L,"rev" to 3)
    private fun timed(at:Long,network:Boolean=false,retry:Long=0L)=
        Timed("unique-1",OnTimeTestWorker::class.java,input,at,network,setOf("group"),retry)
    private fun info(state:WorkInfo.State,next:Long=Long.MAX_VALUE,id:UUID=UUID.randomUUID(),tags:Set<String> = emptySet())=
        WorkInfo(id,state,tags,Data.EMPTY,Data.EMPTY,0,0,Constraints.NONE,0L,null,next)

    @Test fun dueLaterIsEnqueuedAsBefore(){
        val plan=onTimePlan(now+60_000L,now,36)
        assertEquals(60_000L,plan.delay)
        assertFalse(plan.expedited)
        val spec=timed(now+60_000L,network=true,retry=600_000L).request(now,36).workSpec
        assertEquals(60_000L,spec.initialDelay)
        assertFalse(spec.expedited)
        assertEquals(NetworkType.CONNECTED,spec.constraints.requiredNetworkType)
        assertEquals(BackoffPolicy.LINEAR,spec.backoffPolicy)
        assertEquals(600_000L,spec.backoffDelayDuration)
        assertEquals(input,spec.input)
        assertEquals(OnTimeTestWorker::class.java.name,spec.workerClassName)
        // Without a connection or a retry it is the plain request it was.
        val plain=timed(now+1L).request(now,36)
        assertEquals(setOf("group",OnTimeTestWorker::class.java.name),plain.tags)
        assertEquals(NetworkType.NOT_REQUIRED,plain.workSpec.constraints.requiredNetworkType)
        assertEquals(BackoffPolicy.EXPONENTIAL,plain.workSpec.backoffPolicy)
        assertEquals(WorkRequest.DEFAULT_BACKOFF_DELAY_MILLIS,plain.workSpec.backoffDelayDuration)
    }

    @Test fun dueNowIsExpeditedFromAndroid12(){
        for(at in listOf(now,now-5_000L,0L)){
            val spec=timed(at).request(now,31).workSpec
            assertEquals(0L,spec.initialDelay)
            assertTrue(spec.expedited)
            assertEquals(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST,spec.outOfQuotaPolicy)
            // Before Android 12 an expedited worker would need a foreground notification: plainly, as today.
            val old=timed(at).request(now,30).workSpec
            assertEquals(0L,old.initialDelay)
            assertFalse(old.expedited)
        }
        assertTrue(onTimePlan(now,now,37).expedited)
        assertFalse(onTimePlan(now,now,26).expedited)
    }

    @Test fun theAlarmPromotesTheSameWork(){
        val id=UUID.randomUUID()
        val t=timed(now+3_600_000L,network=true,retry=600_000L)
        val r=t.request(now,34,promote=true,id=id)
        assertEquals(id,r.id)
        assertEquals(0L,r.workSpec.initialDelay)
        assertTrue(r.workSpec.expedited)
        assertEquals(NetworkType.CONNECTED,r.workSpec.constraints.requiredNetworkType)
        assertEquals(BackoffPolicy.LINEAR,r.workSpec.backoffPolicy)
        assertEquals(600_000L,r.workSpec.backoffDelayDuration)
        assertEquals(input,r.workSpec.input)
        assertTrue("group" in r.tags)
        val old=t.request(now,30,promote=true).workSpec
        assertEquals(0L,old.initialDelay)
        assertFalse(old.expedited)
    }

    @Test fun anAlarmCarriesItsWorkWhole(){
        val t=timed(now+90_000L,network=true,retry=600_000L)
        assertEquals(t,unpackTimed(t.pack()))
        val bare=Timed("unique-2",OnTimeTestWorker::class.java,Data.EMPTY,now)
        assertEquals(bare,unpackTimed(bare.pack()))
        assertNull(unpackTimed(null))
        assertNull(unpackTimed(""))
        assertNull(unpackTimed("{}"))
        // A worker this build doesn't have (an alarm set by an older version): nothing to move.
        assertNull(unpackTimed(t.pack().replace(OnTimeTestWorker::class.java.name,"org.wholemachine.tally.Gone")))
    }

    @Test fun theAlarmMovesOnlyWorkStillWaiting(){
        val id=UUID.randomUUID()
        // Waiting on its delay, counted by WorkManager from a moment after the alarm was set: the alarm's own work, now.
        onTimeMove(listOf(info(WorkInfo.State.ENQUEUED,now+40L,id)),now,now).let{
            assertEquals(OnTimeStep.PROMOTE,it.step)
            assertEquals(id,it.id)
        }
        // The alarm came late (Android held it back), or the work's time passed anyway.
        assertEquals(OnTimeStep.PROMOTE,onTimeMove(listOf(info(WorkInfo.State.ENQUEUED,now)),now,now+600_000L).step)
        // A run in progress is never touched. Finished, cancelled or gone, the work never comes back.
        for(s in listOf(WorkInfo.State.RUNNING,WorkInfo.State.SUCCEEDED,WorkInfo.State.FAILED,WorkInfo.State.CANCELLED,WorkInfo.State.BLOCKED))
            assertEquals(s.name,OnTimeStep.NONE,onTimeMove(listOf(info(s,now)),now,now).step)
        assertEquals(OnTimeStep.NONE,onTimeMove(emptyList(),now,now).step)
        assertEquals(OnTimeStep.NONE,onTimeMove(listOf(info(WorkInfo.State.RUNNING),info(WorkInfo.State.ENQUEUED,now)),now,now).step)
        // An earlier cancelled one beside the waiting one changes nothing.
        assertEquals(OnTimeStep.PROMOTE,
            onTimeMove(listOf(info(WorkInfo.State.CANCELLED,0L),info(WorkInfo.State.ENQUEUED,now+40L)),now,now).step)
        // Enqueued without a time it could run at: left to WorkManager.
        assertEquals(OnTimeStep.NONE,onTimeMove(listOf(info(WorkInfo.State.ENQUEUED)),now,now).step)
    }

    @Test fun anAlarmBeforeTheWorksOwnTimeComesBackThen(){
        // Kept from an earlier enqueue with a later time, or waiting out a retry.
        val later=now+3_600_000L
        onTimeMove(listOf(info(WorkInfo.State.ENQUEUED,later)),now,now).let{
            assertEquals(OnTimeStep.REARM,it.step)
            assertEquals(later,it.at)
        }
        // Fired before its own time (the clock was set back): it waits for the work's time.
        onTimeMove(listOf(info(WorkInfo.State.ENQUEUED,now+20_000L)),now+20_000L,now).let{
            assertEquals(OnTimeStep.REARM,it.step)
            assertEquals(now+20_000L,it.at)
        }
        // Up to ONTIME_EARLY after the alarm's time the work is the alarm's own.
        assertEquals(OnTimeStep.PROMOTE,onTimeMove(listOf(info(WorkInfo.State.ENQUEUED,now+ONTIME_EARLY)),now,now).step)
        assertEquals(OnTimeStep.REARM,onTimeMove(listOf(info(WorkInfo.State.ENQUEUED,now+ONTIME_EARLY+1)),now,now).step)
    }

    @Test fun theLookStaysWhileOtherWorkRuns(){
        val look=info(WorkInfo.State.RUNNING,tags=setOf(OnTime.CHECK))
        // Only looks running (another alarm's among them): nothing to keep awake, so two never wait on each other.
        assertFalse(onTimeGuards(emptyList()))
        assertFalse(onTimeGuards(listOf(look,info(WorkInfo.State.RUNNING,tags=setOf(OnTime.CHECK)))))
        // A letter WorkManager started in this process, or a sweep: the look stays.
        assertTrue(onTimeGuards(listOf(look,info(WorkInfo.State.RUNNING,tags=setOf("group")))))
        assertFalse(onTimeGuards(listOf(look,info(WorkInfo.State.SUCCEEDED,tags=setOf("group")))))
    }
}
