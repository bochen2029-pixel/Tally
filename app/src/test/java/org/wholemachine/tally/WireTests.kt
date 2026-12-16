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
        val choices=ModelHost.entries.map{when(it){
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
    @Test fun anthropicEvents(){
        assertEquals("Hi!",run(Wire.MESSAGES,
            """{"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"private"}}""",
            """{"type":"content_block_start","content_block":{"type":"text","text":"Hi"}}""",
            """{"type":"content_block_delta","delta":{"type":"text_delta","text":"!"}}""",
            """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}""",
            """{"type":"message_stop"}"""))
        assertThrows(RequestIssue::class.java){run(Wire.MESSAGES,"""{"type":"message_delta","delta":{"stop_reason":"max_tokens"}}""")}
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
