package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

// Check-ins in Tally's world (CheckinWorld.kt, design-checkin §2.6). Zone America/Chicago; December 18, 2026 is a Friday.
class CheckinWorldTests {
    private val zone=ZoneId.of("America/Chicago")
    private fun at(d:Int,h:Int,min:Int=0)=ZonedDateTime.of(2026,12,d,h,min,0,0,zone).toInstant().toEpochMilli()
    private val answered=listOf(Exchange("e1","Started the game.","Then I'll pretend I've read two.",posted=at(14,21,4)),
        Exchange("e2","Your corner stone worried me.","Solid, I think.",posted=at(16,20,6)))
    private fun hers(id:String,t:Long)=Exchange(id,"",answer="A letter of hers.",outgoing=true,posted=t)
    private val friday=hers("checkin-fri",at(18,15,12))
    private val saturday=hers("checkin-sat",at(19,16,40))

    @Test fun noLineWithoutCheckins(){
        assertEquals(emptyList<WorldLine>(),checkinLines(answered,null,at(19,16,40),zone))
        // A letter of hers that wasn't a check-in (an errand's, Write first's own) isn't one.
        assertEquals(emptyList<WorldLine>(),checkinLines(answered+hers("errand-1",at(18,15,12))+hers("plan-1",at(18,18,0)),null,at(19,16,40),zone))
        // The owner's letter after a reply: nothing to name.
        val mine=Exchange("e3","A new letter.")
        assertEquals(emptyList<WorldLine>(),checkinLines(answered+mine,mine,at(19,16,40),zone))
    }

    @Test fun oneUnansweredCheckin(){
        assertEquals(listOf(WorldLine(Tier.NOW,"You wrote to them yesterday at 3:12 PM, unprompted, and they haven't answered yet.")),
            checkinLines(answered+friday,null,at(19,16,40),zone))
        // Another letter of hers after it is still at the tail; only the check-in is named.
        assertEquals("You wrote to them yesterday at 3:12 PM, unprompted, and they haven't answered yet.",
            checkinLines(answered+friday+hers("errand-1",at(19,9,0)),null,at(19,16,40),zone).single().text)
        // Further back it names the weekday.
        assertEquals("You wrote to them on Friday at 3:12 PM, unprompted, and they haven't answered yet.",
            checkinLines(answered+friday,null,at(21,10,0),zone).single().text)
    }

    @Test fun twoUnansweredCheckins(){
        assertEquals("You wrote to them yesterday at 3:12 PM and today at 4:40 PM, unprompted, and they haven't answered yet.",
            checkinLines(answered+friday+saturday,null,at(19,18,0),zone).single().text)
        val sunday=hers("checkin-sun",at(20,11,5))
        assertEquals("You wrote to them on Friday at 3:12 PM, yesterday at 4:40 PM and today at 11:05 AM, unprompted, and they "+
            "haven't answered yet.",checkinLines(answered+friday+saturday+sunday,null,at(20,12,0),zone).single().text)
    }

    @Test fun theOwnersFirstLetterSinceIsNamedOnce(){
        val first=Exchange("e3","I was away. The exam went fine.")
        val line=checkinLines(answered+friday+first,first,at(19,10,0),zone)
        assertEquals(listOf(WorldLine(Tier.LETTER,"This is their first letter since you wrote to them yesterday at 3:12 PM.")),line)
        // Both, when two waited; and never the NOW line, since this letter answers them.
        assertEquals(listOf(WorldLine(Tier.LETTER,"This is their first letter since you wrote to them yesterday at 3:12 PM and "+
            "today at 4:40 PM.")),checkinLines(answered+friday+saturday+first,first,at(19,18,0),zone))
        // Once answered, the next letter names nothing, and neither does her next letter.
        val next=Exchange("e4","And another thing.")
        val after=answered+friday+first.copy(answer="I'm glad.",posted=at(19,10,1))+next
        assertEquals(emptyList<WorldLine>(),checkinLines(after,next,at(19,12,0),zone))
        assertEquals(emptyList<WorldLine>(),checkinLines(after.dropLast(1),null,at(19,12,0),zone))
    }

    // The line goes last in the note, under Now, and fits it.
    @Test fun theLineInTheNote(){
        val note=worldNote(checkinLines(answered+friday,null,at(19,16,40),zone)).text
        assertEquals(WORLD_HEAD+"\nNow:\n· You wrote to them yesterday at 3:12 PM, unprompted, and they haven't answered yet.\n"+WORLD_CLOSE,note)
    }
}
