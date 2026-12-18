package org.wholemachine.tally

import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

// What the chat fixture in TallyRunner answers the naming request with, and the request it saw.
object ChapterFixture{
    @Volatile var reply=""
    @Volatile var request=""
}

// Longer than the 160 characters a request carries of one letter. The tail must never leave the phone.
private val longLetter="Should the lanterns be paper or glass? "+"I keep going back and forth about it. ".repeat(5)+
    "The tail of this letter stays on the phone."

// Chapters end to end. Ten letters in three runs with weeks of quiet between them, and one exchange excluded
// in Memory. Splitting by pauses is local: reviewed, kept, edited, shown in chat and bound into the book.
// Naming is one request to the chat fixture, with a refused answer, Retry and a review before anything is kept.
@RunWith(AndroidJUnit4::class)
class ChapterChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as Fixtures
    private val db=app.tape
    private val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    private val desk get()=ui.runOnIdle{ViewModelProvider(ui.activity)[ChaptersModel::class.java]}
    private fun await(f:()->Boolean)=ui.waitUntil(30000L){f()}
    private fun visible(label:String){await{ui.onAllNodesWithText(label,substring=true).fetchSemanticsNodes().isNotEmpty()}}
    private fun click(m:SemanticsMatcher){
        await{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }
    private fun tap(s:String)=click(hasText(s))
    private fun icon(s:String)=click(hasContentDescription(s))
    private fun field(tag:String):SemanticsNodeInteraction{
        await{ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()}
        return ui.onNodeWithTag(tag)
    }
    // Brings a row of a lazy list into being before it is tapped.
    private fun reach(list:String,m:SemanticsMatcher){
        await{ui.onAllNodesWithTag(list).fetchSemanticsNodes().isNotEmpty()}
        await{runCatching{ui.onNodeWithTag(list).performScrollToNode(m)}.isSuccess}
        ui.waitForIdle()
    }
    // The line chat draws above a chapter's first letter. The thread loads its chapters a moment after it appears.
    private fun inThread(title:String){
        reach("thread",hasText(title))
        visible(title)
    }
    private fun <T> pdf(f:File,read:(PdfRenderer)->T):T=PdfRenderer(ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY)).use(read)
    // Where the platform can read PDF text (Android 15 with the PDF module), null elsewhere.
    private fun words(f:File,page:Int):String?=if(Build.VERSION.SDK_INT<35)null else runCatching{
        pdf(f){r->r.openPage(page).use{p->p.textContents.joinToString(" "){it.text}}}
    }.getOrNull()

    private fun prepare(model:HomeModel,prompt:String):String{
        app.failed=false
        app.switches.save(emptySet())
        db.clearKey()
        db.configure("typed","0");db.configure("speak","0")
        val id=db.settings(null,prompt,"test-chat","Tally")
        app.changed()
        await{model.book?.id==id && model.page==Page.CHAT && app.visibleChat==id}
        return id
    }
    @After fun reset(){
        ChapterJump.target=null
        ChapterFixture.reply="";ChapterFixture.request=""
        app.failed=false
        app.switches.save(emptySet())
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }

    private fun stamp(month:Int,day:Int)=LocalDate.of(2025,month,day).atTime(10,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    // One tape entry with an earlier stamp. It is still the next entry, so the hash chain stays whole.
    private fun line(book:String,turn:String,voice:String,kind:String,text:String,at:Long){
        val w=db.writableDatabase
        w.beginTransaction()
        try{
            val (seq,prev)=w.rawQuery("SELECT seq,hash FROM tape ORDER BY seq DESC LIMIT 1",null).use{
                if(it.moveToFirst())it.getLong(0)+1 to it.getBlob(1) else 1L to ByteArray(32)}
            val row=Entry(seq,at,book,turn,voice,kind,text,"")
            w.execSQL("INSERT INTO tape VALUES(?,?,?,?,?,?,?,?,?)",arrayOf<Any>(seq,at,book,turn,voice,kind,text,"",row.hash(prev)))
            if(kind=="reply")w.execSQL("INSERT OR REPLACE INTO local(k,v) VALUES(?,?)",arrayOf<Any>("offset/$seq",localDate(at).offset.id))
            w.setTransactionSuccessful()
        }finally{w.endTransaction()}
    }
    private fun past(book:String,at:Long,me:String,reply:String):String{
        val t=UUID.randomUUID().toString()
        line(book,t,"me","ask",me,at)
        line(book,t,"agent","reply",reply,at+4*60_000L)
        return t
    }
    private class Seeded(val a:List<String>,val b:List<String>,val c:List<String>,val hidden:String)
    // Four letters in early September 2025, three at its end after three quiet weeks (and one more, excluded in
    // Memory, among them), three in November after six.
    private fun seed(id:String):Seeded{
        val a=listOf(
            past(id,stamp(9,3),"The lantern garden needs a plan before the frost.","Then start with the path. Lanterns want somewhere to lead."),
            past(id,stamp(9,4),longLetter,"Paper is fine for one season. Glass will see the winter out."),
            past(id,stamp(9,5),"My sister says the garden should have a bench.","She is right. A garden is for sitting in."),
            past(id,stamp(9,6),"The first lantern is up by the gate.","Good. Now you will see where the next one wants to be."))
        val b1=past(id,stamp(9,27),"I rode the night train north and thought of you.","What did the windows show you?")
        val hidden=past(id,stamp(9,28),"The secret orchard 7319 is behind the old mill.","I will keep the orchard 7319 between us.")
        val b2=past(id,stamp(9,28)+3_600_000L,"Mostly my own face, and one lit farmhouse.","That farmhouse is the whole story.")
        val b3=past(id,stamp(9,29),"Home again. The station smelled of rain.","Stations always do, at night.")
        val c=listOf(
            past(id,stamp(11,10),"First frost this morning. Every lantern came through.","Glass, then. I am glad."),
            past(id,stamp(11,11),"The pond has a skin of ice.","Leave it be. It will tell you when it is ready to hold."),
            past(id,stamp(11,12),"I lit them all tonight.","Then the garden has its winter."))
        db.mark(id,hidden,Marking.EXCLUDE)
        return Seeded(a,listOf(b1,b2,b3),c,hidden)
    }
    // Whole days between two replies, as the page counts the quiet before a break.
    private fun quiet(book:LetterBook,from:String,to:String)=
        ((book.letters.first{it.id==to}.posted-book.letters.first{it.id==from}.posted)/86_400_000L).toInt()

    @Test fun pausesBecomeChaptersInChatAndTheBook(){
        val model=vm
        val id=prepare(model,model.seed)
        val s=seed(id)
        app.changed()
        await{model.book?.letters?.size==11}
        val book=db.load(id)
        val calls=app.callsByDestination.size
        icon("Library")
        tap("Chapters")
        await{model.page==Page.CHAPTERS}
        visible("No chapters yet")
        val page=desk
        await{page.book==id && page.kept!=null}

        // Split by pauses: found on the phone, shown for review, nothing kept yet.
        reach("chapters",hasText("Split by pauses"))
        tap("Split by pauses")
        visible("Where the letters went quiet")
        assertTrue(page.byPauses)
        assertEquals(listOf(s.a[0],s.b[0],s.c[0]),page.offers!!.map{it.start})
        visible("September 3 to 6, 2025")
        visible("September 27 to 29, 2025")
        visible("November 2025")
        visible("From the first letter · 8 letters")
        visible("After "+quiet(book,s.a[3],s.b[0])+" quiet days · 6 letters")
        visible("After "+quiet(book,s.b[2],s.c[0])+" quiet days · 6 letters")
        // Unticked, a break is left out and the chapter before it takes its letters and its month.
        click(hasTestTag("chapter-offer-"+s.b[0]))
        await{s.b[0] !in page.ticked}
        visible("Left out")
        visible("From the first letter · 14 letters")
        click(hasTestTag("chapter-offer-"+s.b[0]))
        await{s.b[0] in page.ticked}
        visible("September 27 to 29, 2025")
        assertTrue(ChapterStore(db).list(id).isEmpty())
        tap("Keep these chapters")
        await{page.offers==null && page.kept?.size==3}
        val kept=ChapterStore(db).list(id)
        assertEquals(listOf(s.a[0],s.b[0],s.c[0]),kept.map{it.start})
        assertEquals(listOf("September 3 to 6, 2025","September 27 to 29, 2025","November 2025"),kept.map{it.title})
        assertTrue(kept.all{it.dated})
        visible("3 chapters")
        visible("September 27 to 29, 2025 · 6 letters")
        assertEquals(calls,app.callsByDestination.size)

        // Rename one and give it a note.
        icon("Edit November 2025")
        field("chapter-title").performTextReplacement("The first frost")
        field("chapter-note").performTextReplacement("The lanterns held.")
        tap("Save")
        await{ChapterStore(db).list(id).lastOrNull()==Chapter(s.c[0],"The first frost","The lanterns held.")}
        visible("The lanterns held.")
        // Start a chapter at a chosen letter, then merge it back into the one before it.
        reach("chapters",hasText("Start a chapter at a letter"))
        tap("Start a chapter at a letter")
        reach("chapter-letters",hasTestTag("chapter-letter-"+s.a[2]))
        click(hasTestTag("chapter-letter-"+s.a[2]))
        visible("Start a chapter here?")
        field("chapter-title").performTextReplacement("A bench for the garden")
        tap("Start chapter")
        await{ChapterStore(db).list(id).map{it.start}==listOf(s.a[0],s.a[2],s.b[0],s.c[0])}
        visible("4 chapters")
        visible("September 3 to 4, 2025")
        icon("Edit A bench for the garden")
        tap("Merge into the previous chapter")
        visible("Merge into the previous chapter?")
        tap("Merge")
        await{ChapterStore(db).list(id).map{it.start}==listOf(s.a[0],s.b[0],s.c[0])}
        visible("3 chapters")
        visible("September 3 to 6, 2025")

        // Tapping a chapter opens its first letter in chat, under the chapter's line.
        tap("The first frost")
        await{model.page==Page.CHAT}
        inThread("The first frost")
        inThread("September 27 to 29, 2025")
        assertEquals(mapOf(s.a[0] to "September 3 to 6, 2025",s.b[0] to "September 27 to 29, 2025",s.c[0] to "The first frost"),
            db.load(id).chapterMarks(ChapterStore(db).list(id)))
        // With the breaker off chat draws no chapter line. The chapters stay kept.
        ui.runOnIdle{app.switches.save(setOf(Module.CHAPTERS.name))}
        await{ui.onAllNodesWithTag("chapter-line").fetchSemanticsNodes().isEmpty()}
        ui.runOnIdle{app.switches.save(emptySet())}
        inThread("September 27 to 29, 2025")

        // The bound volume: a contents page that lists the titles, and each chapter under its own.
        icon("Library")
        tap("Bound volume")
        visible("3 chapters. A contents page follows the title page")
        tap("Make the book")
        val volume=ui.runOnIdle{ViewModelProvider(ui.activity)[VolumeModel::class.java]}
        ui.waitUntil(60000L){volume.state.value is VolumeState.Done}
        val done=volume.state.value as VolumeState.Done
        val titles=listOf("September 3 to 6, 2025","September 27 to 29, 2025","The first frost")
        assertEquals(titles,done.options.chapters.map{it.title})
        val parts=chapterSpans(done.book.letters,done.options.chapters,done.book.volumeLetters(done.options,done.volume.made))
        assertEquals(titles,parts.map{it.title})
        assertEquals(listOf(s.a[0],s.b[0],s.c[0]),parts.map{it.first.id})
        assertEquals(20,done.volume.letters)
        val made=done.volume.file
        val pages=pdf(made){it.pageCount}
        assertEquals(done.volume.pages,pages)
        // Title page, contents, a fresh page for each of three chapters, colophon.
        assertTrue(pages.toString(),pages>=6)
        val contents=words(made,1)
        android.util.Log.i("ChapterChecks","Contents page text "+(contents ?:"unreadable on this platform"))
        contents?.takeIf{it.contains("Contents")}?.let{
            for(word in listOf("September","frost"))assertTrue(word,it.contains(word))
            assertFalse(it.contains("7319"))
        }
        val md=StringBuilder().also{writeVolumeMarkdown(done.book,done.options,volumeVersion(app),done.volume.made,it)}.toString()
        assertEquals(titles.map{"## $it"},md.lines().filter{it.startsWith("## ")})
        assertTrue(md.contains("\n## The first frost\n\n*The lanterns held.*\n\n### "))
        assertFalse(md.contains("7319"))
        // The same letters with the option off: no contents page and no chapter pages. Binding again clears the first book.
        val plain=bindVolume(app,done.book,done.options.copy(chapters=emptyList()))
        assertTrue(pdf(plain.file){it.pageCount}<pages)
        val text=StringBuilder().also{writeVolumeMarkdown(done.book,done.options.copy(chapters=emptyList()),volumeVersion(app),plain.made,it)}.toString()
        assertFalse(text.contains("###"))
        assertFalse(text.contains("The first frost"))
        assertTrue(db.checkChain()>0)
    }

    @Test fun tallyNamesTheChaptersAfterAReview(){
        val model=vm
        val id=prepare(model,"You are Tally. Private marker: lantern ledger 41.")
        val s=seed(id)
        // Chapters by pauses, as the owner would have kept them: their titles follow their dates.
        ChapterStore(db).save(id,listOf(s.a[0],s.b[0],s.c[0]).map{Chapter(it,"",dated=true)})
        app.changed()
        await{model.book?.letters?.size==11}
        icon("Library")
        tap("Chapters")
        visible("3 chapters")
        val page=desk
        await{page.book==id && page.kept?.size==3}
        val before=app.callsByDestination.size

        // The dialog says what goes where. Nothing is sent before the tap.
        reach("chapters",hasText("Let Tally name them"))
        tap("Let Tally name them")
        visible("Let Tally name them?")
        visible("Refuseless · "+MODEL+" at api.refuseless.com receives, for each of 10 exchanges, its date and the first 160 characters of your letter and of the reply")
        visible("One request carries at most 48,000 characters. It also receives your 3 chapter breaks and their titles.")
        visible("One paid request.")
        assertEquals(before,app.callsByDestination.size)

        // An answer that isn't the JSON asked for: a plain error, Retry, nothing changed.
        ChapterFixture.reply="I would call the first part The lantern garden, and the rest Night trains."
        tap("Send")
        visible("The answer wasn’t in the form this page reads. Nothing was changed.")
        assertNull(page.offers)
        assertTrue(ChapterStore(db).list(id).all{it.dated})
        assertTrue(ChapterStore(db).waiting(id).isEmpty())
        assertEquals(1,app.callsByDestination.size-before)
        // The request: the instruction, then dates, first lines and the breaks. No prompt, no excluded exchange,
        // and of a long letter only its first 160 characters.
        val sent=Json.parseToJsonElement(ChapterFixture.request).jsonObject
        assertTrue(sent.containsKey("response_format"))
        val messages=sent.getValue("messages").jsonArray
        assertEquals(2,messages.size)
        assertEquals(CHAPTER_NAMER,messages[0].jsonObject.getValue("content").jsonPrimitive.content)
        val payload=Json.parseToJsonElement(messages[1].jsonObject.getValue("content").jsonPrimitive.content).jsonObject
        val exchanges=payload.getValue("exchanges").jsonArray.map{it.jsonObject}
        assertEquals((1..10).toList(),exchanges.map{it.getValue("n").jsonPrimitive.int})
        assertEquals("2025-09-03",exchanges[0].getValue("date").jsonPrimitive.content)
        assertEquals("The lantern garden needs a plan before the frost.",exchanges[0].getValue("letter").jsonPrimitive.content)
        assertEquals("Then start with the path. Lanterns want somewhere to lead.",exchanges[0].getValue("reply").jsonPrimitive.content)
        assertEquals(longLetter.take(CHAPTER_EXCERPT).trim(),exchanges[1].getValue("letter").jsonPrimitive.content)
        assertEquals("2025-11-12",exchanges[9].getValue("date").jsonPrimitive.content)
        assertEquals(listOf(1 to "September 3 to 6, 2025",5 to "September 27 to 29, 2025",8 to "November 2025"),
            payload.getValue("chapters").jsonArray.map{it.jsonObject.getValue("start").jsonPrimitive.int to it.jsonObject.getValue("title").jsonPrimitive.content})
        for(leak in listOf("7319","lantern ledger","stays on the phone","test-chat"))assertFalse(leak,ChapterFixture.request.contains(leak))

        // Retry with a usable answer: titles for the three chapters, one break of Tally's own, and a chapter at a
        // number that was never sent, which is passed over.
        ChapterFixture.reply="""{"chapters":[{"start":1,"title":"The lantern garden"},{"start":3,"title":"A bench for the garden"},
            {"start":5,"title":"Night trains"},{"start":8,"title":"The first frost."},{"start":40,"title":"Nowhere"}]}"""
        tap("Retry")
        await{page.offers?.size==4}
        assertFalse(page.byPauses)
        visible("Titles to look over")
        for(title in listOf("The lantern garden","A bench for the garden","Night trains","The first frost"))visible(title)
        assertTrue(ui.onAllNodesWithText("Nowhere",substring=true).fetchSemanticsNodes().isEmpty())
        visible("Replaces “September 27 to 29, 2025” · 6 letters")
        visible("A new chapter · September 5 to 6, 2025 · 4 letters")
        assertEquals(2,app.callsByDestination.size-before)
        // The answer waits for the review, and nothing is kept before it.
        assertEquals(4,ChapterStore(db).waiting(id).size)
        assertTrue(ChapterStore(db).list(id).all{it.dated})
        // The owner unticks the break Tally suggested and keeps the titles.
        click(hasTestTag("chapter-offer-"+s.a[2]))
        await{s.a[2] !in page.ticked}
        tap("Keep these titles")
        await{page.offers==null && page.kept?.map{it.title}==listOf("The lantern garden","Night trains","The first frost")}
        val kept=ChapterStore(db).list(id)
        assertEquals(listOf(s.a[0],s.b[0],s.c[0]),kept.map{it.start})
        assertEquals(listOf("The lantern garden","Night trains","The first frost"),kept.map{it.title})
        assertTrue(kept.none{it.dated})
        assertTrue(ChapterStore(db).waiting(id).isEmpty())
        visible("3 chapters")
        visible("Night trains")

        // The titles show in chat, above the first letter of each chapter.
        tap("Night trains")
        await{model.page==Page.CHAT}
        inThread("Night trains")
        inThread("The lantern garden")
        assertEquals(List(2){"api.refuseless.com/v1/chat/completions"},app.callsByDestination.drop(before))
        assertEquals(11,db.load(id).letters.size)
        assertTrue(db.checkChain()>0)
    }
}
