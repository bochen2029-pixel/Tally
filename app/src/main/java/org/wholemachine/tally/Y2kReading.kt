package org.wholemachine.tally

import kotlinx.serialization.json.*
import java.util.Locale

// Only extracts that were handed to the writer are kept, on the corresponding
// reply, separate from both people's words. No global store or other profile.
internal data class Y2kSource(val title:String,val url:String,val day:String,val passage:String,val opened:Boolean){
    fun picture()=buildJsonObject{
        put("title",title);put("url",url);put("date",day)
        put("passage",passage);put("opened",opened)
    }
}

internal fun List<Y2kSource>.receipt():String =
    if(isEmpty())"" else JsonArray(take(3).map{it.picture()}).toString()

internal fun y2kReadings(raw:String):List<Y2kSource> {
    if(raw.isBlank())return emptyList()
    return runCatching {
        Json.parseToJsonElement(raw).jsonArray.take(3).mapNotNull {
            val obj=it as? JsonObject ?:return@mapNotNull null
            val passage=obj.stringAt("passage")?.takeIf(String::isNotBlank) ?:return@mapNotNull null
            val url=obj.stringAt("url")?.takeIf(::periodUrl) ?:return@mapNotNull null
            val day=obj.stringAt("date") ?:return@mapNotNull null
            if(backSearchLate(day))return@mapNotNull null
            Y2kSource(obj.stringAt("title").orEmpty().take(150),url,day,passage.take(2400),obj.stringAt("opened")=="true")
        }
    }.getOrDefault(emptyList())
}

// Some modern mirrors are dated by the age of a work they reprinted.
private val mirrors=setOf("wikipedia.org","fandom.com","youtube.com","facebook.com","wordpress.com",
    "github.io","twitter.com","reddit.com","medium.com","substack.com","web.archive.org","tumblr.com")
internal fun periodUrl(url:String):Boolean {
    val host=publicLink(url)?.host?.trimEnd('.') ?:return false
    return mirrors.none{host==it || host.endsWith("."+it)}
}

private val noWeb=Regex("""(?i)\b(?:do not|don't|never|stop|without|no need to|no|not to|skip|avoid)\s+(?:\w+\s+){0,3}(?:search\w*|look\w* (?:\w+ )?up|brows\w*|web|internet|fetch\w*|going online)\b|\b(?:stay offline|from memory only|keep it offline|offline only)\b""")
private val request=Regex("""(?i)\b(?:look(?:ing)? (?:it |that |this |them )?up(?! (?:at|to|from|in)\b)|search(?: up)?(?: (?:the )?(?:web|news|net|internet|online))?(?: for)?|(?:check|find|verify|research|read) (?:the )?(?:news|internet|web|online)|(?:use |run )?(?:websearch|webfetch|backsearch)|browse (?:the )?(?:web|internet)|google)\b""")
private val postposedLookup=Regex("""(?i)\blook (.{1,110}?) up(?: on the (?:web|internet))?(?=[?.!,; ]|$)""")
private val urlPattern=Regex("""(?i)https?://[^\s<>"]+""")
private val refOnly=Regex("""(?i)^(?:(?:it|that|this|for|one|me|more|again|about|them|him|her|those|these|on|what|and|please|can|you|could|would|look|up|the|search|web|online|subject|topic|check|tell|find|out|fact|story|article|paper|page|source|from|really|did|is|there|true|say|said|they|your|last|answer|[^\w])+\s*)$""")
private val littleWords=("the of and is are was were in for from by with it they we he she his her you your our my me " +
    "us this that these those what how when why where who which would could please online tally about after before into " +
    "there have had has can tell look search web websearch webfetch internet backsearch find read give any some many just " +
    "now then year today tonight next week news latest most recent back out real really did does know confirm report facts " +
    "fact historical according there think said say write why use under only number actually hit called also very make more " +
    "for information one detail details estimates value down any their them get quick go check name sure show more also").split(" ").toSet()
private val wordPattern=Regex("""[\p{L}\p{N}]+""")
private fun norm(w:String):String=w.lowercase(Locale.ROOT).let{if(it.length>4 && it.endsWith("s") && !it.endsWith("ss")) it.dropLast(1) else it}
internal fun archiveTerms(s:String):List<String> = wordPattern.findAll(s).map{norm(it.value)}
    .filter{it.length>2 && it !in littleWords}.distinct().take(16).toList()
internal fun offlineLetter(text:String)=noWeb.containsMatchIn(text.replace('’','\''))

// A direct request in the middle of a letter gets a real lookup even if Relic
// would have improvised. Send only the public subject to search. For "look
// that up", let Relic resolve the reference using the conversation first.
internal data class Y2kAsk(val terms:String="",val url:String="")
internal fun requestedArchive(text:String):Y2kAsk? {
    val s=text.trim().replace('’','\'')
    if(s.length>8192 || offlineLetter(s))return null
    val url=urlPattern.find(s)?.value?.trimEnd('.',',',';',')','?','!')
    if(url!=null && Regex("""(?i)\b(read|open|look|check|search|fetch|webfetch|summari[sz]e)\b""").containsMatchIn(s))
        return Y2kAsk(url=url)
    val match=request.find(s)
    val reversed=postposedLookup.find(s)?.groupValues?.get(1)
    if(match==null && reversed==null)return null
    val prefix=s.substring(0,match?.range?.first ?:0)
    if(Regex("""(?i)\b(?:a|the|my|our|to|of|previous|last|your|how to|can I|after|did you|I did|if you)\s+$""").containsMatchIn(prefix) &&
        !prefix.endsWith("want you to ",true) && !prefix.endsWith("need you to ",true))return null
    if(Regex("""(?i)\b(?:search history|search engine|search party|search and rescue|search results|search box|search for meaning|job search|soul.search|my (?:email|gmail|messages|mail|calendar|records|notes|contacts))\b""").containsMatchIn(s))return null
    val tail=if(match==null)"" else s.substring(match.range.last+1)
    if(tail.isBlank() && match?.value?.endsWith("news",true)==true)return Y2kAsk("news December 1999")
    val subject=(reversed ?:tail).split(Regex("""(?i)[?!;\n]|[.](?:\s|$)|,? (?:and|then) (?:then |please )?(?:tell|write|give|make|use|put|work|weave|explain|see|say|bring|let|fit|send|keep|share|turn|report|call|help|read)\b"""),2).first()
        .trim(' ',',',':','.','?','!','"')
    if(subject.startsWith("at ",true) || subject.startsWith("to ",true))return null
    val clean=subject.replace(Regex("""(?i)^(?:(?:the|web|internet|online|on|for|up|about|me|and|webfetch|websearch|a|an)\s+)+"""),"")
    if(clean.length>500 || refOnly.matches(clean) || clean.isBlank() || privateText(clean) || clean.contains("://"))return Y2kAsk()
    val important=archiveTerms(clean)
    val terms=wordPattern.findAll(clean).map{it.value}.filter{norm(it) in important}.distinctBy{norm(it)}.take(9).toList()
    val term=terms.joinToString(" ").take(160)
    return Y2kAsk(term.takeIf{it.isNotBlank() && WebIntent(false,it).valid()}.orEmpty())
}

// Do not accept a match on "capacity" for a question about Titanic. Require a
// specific subject in the title, URL or passage, then prefer corroborating terms.
internal class Y2kTopic(val query:String) {
    val terms=archiveTerms(query)
    private val named=wordPattern.findAll(query).filter{it.value.first().isUpperCase()}.map{norm(it.value)}
        .filter{it in terms && it !in setOf("new","can","please","could","archive","source","find","look","how","tell","latest","estimate")}
        .distinct().toList()
    fun score(title:String,body:String,url:String):Int{
        if(terms.isEmpty())return 0
        val heading=wordPattern.findAll(title+" "+url).map{norm(it.value)}.toSet()
        val words=wordPattern.findAll(body).map{norm(it.value)}.toSet()
        // A result for a different catalog or flight number isn't a match
        // even when the two titles differ by just one word.
        if(terms.any{t->t.length>=3 && t.all(Char::isDigit) && (t.toIntOrNull() ?:-1) !in 1700..2000 &&
                t !in heading && t !in words})return 0
        val overlap=terms.filter{it in heading || it in words}
        if(overlap.isEmpty() || named.isNotEmpty() && named.none{it in overlap})return 0
        if(terms.size>1 && overlap.size<2 && (named.isEmpty() || named.first() !in heading || named.size>1))return 0
        return overlap.sumOf { 2 + (if(it in heading)3 else 0) + (if(it in named)2 else 0) }
    }
}

private val macros=Regex("""\\(?:altaffilmark|altaffiltext|affiliation|label|cite|ref|bibitem|footnote)\s*\{[^}]{0,420}\}""")
private val spaces=Regex("""\s+""")
private val authorStart=Regex("""(?:\\author\s*\{|\\bigskip\s+|(?:^|\n)\s*(?:[Bb]y|[Aa]uthors?:)\s+)([\p{Lu}][\p{L}.'’-]*(?: +[\p{L}.'’-]+){1,5})(?=\s*(?:\\altaffilmark|\$\^|,|\\and\b|\}|;|\n))""")
private val namedLine=Regex("""(?:^|\n)\s*([\p{Lu}][\p{L}.'’-]*(?: +[\p{L}.'’-]+){1,5})\s*\$\^\{[\d,]+\}""")
private val markEnd=Regex("""(?i)\\(?:end\{abstract\}|keywords?\b|section\b)|##\s+(?:introduction|background)\b""")
private val markStart=Regex("""(?i)\\begin\{abstract\}|#{1,3} +abstract\b|\\abstract\{|\\bigskip\s*\n""")

// Preserve the byline separately from the body, never infer it from the site's
// domain. Most of the scientific material is delivered as typesetting source.
private fun firstByline(text:String):String? {
    val open=text.take(4500)
    val match=authorStart.find(open) ?:namedLine.find(open) ?:return null
    return match.groupValues[1].trim().takeIf{it.length in 4..75}
}
private fun prose(raw:String)=raw
    .replace(macros,"").replace("\\kmsm","km/s/Mpc").replace("\\kms","km/s")
    .replace("\\h0","H0").replace("\\pm","±").replace("\\sim","~")
    .replace(Regex("""\\(?:title|author|textbf|emph|section)\{([^}]+)\}"""),"$1")
    .replace(Regex("""\\(?:bigskip|medskip|smallskip|it|bf|rm|noindent)\b""")," ")
    .replace(Regex("""\$\^\{[0-9, ]+\}\$"""),"")
    .replace(Regex("""[\p{Cc}&&[^\s]]""")," ").replace("~"," ").replace("--","-")
    .replace(spaces," ").trim()

private fun untilSentence(text:String,n:Int):String {
    if(text.length<=n)return text
    val cut=text.lastIndexOf(". ",n)
    if(cut>=n/3)return text.take(cut+1)
    return text.take(n).substringBeforeLast(" ")+"…"
}

internal fun excerptFor(raw:String,terms:List<String>,start:Int=0,snippet:String=""):String {
    val original=raw.drop(start.coerceIn(0,raw.length)).take(120_000)
    val lead=if(start==0)firstByline(original) else null
    val author=lead?.let{"First listed author: "+it+"\n"}.orEmpty()
    val text=prose(original)
    if(text.isBlank())return ""
    // An abstract contains the conclusion as well as the subject. Avoid losing
    // the answer by cutting off the sentence after the matching keywords.
    val head=original.take(18_000)
    val end=markEnd.find(head)?.range?.first ?:head.length
    val first=markStart.findAll(head.take(end)).lastOrNull()?.range?.last?.plus(1)
    val intro=if(first!=null && first<end)prose(head.substring(first,end)) else ""
    if(intro.length>=120)return author+untilSentence(intro,1400)
    if(text.length<=1350)return author+text
    val summary=prose(snippet).take(85)
    val match=if(summary.length>32)text.indexOf(summary,ignoreCase=true) else -1
    if(match>=0)return author+untilSentence(text.substring(match),1250)
    val best=(0 until text.length step 410).maxByOrNull{i->
        val window=text.substring(i,minOf(i+950,text.length))
        val words=wordPattern.findAll(window).map{norm(it.value)}.toSet()
        terms.count{it in words}*5+(if(i<3200)2 else 0)+(if(i==0)1 else 0)
    } ?:0
    val before=(text.lastIndexOf(". ",best).takeIf{it>=0 && best-it<250}?.plus(2)
        ?:if(best==0)0 else (text.indexOf(' ',best).takeIf{it>=0}?.plus(1) ?:best))
    return author+untilSentence(text.substring(before),1250)
}

internal fun List<Y2kSource>.notesFor(question:String):String {
    val words=archiveTerms(question).toSet()
    val ranked=sortedByDescending{s->
        val terms=archiveTerms(s.title+" "+s.passage.take(200))
        terms.count{it in words}+(if(s.opened)2 else 0)
    }
    val lead=ranked.firstOrNull() ?:return ""
    // When there are several publications, keep the best page distinct from
    // corroborating material. One author list at a time for byline questions.
    val single=Regex("""(?i)\b(author|authors|who wrote|who is listed|byline|first listed)\b""").containsMatchIn(question)
    return buildString {
        append(lead.title).append('\n')
        val legacy=if(!lead.passage.startsWith("First listed author:"))firstByline(lead.passage) else null
        if(legacy!=null)append("First listed author: ").append(legacy).append('\n')
        append(lead.passage.take(1550))
        if(!single)for(more in ranked.drop(1).take(1)){
            append("\n\nAnother page: ").append(more.title).append('\n').append(more.passage.take(600))
        }
    }
}
