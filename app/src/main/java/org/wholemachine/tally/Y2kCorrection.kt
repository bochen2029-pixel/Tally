package org.wholemachine.tally

import java.util.Locale

private val wordFix=Regex("""(?i)^\s*(?:(?:no|sorry|i meant|i mean|correction|typo|actually|rather|it's|it is|make that)[,:\s]+)*[*“"]?([\p{L}][\p{L}\d'-]{3,31})[*”"]?[.!,]*\s*$""")
private val termFix=Regex("""[\p{L}][\p{L}\d'-]{2,31}""")
private val commonWords=setOf("what","where","which","when","why","about","this","that","there","here","those","them",
    "again","right","wrong","please","sorry","correct","saying","never","stop","other","wait","nothing","sure","maybe","thanks",
    "could","would","find","look","tell","have","know","good","really","does","more","instead","also","like","ignore","yeah","okay")
private val memoryQuestion=Regex("""(?i)\b(?:what (?:do|did|can|could|would) you (?:know|remember|tell me|recall|say) (?:of|about)|tell me (?:more |a bit )?about|(?:have you|ever) heard of|are you familiar with|do you know (?:of|about))\b""")
private val priorQuestion=Regex("""(?i)\b(who|when|what|where|which|why|how|tell|show|find|search|look|know|heard|read|explain|check|mean|do you|you know)\b""")

// One insertion, deletion, substituted character or adjacent transposition.
// Only a single unambiguous candidate in the previous question is eligible.
internal fun smallCorrection(a:String,b:String):Boolean {
    if(kotlin.math.abs(a.length-b.length)>1)return false
    if(a.length>b.length)return smallCorrection(b,a)
    var i=0
    while(i<a.length && a[i]==b[i])i++
    if(i==a.length)return true
    if(a.length<b.length)return a.substring(i)==b.substring(i+1)
    if(a.substring(i+1)==b.substring(i+1))return true
    return i+1<a.length && a[i]==b[i+1] && a[i+1]==b[i] && a.substring(i+2)==b.substring(i+2)
}

internal fun correctedQuestion(question:String,correction:String):String? {
    if(question.length>1400 || correction.length>90 || privateText(question) || question.contains("://"))return null
    val spelling=wordFix.matchEntire(correction.replace('’','\''))?.groupValues?.get(1) ?:return null
    val fixed=spelling.lowercase(Locale.ROOT)
    if(fixed in commonWords || !priorQuestion.containsMatchIn(question) && '?' !in question)return null
    val candidates=termFix.findAll(question).filter{match->
        val old=match.value.lowercase(Locale.ROOT)
        old !in commonWords && old.first().isLetter() && smallCorrection(old,fixed)
    }.toList()
    val target=candidates.singleOrNull() ?:return null
    if(target.value.equals(spelling,true) && question.trim().trimEnd('?').equals(spelling,true))return null
    return question.replaceRange(target.range,spelling)
}

// The tape and the user's bubbles keep what was actually typed. A correction
// supersedes the bad exchange only in the model's view, including after restart.
internal fun Frame.withCorrections():Frame {
    val past=ArrayList<Exchange>(pairs.size)
    val recalledIds=recalled.mapTo(hashSetOf()){it.source}
    for(e in pairs){
        val previous=past.lastOrNull()
        val rewrite=if(!e.outgoing && previous!=null && !previous.outgoing && previous.generation==e.generation &&
            previous.id !in recalledIds && e.id !in recalledIds)
            correctedQuestion(previous.user,e.user) else null
        if(rewrite==null)past.add(e) else{
            past.removeAt(past.lastIndex)
            past.add(e.copy(user=rewrite))
        }
    }
    val previous=past.lastOrNull()
    val rewrite=if(previous!=null && !previous.outgoing && recalled.none{it.source==previous.id})
        correctedQuestion(previous.user,fresh) else null
    if(rewrite!=null)past.removeAt(past.lastIndex)
    return copy(pairs=past,fresh=rewrite ?:fresh)
}

internal fun asksFromMemory(text:String)=memoryQuestion.containsMatchIn(text)
internal const val PERSONAL_KNOWLEDGE="[Read obvious typing slips naturally. A name followed by a category means that maker's products. Answer the intended question from memory, naming concrete examples where possible.]"

internal fun archiveChoice(question:String,force:Boolean):Y2kAsk? {
    if(offlineLetter(question))return null
    val direct=requestedArchive(question)
    if(direct!=null || !force)return direct
    if(privateText(question))return null
    val url=Regex("""(?i)https?://[^\s]+""").find(question)?.value?.trimEnd('.',',','?',')')
    if(url!=null)return Y2kAsk(url=url)
    return requestedArchive("Look up "+question) ?:Y2kAsk()
}

// Ordinary questions about an object and its purpose are easily mistaken
// for a quoted product name. Keep the writer's wording, with a reading cue.
private val plainDefinition=Regex("""(?i)\b(?:what(?:'s| is| are)(?: meant by)? (?:a |an |the )|what does .{1,65} mean\b|what do you (?:call|use) (?:a |an )|explain (?:what |how )?(?:a |an ))""")
private val changedSubject=Regex("""(?i)^\s*(?:pivot\b|unrelated\b|new (?:topic|question|subject)\b|switching (?:topics|gears)\b|change of (?:topic|subject)\b|on another note\b)""")
internal fun newSubject(text:String)=changedSubject.containsMatchIn(text)
internal fun definitionHint(text:String):String{
    val tidy=text.trim().replace('’','\'').replace(Regex("""\s+""")," ")
    if(!plainDefinition.containsMatchIn(tidy) || tidy.contains('"') || tidy.contains('“'))return ""
    val transition=if(newSubject(text))"The writer has switched topics. " else ""
    return "["+transition+"Read the words as an ordinary description. Explain the object and its use in plain words. "+
        "Avoid repeating their phrasing or treating a purpose as part of a proper name. If uncertain, say which part is unclear. Answer in one or two sentences.]"
}
