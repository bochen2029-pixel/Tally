package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*

// Meetings in Tally's world (MeetingsWorld.kt), a source that starts off. Dates as WorldTests keeps them: Sunday,
// December 20, 2026 at 7:05 PM, her last letter Saturday morning.
class MeetingsWorldTests {
    private val zone=ZoneId.of("America/Chicago")
    private val minute=60_000L
    private fun at(y:Int,m:Int,d:Int,h:Int,min:Int=0)=ZonedDateTime.of(y,m,d,h,min,0,0,zone).toInstant().toEpochMilli()
    private fun meeting(id:String,title:String,started:Long,length:Long,status:String="saved")=Session(id,"book",started,
        Brief(title,"Tally","The secret focus","The secret notes",MeetingMode.CAPTIONS,false),length,status)
    private val sunday=at(2026,12,20,19,5)
    private val told=at(2026,12,19,7,30)

    @Test fun aMeetingRecordedSinceHerLastLetter(){
        val budget=meeting("m","Budget review",at(2026,12,20,14),42*minute)
        assertEquals(listOf(WorldLine(Tier.NEWS,"The writer recorded a meeting, \"Budget review\", today at 2 PM (42 minutes).",at=at(2026,12,20,14,42))),
            meetingsLines(listOf(budget),sunday,told,zone))
        // Never what was said or noted in it.
        assertFalse(meetingsLines(listOf(budget),sunday,told,zone).single().text.contains("secret"))
        // A title the app made up says nothing the time doesn't; a recording that broke off says so.
        assertEquals("The writer recorded a meeting yesterday at 4:30 PM (1 hour 5 minutes, cut short).",
            meetingsLines(listOf(meeting("u","Meeting · Dec 19, 2026  ·  4:30 PM",at(2026,12,19,16,30),65*minute,"interrupted")),sunday,told,zone).single().text)
        assertEquals("The writer recorded a meeting, \"Standup\", on Thursday at 9 AM (under a minute).",
            meetingsLines(listOf(meeting("s","Standup",at(2026,12,17,9),20_000L)),sunday,0L,zone).single().text)
    }

    @Test fun newsOnceAndOnlyWhenItEnded(){
        val m=meeting("m","Budget review",at(2026,12,20,14),42*minute)
        // Told already: it ended before her last letter's note.
        assertEquals(emptyList<WorldLine>(),meetingsLines(listOf(m),sunday,at(2026,12,20,15),zone))
        // Still recording: not recorded yet. Over a week old: no longer news.
        assertEquals(emptyList<WorldLine>(),meetingsLines(listOf(m.copy(status="recording")),sunday,told,zone))
        assertEquals(emptyList<WorldLine>(),meetingsLines(listOf(meeting("old","Old",at(2026,12,12,9),minute)),sunday,0L,zone))
        // A meeting that began before the last note but ended after it is news.
        assertEquals(1,meetingsLines(listOf(meeting("long","Long",at(2026,12,19,7),2*60*minute)),sunday,told,zone).size)
        assertEquals(emptyList<WorldLine>(),meetingsLines(emptyList(),sunday,told,zone))
    }

    @Test fun theThreeLatestAtMost(){
        val four=listOf(meeting("a","One",at(2026,12,19,9),minute),meeting("d","Four",at(2026,12,20,15),60*minute),
            meeting("b","Two",at(2026,12,19,11),minute),meeting("c","Three",at(2026,12,20,9),minute))
        assertEquals(listOf("Two","Three","Four"),meetingsLines(four,sunday,told,zone).map{it.text.substringAfter("\"").substringBefore("\"")})
        assertEquals("The writer recorded a meeting, \"Four\", today at 3 PM (1 hour).",meetingsLines(four,sunday,told,zone).last().text)
    }
}
