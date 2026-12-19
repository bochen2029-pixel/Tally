package org.wholemachine.tally

import kotlinx.serialization.json.*

// L3, the free discriminator (design-checkin §2.4.1, after Dave's discriminator.rs), in Write first's own files: a pure
// check on every letter she writes by herself (origin "model": the planner's returns, her promises kept and check-ins),
// run in AgendaWorker after the [PASS] rule and before the optional JEV review. A letter the writer asked for goes as
// written. A model leans toward speaking, and its failures have a shape: the instructions leaking through, a form letter
// ("Just checking in!"), pressure about the owner's silence, a string of questions, or her last letter again. A drop
// closes the plan "held", unseen: no letter, no notice and no tape line. It goes to first/drops/<book> with its reason
// and text, so a wrong catch can be seen; the letters the JEV review held back go there too.
private const val SHORTEST=16
private const val LONGEST=1200
// Dave's is_too_similar_to_last_reach: Jaccard of at least 0.8 over the first 12 words, never under six words.
private const val REPEAT_WORDS=12
private const val REPEAT_FEWEST=6
private const val REPEAT_SIMILAR=0.8
// The letters held back that first/drops/<book> keeps, newest last.
const val AGENDA_DROPS=20

enum class AgendaDrop(val why:String){
    LEAK("it showed its instructions"),
    SHORT("it was too short to be a letter"),
    LONG("it ran longer than a few lines"),
    FORM("it read like a form letter"),
    PRESSURE("it pressed about the silence"),
    QUESTIONS("it asked too many questions"),
    REPEAT("it repeated her last letter"),
}

// keep: deliver it. drop: hold it back, for this reason. passed: her own [PASS] (or nothing at all), which the [PASS]
// rule closes quietly before this check; it is her decision, not a drop.
data class AgendaHeard(val keep:Boolean,val drop:AgendaDrop?=null){
    val passed get()=!keep && drop==null
    companion object {
        val KEEP=AgendaHeard(true)
        val PASSED=AgendaHeard(false)
    }
}

// One letter held back: when, its plan, why (a drop's reason, or the review's) and its text.
data class AgendaDropped(val at:Long,val plan:String,val reason:String,val text:String)

object AgendaVoice {
    // The review's reason in the log, beside AgendaDrop's.
    const val REVIEWED="the review held it back"
    private val lock=Any()

    // The [PASS] rule as the core applies it to a letter she writes first (passedQuietly): empty, or [PASS] anywhere.
    private val pass=Regex("""\[\s*PASS\s*]""",RegexOption.IGNORE_CASE)

    // The cue's and the note's own words, which never belong in a letter.
    private val leaks=listOf("private scheduled check","around this letter","note from the app","chosen_by",
        "chosen by the writer","\"topic\"","\"due\":","context for a possible letter","this instruction",
        "never quote this note","mention any of this only","letter of your own","worth a few lines to you now","[around")

    // A form letter: what an assistant says to anyone, about nothing in particular.
    private val forms=listOf("just checking in","just checking up","just wanted to check in","wanted to check in",
        "checking in on you","checking in to see","checking in with you","just wanted to see how you","just wanted to say hi",
        "just saying hi","just popping in","just dropping in","just a quick note","touching base","hope you're doing well",
        "hope you are doing well","hope you're well","hope you are well","hope this finds you","hope all is well",
        "hope everything is going well","hope you're having a great day","hope you're having a good day",
        "how's your day going","how is your day going","how's your week going","how is your week going",
        "how are you doing today","is there anything i can","anything i can do for you",
        "let me know if you need","let me know if there's anything","feel free to reach out","reach out anytime",
        "don't hesitate","i'm here if you need","i'm always here","here if you need anything","here for you if")

    // A letter that is nothing but a greeting and a question anyone could ask anyone.
    private val greeting=Regex("""^(?:(?:hi|hey|hello|hiya|howdy|yo|morning|afternoon|evening|good morning|good afternoon|good evening|there|again|friend)\s+)+""")
    private val idle=setOf("how are you","how are you doing","how are you today","how are you doing today",
        "how's it going","how is it going","how have you been","how's everything","how is everything","how are things",
        "what's up","what's new","how's your day","how was your day","how's life","you there","are you there",
        "you okay","are you okay","everything okay","all good","how goes it","how're you","how you doing")

    // Pressure about the silence: noticing it, counting it, or asking after an answer. Counting time since something of
    // the writer's own ("three days since your interview", "two weeks since you started") is no pressure.
    private const val COUNT="""(?:\d+|one|two|three|four|five|six|seven|eight|nine|ten|a few|a couple of|several|many)"""
    private const val SINCE="""since (?:you (?:last )?(?:wrote|answered|replied|wrote back|got in touch)|your last|our last|we (?:last )?(?:talked|spoke|wrote)|i (?:last )?heard)"""
    private val pressure=listOf(
        Regex("""\b(?:haven't|have not|hadn't|not) heard (?:back )?from you"""),
        Regex("""\bit(?:'s| has| had) been (?:quite |such |almost |nearly |over )?(?:a while|ages|forever|so long|too long|some time|a long time|days|weeks)\b"""),
        Regex("""\bit(?:'s| has| had) been (?:almost |nearly |over )?$COUNT (?:days|weeks)(?: now)?(?:[.!…]|$| $SINCE)"""),
        Regex("""\bbeen (?:a while|ages|so long|too long) since\b"""),
        Regex("""\byou(?:'ve| have)? (?:been |gone |went |gotten |got )(?:so |very |awfully |rather |a bit |pretty )?(?:quiet|silent)"""),
        Regex("""\b(?:so|very|awfully) quiet lately\b"""),
        Regex("""\bwhere(?: have you been| did you go|'d you go)\b"""),
        Regex("""\b(?:are )?you still (?:there|with me)\b"""),
        Regex("""\bsince (?:you|we|i) last (?:wrote|answered|replied|talked|spoke|heard|wrote back|got in touch)"""),
        Regex("""\bsince i (?:last )?heard from you"""),
        Regex("""\bmiss(?:ed)? (?:hearing from you|your letters|your replies)"""),
        Regex("""\byou (?:didn't|did not|never|haven't|have not) (?:answer|reply|respond|write back|answered|replied|responded|written back|written)\b"""),
        Regex("""\bno (?:answer|reply|word|letter) from you\b"""),
        Regex("""\bdid you (?:get|see|read) my (?:last )?(?:letter|message|note)"""),
        Regex("""\bin case you missed\b"""),
        Regex("""\b(?:still )?waiting (?:to hear|for your (?:letter|reply|answer|word))"""),
        Regex("""\b$COUNT (?:whole |long |quiet |silent )?(?:days?|weeks?) (?:$SINCE|without (?:a word|a letter|hearing|you|your|news|an answer|a reply)|of silence|and no word)"""),
        Regex("""\b(?:day|week) (?:\d+|two|three|four|five|six|seven) (?:of silence|without)\b"""),
    )

    // Curly quotes and apostrophes, dashes and runs of space as plain text, lowercased.
    private fun plain(text:String)=text.replace('’','\'').replace('‘','\'').replace('“','"').replace('”','"')
        .replace('—',' ').replace('–',' ').lowercase().replace(Regex("""\s+""")," ").trim()

    private fun words(text:String)=plain(text).split(Regex("""[^\p{L}\p{N}']+""")).map{it.trim('\'')}.filter{it.isNotEmpty()}

    // Dave's rule: the first 12 words of each, as sets, at least 80% alike, when both have six words or more.
    fun repeats(text:String,last:String?):Boolean{
        if(last.isNullOrBlank())return false
        val a=words(text)
        val b=words(last)
        if(a.size<REPEAT_FEWEST || b.size<REPEAT_FEWEST)return false
        val x=a.take(REPEAT_WORDS).toSet()
        val y=b.take(REPEAT_WORDS).toSet()
        return (x intersect y).size.toDouble()/(x union y).size>=REPEAT_SIMILAR
    }

    // The questions in a letter: each run of question marks (with any exclamation marks in it) is one.
    fun questions(text:String)=Regex("""[?？][?？!！]*""").findAll(text).count()

    // The check, first reason wins (§2.4.1): leak, too short, too long, form letter, pressure, too many questions,
    // repeat. last is her previous letter written by herself. A letter may ask two questions (more is a questionnaire);
    // after two unanswered letters it asks none, as a check-in's topic says by then.
    fun heard(text:String,last:String?=null,unanswered:Int=0):AgendaHeard{
        if(text.isBlank() || pass.containsMatchIn(text))return AgendaHeard.PASSED
        val plain=plain(text)
        fun drop(d:AgendaDrop)=AgendaHeard(false,d)
        if(leaks.any{plain.contains(it)})return drop(AgendaDrop.LEAK)
        val body=text.trim()
        if(body.length<SHORTEST)return drop(AgendaDrop.SHORT)
        if(body.length>LONGEST)return drop(AgendaDrop.LONG)
        if(forms.any{plain.contains(it)})return drop(AgendaDrop.FORM)
        val bare=plain.replace(Regex("""[^\p{L}\p{N}' ]+""")," ").replace(Regex("""\s+""")," ").trim()
        if(idle.contains(bare.replace(greeting,"").trim()))return drop(AgendaDrop.FORM)
        if(pressure.any{it.containsMatchIn(plain)})return drop(AgendaDrop.PRESSURE)
        if(questions(text)>(if(unanswered>=2)0 else 2))return drop(AgendaDrop.QUESTIONS)
        if(repeats(text,last))return drop(AgendaDrop.REPEAT)
        return AgendaHeard.KEEP
    }

    // AgendaWorker's question about the letter written for p, before it is delivered: the reason to hold it back, or
    // null. Only her own letters are checked; one the writer asked for (origin "me") goes as written. book is the profile
    // as the request saw it: her previous letter written by herself is the newest of hers, and the letters of hers at the
    // tail are the unanswered ones.
    fun drop(p:Plan,book:LetterBook,msg:String):AgendaDrop?{
        if(p.origin!="model")return null
        val last=book.letters.lastOrNull{it.outgoing}?.answer
        return heard(msg,last,book.letters.takeLastWhile{it.outgoing}.size).drop
    }

    // The drop log, first/drops/<book>: a JSON list, newest last.
    fun key(book:String)="first/drops/"+book
    fun drops(v:String?):List<AgendaDropped> = if(v.isNullOrBlank())emptyList() else runCatching{
        Json.parseToJsonElement(v).jsonArray.mapNotNull{e->
            val o=e as? JsonObject ?:return@mapNotNull null
            fun s(k:String)=(o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
            AgendaDropped(s("at").toLongOrNull() ?:return@mapNotNull null,s("plan"),s("reason"),s("text"))
        }
    }.getOrDefault(emptyList())
    fun logged(old:String?,d:AgendaDropped,keep:Int=AGENDA_DROPS):String=buildJsonArray{
        for(x in (drops(old)+d).takeLast(keep))addJsonObject{put("at",x.at);put("plan",x.plan);put("reason",x.reason);put("text",x.text)}
    }.toString()

    // A letter held back, logged. Workers run at once, so one lock keeps an entry from being lost.
    fun log(app:TallyApp,p:Plan,reason:String,msg:String,now:Long){
        runCatching{synchronized(lock){
            val k=key(p.book)
            app.tape.configure(k,logged(app.tape.setting(k),AgendaDropped(now,p.id,reason,msg.trim())))
        }}
    }
    // In AgendaWorker: true when L3 holds this letter back, logged with its reason.
    fun held(app:TallyApp,book:LetterBook,p:Plan,msg:String,now:Long):Boolean{
        val d=drop(p,book,msg) ?:return false
        log(app,p,d.why,msg,now)
        return true
    }
}
