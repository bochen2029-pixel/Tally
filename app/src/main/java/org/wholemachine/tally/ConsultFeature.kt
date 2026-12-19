package org.wholemachine.tally

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

// Ask a specialist: a second model for one scoped question. Its files: Consult.kt and this one.
// design-014: each lane writes only directly below its own marker.
object ConsultFeature:Feature {
    override val id="consult"
    override val breaker=Module.CONSULT
    override val worldTitle="Specialists"
    // A second model of today's, named in the note: not in a profile of another time (Era.kt).
    override val present=true

    // ·· navigation and chat (lane shell)
    override val pages get()=listOf(FeaturePage(Page.CONSULT){ConsultPage(it)})
    @Composable override fun LibraryRows(vm:HomeModel){
        if(vm.app.allows(Module.CONSULT))Options("Ask a specialist","A second model for one scoped question",Icons.Outlined.Psychology){vm.page=Page.CONSULT}
    }
    // A question for a specialist in the draft: Send opens the page with it, and nothing is sent until the owner reviews.
    override fun claim(vm:HomeModel,book:LetterBook,draft:String):DraftClaim?{
        if((book.queued.isNotEmpty() && !vm.sending) || !vm.app.allows(Module.CONSULT))return null
        val invite=consultInvitation(draft) ?:return null
        return DraftClaim("ask a specialist",true,{
            Minor("Ask a specialist · Nothing is sent until you review",Modifier.padding(horizontal=edge,vertical=7.dp),Leaf)
        }){it.openConsult(invite)}
    }
    // Under a reply that answered a shared excerpt.
    @Composable override fun UnderReply(vm:HomeModel,book:LetterBook,e:Exchange,text:String,free:Boolean){
        if(e.browserTurn && text.isNotEmpty())SpecialistSource(e.webRefs)
    }

    // ·· lifecycle (lane shell)

    // ·· keeping (lane keep)

    // ·· Tally's world (the source is ConsultWorld.kt; the lead links it here)
    override fun world(ctx:WorldContext)=consultWorld(ctx)

}
