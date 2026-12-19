package org.wholemachine.tally

import android.app.Application
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

open class TallyApp : Application(), androidx.work.Configuration.Provider {
    override val workManagerConfiguration get()=androidx.work.Configuration.Builder().build()
    val switches by lazy { Switches(this) }
    fun allows(m:Module)=switches.allows(m)
    open fun microphone(overlap:Boolean=false): Mic = DeviceMic(overlap)
    val revision = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val voice = kotlinx.coroutines.flow.MutableStateFlow(VoiceState())
    val delayedTurn=kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    @Volatile var writingIn:String?=null
    val command = kotlinx.coroutines.flow.MutableStateFlow<Shortcut?>(null)
    @Volatile var visibleChat:String?=null
    @Volatile var visibleMeeting:String?=null
    override fun onCreate() {
        // A restore chosen in the previous run is applied before anything opens the tape.
        runCatching { applyPendingRestore(this) }
        super.onCreate()
    }
    @Synchronized fun changed() {
        revision.value += 1
        runCatching { refreshWidgets(this) }
    }
    val tape by lazy { Tape(this) }
    val records by lazy { RecordCache(tape) }
    val go by lazy { GoStore(this) }
    val browsers by lazy { KernelSessions(this) }
    val historyLane=HistoryLane()
    val reviewer by lazy { ReplyReviewer(this) }
    val meetings by lazy { MeetingVault(this) }
    val recordings by lazy { RecordingIndex(meetings) }
    val meeting = kotlinx.coroutines.flow.MutableStateFlow(MeetingState())
    val meetingChange = kotlinx.coroutines.flow.MutableStateFlow(0L)
    @Synchronized fun meetingChanged() { meetingChange.value += 1 }
    // The usage meter runs first so it also counts calls a test fixture answers.
    val client by lazy { network().newBuilder().apply{ interceptors().add(0,usageMeter(this@TallyApp)) }.build() }
    open fun socket(request:Request,listener:WebSocketListener)=client.newWebSocket(request,listener)

    open fun network() = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.MINUTES)
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
}

// Some services answer with a status that means something else: Gemini and xAI send 400 for a key
// they do not accept, and OpenAI 429 for an account without credit. The short error body tells them
// apart. It is only read here, never shown or kept.
internal fun Response.meaning():Int{
    if(code!=400 && code!=429)return code
    val note=runCatching{peekBody(4096).string()}.getOrDefault("")
    return when{
        code==400 && ("API_KEY_INVALID" in note || "Incorrect API key" in note)->401
        code==429 && "insufficient_quota" in note->402
        else->code
    }
}

class Transport(private val client: OkHttpClient) {
    // One additional thought may join an in-flight letter. Sealing and
    // accepting are mutually exclusive, so a late tap stays a draft.
    var requestArchive=false
    @Volatile var addition:String?=null
        private set
    private var closed=false
    @Synchronized fun addThought(text:String):Boolean {
        if(stopped || closed || addition!=null || text.isBlank())return false
        addition=text
        return true
    }
    @Synchronized fun sealThought():String? { closed=true;return addition }
    @Volatile private var active: Call? = null
    @Volatile private var webJudge:SpeechApi?=null
    @Volatile var progress:((String)->Unit)?=null
    @Volatile var stopped = false
        private set
    fun stop() {
        stopped = true
        active?.cancel()
        webJudge?.cancel()
    }
    fun judgeSearch(app:TallyApp,book:String,text:String,account:ChatAccount):WebIntent?{
        val access=app.webAccess(book)
        if(stopped || !canCheckSearch(text,access))return null
        if(app.tape.currentId()!=book || runCatching{app.tape.accounts().entries[ModelHost.DEEPSEEK]}.getOrNull()==null)return null
        val score=if(!access.jev)null else runCatching {
            val key=app.tape.serviceKey("jev") ?:return@runCatching null
            val judge=SpeechApi(app,1200)
            webJudge=judge
            if(stopped || !app.allows(Module.WEB_CHECK))return@runCatching null
            val start=System.nanoTime()
            val result=judge.judged(key,mapOf("message" to text),mapOf("search" to
                "Would web evidence materially improve this self-contained public question about current events, changing facts, precise historical details or specialist knowledge? "+
                "No for private, personal, conversational, hypothetical, simple or creative requests. No for an unclear subject, opt-out, quotes, or a question about search capability."))
            if(System.nanoTime()-start>1_200_000_000L)return@runCatching null
            result["search"]
        }.getOrNull()
        webJudge=null
        if(stopped || !app.webAccess(book).auto)return null
        if(app.webAccess(book).jev)inferredSearch(text,access,score)?.let{return it}
        // The decision is private. No model tokens are emitted to chat or TTS.
        val ask=runCatching{agreesToSearch(receive(decisionFrame(text),account,{},8000))}.getOrDefault(false)
        if(!ask || stopped || app.tape.currentId()!=book || !app.webAccess(book).auto)return null
        return WebIntent(false,text.trim())
    }
    fun lookup(intent:WebIntent,deep:ChatAccount):List<WebHit>{
        val call=client.newCall(intent.request(deep))
        call.timeout().timeout(25,TimeUnit.SECONDS)
        active=call
        try{
            if(stopped)throw RequestIssue("Web lookup stopped.")
            return call.execute().use{
                if(!it.isSuccessful)throw RequestIssue("DeepSeek web request failed (HTTP "+it.code+"). Check Web access or edit the message.")
                val data=it.peekBody(2_000_001)
                if(data.contentLength()>2_000_000)throw RequestIssue("That page was too large. Try a shorter page.")
                parseWeb(data.string(),intent)
            }
        }finally{active=null}
    }
    // A letter of a profile written from another time goes to that time's writer (Era.kt), whatever account came with it.
    // Everything else, every decision among it, goes to the account.
    fun written(frame:Frame,account:ChatAccount,emit:(String)->Unit):Written=
        frame.era?.takeIf{!frame.jsonOnly}?.write(this,frame,emit) ?:Written(receive(frame,account,emit,0L))
    fun receive(frame:Frame,account:ChatAccount,emit:(String)->Unit):String=written(frame,account,emit).text
    // One call another writer makes for this exchange (an era's letter and its searches): Stop cancels it as it cancels a
    // reply, and limitMs ends it at the latest.
    fun <T> call(request:Request,limitMs:Long,read:(Response)->T):T{
        val call=client.newCall(request)
        call.timeout().timeout(limitMs,TimeUnit.MILLISECONDS)
        active=call
        try{
            if(stopped)throw RequestIssue("Reply stopped.")
            return call.execute().use(read)
        }finally{active=null}
    }
    private fun receive(frame: Frame, account: ChatAccount, emit: (String) -> Unit,limitMs:Long): String {
        val req = account.post(frame)
        val call = client.newCall(req)
        if(limitMs>0)call.timeout().timeout(limitMs,TimeUnit.MILLISECONDS)
        active = call
        try {
            if (stopped) throw RequestIssue("Reply stopped.")
            return call.execute().use { response ->
                if (!response.isSuccessful) throw rejection(response.meaning(),account.route.host.label)
                val stream = ProviderStream(account.route.protocol,frame.jsonOnly)
                val data = response.body
                val source=data.source()
                val json=data.contentType()?.subtype?.endsWith("json")==true
                val streamed=json && source.request(1) && source.buffer[0].toInt().toChar() in "de:"
                if (json && !streamed) {
                    stream.consume(data.string())?.let(emit)
                } else {
                    var updates=0
                    var lastActivity=0L
                    var writing=false
                    while (!stream.done && !stopped) {
                        val s = source.readUtf8Line() ?: break
                        if(!writing && !frame.jsonOnly && s.startsWith("data:") && (s.contains("\"reasoning_content\"") ||
                            s.contains("\"reasoning\"") || s.contains("thinking_delta") ||
                            s.contains("response.reasoning") || s.contains("\"thought\":true"))){
                            updates++
                            val now=System.nanoTime()
                            if(updates==1 || now-lastActivity>=160_000_000L){
                                lastActivity=now
                                progress?.invoke(if(updates==1)"Thinking…" else "Thinking · $updates updates")
                            }
                        }
                        stream.line(s)?.let{part->
                            if(part.isNotEmpty()){writing=true;emit(part)}
                        }
                    }
                }
                if (stopped) throw RequestIssue("Reply stopped.")
                stream.finish()
            }
        } finally { active = null }
    }
}
