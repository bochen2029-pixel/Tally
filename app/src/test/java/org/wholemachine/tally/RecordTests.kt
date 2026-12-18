package org.wholemachine.tally

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class RecordTests {
    private fun account(kind:RecordSource)=SourceAccount(kind,"ca_test","Test")
    private fun decoded(raw:String,kind:RecordSource):RecordBatch{
        val o=Json.parseToJsonElement(raw).jsonObject
        return unpackRecords(buildJsonObject{put("successful",true);put("data",o)},account(kind),10)
    }
    @Test fun privateSearchWinsOverTheWeb(){
        for(q in listOf("What did my email say about the Bookshop?", "Check my inbox for a bookshop",
            "Compare my calendar and tasks about the roof","Search my records for lamp",
            "What have I got in my agenda tomorrow?", "Hey Tally, look in Gmail for the books.")){
            assertTrue(q,recordQuestion(q))
            assertNull(requestedWeb(q))
            assertFalse(canCheckSearch(q,WebAccess(true,true,true)))
        }
        for(q in listOf("Please don't search my inbox.","Search online for Gmail updates.",
            "Tell me a joke.", "When was the Gregorian calendar introduced?"))assertFalse(q,recordQuestion(q))
    }
    // Any sentence with "is", "do" or "how" used to count as a question, so a letter that mentioned
    // a calendar or an inbox opened My records instead of being sent.
    @Test fun lettersThatMentionASourceStayLetters(){
        for(q in listOf("My calendar is a mess and I'm exhausted.","I checked my email and there is nothing from the publisher.",
            "My calendar was back-to-back until six. How are you holding up?","I spent all morning on my email. How was your evening?",
            "My appointment is at three, wish me luck!","Work is crazy and my inbox is overflowing.","There is so much on my calendar this week.",
            "I read my email over breakfast and laughed.","When I opened my inbox, there was a letter from my sister.",
            "My calendar is packed, how do you stay organized?","My calendar is a mess. So is my inbox.","What a week my calendar had!"))
            assertFalse(q,recordQuestion(q))
        for(q in listOf("My inbox is full. What did my email say about the bookshop?","Is there anything in my inbox from Ada?",
            "Anything on my calendar tomorrow?","I need to know what my calendar says about Friday.","What is on my calendar tomorrow?\n",
            "Can you check my calendar for Friday.","Hey Tally what's on my calendar tomorrow","I was wondering what's on my calendar tomorrow.",
            "Before I reply, what does my calendar say about Friday","How many emails from Ada are in my inbox","Let me know if my inbox has anything from Ada."))
            assertTrue(q,recordQuestion(q))
    }
    // An all-day event or a task keeps its day after the phone changes zone. Its instants were taken in the zone of
    // the refresh, so "today" used to find it a day early or late.
    @Test fun aDayKeepsItsDateAcrossZones(){
        val far=java.time.ZoneOffset.ofHours(14)
        fun midnight(d:String)=java.time.LocalDate.parse(d).atStartOfDay(far).toInstant().toEpochMilli()
        val trip=RecordItem(RecordSource.CALENDAR,"acc","t1","Trip",at=midnight("2026-12-18"),end=midnight("2026-12-20"),dateOnly="2026-12-18")
        val task=RecordItem(RecordSource.TASKS,"acc","k1","Pack",at=midnight("2026-12-18"),dateOnly="2026-12-18")
        val index=RecordIndex(listOf(trip,task))
        fun on(d:String)=index.find("today",today=java.time.LocalDate.parse(d)).map{it.title}.toSet()
        assertEquals(emptySet<String>(),on("2026-12-17"))
        assertEquals(setOf("Trip","Pack"),on("2026-12-18"))
        assertEquals(setOf("Trip"),on("2026-12-19"))
        assertEquals(emptySet<String>(),on("2026-12-20"))
        assertEquals("2026-12-18 to 2026-12-19",trip.stamp())
    }
    // An all-day event ends at the start of the day after its last day. Only the first day was shown.
    @Test fun anAllDayEventKeepsItsLastDay(){
        val cal=decoded("""{"items":[{"id":"a","summary":"Conference","start":{"date":"2026-12-18"},"end":{"date":"2026-12-21"}},
            {"id":"b","summary":"Birthday","start":{"date":"2026-12-18"},"end":{"date":"2026-12-19"}}]}""",RecordSource.CALENDAR).items
        assertEquals(listOf("2026-12-18 to 2026-12-20","2026-12-18"),cal.map{it.stamp()})
        assertTrue(frame("My voice",emptyList(),"When does it end?").withRecords(cal).body().contains("2026-12-18 to 2026-12-20"))
        assertEquals(listOf("Conference"),RecordIndex(cal).find("today",today=java.time.LocalDate.parse("2026-12-20")).map{it.title})
    }
    // An errand takes records nobody reviews, so a question made of common words must find nothing
    // there. It used to take every record, and the "us" of Tally's own question matched "Tuesday".
    @Test fun unreviewedSearchesTakeOnlyMatches(){
        val day=java.time.LocalDate.parse("2026-12-18")
        val noon=day.atTime(12,0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val rows=listOf(RecordItem(RecordSource.MAIL,"acc","m1","Tuesday status","Let us discuss the office move","Ada",at=noon-86_400_000L*3),
            RecordItem(RecordSource.CALENDAR,"acc","e1","Bookshop delivery",at=noon,end=noon+3_600_000L))
        val index=RecordIndex(rows)
        for(q in listOf("What is due this week?","What do these records tell us?","What is on my schedule next week?")){
            assertEquals(q,2,index.find(q).size)
            assertTrue(q,index.find(q,matching=true).isEmpty())
        }
        assertEquals(listOf("Bookshop delivery"),index.find("What do these records tell us about the bookshop?",matching=true).map{it.title})
        assertEquals(listOf("Bookshop delivery"),index.find("What is on my calendar today?",today=day,matching=true).map{it.title})
    }
    @Test fun boundAccountsOnly(){
        fun row(user:String="sample",status:String="ACTIVE",disabled:Boolean=false,shared:Boolean=false)=buildJsonObject{
            put("id","ca_test");put("user_id",user);put("status",status);put("is_disabled",disabled)
            putJsonObject("toolkit"){put("slug","gmail")}
            if(shared)putJsonObject("experimental"){put("account_type","SHARED")}
        }
        val data=buildJsonObject{put("items",JsonArray(listOf(row("other"),row(status="EXPIRED"),row(disabled=true),row(shared=true),row())))}
        assertEquals("ca_test",accountsFor(data,"sample").single().id)
        assertTrue(accountsFor(data,"different").isEmpty())
        for(s in listOf("https://app.composio.dev.example/link", "http://app.composio.dev/link","https://example.org/"))
            assertThrows(RequestIssue::class.java){connectionLink(s)}
    }
    @Test fun restrictReadContracts(){
        assertEquals(setOf("GMAIL_FETCH_EMAILS","GOOGLECALENDAR_EVENTS_LIST","GOOGLETASKS_LIST_TASKS"),RecordSource.connected.map{it.action}.toSet())
        assertThrows(IllegalStateException::class.java){readArgs(RecordSource.LOCAL,0,null)}
        assertEquals("false",readArgs(RecordSource.MAIL,0,null).word("include_payload"))
        assertEquals("cursor",readArgs(RecordSource.MAIL,123,"cursor").word("page_token"))
        assertEquals("cursor",readArgs(RecordSource.CALENDAR,123,"cursor").word("pageToken"))
        assertTrue(readArgs(RecordSource.CALENDAR,123,null).word("timeMax").isNotBlank())
    }
    @Test fun labelsAreEvidenceNotPromises(){
        val cal=decoded("""{"items":[{"id":"a","summary":"Delivery","status":"confirmed","attendees":[{"self":true,"responseStatus":"needsAction"}]},
            {"id":"b","status":"tentative"},{"id":"c","status":"cancelled"},{"id":"d","attendees":[{"self":true,"responseStatus":"accepted"}]}]}""",RecordSource.CALENDAR)
        assertEquals(listOf("Invitation","Tentative","Accepted"),cal.items.map{it.state})
        val task=decoded("""{"tasks":[{"id":"a","status":"completed","due":"2026-12-16T00:00:00Z"},{"id":"b","deleted":true}]}""",RecordSource.TASKS).items.single()
        assertEquals("2026-12-16",task.stamp())
        assertEquals("Completed",task.state)
    }
    @Test fun failClosedAndLimitMail(){
        val s=decoded("""{"messages":[{"messageId":"abcd","subject":"Store","snippet":"First","attachment":{"data":"OMIT"},"messageText":"OMIT"}],"nextPageToken":"z"}""",RecordSource.MAIL)
        assertEquals("First",s.items.single().detail)
        assertEquals("z",s.cursor)
        for(payload in listOf("{}","""{"items":[{"title":"No id"}]}""","""{"items":[],"truncated":true}"""))
            assertThrows(RequestIssue::class.java){decoded(payload,RecordSource.MAIL)}
        assertEquals("",googleRecordLink(RecordSource.CALENDAR,"https://evil.example/calendar/event"))
        assertEquals("",googleRecordLink(RecordSource.TASKS,"https://mail.google.com/mail/"))
    }
    @Test fun unifiedRecordsAndMinimalEvidence(){
        val proposal=RecordItem(RecordSource.MAIL,"ca_alpha","messageid","Café North","Proposed instead of Friday","Ari")
        val event=RecordItem(RecordSource.CALENDAR,"ca_beta","eventid","Café delivery",state="Accepted")
        val todo=RecordItem(RecordSource.LOCAL,"book","todoid","Buy milk")
        val rows=listOf(proposal,event,todo)
        val index=RecordIndex(rows)
        assertEquals(2,index.find("What did my email say about Cafe?").size)
        assertEquals(proposal,index.find("Ari").single())
        assertEquals(event,index.find("cafe",RecordSource.CALENDAR).single())
        assertEquals(3,index.find("").size)
        val question=frame("My voice", emptyList(),"What did we agree?")
        val turn=question.withRecords(listOf(proposal,event))
        val wire=turn.body()
        assertTrue(wire.contains("Café North"))
        assertTrue(wire.contains("Accepted"))
        assertEquals(question.prompt,turn.prompt)
        assertFalse(wire.contains("ca_alpha"))
        assertFalse(wire.contains("eventid"))
        assertFalse(wire.contains("Buy milk"))
        val selection=RecordSelection("book",ModelRoute(),listOf(proposal))
        selection.verify(RecordShelf(null,emptyList(),rows))
        assertThrows(RequestIssue::class.java){selection.verify(RecordShelf(null,emptyList(),listOf(proposal.copy(title="Updated"))))}
    }
}
