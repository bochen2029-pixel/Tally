package org.wholemachine.tally

import android.content.Intent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.runtime.Composable

// The tally: wagers with a date, settled by the writer, and the score. Its files: Wagers.kt, WagerText.kt and this one.
// design-014: each lane writes only directly below its own marker.
object WagersFeature:Feature {
    override val id="wagers"
    override val breaker=Module.WAGERS
    override val worldTitle="The tally"

    // ·· navigation and chat (lane shell)
    override val pages get()=listOf(FeaturePage(Page.TALLY){TallyPage(it)})
    @Composable override fun LibraryRows(vm:HomeModel){
        if(vm.app.allows(Module.WAGERS))Options("The tally","Wagers with a date, and the score",Icons.Outlined.EmojiEvents){vm.page=Page.TALLY}
    }
    override fun opened(vm:HomeModel,intent:Intent){openTally(vm,intent)}
    @Composable override fun UnderReply(vm:HomeModel,book:LetterBook,e:Exchange,text:String,free:Boolean){
        if(e.answer!=null && text.isNotEmpty() && vm.app.allows(Module.WAGERS))KeepBet(vm,book,e.id,text,free)
    }
    // Also beside a page Send opens for the draft without sending it (a records question, a specialist's): the bet in it
    // can still be kept. Not beside the Go board, which sends the draft as a letter too.
    @Composable override fun AboveComposer(vm:HomeModel,book:LetterBook,free:Boolean,claim:DraftClaim?){
        if((claim==null || claim.exclusive) && vm.drafting(book) && vm.app.allows(Module.WAGERS))WagerHint(vm,book,free)
    }

    // ·· lifecycle (lane shell)
    // A wager's reminder is scheduled again after a restore, at start and with the breaker back on.
    override fun recover(app:TallyApp){WagerStore(app).recover()}

    // ·· keeping (lane keep)

    // ·· Tally's world (the source is WagersWorld.kt; the lead links it here)
    override fun world(ctx:WorldContext)=wagersWorld(ctx)

}
