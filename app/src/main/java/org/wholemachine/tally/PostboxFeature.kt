package org.wholemachine.tally

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

// Post it later: a letter held and sent at a time the writer picks. Its files: Postbox.kt, PostLater.kt and this one.
// design-014: each lane writes only directly below its own marker.
object PostboxFeature:Feature {
    override val id="postbox"
    override val breaker=Module.POSTBOX
    override val worldTitle="Post it later"

    // ·· navigation and chat (lane shell)
    override val pages get()=listOf(FeaturePage(Page.OUTBOX){OutboxPage(it)})
    // Only while something waits. It stays with the breaker off, so a waiting letter can be found.
    @Composable override fun LibraryRows(vm:HomeModel){OutboxRow(vm)}
    // The letters set to post later, after the last letter, also with the breaker off. Reading them settles a claim a
    // crash left behind and tries a held letter again once what held it has changed (rememberOutbox).
    @Composable override fun cards(vm:HomeModel,book:LetterBook,free:Boolean):List<ThreadCard>{
        val posting=rememberOutbox(vm,book).orEmpty()
        return if(posting.isEmpty())emptyList() else listOf(ThreadCard("outbox"){PostCards(vm,book,posting,free)})
    }
    @Composable override fun AboveComposer(vm:HomeModel,book:LetterBook,free:Boolean,claim:DraftClaim?){
        if(vm.app.allows(Module.POSTBOX))PostLaterHint(vm,book,free)
    }
    // Touch and hold Send.
    @Composable override fun sendPress(vm:HomeModel,book:LetterBook,ready:Boolean):Modifier=postLaterPress(vm,book,ready)

    // ·· the reply box of a postmark (lane postmark): an answer written in her notification goes as an ordinary letter,
    // posted now through this engine while Tally stays closed. The saved draft stays.
    override fun sendNow(app:TallyApp,book:String,text:String)=PostStore(app).reply(book,text)

    // ·· lifecycle (lane shell)
    override fun recover(app:TallyApp){PostStore(app).recover()}
    override fun stopping(app:TallyApp,turn:String){Postbox.stop(turn)}

    // ·· keeping (lane keep)

    // ·· Tally's world (the source is PostboxWorld.kt; the lead links it here)
    override fun world(ctx:WorldContext)=postboxWorld(ctx)

}
