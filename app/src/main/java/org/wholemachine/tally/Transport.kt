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
    @Synchronized fun changed() { revision.value += 1 }
    val tape by lazy { Tape(this) }
    val historyLane=HistoryLane()
    val reviewer by lazy { ReplyReviewer(this) }
    val meetings by lazy { MeetingVault(this) }
    val recordings by lazy { RecordingIndex(meetings) }
    val meeting = kotlinx.coroutines.flow.MutableStateFlow(MeetingState())
    val meetingChange = kotlinx.coroutines.flow.MutableStateFlow(0L)
    @Synchronized fun meetingChanged() { meetingChange.value += 1 }
    val client by lazy { network() }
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

class Transport(private val client: OkHttpClient) {
    @Volatile private var active: Call? = null
    @Volatile var stopped = false
        private set
    fun stop() {
        stopped = true
        active?.cancel()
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
    fun receive(frame: Frame, account: ChatAccount, emit: (String) -> Unit): String {
        val req = account.post(frame)
        val call = client.newCall(req)
        active = call
        try {
            if (stopped) throw RequestIssue("Reply stopped.")
            return call.execute().use { response ->
                if (!response.isSuccessful) throw rejection(response.code,account.route.host.label)
                val stream = ProviderStream(account.route.protocol)
                val data = response.body
                if (data.contentType()?.subtype?.endsWith("json") == true) {
                    stream.consume(data.string())?.let(emit)
                } else {
                    val source = data.source()
                    while (!stream.done && !stopped) {
                        val s = source.readUtf8Line() ?: break
                        stream.line(s)?.let(emit)
                    }
                }
                if (stopped) throw RequestIssue("Reply stopped.")
                stream.finish()
            }
        } finally { active = null }
    }
}
