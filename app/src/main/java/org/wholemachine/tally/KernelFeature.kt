package org.wholemachine.tally

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

// The Kernel browser: a temporary hosted browser after approval. Its files: KernelBrowser.kt, KernelPage.kt and this one.
// Not a source of Tally's world: a passage the owner shares closes the loop. design-014: each lane writes only
// directly below its own marker.
object KernelFeature:Feature {
    override val id="kernel"
    override val breaker=Module.BROWSER
    // A browser on today's web: not in a profile of another time (Era.kt).
    override val present=true

    // ·· navigation and chat (lane shell)
    override val pages get()=listOf(FeaturePage(Page.BROWSER){BrowserPage(it)})
    @Composable override fun LibraryRows(vm:HomeModel){
        if(vm.app.allows(Module.BROWSER))Options("Kernel browser","Open a temporary browser",Icons.Outlined.Public){vm.openBrowser()}
    }
    @Composable override fun SettingsRows(vm:HomeModel){
        if(vm.app.allows(Module.BROWSER))Options("Kernel browser","Temporary cloud browser · Your own key",Icons.Outlined.Public){vm.openBrowser()}
    }
    // An address in the draft: Send opens the browser with it instead, and the draft stays unsent.
    override fun claim(vm:HomeModel,book:LetterBook,draft:String):DraftClaim?{
        if((book.queued.isNotEmpty() && !vm.sending) || !vm.app.allows(Module.BROWSER))return null
        val invite=browserInvitation(draft) ?:return null
        return DraftClaim("open the Kernel browser",true,{
            Minor("Open Kernel setup · Review before starting",Modifier.padding(horizontal=edge,vertical=7.dp),Leaf)
        }){it.openBrowser(invite.url,true)}
    }

    // ·· lifecycle (lane shell)
    // A session whose closure this phone never saw confirmed is closed now (after a restore, at start, back on).
    override fun recover(app:TallyApp){
        for(book in app.getSharedPreferences("browser-cleanup",Context.MODE_PRIVATE).all.keys)
            app.browsers.pending(book)?.let{app.browsers.enqueue(it,true)}
    }

    // ·· keeping (lane keep)

    // ·· Tally's world (none)

}

// The address the browser opens with. It lives here, so the conversation model needs no field of its own.
private object BrowserSeed{ var address="" }
var HomeModel.browserAddress:String
    get()=BrowserSeed.address
    set(v){BrowserSeed.address=v}

fun HomeModel.openBrowser(raw:String="",fromChat:Boolean=false){
    if(!app.allows(Module.BROWSER) || sending || busy || book==null || onAir)return
    if(fromChat)changeDraft("")
    pauseDispatch();stopReading();stopPhotoListening()
    browserAddress=raw
    page=Page.BROWSER
}
fun HomeModel.askFromBrowser(question:String,clip:BrowserQuote){
    if(page!=Page.BROWSER || busy || sending || clip.book!=book?.id || !app.allows(Module.BROWSER) ||
        latest?.routes?.active!=clip.provider || photo!=null || book?.pending!=null || book?.queued?.isNotEmpty()==true ||
        question.isBlank() || !canSharePassage(clip.passage))return
    page=Page.CHAT
    browserAddress=""
    changeDraft(question)
    send(clip=clip)
}
