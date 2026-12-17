package org.wholemachine.tally

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.junit.Assert.*
import org.junit.Test

class UsageTests {
    private val json="application/json".toMediaType()
    private fun post(url:String,body:RequestBody)=Request.Builder().url(url).post(body).build()

    @Test fun servicesByHostAndPath(){
        assertEquals("Refuseless" to true,usageService("api.refuseless.com","/v1/chat/completions"))
        assertEquals("DeepSeek" to true,usageService("api.deepseek.com","/v1/chat/completions"))
        assertEquals("Web search" to false,usageService("api.deepseek.com","/v1/tools/search"))
        assertEquals("Web search" to false,usageService("api.deepseek.com","/v1/tools/fetch"))
        assertEquals("OpenAI" to true,usageService("api.openai.com","/v1/responses"))
        assertEquals("Anthropic" to true,usageService("api.anthropic.com","/v1/messages"))
        assertEquals("Gemini" to true,usageService("generativelanguage.googleapis.com","/v1beta/models/m:streamGenerateContent"))
        assertEquals("Grok" to true,usageService("api.x.ai","/v1/responses"))
        assertEquals("Azure OpenAI" to true,usageService("my-resource.openai.azure.com","/openai/v1/responses"))
        assertEquals("Azure OpenAI" to true,usageService("team.services.ai.azure.com","/openai/v1/responses"))
        assertEquals("Azure OpenAI" to true,usageService("team.cognitiveservices.azure.com","/openai/v1/responses"))
        assertEquals("JEV" to false,usageService("api.typesafe.ai","/v1/systemone"))
        assertEquals("Deepgram listen" to false,usageService("api.deepgram.com","/v1/listen"))
        assertEquals("Deepgram speech" to false,usageService("api.deepgram.com","/v1/speak"))
        assertEquals("Composio" to false,usageService("backend.composio.dev","/api/v3/tools/execute/GMAIL"))
        assertEquals("Kernel" to false,usageService("api.onkernel.com","/browsers"))
        assertEquals("E2B" to false,usageService("api.e2b.dev","/sandboxes"))
        assertEquals("E2B" to false,usageService("49983-sandbox.e2b.app","/files"))
        assertEquals("Other provider" to true,usageService("llm.example.org","/v1/chat/completions"))
        assertEquals("Other provider" to true,usageService("myopenai.azure.com.example.org","/v1/responses"))
    }

    @Test fun lettersAndDecisionsOnEveryWire(){
        val chat="https://api.example.org/v1/chat"
        for(host in listOf(ModelHost.REFUSELESS,ModelHost.DEEPSEEK,ModelHost.OPENAI,ModelHost.GROK,ModelHost.GEMINI,ModelHost.CLAUDE)){
            val route=ModelRoute(host)
            val letter=Frame("Stay warm.",emptyList(),"hi",0).envelope(route)
            assertEquals(host.name,"letters",usageKind(post(chat,letter.toRequestBody(json)),true))
            // Anthropic's Messages API has no structured-output marker, so its decisions count as letters.
            if(host==ModelHost.CLAUDE)continue
            val decision=Frame("Decide.",emptyList(),"""{"question":"x"}""",0,jsonOnly=true).envelope(route)
            assertEquals(host.name,"decisions",usageKind(post(chat,decision.toRequestBody(json)),true))
        }
        // A letter that merely mentions the markers is still a letter: its quotes are escaped.
        val quoted=Frame("Stay warm.",emptyList(),"Use \"response_format\": {\"type\":\"json_object\"} and \"responseMimeType\": x",0).body()
        assertEquals("letters",usageKind(post(chat,quoted.toRequestBody(json)),true))
        assertEquals("calls",usageKind(Request.Builder().url("https://api.openai.com/v1/models").build(),true))
        assertEquals("calls",usageKind(post("https://api.typesafe.ai/v1/systemone","{}".toRequestBody(json)),false))
    }

    @Test fun oneShotAndLargeBodiesAreNeverRead(){
        var writes=0
        fun body(size:Long,once:Boolean)=object:RequestBody(){
            override fun contentType()=json
            override fun contentLength()=size
            override fun isOneShot()=once
            override fun writeTo(sink:BufferedSink){writes++;sink.writeUtf8("""{"response_format":{}}""")}
        }
        assertEquals("letters",usageKind(post("https://llm.example.org/v1/chat",body(22,true)),true))
        assertEquals("letters",usageKind(post("https://llm.example.org/v1/chat",body(9_000_000,false)),true))
        assertEquals("letters",usageKind(post("https://llm.example.org/v1/chat",body(-1,false)),true))
        assertEquals("calls",usageKind(post("https://api.onkernel.com/browsers",body(22,true)),false))
        assertEquals(0,writes)
        assertEquals("decisions",usageKind(post("https://llm.example.org/v1/chat",body(22,false)),true))
        assertEquals(1,writes)
    }
}
