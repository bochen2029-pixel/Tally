package org.wholemachine.tally

import android.content.Intent
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

// Features (design-014 §2). Each optional part of Tally is one object in its own <Name>Feature.kt that overrides only
// the hooks it uses, and is listed once in Features.all. Chat, the Library, Settings, routes, restore, Keep a copy, the
// lit window and Tally's world loop over that list. Every member has a default, so a feature never edits this file.
// Rules: a feature object holds no state and touches no Android API while loading (JVM tests load the registry). Core
// runs every hook that isn't composable in runCatching: a broken feature never breaks a letter, a restore or the widget.
// Pages show their own "off in Circuit breakers" state, so routes use Features.all; the world uses Features.on.
// ModuleFenceTests keeps each feature's own words in its own files.
interface Feature {
    val id:String                                       // stable: keys (world/<id>/<book>), tests, the fence
    val breaker:Module?                                 // null: always on (Year in letters, the bound volume, quiet hours)

    // Navigation
    val pages:List<FeaturePage> get()=emptyList()
    @Composable fun LibraryRows(vm:HomeModel){}        // Options(…) rows, each keeping today's guard
    @Composable fun SettingsRows(vm:HomeModel){}
    @Composable fun PromptTools(vm:HomeModel){}        // the prompt editor (Try a voice)
    fun opened(vm:HomeModel,intent:Intent){}           // a notification tap (tally_book, go_book)

    // Chat
    fun claim(vm:HomeModel,book:LetterBook,draft:String):DraftClaim?=null      // Send opens something else
    @Composable fun AboveLetters(vm:HomeModel,book:LetterBook,free:Boolean){}
    @Composable fun cards(vm:HomeModel,book:LetterBook,free:Boolean):List<ThreadCard> = emptyList()
    @Composable fun dividers(vm:HomeModel,book:LetterBook,list:LazyListState,lead:Int):Map<String,@Composable ()->Unit> = emptyMap()
    @Composable fun UnderLetter(vm:HomeModel,book:LetterBook,e:Exchange){}
    fun mark(e:Exchange):LetterMark?=null              // chat, the book, the year
    @Composable fun UnderReply(vm:HomeModel,book:LetterBook,e:Exchange,text:String,free:Boolean){}
    @Composable fun AboveComposer(vm:HomeModel,book:LetterBook,free:Boolean,claim:DraftClaim?){}
    @Composable fun sendPress(vm:HomeModel,book:LetterBook,ready:Boolean):Modifier = Modifier
    // A letter the owner wrote outside the app (a postmark's reply box, Notices.kt): the feature that posts letters in the
    // background sends it now as an ordinary letter of theirs. A blank text only asks whether it could. False: it can't.
    fun sendNow(app:TallyApp,book:String,text:String):Boolean=false

    // Tally's world (World.kt, design-014 §3)
    val worldTitle:String get()=""                     // "" = not a source; else its switch's label on the World page
    val worldByDefault:Boolean get()=true
    fun worldOn(app:TallyApp,book:String):Boolean =
        runCatching{app.tape.setting("world/$id/$book")}.getOrNull()?.let{it=="1"} ?:worldByDefault
    fun setWorldOn(app:TallyApp,book:String,on:Boolean){app.tape.configure("world/$id/$book",if(on)"1" else "0")}
    fun world(ctx:WorldContext):List<WorldLine> = emptyList()
    fun markers(ctx:WorldContext):Map<String,String> = emptyMap()   // earlier letters: "(Board shown at move 12)"
    fun picture(ctx:WorldContext):WorldPicture?=null                // one per letter at most (Go)

    // Lifecycle: idempotent, never throws, keeps work already queued
    fun recover(app:TallyApp){}                        // at start, after a restore, breaker back on
    fun resumed(app:TallyApp){}                        // Tally to the front (Go's clock)
    fun disarm(app:TallyApp){}                         // breaker off
    fun chatFree(app:TallyApp,book:String){}           // an exchange ended: deliver what waited
    fun stopping(app:TallyApp,turn:String){}           // Stop on a reply written in the background
    // Letters she writes by herself (design-checkin). The feature that writes them (Write first) takes one more for book,
    // due at at, about topic, under id, and writes it on its own path: its gates, quiet hours and the budget, the note,
    // its notice. False: it can't now (off, not the open profile, or a letter of hers is already planned).
    fun writeFirst(app:TallyApp,book:String,id:String,topic:String,at:Long):Boolean=false

    // Keeping
    val copyDirs:List<CopyDir> get()=emptyList()       // files/<dir> travels in Keep a copy
    fun window(app:TallyApp,book:String,now:Long):WindowSignal?=null
    // The bound volume: pictures a feature prints among a book's letters (Go's finished games). letters: the book's own.
    fun plates(app:TallyApp,book:LetterBook,letters:List<Exchange>):List<VolumePlate> = emptyList()

    // Another time (Era.kt)
    // A profile written from another time: the feature that keeps it names its era (Y2K). Null: the profile lives now.
    fun era(app:TallyApp,book:String):Era?=null
    // This feature brings today's world into a letter (a second model, a live page, mail and calendars, a meeting, a
    // computer, the years of our calendar) or needs more than words from the model. A profile of another time goes
    // without it: its rows, its hooks in chat, its claims and its lines in Tally's world (Features.inBook).
    val present:Boolean get()=false
    // The New correspondence page: a way to begin that this feature offers (Y2K's), under the prompt (HomeModel.newWay).
    @Composable fun NewBookRows(vm:HomeModel){}
}

// A page of a feature: its route, where Back goes, whether it needs an open profile and whether Send works on it (Go).
class FeaturePage(val page:Page,val back:Page=Page.CHAT,val needsBook:Boolean=true,val sends:Boolean=false,
                  val content:@Composable (HomeModel)->Unit)
// A draft that Send opens something else for. what: "open the Go board", as Post it later and an enclosure name it.
// exclusive: Send only opens it and the letter doesn't go (Kernel, workshop, specialists, records); Go sends it too.
class DraftClaim(val what:String,val exclusive:Boolean=false,
                 val line:@Composable (free:Boolean)->Unit,val open:(HomeModel)->Unit)
class ThreadCard(val key:String,val content:@Composable ()->Unit)
// A way to begin a correspondence that a feature offers on the New correspondence page (NewBookRows), once chosen
// (HomeModel.newWay). by: the feature's id. problem: why Start writing can't go yet. ready: runs first, off the main thread
// (a key to keep). keep: the options the new book starts with (Tape.settings writes them under option/ in the transaction
// that makes it). Such a book may write with a key of its own: the connection is checked only when a key is given.
class NewWay(val by:String,val problem:()->String?,val ready:(TallyApp)->Unit={},val keep:(book:String,now:Long)->Map<String,String>)
class LetterMark(val by:String,val label:String,val cited:Boolean=false)   // cited: read aloud without [1]
class CopyDir(val dir:String,val names:Regex,val stored:Boolean)
class WindowSignal(val yourMove:Boolean=false,val onItsWay:Boolean=false,val plans:Boolean=false,val opens:String?=null)
// A picture in the bound volume: the letter it follows, its caption, and its JPEG, drawn px wide only when the book is set.
class VolumePlate(val after:String,val caption:String,val jpeg:(px:Int)->ByteArray?)

object Features {
    // THE registry. Its order is the Library's order, the order of lines and the priority of claims.
    // Removing a feature: delete its files (sources and tests), its line here, its Module entry (and a requires() line)
    // and its Page entries.
    val all:List<Feature> = listOf(
        PostboxFeature, KernelFeature, WagersFeature, VolumeFeature, ChaptersFeature, LookbackFeature,
        WorkshopFeature, ConsultFeature, ErrandsFeature, GoFeature, RecordsFeature, MeetingsFeature,
        ByPostFeature, AgendaFeature, CheckinFeature, QuietFeature, TrialFeature, EncloseFeature, Y2kFeature,
    )
    fun on(app:TallyApp)=all.filter{f->f.breaker?.let(app::allows) ?:true}
    // A profile's features: all of them, but in a profile of another time (Era.kt) only the timeless ones.
    val timeless:List<Feature> get()=listOf(Y2kFeature)
    fun inBook(app:TallyApp,book:String?):List<Feature> = if(book!=null && app.era(book)!=null)timeless else all
    fun on(app:TallyApp,book:String?):List<Feature> = inBook(app,book).filter{f->f.breaker?.let(app::allows) ?:true}
    fun page(p:Page)=all.firstNotNullOfOrNull{f->f.pages.firstOrNull{it.page==p}}
    fun claim(vm:HomeModel,b:LetterBook,draft:String):DraftClaim? =
        if(vm.photo!=null)null else on(vm.app,b.id).firstNotNullOfOrNull{runCatching{it.claim(vm,b,draft)}.getOrNull()}
    fun mark(e:Exchange)=all.firstNotNullOfOrNull{runCatching{it.mark(e)}.getOrNull()}
}
