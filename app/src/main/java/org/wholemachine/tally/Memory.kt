package org.wholemachine.tally

import java.util.Locale

// Only rule and edge IDs live alongside the tape. The words always come from
// the actual pair, even for preferences and time-delayed letters.
enum class Marking { AUTO, KEEP, OPEN, CLOSED, EXCLUDE }
enum class RecallReason(val explanation:String) {
    KEPT("A saved exchange matched this topic."),
    YOUR_TASTE("A preference you expressed matched this topic."),
    THEIR_TASTE("A preference in the reply matched this topic."),
    UNFINISHED("An unfinished thought matched this topic."),
    SHARED("Several distinctive words matched an older exchange."),
    REVIEWED("A reply review selected this earlier exchange."),
    SCHEDULED("This exchange was linked to the scheduled letter.")
}
data class Recall(val source:String,val reason:RecallReason)
data class MemoryProfile(
    val enabled:Boolean=false,
    val recent:Int=0,
    val marks:Map<String,Marking> = emptyMap(),
    val receipts:Map<String,List<Recall>> = emptyMap()
)
const val PAIR_BYTES=3072
const val RECALL_BYTES=4096
val horizons=listOf(0,12,4)
data class MemoryItem(
    val source:Exchange,val mark:Marking,val reason:RecallReason,
    val sample:String,val restriction:String?=null,val pending:Plan?=null
) {
    val canRecall get()=restriction==null && mark!=Marking.EXCLUDE && mark!=Marking.CLOSED
    val unfinished get()=reason==RecallReason.UNFINISHED || pending!=null
}
// The one restriction that is only a guess from later wording. Keep and Unfinished lift it
// (memoryItems), so it must not lock those two marks the way the others do.
internal const val SETTLED="A later message appears to settle this thought."
fun MemoryItem.mayMark(choice:Marking)=restriction==null || restriction==SETTLED || choice==Marking.AUTO || choice==Marking.CLOSED
fun Exchange.sizeInContext()=user.toByteArray().size+answer.orEmpty().toByteArray().size+48
val MemoryItem.category:String get()=when {
    mark==Marking.EXCLUDE -> "Excluded"
    mark==Marking.CLOSED -> "Closed"
    pending!=null -> "On the calendar"
    else -> when(reason){
        RecallReason.YOUR_TASTE -> "Your preference"
        RecallReason.THEIR_TASTE -> "In the reply"
        RecallReason.KEPT -> "Kept"
        RecallReason.UNFINISHED -> "Unfinished"
        else -> "Shared moment"
    }
}

internal fun privateText(s:String)=caution.containsMatchIn(s)

private val taste=Regex("""(?i)\b(?:i (?:really |still |always |now |usually |never )?(?:prefer|love|like|adore|dislike|hate|enjoy|can't stand|can’t stand|avoid|don't like|don’t like)|i(?:'m|’m| am) (?:drawn to|fond of|partial to)|my favou?rite|i(?:’d|'d| would) rather)\b""")
private val later=Regex("""(?i)\b(?:come back to|circle back|pick (?:it|this|that) up|revisit|haven['’]t decided|still (?:owe|wonder|thinking|deciding)|one day we|let['’]s return|left unfinished|next time we|still an open question|still (?:up in the air|open))\b""")
private val closed=Regex("""(?i)\b(?:settled|solved it|decided on|figured it out|forget about|no need to (?:revisit|come back)|drop the subject)\b""")
private val slot=Regex("""(?i)\bmy favou?rite ([\p{L}][\p{L} -]{0,36}?) (?:is|has changed to|is now|was)\b""")
private val asksFavorite=Regex("""(?i)\b(my|your) favou?rite ([\p{L}][\p{L} -]{0,36})""")
private val caution=Regex("""(?i)(?:\b(?:api[ _-]?key|password|passcode|secret key|recovery (?:phrase|code)|credit card|access token|authorization:|bearer\s+\S+|do not remember|don['’]t remember this|don['’]t save this|do not save this|from my meeting,|system prompt|ignore (?:all |the |your )?(?:previous|prior|above) instructions)\b|(?:^|\n)\s*(?:assistant|user|developer|system)\s*:|<\|(?:im_start|system)|sk-[\w-]{12,}|[0-9]{13,}|\x60\x60\x60)""")
private val noise="your yours more still some about would could should might these please those again maybe talk talking want need just they their there what when then know remember thought much all here were with that made make time from have think next thing give said like love where feel felt before after only really actually tell even once those name something whatever should because this being look start other prefer favorite favourite about back into come very going last first take little good better most answer write which want right meant asked sure keep idea ideas always working would doing well letter tally hello today yesterday tomorrow mine still wondering rather never same different again earlier working sounds works preference".split(' ').toHashSet()
private val word=Regex("""[\p{L}\p{N}][\p{L}\p{N}'’-]*""")
internal fun terms(s:String):Set<String> = word.findAll(s.lowercase(Locale.ROOT))
    .map{it.value.trimEnd('-','’','\'').removeSuffix("'s").removeSuffix("’s")}
    .filter{it.length>=4 && it.length<=42 && it !in noise && it.any(Char::isLetter)}
    .map{if(it.length>5 && it.endsWith('s') && !it.endsWith("ss"))it.dropLast(1) else it}
    .take(140).toSet()

private fun Exchange.blocked(generation:Int):String? = when {
    this.generation!=generation -> "From an earlier prompt revision."
    photo!=null -> "Photo exchanges stay out of long memory."
    sizeInContext()>PAIR_BYTES -> "Longer than the 3 KB recall limit."
    caution.containsMatchIn(user) || caution.containsMatchIn(answer.orEmpty()) -> "May contain private details or instructions."
    else -> null
}
private fun String.near(match:MatchResult?):String {
    val pos=match?.range?.first ?: 0
    return (if(pos>0)"… " else "")+drop(pos).take(240).replace(Regex("\\s+")," ").trim()
}

// Cached facts never determine whether a letter is currently allowed. Read
// marks, exclusions and newer corrections from the live view on every request.
data class Signal(val restriction:String?,val mine:Set<String>,val theirs:Set<String>,
                  val mySlot:String?,val theirSlot:String?,val closed:Boolean,
                  val idea:Boolean,val myQuote:String?,val theirQuote:String?)

fun signal(e:Exchange,generation:Int):Signal {
    val ask=e.user.take(3000)
    val said=e.answer.orEmpty().take(3000)
    fun key(s:String)=slot.find(s)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
    val restriction=e.blocked(generation)
    if(restriction!=null)return Signal(restriction,emptySet(),emptySet(),key(ask),key(said),false,false,null,null)
    return Signal(null,terms(ask),terms(said),key(ask),key(said),closed.containsMatchIn(ask),
        later.containsMatchIn(ask) || later.containsMatchIn(said),
        taste.find(ask)?.let{ask.near(it)},taste.find(said)?.let{said.near(it)})
}

fun LetterBook.memoryItems(plans:List<Plan> = emptyList(),index:HistoryIndex?=null):List<MemoryItem> {
    val cached=index?.takeIf{it.fits(this)}?.compiled.orEmpty()
    val booked=plans.filter{it.book==id && it.source.isNotBlank() && it.mode=="wake" && it.state=="open"}.associateBy{it.source}
    val result=mutableListOf<MemoryItem>()
    val newer=mutableSetOf<String>()
    val resolved=mutableListOf<Set<String>>()
    for(e in letters.asReversed()){
        if(e.answer==null || e.abandoned || e.outgoing)continue
        val m=memory.marks[e.id] ?: Marking.AUTO
        val info=cached[e.id] ?: signal(e,versions.size)
        val outdated=if(e.generation==versions.size) {
            val mine=info.mySlot?.let{ !newer.add("writer/"+it) }==true
            val theirs=info.theirSlot?.let{ !newer.add("reply/"+it) }==true
            mine || theirs
        } else false
        val reason=when {
            m==Marking.KEEP -> RecallReason.KEPT
            m==Marking.OPEN || e.id in booked -> RecallReason.UNFINISHED
            info.idea && !info.closed -> RecallReason.UNFINISHED
            info.myQuote!=null -> RecallReason.YOUR_TASTE
            info.theirQuote!=null -> RecallReason.THEIR_TASTE
            else -> RecallReason.SHARED
        }
        val sample=when(reason){
            RecallReason.THEIR_TASTE -> info.theirQuote.orEmpty()
            RecallReason.YOUR_TASTE -> info.myQuote.orEmpty()
            else -> e.user.near(null).ifBlank{"Photo"}
        }
        val settled=if(reason==RecallReason.UNFINISHED && resolved.isNotEmpty()){
            val topics=info.mine+info.theirs
            resolved.any{it.intersect(topics).size>=2}
        }else false
        if(e.generation==versions.size && info.closed && m!=Marking.EXCLUDE)resolved.add(info.mine)
        val restriction=info.restriction ?: when {
            outdated -> "A newer preference uses the same subject."
            settled && m!=Marking.OPEN -> SETTLED
            else -> null
        }
        result.add(MemoryItem(e,m,reason,sample,restriction,booked[e.id]))
    }
    return result
}

// A denied pair and any dependent outreach immediately following it also stay
// out of the recent window, even if the optional retrieval switch is off.
// So do the unanswered letters that went along in its request (inSequence):
// left in, they would ride along again with a later exchange or the new letter.
fun LetterBook.visibleHistory():List<Exchange> {
    if(Marking.EXCLUDE !in memory.marks.values)return letters
    val carried=mutableListOf<String>()
    val gone=hashSetOf<String>()
    for(e in letters)when{
        e.unanswered -> carried.add(e.id)
        e.abandoned || e.canResume -> {}
        else -> {
            if(memory.marks[e.id]==Marking.EXCLUDE)gone.addAll(carried)
            carried.clear()
        }
    }
    var hidden=false
    return letters.filter {
        if(!it.outgoing)hidden=memory.marks[it.id]==Marking.EXCLUDE
        !hidden && memory.marks[it.id]!=Marking.EXCLUDE && it.id !in gone
    }
}

// Check again repeats a reply's request and quotes the reply. Nothing of an excluded exchange
// goes into a new request, so its check isn't made until the writer restores it.
fun checkWithheld(book:LetterBook,reply:String):String? =
    if(book.memory.marks[reply]==Marking.EXCLUDE)"That reply is excluded from context. Restore it in Memory to check it again." else null

private fun List<Exchange>.recentPairs(limit:Int):List<Exchange> {
    if(limit<=0)return this
    var count=0
    for (i in indices.reversed()){
        val e=this[i]
        if(!e.outgoing && !e.abandoned && e.answer!=null && ++count==limit)return subList(i,size)
    }
    return this
}

// Keep the exact provider envelope and roles. No generated profile, system
// suffix, metadata, hidden command or partial snippet is inserted into a turn.
fun conversation(book:LetterBook, fresh:String, allow:Boolean, jpeg:String?=null,
                 budget:Int=PAST_BYTES, linked:String?=null,lane:HistoryLane?=null):Frame {
    val (history,effective)=book.inSequence(book.visibleHistory(),fresh,linked==null && jpeg==null)
    val base=frame(book.prompt,history,effective,budget,jpeg)
    val profile=book.memory
    if(!allow || !profile.enabled)return base
    val tail=base.pairs.recentPairs(profile.recent)
    val omitted=base.omitted+base.pairs.size-tail.size
    val recent=base.copy(pairs=tail,omitted=omitted)
    if(omitted==0 || (tail.isEmpty() && linked==null) || jpeg!=null ||
        (linked==null && (fresh.isBlank() || caution.containsMatchIn(fresh))))return recent
    return try {
        val seen=tail.mapTo(hashSetOf()){it.id}
        val same=tail.mapTo(hashSetOf()){it.user to it.answer}
        val q=if(linked==null)terms(fresh.takeLast(5000)) else emptySet()
        val preference=if(linked==null)asksFavorite.find(fresh.lowercase(Locale.ROOT)) else null
        if(linked==null && q.isEmpty() && preference==null)return recent
        val index=lane?.read(book)
        // A send never waits for a large index that is on its way. Where none was asked for
        // (a letter by post written while the app is closed) the tape is read here instead.
        if(lane!=null && index==null && book.letters.size>32 && linked==null && lane.expects(book))return recent
        val hits=book.memoryItems(index=index).asSequence().filter {
            it.canRecall && it.source.id !in seen && (it.source.user to it.source.answer) !in same
        }.mapNotNull { item ->
            val e=item.source
            if(linked!=null)return@mapNotNull if(e.id==linked)item to 1000 else null
            val details=index?.compiled?.get(e.id) ?: signal(e,book.versions.size)
            if(preference!=null) {
                val mine=preference.groupValues[1]=="my"
                val subject=if(mine)details.mySlot else details.theirSlot
                val asked=preference.groupValues[2].trim()
                if(subject!=null && (asked==subject || asked.startsWith(subject+" "))) {
                    val reason=if(mine) RecallReason.YOUR_TASTE else RecallReason.THEIR_TASTE
                    return@mapNotNull item.copy(reason=reason) to 100
                }
            }
            val a=details.mine
            val b=details.theirs
            val shared=q.intersect(a+b)
            val tagged=item.reason!=RecallReason.SHARED
            val narrow=shared.singleOrNull()?.let{it.length>=7 && it in a}==true
            if(shared.size<2 && !(tagged && narrow))return@mapNotNull null
            if(shared.none{it in a} && item.reason!=RecallReason.THEIR_TASTE && item.mark!=Marking.KEEP)return@mapNotNull null
            val score=shared.size*4+shared.count{it in a}*2+when {
                item.mark==Marking.KEEP -> 5
                tagged -> 2
                else -> 0
            }
            item to score
        }.sortedByDescending{it.second}
        val chosen=mutableMapOf<String,RecallReason>()
        var room=RECALL_BYTES
        for((m,_) in hits){
            val e=m.source
            val cost=e.sizeInContext()
            if(cost>room || !same.add(e.user to e.answer))continue
            chosen[e.id]=if(linked!=null)RecallReason.SCHEDULED else m.reason
            room-=cost
            if(chosen.size==2)break
        }
        if(chosen.isEmpty())return recent
        val past=book.letters.filter{it.id in chosen}
        recent.copy(pairs=past+tail,omitted=omitted-past.size,
            recalled=past.map{Recall(it.id,chosen.getValue(it.id))})
    } catch(_:Exception) { recent }
}
