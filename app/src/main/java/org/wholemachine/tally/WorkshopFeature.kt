package org.wholemachine.tally

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

// The workshop, a temporary E2B computer for one task, and its kept results. Its files: Workshop.kt, WorkshopBox.kt,
// Results.kt, ResultStore.kt and this one. Not a source of Tally's world: output the owner shares closes the loop.
// design-014: each lane writes only directly below its own marker.
object WorkshopFeature:Feature {
    override val id="workshop"
    override val breaker=Module.WORKSHOP
    // A computer of today's and today's model drafting its task: not in a profile of another time (Era.kt).
    override val present=true

    // ·· navigation and chat (lane shell)
    override val pages get()=listOf(FeaturePage(Page.WORKSHOP){WorkshopPage(it)},FeaturePage(Page.RESULTS){ResultsPage(it)})
    @Composable override fun LibraryRows(vm:HomeModel){
        if(vm.app.allows(Module.WORKSHOP))Options("Workshop","A temporary computer for one task",Icons.Outlined.Build){vm.openWorkshop(null)}
        // Kept results stay readable with the workshop off. Their page disables Run again and Ask.
        Options("Workshop results","Saved runs and where they came from",Icons.Outlined.Inventory2){vm.page=Page.RESULTS}
    }
    // A task for the workshop in the draft: Send opens the workshop with it, and nothing runs until the owner approves.
    override fun claim(vm:HomeModel,book:LetterBook,draft:String):DraftClaim?{
        if((book.queued.isNotEmpty() && !vm.sending) || !vm.app.allows(Module.WORKSHOP))return null
        val invite=workshopInvitation(draft) ?:return null
        return DraftClaim("open the workshop",true,{
            Minor("Open the workshop · Nothing runs until you approve",Modifier.padding(horizontal=edge,vertical=7.dp),Leaf)
        }){it.openWorkshop(invite)}
    }

    // ·· lifecycle (lane shell)
    // An E2B session whose closure wasn't confirmed, like a Kernel session: this phone's own.
    override fun recover(app:TallyApp){
        val desk=WorkshopSessions(app)
        for(book in app.getSharedPreferences("workshop-cleanup",Context.MODE_PRIVATE).all.keys)
            desk.pending(book)?.let{desk.enqueue(it,true)}
    }

    // ·· keeping (lane keep)
    // Kept results travel in Keep a copy, stored as they are: provenance.json and the returned files. Their rows travel
    // in tally.db.
    override val copyDirs=listOf(CopyDir(RESULTS_DIR,
        Regex("$RESULTS_DIR/$COPY_ID/(?:provenance\\.json|files/(?!.*\\.\\.)[A-Za-z0-9][A-Za-z0-9._ -]{0,79})"),stored=true))

    // ·· Tally's world (none)

}

// What the workshop opens with (a task from chat, or Run again from a kept result), so the conversation model needs
// no field of its own.
private object WorkshopSeed{ var invite:WorkshopInvite?=null }
var HomeModel.workshopInvite:WorkshopInvite?
    get()=WorkshopSeed.invite
    set(v){WorkshopSeed.invite=v}

fun HomeModel.openWorkshop(invite:WorkshopInvite?){
    if(!app.allows(Module.WORKSHOP) || sending || busy || book==null || onAir)return
    if(invite!=null)changeDraft("")
    pauseDispatch();stopReading();stopPhotoListening()
    workshopInvite=invite
    page=Page.WORKSHOP
}
fun HomeModel.askFromWorkshop(question:String,clip:WorkshopQuote){
    if(page!=Page.WORKSHOP || busy || sending || clip.book!=book?.id || !app.allows(Module.WORKSHOP) ||
        latest?.routes?.active!=clip.provider || photo!=null || book?.pending!=null || book?.queued?.isNotEmpty()==true ||
        question.isBlank() || !canShareOutput(clip.passage))return
    page=Page.CHAT
    changeDraft(question)
    send(clip=clip)
}
