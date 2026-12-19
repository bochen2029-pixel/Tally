package org.wholemachine.tally

import androidx.compose.runtime.Composable
import androidx.work.WorkManager

// The agenda and Write first (Module.FIRST requires it). Its files: Agenda.kt, Wakes.kt, CalendarUi.kt and this one.
// Agenda.kt also holds core helpers (localDate, day, the between-turns rule errandMayFollow); they stay put until the
// agenda becomes removable. design-014: each lane writes only directly below its own marker.
object AgendaFeature:Feature {
    override val id="agenda"
    override val breaker=Module.SCHEDULE
    override val worldTitle="Agenda"

    // ·· navigation and chat (lane shell)
    // Under her reply: a promise to write, kept as a Write first letter, with Cancel (AgendaPromise.kt).
    @Composable override fun UnderReply(vm:HomeModel,book:LetterBook,e:Exchange,text:String,free:Boolean){
        if(e.answer!=null && !e.outgoing && text.isNotEmpty() && vm.app.allows(Module.SCHEDULE))AgendaPromiseRow(vm,book,e,text,free)
    }

    // ·· lifecycle (lane shell)
    // After a restore (which cancelled all work), at start and with the breaker back on: the sweep, and the work of
    // each open item with a time where it is missing. Work already queued stays as it is, so a Write first letter
    // being written isn't stopped and an item held by quiet hours keeps its new time. Nothing is installed for a
    // phone with no open items and Write first off everywhere.
    override fun recover(app:TallyApp){
        if(!app.allows(Module.SCHEDULE))return
        val open=app.tape.agenda().filter{it.state=="open" && it.due!=null}
        if(open.isEmpty() && app.tape.library().none{app.tape.awake(it.id)})return
        Wakes.install(app)
        val work=WorkManager.getInstance(app)
        for(p in open)if(runCatching{work.getWorkInfosForUniqueWork("tally-due-"+p.id).get().all{it.state.isFinished}}.getOrDefault(false))
            Wakes.schedule(app,p)
    }
    // An exchange has ended: her newest reply's promise to write becomes a Write first letter, once (AgendaPromise.kt).
    override fun chatFree(app:TallyApp,book:String){
        if(app.allows(Module.SCHEDULE))runCatching{keepLetterPromise(app,book)}
    }
    // One more letter of hers for another feature (check-ins, design-checkin §2.1): a Write first plan due at at, made
    // now and run by its own worker (at once and expedited when due now), through every gate a Write first letter
    // passes. Origin "model": her voice on the tape, the 9-to-9 daytime, one open automatic letter at a time
    // (secondFollowUp, both ways), L3 (AgendaVoice) and the JEV initiative review.
    override fun writeFirst(app:TallyApp,book:String,id:String,topic:String,at:Long):Boolean{
        if(!app.allows(Module.FIRST) || !app.tape.awake(book) || app.tape.currentId()!=book || topic.isBlank())return false
        val p=Plan(id,book,topic.trim(),at,"wake",origin="model")
        if(!app.tape.add(p))return false
        Wakes.schedule(app,p)
        app.changed()
        return true
    }

    // ·· keeping (lane keep)
    // The lit window: smoke while Write first has a letter planned for this profile. With Write first off for the
    // profile, an item planned before waits unwritten (AgendaWorker), so it is no plan, as in Tally's world (AgendaWorld).
    override fun window(app:TallyApp,book:String,now:Long):WindowSignal? = if(!app.allows(Module.FIRST) || !app.tape.awake(book))null
        else app.tape.readableDatabase.rawQuery("SELECT 1 FROM agenda WHERE book=? AND mode='wake' AND state='open' LIMIT 1",
            arrayOf(book)).use{if(it.moveToFirst())WindowSignal(plans=true) else null}

    // ·· Tally's world (the source is AgendaWorld.kt; the lead links it here)
    override fun world(ctx:WorldContext)=agendaWorld(ctx)

}
