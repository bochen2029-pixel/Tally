package org.wholemachine.tally

import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

// Every common provider from a pasted key. Fake keys only, built by concatenation.
class KeyTests {
    private val tail="0123456789abcdef".repeat(4)
    private fun fake(prefix:String)=prefix+tail
    private val newHosts=listOf(ModelHost.OPENROUTER,ModelHost.GROQ,ModelHost.MISTRAL,ModelHost.TOGETHER,
        ModelHost.PERPLEXITY,ModelHost.FIREWORKS,ModelHost.CEREBRAS,ModelHost.HUGGINGFACE)

    @Test fun everyVerifiedPrefixProposesItsHost(){
        val table=listOf("sk-ant-"+"api03-" to ModelHost.CLAUDE,"sk-or-"+"v1-" to ModelHost.OPENROUTER,
            "sk-proj-" to ModelHost.OPENAI,"sk-svcacct-" to ModelHost.OPENAI,"xai-" to ModelHost.GROK,
            "AIza" to ModelHost.GEMINI,"AQ." to ModelHost.GEMINI,"abl_" to ModelHost.REFUSELESS,
            "gsk_" to ModelHost.GROQ,"tgp_v1_" to ModelHost.TOGETHER,"pplx-" to ModelHost.PERPLEXITY,
            "fw_" to ModelHost.FIREWORKS,"csk-" to ModelHost.CEREBRAS,"hf_" to ModelHost.HUGGINGFACE)
        for((prefix,host) in table){
            assertEquals(prefix,host,hintFor(fake(prefix)))
            assertEquals(prefix,listOf(host),candidatesFor(fake(prefix)))
            assertNull(prefix,notAnApiKey(fake(prefix),host))
        }
        // Every new host but Mistral, whose keys carry no prefix, is recognized.
        assertEquals(newHosts.toSet()-ModelHost.MISTRAL,table.map{it.second}.filter{it in newHosts}.toSet())
        // OpenAI's older user keys carry a fixed marker. DeepSeek's hex keys cannot.
        assertEquals(ModelHost.OPENAI,hintFor("sk-"+"abc123"+"T3BlbkFJ"+"xyz789"))
    }

    @Test fun sharedFormatsOfferAShortListAndNeverGuess(){
        val bare="sk-"+"0123456789abcdef0123456789abcdef"
        assertNull(hintFor(bare))
        assertEquals(listOf(ModelHost.DEEPSEEK,ModelHost.OPENAI,ModelHost.CUSTOM),candidatesFor(bare))
        val plain="AbCdEfGh12345678"+"AbCdEfGh12345678"
        assertNull(hintFor(plain))
        assertEquals(listOf(ModelHost.MISTRAL,ModelHost.TOGETHER,ModelHost.AZURE,ModelHost.CUSTOM),candidatesFor(plain))
        assertTrue(candidatesFor("").isEmpty())
        assertTrue(candidatesFor("two words").isEmpty())
    }

    @Test fun signInTokensAndAdminKeysAreNotApiKeys(){
        for(prefix in listOf("sk-ant-"+"oat01-","sk-ant-"+"ort01-","sk-ant-"+"sid01-","sk-ant-"+"usr01-","sk-ant-"+"admin01-","sk-"+"admin-",
            "ya29.","1//0","sess-","hf_"+"oauth_","tgo_"+"v1_","gh"+"p_","gh"+"o_","gh"+"s_","github_"+"pat_")){
            val token=fake(prefix)
            val note=notAnApiKey(token,ModelHost.OPENAI)
            assertNotNull(prefix,note)
            assertTrue(prefix,note!!.startsWith("This is a") && note.contains("Tally needs"))
            assertNull(prefix,hintFor(token))
            assertTrue(prefix,candidatesFor(token).isEmpty())
            // There is no way to use one, Other included.
            assertNotNull(prefix,notAnApiKey(token,ModelHost.CUSTOM))
        }
        assertEquals("This is a sign-in token, not an API key. Tally needs an API key from platform.claude.com/keys/api-keys.",
            notAnApiKey(fake("sk-ant-"+"oat01-"),ModelHost.CLAUDE))
        assertTrue(notAnApiKey(fake("ya29."),ModelHost.GEMINI)!!.endsWith("aistudio.google.com/apikey."))
        // A JSON Web Token (a ChatGPT session, say) is refused by every named provider. Only Other can take one.
        val jwt="eyJ"+"hbGciOiJSUzI1NiJ9"+"."+"eyJzdWIiOiIxIn0"+"."+"c2lnbmF0dXJl"
        assertNotNull(notAnApiKey(jwt,ModelHost.OPENAI))
        assertNull(notAnApiKey(jwt,ModelHost.CUSTOM))
        assertNull(hintFor(jwt))
    }

    private val letter=frame("You are Tally.",listOf(Exchange("1","Earlier question","Earlier answer")),"A new letter")
    private val decision=Frame("Decide when to answer.",emptyList(),"""{"messages":["hi"]}""",0,limit=100,jsonOnly=true)
    private fun body(f:Frame,r:ModelRoute)=Json.parseToJsonElement(f.envelope(r)).jsonObject

    @Test fun eachNewHostGetsItsDocumentedRequest(){
        val chat=mapOf(ModelHost.OPENROUTER to "https://openrouter.ai/api/v1/chat/completions",
            ModelHost.GROQ to "https://api.groq.com/openai/v1/chat/completions",
            ModelHost.MISTRAL to "https://api.mistral.ai/v1/chat/completions",
            ModelHost.TOGETHER to "https://api.together.ai/v1/chat/completions",
            ModelHost.PERPLEXITY to "https://api.perplexity.ai/orchestrator/v1/chat/completions",
            ModelHost.FIREWORKS to "https://api.fireworks.ai/inference/v1/chat/completions",
            ModelHost.CEREBRAS to "https://api.cerebras.ai/v1/chat/completions",
            ModelHost.HUGGINGFACE to "https://router.huggingface.co/v1/chat/completions")
        assertEquals(newHosts.toSet(),chat.keys)
        val jsonMode=setOf(ModelHost.OPENROUTER,ModelHost.MISTRAL,ModelHost.PERPLEXITY,ModelHost.CEREBRAS)
        for((host,url) in chat){
            val r=ModelRoute(host)
            assertNull(host.name,r.issue())
            assertEquals(Wire.CHAT,r.protocol)
            val key=fake("key-")
            val sent=ChatAccount(r,key).post(letter)
            assertEquals(url,sent.url.toString())
            assertEquals("Bearer "+key,sent.header("Authorization"))
            assertEquals("text/event-stream",sent.header("Accept"))
            val budget=if(host==ModelHost.GROQ)"max_completion_tokens" else "max_tokens"
            val b=body(letter,r)
            assertEquals(JsonPrimitive(host.suggested),b["model"])
            assertEquals(JsonPrimitive(true),b["stream"])
            assertEquals(JsonPrimitive(8192),b[budget])
            // Nothing a strict host would refuse: no stream_options, no reasoning field, no logprobs.
            assertEquals(host.name,setOf("model","stream","messages",budget),b.keys)
            val turns=b.getValue("messages").jsonArray.map{it.jsonObject}
            assertEquals(listOf("system","user","assistant","user"),turns.map{it.stringAt("role")})
            assertEquals("A new letter",turns.last().stringAt("content"))
            // A decision arrives whole, asks for JSON in the prompt, and uses JSON mode only where every model has it.
            val asked=ChatAccount(r,key).post(decision)
            assertEquals("application/json",asked.header("Accept"))
            val d=body(decision,r)
            assertEquals(JsonPrimitive(false),d["stream"])
            assertEquals(JsonPrimitive(2048),d[budget])
            assertTrue(d.getValue("messages").jsonArray.first().jsonObject.stringAt("content")!!.endsWith(JSON_NOTE))
            assertEquals(host.name,host in jsonMode,d.containsKey("response_format"))
            if(host in jsonMode)assertEquals("json_object",d.getValue("response_format").jsonObject.stringAt("type"))
            val allowed=setOf("model","stream","messages",budget,"response_format")+(if(host==ModelHost.OPENROUTER)setOf("reasoning") else emptySet())
            assertTrue(host.name+" "+d.keys,allowed.containsAll(d.keys))
            // Photos as an image_url part with a base64 JPEG data URI.
            val photo=body(letter.copy(jpeg="aGVsbG8="),r).getValue("messages").jsonArray.last().jsonObject.getValue("content").jsonArray
            assertEquals("data:image/jpeg;base64,aGVsbG8=",photo.last().jsonObject.getValue("image_url").jsonObject.stringAt("url"))
        }
    }

    @Test fun onlyOpenRouterIsToldHowHardToThink(){
        val high=ModelRoute(ModelHost.OPENROUTER,effort="high")
        assertNull(high.issue())
        assertEquals("high",body(letter,high).getValue("reasoning").jsonObject.stringAt("effort"))
        assertEquals("low",body(decision,high).getValue("reasoning").jsonObject.stringAt("effort"))
        assertFalse(body(letter,ModelRoute(ModelHost.OPENROUTER)).containsKey("reasoning"))
        for(host in newHosts-ModelHost.OPENROUTER){
            assertEquals(listOf("auto"),ModelRoute(host).modes())
            assertNotNull(ModelRoute(host,effort="high").issue())
        }
        // The older hosts keep their bodies.
        assertEquals(letter.body(),letter.envelope(ModelRoute()))
        assertTrue(body(decision,ModelRoute(ModelHost.DEEPSEEK)).containsKey("thinking"))
    }

    private fun run(vararg chunks:String,jsonOnly:Boolean=false):Pair<String,String>{
        val p=ProviderStream(Wire.CHAT,jsonOnly)
        val shown=chunks.flatMap{listOf("data: "+it,"")}.mapNotNull(p::line).joinToString("")
        return shown to p.finish()
    }
    private fun delta(text:String,reason:String?=null)=buildJsonObject{putJsonArray("choices"){addJsonObject{
        putJsonObject("delta"){put("content",text)}
        if(reason!=null)put("finish_reason",reason)
    }}}.toString()

    @Test fun thinkingNeverReachesTheLetter(){
        val (shown,text)=run(delta("<thi"),delta("nk>Plan the reply. </th"),delta("ink>\n\nDear friend,"),delta(" the lake.","stop"),"[DONE]")
        assertEquals("Dear friend, the lake.",shown)
        assertEquals(shown,text)
        // A host that put the opening tag in the prompt sends only the closing one.
        assertEquals("Hello.",run(delta("Planning.</think>"),delta("Hello.","stop")).second)
        // Reasoning fields are never read.
        assertEquals("Yes.",run("""{"choices":[{"delta":{"reasoning":"private","reasoning_content":"private","reasoning_details":[]}}]}""",delta("Yes.","stop")).second)
        // A reply that never left its thinking is no letter.
        assertThrows(RequestIssue::class.java){run(delta("<think>still thinking"),delta("","stop"))}
        // An ordinary letter passes untouched, even one that opens with a bracket.
        assertEquals("<3 See you.",run(delta("<3 See"),delta(" you.","stop")).second)
    }

    @Test fun hostsEndRepliesTheirOwnWay(){
        assertEquals("Done.",run(delta("Done.","eos")).second)
        assertTrue(assertThrows(RequestIssue::class.java){run(delta("Cut"),delta("","model_length"))}.human.contains("limit"))
        // OpenRouter reports a failure after streaming started as an error event.
        assertThrows(RequestIssue::class.java){run(delta("Part"),
            """{"error":{"code":502,"message":"Provider disconnected"},"choices":[{"delta":{"content":""},"finish_reason":"error"}]}""")}
        // A usage chunk carries no choices and no text.
        assertEquals("Hi.",run(delta("Hi.","stop"),"""{"choices":[],"usage":{"prompt_tokens":3,"completion_tokens":2}}""","[DONE]").second)
    }

    @Test fun decisionsAreReadLeniently(){
        val p=ProviderStream(Wire.CHAT,true)
        p.consume("""{"choices":[{"message":{"role":"assistant","content":"Sure. Here it is:\n```json\n{\"action\":\"wait\",\"seconds\":20}\n```","reasoning_content":"private"},"finish_reason":"stop"}]}""")
        assertEquals("""{"action":"wait","seconds":20}""",p.finish())
        assertEquals("""{"a":"} {"}""",jsonPart("""Note {"a":"} {"} trailing"""))
        assertEquals("no json here",jsonPart("no json here"))
        assertEquals(" {\"ok\":true} ",jsonPart(" {\"ok\":true} "))
        // Thinking first, then a fenced object.
        assertEquals("""{"action":"reply"}""",run(delta("<think>a</think>```json\n{\"action\":\"reply\"}\n```","stop"),jsonOnly=true).second)
    }

    @Test fun modelListsFromEachHost(){
        val or=modelPage("""{"data":[{"id":"~deepseek/deepseek-flash-latest","architecture":{"output_modalities":["text"]}},{"id":"google/lyria-4","architecture":{"output_modalities":["text","audio"]}},{"id":"openai/gpt-image-2","architecture":{"output_modalities":["image","text"]}}]}""",Wire.CHAT,ModelHost.OPENROUTER)
        assertEquals(listOf("~deepseek/deepseek-flash-latest"),or.models)
        val groq=modelPage("""{"object":"list","data":[{"id":"openai/gpt-oss-120b","active":true},{"id":"whisper-large-v3","active":true},{"id":"meta-llama/llama-prompt-guard-2-22m","active":true},{"id":"retired-model","active":false}]}""",Wire.CHAT,ModelHost.GROQ)
        assertEquals(listOf("openai/gpt-oss-120b"),groq.models)
        val mistral=modelPage("""{"object":"list","data":[{"id":"mistral-large-4-0","type":"base","capabilities":{"completion_chat":true},"aliases":["mistral-large-latest"]},{"id":"mistral-embed","capabilities":{"completion_chat":false,"embedding":true}},{"id":"mistral-ocr-latest","capabilities":{"ocr":true}}]}""",Wire.CHAT,ModelHost.MISTRAL)
        assertEquals(listOf("mistral-large-4-0","mistral-large-latest"),mistral.models)
        val together=modelPage("""[{"id":"moonshotai/Kimi-K3.1-Pro","type":"chat"},{"id":"hexgrad/Kokoro-82M","type":"audio"},{"id":"BAAI/bge-large","type":"embedding"}]""",Wire.CHAT,ModelHost.TOGETHER)
        assertEquals(listOf("moonshotai/Kimi-K3.1-Pro"),together.models)
        assertEquals(listOf("perplexity/deepseek-v4.1-flash","gpt-oss-120b"),modelPage("""{"object":"list","data":[{"id":"perplexity/deepseek-v4.1-flash","object":"model","created":1,"owned_by":"perplexity","pricing":{}},{"id":"gpt-oss-120b","object":"model","created":0,"owned_by":"OpenAI"}]}""",Wire.CHAT).models)
        val fw=modelPage("""{"models":[{"name":"accounts/fireworks/models/glm-5p3-flash","kind":"HF_BASE_MODEL","supportsServerless":true},{"name":"accounts/fireworks/models/big-dedicated","kind":"HF_BASE_MODEL"},{"name":"accounts/fireworks/models/nomic-text","kind":"EMBEDDING_MODEL","supportsServerless":true}],"nextPageToken":"p2"}""",Wire.CHAT,ModelHost.FIREWORKS)
        assertEquals(listOf("accounts/fireworks/models/glm-5p3-flash"),fw.models)
        assertEquals("p2",fw.next)
        val hf=modelPage("""{"object":"list","data":[{"id":"deepseek-ai/DeepSeek-V4.1-Flash","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]},"providers":[{"provider":"novita","status":"live"}]},{"id":"someone/Gone","providers":[{"provider":"b","status":"error"}]}]}""",Wire.CHAT,ModelHost.HUGGINGFACE)
        assertEquals(listOf("deepseek-ai/DeepSeek-V4.1-Flash"),hf.models)
    }

    @Test fun theChooserKeepsAModelThatExists(){
        val ids=listOf("~anthropic/claude-sonnet-latest","z-ai/glm-5.3")
        val suggestion=ModelHost.OPENROUTER.suggested
        assertEquals("~anthropic/claude-sonnet-latest",chooseModel(ModelHost.OPENROUTER,ids,suggestion))
        assertEquals(suggestion,chooseModel(ModelHost.OPENROUTER,ids+suggestion,suggestion))
        assertEquals("z-ai/glm-5.3",chooseModel(ModelHost.OPENROUTER,ids,"z-ai/glm-5.3"))
        // Nothing Tally knows by name: a general model of a known family, never a coder.
        assertEquals("deepseek-r9",chooseModel(ModelHost.GROQ,listOf("allam-2-7b","deepseek-r9","qwen-coder-1"),ModelHost.GROQ.suggested))
        assertEquals("allam-2-7b",chooseModel(ModelHost.GROQ,listOf("allam-2-7b"),"none"))
        assertNull(chooseModel(ModelHost.GROQ,emptyList(),"none"))
        for(host in newHosts)assertTrue(host.name,ModelRoute(host).issue()==null && host.picksModel)
        assertFalse(ModelHost.REFUSELESS.picksModel || ModelHost.AZURE.picksModel || ModelHost.CUSTOM.picksModel)
    }

    private fun client(answer:(Request)->Pair<Int,String>)=OkHttpClient.Builder().addInterceptor{chain->
        val r=chain.request()
        val (code,text)=answer(r)
        Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
            .body(text.toResponseBody("application/json".toMediaType())).build()
    }.build()

    @Test fun oneListingChoosesTheModel(){
        val key=fake("sk-or-"+"v1-")
        val r=ModelRoute(ModelHost.OPENROUTER,effort="high")
        val seen=mutableListOf<String>()
        val ok=ModelDirectory(client{req->
            seen+=req.method+" "+req.url
            assertEquals("Bearer "+key,req.header("Authorization"))
            200 to """{"data":[{"id":"~anthropic/claude-sonnet-latest","architecture":{"output_modalities":["text"]}},{"id":"openai/text-embedding-9"}]}"""
        }).settle(ChatAccount(r,key))
        assertEquals(listOf("GET https://openrouter.ai/api/v1/models"),seen)
        assertTrue(ok.confirmed)
        assertEquals(ModelRoute(ModelHost.OPENROUTER,"~anthropic/claude-sonnet-latest"),ok.route)
        assertTrue(ok.note.contains("~anthropic/claude-sonnet-latest"))
        // Without a list the suggestion stays, and the owner is told it couldn't be confirmed.
        val failed=ModelDirectory(client{401 to """{"error":{"message":"No auth credentials found","code":401}}"""}).settle(ChatAccount(r,key))
        assertFalse(failed.confirmed)
        assertEquals(ModelRoute(ModelHost.OPENROUTER),failed.route)
        assertTrue(failed.note,failed.note.contains("couldn’t confirm") && failed.note.contains("Check the key"))
    }

    @Test fun fireworksListsItsServerlessCatalog(){
        val key=fake("fw_")
        val pages=mutableListOf<HttpUrl>()
        val ids=ModelDirectory(client{req->
            pages+=req.url
            assertEquals("Bearer "+key,req.header("Authorization"))
            if(req.url.queryParameter("pageToken")==null)200 to """{"models":[{"name":"accounts/fireworks/models/kimi-k3p1-pro","supportsServerless":true}],"nextPageToken":"next"}"""
            else 200 to """{"models":[{"name":"accounts/fireworks/models/glm-5p3-flash","supportsServerless":true}]}"""
        }).list(ChatAccount(ModelRoute(ModelHost.FIREWORKS),key))
        assertEquals(2,pages.size)
        assertEquals("api.fireworks.ai",pages.first().host)
        assertEquals("/v1/accounts/fireworks/models",pages.first().encodedPath)
        assertEquals("200",pages.first().queryParameter("pageSize"))
        assertEquals("next",pages.last().queryParameter("pageToken"))
        assertEquals(listOf("accounts/fireworks/models/glm-5p3-flash","accounts/fireworks/models/kimi-k3p1-pro"),ids)
    }

    @Test fun aDecisionAndALetterThroughTransport(){
        val r=ModelRoute(ModelHost.GROQ)
        val key=fake("gsk_")
        val http=client{req->
            val b=Buffer()
            req.body!!.writeTo(b)
            val sent=Json.parseToJsonElement(b.readUtf8()).jsonObject
            if(sent["stream"]==JsonPrimitive(false))
                200 to """{"choices":[{"message":{"content":"<think>hmm</think>\n```json\n{\"action\":\"reply\"}\n```","reasoning":"private"},"finish_reason":"stop"}]}"""
            else 200 to "data: "+delta("Still here.")+"\n\ndata: "+"""{"choices":[{"delta":{"reasoning":"private"},"finish_reason":"stop"}],"x_groq":{"usage":{"total_tokens":9}}}"""+"\n\ndata: [DONE]\n\n"
        }
        assertEquals("""{"action":"reply"}""",Transport(http).receive(decision,ChatAccount(r,key)){})
        val parts=StringBuilder()
        assertEquals("Still here.",Transport(http).receive(letter,ChatAccount(r,key)){parts.append(it)})
        assertEquals("Still here.",parts.toString())
    }

    @Test fun usageNamesEachHostAndCountsDecisions(){
        for((host,name) in listOf("openrouter.ai" to "OpenRouter","api.groq.com" to "Groq","api.mistral.ai" to "Mistral",
            "api.together.ai" to "Together AI","api.perplexity.ai" to "Perplexity","api.fireworks.ai" to "Fireworks AI",
            "api.cerebras.ai" to "Cerebras","router.huggingface.co" to "Hugging Face"))
            assertEquals(name to true,usageService(host,"/v1/chat/completions"))
        for(host in newHosts){
            val account=ChatAccount(ModelRoute(host),"fixture")
            assertEquals(host.name,"decisions",usageKind(account.post(decision),true))
            assertEquals(host.name,"letters",usageKind(account.post(letter),true))
        }
    }
}
