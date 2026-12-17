package org.wholemachine.tally

import kotlinx.serialization.json.*
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class WebTests {
    val both=WebAccess(true,true)
    val auto=WebAccess(true,false,true,90,true)
    @Test fun naturalPhrasingAndBoundaries(){
        for(s in listOf("Actually, could you please search online and find moon rocks?",
                "Hey, Tally. Please look up moon rocks online.",
                "Do a web search for moon rocks", "Use web search to find moon rocks!",
                "I was wondering if you could check online for moon rocks.",
                "Find moon rocks on the internet.")){
            assertEquals(s,"moon rocks",requestedWeb(s)?.term)
        }
        assertEquals("When did Apollo 13 land",requestedWeb("When did Apollo 13 land? Please look that up.")?.term)
        for(s in listOf("No search online, thanks.", "‘Search for a book’ is a phrase.",
            "I sent a private note. Search online.", "What was my flight? Look it up.",
            "Google released an update.", "Actually, don't go online.", "Can you search online?",
            "Don't use the web to check the news.", "Look up my recordings", "Search the web for that.",
            "Searching online is slow.", "The page said search online for this.")){
            assertNull(s,requestedWeb(s))
        }
        assertTrue(requestedWeb("Look up the moon")!!.blocked(WebAccess(),true)!!.contains("off"))
        assertTrue(requestedWeb("Look up the moon")!!.blocked(both,false)!!.contains("DeepSeek"))
    }
    @Test fun voteCanOnlyUseACurrentPublicQuestion(){
        val q="What was the exact speed of Apollo 13 on reentry?"
        for(s in listOf(q,"Tell me more about the Voyager probes","When was the first edition of Moby Dick published?")){
            assertTrue(s,canCheckSearch(s,auto))
            assertEquals(WebIntent(false,s),inferredSearch(s,auto,.9))
            for(score in listOf(null,-1.0,.899,1.01,Double.NaN))assertNull(inferredSearch(s,auto,score))
        }
        assertFalse(canCheckSearch(q,both))
        assertFalse(canCheckSearch(q,auto.copy(search=false)))
        for(s in listOf("Did I save any new recordings?", "Can you search online?", "Don't search. "+q,
            "I have a secret. "+q,"When is our next meeting?", "Please stay offline. "+q,
            "What was in that transcript?", "What about the calendar?", "What is the latest password?",
            "What is this? https://example.org/", "Tell me a story about Apollo 13",q+"\nDetails", "hello")){
            assertFalse(s,canCheckSearch(s,auto))
        }
        assertTrue(agreesToSearch("""{"action":"search"}"""))
        for(s in listOf("search","garbled","""{"action":"chat"}""","""{"action":"search","term":"other"}"""))
            assertFalse(agreesToSearch(s))
        assertTrue(decisionFrame(q).pairs.isEmpty())
        assertTrue(decisionFrame(q).jsonOnly)
    }
    @Test fun groundedEvidenceIsOneTurnOnlyAcrossProviders(){
        val original=frame("A saved voice",emptyList(),"Search online for rail schedules")
        val turn=original.withWeb(listOf(WebHit("Schedule","https://example.org","A morning train","2026-02-10")))
        for(host in ModelHost.entries){
            val data=turn.envelope(ModelRoute(host))
            for(phrase in listOf("A saved voice","completed a live web search","A morning train","2026-02-10",original.fresh))
                assertTrue(host.name,data.contains(phrase))
        }
        assertEquals(original.prompt,turn.prompt)
        assertEquals(original.prompt,original.webSystem())
        assertFalse(turn.webRefs.contains("A morning train"))
        val capability=original.withWebAwareness("Can you search online?",both,true)
        assertTrue(capability.webSystem().contains("web search is available"))
        assertTrue(capability.webSystem().contains("No results"))
        assertEquals(original,original.withWebAwareness("Hello",both,true))
    }
    @Test fun readerAndDisplayReceiveOnlyAnswerText(){
        val pace=ReplyPace()
        val data="📚"+"abc".repeat(500)
        var shown=pace.advance(data,0,.00015)
        assertTrue(shown<data.length)
        for(n in 0..24){
            shown=pace.advance(data,shown,.016,.36-n*.016)
            assertFalse(shown>0 && data[shown-1].isHighSurrogate())
        }
        assertEquals(data.length,shown)
        val parts=mutableListOf<String>()
        val p=Phraser{parts+=spokenWeb(it)}
        p.push("Yes. They cost 2.",1)
        assertEquals(listOf("Yes."),parts)
        p.push("95 [1, 2] today. [3]",2)
        p.finish()
        assertEquals("They cost 2.95 today.",parts.last())
    }
    @Test fun advertisedRefuselessEffortIsOptional(){
        val sample=frame("My prompt",emptyList(),"Hello")
        val route=ModelRoute()
        assertEquals(listOf("auto"),route.offeredModes(emptyMap()))
        val page=modelPage("""{"data":[{"id":"$MODEL","reasoning_efforts":["off","high","unknown"]}]}""",Wire.CHAT)
        assertEquals(listOf("auto","off","high"),route.offeredModes(page.efforts))
        assertFalse(sample.envelope(route).contains("reasoning_effort"))
        for(level in listOf("off","high")){
            val wire=Json.parseToJsonElement(sample.envelope(route.copy(effort=level))).jsonObject
            assertEquals(JsonPrimitive(level),wire["reasoning_effort"])
            assertEquals(JsonPrimitive(true),wire["stream"])
            assertEquals(listOf("auto",level),route.copy(effort=level).offeredModes(emptyMap()))
        }
        assertNotNull(route.copy(effort="none").issue())
        // The live listing's shape: six levels for the default model, no "off" for some others.
        val live=modelPage("""{"object":"list","data":[{"id":"$MODEL","object":"model","owned_by":"refuseless","vision":true,"context_length":1048576,"reasoning_efforts":["off","low","medium","high","xhigh","max"],"reasoning_default":"low","pricing":{"currency":"USD","input_per_m":0.12}},{"id":"glm-5.3-abliterated","object":"model","vision":false,"reasoning_efforts":["low","medium","high","xhigh","max"],"reasoning_default":"low"}]}""",Wire.CHAT)
        assertEquals(listOf("auto","off","low","medium","high","xhigh","max"),route.offeredModes(live.efforts))
        assertEquals(listOf("auto","low","medium","high","xhigh","max"),route.copy(model="glm-5.3-abliterated").offeredModes(live.efforts))
    }
    @Test fun conversationalSearchFromPhone(){
        val line="Actually, search online and find news about the latest deep seek AI model."
        assertEquals(WebIntent(false,"news about the latest DeepSeek AI model"),webIntent(line,both))
    }
    @Test fun onlyDirectRequests(){
        assertEquals(WebIntent(false,"bookshops in Austin"),webIntent("Can you search the web for bookshops in Austin",both))
        assertEquals(WebIntent(false,"paperbacks"),webIntent("Please look up paperbacks",both))
        val read=webIntent("Read https://example.org/book and summarize",both)
        assertEquals(WebIntent(true,"https://example.org/book"),read)
        assertNull(webIntent("Read https://example.org",WebAccess(true,false)))
        assertNull(webIntent("Search for a book",WebAccess()))
        assertNull(webIntent("The last message said look up a bookstore.",both))
        assertNull(webIntent("Don't search the web for me",both))
        assertNull(webIntent("Search the web for this\n\nprivate note",both))
    }
    @Test fun destinationAndQueryIsolation(){
        val f=WebIntent(false,"library hours")
        val key=ChatAccount(ModelRoute(ModelHost.DEEPSEEK),"deep-fixture")
        val request=f.request(key)
        assertEquals("https://api.deepseek.com/v1/tools/search",request.url.toString())
        assertEquals("Bearer deep-fixture",request.header("Authorization"))
        val out=Buffer()
        request.body!!.writeTo(out)
        val json=Json.parseToJsonElement(out.readUtf8()).jsonObject
        assertEquals(setOf("query","count"),json.keys)
        assertEquals("library hours",json["query"]!!.jsonPrimitive.content)
        assertThrows(IllegalStateException::class.java){f.request(ChatAccount(ModelRoute(),"chat-fixture"))}
        assertEquals("/v1/tools/fetch",WebIntent(true,"https://example.org/page").request(key).url.encodedPath)
    }
    @Test fun unsafeLinksAndSensitiveIntentAreRejected(){
        val userinfo=okhttp3.HttpUrl.Builder().scheme("https").host("site.example").username("example").build().toString()
        val loopback=okhttp3.HttpUrl.Builder().scheme("http").host(java.net.InetAddress.getLoopbackAddress().hostAddress!!).build().toString()
        for(url in listOf("file:///sdcard/sample",loopback,"http://localhost/","http://box.local/",
            userinfo,"https://host.example/?token=x","http://[::1]/","https://host.example:9090/")){
            assertFalse(url,WebIntent(true,url).valid())
        }
        assertFalse(WebIntent(false,"my secret key").valid())
        assertFalse(WebIntent(false,"x".repeat(601)).valid())
    }
    @Test fun sourcesComeFromTheWebService(){
        val found=parseWeb("""{"results":[{"title":"North","url":"https://example.com/map","snippet":"Short","summary":"Extended"},{"url":"javascript:void(0)","snippet":"skip"},{"url":"https://example.com/map","snippet":"Duplicate"}]}""",WebIntent(false,"map"))
        assertEquals(1,found.size)
        val view=frame("Voice",emptyList(),"Search online for a map").withWeb(found)
        assertEquals("Voice",view.prompt)
        assertTrue(view.body().contains("Extended"))
        assertFalse(view.webRefs.contains("Extended"))
        assertEquals("https://example.com/map",references(view.webRefs).single().url)
        assertEquals("https://example.com/requested",parseWeb("""{"url":"https://other.example","content":"ok"}""",
            WebIntent(true,"https://example.com/requested")).single().url)
        // The live DeepSeek shapes: extra ranking fields and an offset timestamp; a fetch returns content and title.
        val live=parseWeb("""{"results":[{"title":"Apollo 13 Command and Service Module (CSM)","site_name":"nasa nssdc (.gov)","site_icon":"https://cdn.deepseek.com/site-icons/nasa.gov","authority":4,"rerank_score":1.97,"date":"2026-11-22T16:00:00+00:00","url":"https://nssdc.gsfc.nasa.gov/nmc/spacecraftDisplay.do?id=1970-029A","summary":"# Apollo 13\nThe crew returned safely to Earth on 17 April 1970."}]}""",WebIntent(false,"Apollo 13 splashdown date")).single()
        assertEquals("2026-11-22",live.date)
        assertEquals("Apollo 13 Command and Service Module (CSM)",live.title)
        assertTrue(live.words.endsWith("17 April 1970."))
        val page=parseWeb("""{"content":"This domain is for use in documentation examples.\nLearn more","title":"Example Domain"}""",WebIntent(true,"https://example.org")).single()
        assertEquals("Example Domain",page.title)
        assertEquals("https://example.org/",page.url)
    }
}
