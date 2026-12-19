package org.wholemachine.tally

import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.Duration

class Y2kTests {
    private fun api(reply:(Request,JsonObject)->Pair<Int,String>)=Transport(OkHttpClient.Builder().addInterceptor{chain->
        val request=chain.request()
        val buffer=Buffer()
        request.body!!.writeTo(buffer)
        val (status,body)=reply(request,Json.parseToJsonElement(buffer.readUtf8()).jsonObject)
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("stub")
            .body(body.toResponseBody()).build()
    }.build())
    private val frame=frame("Tally",emptyList(),"Dear Tally")
    private val answer="""{"choices":[{"message":{"role":"assistant","reasoning_content":"hidden","content":"\n\nHello there"}}]}"""

    @Test fun oneDayIntoNextYearAndNeverBeyondIt(){
        val real=1_797_000_000_000L
        fun at(day:Long)=y2kMoment(real,real+Duration.ofDays(day).toMillis()).toLocalDate()
        assertEquals(LocalDate.of(1999,12,31),at(0))
        assertEquals(LocalDate.of(2000,1,1),at(1))
        assertEquals(LocalDate.of(2000,2,29),at(60))
        assertEquals(LocalDate.of(2000,12,31),at(366))
        assertEquals(at(366),at(9999))
        assertEquals(at(0),at(-100))
    }

    @Test fun separatedAccount(){
        assertFalse(ModelHost.RELIC.offered)
        assertTrue(runCatching{ChatAccount(ModelRoute(ModelHost.RELIC),"local").post(frame)}.isFailure)
        assertTrue(runCatching{Accounts().select(ModelRoute(ModelHost.RELIC),"local")}.isFailure)
        assertEquals(listOf(Y2kFeature),Features.timeless)
    }

    @Test fun onlyTheProvidedCredentialIsUsed(){
        for(status in listOf(200,401,402,403,429,500)){
            val tried=mutableListOf<String>()
            val transport=api{r,b->
                tried+=r.header("Authorization")!!
                assertEquals("https://api.gr.inc/v1/chat/completions",r.url.toString())
                assertEquals("relic-y2k-20b-chat",b.stringAt("model"))
                assertTrue(b.getValue("max_tokens").jsonPrimitive.int>=4096)
                assertEquals(2,b.getValue("tools").jsonArray.size)
                assertFalse(b.containsKey("response_format"))
                (if(tried.size==1)status else 200) to answer
            }
            val emitted=mutableListOf<String>()
            val result=runCatching{relicLetter(transport,RelicKeys("fixture"),frame){emitted+=it}}
            if(status!=200)assertTrue(result.isFailure) else {
                assertEquals("Hello there",result.getOrThrow().text)
                assertEquals(listOf("Hello there"),emitted)
            }
            assertEquals(listOf("Bearer fixture"),tried)
        }
    }

    @Test fun oldTurnsGiveWayBeforeThePromptOrLastLetter(){
        val long=frame.copy(pairs=List(300){Exchange(it.toString(),"Q"+it+" "+"á".repeat(450),"A"+it)})
        val body=relicBody(long.messages(),emptyList(),true)
        assertTrue(body.toByteArray().size<115000)
        assertTrue(body.contains("Q299 ") && body.contains("A299") && !body.contains("Q0 "))
        assertTrue(body.contains("Dear Tally"))
    }

    @Test fun presentAndExistingVoicesKeepTheirIdentity(){
        val stock=java.io.File("src/main/assets/tally.txt").readText().trim()
        val prompt=y2kSystem(stock,"Friday, December 31, 1999")
        val older=stock.replace("This phone keeps the record and calls a remote language model for each turn. ","")
            .replace("the words they write or dictate, and any picture they share with you now.","and the words they write.")
        assertEquals(prompt,y2kSystem(older,"Friday, December 31, 1999"))
        assertFalse(prompt.contains("an AI"))
        assertFalse(prompt.contains("phone"))
        assertTrue(prompt.contains("engineer’s suspicion") && prompt.contains("Your name is Tally"))
        val custom=y2kSystem("You are Mira. Tea is mandatory.","Dec 31, 1999")
        assertTrue("Mira" in custom && "Tally" !in custom)
        val letter=frame.copy(prompt=prompt,fresh="what is your name")
        val wire=Json.parseToJsonElement(relicBody(letter.messages(),emptyList(),true)).jsonObject.getValue("messages").jsonArray
        assertEquals("system",wire.first().jsonObject.stringAt("role"))
        assertEquals(prompt,wire.first().jsonObject.stringAt("content"))
        assertEquals("what is your name",wire.last().jsonObject.stringAt("content"))
        assertTrue(relicPreview(letter,true).contains(prompt))
    }

    private val hits="""{"hits":[{"title":"Hubble telescope","url":"http://old.test","snippet":"A short excerpt about the Hubble telescope.","crawl_date":"1999-12-30"},{"title":"Hubble telescope","url":"http://new.test","crawl_date":"2001-01-01"},{"title":"Hubble telescope","url":"http://missing.test"}]}"""
    private val page="""{"text":"The astronomers used the Violet Prism for the exposure.","title":"The Hubble telescope","crawl_date":"12/29/1999 09:00:00"}"""
    private val ask="""{"choices":[{"message":{"content":"An early draft","tool_calls":[{"id":"a","type":"function","function":{"name":"websearch","arguments":"{\"query\":\"Hubble telescope\"}"}}]}}]}"""

    @Test fun twoNativeToolsAreBoundToTheArchiveAndOnlyOneReplyIsVisible(){
        var n=0
        val transport=api{r,b->
            val count=n++
            if(r.url.host=="search.gr.inc"){
                assertEquals("1999-12-31",b.stringAt("as_of"))
                assertEquals("fixture",r.header("x-api-key"))
                assertNull(r.header("Authorization"))
                assertFalse(b.toString().contains("our picnic"))
            }else assertEquals("api.gr.inc",r.url.host)
            200 to when(count){
                0->ask
                1->{assertEquals("/search",r.url.encodedPath);hits}
                2->{
                    assertEquals("/fetch",r.url.encodedPath)
                    assertEquals("http://old.test",b.stringAt("url"))
                    assertEquals(JsonPrimitive(false),b["summarize"])
                    page
                }
                else->{
                    assertTrue("Violet Prism" in b.toString() && "our picnic" in b.toString())
                    assertFalse("new.test" in b.toString() || "missing.test" in b.toString() || "An early draft" in b.toString())
                    assertEquals("Tally",b.getValue("messages").jsonArray.first().jsonObject.stringAt("content"))
                    answer
                }
            }
        }
        val shown=mutableListOf<String>()
        val past=Exchange("1","The sky at our picnic","Lovely")
        val reply=relicLetter(transport,RelicKeys("fixture"),frame.copy(pairs=listOf(past))){shown+=it}
        assertEquals(4,n)
        assertEquals(listOf("Hello there"),shown)
        val note=y2kReadings(reply.webRefs).single()
        assertTrue(note.opened && note.passage.contains("Violet Prism"))
        val earlier=Exchange("2","Hubble telescope",reply.text,webRefs=reply.webRefs)
        val follow=frame.copy(pairs=listOf(earlier),fresh="What instrument did they use?")
        assertTrue("Violet Prism" in follow.recentReading())
        assertEquals("",follow.copy(fresh="Any recipes for cheesecake?").recentReading())
        assertEquals("",follow.copy(pairs=emptyList()).recentReading())
    }

    @Test fun explicitSearchReadsBeforeWritingAndCanTakeAnotherThought(){
        val request=frame.copy(fresh="Can you look up Hubble telescope and tell me what you think?")
        val sequence=mutableListOf<String>()
        lateinit var network:Transport
        network=api{r,b->
            sequence+=r.url.encodedPath
            200 to when(r.url.encodedPath){
                "/search"->{assertEquals("Hubble telescope",b.stringAt("query"));hits}
                "/fetch"->{assertTrue(network.addThought("Use this in a toast."));page}
                else->{
                    val last=b.getValue("messages").jsonArray.last().jsonObject.stringAt("content")!!
                    assertTrue(last.contains("in a toast") && last.contains("Violet Prism") && last.endsWith("Use this in a toast.") && last.contains(request.fresh))
                    answer
                }
            }
        }
        assertEquals("Hello there",relicLetter(network,RelicKeys("one"),request){}.text)
        assertFalse(network.addThought("late"))
        assertEquals(listOf("/search","/fetch","/v1/chat/completions"),sequence)
    }

    @Test fun unrelatedResultsAreNeverOfferedAsEvidence(){
        val topic=Y2kTopic("Titanic lifeboats passenger capacity")
        assertEquals(0,topic.score("Quantum channel capacity","storage", "http://old.test"))
        assertTrue(topic.score("Titanic","its lifeboats","http://old.test")>0)
        assertNull(requestedArchive("Don't search the web for anything."))
        assertNull(requestedArchive("Let's look up at the stars."))
        assertNotNull(requestedArchive("Hey, search up this historical fact about Titanic."))
        assertFalse(periodUrl("https://www.wikipedia.org/abc"))
        assertFalse(periodUrl("file:///tmp/page"))
        val req=frame.copy(fresh="Look up Titanic lifeboats")
        val calls=mutableListOf<String>()
        val network=api{r,b->
            calls+=r.url.host
            if(r.url.host=="search.gr.inc")200 to hits
            else{
                assertTrue(b.toString().contains("no reliable page"))
                assertFalse("Hubble" in b.toString())
                200 to answer
            }
        }
        val reply=relicLetter(network,RelicKeys("one"),req){}
        assertEquals(listOf("search.gr.inc","api.gr.inc"),calls)
        assertEquals("no-pages",reply.webRefs)
    }

    @Test fun offlineAndInterruptedLookupsDoNotGoToAnotherService(){
        val request=frame.copy(fresh="Don't search online. Just chat with me.")
        val network=api{r,_->assertEquals("api.gr.inc",r.url.host);200 to answer}
        relicLetter(network,RelicKeys("one"),request){}
        network.stop()
        assertTrue(runCatching{relicLetter(network,RelicKeys("one"),frame.copy(fresh="Look up Hubble telescope")){}}.isFailure)
    }

    @Test fun readingKeepsTheBylineAndTheAnswerInsteadOfAListOfAffiliations(){
        val contents="\\title{Study of the blue galaxy}\\n\\bigskip\n\n"+
            "Mary Little"+"$"+"^{2}"+"$"+",\nJo Li\n\n"+"Institution, country and address. ".repeat(170)+
            "\n\\bigskip\n\nTwenty--four stars were found with periods from 11 to 50 days. "+
            "Our telescope was blue and had a thick layer of dust. The dust was swept away.\n"+
            "## Introduction\nA different paper mentions eighty variables."
        val short=excerptFor(contents,listOf("blue","dust"))
        assertTrue(short,short.startsWith("First listed author: Mary Little"))
        assertTrue(short,"Twenty-four stars" in short && "50 days" in short)
        assertFalse("Institution" in short || "eighty" in short)
        val source=Y2kSource("The blue galaxy","http://star.test/paper","1998-10-12",short,true)
        val other=Y2kSource("Other galaxies","http://star.test/other","1997-06-01","Alice Moon",true)
        val notes=listOf(source,other).notesFor("Who is listed first?")
        assertTrue("Mary Little" in notes && "Alice Moon" !in notes)
    }

    @Test fun numericTargetsKeepSeparateCatalogEntriesApart(){
        val query=Y2kTopic("stars in NGC 1234")
        assertEquals(0,query.score("Stars in NGC 1122","data","http://stars.test/"))
        assertTrue(query.score("NGC 1234","Data on the stars","http://stars.test/")>0)
    }

    @Test fun calculationsUseOnlyTheBookYearAndTheDiscussedEvent(){
        val cue=elapsedNote(1999,"How many decades since its release?","The liner sank in 1912, the film premiered in 1997.")
        assertTrue(cue,cue.contains("1997 to 1999") && cue.contains("about 2 years") && cue.contains("decades elapsed: zero"))
        assertFalse("1912" in cue)
        assertFalse("2026" in cue)
        assertEquals("",elapsedNote(1999,"What did you think?","It opened in 1997."))
        assertEquals("",elapsedNote(1999,"How many years ago?","A date from 2026."))
    }

    @Test fun lateNoteReplacesTheDraftInsteadOfExposingTwoAnswers(){
        lateinit var net:Transport
        var n=0
        net=api{_,body->
            if(n++==0){
                assertTrue(net.addThought("And her favorite color is red."))
                200 to answer.replace("Hello there","Draft reply")
            }else{
                assertTrue("her favorite color is red" in body.toString())
                200 to answer
            }
        }
        val visible=mutableListOf<String>()
        relicLetter(net,RelicKeys("one"),frame){visible+=it}
        assertEquals(listOf("Hello there"),visible)
        assertEquals(2,n)
        assertFalse(net.addThought("too late"))
    }

    @Test fun oneEventAtATimeAndNoAnswersForAmbiguousDates(){
        val prev="The film appeared around 1996 or 1997. The ship sank in 1912."
        assertTrue(elapsedNote(1999,"How many decades since its release?",prev).contains("2 to 3 years"))
        assertEquals("",elapsedNote(1999,"How long ago?",prev))
        assertTrue(elapsedNote(2000,"How long since 1997?",prev).contains("about 3 years"))
    }
    @Test fun keepTheNewAnswerWithoutRepeatingTheEarlierLetter(){
        val old="Under these stars we raise our glasses to our sister, who always looks up."
        val f=frame.copy(pairs=listOf(Exchange("old","A toast","Here it is:\n\n“"+old+"”")),fresh="Who is it for?")
        assertEquals("Your sister.",f.oneLetter("Your sister.\n\n"+old))
        assertEquals(old,f.oneLetter(old))
        assertEquals("Your sister.\n\n"+old,f.copy(fresh="Repeat it").oneLetter("Your sister.\n\n"+old))
        val stock="I'm Tally. What can I help you with?"
        assertEquals(stock,f.oneLetter(stock))
        assertEquals("I'm Tally.",f.copy(prompt="Your name is Tally. You are writing to a friend.").oneLetter(stock))
    }

    @Test fun spellingCorrectionReconstructsTheWholeQuestionAndHidesTheWrongAnswer(){
        val original=Exchange("one","what do you know about satun rings?","I do not know that term.")
        val f=frame.copy(fresh="saturn",pairs=listOf(original))
        val wire=f.withCorrections()
        assertEquals("what do you know about saturn rings?",wire.fresh)
        assertTrue(wire.pairs.isEmpty())
        assertEquals("saturn",f.fresh)
        assertEquals("what do you know about satun rings?",f.pairs.first().user)
        val later=f.copy(fresh="Which one?",pairs=f.pairs+Exchange("two","saturn","Ice.")).withCorrections()
        assertEquals("what do you know about saturn rings?",later.pairs.single().user)
        assertEquals("Ice.",later.pairs.single().answer)
        assertEquals("Can you look up Shakespeare?",correctedQuestion("Can you look up Shakespaere?","I meant Shakespeare"))
        assertNull(correctedQuestion("what do you know about glass?","What"))
        assertNull(correctedQuestion("what do you know about glass?","which type?"))
        assertNull(correctedQuestion("what do you know about glass?","comets"))
        assertNull(correctedQuestion("Is it glass or grass?","glossy"))
    }

    @Test fun generalKnowledgeSkipsTheArchiveUnlessAsked(){
        val req=frame.copy(fresh="What do you know about satun rings?")
        val paths=mutableListOf<String>()
        val client=api{r,b->
            paths+=r.url.host
            if(r.url.host=="api.gr.inc"){
                assertTrue("Answer the intended question from memory" in b.toString())
                200 to answer
            }else 200 to """{"hits":[]}"""
        }
        val first=relicLetter(client,RelicKeys("one"),req){}
        assertEquals(listOf("api.gr.inc"),paths)
        assertEquals("",first.webRefs)
        client.requestArchive=true
        val second=relicLetter(client,RelicKeys("one"),req){}
        assertEquals("no-pages",second.webRefs)
        assertTrue("search.gr.inc" in paths)
        assertEquals("api.gr.inc",paths.last())
        assertNull(archiveChoice("Do not look up the stars",true))
    }

    @Test fun wordingAndReceiptsRemainSeparateWhenArchiveUnavailable(){
        val network=api{req,_->
            if(req.url.host=="search.gr.inc")503 to "" else 200 to answer
        }
        val done=relicLetter(network,RelicKeys("one"),frame.copy(fresh="Look up the Hubble telescope")){}
        assertEquals("Hello there",done.text)
        assertEquals("unavailable",done.webRefs)
        assertTrue(y2kReadings(done.webRefs).isEmpty())
    }

    @Test fun punctuationCoversStreamingAndOlderText(){
        for(dash in listOf("\u2014","&mdash;","&#8212;","&#x2014;")){
            assertEquals("One, two",withoutLongDashes("One"+dash+"two"))
            assertEquals("Yes! Then",withoutLongDashes("Yes! "+dash+" Then"))
        }
        assertEquals("A-B 5–8",withoutLongDashes("A-B 5–8"))
    }

    @Test fun purposeIsNotPartOfAProductName(){
        val prompt="new topic: what is a ledger for a shop?"
        val saved=Y2kSource("The old paper","http://star.test/page","1999-08-31","A completely different subject",true)
        val asked=frame.copy(fresh=prompt,pairs=listOf(Exchange("prior","What is a telescope?","An instrument.",webRefs=listOf(saved).receipt())))
        val plain=api{r,body->
            assertEquals("api.gr.inc",r.url.host)
            val message=body.getValue("messages").jsonArray.last().jsonObject.stringAt("content")!!
            assertTrue(message.startsWith(prompt))
            assertTrue(message.contains("ordinary description"))
            assertFalse(message.contains("A completely different subject"))
            assertNull(body["tools"])
            200 to answer
        }
        assertEquals("Hello there",relicLetter(plain,RelicKeys("one"),asked){}.text)
        assertTrue(definitionHint("What's a ledger for a shop?").isNotEmpty())
        assertTrue(definitionHint("What is your name?").isEmpty())
        assertTrue(definitionHint("What is a \"roller\"?").isEmpty())
        assertNotNull(archiveChoice("Look up what a ledger is.",false))
    }
}
