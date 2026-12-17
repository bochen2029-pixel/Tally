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
    AZURE("Azure OpenAI",Wire.RESPONSES,"",""),
    CUSTOM("Other",Wire.CHAT,"","")
}

// A prefix proposes a route. Never test a pasted secret against several hosts.
fun hintFor(value:String):ModelHost?{
    val key=value.trim()
    if(!validKey(key))return null
    return when{
        key.startsWith("sk-ant-")->ModelHost.CLAUDE
        key.startsWith("sk-proj-") || key.startsWith("sk-svcacct-")->ModelHost.OPENAI
        key.startsWith("xai-")->ModelHost.GROK
        key.startsWith("AIza") || key.startsWith("AQ.")->ModelHost.GEMINI
        key.startsWith("abl_")->ModelHost.REFUSELESS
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
}
class Accounts(val active:ModelHost?=null,val entries:Map<ModelHost,ChatAccount> = emptyMap()){
    val current get()=entries[active]
    fun visible()=RouteList(current?.route,entries.values.map{it.route})
    fun select(route:ModelRoute,key:String?,activate:Boolean=true):Accounts{
        require(route.issue()==null)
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
