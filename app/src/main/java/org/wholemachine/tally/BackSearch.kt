package org.wholemachine.tally

import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.LocalDate

const val BACKSEARCH_CUTOFF="1999-12-31"
const val BACKSEARCH_HITS=10
private const val BACKSEARCH_ORIGIN="https://search.gr.inc"
private val backSearchCutoff:LocalDate=LocalDate.parse(BACKSEARCH_CUTOFF)

// The day a crawl_date names: ISO from /search (1998-12-15T22:57:08Z) or MM/dd/yyyy HH:mm:ss from /fetch. Null: unreadable.
fun backSearchDay(raw:String?):LocalDate?{
    val s=raw?.trim().orEmpty()
    if(s.length<8)return null
    runCatching{return LocalDate.parse(s.take(10))}
    val m=Regex("""^(\d{1,2})/(\d{1,2})/(\d{4})""").find(s) ?:return null
    return runCatching{LocalDate.of(m.groupValues[3].toInt(),m.groupValues[1].toInt(),m.groupValues[2].toInt())}.getOrNull()
}
// Crawled after the cutoff: she never reads it. Reject a capture with no reliable date.
fun backSearchLate(raw:String?)=backSearchDay(raw)?.isAfter(backSearchCutoff)!=false

// Only this letter has access to these pages. All URLs go as data to the
// dated archive. No direct call is ever made to the page's origin.
internal class BackSearch(private val api:Transport, private val keys:RelicKeys) {
    private val found=linkedMapOf<String,Y2kSource>()
    private val seen=mutableSetOf<String>()
    var unavailable=false
        private set
    val sources get()=found.values.take(3)

    private fun post(path:String,body:JsonObject):JsonObject? {
        if(api.stopped)throw RequestIssue("Reply stopped.")
        if(seen.size>=5 || !seen.add(path+body.toString()))return null
        val request=Request.Builder().url(BACKSEARCH_ORIGIN+path)
            .header("x-api-key",keys.key).header("Accept","application/json")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        try {
            val (code,text)=api.call(request,18_000L){res->
                res.code to if(res.isSuccessful)relicDecoded(res.body.bytes()) else ""
            }
            if(code==404)return null
            if(code !in 200..299){unavailable=true;return null}
            return Json.parseToJsonElement(text).jsonObject
        }catch(e:Exception) {
            if(api.stopped)throw RequestIssue("Reply stopped.")
            unavailable=true
            return null
        }
    }

    fun search(query:String,allowed:List<String> = emptyList(),blocked:List<String> = emptyList(),subject:String=query) {
        val term=query.trim().take(420)
        if(!WebIntent(false,term).valid())return
        val topic=Y2kTopic(subject)
        if(topic.terms.isEmpty())return
        val search=post("/search",buildJsonObject{
            put("query",term);put("as_of",BACKSEARCH_CUTOFF);put("k",BACKSEARCH_HITS)
            if(allowed.isNotEmpty())putJsonArray("allowed_domains"){allowed.forEach{add(it)}}
            else if(blocked.isNotEmpty())putJsonArray("blocked_domains"){blocked.forEach{add(it)}}
        }) ?:return
        val hits=(search["hits"] as? JsonArray).orEmpty().mapNotNull{raw->
            val h=raw as? JsonObject ?:return@mapNotNull null
            val url=h.stringAt("url")?.takeIf(::periodUrl) ?:return@mapNotNull null
            val day=h.stringAt("crawl_date")
            if(backSearchLate(day))return@mapNotNull null
            val title=h.stringAt("title").orEmpty().trim().take(150)
            val snippet=h.stringAt("snippet").orEmpty().replace(Regex("""\s+""")," ").trim().take(620)
            val score=topic.score(title,snippet,url)
            if(score==0)return@mapNotNull null
            score to Y2kSource(title.ifBlank{url.take(130)},url,backSearchDay(day).toString(),snippet,false)
        }.sortedByDescending{it.first}.distinctBy{it.second.url}
        val best=hits.firstOrNull()?.first ?:return
        // Read before answering. Excerpts remain useful when a full page is missing.
        for((i,row) in hits.take(3).withIndex()){
            if(row.first*10<best*8)break
            val hit=row.second
            if(i<2 && found[hit.url]?.opened!=true)fetch(hit.url,topic.terms,requested=hit)
            if(hit.passage.isNotBlank() && hit.url !in found)found[hit.url]=hit
        }
    }

    fun fetch(url:String,terms:List<String>,start:Int=0,requested:Y2kSource?=null) {
        if(!periodUrl(url))return
        val page=post("/fetch",buildJsonObject{
            put("url",url);put("as_of",BACKSEARCH_CUTOFF);put("summarize",false)
        }) ?:return
        val day=page.stringAt("crawl_date")
        if(backSearchLate(day) || page["redirect"] is JsonObject)return
        val canonical=page.stringAt("url") ?:url
        if(!periodUrl(canonical))return
        val text=page.stringAt("text") ?:return
        val passage=excerptFor(text,terms,start,requested?.passage.orEmpty())
        if(passage.isBlank())return
        val title=page.stringAt("title").orEmpty().trim().ifBlank{requested?.title ?:url}.take(150)
        found[url]=Y2kSource(title,url,backSearchDay(day).toString(),passage,true)
    }
}
