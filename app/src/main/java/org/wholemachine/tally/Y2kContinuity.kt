package org.wholemachine.tally

import java.util.Locale

// A date mentioned in the correspondence is evidence about the subject. A
// phone timestamp, the date of a web crawl and a different event are not.
private val ageQuestion=Regex("""(?i)\b(?:how old|years? (?:old|since|ago)|how (?:long|many years)|decades?|centuries|old (?:film|movie)|how recent|how much time)\b""")
private val yearWord=Regex("""\b(?:1[0-9]{3}|2000)\b""")
private val releaseQuestion=Regex("""(?i)\b(?:release\w*|film|movie|premier\w*|came out|album|book|published)\b""")
private val sentenceBreak=Regex("""(?<=[.!?])\s+|\n+""")

internal data class Y2kInterval(val now:Int,val past:List<Int>){
    val recent get()=now-past.max()
    val distant get()=now-past.min()
    fun format():String{
        val years=if(recent==distant)recent.toString() else "$recent to $distant"
        return "Calendar reckoning: "+past.sorted().joinToString(" or ")+" to "+now+". Elapsed time: about "+years+
            (if(years=="1")" year. " else " years. ")+when{
                distant<10->"Full decades elapsed: zero. A decade is ten years. Give the interval in years. A decade hasn't passed yet."
                else->"By year the difference is "+(recent/10)+" whole decades and "+(recent%10)+" years."
            }+" Exact anniversaries depend on the month and day."
    }
}
internal fun timeSpan(year:Int,question:String,previous:String):Y2kInterval?{
    if(year !in 1999..2000 || !ageQuestion.containsMatchIn(question))return null
    fun dates(s:String)=yearWord.findAll(s).map{it.value.toInt()}.filter{it<=year}.distinct().take(4).toList()
    val mentioned=dates(question).filter{it!=year}
    val past=if(mentioned.isNotEmpty())mentioned else {
        val sentences=previous.replace(Regex("""[,;]\s+(?=(?:the |a )?(?:movie|film|liner|ship|book|release)\b)""",RegexOption.IGNORE_CASE),". ").split(sentenceBreak).filter{dates(it).isNotEmpty()}
        val chosen=if(releaseQuestion.containsMatchIn(question))sentences.firstOrNull{releaseQuestion.containsMatchIn(it)} else null
        dates(chosen ?:previous).filter{it!=year}
    }
    // Two close years usually mean "around X or Y". Don't guess which of two
    // unrelated events an ambiguous pronoun was about.
    return if(past.size==1 || (past.size==2 && past.max()-past.min()==1))Y2kInterval(year,past) else null
}
internal fun elapsedNote(year:Int,question:String,previous:String):String =
    timeSpan(year,question,previous)?.let{"[Your private note: "+it.format()+" Use your own words.]"} ?:""

private val wantsRepeat=Regex("""(?i)\b(repeat|again|rewrite|restate|verbatim|quote|say it|revise|same words|copy|reprint|translate|edit|version|rephrase)\b""")
private val stockClosing=Regex("""(?i)(?:[.!?]|\n)\s+(?:how (?:can|may|might|could) I (?:help|assist)(?: you)?(?: today)?|what (?:can|may) I (?:help you with|do for you)(?: today)?|is there anything else (?:I can (?:help you with|do for you)|you(?:'d| would) like to know))\?\s*$""")
private val tokenRuns=Regex("""[\p{L}\p{N}]+""")
private fun paragraphKey(text:String)=tokenRuns.findAll(text.lowercase(Locale.ROOT)).joinToString(" "){it.value}

// Relic sometimes copies a prior answer at the end of an otherwise good
// follow-up. Only drop a duplicate paragraph, never the only paragraph.
internal fun Frame.oneLetter(text:String):String {
    if(wantsRepeat.containsMatchIn(fresh))return text
    var result=text.trim()
    if(pairs.isNotEmpty()){
        val previous=pairs.takeLast(3).mapNotNull{it.answer}.map{paragraphKey(it)}
        val blocks=result.split(Regex("""\n\s*\n+"""))
        if(blocks.size>1){
            val kept=blocks.filterNot{block->
                val key=paragraphKey(block)
                key.length>=48 && previous.any{it.contains(key)}
            }
            if(kept.isNotEmpty() && kept.size<blocks.size)result=kept.joinToString("\n\n")
        }
    }
    if(prompt.contains("Your name is Tally.") && prompt.contains("You are writing to a friend.")){
        val closer=stockClosing.find(result)
        if(closer!=null && closer.range.first>=5)result=result.take(closer.range.first+1).trimEnd()
    }
    return result
}
