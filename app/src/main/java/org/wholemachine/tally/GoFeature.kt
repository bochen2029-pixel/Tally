package org.wholemachine.tally

import android.content.Intent
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.work.WorkManager

// Correspondence Go. Its files: GoGame.kt, GoPage.kt, GoRules.kt, GoSgf.kt, GoSight.kt, GoStore.kt, GoTalk.kt,
// GoTalkUi.kt, GoVolume.kt, Goban.kt and this one. The first source of Tally's world; its switch stays go/follow/<book>.
// design-014: each lane writes only directly below its own marker.
object GoFeature:Feature {
    override val id="go"
    override val breaker=Module.GO
    override val worldTitle="Correspondence Go"

    // ·· navigation and chat (lane shell)
    // Letters are written on the board too, so Send works there (GoTalkUi.kt).
    override val pages get()=listOf(FeaturePage(Page.GO,sends=true){GoPage(it)})
    @Composable override fun LibraryRows(vm:HomeModel){
        if(vm.app.allows(Module.GO))Options("Correspondence Go","Play, review or open an SGF",Icons.Outlined.GridOn){vm.openGo()}
    }
    // A move's notification opens the board of its profile, once the tape has loaded if Tally was closed.
    override fun opened(vm:HomeModel,intent:Intent){intent.getStringExtra("go_book")?.let{vm.openGo(it)}}
    // A Go phrase opens the board and still goes to Tally as an ordinary letter. When it can't go now (no key, parts
    // waiting) the board opens and the words stay in the composer.
    override fun claim(vm:HomeModel,book:LetterBook,draft:String):DraftClaim?{
        if(!vm.app.allows(Module.GO) || !wantsGo(draft))return null
        return DraftClaim("open the Go board",false,{
            Minor(if(vm.latest?.keySet==true)"Opens the Go board · "+book.displayName+" gets your message too" else "Opens the Go board · Your message waits here for a key",
                Modifier.padding(horizontal=edge,vertical=7.dp),Leaf)
        }){it.openGo(book.id);if(it.page==Page.GO && book.queued.isEmpty() && it.latest?.keySet==true)it.send()}
    }
    @Composable override fun UnderLetter(vm:HomeModel,book:LetterBook,e:Exchange){if(!e.outgoing)BoardSeenLine(vm,e)}
    @Composable override fun AboveComposer(vm:HomeModel,book:LetterBook,free:Boolean,claim:DraftClaim?){GoStrip(vm,book)}

    // ·· lifecycle (lane shell)
    // A move that comes due while Tally is away keeps its clock (at start, to the front, after a restore, back on).
    override fun recover(app:TallyApp){app.go.recover()}
    override fun resumed(app:TallyApp){app.go.recover()}
    override fun disarm(app:TallyApp){WorkManager.getInstance(app).cancelAllWorkByTag("go-turns")}

    // ·· keeping (lane keep)
    // The lit window: Your move while the board waits for the writer (a paused reply waits for their Retry there, so
    // it counts too), smoke while a move is on its way. A tap on Your move carries go_book, which opens the board.
    override fun window(app:TallyApp,book:String,now:Long):WindowSignal?{
        val game=app.tape.readableDatabase.rawQuery("SELECT id,revision,body FROM go_games WHERE book=? AND active=1 LIMIT 1",
            arrayOf(book)).use{c->if(c.moveToFirst())GoGame.read(book,c.getString(0),c.getInt(1),c.getString(2)) else null}
            ?.let{g->runCatching{g.tick(now)}.getOrDefault(g)} ?:return null
        val yours=when(game.phase){GoPhase.YOURS,GoPhase.COUNT,GoPhase.FAILED->true;else->false}
        val moving=when(game.phase){GoPhase.SEALED,GoPhase.ASKING,GoPhase.READY->true;else->false}
        return WindowSignal(yourMove=yours,onItsWay=moving,opens=if(yours)"go_book" else null)
    }
    // The bound volume: each finished game's last position, after the letter that followed it (GoVolume.kt).
    override fun plates(app:TallyApp,book:LetterBook,letters:List<Exchange>)=app.goPlates(book,letters)

    // ·· Tally's world (lane world)
    // The game in every letter's note, the markers on letters that carried a picture and the picture itself (GoTalk.kt).
    // The switch is the board's "follows the game in chat", go/follow/<book>.
    override fun worldOn(app:TallyApp,book:String)=app.goFollows(book)
    override fun setWorldOn(app:TallyApp,book:String,on:Boolean){app.followGo(book,on)}
    override fun world(ctx:WorldContext)=ctx.app.goWorld(ctx)
    override fun markers(ctx:WorldContext)=ctx.app.goMarkers(ctx)
    override fun picture(ctx:WorldContext)=ctx.app.goPicture(ctx)

}

fun HomeModel.openGo(id:String?=book?.id,consume:Boolean=false){
    if(id==null || !app.allows(Module.GO))return
    if(book==null){openOnLoad=id to Page.GO;return}
    if(id!=book?.id){info="A Go game is waiting in another profile.";return}
    // A reply being written no longer keeps the board shut: letters are written on the board too (GoTalkUi.kt).
    if(busy || onAir)return
    if(consume)changeDraft("")
    pauseDispatch()
    stopPhotoListening()
    stopReading()
    page=Page.GO
}
