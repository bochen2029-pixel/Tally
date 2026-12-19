package org.wholemachine.tally

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.runtime.Composable

// Errands: questions Tally looks into later and writes back about. Its files: Errands.kt, ErrandText.kt, ErrandWork.kt
// and this one. Fully removable after 0.14 (the drill). design-014: each lane writes only directly below its own marker.
object ErrandsFeature:Feature {
    override val id="errands"
    override val breaker=Module.ERRANDS
    override val worldTitle="Errands"
    // It looks things up on today's web, with today's model: not in a profile of another time (Era.kt).
    override val present=true

    // ·· navigation and chat (lane shell)
    override val pages get()=listOf(FeaturePage(Page.ERRANDS){ErrandsPage(it)})
    @Composable override fun LibraryRows(vm:HomeModel){
        if(vm.app.allows(Module.ERRANDS))Options("Errands","Questions Tally looks into later",Icons.Outlined.TravelExplore){vm.page=Page.ERRANDS}
    }
    // An errand's letter cites its sources: read aloud, the [1] marks are left out.
    override fun mark(e:Exchange)=if(isErrand(e.id))LetterMark(id,"Errand",cited=true) else null
    // The sources of an errand's letter (with the breaker off too), Check again under a reply that used sources, or her
    // promise to look into something under one that didn't (ErrandPromise.kt).
    @Composable override fun UnderReply(vm:HomeModel,book:LetterBook,e:Exchange,text:String,free:Boolean){
        if(e.answer!=null && text.isNotEmpty())ErrandLine(vm,book,e,text,free)
    }
    // Also beside a page Send opens for the draft without sending it: "Look into whether my inbox has…" asks my records
    // now or, as an errand, later. Not beside the Go board, which sends the draft as a letter too.
    @Composable override fun AboveComposer(vm:HomeModel,book:LetterBook,free:Boolean,claim:DraftClaim?){
        if((claim==null || claim.exclusive) && vm.drafting(book) && vm.app.allows(Module.ERRANDS))ErrandHint(vm,book,free)
    }

    // ·· lifecycle (lane shell)
    // Planned errands get their work again if it is missing (after a restore, at start, back on). Work queued stays.
    override fun recover(app:TallyApp){ErrandStore(app).recover()}
    // A letter written while an exchange was open arrives once it is over, between turns (errandMayFollow). Before that,
    // a profile that keeps her promises without asking keeps the newest reply's (ErrandPromise.kt).
    override fun chatFree(app:TallyApp,book:String){
        val store=ErrandStore(app)
        if(!app.allows(Module.ERRANDS) || !store.enabled(book))return
        runCatching{keepErrandPromiseQuietly(app,book)}
        val ready=store.waiting(book).takeIf{it.isNotEmpty()} ?:return
        val b=app.tape.load(book)
        if(b.pending!=null || b.resting?.let{errandMayFollow("ask",it.pause)}==false)return
        for(e in ready)ErrandRunner(app,Transport(app.client)).run(e.id)
    }

    // ·· keeping (lane keep)
    // The lit window: an errand writes back like a Write first letter, so there is smoke while one is planned, running
    // or written, as long as errands are on for this profile.
    override fun window(app:TallyApp,book:String,now:Long):WindowSignal? = if(!ErrandStore(app).enabled(book))null
        else app.tape.readableDatabase.rawQuery("SELECT 1 FROM errands WHERE book=? AND state IN ('planned','running','ready') LIMIT 1",
            arrayOf(book)).use{if(it.moveToFirst())WindowSignal(plans=true) else null}

    // ·· Tally's world (the source is ErrandsWorld.kt; the lead links it here)
    override fun world(ctx:WorldContext)=errandsWorld(ctx)

}
