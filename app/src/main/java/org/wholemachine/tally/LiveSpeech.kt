package org.wholemachine.tally

import kotlinx.serialization.json.*
import okhttp3.*
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.*
import android.media.*
import android.os.SystemClock

// Nova finals tile the utterance. Interim hypotheses replace each other.
// speech_final is an endpoint hint, distinct from an is_final text segment.
class Transcript(private val finalized:((String,Long)->Unit)?=null) {
    private var committed=""
    private var draft=""
    private val seen=mutableSetOf<String>()
    var boundary=false
        private set
    val text get()=listOf(committed,draft).filter{it.isNotBlank()}.joinToString(" ")
    val finalText get()=committed
    fun accept(j:JsonObject):Boolean {
        if(j["type"]?.jsonPrimitive?.content!="Results")return false
        val piece=j["channel"]?.jsonObject?.get("alternatives")?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("transcript")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val last=text
        if(j["is_final"]?.jsonPrimitive?.booleanOrNull==true) {
            val tag=j["start"]?.toString()?.let {it+"/"+j["duration"]+"/"+piece}
            if(tag!=null && !seen.add(tag))return false
            if(piece.isNotEmpty()) {
                if(finalized==null)committed=if(committed.isEmpty())piece else "$committed $piece"
                else finalized.invoke(piece,j["start"]?.jsonPrimitive?.doubleOrNull?.let{(it*1000).toLong()}?:-1L)
            }
            draft=""
        } else draft=piece
        boundary=j["speech_final"]?.jsonPrimitive?.booleanOrNull==true
        return last!=text
    }
}

class LiveAsr(app:TallyApp,key:String,finalized:((String,Long)->Unit)?=null,private val change:(String)->Unit):WebSocketListener() {
    private val transcript=Transcript(finalized)
    private val finished=CountDownLatch(1)
    @Volatile private var failure:String?=null
    @Volatile private var closing=false
    @Volatile var boundary=false
        private set
    private val ws=app.socket(Request.Builder()
        .url("wss://api.deepgram.com/v1/listen?model=nova-3&encoding=linear16&sample_rate=16000&channels=1&language=en-US&smart_format=true&interim_results=true&endpointing=700&keyterm=Tally")
        .header("Authorization","Token $key").build(),this)
    override fun onMessage(webSocket:WebSocket,text:String) {
        try {
            val msg=Json.parseToJsonElement(text).jsonObject
            when(msg["type"]?.jsonPrimitive?.content){
                "Results" -> {
                    if(transcript.accept(msg))change(transcript.text)
                    boundary=transcript.boundary
                }
                "Metadata" -> if(closing)finished.countDown()
                "Error" -> fail("Deepgram couldn’t transcribe this turn.")
            }
        }catch(_:Exception){fail("Unreadable transcription.")}
    }
    private fun fail(s:String){failure=s;finished.countDown()}
    override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?) {
        fail(response?.let {"Deepgram returned HTTP "+it.code+". Check the speech key."} ?: "Deepgram disconnected.")
    }
    override fun onClosing(webSocket:WebSocket,code:Int,reason:String){
        if(!closing || code!=1000)fail("Deepgram closed the stream early.") else finished.countDown()
        webSocket.close(1000,null)
    }
    fun feed(pcm:ShortArray,n:Int) {
        failure?.let {throw RequestIssue(it)}
        val buffer=ByteBuffer.allocate(n*2).order(ByteOrder.LITTLE_ENDIAN)
        buffer.asShortBuffer().put(pcm,0,n)
        if(!ws.send(buffer.array().toByteString()) || ws.queueSize()>500_000L)
            throw RequestIssue("Transcription is falling behind. Check the connection.")
    }
    fun finish():String {
        failure?.let {throw RequestIssue(it)}
        closing=true
        if(!ws.send("""{"type":"CloseStream"}""") || !finished.await(15,TimeUnit.SECONDS))
            throw RequestIssue("Deepgram did not finish the transcript.")
        failure?.let {throw RequestIssue(it)}
        return transcript.finalText
    }
    fun release(){
        if(closing && failure==null)ws.close(1000,null) else ws.cancel()
    }
    fun cancel(){ws.cancel();fail("Stopped.")}
}

// Fast first clause, then larger groups. Supply a terminal flush even if the
// model did not end with punctuation. Never feed an incomplete word on its own.
class Phraser(private val publish:(String)->Unit) {
    private val pending=StringBuilder()
    private var first=true
    private var lastFeed=0L
    fun push(piece:String,time:Long) {
        pending.append(piece)
        lastFeed=time
        while(pending.isNotEmpty()){
            val min=if(first)4 else 130
            val cap=if(first)92 else 360
            val end=pending.indexOfFirstFrom(min-1) { it in ".?!。！？\n" || (first && pending.length>44 && it in ",;:") }
            val pos=when {
                end>=0 && end<cap -> end+1
                pending.length>=cap -> {
                    val cut=pending.take(cap).indexOfLast {it.isWhitespace()}
                    if(cut>0)cut+1 else if(pending.length>1200)1200 else return
                }
                else ->return
            }
            publishUpTo(pos)
        }
    }
    private fun StringBuilder.indexOfFirstFrom(start:Int,pred:(Char)->Boolean):Int {
        for(i in start until length) {
            if(this[i]=='.' && this[i-1].isDigit() && (i==length-1 || this[i+1].isDigit()))continue
            if(pred(this[i])) return i
        }
        return -1
    }
    fun idle(now:Long) {
        if(first && now-lastFeed>240 && pending.length>=16) {
            val stop=pending.indexOfLast { it.isWhitespace() }
            if(stop>=10)publishUpTo(stop+1)
        }
    }
    fun finish(){ if(pending.isNotEmpty())publishUpTo(pending.length) }
    private fun publishUpTo(end:Int) {
        val part=pending.substring(0,end).trim()
        pending.delete(0,end)
        if (part.isNotEmpty()) {first=false; publish(part)}
    }
}

// One bidirectional socket for a response. Model read, synthesis, and playback
// each run independently, so a slow speaker cannot back-pressure the LLM reader.
class LiveSpeaker(private val app:TallyApp,private val key:String,private val style:ReplySettings=ReplySettings(),
                  @Volatile var webReply:Boolean=false) : WebSocketListener() {
    private val pieces=LinkedBlockingQueue<String>()
    private val sounds=LinkedBlockingQueue<ByteString>(1024)
    private val ack=Semaphore(0)
    @Volatile private var failed=false
    @Volatile private var closing=false
    @Volatile private var stopped=false
    @Volatile private var track:AudioTrack?=null
    @Volatile private var socket:WebSocket?=null
    @Volatile var started=false
        private set
    private val player=Thread({playback()},"TallyPCM")
    private val sender=Thread({transmit()},"TallySpeak")
    init {player.start(); sender.start()}
    fun write(content:String) { if(!stopped && !failed && content.isNotEmpty()) pieces.offer(content) }
    fun end() { pieces.offer("") }
    fun duck(active:Boolean) { runCatching { track?.setVolume(if(active) .12f else 1f) } }
    fun waitForAudio():Boolean { sender.join();player.join();return started && !failed }
    fun cancel(){
        stopped=true
        closing=true
        socket?.cancel()
        runCatching {track?.pause();track?.flush()}
        sender.interrupt();player.interrupt()
    }
    private fun fail(){failed=true;ack.release();pieces.offer("");sounds.offer(ByteString.EMPTY)}
    override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?){if(!closing)fail()}
    override fun onClosing(webSocket:WebSocket,code:Int,reason:String){
        if(!closing)fail()
        webSocket.close(1000,null)
    }
    override fun onMessage(webSocket:WebSocket,bytes:ByteString) {
        if(bytes.size>0 && !sounds.offer(bytes))fail()
    }
    override fun onMessage(webSocket:WebSocket,text:String) {
        val kind=runCatching{Json.parseToJsonElement(text).jsonObject["type"]?.jsonPrimitive?.content}.getOrNull()
        if(kind=="Flushed")ack.release()
        if(kind=="Error" || kind=="Warning")fail()
    }
    private fun transmit(){
        var ws:WebSocket?=null
        val pending=ArrayDeque<Pair<Long,Int>>()
        try {
            val phraser=Phraser { raw ->
                val part=speechText(style.forReader(if(webReply)spokenWeb(raw) else raw))
                if(part.isBlank())return@Phraser
                if(failed || stopped)throw InterruptedException()
                if(ws==null) {
                    ws=app.socket(Request.Builder()
                        .url("wss://api.deepgram.com/v1/speak?model=aura-2-thalia-en&encoding=linear16&sample_rate=24000")
                        .header("Authorization","Token $key").build(),this)
                    socket=ws
                }
                // A long string of multiplications can expand during speech
                // formatting. Do not queue a phrase larger than the minute limit.
                val sections=if(part.length<=1200)listOf(part) else speechParts(part)
                for(section in sections){
                    while(true){
                        val now=SystemClock.elapsedRealtime()
                        while(pending.isNotEmpty() && now-pending.first().first>60200) pending.removeFirst()
                        if(pending.size<18 && pending.sumOf{it.second}+section.length<=2300)break
                        Thread.sleep(100)
                        if(stopped || failed)throw InterruptedException()
                    }
                    pending.addLast(SystemClock.elapsedRealtime() to section.length)
                    val msg=buildJsonObject {put("type","Speak"); put("text",section)}.toString()
                    if(!ws.send(msg) || !ws.send("""{"type":"Flush"}""") || !ack.tryAcquire(35,TimeUnit.SECONDS))
                        throw RequestIssue("Voice stream interrupted.")
                }
            }
            while(!failed && !stopped){
                val part=pieces.poll(100,TimeUnit.MILLISECONDS)
                if(part==null)phraser.idle(SystemClock.elapsedRealtime())
                else if(part.isEmpty()){phraser.finish();break}
                else phraser.push(part,SystemClock.elapsedRealtime())
            }
        } catch(_:Exception){ if(!stopped)failed=true }
        finally {
            closing=true
            if(!failed && !stopped){ws?.send("""{"type":"Close"}""");ws?.close(1000,null)}else ws?.cancel()
            sounds.offer(ByteString.EMPTY)
        }
    }
    private fun playback(){
        var out:AudioTrack?=null
        var frames=0L
        var remainder:Byte?=null
        try {
            while(!stopped){
                val next=sounds.poll(1,TimeUnit.SECONDS) ?: if(closing)break else continue
                if(next.size==0)break
                if(out==null) {
                    out=pcmOutput()
                    track=out
                    out.play()
                }
                var b=next.toByteArray()
                remainder?.let{ b=byteArrayOf(it)+b }
                val n=b.size - b.size%2
                remainder=if(n<b.size)b.last() else null
                var off=0
                while(!stopped && off<n) {
                    val wrote=out.write(b,off,n-off,AudioTrack.WRITE_BLOCKING)
                    if(wrote<=0)throw RequestIssue("Playback stopped.")
                    started=true
                    off+=wrote
                    frames+=wrote/2
                }
            }
            val deadline=SystemClock.elapsedRealtime()+3500L
            while(!stopped && out!=null && out.playbackHeadPosition.toLong()<frames && SystemClock.elapsedRealtime()<deadline)
                Thread.sleep(16)
        }catch(_:Exception){ if(!stopped)fail() }
        finally {track=null;runCatching{out?.stop()};out?.release()}
    }
}

fun pcmOutput():AudioTrack {
    val format=AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
        .setSampleRate(24000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
    return AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(format).setTransferMode(AudioTrack.MODE_STREAM)
        .setBufferSizeInBytes(maxOf(24000,AudioTrack.getMinBufferSize(24000,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT))).build()
}
