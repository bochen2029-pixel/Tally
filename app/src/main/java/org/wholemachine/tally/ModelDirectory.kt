package org.wholemachine.tally

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.*
import java.util.concurrent.TimeUnit

private val nonChat=Regex("""(?i)(embed|rerank|moderation|tts|transcribe|whisper|realtime|dall-e|image-gen|gpt-image|video|imagen|music|^veo|^sora|^chatgpt-image|audio|speech|native-audio|live-|imagine|guard|\bocr\b|flux|orpheus|lyria)""")

data class ModelPage(val models:List<String>,val next:String?=null,val efforts:Map<String,Set<String>> = emptyMap())
// Lists come as {"data":[…]}, {"models":[…]} or a bare array (Together AI; Mistral's example).
fun modelPage(raw:String,wire:Wire,host:ModelHost?=null):ModelPage{
    val root=Json.parseToJsonElement(raw)
    val o=root as? JsonObject
    val rows=root as? JsonArray ?:(o?.let{it["data"] ?:it["models"]} as? JsonArray)
        ?:throw RequestIssue("This provider didn’t return a model list. Enter the ID manually.")
    val levels=mutableMapOf<String,Set<String>>()
    fun usable(id:String)=modelNameOk(id) && !nonChat.containsMatchIn(id)
    val ids=rows.flatMap{v->
        val m=v as? JsonObject
        if(m==null)return@flatMap listOfNotNull((v as? JsonPrimitive)?.takeIf{it.isString}?.content?.takeIf(::usable))
        if(!chatModel(m,host))return@flatMap emptyList()
        val id=(m.stringAt("id") ?:m.stringAt("name"))?.removePrefix("models/") ?:return@flatMap emptyList()
        if(!usable(id))return@flatMap emptyList()
        (m["reasoning_efforts"] as? JsonArray)?.let{a->
            levels[id]=a.mapNotNull{(it as? JsonPrimitive)?.contentOrNull}.toSet()
        }
        // Mistral names a model's other IDs, such as its -latest alias.
        listOf(id)+((m["aliases"] as? JsonArray).orEmpty()).mapNotNull{(it as? JsonPrimitive)?.contentOrNull?.takeIf(::usable)}
    }.distinct()
    val token=when(wire){
        Wire.MESSAGES->o?.stringAt("last_id")?.takeIf{o.stringAt("has_more")=="true"}
        else->o?.stringAt("nextPageToken")   // Gemini and Fireworks
    }
    return ModelPage(ids,token?.takeIf{it.length in 1..2048},levels)
}

// What a list says about a model that is not for chat: Gemini's methods, Mistral's capabilities, Groq's active
// flag, Together's type, OpenRouter's and Hugging Face's output and live providers, and Fireworks's kind. Fireworks
// omits a false flag, so only models it marks serverless are offered there.
private val notChat=setOf("embedding","image","moderation","rerank","audio","transcribe","video","language","code","tts","stt")
private fun chatModel(m:JsonObject,host:ModelHost?):Boolean{
    val methods=m["supportedGenerationMethods"] as? JsonArray
    if(methods!=null && methods.none{(it as? JsonPrimitive)?.contentOrNull in listOf("generateContent","streamGenerateContent")})return false
    if((m["capabilities"] as? JsonObject)?.stringAt("completion_chat")=="false")return false
    if(m.stringAt("active")=="false" || m.stringAt("type")?.lowercase() in notChat)return false
    val output=((m["architecture"] as? JsonObject)?.get("output_modalities") as? JsonArray)?.map{(it as? JsonPrimitive)?.contentOrNull}
    if(output!=null && output!=listOf("text"))return false
    val providers=m["providers"] as? JsonArray
    if(!providers.isNullOrEmpty() && providers.none{(it as? JsonObject)?.stringAt("status")=="live"})return false
    if(host==ModelHost.FIREWORKS && m.stringAt("supportsServerless")!="true")return false
    return m.stringAt("kind")?.let{k->listOf("EMBEDDING","FLUMINA","ADDON","DRAFT").none{it in k}}!=false
}

fun recommended(host:ModelHost,options:List<String>):String?{
    val order=listOf(host.suggested)+when(host){
        ModelHost.REFUSELESS->listOf("deepseek-v4.1-flash-abliterated","deepseek-v4.1-flash-1214")
        ModelHost.DEEPSEEK->listOf("deepseek-v4-pro")
        ModelHost.OPENAI->listOf("gpt-6.2-sol","gpt-6-luna")
        ModelHost.CLAUDE->listOf("claude-opus-5-5","claude-sonnet-5-5")
        ModelHost.GEMINI->listOf("gemini-4-neon","gemini-4-hydrogen")
        ModelHost.GROK->listOf("grok-4.7-latest","grok-4.6")
        // The hosts' own quickstart and recommendation pages, then their other documented general models.
        ModelHost.OPENROUTER->listOf("~anthropic/claude-sonnet-latest","~google/gemini-flash-latest","~openai/gpt-mini-latest")
        ModelHost.GROQ->listOf("llama-3.3-70b-versatile","openai/gpt-oss-20b","llama-3.1-8b-instant")
        ModelHost.MISTRAL->listOf("mistral-large-4-0","mistral-medium-latest","mistral-small-latest")
        ModelHost.TOGETHER->listOf("zai-org/GLM-5.3","deepseek-ai/DeepSeek-V4.1-Flash-1017","moonshotai/Kimi-K3")
        ModelHost.PERPLEXITY->listOf("perplexity/glm-5.3","perplexity/kimi-k3","perplexity/deepseek-v4.1-flash-1214")
        ModelHost.FIREWORKS->listOf("accounts/fireworks/models/deepseek-v4p1-flash-1017","accounts/fireworks/models/glm-5p3",
            "accounts/fireworks/models/kimi-k3p1-pro","accounts/fireworks/models/gpt-oss-120b")
        ModelHost.CEREBRAS->listOf("qwen-3.8-27b","zai-glm-5.3-flash","kimi-k3")
        ModelHost.HUGGINGFACE->listOf("deepseek-ai/DeepSeek-V4.1-Flash-1214","zai-org/GLM-5.3","moonshotai/Kimi-K3")
        else->emptyList()
    }
    return order.firstOrNull{it.isNotBlank() && it in options}
}

// Without a known name in the list, a general model of a well-known family; never a coding, math or safety one.
private val narrow=Regex("(?i)(code|coder|math|guard|preview|-base\\b|nano|tiny)")
private val families=listOf("deepseek","glm","kimi","qwen","gpt-oss","llama","mistral","gemma")
fun sensibleModel(options:List<String>):String?{
    val general=options.filterNot{narrow.containsMatchIn(it)}.ifEmpty{options}
    for(f in families)general.firstOrNull{it.contains(f,true)}?.let{return it}
    return general.firstOrNull()
}
// The saved model if this key can use it, then the suggestion, then a sensible chat model.
fun chooseModel(host:ModelHost,options:List<String>,current:String):String? =
    current.takeIf{it.isNotBlank() && it in options} ?:recommended(host,options) ?:sensibleModel(options)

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
            val address=route.catalog().newBuilder()
            if(route.protocol==Wire.GEMINI)address.addQueryParameter("pageSize","100")
            if(route.host==ModelHost.FIREWORKS)address.addQueryParameter("pageSize","200")
            if(route.protocol==Wire.MESSAGES)address.addQueryParameter("limit","100")
            if(token!=null)address.addQueryParameter(if(route.protocol==Wire.MESSAGES)"after_id" else "pageToken",token)
            val call=http.newCall(route.request("models",account.key).url(address.build()).get().build())
            current=call
            if(cancelled)throw RequestIssue("Listing cancelled.")
            val chunk=call.execute().use{response->
                if(!response.isSuccessful)throw when(response.meaning()){
                    401,403->RequestIssue("The selected provider declined model listing. Check the key and its permissions.")
                    429->RequestIssue("The provider is busy. Try again later.")
                    else->RequestIssue("Model listing unavailable. Enter the model ID manually.")
                }
                val body=response.peekBody(2_000_001)
                if(body.contentLength()>2_000_000)throw RequestIssue("The list was too long. Enter the ID directly.")
                modelPage(body.string(),route.protocol,route.host)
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

// One confirmation, one listing. The key alone asks for the model list. A model this key can use is kept and
// effort goes back to Auto. Without a list the suggestion stays, and the note says it couldn't be confirmed.
class ModelCheck(val route:ModelRoute,val confirmed:Boolean,val note:String)
fun ModelDirectory.settle(account:ChatAccount):ModelCheck{
    val r=account.route
    val ids=try{list(account)}catch(e:Exception){
        val why=(e as? RequestIssue)?.human ?:"The model list didn’t arrive."
        return ModelCheck(r.copy(effort="auto"),false,"Tally saved "+r.host.label+" with "+r.model+
            " but couldn’t confirm that this key can use it. "+why+" If a letter fails, choose another model under Provider and model.")
    }
    val pick=chooseModel(r.host,ids,r.model)?.takeIf{r.copy(model=it,effort="auto").issue()==null} ?:r.model
    return ModelCheck(r.copy(model=pick,effort="auto"),true,
        r.host.label+" is connected with "+pick+". You can change the model under Provider and model.")
}

// A key Tally recognized, or one the owner matched to a provider from the short list, is checked at the one
// confirmation. A model chosen under Provider and model is kept as it is.
fun HomeModel.checksModel()=key.isNotBlank() && !modelChosen && route.host.picksModel
suspend fun HomeModel.settleModel(r:ModelRoute,key:String):ModelCheck{
    listingFor=r.host.label
    try{return withContext(Dispatchers.IO){ModelDirectory(app.client).settle(ChatAccount(r,key))}}
    finally{listingFor=null}
}
