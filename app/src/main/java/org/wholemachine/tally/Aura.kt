package org.wholemachine.tally

import android.media.*
import android.os.SystemClock
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

// Split on sentence boundaries before Aura's request limit. Surrogate pairs and
// words stay whole when possible. Short first segment reduces time to first sound.
fun speechParts(text:String):List<String> = buildList {
    var rest=text.trim()
    while(rest.isNotEmpty()) {
        val limit=if(isEmpty()) 420 else 1200
        var last=minOf(rest.length,limit)
        if(rest.length>limit) {
            val head=rest.take(limit)
            val end=head.indexOfLast { it in ".!?\n。！？" }
            val space=head.indexOfLast {it.isWhitespace()}
            last=when{end>=limit/4 -> end+1;space>0 -> space+1;else->limit}
            if(rest[last-1].isHighSurrogate())last--
        }
        add(rest.take(last).trimEnd())
        rest=rest.drop(last).trimStart()
    }
}

class Aura(private val app:TallyApp) {
    @Volatile var cancelled=false
        private set
    @Volatile private var request:Call?=null
    @Volatile private var player:AudioTrack?=null
    @Volatile var started=false
        private set
    fun cancel(){
        cancelled=true
        request?.cancel()
        runCatching { player?.pause();player?.flush() }
    }

    internal fun stream(words:String,consume:(ByteArray,Int)->Unit) {
        val key=app.tape.serviceKey("deepgram") ?: throw RequestIssue("Add a Deepgram key to listen.")
        val client=app.client.newBuilder().callTimeout(70,TimeUnit.SECONDS).readTimeout(35,TimeUnit.SECONDS).build()
        for(part in speechParts(speechText(words))) {
            if(cancelled)return
            val json=buildJsonObject{put("text",part)}.toString()
            val req=Request.Builder().url("https://api.deepgram.com/v1/speak?model=aura-2-thalia-en&encoding=linear16&sample_rate=24000&container=none")
                .header("Authorization","Token $key")
                .post(json.toRequestBody("application/json".toMediaType())).build()
            val call=client.newCall(req)
            request=call
            if(cancelled)return
            call.execute().use { res ->
                if(!res.isSuccessful)throw RequestIssue("Deepgram voice returned HTTP "+res.code+". Check speech synthesis access.")
                val mime=res.body.contentType()?.type
                if(mime=="application" && res.body.contentType()?.subtype!="octet-stream" || mime=="text")
                    throw RequestIssue("Deepgram did not return audio.")
                val buf=ByteArray(8192)
                val stream=res.body.byteStream()
                var odd=0
                var sent=0
                while(!cancelled) {
                    val r=stream.read(buf,odd,buf.size-odd)
                    if(r<0)break
                    val total=r+odd
                    odd=total%2
                    if(total>odd){ consume(buf,total-odd);sent+=total-odd }
                    if(odd==1)buf[0]=buf[total-1]
                }
                if(sent==0 && !cancelled)throw RequestIssue("No speech audio received.")
            }
            request=null
        }
    }

    fun play(words:String,beforeFirstSample:()->Boolean={true}) {
        val format=AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(24000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val track=AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(format).setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(24000,AudioTrack.getMinBufferSize(24000,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT))).build()
        player=track
        try {
            var frames=0L
            track.play()
            stream(words) { buffer,n ->
                if(!started && !cancelled && !beforeFirstSample())cancel()
                var off=0
                while(off<n && !cancelled){
                    val w=track.write(buffer,off,n-off,AudioTrack.WRITE_BLOCKING)
                    if(w<=0)throw IOException("Audio stopped")
                    started=true
                    off+=w
                    frames+=w/2
                }
            }
            val deadline=SystemClock.elapsedRealtime()+3500L
            while(!cancelled && track.playbackHeadPosition.toLong()<frames && SystemClock.elapsedRealtime()<deadline)
                Thread.sleep(20)
        }finally {
            player=null
            runCatching {track.stop()}
            track.release()
        }
    }
}
