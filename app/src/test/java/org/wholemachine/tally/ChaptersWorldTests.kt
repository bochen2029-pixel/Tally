package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*

// Chapters as Tally's world tells them (ChaptersWorld.kt): the chapter a new letter falls in. Zone America/Chicago,
// the design's Thursday moved back a day (December 17, 2026).
class ChaptersWorldTests {
    private val zone=ZoneId.of("America/Chicago")
    private fun at(y:Int,m:Int,d:Int,h:Int=20)=ZonedDateTime.of(y,m,d,h,0,0,0,zone)
    private fun letter(id:String,t:ZonedDateTime)=Exchange(id,"A letter.","A reply.",posted=t.toInstant().toEpochMilli(),offset=t.offset.id)
    private val now=at(2026,12,17,21).toInstant().toEpochMilli()
    private val letters=listOf(letter("e1",at(2026,11,20)),letter("e2",at(2026,11,28)),letter("e3",at(2026,12,2)),
        letter("e4",at(2026,12,9)),letter("e5",at(2026,12,16)))
    private fun book(list:List<Exchange> = letters,marks:Map<String,Marking> = emptyMap())=
        LetterBook("b","You are Tally.",list,0,listOf("You are Tally."),memory=MemoryProfile(marks=marks))
    private fun lines(b:LetterBook,chapters:List<Chapter>,at:Long=now)=chaptersLines(b,chapters,at,zone)

    @Test fun theSituationInTheDesignsWords(){
        val l=lines(book(),listOf(Chapter("e1","The first frost"),Chapter("e3","The winter of the lake house"))).single()
        assertEquals("This part of your correspondence is the chapter \"The winter of the lake house\", since December 2.",l.text)
        assertEquals(Tier.AMBIENT,l.tier)
        assertNull(l.short)
    }

    @Test fun theTitleAsChatShowsItAndTheYearWhenItIsAnother(){
        // A title that follows its dates reads as it does in chat.
        assertEquals("This part of your correspondence is the chapter \"December 2026\", since December 2.",
            lines(book(),listOf(Chapter("e1","The first frost"),Chapter("e3","",dated=true))).single().text)
        // In the new year it says which December.
        assertEquals("This part of your correspondence is the chapter \"The winter of the lake house\", since December 2, 2026.",
            lines(book(),listOf(Chapter("e3","The winter of the lake house")),at(2027,1,4,9).toInstant().toEpochMilli()).single().text)
        // A chapter whose first letter is excluded in Memory opens at its next letter in view.
        assertEquals("This part of your correspondence is the chapter \"The winter of the lake house\", since December 9.",
            lines(book(marks=mapOf("e3" to Marking.EXCLUDE)),listOf(Chapter("e3","The winter of the lake house"))).single().text)
    }

    @Test fun nothingWhenTheNextLetterWouldOpenAChapterNotInView(){
        // The last chapter's letters are all excluded: the next letter joins it, but chat shows it nowhere yet.
        val marks=mapOf("e4" to Marking.EXCLUDE,"e5" to Marking.EXCLUDE)
        assertEquals(emptyList<WorldLine>(),lines(book(marks=marks),listOf(Chapter("e1","The first frost"),Chapter("e4","Ice"))))
        // The same chapters with those letters in view.
        assertEquals("This part of your correspondence is the chapter \"Ice\", since December 9.",
            lines(book(),listOf(Chapter("e1","The first frost"),Chapter("e4","Ice"))).single().text)
    }

    @Test fun noChaptersNoLines(){
        assertEquals(emptyList<WorldLine>(),lines(book(),emptyList()))
        assertEquals(emptyList<WorldLine>(),lines(book(),listOf(Chapter("elsewhere","Another profile's chapter"))))
        assertEquals(emptyList<WorldLine>(),lines(book(emptyList()),listOf(Chapter("e1","The first frost"))))
    }
}
