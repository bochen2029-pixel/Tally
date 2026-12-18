package org.wholemachine.tally

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class ChapterTests {
    private val zone=ZoneId.of("America/Chicago")
    private val dayMs=86_400_000L
    private fun time(month:Int,day:Int,year:Int=2026)=ZonedDateTime.of(year,month,day,10,0,0,0,zone)
    private fun x(id:String,month:Int,day:Int,year:Int=2026,user:String="Letter $id.",answer:String="Reply $id.")=
        Exchange(id,user,answer,posted=time(month,day,year).toInstant().toEpochMilli(),offset=time(month,day,year).offset.id)
    private fun book(letters:List<Exchange>,marks:Map<String,Marking> = emptyMap())=
        LetterBook("b","You are Tally. Private marker: lantern ledger 41.",letters,0,listOf("p"),name="Juniper",memory=MemoryProfile(marks=marks))
    // Four letters in early September, three at its end after three quiet weeks, three in November after six.
    private val a=listOf(x("a1",9,3),x("a2",9,4),x("a3",9,5),x("a4",9,6))
    private val b=listOf(x("b1",9,27),x("b2",9,28),x("b3",9,29))
    private val c=listOf(x("c1",11,10),x("c2",11,11),x("c3",11,12))
    private val all=a+b+c
    private val three=listOf(Chapter("a1","One"),Chapter("b1","Two",note="The long way round"),Chapter("c1","Three"))
    private fun ids(spans:List<ChapterSpan>)=spans.map{s->s.letters.map{it.id}}

    @Test fun pausesProposeBreaks(){
        val found=pauseBreaks(all)
        assertEquals(listOf("a1","b1","c1"),found.map{it.start})
        assertEquals(listOf(0,21,42),found.map{it.days})
        // No pause, no proposal: not even one chapter for everything.
        assertTrue(pauseBreaks(a).isEmpty())
        assertTrue(pauseBreaks(emptyList()).isEmpty())
        // Fourteen days to the minute count. A minute less doesn't.
        fun run(gap:Long)=(0..5).map{i->Exchange("e$i","q","r",posted=1_800_000_000_000L+i*dayMs+(if(i>=3)gap else 0L))}
        assertEquals(listOf("e0","e3"),pauseBreaks(run(13*dayMs)).map{it.start})
        assertEquals(14,pauseBreaks(run(13*dayMs)).last().days)
        assertTrue(pauseBreaks(run(13*dayMs-60_000L)).isEmpty())
        // A letter without a date is never the edge of a pause.
        assertTrue(pauseBreaks(a+b.map{it.copy(posted=0)}).isEmpty())
    }

    @Test fun noProposedChapterIsShorterThanThreeExchanges(){
        // Two letters, then a pause: the first part would be too short.
        assertTrue(pauseBreaks(a.take(2)+b+c.take(1)).none{it.start=="b1"})
        assertTrue(pauseBreaks(a.take(2)+b).isEmpty())
        // A pause two letters before the end: the last part would be too short.
        assertTrue(pauseBreaks(a+b.take(2)).isEmpty())
        assertEquals(listOf("a1","b1"),pauseBreaks(a+b).map{it.start})
        // Two pauses one letter apart: the longer silence keeps its break.
        val close=a.take(3)+x("m",9,25)+listOf(x("n1",10,25),x("n2",10,26),x("n3",10,27))
        assertEquals(listOf("a1","n1"),pauseBreaks(close).map{it.start})
        assertEquals(listOf(0,30),pauseBreaks(close).map{it.days})
        // Every part of a proposal has three exchanges or more.
        val found=pauseBreaks(all).map{it.start}
        val sizes=chapterSpans(all,found.map{Chapter(it,"",dated=true)},all,zone).map{it.letters.size}
        assertEquals(listOf(4,3,3),sizes)
    }

    @Test fun pausesLeaveExistingChaptersAlone(){
        // A chapter already opens at the first pause: only the second is proposed, and the letters before get one too.
        assertEquals(listOf("a1","c1"),pauseBreaks(all,setOf("b1")).map{it.start})
        assertTrue(pauseBreaks(all,setOf("a1","b1","c1")).isEmpty())
        assertEquals(listOf("c1"),pauseBreaks(all,setOf("a1","b1")).map{it.start})
        // A chapter the owner started at the second letter: no chapter of one letter is proposed in front of it.
        assertEquals(listOf("b1","c1"),pauseBreaks(all,setOf("a2")).map{it.start})
        // A pause too close to a chapter the owner started is passed over.
        assertEquals(listOf("a1","c1"),pauseBreaks(all,setOf("a4")).map{it.start})
        assertTrue(pauseBreaks(all,setOf("b2")).isEmpty())
    }

    @Test fun titlesByDates(){
        fun d(m:Int,day:Int,y:Int=2026)=LocalDate.of(y,m,day)
        assertEquals("December 2026",chapterDates(d(12,3),d(12,19),false))
        assertEquals("December 3 to 19, 2026",chapterDates(d(12,3),d(12,19),true))
        assertEquals("December 3, 2026",chapterDates(d(12,3),d(12,3),true))
        assertEquals("December 2026",chapterDates(d(12,3),d(12,3),false))
        assertEquals("October to December 2026",chapterDates(d(10,20),d(12,5),false))
        assertEquals("October 20 to December 5, 2026",chapterDates(d(10,20),d(12,5),true))
        assertEquals("November 2026 to February 2027",chapterDates(d(11,20),d(2,3,2027),false))
        assertEquals("November 20, 2026 to February 3, 2027",chapterDates(d(11,20),d(2,3,2027),true))
        // Two chapters inside one September are told apart by their days. November has its month to itself.
        val dated=listOf("a1","b1","c1").map{Chapter(it,"",dated=true)}
        assertEquals(listOf("September 3 to 6, 2026","September 27 to 29, 2026","November 2026"),chapterSpans(all,dated,all,zone).map{it.title})
        assertEquals(listOf("September 2026","November 2026"),chapterSpans(all,listOf(dated[0],dated[2]),all,zone).map{it.title})
        // A dated title follows the letters as they arrive. A given one stays.
        val later=all+x("d1",12,2)
        assertEquals("November to December 2026",chapterSpans(later,dated,later,zone).last().title)
        assertEquals("Three",chapterSpans(later,three,later,zone).last().title)
        assertEquals("November 10 to December 2, 2026",chapterSpans(later,three,later,zone).last().dates)
        // Without a date to go by, the kept words stand, and failing those a plain name.
        val undated=listOf(Exchange("u1","q","r"),Exchange("u2","q","r"))
        assertEquals("Kept words",chapterSpans(undated,listOf(Chapter("u1","Kept words",dated=true)),undated,zone).single().title)
        assertEquals("Chapter 1",chapterSpans(undated,listOf(Chapter("u1","",dated=true)),undated,zone).single().title)
    }

    @Test fun lettersBelongToTheChapterBeforeThem(){
        val spans=chapterSpans(all,three,all,zone)
        assertEquals(listOf("One","Two","Three"),spans.map{it.title})
        assertEquals(listOf(a.map{it.id},b.map{it.id},c.map{it.id}),ids(spans))
        assertEquals(listOf(8,6,6),spans.map{it.count})
        assertEquals("September 3 to 6, 2026",spans[0].dates)
        assertEquals("The long way round",spans[1].chapter.note)
        // The order they are kept in doesn't matter, and a chapter for a letter that isn't here is nothing.
        assertEquals(ids(spans),ids(chapterSpans(all,three.reversed()+Chapter("gone","Ghost"),all,zone)))
        // Letters after the last chapter's start belong to it. Letters before the first chapter belong to none.
        val more=all+x("d1",12,2)+Exchange("o","",answer="Thinking of the lake.",outgoing=true,posted=time(12,3).toInstant().toEpochMilli())
        assertEquals(listOf("c1","c2","c3","d1","o"),ids(chapterSpans(more,three,more,zone)).last())
        assertEquals(9,chapterSpans(more,three,more,zone).last().count)
        val late=chapterSpans(all,three.drop(1),all,zone)
        assertEquals(listOf("b1","c1"),late.map{it.first.id})
        assertTrue(chapterSpans(all,emptyList(),all,zone).isEmpty())
        assertTrue(chapterSpans(all,three,emptyList(),zone).isEmpty())
        assertEquals(mapOf("a1" to "One","b1" to "Two","c1" to "Three"),book(all).chapterMarks(three,zone))
    }

    @Test fun aChapterMovesToTheNextVisibleExchange(){
        // Its first exchange is excluded in Memory: the chapter opens at the next one, and returns with the mark.
        val hidden=book(all,mapOf("b1" to Marking.EXCLUDE))
        assertEquals(mapOf("a1" to "One","b2" to "Two","c1" to "Three"),hidden.chapterMarks(three,zone))
        assertEquals(listOf("b2","b3"),ids(chapterSpans(hidden.letters,three,hidden.chapterLetters(),zone))[1])
        assertEquals(mapOf("a1" to "One","b1" to "Two","c1" to "Three"),book(all).chapterMarks(three,zone))
        // A letter Tally wrote right after an excluded exchange is hidden with it.
        val out=Exchange("o","",answer="One more thought.",outgoing=true,posted=time(9,27).toInstant().toEpochMilli()+3_600_000L)
        val withOut=book(a+b.take(1)+out+b.drop(1)+c,mapOf("b1" to Marking.EXCLUDE))
        assertEquals(listOf("b2","b3"),ids(chapterSpans(withOut.letters,three,withOut.chapterLetters(),zone))[1])
        // Set aside or still unanswered: no chapter opens there either.
        val aside=a+Exchange("s","A letter set aside.",abandoned=true)+Exchange("w","Still waiting.")+b
        val moved=chapterSpans(aside,listOf(Chapter("a1","One"),Chapter("s","Later")),book(aside).chapterLetters(),zone)
        assertEquals(listOf("a1","b1"),moved.map{it.first.id})
        assertEquals("Later",moved[1].title)
        // A chapter whose letters are all out of view isn't shown, and takes none from its neighbours.
        val both=listOf(Chapter("a1","One"),Chapter("b1","Hidden"),Chapter("b2","Shown"))
        assertEquals(listOf("One","Shown"),chapterSpans(hidden.letters,both,hidden.chapterLetters(),zone).map{it.title})
        // In a book that prints excluded letters, the chapter opens where it was put.
        val printed=hidden.volumeLetters(VolumeOptions(excluded=true),time(12,17).toInstant().toEpochMilli(),zone)
        assertEquals(listOf("a1","b1","c1"),chapterSpans(hidden.letters,three,printed,zone).map{it.first.id})
        // In a book that starts mid-chapter, the first letter printed opens the chapter it belongs to.
        val since=book(all).volumeLetters(VolumeOptions(VolumeRange.SINCE,LocalDate.of(2026,9,28).toEpochDay()),time(12,17).toInstant().toEpochMilli(),zone)
        assertEquals(listOf("b2" to "Two","c1" to "Three"),chapterSpans(all,three,since,zone).map{it.first.id to it.title})
    }

    @Test fun keptAsJson(){
        val list=listOf(Chapter("a1","One"),Chapter("b1","Say \"when\"",note="A note, with a comma"),Chapter("c1","November 2026",dated=true))
        assertEquals(list,decodeChapters(encodeChapters(list)))
        assertEquals("[]",encodeChapters(emptyList()))
        assertTrue(decodeChapters(null).isEmpty())
        assertTrue(decodeChapters("").isEmpty())
        assertTrue(decodeChapters("not json").isEmpty())
        assertTrue(decodeChapters("""{"start":"a1","title":"One"}""").isEmpty())
        // Rows without a start or a title are dropped, a second chapter at one exchange too, and long words are cut.
        val odd=decodeChapters("""[{"title":"No start"},{"start":"a1","title":" "},{"start":"b1","title":"Two"},{"start":"b1","title":"Again"},
            7,{"start":"c1","title":"","dated":true},{"start":"d1","title":"${"t".repeat(90)}","note":"${"n".repeat(200)}"}]""")
        assertEquals(listOf("b1","c1","d1"),odd.map{it.start})
        assertEquals("Two",odd[0].title)
        assertTrue(odd[1].dated)
        assertEquals(CHAPTER_TITLE,odd[2].title.length)
        assertEquals(CHAPTER_NOTE,odd[2].note.length)
        // What is kept follows the letters: in their order, one to an exchange, and nothing for a letter that isn't here.
        val tidy=book(all).tidyChapters(listOf(Chapter("c1","",dated=true),Chapter("gone","Ghost"),Chapter("a1","  First\n part "),Chapter("a1","Twice"),Chapter("b1"," ")),zone)
        assertEquals(listOf(Chapter("a1","First part"),Chapter("c1","November 2026",dated=true)),tidy)
        val named=book(all).namedChapters(listOf(Chapter("a1","",dated=true),Chapter("b1","Two",note="n")),zone)
        assertEquals(listOf(Chapter("a1","September 3 to 6, 2026"),Chapter("b1","Two",note="n")),named)
    }

    @Test fun mergingJoinsTheChapterAbove(){
        val whole=book(all)
        assertEquals(listOf("One","Three"),whole.mergeChapter(three,"b1").map{it.title})
        assertEquals(listOf(a.map{it.id}+b.map{it.id},c.map{it.id}),ids(chapterSpans(all,whole.mergeChapter(three,"b1"),all,zone)))
        // The first chapter has none above it: its letters go back to belonging to no chapter.
        assertEquals(listOf("Two","Three"),whole.mergeChapter(three,"a1").map{it.title})
        assertEquals(three,whole.mergeChapter(three,"zzz"))
        // A chapter with no letter in view sits between the two: it goes as well, or it would take the letters.
        val hidden=book(all,mapOf("b1" to Marking.EXCLUDE))
        val kept=listOf(Chapter("a1","One"),Chapter("b1","Hidden"),Chapter("b2","Two"),Chapter("c1","Three"))
        val merged=hidden.mergeChapter(kept,"b2")
        assertEquals(listOf("One","Three"),merged.map{it.title})
        assertEquals(listOf("One","Three"),chapterSpans(hidden.letters,merged,hidden.chapterLetters(),zone).map{it.title})
    }

    @Test fun theRequestCarriesDatesFirstLinesAndBreaksOnly(){
        val long="The ferry ran late again and I read on the pier until the lamps came on. ".repeat(6)
        val letters=a.take(1)+x("a2",9,4,user=long,answer="Reply\n\n   with   gaps.")+a.drop(2)+
            x("h",9,20,user="The secret orchard 7319 is behind the old mill.",answer="I will keep the orchard 7319 between us.")+
            Exchange("ho","",answer="About the orchard 7319 again.",outgoing=true,posted=time(9,20).toInstant().toEpochMilli()+3_600_000L)+
            b+Exchange("p","",answer="Lovely light on the dock.",photo="abc",posted=time(10,2).toInstant().toEpochMilli())+
            Exchange("o","",answer="A letter out of the blue.",outgoing=true,posted=time(10,3).toInstant().toEpochMilli())+c+
            Exchange("s","A set-aside comet 5521.",abandoned=true)+Exchange("w","Still waiting 8842.")
        val mixed=book(letters,mapOf("h" to Marking.EXCLUDE))
        val kept=listOf(Chapter("a1","One"),Chapter("h","Orchard",note="The long way round"),Chapter("c1","Three"))
        val ask=chapterAsk(mixed,kept,zone)!!
        assertEquals(12,ask.sent)
        assertEquals(12,ask.of)
        assertEquals(3,ask.breaks)
        assertEquals(listOf("a1","a2","a3","a4","b1","b2","b3","p","o","c1","c2","c3"),ask.ids)
        val f=ask.frame
        assertEquals(CHAPTER_NAMER,f.prompt)
        assertTrue(f.jsonOnly && f.pairs.isEmpty() && f.jpeg==null && f.recalled.isEmpty() && f.archiveNote.isEmpty() && f.dateline.isEmpty())
        val root=Json.parseToJsonElement(f.fresh).jsonObject
        assertEquals(setOf("exchanges","chapters"),root.keys)
        val sent=root.getValue("exchanges").jsonArray.map{it.jsonObject}
        assertEquals((1..12).toList(),sent.map{it.getValue("n").jsonPrimitive.int})
        assertEquals("2026-09-03",sent[0].word("date"))
        assertEquals("Letter a1.",sent[0].word("letter"))
        assertEquals("Reply a1.",sent[0].word("reply"))
        // The first 160 characters of each side, on one line.
        assertEquals(long.take(CHAPTER_EXCERPT).trim(),sent[1].word("letter"))
        assertEquals("Reply with gaps.",sent[1].word("reply"))
        assertTrue(sent.all{it.keys in setOf(setOf("n","date","letter","reply"),setOf("n","date","reply"))})
        assertEquals(PAST_PHOTO,sent[7].word("letter"))
        assertFalse(sent[8].containsKey("letter"))
        assertEquals("A letter out of the blue.",sent[8].word("reply"))
        assertEquals(sent.sumOf{it.word("letter").length+it.word("reply").length},ask.chars)
        // The breaks as they stand: the chapter kept at the excluded exchange opens at the next one that is sent.
        assertEquals(listOf(1 to "One",5 to "Orchard",10 to "Three"),
            root.getValue("chapters").jsonArray.map{it.jsonObject.getValue("start").jsonPrimitive.int to it.jsonObject.word("title")})
        assertTrue(root.getValue("chapters").jsonArray.all{it.jsonObject.keys==setOf("start","title")})
        // Nothing excluded, set aside or unanswered, no prompt, no note, on any wire.
        for(r in listOf(ModelRoute(),ModelRoute(ModelHost.OPENAI),ModelRoute(ModelHost.CLAUDE),ModelRoute(ModelHost.GEMINI),ModelRoute(ModelHost.DEEPSEEK))){
            val body=f.envelope(r)
            for(s in listOf("You name the chapters of a long correspondence","2026-11-12","Reply c3."))assertTrue(r.host.label+" lacks "+s,body.contains(s))
            for(s in listOf("7319","5521","8842","lantern ledger","The long way round"))assertFalse(r.host.label+" leaks "+s,body.contains(s))
        }
        assertNull(chapterAsk(book(emptyList()),three,zone))
        assertNull(chapterAsk(book(listOf(Exchange("w","Still waiting."))),three,zone))
        val none=chapterAsk(book(all),emptyList(),zone)!!
        assertEquals(0,none.breaks)
        assertTrue(Json.parseToJsonElement(none.frame.fresh).jsonObject.getValue("chapters").jsonArray.isEmpty())
        // A cut never leaves half a character behind.
        assertEquals("a".repeat(159),chapterExcerpt("a".repeat(159)+"😀 and more"))
        assertEquals("a".repeat(158)+"😀",chapterExcerpt("a".repeat(158)+"😀 and more"))
    }

    @Test fun oneRequestNeverCarriesMoreThanTheCap(){
        val many=(0 until 400).map{i->Exchange("e$i","q".repeat(300),"r".repeat(300),posted=1_800_000_000_000L+i*3_600_000L)}
        val kept=listOf(Chapter("e0","Start"),Chapter("e137","Middle"),Chapter("e399","End"))
        val ask=chapterAsk(book(many),kept,zone)!!
        assertEquals(400,ask.of)
        assertTrue(ask.chars.toString(),ask.chars<=CHAPTER_REQUEST)
        assertTrue(ask.sent.toString(),ask.sent in 120..150)
        assertEquals(ask.sent*2*CHAPTER_EXCERPT,ask.chars)
        // An even spread in order, with the first exchange of every chapter, and numbers that stand for what was sent.
        assertEquals(ask.ids.sortedBy{it.drop(1).toInt()},ask.ids)
        assertTrue(ask.ids.containsAll(listOf("e0","e137","e399")))
        assertEquals(3,ask.breaks)
        val root=Json.parseToJsonElement(ask.frame.fresh).jsonObject
        assertEquals(ask.sent,root.getValue("exchanges").jsonArray.size)
        assertEquals(listOf("e0","e137","e399"),root.getValue("chapters").jsonArray.map{ask.ids[it.jsonObject.getValue("start").jsonPrimitive.int-1]})
        val steps=ask.ids.map{it.drop(1).toInt()}.zipWithNext{p,q->q-p}
        assertTrue(steps.max().toString(),steps.max()<=4)
        // A short correspondence goes whole.
        val whole=chapterAsk(book(many.take(100)),kept.take(1),zone)!!
        assertEquals(100,whole.sent)
        assertEquals(32_000,whole.chars)
        // More chapters than one request holds: the newest stay, and the cap still holds.
        val crowded=chapterAsk(book(many),many.map{Chapter(it.id,"T")},zone)!!
        assertTrue(crowded.chars<=CHAPTER_REQUEST)
        assertEquals(150,crowded.sent)
        assertEquals("e399",crowded.ids.last())
    }

    @Test fun theDialogSaysWhatGoesWhere(){
        val ask=chapterAsk(book(all),three,zone)!!
        assertEquals("Refuseless · "+MODEL+" at api.refuseless.com receives, for each of 10 exchanges, its date and the first 160 characters of your letter and of the reply: "+
            "190 characters in all. One request carries at most 48,000 characters. It also receives your 3 chapter breaks and their titles. "+
            "Exchanges you excluded in Memory are left out. Not your prompt, memory, photos or chapter notes. One paid request. "+
            "Nothing changes until you review the answer.",chapterReview(ModelRoute(),ask))
        assertTrue(chapterReview(ModelRoute(ModelHost.OPENAI),chapterAsk(book(all),emptyList(),zone)!!)
            .startsWith("OpenAI · gpt-6.3-astra at api.openai.com receives, for each of 10 exchanges, "))
        assertTrue(chapterReview(ModelRoute(),chapterAsk(book(all),emptyList(),zone)!!).contains(" There are no chapter breaks to send yet. "))
        assertTrue(chapterReview(ModelRoute(),chapterAsk(book(all),three.take(1),zone)!!).contains(" It also receives your 1 chapter break and its title. "))
        assertTrue(chapterReview(ModelRoute(),chapterAsk(book(a.take(1)),emptyList(),zone)!!).contains(" receives, for the one exchange here, "))
        val many=(0 until 400).map{i->Exchange("e$i","q".repeat(300),"r".repeat(300),posted=1_800_000_000_000L+i*3_600_000L)}
        val wide=chapterAsk(book(many),emptyList(),zone)!!
        val text=chapterReview(ModelRoute(),wide)
        assertTrue(text,text.contains(" receives, for "+wide.sent+" of 400 exchanges, "))
        assertTrue(text,text.contains(" One request carries at most 48,000 characters, so an even spread of your exchanges goes. There are no chapter breaks to send yet. "))
        assertTrue(chapterReview(ModelRoute(),chapterAsk(book(many),listOf(Chapter("e9","Nine")),zone)!!)
            .contains(", so an even spread of your exchanges goes, with the first of every chapter. It also receives your 1 chapter break and its title. "))
    }

    @Test fun theAnswerIsReadDefensively(){
        val sent=listOf("a","b","c","d","e")
        fun read(raw:String)=parseChapterNames(raw,sent).map{it.start to it.title}
        assertEquals(listOf("a" to "The first winter","d" to "Learning the lake"),
            read("""{"chapters":[{"start":1,"title":"The first winter"},{"start":4,"title":"  Learning\n the   lake "}]}"""))
        // A provider without a JSON mode may fence the object, write a line around it, or write the number as words do.
        assertEquals(listOf("b" to "Night trains"),read("```json\n{\"chapters\":[{\"start\":\"2\",\"title\":\"Night trains\",\"why\":\"extra keys are ignored\"}]}\n```"))
        assertEquals(listOf("c" to "Ice on the pond"),read("Here you are:\n{\"chapters\":[{\"start\":3,\"title\":\"Ice on the pond\"}]}\nEnjoy."))
        assertEquals(listOf("e" to "t".repeat(CHAPTER_TITLE)),read("""{"chapters":[{"start":5,"title":"${"t".repeat(CHAPTER_TITLE)}"}]}"""))
        // A chapter at a letter that wasn't sent, a second one at the same letter, or one without a usable title is passed over.
        assertEquals(listOf("a" to "First","c" to "Third"),read("""{"chapters":[{"start":0,"title":"Zero"},{"start":1,"title":"First"},
            {"start":6,"title":"Six"},{"start":-2,"title":"Minus"},{"start":1.5,"title":"Half"},{"start":null,"title":"Null"},{"title":"No start"},7,
            {"start":3,"title":"Third"},{"start":3,"title":"Third again"},{"start":4,"title":""},{"start":5,"title":"  \n "},{"start":2},
            {"start":2,"title":12},{"start":2,"title":null},{"start":40,"title":"Forty"}]}"""))
        // Out of order, they are put in the order of the letters.
        assertEquals(listOf("b" to "Two","e" to "Five"),read("""{"chapters":[{"start":5,"title":"Five"},{"start":2,"title":"Two"}]}"""))
        // Quotation marks and a final period go. An ellipsis stays.
        assertEquals(listOf("a" to "The first winter","b" to "Waiting…","c" to "And then..."),
            read("""{"chapters":[{"start":1,"title":"“The first winter.”"},{"start":2,"title":"Waiting…"},{"start":3,"title":"And then..."}]}"""))
        assertEquals("The first winter",chapterTitle("\"The first winter\"."))
        assertEquals("\"Hello,\" she said",chapterTitle("\"Hello,\" she said"))
        // A title longer than 60 characters is cut after its last whole word, and loses a comma left at the end.
        val long="The winter we learned to read the ice by its colour and its sound on the shore"
        assertEquals("The winter we learned to read the ice by its colour and its",read("""{"chapters":[{"start":1,"title":"$long"}]}""").single().second)
        val comma="x".repeat(40)+" "+"y".repeat(10)+", "+"z".repeat(20)
        assertEquals("x".repeat(40)+" "+"y".repeat(10),read("""{"chapters":[{"start":1,"title":"$comma"}]}""").single().second)
        // One very long word is cut at the limit, never through the middle of a character.
        assertEquals("w".repeat(CHAPTER_TITLE),read("""{"chapters":[{"start":1,"title":"${"w".repeat(90)}"}]}""").single().second)
        assertEquals("a".repeat(59),chapterTitle("a".repeat(59)+"😀b"))
        assertTrue(listOf(long,comma,"w".repeat(90)).all{chapterTitle(it).length<=CHAPTER_TITLE})
        fun refused(raw:String,why:String){
            val e=assertThrows(raw,RequestIssue::class.java){parseChapterNames(raw,sent)}
            assertTrue(raw+" → "+e.human,e.human.contains(why))
        }
        // Malformed, or not the object asked for: a plain reason, and nothing to review.
        for(raw in listOf("","Here are your chapters!","[]","""[{"start":1,"title":"X"}]""","""{"chapters":"none"}""",
            """{"titles":[{"start":1,"title":"X"}]}""","""{"chapters":{"start":1,"title":"X"}}""","""{"chapters":[{"start":1,"title":"X"}"""))
            refused(raw,"wasn’t in the form")
        // The right form, but no chapter left to offer.
        for(raw in listOf("""{"chapters":[]}""","""{"chapters":[7]}""","""{"chapters":[{"start":40,"title":"X"}]}""",
            """{"chapters":[{"start":1,"title":""},{"start":2}]}"""))refused(raw,"no chapter this page could use")
    }

    @Test fun anAnswerOffersTitlesAndBreaksToReview(){
        val spans=chapterSpans(all,three,all,zone)
        val offers=nameOffers(spans,listOf(NamedChapter("a1","One"),NamedChapter("a3","A shelf by the window"),NamedChapter("b1","Night trains")))
        // The first title is unchanged, so it is no offer. The third chapter wasn't named: it stays.
        assertEquals(listOf(ChapterOffer("a3","A shelf by the window"),ChapterOffer("b1","Night trains","Two","b1")),offers)
        val kept=book(all).tidyChapters(applyOffers(three,offers),zone)
        assertEquals(listOf(Chapter("a1","One"),Chapter("a3","A shelf by the window"),Chapter("b1","Night trains",note="The long way round"),Chapter("c1","Three")),kept)
        // Unticked lines change nothing.
        assertEquals(three,applyOffers(three,emptyList()))
        assertEquals(listOf("One","Night trains","Three"),applyOffers(three,offers.drop(1)).map{it.title})
        // A chapter that moved off an excluded exchange is renamed where it is kept.
        val hidden=book(all,mapOf("b1" to Marking.EXCLUDE))
        val moved=nameOffers(chapterSpans(hidden.letters,three,hidden.chapterLetters(),zone),listOf(NamedChapter("b2","Night trains")))
        assertEquals(listOf(ChapterOffer("b2","Night trains","Two","b1")),moved)
        assertEquals(listOf("a1" to "One","b1" to "Night trains","c1" to "Three"),applyOffers(three,moved).map{it.start to it.title})
        // A title that follows its dates is given up for the name. The same words again are no offer.
        val dated=listOf(Chapter("a1","",dated=true),Chapter("c1","",dated=true))
        val named=nameOffers(chapterSpans(all,dated,all,zone),listOf(NamedChapter("a1","The lantern garden"),NamedChapter("c1","November 2026")))
        assertEquals(listOf(ChapterOffer("a1","The lantern garden","September 2026","a1")),named)
        assertEquals(listOf(Chapter("a1","The lantern garden"),Chapter("c1","November 2026",dated=true)),book(all).tidyChapters(applyOffers(dated,named),zone))
        // Breaks found by pauses are kept as chapters that follow their dates.
        val byPauses=book(all).tidyChapters(applyOffers(emptyList(),pauseOffers(pauseBreaks(all))),zone)
        assertEquals(listOf(Chapter("a1","September 3 to 6, 2026",dated=true),Chapter("b1","September 27 to 29, 2026",dated=true),
            Chapter("c1","November 2026",dated=true)),byPauses)
        assertEquals(listOf(0,21,42),pauseOffers(pauseBreaks(all)).map{it.days})
        // An answer that was paid for waits as JSON until it is kept or discarded.
        assertEquals(offers,decodeOffers(encodeOffers(offers)))
        assertTrue(decodeOffers(null).isEmpty())
        assertTrue(decodeOffers("not json").isEmpty())
        assertEquals(listOf("b1"),decodeOffers("""[{"start":"a1","title":""},{"title":"No start"},{"start":"b1","title":"Night trains"}]""").map{it.start})
    }

    @Test fun savedAsTextWithChapterHeadings(){
        val now=time(12,17).toInstant().toEpochMilli()
        val whole=book(all)
        fun text(o:VolumeOptions,of:LetterBook=whole)=StringBuilder().also{writeVolumeMarkdown(of,o,"0.13.0",now,it,zone)}.toString()
        // No chapters, or the option off: the text is what it always was.
        val plain=text(VolumeOptions())
        assertEquals(plain,text(VolumeOptions(chapters=emptyList())))
        assertEquals(plain,text(VolumeOptions(chapters=listOf(Chapter("gone","Ghost")))))
        assertTrue(plain.contains("\n## "+time(9,3).format(volumeDay)+"\n\n> Letter a1.\n"))
        assertFalse(plain.contains("###"))
        assertEquals(10,plain.lines().count{it.startsWith("## ")})
        // With chapters: a ## heading above each chapter's first letter, its note, and the days one level down.
        val md=text(VolumeOptions(chapters=book(all).namedChapters(listOf(Chapter("a1","",dated=true))+three.drop(1),zone)))
        assertTrue(md,md.contains("\n---\n\n## September 3 to 6, 2026\n\n### "+time(9,3).format(volumeDay)+"\n\n> Letter a1.\n"))
        assertTrue(md,md.contains("\n## Two\n\n*The long way round*\n\n### "+time(9,27).format(volumeDay)+"\n\n> Letter b1.\n"))
        assertTrue(md,md.contains("\n## Three\n\n### "+time(11,10).format(volumeDay)+"\n"))
        assertEquals(listOf("## September 3 to 6, 2026","## Two","## Three"),md.lines().filter{it.startsWith("## ")})
        assertEquals(10,md.lines().count{it.startsWith("### ")})
        // Apart from the headings and the note, the letters read the same.
        fun body(s:String)=s.lines().filter{it.isNotBlank() && !it.startsWith("#") && !it.startsWith("*The long")}
        assertEquals(body(plain),body(md))
        // A chapter that opens on the day of the letter before it still gets that day's heading under its own.
        val sameDay=book(listOf(x("m1",9,3),x("m2",9,3,user="Later that day."),x("m3",9,4)))
        val two=text(VolumeOptions(chapters=listOf(Chapter("m2","Afternoon"))),sameDay)
        assertTrue(two,two.contains("\n### "+time(9,3).format(volumeDay)+"\n\n> Letter m1.\n"))
        assertTrue(two,two.contains("\n## Afternoon\n\n### "+time(9,3).format(volumeDay)+"\n\n> Later that day.\n"))
        // A star in a note stays a star.
        assertTrue(text(VolumeOptions(chapters=listOf(Chapter("a1","One",note="Five * nights"))),book(all)).contains("\n*Five \\* nights*\n"))
    }

    // SQLite takes Android's text as UTF-16 and joins half of a surrogate pair to the character after it (Tape.kt).
    private fun throughSqlite(s:String)=buildString{
        var i=0
        while(i<s.length){
            val c=s[i].code
            if(c in 0xD800..0xDFFF && i+1<s.length){
                val d=s[i+1].code
                appendCodePoint((d and 0x3FF)+((c and 0x3F) shl 10)+(((c and 0x3C0)+0x40) shl 10))
                i+=2
            }else{append(s[i]);i++}
        }
    }

    @Test fun halfAnEmojiNeverCostsTheChapters(){
        val high=Char(0xD83D).toString()
        val face=high+Char(0xDE00)
        val gap=Char(0xFFFD).toString()
        // An emoji typed as the 60th character of a title was kept in half. SQLite joined the half to the quotation mark
        // after it, the JSON no longer read, and every chapter of the profile was gone, the answer waiting for review too.
        val cut=listOf(Chapter("a1","t".repeat(59)+high),Chapter("b1","Two",note="n".repeat(119)+high),Chapter("c1","Three "+face,dated=true))
        val back=decodeChapters(throughSqlite(encodeChapters(cut)))
        assertEquals(listOf("a1","b1","c1"),back.map{it.start})
        assertEquals(listOf("t".repeat(59)+gap,"Two","Three "+face),back.map{it.title})
        assertEquals("n".repeat(119)+gap,back[1].note)
        assertTrue(back[2].dated)
        // Whole characters are kept exactly as they were.
        assertEquals(three,decodeChapters(throughSqlite(encodeChapters(three))))
        val offers=listOf(ChapterOffer("a1","w".repeat(59)+high),ChapterOffer("b1","Night trains "+face,"Two","b1"))
        assertEquals(listOf(ChapterOffer("a1","w".repeat(59)+gap),offers[1]),decodeOffers(throughSqlite(encodeOffers(offers))))
        // The fields leave an emoji out whole at the limit instead of keeping half of it.
        assertEquals("t".repeat(59),chapterField("t".repeat(59)+face,CHAPTER_TITLE))
        assertEquals("t".repeat(58)+face,chapterField("t".repeat(58)+face+"t",CHAPTER_TITLE))
        assertEquals("n".repeat(119),chapterField("n".repeat(119)+face,CHAPTER_NOTE))
        assertEquals("On one line",chapterField("On one\nline",CHAPTER_TITLE))
    }

    @Test fun retrySendsTheRequestReadOnlyWhileNothingChanged(){
        val read=chapterAsk(book(all),three,zone)!!
        assertTrue(chapterAskSame(read,chapterAsk(book(all),three,zone)))
        // A note never goes, so a changed note leaves the request as it was.
        assertTrue(chapterAskSame(read,chapterAsk(book(all),listOf(three[0],three[1].copy(note="Another way round"),three[2]),zone)))
        // An exchange excluded in Memory after the request failed must not go with the retry.
        val hidden=chapterAsk(book(all,mapOf("b2" to Marking.EXCLUDE)),three,zone)!!
        assertFalse(hidden.ids.contains("b2"))
        assertFalse(chapterAskSame(read,hidden))
        // A chapter renamed, merged or removed since: an answer to the old request would rename the wrong chapters, or none.
        assertFalse(chapterAskSame(read,chapterAsk(book(all),listOf(three[0],three[1].copy(title="Night trains"),three[2]),zone)))
        assertFalse(chapterAskSame(read,chapterAsk(book(all),book(all).mergeChapter(three,"b1"),zone)))
        assertFalse(chapterAskSame(read,chapterAsk(book(all),emptyList(),zone)))
        // A letter that arrived since, or nothing left to send.
        assertFalse(chapterAskSame(read,chapterAsk(book(all+x("d1",12,2)),three,zone)))
        assertFalse(chapterAskSame(read,null))
    }
}
