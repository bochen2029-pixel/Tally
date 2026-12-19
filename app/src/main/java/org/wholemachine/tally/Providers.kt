package org.wholemachine.tally

import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

enum class Wire(val title:String){ CHAT("Chat Completions"),RESPONSES("Responses"),MESSAGES("Messages"),GEMINI("Gemini") }

enum class ModelHost(val label:String,val wire:Wire,val origin:String,val suggested:String) {
    REFUSELESS("Refuseless",Wire.CHAT,PROVIDER,MODEL),
    DEEPSEEK("DeepSeek",Wire.CHAT,"https://api.deepseek.com/v1","deepseek-flash"),
    OPENAI("OpenAI",Wire.RESPONSES,"https://api.openai.com/v1","gpt-6.3-astra"),
    CLAUDE("Anthropic",Wire.MESSAGES,"https://api.anthropic.com/v1","claude-fable-5-2"),
    GEMINI("Gemini",Wire.GEMINI,"https://generativelanguage.googleapis.com/v1beta","gemini-4-carbon"),
    GROK("Grok",Wire.RESPONSES,"https://api.x.ai/v1","grok-4.7"),
    // Chat Completions hosts checked against their documentation on 2026-12-17. Hosts.kt has the sources.
    OPENROUTER("OpenRouter",Wire.CHAT,"https://openrouter.ai/api/v1","~deepseek/deepseek-flash-latest"),
    GROQ("Groq",Wire.CHAT,"https://api.groq.com/openai/v1","openai/gpt-oss-120b"),
    MISTRAL("Mistral",Wire.CHAT,"https://api.mistral.ai/v1","mistral-large-latest"),
    TOGETHER("Together AI",Wire.CHAT,"https://api.together.ai/v1","moonshotai/Kimi-K3.1-Pro"),
    PERPLEXITY("Perplexity",Wire.CHAT,"https://api.perplexity.ai/orchestrator/v1","perplexity/deepseek-v4.1-flash"),
    FIREWORKS("Fireworks AI",Wire.CHAT,"https://api.fireworks.ai/inference/v1","accounts/fireworks/models/glm-5p3-flash"),
    CEREBRAS("Cerebras",Wire.CHAT,"https://api.cerebras.ai/v1","gpt-oss-120b"),
    HUGGINGFACE("Hugging Face",Wire.CHAT,"https://router.huggingface.co/v1","deepseek-ai/DeepSeek-V4.1-Flash"),
    AZURE("Azure OpenAI",Wire.RESPONSES,"",""),
    CUSTOM("Other",Wire.CHAT,"",""),
    // General Reasoning's Relic writes only the letters of a correspondence from 1999 (Era.kt, Hosts.kt), with its tools.
    RELIC("General Reasoning",Wire.CHAT,"https://api.gr.inc/v1","relic-y2k-20b-chat");
    // A key pasted for a fixed host is checked once against its model list. Refuseless keeps its own default.
    val picksModel get()=origin.isNotEmpty() && this!=REFUSELESS
    // A host the owner can choose as the connection. General Reasoning never is, and never gets a request but an era's.
    val offered get()=this!=RELIC
}

// A prefix proposes a route. Never test a pasted secret against several hosts.
fun hintFor(value:String):ModelHost?{
    val key=value.trim()
    if(!validKey(key) || notAnApiKey(key,ModelHost.REFUSELESS)!=null)return null
    return when{
        key.startsWith("sk-ant-")->ModelHost.CLAUDE
        key.startsWith("sk-or-")->ModelHost.OPENROUTER
        key.startsWith("sk-proj-") || key.startsWith("sk-svcacct-")->ModelHost.OPENAI
        // OpenAI's older user keys carry this marker (base64 of "OpenAI"). DeepSeek keys are hex and cannot.
        key.startsWith("sk-") && "T3BlbkFJ" in key->ModelHost.OPENAI
        key.startsWith("xai-")->ModelHost.GROK
        key.startsWith("AIza") || key.startsWith("AQ.")->ModelHost.GEMINI
        key.startsWith("abl_")->ModelHost.REFUSELESS
        key.startsWith("gsk_")->ModelHost.GROQ
        key.startsWith("tgp_v1_")->ModelHost.TOGETHER
        key.startsWith("pplx-")->ModelHost.PERPLEXITY
        key.startsWith("fw_")->ModelHost.FIREWORKS
        key.startsWith("csk-")->ModelHost.CEREBRAS
        key.startsWith("hf_")->ModelHost.HUGGINGFACE
        // General Reasoning (a Y2K correspondence's key). OpenRouter's keys begin sk-or- instead.
        key.startsWith("or_")->ModelHost.RELIC
        else->null
    }
}

// Formats several services share. Tally offers this short list and the owner picks; it never guesses.
fun candidatesFor(value:String):List<ModelHost>{
    val key=value.trim()
    if(!validKey(key) || notAnApiKey(key,ModelHost.REFUSELESS)!=null)return emptyList()
    hintFor(key)?.let{return listOf(it)}
    return if(key.startsWith("sk-"))listOf(ModelHost.DEEPSEEK,ModelHost.OPENAI,ModelHost.CUSTOM)
        else listOf(ModelHost.MISTRAL,ModelHost.TOGETHER,ModelHost.AZURE,ModelHost.CUSTOM)
}

// Credentials that are not API keys get a plain answer now instead of a failure later. Tally has no way
// to use them. A JSON Web Token can be a real key at an Other host, so only Other accepts one.
fun notAnApiKey(value:String,host:ModelHost):String?{
    val key=value.trim()
    fun signIn(where:String)="This is a sign-in token, not an API key. Tally needs an API key from $where."
    return when{
        listOf("sk-ant-oat","sk-ant-ort","sk-ant-sid","sk-ant-usr").any{key.startsWith(it)}->signIn("platform.claude.com/keys/api-keys")
        key.startsWith("sk-ant-admin")->"This is an Anthropic admin key, which can’t write replies. Tally needs an API key from platform.claude.com/keys/api-keys."
        key.startsWith("sk-admin-")->"This is an OpenAI admin key, which can’t write replies. Tally needs an API key from platform.openai.com/api-keys."
        key.startsWith("sess-")->signIn("platform.openai.com/api-keys")
        key.startsWith("ya29.") || key.startsWith("1//")->signIn("aistudio.google.com/apikey")
        key.startsWith("hf_oauth_")->signIn("huggingface.co/settings/tokens")
        key.startsWith("tgo_v1_")->"This is a Together AI organization key, which can’t write replies. Tally needs a project API key from api.together.ai/settings/api-keys."
        listOf("ghp_","gho_","ghu_","ghs_","ghr_","github_pat_").any{key.startsWith(it)}->
            "This is a GitHub token, not an API key. Tally needs an API key from your AI provider."
        host!=ModelHost.CUSTOM && key.startsWith("eyJ") && key.count{it=='.'} in setOf(2,4)->
            "This looks like a sign-in token, not an API key. Tally needs an API key from your AI provider. Choose Other only if your own service issues keys like this."
        else->null
    }
}

fun modelNameOk(id:String)=id.length in 1..190 && id.none{it.isWhitespace() || it.isISOControl() || it in "?#\\\"<>"}
    && id.split('/').none{it in listOf("",".","..")}
private val singleId=Regex("[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,159}")

data class ModelRoute(val host:ModelHost=ModelHost.REFUSELESS,val model:String=host.suggested,
    val endpoint:String=host.origin,val protocol:Wire=host.wire,val effort:String="auto"){
    fun base():HttpUrl{
        val raw=endpoint.trim().trimEnd('/')
        require(host.origin.isEmpty() || raw==host.origin)
        require(raw.startsWith("https://") && '\\' !in raw && '@' !in raw && raw.none{it.isWhitespace()||it.isISOControl()})
        val u=raw.toHttpUrlOrNull() ?:error("Invalid endpoint")
        require(u.isHttps && u.username.isEmpty() && u.password.isEmpty() && u.query==null && u.fragment==null)
        require(u.host!="localhost" && !u.host.endsWith(".localhost") && !u.host.endsWith(".local") &&
            ':' !in u.host && u.host.contains('.') && !u.host.all{it.isDigit() || it=='.'})
        if(host==ModelHost.AZURE){
            require(listOf(".openai.azure.com",".services.ai.azure.com",".cognitiveservices.azure.com").any{
                u.host.endsWith(it) && u.host.removeSuffix(it).matches(Regex("[a-z0-9-]+"))
            } && u.port==443 && u.encodedPath.trimEnd('/') in setOf("","/openai","/openai/v1"))
            return u.newBuilder().encodedPath("/openai/v1").build()
        }
        if(host==ModelHost.CUSTOM)require(protocol!=Wire.GEMINI)
        else require(protocol==host.wire)
        return u
    }
    fun modes():List<String> = when(host){
        ModelHost.REFUSELESS -> listOf("auto","off","low","medium","high","xhigh","max")
        ModelHost.OPENAI -> if(model.startsWith("gpt-6."))listOf("auto","low","medium","high","max") else listOf("auto")
        ModelHost.GROK -> if(model.startsWith("grok-4.7"))listOf("auto","low","medium","high","xhigh") else listOf("auto")
        ModelHost.CLAUDE -> if(model.startsWith("claude-fable-5") || model.startsWith("claude-opus-5"))listOf("auto","low","medium","high","max") else listOf("auto")
        ModelHost.DEEPSEEK -> listOf("auto","none","low","high","max")
        // OpenRouter normalizes reasoning.effort across its models and ignores it where a model has none.
        ModelHost.OPENROUTER -> listOf("auto","low","medium","high")
        else->listOf("auto")
    }
    // Only offer levels actually advertised by the selected Refuseless model.
    // A saved override can always be changed back to Auto, even offline.
    fun offeredModes(listed:Map<String,Set<String>>):List<String> =
        if(host!=ModelHost.REFUSELESS)modes() else modes().filter{
            it=="auto" || it==effort || it in listed[model].orEmpty()
        }
    fun issue(needsModel:Boolean=true):String?{
        if(runCatching{base()}.isFailure)return if(host==ModelHost.AZURE)
            "Enter your Azure resource URL, such as https://my-resource.openai.azure.com."
            else "Use an HTTPS API base without passwords, query parameters or fragments."
        if(host==ModelHost.AZURE && protocol!=Wire.RESPONSES)return "Azure uses the Responses endpoint."
        if(needsModel && (!modelNameOk(model) || (host in setOf(ModelHost.AZURE,ModelHost.GEMINI) && !singleId.matches(model))))
            return if(host==ModelHost.AZURE)"Enter the deployment name from Azure." else "Choose a model or enter its ID."
        if(effort !in modes())return "Choose an available effort for this model."
        return null
    }
    fun address()=base().toString().trimEnd('/')
    fun sameDestination(other:ModelRoute)=host==other.host && protocol==other.protocol &&
        runCatching{address()==other.address()}.getOrDefault(false)
    fun url(path:String)=base().newBuilder().addPathSegments(path).build()
    // The model list. Fireworks documents its serverless catalog on the same host, outside /inference.
    fun catalog():HttpUrl=if(host==ModelHost.FIREWORKS)base().newBuilder().encodedPath("/v1/accounts/fireworks/models").build()
        else url("models")
    fun request(path:String,key:String):Request.Builder{
        require(validKey(key) && issue(false)==null)
        val r=Request.Builder().url(url(path))
        when{
            host==ModelHost.AZURE->r.header("api-key",key)
            protocol==Wire.MESSAGES->r.header("x-api-key",key).header("anthropic-version","2023-06-01")
            protocol==Wire.GEMINI->r.header("x-goog-api-key",key)
            else->r.header("Authorization","Bearer "+key)
        }
        return r
    }
}

// Never expose a credential via generated toString, Compose saved state or the tape.
class ChatAccount(val route:ModelRoute,val key:String){
    init {require(validKey(key))}
    override fun toString()="ChatAccount(redacted)"
}
data class RouteList(val active:ModelRoute?=null,val saved:List<ModelRoute> = emptyList()){
    fun route(host:ModelHost)=saved.firstOrNull{it.host==host} ?:ModelRoute(host)
    // With no active connection (its key was removed), Settings starts from the Refuseless
    // connection as it was saved, so saving again keeps its model and effort.
    fun offered()=active ?:route(ModelHost.REFUSELESS)
}
class Accounts(val active:ModelHost?=null,val entries:Map<ModelHost,ChatAccount> = emptyMap()){
    val current get()=entries[active]
    fun visible()=RouteList(current?.route,entries.values.map{it.route})
    fun select(route:ModelRoute,key:String?,activate:Boolean=true):Accounts{
        require(route.issue()==null && route.host.offered)
        val old=entries[route.host]
        val secret=key ?: old?.takeIf{it.route.sameDestination(route)}?.key ?:error("A key is required at this destination.")
        val updated=ChatAccount(route,secret)
        return Accounts(if(activate)route.host else active,entries+(route.host to updated))
    }
    fun without(host:ModelHost)=Accounts(active?.takeUnless{it==host},entries-host)
    fun encode():String=PREFIX+buildJsonObject{
        put("active",active?.name.orEmpty())
        putJsonArray("accounts"){for((host,account) in entries) addJsonObject{
            val r=account.route
            put("host",host.name);put("model",r.model);put("endpoint",r.endpoint)
            put("protocol",r.protocol.name);put("effort",r.effort);put("key",account.key)
        }}
    }
    companion object {
        private const val PREFIX="Tally connections 1\n"
        fun decode(raw:String?):Accounts{
            if(raw==null)return Accounts()
            // 0.7 and older store only a sealed Refuseless key.
            if(!raw.startsWith(PREFIX))return Accounts().select(ModelRoute(),raw)
            val root=Json.parseToJsonElement(raw.substring(PREFIX.length)).jsonObject
            val active=root.getValue("active").jsonPrimitive.content.takeIf{it.isNotEmpty()}?.let(ModelHost::valueOf)
            val entries=root.getValue("accounts").jsonArray.associate { item->
                fun field(s:String)=item.jsonObject.getValue(s).jsonPrimitive.content
                val host=ModelHost.valueOf(field("host"))
                val r=ModelRoute(host,field("model"),field("endpoint"),Wire.valueOf(field("protocol")),field("effort"))
                require(r.issue()==null)
                host to ChatAccount(r,field("key"))
            }
            require(active==null || active in entries)
            return Accounts(active,entries)
        }
    }
}
