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

    // design-015 D6: a reminder or a to-do the app set from her letter is news once; when it was set is its tape line's time.
    @Test fun whatTheAppSetFromHerLetter(){
        val reminder=plan("r","call the landlord",at(2026,12,20,17),mode="alert",origin="model")
        val todo=plan("t","buy stamps",null,mode="todo",origin="model")
        val set=mapOf("r" to at(2026,12,20,9,1),"t" to at(2026,12,20,9,2))
        val noon=at(2026,12,20,12)
        val told=at(2026,12,20,9)
        val lines=agendaNews(listOf(todo,reminder),set,noon,told,zone)
        assertEquals(listOf("From your last letter the app set the writer a reminder, \"call the landlord\", today at 5 PM.",
            "From your last letter the app added a to-do for the writer, \"buy stamps\"."),lines.map{it.text})
        assertEquals(listOf(Tier.NEWS,Tier.NEWS),lines.map{it.tier})
        assertEquals(listOf(set["r"],set["t"]),lines.map{it.at})
        // Told already, the writer's own, cancelled since, a Write first letter, or without its tape line: no news.
        assertEquals(emptyList<WorldLine>(),agendaNews(listOf(reminder,todo),set,noon,at(2026,12,20,10),zone))
        for(p in listOf(reminder.copy(origin="me"),reminder.copy(state="cancelled"),reminder.copy(mode="wake")))
            assertEquals(p.toString(),emptyList<WorldLine>(),agendaNews(listOf(p),set,noon,told,zone))
        assertEquals(emptyList<WorldLine>(),agendaNews(listOf(reminder),emptyMap(),noon,told,zone))
        // One that has rung is still what the app set; another day says its day.
        assertEquals("From your last letter the app set the writer a reminder, \"call the landlord\", on Tuesday at 5 PM.",
            agendaNews(listOf(reminder.copy(due=at(2026,12,22,17),state="due")),set,noon,told,zone).single().text)
        // Three at most, the newest.
        val many=(1..4).map{plan("m$it","task $it",null,mode="todo",origin="model")}
        assertEquals(listOf("task 2","task 3","task 4"),agendaNews(many,many.associate{it.id to at(2026,12,20,9,it.id.drop(1).toInt())},noon,told,zone)
            .map{it.text.substringAfter('"').substringBefore('"')})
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
