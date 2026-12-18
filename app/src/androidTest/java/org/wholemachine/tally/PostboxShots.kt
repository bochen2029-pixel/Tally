package org.wholemachine.tally

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkManager
import org.junit.*
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.time.LocalDate

// Post it later in the illustrated phone guide (GuideKit): the dialog, the card, the Library, the outbox and the letter posted.
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class PostboxShots:GuideKit() {
    @Test fun v4_postbox(){
        val id=profile()
        PostboxGuide.book=id
        bookshop(id)
        val model=show(id)
        ui.onNodeWithTag("letter").performTextReplacement(GUIDE_POST_LETTER)
        tap("Post it later")
        shows("as when you tap Send")
        tap("Tomorrow 8 AM")
        shows("Posts tomorrow 8 AM")
        shot("277-post-dialog")
        tap("Post it then")
        val store=PostStore(app)
        await{store.list(id).size==1 && model.draft.isEmpty()}
        val w=store.list(id).single()
        // Nothing posts by itself during the run. The scene runs the worker's own attempt at the end.
        WorkManager.getInstance(app).cancelUniqueWork(Postbox.work(w.id))
        await{ui.onAllNodesWithTag("waiting-letter").fetchSemanticsNodes().isNotEmpty()}
        // The toast "Waiting to be posted · …" fades first.
        Thread.sleep(2600)
        shot("278-post-card")
        icon("Library")
        shows("1 letter · ")
        shot("279-post-library")
        tap("Waiting to be posted")
        await{model.page==Page.OUTBOX}
        shows("They wait on this phone")
        shot("280-post-outbox")
        icon("Back")
        await{model.page==Page.CHAT && !model.busy}
        // At its time the letter goes on the tape and is answered as usual. The guide's chat service writes the reply.
        val chat=GuideChat(GUIDE_POST_REPLY)
        app.writingIn=null
        Assert.assertEquals("posted",Postbox.attempt(app,id,w.id,w.due,Transport(chat.client)){false})
        Assert.assertEquals(1,chat.calls)
        await{model.book?.letters?.lastOrNull()?.let{it.id==w.id && it.answer!=null}==true && !model.busy}
        await{ui.onAllNodesWithTag("waiting-letter").fetchSemanticsNodes().isEmpty()}
        shot("281-post-posted")
        Assert.assertTrue(store.list(id).isEmpty())
    }
}

// Post it later in the scenes every feature shares: the letter the scene of Tally’s world sets to post, and what a
// scene leaves.
object PostboxGuide:GuideFixture {
    @Volatile var book:String?=null
    override fun reset(kit:GuideKit){
        book?.let{id->PostStore(kit.app).let{s->s.list(id).forEach{s.cancel(id,it.id)}}}
        book=null
        WorkManager.getInstance(kit.app).cancelAllWorkByTag(PostStore.TAG)
        PostSeed.asking=null
    }
    override fun world(kit:GuideKit,book:String,today:LocalDate):String?{
        this.book=book
        val w=PostStore(kit.app).add(book,GUIDE_POST_LETTER,kit.stamp(today.plusDays(1),8,0))!!
        WorkManager.getInstance(kit.app).cancelUniqueWork(Postbox.work(w.id))
        return "Another letter from the writer"
    }
}

// Post it later.
private const val GUIDE_POST_LETTER="I finished the window display tonight: the old departures board, with our hours chalked in where the trains used to be. "+
    "Read this with your coffee and tell me honestly whether it’s too clever."
private const val GUIDE_POST_REPLY="Not too clever. A departures board tells people the shop keeps the station’s hours, which is the whole idea. "+
    "I’d chalk one more line under the last train: Still open."
