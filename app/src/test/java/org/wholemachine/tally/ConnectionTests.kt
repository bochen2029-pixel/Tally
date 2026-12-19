package org.wholemachine.tally

import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class ConnectionTests {
    // An application interceptor supplies every byte. No DNS or external call.
    private fun client(check:(Request)->Pair<Int,String>)=OkHttpClient.Builder().addInterceptor{chain->
        val r=chain.request()
        val result=check(r)
        Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(result.first).message("fixture")
            .body(result.second.toResponseBody((if(result.second.startsWith("data:"))"text/event-stream" else "application/json").toMediaType())).build()
    }.build()
    private val prompt=frame("Tally's original voice",listOf(Exchange("1","Question","Reply")),"My new letter")
    @Test fun sendAndReceiveInEveryFormat(){
        val routes=ModelHost.entries.filter{it.offered}.map{when(it){
            ModelHost.CUSTOM->ModelRoute(it,"example","https://chat.example/v1")
            ModelHost.AZURE->ModelRoute(it,"my-deployment","https://my-resource.openai.azure.com")
            else->ModelRoute(it)
        }}+listOf(Wire.RESPONSES,Wire.MESSAGES).map{ModelRoute(ModelHost.CUSTOM,"example","https://chat.example/v1",it)}
        for(r in routes){
            var sent=0
            val http=client{req->
                sent++
                assertEquals(r.base().host,req.url.host)
                val b=Buffer()
                req.body!!.writeTo(b)
                val data=b.readUtf8()
                assertFalse(data.contains("fixture"))
                assertTrue(data.contains(prompt.prompt) && data.contains("Question") && data.contains("Reply"))
                val event=when(r.protocol){
                    Wire.CHAT->"""{"choices":[{"delta":{"content":"Yes","reasoning_content":"hidden"},"finish_reason":"stop"}]}"""
                    Wire.MESSAGES->"""{"type":"content_block_delta","delta":{"type":"text_delta","text":"Yes"}}"""+"\n\ndata: "+"""{"type":"message_stop"}"""
                    Wire.GEMINI->"""{"candidates":[{"content":{"parts":[{"text":"hidden","thought":true},{"text":"Yes"}]},"finishReason":"STOP"}]}"""
                    Wire.RESPONSES->"""{"type":"response.output_text.delta","delta":"Yes"}"""+"\n\ndata: "+"""{"type":"response.completed"}"""
                }
                200 to "data: $event\n\n"
            }
            val chunks=StringBuilder()
            assertEquals("Yes",Transport(http).receive(prompt,ChatAccount(r,"fixture")){chunks.append(it)})
            assertEquals("Yes",chunks.toString())
            assertEquals(1,sent)
        }
    }
    @Test fun fixedHostPagination(){
        val auth=ChatAccount(ModelRoute(ModelHost.GEMINI),"fixture")
        var seen=0
        val http=client{r->
            seen++
            assertEquals("generativelanguage.googleapis.com",r.url.host)
            assertEquals("fixture",r.header("x-goog-api-key"))
            if(seen==1)200 to """{"models":[{"name":"models/gemini-other"}],"nextPageToken":"https://wrong.example/token"}"""
            else{
                assertEquals("https://wrong.example/token",r.url.queryParameter("pageToken"))
                200 to """{"models":[{"name":"models/gemini-4-carbon"}]}"""
            }
        }
        assertEquals(listOf("gemini-4-carbon","gemini-other"),ModelDirectory(http).list(auth))
        assertEquals(2,seen)
    }
    @Test fun sameDirectKeyCoversBoth(){
        val auth=ChatAccount(ModelRoute(ModelHost.DEEPSEEK),"fixture")
        val locations=mutableListOf<String>()
        val http=client{req->
            assertEquals("api.deepseek.com",req.url.host)
            assertEquals("Bearer fixture",req.header("Authorization"))
            locations.add(req.url.encodedPath)
            when(req.url.encodedPath){
                "/v1/tools/search"->200 to """{"results":[{"title":"Library","url":"https://library.example/","summary":"Open today."}]}"""
                "/v1/tools/fetch"->200 to """{"title":"Library","content":"Open today."}"""
                "/v1/chat/completions"->200 to """{"choices":[{"message":{"content":"Open today."},"finish_reason":"stop"}]}"""
                else->error("Unexpected path")
            }
        }
        val api=Transport(http)
        val results=api.lookup(WebIntent(false,"library"),auth)
        val page=api.lookup(WebIntent(true,results.first().url),auth)
        assertEquals("Open today.",api.receive(prompt.withWeb(page),auth){})
        assertEquals(3,locations.size)
    }
    // Error bodies as the services document them, not from a live run. By status alone Tally blamed
    // the letter for a key Gemini does not accept, and called an OpenAI account without credit busy.
    @Test fun aStatusThatMeansSomethingElse(){
        val gemini=ChatAccount(ModelRoute(ModelHost.GEMINI),"fixture")
        val openai=ChatAccount(ModelRoute(ModelHost.OPENAI),"fixture")
        val badKey="""{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT","details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"API_KEY_INVALID","domain":"googleapis.com"}]}}"""
        val noCredit="""{"error":{"message":"You exceeded your current quota, please check your plan and billing details.","type":"insufficient_quota","param":null,"code":"insufficient_quota"}}"""
        fun said(code:Int,body:String,account:ChatAccount)=
            assertThrows(RequestIssue::class.java){Transport(client{code to body}).receive(prompt,account){}}.human
        assertEquals(rejection(401,"Gemini").human,said(400,badKey,gemini))
        assertEquals(rejection(402,"OpenAI").human,said(429,noCredit,openai))
        // xAI lists 400 for an incorrect key as well.
        val wrongKey="""{"code":"Client specified an invalid argument","error":"Incorrect API key provided: xa***re. You can obtain an API key from https://console.x.ai."}"""
        assertEquals(rejection(401,"Grok").human,said(400,wrongKey,ChatAccount(ModelRoute(ModelHost.GROK),"fixture")))
        assertTrue(assertThrows(RequestIssue::class.java){ModelDirectory(client{400 to badKey}).list(gemini)}.human.contains("Check the key"))
        // Any other 400 or 429 keeps its own meaning.
        assertEquals(rejection(400,"Gemini").human,said(400,"""{"error":{"code":400,"message":"Request contains an invalid argument.","status":"INVALID_ARGUMENT"}}""",gemini))
        assertEquals(rejection(429,"OpenAI").human,said(429,"""{"error":{"message":"Rate limit reached.","type":"requests","code":"rate_limit_exceeded"}}""",openai))
    }
    @Test fun unauthorizedOrTruncatedNeverRetriesElsewhere(){
        val auth=ChatAccount(ModelRoute(ModelHost.OPENAI),"fixture")
        var seen=0
        val http=client{r->
            assertEquals("api.openai.com",r.url.host);seen++
            if(seen==1)401 to """{"error":"fixture"}"""
            else 200 to "data: "+"""{"type":"response.output_text.delta","delta":"Cut"}"""+"\n\n"
        }
        val err=assertThrows(RequestIssue::class.java){Transport(http).receive(prompt,auth){}}
        assertFalse(err.human.contains("fixture"))
        assertEquals(1,seen)
        assertThrows(RequestIssue::class.java){Transport(http).receive(prompt,auth){}}
        assertEquals(2,seen)
    }
}
