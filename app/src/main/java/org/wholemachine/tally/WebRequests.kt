package org.wholemachine.tally

// Only use a request authored in this turn. A pasted quote, earlier reply,
// retrieved page or previous question cannot silently become a search.
private val greetingWeb=Regex("""(?i)^(?:hey tally|hey, tally|hi tally|tally|actually|okay|ok|well|so|now|instead|then|wait|yes|sure|please|just|go ahead and|i was wondering if you could|would you be able to|could you please|can you please|could we|would you mind|could you|can you|will you|would you|i want you to|i need you to|i'd like you to|let's|do me a favor and)[\s,:;!?.–—]+""")
// "Look up at the sky tonight" is a letter: up at, from, to or into points somewhere.
private val directWeb=Regex("""(?i)^(?:search (?:the )?(?:web|internet|net|online|google)|(?:use |do |run )?(?:the )?(?:a |an )?(?:web|online|internet|google) search|look (?:it up|up(?! (?:at|from|to|into)\b))(?: (?:online|on the web))?|check (?:online|the web|the internet)|find (?:out )?online|browse the (?:web|internet)|google for|search for)(?=$|[ ,:!?])""")
private val queryIntro=Regex("""(?i)^(?:(?:and |to )(?:find(?: out)?|look (?:up|for)|check|see|tell me|give me|get|show me|bring me|report)(?: me)? |for |about |on |please |and )(?:\s*)""")
private val pageRequest=Regex("""(?i)^(?:read|fetch|open|summarize|summarise|review|look at|check out)(?: (?:the|this))?(?: (?:url|link|page|article|website))?[ :]+(https?://[^\s]+)(?:\s+.*)?$""")
private val onlineTail=Regex("""(?i)^(?:find(?: out)?|check|look up|get|search for|research|see|verify|tell me|give me|show me) (.{2,625}?) (?:online|on the (?:web|internet)|on google|up online|up on the web)$""")
private val appendSearch=Regex("""(?i)^(.{2,610}?)[?.!,;:]\s+(?:(?:please|can you|could you|actually|just)[, ]+)*(?:search (?:the web|the internet|online)|check online|look (?:it|this|that) up(?: online)?|use (?:the )?web search)(?: please)?[?.!]*$""")
private val negatedWeb=Regex("""(?i)\b(?:no|don't|do not|never|without|not to|no need to|stop|cancel|don't actually|do not actually)\s+(?:\w+\s+){0,2}(?:search\w*|look\w* up|google|fetch\w*|browse|read\w*|go online|use the web|check\w* online)\b|\b(?:stay offline|keep (?:it|this) offline|never mind|nevermind|cancel that|actually don't|scratch that)\b""")
private val referenceOnly=Regex("""(?i)^(?:(?:it|that|this|that one|this one|the above|that question|this question|this topic|that topic|the last one|your last answer|the previous message)(?: for me)?|for|about|and|please|on|for me|and tell me|for that)$""")
private val capabilityWeb=Regex("""(?i)\b(?:can you|do you|are you able to|why can't you|can tally|have you|is (?:your )?(?:web|internet)|you can|you have)\b.{0,72}\b(?:access the internet|access the web|browse|browser|search online|web search|search the (?:web|internet)|internet access|web access|go online|fetch (?:a )?(?:page|url))\b""")
// "The web search was a help" and "Google search is slower now" talk about searching. They ask for nothing.
private val searchAsTopic=Regex("""(?i)^(?:the (?:web|online|internet|google) search\b|(?:a |an )?(?:web|online|internet|google) search (?:is|isn't|was|wasn't|are|were|does|doesn't|did|didn't|has|had|can|can't|could|would|will|won't|should|seems|seemed|works|worked|helped|results)\b)""")
private val deepSeekName=Regex("""(?i)\bdeep seek\b(?= (?:ai|model|api|flash|v\d|llm)\b|$)""")
private val wideSpace=Regex("""[\t \p{Zs}]+""")

private fun tidySearch(raw:String):String{
    var query=raw.trim(' ',':',',','?','!','.')
    repeat(3){query=queryIntro.replaceFirst(query,"").trimStart()}
    query=query.replace(Regex("""(?i)(?:,? please|,? for me)$"""),"").trim()
    return deepSeekName.replace(query,"DeepSeek")
}

fun requestedWeb(text:String):WebIntent? {
    if(text.isBlank() || text.length>8192 || recordQuestion(text))return null
    val original=text.trim()
    if(original.contains('\n') || original.contains('\r'))return null
    val sentence=wideSpace.replace(original," ").replace('’','\'')
    if(negatedWeb.containsMatchIn(sentence))return null
    var command=sentence
    for(i in 1..10){
        val opener=greetingWeb.find(command) ?:break
        command=command.substring(opener.range.last+1)
    }
    pageRequest.matchEntire(command)?.let{
        return WebIntent(true,it.groupValues[1].trimEnd('.',',','!'))
    }
    val bare=command.trimEnd(' ','.','?','!')
    val appended=appendSearch.matchEntire(command)?.groupValues?.get(1)
    val asked=when{
        appended!=null && publicSearchSubject(appended) && !appended.contains('"') && !appended.contains('“') &&
            !appended.contains(" if ",true) && !appended.contains("said ",true) ->appended
        else->{
            val tail=onlineTail.matchEntire(bare)
            val direct=directWeb.find(bare)
            when{
                tail!=null -> tail.groupValues[1].removeSuffix(" up")
                direct!=null ->bare.substring(direct.range.last+1)
                else->return null
            }
        }
    }
    val term=tidySearch(asked)
    if(term.isBlank() || referenceOnly.matches(term) || term.startsWith("how to search",true) ||
        term.equals("me",true) || searchAsTopic.containsMatchIn(bare))return null
    if(term.startsWith("my ",true) && Regex("""(?i)^my (notes|calendar|email|messages|meetings|recordings|transcripts|tasks|contacts|photos|history|passwords)\b""").containsMatchIn(term))return null
    return WebIntent(false,term)
}

fun webIntent(text:String,access:WebAccess):WebIntent? =
    requestedWeb(text)?.takeIf{if(it.fetch)access.fetch else access.search}

// A web request in a profile's letter. In a profile of another time there is none: "search online for…" is a letter to
// her, and her era's writer searches the web of its time itself (Era.kt).
fun TallyApp.requestedWebIn(book:String,text:String):WebIntent? = if(era(book)!=null)null else requestedWeb(text)

fun WebIntent.blocked(access:WebAccess,hasKey:Boolean):String?=when{
    fetch && !access.fetch->"Page reading is off. Open Web access to enable it."
    !fetch && !access.search->"Web search is off. Open Web access to enable it."
    !hasKey->"Add your direct DeepSeek key in Web access."
    !valid()->"Enter short, public search terms or a public URL without credentials."
    else->null
}

fun Frame.withWebAwareness(request:String,access:WebAccess,hasKey:Boolean):Frame{
    if(jpeg!=null || jsonOnly || request.length>1100 || !capabilityWeb.containsMatchIn(request.replace('’','\'')))return this
    fun status(on:Boolean)=if(!on)"off" else if(!hasKey)"needs a direct DeepSeek key" else "available"
    return copy(webInstruction="Web tools for this profile right now: web search is "+status(access.search)+
        ", public page reading is "+status(access.fetch)+". This phone handles these requests. No results were retrieved for this turn. "+
        "If asked, explain the current setting in your own voice. The writer can use the globe or say “search online for” with a subject, or “read” with a public URL. Settings → Web access controls these tools. Do not claim to have searched.")
}

fun Frame.webSystem():String=if(webInstruction.isEmpty())prompt else prompt+"\n\n"+webInstruction

private val citation=Regex("""[ \t]*\[(?:[1-5](?:\s*,\s*[1-5])*)\]""")
fun spokenWeb(text:String)=citation.replace(text,"").trim()
