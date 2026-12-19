package org.wholemachine.tally

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8
import okio.ForwardingSource
import okio.buffer
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

// Lane: usage on this phone. Placed first in the app's OkHttp chain.
// One row per local day, service and kind. Only counts and byte totals are kept:
// never a body, a URL or a key. The meter never throws and never waits on storage.
fun usageMeter(app:TallyApp):Interceptor=Interceptor{chain->
    val request=chain.request()
    val call=try{UsageMeter.open(request)}catch(_:Throwable){null}
    // A reply that starts writing sends up the lit window's smoke now, not at the next refresh.
    if(call?.kind=="letters")refreshWidgets(app)
    val response=try{chain.proceed(request)}catch(e:Throwable){
        if(call!=null)try{UsageMeter.settle(app,call,!chain.call().isCanceled())}catch(_:Throwable){}
        throw e
    }
    if(call==null)response else try{UsageMeter.watch(app,call,response){chain.call().isCanceled()}}catch(_:Throwable){response}
}

// Service by host and path. The flag marks chat providers, whose calls are letters or decisions.
fun usageService(host:String,path:String):Pair<String,Boolean>{
    val h=host.lowercase(Locale.ROOT)
    fun under(vararg roots:String)=roots.any{h==it || h.endsWith(".$it")}
    return when{
        h=="api.deepseek.com" && (path.endsWith("tools/search") || path.endsWith("tools/fetch"))->"Web search" to false
        h=="api.refuseless.com"->"Refuseless" to true
        h=="api.deepseek.com"->"DeepSeek" to true
        h=="api.openai.com"->"OpenAI" to true
        h=="api.anthropic.com"->"Anthropic" to true
        h=="generativelanguage.googleapis.com"->"Gemini" to true
        h=="api.x.ai"->"Grok" to true
        h=="openrouter.ai"->"OpenRouter" to true
        h=="api.groq.com"->"Groq" to true
        h=="api.mistral.ai"->"Mistral" to true
        h=="api.together.ai"->"Together AI" to true
        h=="api.perplexity.ai"->"Perplexity" to true
        h=="api.fireworks.ai"->"Fireworks AI" to true
        h=="api.cerebras.ai"->"Cerebras" to true
        h=="router.huggingface.co"->"Hugging Face" to true
        // A Y2K correspondence's writer and the web of 1999 it searches (Era.kt).
        h=="api.gr.inc"->"General Reasoning" to true
        h=="search.gr.inc"->"BackSearch" to false
        under("openai.azure.com","services.ai.azure.com","cognitiveservices.azure.com")->"Azure OpenAI" to true
        h=="api.typesafe.ai"->"JEV" to false
        h=="api.deepgram.com" && path.startsWith("/v1/listen")->"Deepgram listen" to false
        h=="api.deepgram.com" && path.startsWith("/v1/speak")->"Deepgram speech" to false
        h=="api.deepgram.com"->"Deepgram" to false
        h=="backend.composio.dev"->"Composio" to false
        h=="api.onkernel.com"->"Kernel" to false
        under("e2b.dev","e2b.app")->"E2B" to false
        else->"Other provider" to true
    }
}

// A structured background call carries one of these markers. Inside a quoted letter the
// same words are escaped, so the quote before the colon or brace never matches there.
// Letters always stream; a decision to one of the hosts in Hosts.kt arrives whole ("stream":false).
private val decisionMarks=listOf("\"response_format\":","\"json_object\"","\"responseMimeType\":","\"text\":{\"format\"","\"stream\":false").map{it.encodeUtf8()}
private const val PEEK_LIMIT=128L*1024L

// Ordinary streamed replies are letters. A body is copied only when it can be written
// twice and is small; a one-shot or large body is never touched.
fun usageKind(request:Request,chat:Boolean):String{
    if(!chat)return "calls"
    if(request.url.host=="api.gr.inc")return "letters"
    val body=request.body ?:return "calls"
    return try{
        val size=body.contentLength()
        if(body.isOneShot() || body.isDuplex() || size<0L || size>PEEK_LIMIT)return "letters"
        val copy=Buffer()
        body.writeTo(copy)
        if(decisionMarks.any{copy.indexOf(it)>=0L})"decisions" else "letters"
    }catch(_:Throwable){"letters"}
}

class MeterCall(val day:String,val service:String,val kind:String,val sent:Long,val upgrade:Boolean)

object UsageMeter {
    private data class Key(val day:String,val service:String,val kind:String)
    private val pending=ConcurrentHashMap<Key,LongArray>()
    private val queued=AtomicBoolean(false)
    private val writing=ConcurrentHashMap<MeterCall,Long>()
    internal val storage:ScheduledExecutorService by lazy{
        Executors.newSingleThreadScheduledExecutor{r->Thread(r,"usage-meter").apply{isDaemon=true}}
    }

    fun open(request:Request):MeterCall{
        val (service,chat)=usageService(request.url.host,request.url.encodedPath)
        val kind=usageKind(request,chat)
        val sent=try{request.body?.contentLength() ?:0L}catch(_:Throwable){0L}
        val call=MeterCall(LocalDate.now().toString(),service,kind,sent.coerceAtLeast(0L),
            request.header("Upgrade").equals("websocket",ignoreCase=true))
        if(kind=="letters")writing[call]=System.currentTimeMillis()
        return call
    }
    // A call that never got a response: count it, and a failure unless the app cancelled it.
    fun settle(app:TallyApp,call:MeterCall,failed:Boolean){
        writing.remove(call)
        add(app,call,1,if(failed)1 else 0,call.sent,0)
    }
    // Count the call now and the bytes received when the body is exhausted or closed.
    // A WebSocket upgrade is one call; its frames are not counted.
    fun watch(app:TallyApp,call:MeterCall,response:Response,cancelled:()->Boolean):Response{
        val ok=response.isSuccessful || (call.upgrade && response.code==101)
        add(app,call,1,if(ok)0 else 1,call.sent,0)
        if(call.upgrade || response.code==101){
            writing.remove(call)
            return response
        }
        val body=response.body
        val reported=AtomicBoolean(false)
        var total=0L
        fun report(broken:Boolean){
            if(!reported.compareAndSet(false,true))return
            writing.remove(call)
            add(app,call,0,if(broken && ok && !cancelled())1 else 0,0,total)
        }
        val counted=object:ForwardingSource(body.source()){
            override fun read(sink:Buffer,byteCount:Long):Long{
                val n=try{super.read(sink,byteCount)}catch(e:IOException){report(true);throw e}
                if(n<0L)report(false) else total+=n
                return n
            }
            override fun close(){
                try{super.close()}finally{report(false)}
            }
        }
        return response.newBuilder().body(counted.buffer().asResponseBody(body.contentType(),body.contentLength())).build()
    }
    fun lettersInFlight(now:Long):Boolean{
        // A body nobody closed must not keep the chimney smoking.
        writing.entries.removeIf{now-it.value>600_000L}
        return writing.isNotEmpty()
    }
    private fun add(app:TallyApp,call:MeterCall,calls:Long,failed:Long,sent:Long,received:Long){
        try{
            pending.compute(Key(call.day,call.service,call.kind)){_,old->
                (old ?:LongArray(4)).also{it[0]+=calls;it[1]+=failed;it[2]+=sent;it[3]+=received}
            }
            if(queued.compareAndSet(false,true))
                storage.schedule(Runnable{queued.set(false);write(app)},700,TimeUnit.MILLISECONDS)
        }catch(_:Throwable){}
    }
    // API 26 ships SQLite 3.18: no upsert clause. Insert the row if missing, then add to it.
    internal fun write(app:TallyApp){
        try{
            val batch=pending.keys.toList().mapNotNull{k->pending.remove(k)?.let{k to it}}
            if(batch.isEmpty())return
            val db=app.tape.writableDatabase
            db.beginTransaction()
            try{
                for((k,v) in batch){
                    db.execSQL("INSERT OR IGNORE INTO usage(day,service,kind) VALUES(?,?,?)",arrayOf(k.day,k.service,k.kind))
                    db.execSQL("UPDATE usage SET calls=calls+?,failed=failed+?,sent=sent+?,received=received+? WHERE day=? AND service=? AND kind=?",
                        arrayOf<Any>(v[0],v[1],v[2],v[3],k.day,k.service,k.kind))
                }
                db.setTransactionSuccessful()
            }finally{db.endTransaction()}
        }catch(_:Throwable){}
    }
    internal fun forget(){ pending.clear() }
}

fun lettersInFlight(now:Long=System.currentTimeMillis())=try{UsageMeter.lettersInFlight(now)}catch(_:Throwable){false}

// Writes counts still held in memory. Blocks briefly; call off the main thread.
fun settleUsage(app:TallyApp){
    try{UsageMeter.storage.submit(Runnable{UsageMeter.write(app)}).get(5,TimeUnit.SECONDS)}catch(_:Throwable){}
}
fun clearUsage(app:TallyApp){
    try{
        UsageMeter.storage.submit(Runnable{
            UsageMeter.forget()
            app.tape.writableDatabase.execSQL("DELETE FROM usage")
        }).get(5,TimeUnit.SECONDS)
    }catch(_:Throwable){}
}

data class UsageLine(val service:String,val calls:Long,val failed:Long,val sent:Long,val received:Long,val kinds:Map<String,Long>)

fun usageBetween(app:TallyApp,from:LocalDate,to:LocalDate):List<UsageLine>{
    settleUsage(app)
    val totals=linkedMapOf<String,LongArray>()
    val kinds=mutableMapOf<String,MutableMap<String,Long>>()
    app.tape.readableDatabase.rawQuery("SELECT service,kind,sum(calls),sum(failed),sum(sent),sum(received) FROM usage WHERE day>=? AND day<=? GROUP BY service,kind",
        arrayOf(from.toString(),to.toString())).use{c->
        while(c.moveToNext()){
            val service=c.getString(0)
            val t=totals.getOrPut(service){LongArray(4)}
            for(i in 0..3)t[i]+=c.getLong(2+i)
            kinds.getOrPut(service){mutableMapOf()}[c.getString(1)]=c.getLong(2)
        }
    }
    return totals.map{(s,t)->UsageLine(s,t[0],t[1],t[2],t[3],kinds[s].orEmpty())}
        .sortedWith(compareByDescending<UsageLine>{it.calls}.thenBy{it.service})
}

private fun counted(n:Long,one:String,many:String)=n.toString()+" "+if(n==1L)one else many
private fun megabytes(bytes:Long):String{
    val mb=bytes/1_000_000.0
    return when{
        bytes<=0L->"0 MB"
        mb<.01->"under 0.01 MB"
        mb<10->String.format(Locale.getDefault(),"%.2f MB",mb)
        else->String.format(Locale.getDefault(),"%.1f MB",mb)
    }
}
private enum class UsageSpan(val title:String){ TODAY("Today"),MONTH("This month"),LAST("Last month") }

@Composable fun UsagePage(vm:HomeModel){
    val app=vm.app
    val scope=rememberCoroutineScope()
    var span by rememberSaveable{mutableStateOf(UsageSpan.TODAY)}
    var version by remember{mutableIntStateOf(0)}
    var confirm by remember{mutableStateOf(false)}
    val today=remember{LocalDate.now()}
    val from=when(span){UsageSpan.TODAY->today;UsageSpan.MONTH->today.withDayOfMonth(1);UsageSpan.LAST->today.minusMonths(1).withDayOfMonth(1)}
    val to=if(span==UsageSpan.LAST)from.withDayOfMonth(from.lengthOfMonth()) else today
    val rows by produceState<List<UsageLine>?>(null,span,version){
        value=withContext(Dispatchers.IO){runCatching{usageBetween(app,from,to)}.getOrDefault(emptyList())}
    }
    val day=DateTimeFormatter.ofPattern("MMMM d")
    Column(Modifier.fillMaxSize()){
        Header("Usage",vm::closePage)
        Column(Modifier.verticalScroll(rememberScrollState()).weight(1f).padding(horizontal=edge,vertical=18.dp)){
            Label("On this phone")
            Spacer(Modifier.height(7.dp))
            Text("Calls and data",fontFamily=Serif,color=Ink,fontSize=26.sp)
            Row(Modifier.fillMaxWidth().padding(vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                UsageSpan.entries.forEach{s->
                    FilterChip(span==s,{span=s},label={Text(s.title,fontSize=13.sp)},
                        colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Leaf,selectedLabelColor=OnLeaf))
                }
            }
            Minor(when{
                span==UsageSpan.TODAY->today.format(DateTimeFormatter.ofPattern("EEEE, MMMM d"))
                from==to->from.format(day)
                else->from.format(day)+" – "+to.dayOfMonth
            })
            Spacer(Modifier.height(16.dp))
            val list=rows
            when{
                list==null->Minor("Counting…")
                list.isEmpty()->Minor("Nothing counted in this period.")
                else->{
                    val sent=list.sumOf{it.sent}
                    val received=list.sumOf{it.received}
                    Column(Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(16.dp)){
                        Text(counted(list.sumOf{it.calls},"call","calls"),color=Ink,fontFamily=Serif,fontSize=22.sp)
                        Minor(list.sumOf{it.failed}.let{if(it==0L)"No failures" else counted(it,"failure","failures")}+" · "+megabytes(sent+received),
                            Modifier.padding(top=3.dp))
                        Minor(megabytes(sent)+" sent · "+megabytes(received)+" received")
                    }
                    Spacer(Modifier.height(6.dp))
                    list.forEach{line->
                        Row(Modifier.fillMaxWidth().padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
                            Column(Modifier.weight(1f).padding(end=12.dp)){
                                Text(line.service,color=Ink,fontSize=16.sp,fontWeight=FontWeight.Medium)
                                Minor((if(line.failed==0L)"No failures" else counted(line.failed,"failure","failures"))+" · "+megabytes(line.sent+line.received))
                                val letters=line.kinds["letters"] ?:0L
                                val decisions=line.kinds["decisions"] ?:0L
                                if(letters+decisions>0L)Minor(listOfNotNull(
                                    if(letters>0L)counted(letters,"letter","letters") else null,
                                    if(decisions>0L)counted(decisions,"decision","decisions") else null,
                                    (line.kinds["calls"] ?:0L).takeIf{it>0L}?.let{counted(it,"other call","other calls")}).joinToString(" · "),color=Leaf)
                            }
                            Text(counted(line.calls,"call","calls"),color=Ink,fontSize=15.sp,fontWeight=FontWeight.SemiBold)
                        }
                        HorizontalDivider(color=Rule)
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Minor("Counted on this phone. Your providers’ bills are the authority.",color=Clay)
            Spacer(Modifier.height(6.dp))
            Minor("Tally counts each request it sends and the data in each direction, by local day. Letters are replies. Decisions are short structured requests such as timing, planning and Go moves. Only these totals are kept, never the words, addresses or keys.")
        }
        HorizontalDivider(color=Rule)
        Box(Modifier.fillMaxWidth().padding(horizontal=edge,vertical=6.dp)){
            TextButton(onClick={confirm=true}){Text("Clear history")}
        }
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},
        title={Text("Clear usage history?",fontFamily=Serif)},
        text={Text("This removes every count kept on this phone. Letters, keys and settings stay.")},
        confirmButton={TextButton(onClick={
            confirm=false
            scope.launch{
                withContext(Dispatchers.IO){clearUsage(app)}
                version++
                vm.info="Usage history cleared."
            }
        }){Text("Clear")}},
        dismissButton={TextButton(onClick={confirm=false}){Text("Cancel")}})
}
