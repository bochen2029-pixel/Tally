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
