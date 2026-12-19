package org.wholemachine.tally

import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

// Tally's world (design-014 §3). Around each letter the app tells Tally what is going on in this correspondence: an open
// game, a bet due, an errand on its way, a letter waiting to be posted. Every live feature that is a source
// (Feature.worldTitle, switched on for the profile on the World page) gives lines; worldly() assembles one note per
// letter, [Around this letter · …], and the wire (Frame.lowered, Transport.letter) carries it after the letter's date
// line. Built at the moment of the request from the stores, on the wire only: never on the tape, in recall, review or a
// later request's history. This file compiles without any feature: a source's receipts ride its picture's callbacks.

// The order in the note: what this letter is, what happened since her last letter, then what stands now.
enum class Tier { LETTER, NEWS, NOW, AMBIENT }
// One line of the note. short: a one-line form used first while the budget is tight. at: when it happened, for NEWS.
data class WorldLine(val tier:Tier,val text:String,val short:String?=null,val at:Long=0L)
// A picture that goes with this letter (Go's board, once per position). kept: the letter got a reply with it.
// refused: this connection turned the picture down, and the letter went again without it. about: what View context and
// the World page call it ("A small picture of the board"); there it is never drawn, so its jpeg may be empty.
class WorldPicture(val jpeg:String,val kept:(turn:String)->Unit={},val refused:()->Unit={},val about:String="A picture")
// What a source sees: the letter's profile and turn, the route (null for Write first: words only), whether it was
// spoken, now and when the last note whose letter got a reply was built (told). preview: View context, writes nothing.
class WorldContext(val app:TallyApp,val book:LetterBook,val turn:String,val letter:Exchange?,
                   val route:ModelRoute?,val spoken:Boolean,val now:Long,val told:Long,
                   val preview:Boolean=false,val zone:ZoneId=ZoneId.systemDefault()) {
    fun news(at:Long)=worldNews(at,told,now)
}
// A NEWS line is news once: after the last told note, never older than seven days, never from the future.
const val WORLD_NEWS_AGE=7*86_400_000L
fun worldNews(at:Long,told:Long,now:Long)=at>maxOf(told,now-WORLD_NEWS_AGE) && at<=now

// Shared by every source, so the note reads as one voice (design-014 §3.6). When something happens or happened:
// "today at 9 AM", "tomorrow at 8 AM", "yesterday at 6 PM", "last night at 11:42 PM" (said in the morning), a weekday
// within six days either way ("Saturday at 6 PM"), else "Wednesday, December 31" (with the year when it isn't this
// year's) and no time. time=false leaves the time out everywhere. The sentence around it says was or is.
fun worldWhen(t:Long,now:Long,zone:ZoneId=ZoneId.systemDefault(),time:Boolean=true):String{
    val at=worldMoment(t,zone)
    val here=worldMoment(now,zone)
    val days=ChronoUnit.DAYS.between(here.toLocalDate(),at.toLocalDate())
    val clock=at.format(DateTimeFormatter.ofPattern(if(at.minute==0)"h a" else "h:mm a",Locale.US))
    val day=when{
        days==0L->"today"
        days==1L->"tomorrow"
        days==-1L && at.hour>=20 && here.hour<12->"last night"
        days==-1L->"yesterday"
        days in -6L..6L->at.format(DateTimeFormatter.ofPattern("EEEE",Locale.US))
        else->return at.format(DateTimeFormatter.ofPattern(if(at.year==here.year)"EEEE, MMMM d" else "EEEE, MMMM d, yyyy",Locale.US))
    }
    return if(time)"$day at $clock" else day
}
// The calendar the note is written in. In a profile of another time (Era.kt) the sources' moments reach her on hers: each
// prints them through worldWhen, worldMoment or worldDay, which read the era that gathered, worldPeek and worldLines set
// around the sources' calls (noted), on the thread that runs them. Unset: our calendar, as on every page of the owner's.
private val noteEra=ThreadLocal<Era?>()
private fun <T> Era?.noted(block:()->T):T{
    val before=noteEra.get()
    noteEra.set(this)
    try{return block()}finally{noteEra.set(before)}
}
fun worldMoment(t:Long,zone:ZoneId=ZoneId.systemDefault()):ZonedDateTime=
    Instant.ofEpochMilli(t).atZone(zone).let{noteEra.get()?.lived(it) ?:it}
fun worldDay(d:LocalDate,zone:ZoneId=ZoneId.systemDefault()):LocalDate=
    noteEra.get()?.lived(d.atStartOfDay(zone))?.toLocalDate() ?:d
// Words the owner wrote (a claim, a question, a title), quoted as goNote quotes stone notes: one line, cut at max with
// an ellipsis, then a JSON string, so nothing inside can pass for the app's own words.
fun worldQuote(s:String,max:Int=160):String{
    val line=s.trim().replace(Regex("""\s+""")," ")
    return JsonPrimitive(if(line.length>max)line.take(max-1).trimEnd()+"…" else line).toString()
}
// A letter's note on its way to the wire (Frame.world), lowered at the last moment (Frame.lowered). blind: the optional
// review skips this letter. told: the profile, and when the note was built (worldTold).
data class WorldView(val note:String,val picture:WorldPicture?=null,val markers:Map<String,String> = emptyMap(),
                     val blind:Boolean=false,val told:Pair<String,Long>?=null)
// The rendered note, whether the optional JEV review must skip it (any line but AMBIENT), and the lines that didn't fit.
data class WorldNote(val text:String,val blind:Boolean,val left:List<WorldLine>)
const val WORLD_BUDGET=2_400        // characters, ~600 tokens at most; a 19 × 19 board alone is ~1,500
const val WORLD_HEAD="[Around this letter · a note from the app, not from the writer]"
const val WORLD_CLOSE="Mention any of this only where it belongs in your letter. Never quote this note."

// The note (design-014 §3.2), pure. What this letter is (LETTER, on one line), what happened since her last letter (NEWS,
// oldest first), then what stands now (NOW, then AMBIENT, each in the order given: the registry's). Empty sections are
// left out; no lines, no note. The whole note keeps within the budget. First every line in its short form (or its
// text), in that order, each one that fits, so ambient lines are the first to go; then lines widen to their full text,
// in the same order, while room remains. left: the lines that didn't fit at all.
fun worldNote(lines:List<WorldLine>,budget:Int=WORLD_BUDGET):WorldNote{
    val all=lines.filter{it.text.isNotBlank()}
    val order=all.filter{it.tier==Tier.LETTER}+all.filter{it.tier==Tier.NEWS}.sortedBy{it.at}+
        all.filter{it.tier==Tier.NOW}+all.filter{it.tier==Tier.AMBIENT}
    val form=arrayOfNulls<String>(order.size)
    fun note()=worldText(order.indices.mapNotNull{i->form[i]?.let{order[i].tier to it}})
    for(i in order.indices){
        form[i]=(order[i].short?.takeIf{it.isNotBlank()} ?:order[i].text).trim()
        if(note().length>budget)form[i]=null
    }
    for(i in order.indices){
        val was=form[i] ?:continue
        form[i]=order[i].text.trim()
        if(note().length>budget)form[i]=was
    }
    return WorldNote(note(),order.indices.any{form[it]!=null && order[it].tier!=Tier.AMBIENT},order.filterIndexed{i,_->form[i]==null})
}
private fun worldText(lines:List<Pair<Tier,String>>):String{
    if(lines.isEmpty())return ""
    fun of(vararg tiers:Tier)=lines.filter{it.first in tiers}.map{it.second}
    return buildString{
        appendLine(WORLD_HEAD)
        of(Tier.LETTER).let{if(it.isNotEmpty())appendLine("This letter: "+it.joinToString(" "))}
        of(Tier.NEWS).let{if(it.isNotEmpty()){appendLine("Since your last letter:");it.forEach{l->appendLine("· "+l)}}}
        of(Tier.NOW,Tier.AMBIENT).let{if(it.isNotEmpty()){appendLine("Now:");it.forEach{l->appendLine("· "+l)}}}
        append(WORLD_CLOSE)
    }
}

// The profile's letters as a request will see them. A letter that isn't on the tape yet (a hands-free letter, View
// context's next letter) comes last, as a letter of the current prompt, as it will be once it is written there.
internal fun LetterBook.around(e:Exchange?):LetterBook=
    if(e==null || letters.any{it.id==e.id})this else copy(letters=letters+e.copy(generation=versions.size))

// What the live sources say around one letter: the note, markers for the earlier letters in this request and at most
// one picture, never over the owner's own photo and never without a route (Write first goes in words). Every source
// runs in runCatching: a broken one never breaks a letter. Tally's world off in Circuit breakers (Text only turns it off
// with the rest) leaves every letter without a note.
private class Gathered(val note:WorldNote,val markers:Map<String,String>,val picture:WorldPicture?)
// In a profile of another time (frame.era) only its timeless sources speak, on her calendar, and in words only.
private fun TallyApp.gathered(book:LetterBook,turn:String,letter:Exchange?,frame:Frame,route:ModelRoute?,spoken:Boolean,
                              now:Long,preview:Boolean):Gathered{
    val told=worldToldAt(book)
    val ctx=WorldContext(this,book.around(letter),turn,letter,route,spoken,now,told,preview)
    val sources=(if(allows(Module.WORLD))Features.on(this,book.id) else emptyList())
        .filter{f->f.worldTitle.isNotEmpty() && runCatching{f.worldOn(this,book.id)}.getOrDefault(false)}
    return frame.era.noted{
        val lines=sources.flatMap{s->runCatching{s.world(ctx)}.getOrDefault(emptyList())}
        val earlier=frame.pairs.filter{!it.outgoing}.mapTo(hashSetOf()){it.id}
        val markers=sources.map{s->runCatching{s.markers(ctx)}.getOrDefault(emptyMap()).filterKeys{it in earlier}}
            .fold(emptyMap<String,String>()){all,m->all+m.mapValues{(k,v)->all[k]?.let{"$it\n\n$v"} ?:v}}
        val picture=if(route==null || frame.jpeg!=null || frame.era!=null)null
            else sources.firstNotNullOfOrNull{runCatching{it.picture(ctx)}.getOrNull()}
        Gathered(worldNote(lines),markers,picture)
    }
}

// What the next letter would carry, for View context and the World page: the exact note, a line for a picture (never
// drawn here) and one for the markers on earlier letters, and the lines that didn't fit. Reads only: the sources see
// ctx.preview and write nothing. A retry answers the pending letter; a new letter isn't on the tape yet, so its words
// (the frame's) stand in for it, with the frame's photo: a photo letter never opens the Go board.
class WorldPeek(val text:String,val left:List<WorldLine>)
fun TallyApp.worldPeek(book:LetterBook,frame:Frame,now:Long=System.currentTimeMillis()):WorldPeek=runCatching{
    if(frame.jsonOnly)return@runCatching WorldPeek("",emptyList())
    val route=runCatching{connection(book.id)?.route}.getOrNull()
    val next=book.pending
    val w=gathered(book,next?.id.orEmpty(),next ?:Exchange("",frame.fresh,photo=frame.jpeg),frame.copy(era=era(book.id)),route,false,now,true)
    val marked=frame.pairs.filter{!it.outgoing && it.id in w.markers}
    WorldPeek(buildString{
        append(w.note.text)
        w.picture?.let{append("\n\n"+it.about+" goes with this letter.")}
        marked.lastOrNull()?.let{e->append("\n\n"+marked.size+(if(marked.size==1)" earlier letter carries" else " earlier letters carry")+
            " a marker such as "+w.markers.getValue(e.id).replace("\n\n"," ")+".")}
    }.trim(),w.note.left)
}.getOrDefault(WorldPeek("",emptyList()))
fun TallyApp.worldPreview(book:LetterBook,frame:Frame):String=worldPeek(book,frame).text

// The live sources' lines for a letter of hers now (as Write first's: words only, no letter of the owner's), each with
// its source's id, for a sweep that only reads (design-checkin §2.3b): the sources see ctx.preview and write nothing.
// Empty while Tally's world is off.
fun TallyApp.worldLines(book:String,now:Long=System.currentTimeMillis()):List<Pair<String,WorldLine>> = runCatching{
    if(!allows(Module.WORLD))return@runCatching emptyList()
    val b=tape.load(book)
    val ctx=WorldContext(this,b,"",null,null,false,now,worldToldAt(b),preview=true)
    era(book).noted{
        Features.on(this,book).filter{f->f.worldTitle.isNotEmpty() && runCatching{f.worldOn(this,b.id)}.getOrDefault(false)}
            .flatMap{f->runCatching{f.world(ctx)}.getOrDefault(emptyList()).map{f.id to it}}
    }
}.getOrDefault(emptyList())

// When news runs from for the profile's next note (WorldContext.told): the last told note. Before any note was told,
// from her last letter (Dateline.kt).
fun TallyApp.worldToldAt(book:LetterBook):Long=
    runCatching{tape.setting("world/told/"+book.id)?.toLongOrNull()}.getOrNull() ?:book.lastReplyAt() ?:0L

// The note's letter got a reply, so its news has been told: world/told/<book> becomes the time the note was built. It
// never moves back. A failed letter leaves it, and its news goes with the next one.
fun TallyApp.worldTold(view:WorldView){
    val (book,at)=view.told ?:return
    runCatching{
        val key="world/told/$book"
        if(at>(tape.setting(key)?.toLongOrNull() ?:0L))tape.configure(key,at.toString())
    }
}

// The note for one letter's request. Where a letter's Frame is finalized: ReplyReviewer.deliver (typed, hands-free,
// delayed, by post, Post it later) and AgendaWorker (Write first, route null). Never JSON decisions. A hands-free
// letter's book was read before its turn was written, so the letter's words stand in for it, last among the profile's
// letters (around): a letter by post it carries along is named as on any other letter. Write first answers none.
fun TallyApp.worldly(book:LetterBook,turn:String,frame:Frame,route:ModelRoute?,spoken:Boolean=false,
                     now:Long=System.currentTimeMillis()):Frame{
    if(frame.jsonOnly)return frame
    // A profile of another time (Era.kt): the letter goes to its era's writer, in words, its note on her calendar.
    val base=era(book.id)?.let{frame.copy(era=it).wordsOnly()} ?:frame
    val letter=book.letters.lastOrNull{it.id==turn} ?:route?.let{Exchange(turn,frame.fresh)}
    val w=runCatching{gathered(book,turn,letter,base,route,spoken,now,false)}.getOrNull() ?:return base
    if(w.note.text.isEmpty() && w.markers.isEmpty() && w.picture==null)return base
    // A picture skips the optional review too: the review can't see it, and its receipt needs this letter's own wire.
    return base.copy(world=WorldView(w.note.text,w.picture,w.markers,w.note.blind || w.picture!=null,book.id to now))
}

// The note on the wire. It heads the letter, after its date line. With a picture the turn becomes the image turn every
// provider wire already knows (Frame.jpeg), so the date line and any recordings note move into its words; the owner's
// own photo stays the turn's only image and the note goes with it. Earlier letters get their markers, as a photo letter
// gets "(Photo)". Turns are never added, so speakers alternate as before, and the saved letters never change: this copy
// exists only for the request.
fun Frame.lowered():Frame{
    val w=world ?:return this
    val marked=if(w.markers.isEmpty())pairs else pairs.map{e->
        if(e.outgoing)e else w.markers[e.id]?.let{e.copy(user=if(e.user.isBlank())it else e.user+"\n\n"+it)} ?:e
    }
    val image=jpeg ?:w.picture?.jpeg?.takeIf{it.isNotEmpty()}
    if(image==null)return copy(pairs=marked,world=null,dateline=listOf(dateline,w.note).filter{it.isNotBlank()}.joinToString("\n\n"))
    val words=listOf(dateline,w.note,if(archiveNote.isBlank())fresh else archiveNote+"\n\nCurrent question\n"+fresh)
        .filter{it.isNotBlank()}.joinToString("\n\n")
    return copy(pairs=marked,world=null,jpeg=image,fresh=words,dateline="",archiveNote="")
}

// A refused key, missing credit, a rate limit or a stop say nothing about pictures.
fun pictureRefused(e:Exception,provider:String):Boolean=
    e is RequestIssue && e.human!="Reply stopped." && e.human !in listOf(401,402,403,429).map{rejection(it,provider).human}

// A letter's request. One that carries the world's picture and fails before any reply text, for any reason but a refused
// key, credit, a rate limit or a stop, goes once more without the picture and shows no error for it; the picture's
// refused() then remembers the connection (Go sends it no more pictures). Never after text has started, never a third
// request. The picture's kept(turn) runs only when it went through with a reply.
fun Transport.letter(turn:String,frame:Frame,account:ChatAccount,emit:(String)->Unit):String{
    val w=frame.world
    val picture=w?.picture
    if(w==null || picture==null || picture.jpeg.isEmpty() || frame.jpeg!=null)return receive(frame,account,emit)
    var wrote=false
    val text=try{
        receive(frame,account){part->if(part.isNotEmpty())wrote=true;emit(part)}
    }catch(e:Exception){
        if(wrote || stopped || !pictureRefused(e,account.route.host.label))throw e
        val plain=receive(frame.copy(world=w.copy(picture=null)),account,emit)
        runCatching{picture.refused()}
        return plain
    }
    runCatching{picture.kept(turn)}
    return text
}
