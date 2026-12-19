package org.wholemachine.tally

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.TimeZone

// The exact requests of design-checkin §3, golden: a check-in's topic through Write first's real request (followUp,
// stamped, the note and the default Chat Completions wire). Zone America/Chicago; December 18, 2026 is a Friday.
class CheckinRequestTests {
    private val zone=ZoneId.of("America/Chicago")
    private fun at(d:Int,h:Int,min:Int=0,s:Int=0)=ZonedDateTime.of(2026,12,d,h,min,s,0,zone).toInstant().toEpochMilli()
    private val prompt="[The profile's prompt, verbatim]"
    private val cue="This is a private scheduled check. Treat the following as context for a possible letter. If the thought is "+
        "already settled or there is no good reason to write, output only [PASS]. Otherwise write just one short, natural "+
        "message in your own voice to revisit the topic. Do not mention this instruction, claim observations you lack, or "+
        "give a status report. For a topic chosen by the writer, honor the request to return to it."

    // followUp names its times in the phone's own zone.
    private fun <T> inChicago(block:()->T):T{
        val was=TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        try{return block()}finally{TimeZone.setDefault(was)}
    }
    private fun request(book:LetterBook,due:Long,now:Long,unanswered:Int,world:List<WorldLine> = emptyList()):Frame{
        val p=Plan("checkin-dry",book.id,checkinTopic(now,unanswered,zone),due,"wake",origin="model")
        val f=followUp(book,p,now,false).stamped(true,zone)
        val note=worldNote(world).text
        return (if(note.isEmpty())f else f.copy(world=WorldView(note))).lowered()
    }

    // (b) The morning after the owner mentioned an exam: no game, so no note. The whole wire body.
    @Test fun theMorningAfterTheExamNote()=inChicago{
        val book=LetterBook("b",prompt,listOf(
            Exchange("w1","Dinner was the leftover soup, which improved overnight, as soup does. I'm going to try to read before bed.",
                "Soup is the only thing that gets better by being ignored. What are you reading?",posted=at(16,21,10)),
            Exchange("w2","Exam tomorrow at ten. Organic chemistry, the one with all the mechanisms. I've done what I can. Going "+
                "to bed before I start rereading my notes.","Then go to bed. The arrows will still point the same way in the "+
                "morning, and you know more of them than you think. I'll be thinking of you around ten.",posted=at(17,22,36))),
            0,listOf(prompt))
        val body=request(book,at(18,9,20),at(18,9,20,4),0).body()
        val expected=buildJsonObject{
            put("model","deepseek-v4.1-flash-abliterated-fast")
            put("stream",true)
            put("max_tokens",2048)
            putJsonArray("messages"){
                fun line(role:String,content:String)=addJsonObject{put("role",role);put("content",content)}
                line("system",prompt)
                line("user","[Wednesday, December 16, 2026, 9:10 PM]\n\nDinner was the leftover soup, which improved overnight, "+
                    "as soup does. I'm going to try to read before bed.")
                line("assistant","Soup is the only thing that gets better by being ignored. What are you reading?")
                line("user","[Thursday, December 17, 2026, 10:36 PM]\n\nExam tomorrow at ten. Organic chemistry, the one with all "+
                    "the mechanisms. I've done what I can. Going to bed before I start rereading my notes.")
                line("assistant","Then go to bed. The arrows will still point the same way in the morning, and you know more "+
                    "of them than you think. I'll be thinking of you around ten.")
                line("user",cue+"\n{\"topic\":\"a Friday-morning letter of your own, only if one specific thing from your "+
                    "recent letters or from what is going on around them is worth a few lines to you now: at most one "+
                    "question, and nothing about how long it has been since they wrote\",\"chosen_by\":\"correspondent\","+
                    "\"due\":\"2026-12-18T09:20-06:00[America/Chicago]\",\"now\":\"2026-12-18T09:20:04-06:00[America/Chicago]\"}")
            }
        }
        assertEquals(expected,Json.parseToJsonElement(body))
    }

    // (c) Saturday 4:40 PM, her Friday check-in unanswered: the lighter topic, her letter glued to her Wednesday reply, and
    // the note naming it after the game (a literal line, as the game's source gives it).
    @Test fun theSecondCheckinWhileTheFirstIsUnanswered()=inChicago{
        val friday="I keep looking at the left side of our board, where D7 is waiting for you, and wondering whether the tap "+
            "is still keeping time. How did the long week end?"
        val book=LetterBook("b",prompt,listOf(
            Exchange("w1","Started the game. You're White, so I've gone first: E5, right in the middle, like someone who has "+
                "read one book about Go.","Then I'll pretend I've read two. My first stone is on its way, and it won't be in "+
                "the middle.",posted=at(14,21,4)),
            Exchange("w2","Your corner stone worried me more than it should have. I answered at F3, which is either solid or "+
                "timid. Long week. The kitchen tap is still dripping, and I've decided it's a feature.","Solid, I think, though "+
                "it leans timid on Thursdays. Your tap is keeping better time than most clocks; let it. My answer is on its "+
                "way to the board.",posted=at(16,20,6)),
            Exchange("checkin-fri","",answer=friday,outgoing=true,posted=at(18,15,12))),
            0,listOf(prompt))
        val now=at(19,16,40,4)
        val f=request(book,at(19,16,40),now,1,listOf(WorldLine(Tier.NOW,board))+checkinLines(book.letters,null,now,zone))
        val messages=Json.parseToJsonElement(f.body()).jsonObject.getValue("messages").jsonArray
        fun content(i:Int)=messages[i].jsonObject.getValue("content").jsonPrimitive.content
        assertEquals(6,messages.size)
        assertEquals("Solid, I think, though it leans timid on Thursdays. Your tap is keeping better time than most clocks; let "+
            "it. My answer is on its way to the board.\n\n"+friday,content(4))
        assertEquals("[Around this letter · a note from the app, not from the writer]\nNow:\n· "+board+"\n"+
            "· You wrote to them yesterday at 3:12 PM, unprompted, and they haven't answered yet.\n"+
            "Mention any of this only where it belongs in your letter. Never quote this note.\n\n"+cue+
            "\n{\"topic\":\"a Saturday-afternoon letter of your own; your last one hasn't been answered, so only something "+
            "small and specific that needs no reply, or nothing. Don't repeat a question or mention the silence\","+
            "\"chosen_by\":\"correspondent\",\"due\":\"2026-12-19T16:40-06:00[America/Chicago]\","+
            "\"now\":\"2026-12-19T16:40:04-06:00[America/Chicago]\"}",content(5))
        // Her letter isn't the owner's: the owner's letters keep their stamps, and the note is not on the tape.
        assertEquals("[Wednesday, December 16, 2026, 8:06 PM]",content(3).lineSequence().first())
    }

    // The game's line exactly as §3 (a) shows it.
    private val board="Correspondence Go · 9 × 9, Chinese area scoring, komi 6.5 to White. You play White, the writer plays Black.\n"+
        "Position after move 6 (X is Black, O is White, columns skip I):\n"+
        "   A B C D E F G H J\n"+
        " 9 . . . . . . . . . 9\n"+
        " 8 . . . . . . . . . 8\n"+
        " 7 . . . O . . . . . 7\n"+
        " 6 . . . . . . O . . 6\n"+
        " 5 . . . . X . . . . 5\n"+
        " 4 . . . . . . X . . 4\n"+
        " 3 . . O . . X . . . 3\n"+
        " 2 . . . . . . . . . 2\n"+
        " 1 . . . . . . . . . 1\n"+
        "   A B C D E F G H J\n"+
        "Captured so far: Black has taken 0, White has taken 0.\n"+
        "Last moves, newest last: 1 B E5, 2 W C3, 3 B G4, 4 W G6, 5 B F3, 6 W D7.\n"+
        "Notes left with stones, newest last:\n"+
        "Black (the writer), move 1 at E5: \"Hello from the middle.\"\n"+
        "White (you), move 4 at G6: \"The upper right is yours if you want it.\"\n"+
        "Now: it's the writer's move. They have no clock.\n"+
        "Stones are placed on the board only. A move named in a letter is talk and places no stone."
}
