package org.wholemachine.tally

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.runner.RunWith

class TallyRunner : AndroidJUnitRunner() {
    override fun newApplication(cl: ClassLoader, className: String, context: Context): Application =
        super.newApplication(cl,Fixtures::class.java.name,context)
}
class Fixtures:TallyApp() {
    @Volatile var fixture:ShortArray?=null
    @Volatile var recording=false
    @Volatile var speechCount=0
    @Volatile var spokenAgain=""
    @Volatile var listens=0
    @Volatile var overlapped=false
    @Volatile var jevCount=0
    @Volatile var partialDelivered=false
    @Volatile var interruption=false
    @Volatile var shortPhrase=false
    @Volatile var voiceWords:String?=null
    @Volatile var imageRequests=0
    @Volatile var meetingTest=false
    @Volatile var meetingDrop=false
    @Volatile var proposalDelay=0L
    @Volatile var joiningTest=false
    @Volatile var invitationCount=0
    @Volatile var roomAttempts=0
    @Volatile var floorChecks=0
    @Volatile var allowFloor=true
    @Volatile var roomBody=""
    val callsByDestination=java.util.concurrent.CopyOnWriteArrayList<String>()
    @Volatile var denyModels=false
    @Volatile var webRequest=""
    @Volatile var denyWeb=false
    @Volatile var recordServer:RecordServer?=null
    @Volatile var goAnswer="""{"move":"C7","minutes":0,"note":"You took the center. I’ll take a corner."}"""
    @Volatile var goRequest=""
    @Volatile var goCalls=0
    // Every Refuseless request body, and a model that answers a picture with HTTP 400 (GoTalkChecks).
    val chatBodies=java.util.concurrent.CopyOnWriteArrayList<String>()
    @Volatile var refuseImages=false
    @Volatile var kernelServer:KernelServer?=null
    @Volatile var e2bServer:E2bServer?=null
    @Volatile var workshopRequest=""
    @Volatile var split:HeldStream?=null
    @Volatile var webScore=0.95
    @Volatile var webDecision="search"
    @Volatile var webDecisions=0
    @Volatile var webJudgeBody=""
    @Volatile var webDecisionBody=""
    @Volatile var webJudgeStatus=200
    @Volatile var voiceDelay=0L
    @Volatile var adviceAttempts=0
    val room=java.util.concurrent.ConcurrentLinkedQueue<String>()
    @Volatile var spokenSockets=0
    val phrases=java.util.concurrent.CopyOnWriteArrayList<String>()
    override fun socket(request:Request,listener:WebSocketListener):WebSocket {
        require(request.url.host=="api.deepgram.com" && request.header("Authorization")=="Token test-voice")
        val listen=request.url.encodedPath=="/v1/listen"
        if(listen)listens++ else spokenSockets++
        return object:WebSocket {
            var previewed=false
            override fun request()=request
            override fun queueSize()=0L
            override fun close(code:Int,reason:String?)=true
            override fun cancel(){}
            override fun send(bytes:ByteString):Boolean {
                check(listen)
                if(meetingTest) {
                    if(meetingDrop)return false
                    room.poll()?.let{ line->
                        val quoted=JsonPrimitive(line).toString()
                        listener.onMessage(this,"""{"type":"Results","channel":{"alternatives":[{"transcript":$quoted}]},"is_final":true,"speech_final":true}""")
                    }
                    return true
                }
                if(!previewed) {
                    previewed=true
                    if(shortPhrase) listener.onMessage(this,"""{"type":"Results","channel":{"alternatives":[{"transcript":"But why"}]},"is_final":false}""")
                    else if(interruption) listener.onMessage(this,"""{"type":"Results","channel":{"alternatives":[{"transcript":"Oh wait hold on"}]},"is_final":false}""")
                    else listener.onMessage(this,"""{"type":"Results","channel":{"alternatives":[{"transcript":"Hey Tally, how"}]},"is_final":false}""")
                    if(voice.value.hearing=="Hey Tally, how")partialDelivered=true
                }
                return true
            }
            override fun send(text:String):Boolean {
                val obj=Json.parseToJsonElement(text).jsonObject
                when(obj.getValue("type").jsonPrimitive.content){
                    "CloseStream" -> {
                        require(listen)
                        if(meetingTest) {
                            listener.onMessage(this,"""{"type":"Metadata"}""")
                            return true
                        }
                        if(interruption) listener.onMessage(this,"""{"type":"Results","channel":{"alternatives":[{"transcript":"Wait, I meant the other one."}]},"is_final":true,"speech_final":true}""")
                        else {
                            val words=JsonPrimitive(voiceWords ?: "Hey Tally, how is your day?")
                            listener.onMessage(this,"""{"type":"Results","channel":{"alternatives":[{"transcript":$words}]},"is_final":true,"speech_final":true}""")
                        }
                        listener.onMessage(this,"""{"type":"Metadata"}""")
                    }
                    "Speak" -> {
                        require(!listen)
                        if(recording)overlapped=true
                        phrases.add(obj.getValue("text").jsonPrimitive.content)
                        speechCount++
                    }
                    "Flush" -> {
                        listener.onMessage(this,ByteArray(12000).toByteString())
                        listener.onMessage(this,"""{"type":"Flushed"}""")
                    }
                }
                return true
            }
        }
    }
    override fun microphone(overlap:Boolean):Mic = object:Mic {
        val pcm=fixture ?:ShortArray(0)
        var index=0
        override fun start(){fixture=null;recording=true}
        override fun read(into:ShortArray):Int {
            if(meetingTest) {
                Thread.sleep(40)
                if(joiningTest){into.fill(0);return into.size}
                for(i in into.indices)into[i]=(kotlin.math.sin(2.0*Math.PI*440.0*(index++)/16000.0)*5200).toInt().toShort()
                return into.size
            }
            into.fill(0)
            if(index<pcm.size) {
                pcm.copyInto(into,0,index,minOf(index+into.size,pcm.size))
                index+=into.size
            }else Thread.sleep(12)
            return into.size
        }
        override fun stop(){recording=false}
        override fun release(){recording=false}
    }
    @Volatile var failed=false
    @Volatile var approved=true
    @Volatile var lastBody=""
    @Volatile var chatCalls=0
    @Volatile var timingOutput="""{"action":"reply"}"""
    @Volatile var timingCalls=0
    @Volatile var timingChecks=0
    @Volatile var timingDelay=0L
    @Volatile var timingJevStatus=200
    @Volatile var timingBody=""
    @Volatile var timingJevBody=""
    @Volatile var styleCase=false
    @Volatile var reviewChoice="quiet"
    @Volatile var reviewStatus=200
    @Volatile var reviewWait=0L
    @Volatile var reviewJson=""
    @Volatile var reviewCount=0
    @Volatile var draftCount=0
    @Volatile var failSecond=false
    @Volatile var slowSecond=false
    override fun network()=super.network().newBuilder().addInterceptor { chain ->
        val req=chain.request()
        callsByDestination.add(req.url.host+req.url.encodedPath)
        if(req.url.host=="backend.composio.dev")return@addInterceptor requireNotNull(recordServer).answer(req)
        if(req.url.host=="api.onkernel.com")return@addInterceptor requireNotNull(kernelServer).answer(req)
        if(req.url.host=="api.e2b.app" || req.url.host=="sandbox.e2b.app")return@addInterceptor requireNotNull(e2bServer).answer(req)
        if(req.url.host=="openrouter.ai")return@addInterceptor openRouterFixture(this@Fixtures,req)
        if(req.method=="GET"){
            check(req.url.host=="api.openai.com" && req.url.encodedPath=="/v1/models")
            check(req.header("Authorization")=="Bearer "+"sk-proj-"+"fixture")
            return@addInterceptor Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                .code(if(denyModels)401 else 200).message("fixture")
                .body("""{"data":[{"id":"gpt-6-luna"},{"id":"gpt-6.3-astra"},{"id":"gpt-image"}]}""".toResponseBody("application/json".toMediaType())).build()
        }
        val buf=Buffer()
        req.body!!.writeTo(buf)
        val b=buf.readByteArray()
        val host=req.url.host
        var code=200
        if(host=="api.deepgram.com" && req.url.encodedPath=="/v1/speak") {
            require(req.header("Authorization")=="Token test-voice")
            require(req.url.queryParameter("model")=="aura-2-thalia-en" && req.url.queryParameter("container")=="none")
            require(Json.parseToJsonElement(String(b)).jsonObject["text"]!=null)
            spokenAgain=Json.parseToJsonElement(String(b)).jsonObject.word("text")
            if(recording)overlapped=true
            speechCount++
            if(joiningTest && voiceDelay>0)Thread.sleep(voiceDelay)
            return@addInterceptor Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200)
                .message("fixture").body(ByteArray(if(joiningTest)144000 else 12000).toResponseBody("audio/l16".toMediaType())).build()
        }
        val output=when(host) {
            "api.deepseek.com" -> {
                require(req.header("Authorization")=="Bearer deep-fixture")
                webRequest=String(b)
                if(denyWeb)code=401
                if(webRequest.contains("Apollo 13") || webRequest.contains("DeepSeek AI model")){
                    return@addInterceptor Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code)
                        .message("fixture").body("""{"results":[{"title":"Sample source","url":"https://example.org/report","summary":"Check the publication date against the actual event.","date":"2026-12-14T00:00:00Z"}]}""".toResponseBody("application/json".toMediaType())).build()
                }
                when(req.url.encodedPath){
                    "/v1/tools/search" -> """{"results":[{"title":"The Night Shelf · Store hours","url":"https://example.org/hours","summary":"The shop opens at sunset and closes at midnight."},{"title":"Books at the station","url":"https://example.org/station","snippet":"The shop is inside the station."}]}"""
                    "/v1/tools/fetch" -> """{"title":"The Night Shelf · Store hours","content":"The shop opens at sunset and closes at midnight."}"""
                    else -> error("Unexpected DeepSeek path")
                }
            }
            "api.openai.com" -> {
                require(req.url.encodedPath=="/v1/responses")
                require(req.header("Authorization")=="Bearer "+"sk-proj-"+"fixture")
                lastBody=String(b)
                val body=Json.parseToJsonElement(lastBody).jsonObject
                require(body["store"]==JsonPrimitive(false) && body["instructions"]!=null)
                // Like the real service: JSON mode without the word json in an input message fails after HTTP 200.
                if(body["text"]!=null && !body.getValue("input").toString().contains("json",true))
                    "data: "+"""{"type":"error","error":{"message":"Response input messages must contain the word 'json' in some form to use 'text.format' of type 'json_object'.","type":"invalid_request_error","param":"input","code":null}}"""+"\n\n"
                else "data: "+"""{"type":"response.reasoning_text.delta","delta":"PRIVATE"}"""+"\n\n"+
                    "data: "+"""{"type":"response.output_text.delta","delta":"Still here."}"""+"\n\n"+
                    "data: "+"""{"type":"response.completed","response":{"status":"completed"}}"""+"\n\n"
            }
            "api.refuseless.com" -> {
                chatCalls++
                val raw=String(b)
                val root=Json.parseToJsonElement(raw).jsonObject
                val last=root["messages"]!!.jsonArray.last().jsonObject.getValue("content")
                chatBodies.add(raw)
                if(refuseImages && last is JsonArray)return@addInterceptor Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(400).message("fixture")
                    .body("""{"error":{"message":"This model does not accept image input."}}""".toResponseBody("application/json".toMediaType())).build()
                if(!root.containsKey("response_format") && last !is JsonArray)lastBody=raw
                require(root["model"]!!.jsonPrimitive.content==MODEL)
                require(req.header("Authorization")=="Bearer test-chat")
                if(failed) code=401
                val system=root["messages"]!!.jsonArray.first().jsonObject.getValue("content").jsonPrimitive.content
                if(split!=null && !root.containsKey("response_format")){
                    require(root["stream"]==JsonPrimitive(true))
                    return@addInterceptor Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                        .code(200).message("fixture").body(split!!).build()
                }
                val answer=when {
                    system.contains("writer reviewed a passage from a temporary Kernel browser")->"The shop closes at midnight. [1]"
                    system.contains("You are playing correspondence Go as a side game")->{
                        goRequest=raw
                        goCalls++
                        goAnswer
                    }
                    system.startsWith(WORKSHOP_DRAFTER.substringBefore('\n'))->{workshopRequest=raw;WORKSHOP_DRAFT}
                    system.contains("writer selected saved records")->"Friday is a proposal [1]. The calendar still shows an invitation [2]. I’d confirm the date before booking the van."
                    system.startsWith(CHAPTER_NAMER.substringBefore('\n'))->{ChapterFixture.request=raw;ChapterFixture.reply}
                    system.startsWith("Decide whether a live web search")->{
                        webDecisions++
                        webDecisionBody=last.jsonPrimitive.content
                        """{"action":"$webDecision"}"""
                    }
                    system.contains("completed a live web search") && last.jsonPrimitive.content.contains("Sample source") -> "One date matters here. [1]"
                    system.startsWith("Interpret one owner's") -> {
                        invitationCount++
                        val input=Json.parseToJsonElement(last.jsonPrimitive.content).jsonObject["utterance"]!!.jsonPrimitive.content
                        if(input.contains("deadline",true))"""{"action":"brief","focus":["Deadline"],"audience":"whisper","initiative":"reserved","scope":"strict"}"""
                        else """{"action":"brief","focus":["Project order of operations"],"audience":"auto","initiative":"auto","scope":"prefer"}"""
                    }
                    system.startsWith("You are Tally, a guest") -> {
                        roomBody=raw
                        roomAttempts++
                        if(proposalDelay>0)Thread.sleep(proposalDelay)
                        val rows=Json.parseToJsonElement(last.jsonPrimitive.content).jsonObject["lines"]!!.jsonArray
                        val source=rows.last().jsonObject["id"]!!.jsonPrimitive.long
                        """{"kind":"speak","text":"Can we confirm the inspection date before scheduling the installation?","source":$source,"topic":1}"""
                    }
                    root["messages"]!!.jsonArray.first().jsonObject.getValue("content").jsonPrimitive.content.startsWith("Choose the next conversational action") -> {
                        timingCalls++
                        timingBody=raw
                        if(timingDelay>0)Thread.sleep(timingDelay)
                        timingOutput
                    }
                    root["messages"]!!.jsonArray.first().jsonObject.getValue("content").jsonPrimitive.content.startsWith("You are Tally, a silent meeting") -> {
                        adviceAttempts++
                        if(proposalDelay>0L)Thread.sleep(proposalDelay)
                        val source=Json.parseToJsonElement(last.jsonPrimitive.content).jsonObject["lines"]!!.jsonArray.last().jsonObject["id"]!!.jsonPrimitive.long
                        """{"kind":"ask","text":"Does Susan approve the offer, or does she sign after Richard decides?","source":$source,"topic":3}"""
                    }
                    root["messages"]!!.jsonArray.first().jsonObject.getValue("content").jsonPrimitive.content.startsWith("You are Tally reviewing") -> {
                        val seq=Json.parseToJsonElement(last.jsonPrimitive.content).jsonObject.getValue("lines").jsonArray.first().jsonArray.first().jsonPrimitive.long
                        """{"items":[{"status":"open","text":"No firm figure appears in the saved lines.","source":0},{"status":"open","text":"Friday was withdrawn. Confirm the new deadline.","source":0},{"status":"partial","text":"Susan signs. Ask whether Richard can decide.","source":$seq}]}"""
                    }
                    root.containsKey("response_format")->"""{"action":"revisit","topic":"The clock","minutes":1440}"""
                    last is JsonArray->"A photo made it through."
                    last.jsonPrimitive.content.contains("The shop opens at sunset") -> "The Night Shelf opens at sunset and closes at midnight. [1]"
                    last.jsonPrimitive.content=="hi"->"Hi — what’s on your mind?"
                    last.jsonPrimitive.content.contains("Susan signs the offer. Richard approves the lease.") ->
                        "Richard approves it. Susan signs. In the bookshop recording, the distinction comes up three seconds in."
                    last.jsonPrimitive.content.startsWith("This is a private scheduled check")->"Did he come back?"
                    last.jsonPrimitive.content=="Perfect. Good night, Tally."->"Good night. I’ll leave the light on over the shelves."
                    last.jsonPrimitive.content.endsWith("Which name would suit a bookshop in a railway station?")->"The Last Platform. You could leave the opening hours on a departures board."
                    last.jsonPrimitive.content=="I’m looking for the rest of the quote."->"Take your time. Even a few words might be enough to recognize it."
                    styleCase-> {
                        lastBody=raw
                        draftCount++
                        if(draftCount==2 && slowSecond)Thread.sleep(530)
                        if(draftCount==2 && failSecond)code=503
                        if(draftCount==1)"First draft. Here is some advice." else "I’m here."
                    }
                    else -> {
                        lastBody=raw
                        if(last.jsonPrimitive.content=="How should the lantern garden handle winter?")
                            "We said we’d wait for the first frost. I’d give it shorter days and leave the question of snow open."
                        else "The Night Shelf. I’m picturing a nurse on the second shift finding a good novel at two in the morning."
                    }
                }
                val delta=JsonPrimitive(answer).toString()
                "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"PRIVATE\"}}]}\n\n"+
                    "data: {\"choices\":[{\"delta\":{\"content\":"+delta+"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"
            }
            "api.deepgram.com" -> {
                require(req.header("Authorization")=="Token test-voice" && String(b.copyOfRange(0,4))=="RIFF")
                listens++
                if(recording)overlapped=true
                """{"results":{"channels":[{"alternatives":[{"transcript":"Hey Tally, how is your day?"}]}]}}"""
            }
            "api.typesafe.ai" -> {
                if(req.body?.contentType()?.type=="multipart")imageRequests++
                jevCount++
                require(req.header("Authorization")=="Bearer test-evaluator")
                val v=if(approved) "0.95" else "0.05"
                val questions=if(req.body?.contentType()?.subtype=="json")
                    Json.parseToJsonElement(String(b)).jsonObject["questions"]?.jsonObject else null
                if(questions?.containsKey("search")==true) {
                    webJudgeBody=String(b)
                    code=webJudgeStatus
                    """{"answers":{"search":{"noul":$webScore}}}"""
                } else if(questions?.containsKey("opening")==true) {
                    floorChecks++
                    val open=if(allowFloor)0.96 else 0.2
                    """{"answers":{"opening":{"noul":$open},"helpful":{"noul":0.97},"relevant":{"noul":0.98}}}"""
                } else if(questions?.containsKey("pause")==true) {
                    timingChecks++
                    timingJevBody=String(b)
                    code=timingJevStatus
                    """{"answers":{"pause":{"noul":$v}}}"""
                } else if(questions?.containsKey("repair")==true) {
                    reviewCount++
                    reviewJson=String(b)
                    if(reviewWait>0)Thread.sleep(reviewWait)
                    code=reviewStatus
                    val probs=Repair.entries.associate{it.name.lowercase() to if(it.name.lowercase()==reviewChoice)0.98 else 0.004}
                    buildJsonObject { putJsonObject("answers"){putJsonObject("repair"){
                        put("choice",reviewChoice);put("confidence",0.976);putJsonObject("probabilities"){
                            probs.forEach{(k,score)->put(k,score)}
                        }
                    }} }.toString()
                } else
                """{"answers":{"important":{"noul":$v},"watch3":{"noul":$v},"interrupt":{"noul":$v},"found":{"noul":$v},"location":{"box":{"left":0.1,"right":0.7,"top":0.2,"bottom":0.9},"confidence":0.9},"send":{"noul":$v},"direct":{"noul":$v},"complete":{"noul":$v}}}"""
            }
            else -> error("No test route")
        }
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
            .body(output.toResponseBody((if(output.startsWith("data:"))"text/event-stream" else "application/json").toMediaType())).build()
    }.build()
}

@RunWith(AndroidJUnit4::class)
class WakeChecks {
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    @Test fun keywordAudio() {
        val clips=ins.context.assets.list("")!!.filter {it.endsWith(".wav")}
        assertTrue(clips.size>=8)
        val tune=InstrumentationRegistry.getArguments().getString("tune")=="true"
        val sweep=if(tune) listOf(2.4f to .13f,2.8f to .12f,3.1f to .10f) else listOf(2.1f to .16f)
        for ((score,threshold) in sweep) KeywordEngine(app.assets,score,threshold).use { engine ->
            val heard=mutableListOf<String>()
            for(name in clips) {
                engine.reset()
                val wav=ins.context.assets.open(name).use { it.readBytes() }
                val buffer=ByteBuffer.wrap(wav,44,wav.size-44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                val samples=ShortArray(buffer.remaining()+32000)
                buffer.get(samples,8000,buffer.remaining())
                val hits=mutableListOf<String>()
                for(i in 0 until samples.size-320 step 320) {
                    val phrase=engine.push(samples.copyOfRange(i,i+320),320)
                    if (phrase!=null) hits.add(phrase)
                }
                android.util.Log.i("TallyTest","$name -> $hits")
                if(hits.isNotEmpty()) heard.add(name)
            }
            android.util.Log.i("TallyScore","$score $threshold $heard")
            if(tune)return@use
            assertTrue(heard.toString(),heard.all { it.contains("Tally") })
            assertTrue(heard.toString(),heard.any { it.contains("Hey_Tally") })
            assertTrue(heard.toString(),heard.any { it.contains("Hi_Tally") })
        }
    }
}
