package org.wholemachine.tally


import org.junit.Test
import org.junit.Assert.*
import kotlinx.serialization.json.*
import java.time.*

class CoreTest {
    @Test fun requestContainsOnlyExactConversation() {
        val sys=" \nMy prompt.\n  "
        val question="Hi\uD83E\uDE90"
        val raw=frame(sys,listOf(Exchange("1","a","b"),Exchange("2","skip",abandoned=true),
            Exchange("3",question)),question).body()
        val root=Json.parseToJsonElement(raw).jsonObject
        assertEquals("deepseek-v4.1-flash-abliterated-fast",root["model"]!!.jsonPrimitive.content)
        assertEquals(setOf("model","messages","max_tokens","stream"),root.keys)
        val turns=root["messages"]!!.jsonArray
        assertEquals(listOf("system","user","assistant","user"),turns.map{it.jsonObject["role"]!!.jsonPrimitive.content})
        assertEquals(listOf(sys,"a","b",question),turns.map{it.jsonObject["content"]!!.jsonPrimitive.content})
    }

    @Test fun physicalImageOnlyOnCurrentMessage() {
        val body=frame("hello",listOf(Exchange("1","before","done",photo="oldPhotoId")),"",jpeg="abc").body()
        assertFalse(body.contains("oldPhotoId"))
        assertTrue(body.contains("data:image/jpeg;base64,abc"))
    }

    @Test fun omissionsLeaveWholeTurns() {
        val f=frame("p",listOf(Exchange("1","old","one"),Exchange("2","new","two")),"current",55)
        assertEquals(1,f.omitted)
        assertEquals("new",f.pairs.single().user)
    }

    @Test fun noInternalStreamFieldsOrTruncation() {
        val s=AnswerStream()
        fun push(v:String):String? {
            s.line("data: "+v)
            return s.line("")
        }
        assertNull(push("""{"choices":[{"delta":{"reasoning":"private","reasoning_content":"private2"}}]}"""))
        assertEquals("你好",push("""{"choices":[{"delta":{"content":"你好"}}]}"""))
        assertThrows(RequestIssue::class.java) {s.finish()}
        push("""{"choices":[{"finish_reason":"stop","delta":{}}]}""")
        push("[DONE]")
        assertTrue(s.done)
        assertEquals("你好",s.finish())
    }
    @Test fun prematureCutoffAndToolsStayOut() {
        for(stop in listOf("length","tool_calls")) {
            assertThrows(RequestIssue::class.java) {
                AnswerStream().consume("""{"choices":[{"finish_reason":"$stop","delta":{"content":"fragment"}}]}""")
            }
        }
    }
    @Test fun modelHasNoGeneralTools() {
        val now=Instant.parse("2026-12-16T19:00:00Z").toEpochMilli()
        fun decide(s:String)=decision(s,"a",now,ZoneOffset.UTC)
        assertNull(decide("""{"action":"quiet"}"""))
        assertEquals(now+60_000L,decide("""{"action":"reminder","topic":"tea","minutes":1}""")!!.due)
        assertEquals(now+3_600_000L,decide("""{"action":"revisit","topic":"idea","minutes":1}""")!!.due)
        assertEquals(Instant.parse("2026-12-17T09:00:00Z").toEpochMilli(),
            decide("""{"action":"revisit","topic":"idea","minutes":180}""")!!.due)
        assertNull(decide("""{"action":"todo","topic":"tea"}""")!!.due)
        assertThrows(Exception::class.java) {decide("""{"action":"execute","topic":"tea"}""")}
        assertThrows(Exception::class.java) {decide("""{"action":"reminder","topic":"tea","minutes":-5}""")}
    }
    @Test fun tapeHashesDependOnPredecessorAndPhoto() {
        val row=Entry(1,10,"thread","t1","me","ask","Hi")
        val digest=row.hash(ByteArray(32))
        assertFalse(digest.contentEquals(row.hash(digest)))
        assertFalse(digest.contentEquals(row.copy(photo="x").hash(ByteArray(32))))
    }
    @Test fun partialWordsAreReplacedAndFinalizedOnce() {
        val t=Transcript()
        fun accept(s:String,f:Boolean,at:Int) {
            t.accept(buildJsonObject {
                put("type","Results");put("is_final",f);put("start",at)
                putJsonObject("channel"){putJsonArray("alternatives"){addJsonObject{put("transcript",s)}}}
            })
        }
        accept("hey tall",false,0)
        accept("Hey Tally",true,0)
        accept("Hey Tally",true,0)
        accept("who are",false,2)
        assertEquals("Hey Tally who are",t.text)
        accept("how are you?",true,2)
        assertEquals("Hey Tally how are you?",t.finalText)
    }
    @Test fun phrasesAreSpokenBeforeTheEndAndRemainOrdered(){
        val clips=mutableListOf<String>()
        val p=Phraser {clips.add(it)}
        p.push("It was around 2.",0)
        p.push("5 seconds. I'd like",20)
        assertEquals(listOf("It was around 2.5 seconds."),clips)
        p.push(" to try again",40)
        p.finish()
        assertEquals("I'd like to try again",clips.last())
        assertEquals(2,clips.size)
    }
    @Test fun regionRejectsAnAbsentObjectEvenWithABox() {
        val value="""{"answers":{"found":{"noul":0.2},"location":{"box":{"top":0.1,"left":0.2,"bottom":0.8,"right":0.6}}}}"""
        assertNull(region(Json.parseToJsonElement(value).jsonObject))
    }
    @Test fun interruptionsAndAcknowledgments() {
        val said="I think the room has too many windows."
        assertEquals(Floor.GIVE,floor("Oh wait hold on",said))
        assertEquals(Floor.GIVE,floor("No I meant the house",said))
        assertEquals(Floor.IGNORE,floor("the room has too many",said))
        assertEquals(Floor.IGNORE,floor("yeah",said))
        assertEquals(Floor.IGNORE,floor("mm-hmm",said))
        assertTrue(pauseOnly("Oh, but wait, hold on!"))
        assertFalse(pauseOnly("Wait. What about the clock?"))
    }
    @Test fun shortPausesDoNotCutOffAUser() {
        val segment=SpeechSegment(true,190.0,1.5)
        repeat(30){assertFalse(segment.push(ShortArray(640){1200},640))}
        repeat(34){assertFalse(segment.push(ShortArray(640),640,true))}
        repeat(20){assertFalse(segment.push(ShortArray(640){1200},640))}
        repeat(37){assertFalse(segment.push(ShortArray(640),640,true))}
        assertTrue(segment.push(ShortArray(640),640,true))
    }
}
