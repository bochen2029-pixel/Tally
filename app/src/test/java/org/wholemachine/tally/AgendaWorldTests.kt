package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*

// The agenda in Tally's world (AgendaWorld.kt). The design's words (design-014 §3.6), its dates a day back as
// WorldTests explains: Sunday, December 20, 2026 at 7:05 PM, and Write first on Tuesday, December 22 at 9 AM.
class AgendaWorldTests {
    private val zone=ZoneId.of("America/Chicago")
    private fun at(y:Int,m:Int,d:Int,h:Int,min:Int=0)=ZonedDateTime.of(y,m,d,h,min,0,0,zone).toInstant().toEpochMilli()
    private fun plan(id:String,topic:String,due:Long?,mode:String="wake",state:String="open",origin:String="me",attempt:Long=0L)=
        Plan(id,"book",topic,due,mode,state,origin,attempt)
    private val sunday=at(2026,12,20,19,5)
    private val tuesday=at(2026,12,22,9)

    @Test fun herPlannedLetterInTheDesignsWords(){
        assertEquals(listOf(WorldLine(Tier.NOW,"You plan to write first on Tuesday at 9 AM about \"how the interview went\" (the writer asked you to).")),
            agendaLines(listOf(plan("p","how the interview went",tuesday)),"reply",sunday,0L,zone))
        // One she proposed herself says so by saying nothing of the writer.
        assertEquals("You plan to write first tomorrow at 9 AM about \"the ice on the lake\".",
            agendaLines(listOf(plan("p","the ice on the lake",at(2026,12,21,9),origin="model")),"reply",sunday,0L,zone).single().text)
        assertEquals("You plan to write first on Wednesday, December 30 about \"the new year\" (the writer asked you to).",
            agendaLines(listOf(plan("p","the new year",at(2026,12,30,9))),"reply",sunday,0L,zone).single().text)
    }

    @Test fun twoAtMostSoonestFirst(){
        val plans=listOf(plan("c","third",at(2026,12,24,9)),plan("a","first",at(2026,12,21,9)),plan("b","second",tuesday))
        assertEquals(listOf("You plan to write first tomorrow at 9 AM about \"first\" (the writer asked you to).",
            "You plan to write first on Tuesday at 9 AM about \"second\" (the writer asked you to)."),
            agendaLines(plans,"reply",sunday,0L,zone).map{it.text})
    }

    @Test fun onlyOpenWriteFirstPlansThatAreStillPlans(){
        val others=listOf(
            plan("alert","call the dentist",tuesday,mode="alert"),          // the writer's own reminder
            plan("todo","buy stamps",null,mode="todo"),                       // an undated to-do
            plan("written","the snow",tuesday,state="written"),               // already written
            plan("paused","the dock",tuesday,state="paused"),                 // Write first was turned off
            plan("claimed","the ferry",at(2026,12,20,19),attempt=sunday-60_000L),   // being written right now
            plan("undated","the kettle",null))
        assertEquals(emptyList<WorldLine>(),agendaLines(others,"reply",sunday,0L,zone))
        // The Write first letter this note goes with is never its own plan.
        assertEquals(emptyList<WorldLine>(),agendaLines(listOf(plan("first","how the interview went",tuesday)),"first",sunday,0L,zone))
        assertEquals(emptyList<WorldLine>(),agendaLines(emptyList(),"reply",sunday,0L,zone))
    }

    // Its time came while the writer's letter was in progress: it goes between turns, so it is still to come.
    @Test fun aPlanWhoseTimeHasComeHasNotGoneYet(){
        assertEquals("You planned to write first today at 7 PM about \"the aquarium\" (the writer asked you to); that letter hasn't gone yet.",
            agendaLines(listOf(plan("p","the aquarium",at(2026,12,20,19))),"reply",sunday,0L,zone).single().text)
    }

    // The writer's words are quoted on one line; a long topic has a short form for a tight note.
    @Test fun topicsAreQuotedAndLongOnesShortened(){
        val long="what the doctor said about the knee, and whether the walk around the lake in January still makes sense after all"
        val line=agendaLines(listOf(plan("p",long,tuesday)),"reply",sunday,0L,zone).single()
        assertEquals("You plan to write first on Tuesday at 9 AM about ${worldQuote(long)} (the writer asked you to).",line.text)
        assertEquals("You plan to write first on Tuesday at 9 AM about ${worldQuote(long,60)} (the writer asked you to).",line.short)
        assertNull(agendaLines(listOf(plan("p","short",tuesday)),"reply",sunday,0L,zone).single().short)
        assertEquals("You plan to write first on Tuesday at 9 AM about \"she said \\\"soon\\\"\" (the writer asked you to).",
            agendaLines(listOf(plan("p","she said \"soon\"\n",tuesday)),"reply",sunday,0L,zone).single().text)
    }
}
