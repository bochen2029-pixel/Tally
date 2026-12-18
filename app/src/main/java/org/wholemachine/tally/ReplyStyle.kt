package org.wholemachine.tally

import kotlinx.serialization.json.*
import java.util.Locale

enum class LengthMode(val title:String) { AUTO("Auto"), BRIEF("Brief"), DETAILED("Detailed"), ORIGINAL("Original") }
enum class ReviewMode(val title:String) { OFF("Off"), OBSERVE("Observe"), FIRST("Review first") }
data class ReplySettings(val length:LengthMode=LengthMode.ORIGINAL,val review:ReviewMode=ReviewMode.OFF,
                         val threshold:Int=95,val deadline:Int=750,val speech:Boolean=false,val weak:Boolean=false,
                         val timing:MessageTiming=MessageTiming.INSTANT,
                         val chooseTurn:Boolean=false,val checkTurn:Boolean=false,val removeEmDashes:Boolean=false,
                         val dateline:Boolean=false,val later:Boolean=false) {
    val packed get()=listOf(length.name,review.name,threshold,deadline,speech,weak,timing.name,chooseTurn,checkTurn,removeEmDashes,dateline,later).joinToString("|")
    companion object {
        fun read(raw:String?,standard:Boolean=false):ReplySettings {
            if(raw==null)return ReplySettings(if(standard)LengthMode.AUTO else LengthMode.ORIGINAL)
            return runCatching {
                val p=raw.split('|')
                require(p.size in listOf(6,7,9,10,11,12))
                val t=p[2].toInt()
                val d=p[3].toInt()
                require(t in 80..99 && d in listOf(250,750,1500))
                ReplySettings(LengthMode.valueOf(p[0]),ReviewMode.valueOf(p[1]),t,d,
                    p[4].toBooleanStrict(),p[5].toBooleanStrict(),
                    p.getOrNull(6)?.let{MessageTiming.valueOf(it)} ?:MessageTiming.INSTANT,
                    p.getOrNull(7)?.toBooleanStrict() ?:false,p.getOrNull(8)?.toBooleanStrict() ?:false,
                    p.getOrNull(9)?.toBooleanStrict() ?:false,p.getOrNull(10)?.toBooleanStrict() ?:false,
                    p.getOrNull(11)?.toBooleanStrict() ?:false)
            }.getOrDefault(ReplySettings())
        }
    }
}

enum class Pace(val title:String,val cue:String) {
    FREE("Original wording",""),
    DIRECT("Your words set the format",""),
    SHORT("Brief","Let's talk in short replies."),
    LISTEN("Just listen","Stay with that for a moment. A few words are enough. Leave out advice and follow-up questions."),
    LONG("Detailed","Take the time to develop this. Walk me through the reasoning and use a concrete example when it helps.")
}
data class StyleDecision(val pace:Pace,val reason:String)
private val specified=Regex("""(?i)\b(?:keep (?:it|this|that|your (?:reply|answer)s?) (?:short|brief|concise)|briefly|quick answer|in brief|(?:a|one|two|three|\d+) (?:short )?(?:sentence|paragraph|word|line|bullet)s?|short (?:answer|repl(?:y|ies)|version)|concise|yes or no|no explanation|no need to elaborate|only (?:say|reply|answer)|just (?:the |give me the )?(?:answer|number)|go deep(?:er)?|in (?:great |more |full )?detail|detailed|in depth|step by step|take your time|long (?:reply|answer|version)|expand on|don't (?:be brief|keep it short)|return only|exactly|verbatim|json|yaml|csv|haiku|sonnet|translate|code only)\b""")
private val company=Regex("""(?i)\b(?:just (?:listen|sit with|hear me|be here|venting)|no advice|no solutions|don['’]t (?:want|need|give me) (?:any |your )?advice|don['’]t (?:try to )?fix (?:it|this)|only need you to listen|let me vent)\b""")
private val greeting=Regex("""(?i)^(?:hey|hi|hello|good (?:night|morning|afternoon|evening))(?:[,!\s]+tally)?[\p{P}\s]*$""")
private val quick=Regex("""(?i)^(?:thanks(?: a lot)?|thank you|okay|got it|fair enough|that's it|lol|haha|yeah|yep|nope|right|really|why|and then|how so|are you sure)[\p{P}\s]*$""")
private val explore=Regex("""(?i)\b(?:brainstorm|trade[ -]?offs|pros and cons|compare and contrast|walk me through|think (?:it|this|that) through|design a plan|unpack|help me weigh|what are the implications|explore (?:the|this)|hash (?:this|it) out|weigh the options|break (?:this|it) down)\b""")
private val shortPreference=Regex("""(?i)\b(?:let's (?:talk in |keep (?:our )?)short replies|(?:from now on|going forward|generally|always)[, ]+(?:please )?(?:be (?:brief|concise)|keep (?:it|(?:your )?(?:answers|replies)) (?:short|brief))|i (?:usually |generally )?prefer (?:brief|short|concise) (?:answers|replies))\b""")
private val longPreference=Regex("""(?i)\b(?:i (?:generally |usually )?prefer (?:long|detailed|in.depth) (?:replies|answers)|(?:from now on|going forward|always)[, ]+(?:please )?(?:go (?:into detail|deep)|give (?:me )?detailed (?:answers|replies)))\b""")
private val resetPreference=Regex("""(?i)\b(?:back to normal|no more short replies|stop (?:being brief|keeping it short)|forget (?:the|my) (?:length|brevity) preference|use your (?:own|usual) judgment)\b""")
private fun preference(text:String):Pace? {
    val plain=text.takeLast(1400).replace('’','\'')
    if(plain.contains('"') || plain.contains('“') || plain.contains("if I say",true))return null
    return listOf(shortPreference to Pace.SHORT,longPreference to Pace.LONG,resetPreference to Pace.FREE)
        .mapNotNull{(r,p)->r.findAll(plain).lastOrNull()?.let{it.range.first to p}}.maxByOrNull{it.first}?.second
}
fun chooseStyle(book:LetterBook,base:Frame,mode:LengthMode,spoken:Boolean=false,longMemory:Boolean=false):StyleDecision {
    // A letter left quiet goes along with the next one in its own words, but the cue follows the words just written.
    // A standing preference in it ("from now on…") is sent all the same, so it still gives the directions.
    val sent=base.fresh.trim().takeLast(5000).replace('’','\'')
    val text=book.paceWords(base.fresh).trim().takeLast(5000).replace('’','\'')
    fun choose(p:Pace,why:String)=StyleDecision(p,why)
    if(mode==LengthMode.ORIGINAL || base.jpeg!=null || text.isEmpty() || text=="…")
        return choose(Pace.FREE,"No extra guidance.")
    if(specified.containsMatchIn(text) || preference(sent)!=null || text.contains("\u0060\u0060\u0060"))
        return choose(Pace.DIRECT,"The message already gives directions.")
    if(company.containsMatchIn(text))return choose(Pace.LISTEN,"You asked for company or space.")
    if(mode==LengthMode.BRIEF)return choose(Pace.SHORT,"Your default for this profile.")
    if(mode==LengthMode.DETAILED)return choose(Pace.LONG,"Your default for this profile.")
    if(greeting.matches(text))return choose(Pace.FREE,"A greeting needs no extra guidance.")
    if(quick.matches(text))return choose(Pace.SHORT,"A quick exchange.")
    if(explore.containsMatchIn(text) || (text.count{it=='?'}>=2 && text.length>98))
        return choose(Pace.LONG,"The question invites exploration.")
    // Prefer explicit ongoing directions. Only a local enum can cross the window.
    val eligible=if(longMemory && book.memory.enabled)book.visibleHistory() else base.pairs
    for(e in eligible.asReversed()){
        if(e.answer==null || e.abandoned || e.generation!=book.versions.size || e.photo!=null || e.outgoing ||
            book.memory.marks[e.id]==Marking.CLOSED || privateText(e.user.takeLast(1400)))continue
        val p=preference(e.user) ?:continue
        if(p==Pace.FREE)break
        return choose(p,"You asked for this pace earlier in the conversation.")
    }
    if(spoken && text.length<115 && text.endsWith('?'))return choose(Pace.SHORT,"A short spoken question.")
    return choose(Pace.FREE,"Let the conversation set the pace.")
}

fun Frame.withCue(cue:String):Frame {
    if(cue.isBlank() || jpeg!=null || fresh.length+cue.length+2>MAX_LETTER)return this
    return copy(fresh=cue+"\n\n"+fresh)
}

// These are repair options, never arbitrary model-supplied instructions.
enum class Repair(val title:String,val criterion:String,val note:String="") {
    KEEP("Keep reply","The draft is acceptable, the evidence is ambiguous, or changing it would risk disrupting the conversation."),
    CORRECT("Honor correction","The draft contradicts a specific correction in the supplied dialogue.",
        "Follow the writer's latest correction precisely. Keep the rest of the conversation intact."),
    GROUND("Verify claim","The draft claims to remember something unsupported by the supplied dialogue. Exclude obvious fiction.",
        "Check the actual correspondence. If the detail is missing, say so simply. Do not invent an answer or ask for a secret."),
    QUIET("Leave out advice","The writer explicitly asks to be heard without advice and the draft gives advice or presses for answers.",Pace.LISTEN.cue),
    SHORTEN("Shorten","A clearly requested brief reply has become long or repetitive.",Pace.SHORT.cue),
    RESTORE("Restore exchange","The optional earlier exchange in candidate directly clarifies a missing shared reference. A word in common is insufficient.")
}
data class Verdict(val repair:Repair,val probability:Double,val confidence:Double)
fun verdict(json:String):Verdict?=runCatching {
    val a=Json.parseToJsonElement(json).jsonObject.getValue("answers").jsonObject.getValue("repair").jsonObject
    val pick=Repair.valueOf(a.getValue("choice").jsonPrimitive.content.uppercase(Locale.ROOT))
    val d=a.getValue("probabilities").jsonObject
    require(d.keys==Repair.entries.map{it.name.lowercase(Locale.ROOT)}.toSet())
    fun probability(v:JsonElement):Double {
        require(!v.jsonPrimitive.isString)
        return v.jsonPrimitive.double.also{require(it.isFinite() && it in 0.0..1.0)}
    }
    val probs=d.mapValues{probability(it.value)}
    val p=probs.getValue(pick.name.lowercase(Locale.ROOT))
    require(p==probs.values.maxOrNull() && kotlin.math.abs(probs.values.sum()-1)<0.02)
    Verdict(pick,p,probability(a.getValue("confidence")))
}.getOrNull()

enum class Outcome(val title:String) {
    STREAM("Streamed normally"),SKIP("Review bypassed"),MISSING("No JEV key"),WAIT("No review recorded yet"),
    OBSERVED("Observed only"),ORIGINAL("Original delivered"),REVISED("One retry delivered"),
    FALLBACK("Retry failed · original kept"),UNAVAILABLE("Review unavailable · original kept"),
    LOW("Below threshold · original kept"),PAUSED("Review is cooling down"),UNSUITABLE("No matching source or action")
}
data class ReplyNote(val turn:String,val pace:Pace,val outcome:Outcome,val pick:Verdict?=null) {
    val packed get()=listOf(turn,pace.name,outcome.name,pick?.repair?.name.orEmpty(),pick?.probability,pick?.confidence).joinToString("|")
    companion object {
        fun read(value:String?):ReplyNote?=runCatching {
            val d=value!!.split('|')
            ReplyNote(d[0],Pace.valueOf(d[1]),Outcome.valueOf(d[2]),if(d[3].isBlank())null else Verdict(Repair.valueOf(d[3]),d[4].toDouble(),d[5].toDouble()))
        }.getOrNull()
    }
}
