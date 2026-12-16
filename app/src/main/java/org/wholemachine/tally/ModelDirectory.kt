package org.wholemachine.tally

import kotlinx.serialization.json.*
import okhttp3.*
import java.util.concurrent.TimeUnit

private val nonChat=Regex("""(?i)(embed|rerank|moderation|tts|transcribe|whisper|realtime|dall-e|image-gen|gpt-image|video|imagen|music|^veo|^sora|^chatgpt-image|audio|speech|native-audio|live-|imagine)""")

data class ModelPage(val models:List<String>,val next:String?=null,val efforts:Map<String,Set<String>> = emptyMap())
fun modelPage(raw:String,wire:Wire):ModelPage{
    val o=Json.parseToJsonElement(raw).jsonObject
    val rows=(o["data"] ?:o["models"]) as? JsonArray ?:throw RequestIssue("This provider didn’t return a model list. Enter the ID manually.")
    val levels=mutableMapOf<String,Set<String>>()
    val ids=rows.mapNotNull{v->
        val m=v as? JsonObject
        if(m==null)return@mapNotNull (v as? JsonPrimitive)?.takeIf{it.isString}?.content
            ?.takeIf{modelNameOk(it) && !nonChat.containsMatchIn(it)}
        val options=m["supportedGenerationMethods"] as? JsonArray
        if(options!=null && options.none{it.jsonPrimitive.content in listOf("generateContent","streamGenerateContent")})return@mapNotNull null
        val id=(m.stringAt("id") ?:m.stringAt("name"))?.removePrefix("models/") ?:return@mapNotNull null
        if(!modelNameOk(id) || nonChat.containsMatchIn(id))return@mapNotNull null
        (m["reasoning_efforts"] as? JsonArray)?.let{a->
            levels[id]=a.mapNotNull{(it as? JsonPrimitive)?.contentOrNull}.toSet()
        }
        id
    }.distinct()
    val token=when(wire){
        Wire.GEMINI->o.stringAt("nextPageToken")
        Wire.MESSAGES->o.stringAt("last_id")?.takeIf{o.stringAt("has_more")=="true"}
        else->null
    }
    return ModelPage(ids,token?.takeIf{it.length in 1..2048},levels)
}

fun recommended(host:ModelHost,options:List<String>):String?{
    val order=listOf(host.suggested)+when(host){
        ModelHost.REFUSELESS->listOf("deepseek-v4.1-flash-abliterated","deepseek-v4.1-flash-1214")
        ModelHost.DEEPSEEK->listOf("deepseek-v4-pro")
        ModelHost.OPENAI->listOf("gpt-6.2-sol","gpt-6-luna")
        ModelHost.CLAUDE->listOf("claude-opus-5-5","claude-sonnet-5-5")
        ModelHost.GEMINI->listOf("gemini-4-neon","gemini-4-hydrogen")
        ModelHost.GROK->listOf("grok-4.7-latest","grok-4.6")
        else->emptyList()
    }
    return order.firstOrNull{it.isNotBlank() && it in options}
}

// Listing uses the same fixed credential destination as inference. Pagination
// tokens are query values only. No redirect, remote URL or provider probing.
class ModelDirectory(client:OkHttpClient){
    private val http=client.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(15,TimeUnit.SECONDS).build()
    @Volatile private var current:Call?=null
    @Volatile private var cancelled=false
    var effortOptions:Map<String,Set<String>> = emptyMap()
        private set
    fun stop(){cancelled=true;current?.cancel()}
    fun list(account:ChatAccount):List<String>{
        val route=account.route
        if(route.host==ModelHost.AZURE)throw RequestIssue("Use your Azure deployment name.")
        val ids=linkedSetOf<String>()
        val levels=mutableMapOf<String,Set<String>>()
        var token:String?=null
        for(page in 1..5){
            val address=route.url("models").newBuilder()
            if(route.protocol==Wire.GEMINI)address.addQueryParameter("pageSize","100")
            if(route.protocol==Wire.MESSAGES)address.addQueryParameter("limit","100")
            if(token!=null)address.addQueryParameter(if(route.protocol==Wire.GEMINI)"pageToken" else "after_id",token)
            val call=http.newCall(route.request("models",account.key).url(address.build()).get().build())
            current=call
            if(cancelled)throw RequestIssue("Listing cancelled.")
            val chunk=call.execute().use{response->
                if(!response.isSuccessful)throw when(response.code){
                    401,403->RequestIssue("The selected provider declined model listing. Check the key and its permissions.")
                    429->RequestIssue("The provider is busy. Try again later.")
                    else->RequestIssue("Model listing unavailable. Enter the model ID manually.")
                }
                val body=response.peekBody(2_000_001)
                if(body.contentLength()>2_000_000)throw RequestIssue("The list was too long. Enter the ID directly.")
                modelPage(body.string(),route.protocol)
            }
            ids+=chunk.models
            if(route.host==ModelHost.REFUSELESS)levels+=chunk.efforts
            if(chunk.next==null || chunk.next==token)break
            token=chunk.next
        }
        if(ids.isEmpty())throw RequestIssue("No chat models found. Enter the ID directly.")
        val preferred=recommended(route.host,ids.toList())
        effortOptions=levels
        return ids.sortedWith(compareBy<String>{it!=preferred}.thenBy{it})
    }
}
