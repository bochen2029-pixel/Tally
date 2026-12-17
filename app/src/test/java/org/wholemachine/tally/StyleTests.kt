package org.wholemachine.tally

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class StyleTests {
    val p="  My original voice\n"
    val origin=Exchange("past","When I was little, my father would give me one screw to hold.","He wanted you nearby.")
    val current="I found the old toolbox today. There's an envelope of little screws from when I was eight."
    val tail=(1..4).map{Exchange("t"+it,"A card for the station "+it,"Saved.")}
    val book=LetterBook("a",p,listOf(origin)+tail,0,listOf(p),memory=MemoryProfile(true,4),
        replies=ReplySettings(LengthMode.AUTO,ReviewMode.FIRST,weak=true))
    val normal=conversation(book,current,true)
    fun pick(text:String,m:LengthMode=LengthMode.AUTO,b:LetterBook=book,spoken:Boolean=false,allow:Boolean=false)=
        chooseStyle(b,conversation(b,text,true),m,spoken,allow)
    @Test fun chooseAccordingToIntent(){
        assertEquals(Pace.FREE,pick("What would make you change your mind?").pace)
        assertEquals(Pace.LONG,pick("Help me weigh the trade-offs.").pace)
        assertEquals(Pace.SHORT,pick("Really?").pace)
        assertEquals(Pace.LISTEN,pick("Just sit with that a second. I don’t need advice.").pace)
        assertEquals(Pace.SHORT,pick("Was it copper?",spoken=true).pace)
        assertEquals(Pace.FREE,pick("Was it copper?").pace)
    }
    @Test fun explicitTurnOverridesDefaults(){
        assertEquals(Pace.DIRECT,pick("I want the answer in detail.",LengthMode.BRIEF).pace)
        assertEquals(Pace.DIRECT,pick("Give me one line.",LengthMode.DETAILED).pace)
        assertEquals(Pace.DIRECT,pick("Return only JSON",LengthMode.BRIEF).pace)
        assertEquals(Pace.LISTEN,pick("I'm just venting.",LengthMode.DETAILED).pace)
        assertEquals(Pace.SHORT,pick(current,LengthMode.BRIEF).pace)
        assertEquals(Pace.LONG,pick(current,LengthMode.DETAILED).pace)
    }
    @Test fun userPreferenceSurvivesTrimOnlyWhenAllowed(){
        val b=book.copy(letters=listOf(origin.copy(user="Let's talk in short replies."))+tail)
        val s="Could a clock enjoy the night?"
        assertEquals(Pace.FREE,pick(s,b=b).pace)
        assertEquals(Pace.SHORT,pick(s,b=b,allow=true).pace)
        val removed=b.copy(memory=b.memory.copy(marks=mapOf("past" to Marking.EXCLUDE)))
        assertEquals(Pace.FREE,pick(s,b=removed,allow=true).pace)
        assertEquals(Pace.FREE,pick(s,b=b.copy(versions=listOf(p,"new")),allow=true).pace)
        assertEquals(Pace.FREE,pick(s,b=b.copy(letters=b.letters+Exchange("reset","Back to normal.","Okay.")),allow=true).pace)
        assertEquals(Pace.DIRECT,pick("Now go deeper.",b=b,allow=true).pace)
    }
    @Test fun guidanceIsEphemeral(){
        val f=normal.withCue(Pace.SHORT.cue)
        val messages=Json.parseToJsonElement(f.body()).jsonObject["messages"]!!.jsonArray
        assertEquals(p,messages.first().jsonObject["content"]!!.jsonPrimitive.content)
        assertEquals(Pace.SHORT.cue+"\n\n"+current,messages.last().jsonObject["content"]!!.jsonPrimitive.content)
        assertEquals(current,normal.fresh)
        assertEquals(normal.body(),normal.withCue(pick(current,LengthMode.ORIGINAL).pace.cue).body())
        val photo=normal.copy(jpeg="abcd")
        assertEquals(photo,photo.withCue(Pace.LONG.cue))
        val huge=normal.copy(fresh="z".repeat(MAX_LETTER))
        assertEquals(huge,huge.withCue(Pace.LONG.cue))
    }
    @Test fun settingsFailClosedAndRoundTrip(){
        val value=ReplySettings(LengthMode.AUTO,ReviewMode.FIRST,99,250,true,true)
        assertEquals(value,ReplySettings.read(value.packed))
        assertEquals(ReviewMode.OFF,ReplySettings.read(value.packed.replace("99","10")).review)
        assertEquals(ReviewMode.OFF,ReplySettings.read("OFF").review)
        val note=ReplyNote("t",Pace.SHORT,Outcome.OBSERVED,Verdict(Repair.SHORTEN,.96,.952))
        assertEquals(note,ReplyNote.read(note.packed))
        assertNull(ReplyNote.read("bad"))
    }
    @Test fun optionProbabilityControlsPolicy(){
        val best=Verdict(Repair.RESTORE,.96,.21)
        assertTrue(retryPermitted(best,95,250,250,false,false))
        assertFalse(retryPermitted(best.copy(probability=.85,confidence=.99),95,10,250,false,false))
        assertFalse(retryPermitted(best,95,251,250,false,false))
        assertFalse(retryPermitted(best,95,1,250,true,false))
        assertFalse(retryPermitted(best,95,1,250,false,true))
        assertFalse(retryPermitted(best.copy(repair=Repair.KEEP),95,1,250,false,false))
        assertFalse(retryPermitted(null,95,1,250,false,false))
    }
    @Test fun validateTypedAnswers(){
        // The live service's shape, with its model, type and usage fields.
        val json="""{"model":"jev-1.14.0","answers":{"repair":{"type":"choice","choice":"quiet","confidence":0.952,"probabilities":{"keep":0.02,"correct":0.0,"ground":0.02,"quiet":0.96,"shorten":0.0,"restore":0.0}}},"usage":{"input_tokens":573,"output_tokens":61}}"""
        assertEquals(Repair.QUIET,verdict(json)?.repair)
        assertNull(verdict(json.replace("quiet","run_code")))
        assertNull(verdict(json.replace("0.96","1.01")))
        assertNull(verdict(json.replace("0.96","0.1")))
        assertNull(verdict(json.replace("0.952","-1")))
        assertNull(verdict("""{"answers":{}}"""))
    }
    @Test fun secondReaderCanRetrieveOnlyARealCandidate(){
        val s=pick(current)
        val input=reviewInput(book,normal,s,true)
        assertEquals(origin,input.clue)
        val revised=input.repaired(Repair.RESTORE)!!
        assertEquals(origin,revised.pairs.first())
        assertEquals(listOf(Recall(origin.id,RecallReason.REVIEWED)),revised.recalled)
        assertFalse(input.payload("Here.").contains("My original voice"))
        assertTrue(input.payload("Here.").contains("my father"))
        assertNull(reviewInput(book,normal,s,false).clue)
        assertNull(reviewInput(book.copy(replies=book.replies.copy(weak=false)),normal,s,true).clue)
        val x=book.copy(memory=book.memory.copy(marks=mapOf("past" to Marking.EXCLUDE)))
        assertNull(reviewInput(x,conversation(x,current,true),s,true).clue)
        assertNull(input.repaired(Repair.QUIET))
        assertNull(input.repaired(Repair.CORRECT))
        assertNull(input.repaired(Repair.SHORTEN))
    }
    @Test fun sensitiveAndPhotoDraftsStayOut(){
        val d=reviewInput(book,normal,pick(current),false)
        assertFalse(d.eligible("Here is the API key."))
        assertFalse(d.copy(base=normal.copy(fresh="What's my password?")).eligible("no"))
        assertFalse(d.copy(base=normal.copy(jpeg="xx")).eligible("no"))
        assertFalse(d.eligible("X".repeat(6001)))
        assertTrue(d.eligible("You kept them."))
    }
    @Test fun keepOnlyOneUnambiguousOlderMatch(){
        val twin=origin.copy(id="second",user="I found a screw in the chair.")
        val ambiguous=book.copy(letters=listOf(origin,twin)+tail)
        assertNull(reviewInput(ambiguous,conversation(ambiguous,current,true),pick(current),true).clue)
        val falseHit=book.copy(letters=listOf(origin.copy(user="The lighthouse is called Nell."))+tail)
        val question="The star is called Harold."
        assertNull(reviewInput(falseHit,conversation(falseHit,question,true),pick(question),true).clue)
    }
    @Test fun aCorrectionCannotReplaceTheQuestion(){
        val e=origin.copy(user="Correction. The keeper never speaks. Give me an entrance.")
        val f=Frame(p,listOf(e),"Why is he on the stairs?",0)
        val revision=ReviewInput(f,pick(current),listOf(e)).repaired(Repair.CORRECT)!!
        assertTrue(revision.fresh.contains("The keeper never speaks."))
        assertTrue(revision.fresh.endsWith(f.fresh))
        assertFalse(revision.fresh.contains("Give me an entrance."))
        assertEquals(f.prompt,revision.prompt)
    }
}
