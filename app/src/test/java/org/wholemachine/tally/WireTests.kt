package org.wholemachine.tally

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class WireTests {
    private val sample=frame("My original voice.",listOf(Exchange("1","My question","An answer")),"New message")
    private val image=sample.copy(jpeg="aGVsbG8=")
    @Test fun directRoutePreservesOldWire(){
        assertEquals(sample.body(),sample.envelope(ModelRoute()))
        assertEquals(image.body(),image.envelope(ModelRoute()))
        assertEquals(sample.copy(jsonOnly=true).body(),sample.copy(jsonOnly=true).envelope(ModelRoute()))
    }
    @Test fun everyProviderPreservesPromptHistoryAndCurrentImage(){
        val choices=ModelHost.entries.filter{it.offered}.map{when(it){
            ModelHost.CUSTOM->ModelRoute(it,"one","https://site.example/v1")
            ModelHost.AZURE->ModelRoute(it,"deployment","https://site.openai.azure.com")
            else->ModelRoute(it)
        }}
        for(r in choices){
            val raw=image.envelope(r)
            val json=Json.parseToJsonElement(raw).jsonObject
            for(s in listOf(sample.prompt,"My question","An answer",sample.fresh,image.jpeg!!))assertTrue(r.host.name,raw.contains(s))
            assertTrue(raw.indexOf("My question")<raw.indexOf("An answer"))
            val req=ChatAccount(r,"fake-token").post(image)
            assertFalse(req.url.toString().contains("fake-token"))
            val auth=listOf("Authorization","x-api-key","api-key","x-goog-api-key").count{req.header(it)!=null}
            assertEquals(1,auth)
            when(r.protocol){
                Wire.RESPONSES->{assertEquals(JsonPrimitive(false),json["store"]);assertTrue(req.url.encodedPath.endsWith("/responses"))}
                Wire.GEMINI->{assertTrue(req.url.encodedPath.endsWith(":streamGenerateContent"));assertEquals("fake-token",req.header("x-goog-api-key"));assertTrue(raw.contains("inlineData"))}
                Wire.MESSAGES->{assertEquals("fake-token",req.header("x-api-key"));assertTrue(req.url.encodedPath.endsWith("/messages"));assertTrue(raw.contains("image/jpeg"))}
                else->assertTrue(req.url.encodedPath.endsWith("/chat/completions"))
            }
        }
    }
    // A photo letter is dated too (Dateline.kt): the date line goes into the image turn's words on Chat Completions (as
    // Refuseless is built, a host's own Chat format and a strict host's), Responses, Messages and Gemini.
    @Test fun aPhotoLetterCarriesItsDateLine(){
        val line="[Thursday, December 24, 2026, 9:12 PM · your last reply was 5 days ago, on Saturday, December 19]"
        fun turn(r:ModelRoute,f:Frame):JsonArray{
            val root=Json.parseToJsonElement(f.envelope(r)).jsonObject
            return when(r.protocol){
                Wire.RESPONSES->root.getValue("input").jsonArray.last().jsonObject.getValue("content").jsonArray
                Wire.GEMINI->root.getValue("contents").jsonArray.last().jsonObject.getValue("parts").jsonArray
                else->root.getValue("messages").jsonArray.last().jsonObject.getValue("content").jsonArray
            }
        }
        val routes=listOf(ModelRoute(),ModelRoute(ModelHost.DEEPSEEK),ModelRoute(ModelHost.MISTRAL),ModelRoute(ModelHost.OPENAI),
            ModelRoute(ModelHost.CLAUDE),ModelRoute(ModelHost.GEMINI))
        for(r in routes)for((f,words) in listOf(image to line+"\n\nNew message",image.copy(fresh="") to line)){
            val parts=turn(r,f.copy(dateline=line))
            assertEquals(r.host.name,2,parts.size)
            assertEquals(r.host.name,words,parts.first().jsonObject.stringAt("text"))
            assertNull(r.host.name,parts.last().jsonObject.stringAt("text"))
            assertTrue(r.host.name,parts.last().toString().contains(image.jpeg!!))
            // Without a date line the turn is what it was: the letter's words and the picture, or the picture alone.
            val plain=turn(r,f)
            assertEquals(r.host.name,if(f.fresh.isBlank())1 else 2,plain.size)
            if(f.fresh.isNotBlank())assertEquals(r.host.name,"New message",plain.first().jsonObject.stringAt("text"))
        }
    }
    @Test fun modelSpecificOptions(){
        val low=sample.copy(jsonOnly=true,limit=100)
        val o=ModelRoute(ModelHost.OPENAI,effort="max")
        assertTrue(sample.envelope(o).contains("\"effort\":\"max\""))
        assertTrue(low.envelope(o).contains("\"effort\":\"low\""))
        assertTrue(low.envelope(ModelRoute(ModelHost.CLAUDE)).contains("output_config"))
        assertTrue(low.envelope(ModelRoute(ModelHost.GEMINI)).contains("application/json"))
        assertTrue(low.envelope(ModelRoute(ModelHost.DEEPSEEK)).contains("disabled"))
        assertFalse(low.envelope(ModelRoute(ModelHost.CUSTOM,"foo","https://server.example")).contains("reasoning_effort"))
        assertNotNull(ModelRoute(ModelHost.GROK,effort="max").issue())
        // Observed live: OpenAI's JSON mode fails after HTTP 200 unless an input message says json.
        fun field(f:Frame,r:ModelRoute,k:String)=Json.parseToJsonElement(f.envelope(r)).jsonObject.getValue(k)
        assertTrue(field(low,o,"input").toString().contains("json"))
        assertFalse(field(sample,o,"input").toString().contains("json"))
        assertEquals(field(sample,o,"instructions"),field(low,o,"instructions"))
        // Observed live: several listed Refuseless models refuse "off" with HTTP 400. They all offer low.
        val other=ModelRoute(model="glm-5.3-flash-abliterated")
        assertEquals(JsonPrimitive("low"),field(low,other,"reasoning_effort"))
        assertEquals(JsonPrimitive(2048),field(low,other,"max_tokens"))
        assertEquals(JsonPrimitive("off"),field(low,other.copy(effort="off"),"reasoning_effort"))
        assertEquals(JsonPrimitive("off"),field(low,ModelRoute(effort="high"),"reasoning_effort"))
        assertEquals(JsonPrimitive(100),field(low,ModelRoute(effort="high"),"max_tokens"))
        // A reasoning model behind Other counts its thinking in the budget and cannot be told to stop.
        // Its decisions get the room every other wire gives. DeepSeek, with thinking disabled, keeps the short limit.
        for(format in listOf(Wire.CHAT,Wire.RESPONSES,Wire.MESSAGES)){
            val elsewhere=ModelRoute(ModelHost.CUSTOM,"foo","https://server.example",format)
            val budget=if(format==Wire.RESPONSES)"max_output_tokens" else "max_tokens"
            assertEquals(format.name,JsonPrimitive(2048),field(low,elsewhere,budget))
            assertEquals(format.name,JsonPrimitive(8192),field(sample,elsewhere,budget))
        }
        assertEquals(JsonPrimitive(100),field(low,ModelRoute(ModelHost.DEEPSEEK),"max_tokens"))
    }
    private fun run(wire:Wire,vararg lines:String):String {
        val p=ProviderStream(wire)
        val chunks=lines.flatMap{listOf("data: "+it,"")}.mapNotNull(p::line).joinToString("")
        assertEquals(chunks,p.finish())
        return chunks
    }
    @Test fun responsesEmitVisibleTextOnce(){
        assertEquals("Good day",run(Wire.RESPONSES,
            """{"type":"response.reasoning_text.delta","delta":"private"}""",
            """{"type":"response.output_text.delta","delta":"Good "}""",
            """{"type":"response.output_text.delta","delta":"day"}""",
            """{"type":"response.completed","response":{"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"Good day"}]}]}}"""))
        assertEquals("Only",run(Wire.RESPONSES,"""{"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"Only"}]}]}"""))
        assertThrows(RequestIssue::class.java){run(Wire.RESPONSES,"""{"type":"response.incomplete"}""")}
    }
    // Shapes recorded from the live services: Refuseless and DeepSeek chunks, OpenAI events with event: lines.
    @Test fun recordedStreams(){
        assertEquals("The lake rests.",run(Wire.CHAT,
            """{"id":"c1","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"role":"assistant","content":""},"logprobs":null,"finish_reason":null}]}""",
            """{"id":"c1","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"reasoning_content":"We","reasoning":"We"},"logprobs":null,"finish_reason":null}]}""",
            """{"id":"c1","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"content":"The lake","reasoning_content":" only.","reasoning":" only."},"logprobs":null,"finish_reason":null}]}""",
            """{"id":"c1","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"content":null,"reasoning_content":"x"},"logprobs":null,"finish_reason":null}]}""",
            """{"id":"c1","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"content":" rests."},"logprobs":null,"finish_reason":"stop"}]}""",
            """{"id":"c1","object":"chat.completion.chunk","choices":[],"usage":{"prompt_tokens":106,"completion_tokens":62,"total_tokens":168}}""",
            "[DONE]"))
        val open=ProviderStream(Wire.RESPONSES)
        val text=listOf(
            "response.created" to """{"type":"response.created","sequence_number":0,"response":{"id":"resp_1","object":"response","status":"in_progress","error":null,"output":[]}}""",
            "response.output_item.added" to """{"type":"response.output_item.added","sequence_number":2,"output_index":0,"item":{"type":"reasoning","id":"rs_1","summary":[]}}""",
            "response.output_text.delta" to """{"type":"response.output_text.delta","sequence_number":5,"item_id":"msg_1","output_index":1,"content_index":0,"delta":"At dusk,","logprobs":[]}""",
            "response.output_text.delta" to """{"type":"response.output_text.delta","sequence_number":6,"item_id":"msg_1","output_index":1,"content_index":0,"delta":" the lake.","logprobs":[]}""",
            "response.output_item.done" to """{"type":"response.output_item.done","sequence_number":9,"output_index":1,"item":{"type":"message","id":"msg_1","role":"assistant","status":"completed","content":[{"type":"output_text","text":"At dusk, the lake."}]}}""",
            "response.completed" to """{"type":"response.completed","sequence_number":10,"response":{"id":"resp_1","object":"response","status":"completed","error":null,"output":[{"type":"message","content":[{"type":"output_text","text":"At dusk, the lake."}]}]}}"""
        ).flatMap{(e,d)->listOf("event: "+e,"data: "+d,"")}.mapNotNull(open::line).joinToString("")
        assertEquals("At dusk, the lake.",text)
        assertEquals(text,open.finish())
        val rejected=ProviderStream(Wire.RESPONSES)
        assertThrows(RequestIssue::class.java){
            listOf("event: error","data: "+"""{"type":"error","error":{"message":"Response input messages must contain the word 'json' in some form to use 'text.format' of type 'json_object'.","type":"invalid_request_error","param":"input","code":null}}""","").forEach{rejected.line(it)}
        }
    }
    @Test fun anthropicEvents(){
        assertEquals("Hi!",run(Wire.MESSAGES,
            """{"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"private"}}""",
            """{"type":"content_block_start","content_block":{"type":"text","text":"Hi"}}""",
            """{"type":"content_block_delta","delta":{"type":"text_delta","text":"!"}}""",
            """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}""",
            """{"type":"message_stop"}"""))
        assertThrows(RequestIssue::class.java){run(Wire.MESSAGES,"""{"type":"message_delta","delta":{"stop_reason":"max_tokens"}}""")}
        // A refusal can stop a reply after part of it has streamed. The part is never returned as the letter.
        val cut=ProviderStream(Wire.MESSAGES)
        val shown=listOf("""{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Dear friend, the"}}""")
            .flatMap{listOf("data: "+it,"")}.mapNotNull(cut::line).joinToString("")
        assertEquals("Dear friend, the",shown)
        val refused=assertThrows(RequestIssue::class.java){
            listOf("""{"type":"message_delta","delta":{"stop_reason":"refusal","stop_sequence":null},"usage":{"output_tokens":5}}""",
                """{"type":"message_stop"}""").flatMap{listOf("data: "+it,"")}.forEach{cut.line(it)}
            cut.finish()
        }
        assertTrue(refused.human,refused.human.contains("declined"))
        assertThrows(RequestIssue::class.java){
            ProviderStream(Wire.MESSAGES).consume("""{"type":"message","stop_reason":"refusal","content":[{"type":"text","text":"Dear friend, the"}]}""")
        }
        assertEquals("Whole",ProviderStream(Wire.MESSAGES).consume("""{"type":"message","stop_reason":"end_turn","content":[{"type":"text","text":"Whole"}]}"""))
    }
    @Test fun geminiParts(){
        assertEquals("Hello",run(Wire.GEMINI,
            """{"candidates":[{"content":{"parts":[{"thought":true,"text":"private"},{"text":"Hel"}]}}]}""",
            """{"candidates":[{"content":{"parts":[{"text":"lo"}]},"finishReason":"STOP"}]}"""))
        assertThrows(RequestIssue::class.java){run(Wire.GEMINI,"""{"candidates":[{"finishReason":"MAX_TOKENS"}]}""")}
    }
    @Test fun modelDiscovery(){
        val models=modelPage("""{"models":[{"name":"models/gemini-4-carbon","supportedGenerationMethods":["generateContent"]},{"name":"models/other","supportedGenerationMethods":["embedContent"]}],"nextPageToken":"next"}""",Wire.GEMINI)
        assertEquals(listOf("gemini-4-carbon"),models.models);assertEquals("next",models.next)
        assertEquals("last",modelPage("""{"data":[{"id":"sample"}],"has_more":true,"last_id":"last"}""",Wire.MESSAGES).next)
        val open=modelPage("""{"data":[{"id":"audio-test"},{"id":"gpt-6-luna"},{"id":"gpt-6.3-astra"},{"id":"gpt-6-luna"}]}""",Wire.RESPONSES)
        assertEquals(2,open.models.size)
        assertEquals("gpt-6.3-astra",recommended(ModelHost.OPENAI,open.models))
        assertNull(recommended(ModelHost.CUSTOM,open.models))
    }
}
