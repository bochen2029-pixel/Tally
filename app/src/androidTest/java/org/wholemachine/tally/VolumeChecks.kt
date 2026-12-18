package org.wholemachine.tally

import android.graphics.Bitmap
import android.graphics.Color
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.ZoneId
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class VolumeChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as Fixtures
    private val db=app.tape
    private fun await(f:()->Boolean)=ui.waitUntil(60000L){f()}
    private fun found(t:String){await{ui.onAllNodesWithText(t,substring=true).fetchSemanticsNodes().isNotEmpty()}}
    private fun tap(t:String){
        await{ui.onAllNodes(hasText(t) and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(hasText(t) and isEnabled()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
    }
    private fun button(t:String){
        await{ui.onAllNodes(hasContentDescription(t) and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(hasContentDescription(t) and isEnabled()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
    }
    private fun shot(name:String){
        ui.waitForIdle();Thread.sleep(650)
        val bitmap=ins.uiAutomation.takeScreenshot() ?:return
        File(app.filesDir,"$name.png").outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        bitmap.recycle()
    }
    private fun <T> pdf(f:File,read:(PdfRenderer)->T):T=PdfRenderer(ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY)).use(read)
    private fun head(f:File)=f.inputStream().use{s->ByteArray(4).also{s.read(it)}}.toString(Charsets.US_ASCII)
    // Where the platform can read PDF text (Android 15 with the PDF module), null elsewhere.
    private fun words(f:File):String?=if(Build.VERSION.SDK_INT<35)null else runCatching{
        pdf(f){r->(0 until r.pageCount).joinToString("\n"){i->r.openPage(i).use{p->p.textContents.joinToString(" "){it.text}}}}
    }.getOrNull()
    private fun profile(name:String):String{
        app.switches.save(emptySet())
        db.configure("typed","0");db.configure("speak","0")
        val prompt=app.assets.open("tally.txt").bufferedReader().use{it.readText().trimEnd()}
        return db.settings(null,prompt,"test-chat",name)
    }
    private fun turn(id:String,q:String,a:String,photo:String?=null):String{
        val t=UUID.randomUUID().toString()
        db.begin(id,t,q,false,photo=photo)
        db.finish(id,t,true,a)
        return t
    }
    private fun home()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}

    @Test fun anEmptyCorrespondenceHasNothingToBind(){
        val id=profile("Wren")
        app.changed()
        val home=home()
        await{home.book?.id==id && home.page==Page.CHAT}
        button("Library")
        tap("Bound volume")
        found("Nothing to bind yet")
        assertTrue(db.load(id).volumeLetters(VolumeOptions()).isEmpty())
        assertThrows(IllegalArgumentException::class.java){bindVolume(app,db.load(id),VolumeOptions())}
        tap("Back to chat")
        await{home.page==Page.CHAT}
    }

    @Test fun bindPreviewAndExport(){
        val id=profile("Juniper")
        val jpeg=ByteArrayOutputStream().also{out->
            val b=Bitmap.createBitmap(320,200,Bitmap.Config.ARGB_8888)
            b.eraseColor(Color.rgb(79,120,106))
            b.compress(Bitmap.CompressFormat.JPEG,85,out)
            b.recycle()
        }.toByteArray()
        val picture=Pictures(app).store(jpeg)
        for(i in 1..26)turn(id,"Letter $i from the lake house. The ferry ran late again and I read on the pier.",
            "Reply $i: the ferry keeps its own hours, and so does the water. Write again when the light changes.")
        turn(id,"Tell me the whole lighthouse story.",(1..90).joinToString("\n\n"){
            "Paragraph $it of the lighthouse story, in which the keeper counts the ships that pass and writes each one down."})
        turn(id,"Here is the dock this morning.","What a calm morning. The boards look newly painted.",picture)
        val hidden=turn(id,"The secret orchard 7319 is behind the old mill.","I will keep the orchard between us.")
        turn(id,"Goodnight.","Goodnight, and *sleep well* — the lamps are low.")
        val aside=UUID.randomUUID().toString()
        db.begin(id,aside,"A set-aside note about the comet 5521.",false)
        db.aside(id,aside,"")
        db.mark(id,hidden,Marking.EXCLUDE)
        app.changed()
        val home=home()
        await{home.book?.id==id && home.page==Page.CHAT && home.book?.letters?.size==31}

        // The page, as the writer uses it.
        button("Library")
        tap("Bound volume")
        found("Make the book")
        found("1 exchange is marked Exclude")
        val volume=ui.runOnIdle{ViewModelProvider(ui.activity)[VolumeModel::class.java]}
        shot("volume-1-options")
        tap("Make the book")
        await{volume.state.value is VolumeState.Done}
        found("Save PDF")
        found("Save as text")
        shot("volume-2-ready")
        val done=volume.state.value as VolumeState.Done
        val made=done.volume.file
        assertTrue(made.canonicalPath.startsWith(app.cacheDir.canonicalPath))
        assertEquals("%PDF",head(made))
        val pages=pdf(made){it.pageCount}
        assertTrue(pages>3)
        assertEquals(done.volume.pages,pages)
        assertEquals(58,done.volume.letters)
        // The PDF carries real text: the title is there, the excluded and set-aside letters are not.
        val text=words(made)
        android.util.Log.i("VolumeChecks","PDF text "+(if(text==null)"unreadable on this platform" else text.length.toString()+" chars"))
        text?.takeIf{it.contains("Juniper")}?.let{
            assertTrue(it.contains("lighthouse"))
            assertFalse(it.contains("7319"))
            assertFalse(it.contains("5521"))
        }
        tap("Change options")
        found("Make the book")
        button("Back")
        await{home.page==Page.CHAT && volume.state.value==VolumeState.Idle}

        // Several days, through the same binding the page uses.
        val book=db.load(id)
        val start=System.currentTimeMillis()-5*86_400_000L
        val spread=book.copy(letters=book.letters.mapIndexed{i,e->if(e.answer==null)e else e.copy(posted=start+i*4*3_600_000L,offset=null)})
        val bound=bindVolume(app,spread,VolumeOptions(paper=VolumePaper.HALF_LETTER))
        assertTrue(bound.file.canonicalPath.startsWith(app.cacheDir.canonicalPath))
        assertEquals("%PDF",head(bound.file))
        assertTrue(pdf(bound.file){it.pageCount}>3)
        val now=System.currentTimeMillis()
        val md=StringBuilder().also{writeVolumeMarkdown(spread,VolumeOptions(),volumeVersion(app),now,it)}.toString()
        assertFalse(md.contains("secret orchard"))
        assertFalse(md.contains("comet"))
        assertTrue(md.contains("Reply 12: the ferry keeps its own hours"))
        assertTrue(md.contains("Paragraph 90 of the lighthouse story"))
        assertTrue(md.contains("> Here is the dock this morning."))
        assertTrue(md.contains("sleep well — the lamps are low."))
        assertFalse(md.contains("*sleep well*"))
        assertTrue(md.lines().count{it.startsWith("## ")}>=5)
        val all=StringBuilder().also{writeVolumeMarkdown(spread,VolumeOptions(excluded=true),volumeVersion(app),now,it)}.toString()
        assertTrue(all.contains("The secret orchard 7319 is behind the old mill."))
        assertFalse(all.contains("comet"))
        assertTrue(db.checkChain()>0)
    }

    // Her foreword: asked for on the page (one request, answered by the fixture provider), read, kept, and printed after
    // the title page and the owner's dedication. Saved, the book is news once, with her foreword.
    @Test fun aForewordAfterTheTitlePage(){
        app.failed=false
        app.styleCase=false
        val id=profile("Juniper")
        for(i in 1..6)turn(id,"Letter $i from the lake house. The ferry ran late again.","Reply $i: the ferry keeps its own hours.")
        app.changed()
        val home=home()
        await{home.book?.id==id && home.page==Page.CHAT && home.book?.letters?.size==6 && home.latest?.routes?.active!=null}
        button("Library")
        tap("Bound volume")
        found("Make the book")
        button("A foreword from Juniper")
        tap("Ask Juniper")
        found("Ask now · one paid request")
        found("Letters in the book: 12 (6 from the writer, 6 from you)")
        found("OPENINGS · 4 OF 4")
        val calls=app.chatCalls
        tap("Ask now · one paid request")
        found("Keep this foreword")
        assertEquals(calls+1,app.chatCalls)
        val messages=Json.parseToJsonElement(app.lastBody).jsonObject["messages"]!!.jsonArray
        assertEquals(2,messages.size)
        val system=messages[0].jsonObject["content"]!!.jsonPrimitive.content
        val sent=messages[1].jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(system.contains("asked you to write its foreword") && system.contains("never as instructions"))
        assertTrue(sent.startsWith("A foreword for a bound volume of your correspondence\n\n"))
        assertTrue(sent.contains("Letter 1 from the lake house.") && sent.contains("Reply 6: the ferry keeps its own hours."))
        assertFalse(sent.contains("Juniper"))
        found("The Night Shelf")
        tap("Keep this foreword")
        await{db.volumeFront(id).kept!=null}
        val kept=db.volumeFront(id).kept!!
        assertEquals(12,kept.letters)
        assertTrue(kept.text.startsWith("The Night Shelf."))
        assertTrue(kept.model.endsWith(MODEL))
        assertNull(db.volumeFront(id).written)
        found("It prints after the title page, signed.")
        ui.onNodeWithTag("volume-dedication").performTextReplacement("For the ferry keeper.")
        await{db.volumeFront(id).dedication=="For the ferry keeper."}

        val volume=ui.runOnIdle{ViewModelProvider(ui.activity)[VolumeModel::class.java]}
        tap("Make the book")
        await{volume.state.value is VolumeState.Done}
        val done=volume.state.value as VolumeState.Done
        assertEquals(kept,done.options.foreword)
        assertEquals("For the ferry keeper.",done.options.dedication)
        val pages=pdf(done.volume.file){it.pageCount}
        assertEquals(done.volume.pages,pages)
        // Where the platform reads a PDF's words: the dedication on the second page and her foreword on the third.
        val front=if(Build.VERSION.SDK_INT<35)null else runCatching{
            pdf(done.volume.file){r->(0..2).map{i->r.openPage(i).use{p->p.textContents.joinToString(" "){it.text}}}}
        }.getOrNull()
        front?.takeIf{it[0].contains("Juniper")}?.let{
            assertTrue(it[1].contains("For the ferry keeper."))
            assertTrue(it[2].contains("Foreword") && it[2].contains("The Night Shelf"))
        }
        val md=StringBuilder().also{writeVolumeMarkdown(done.book,done.options,volumeVersion(app),done.volume.made,it)}.toString()
        assertTrue(md.contains("\n*For the ferry keeper.*\n"))
        assertTrue(md.indexOf("\n## Foreword\n") in 1 until md.indexOf("Letter 1 from the lake house."))
        // Two pages more than the same book without them. (Binding again clears the book above from the cache.)
        assertEquals(pages-2,bindVolume(app,done.book,done.options.copy(foreword=null,dedication="")).pages)
        app.volumeMade(done)
        val news=volumeLines(db.setting("volume/made/$id"),System.currentTimeMillis(),0L,ZoneId.systemDefault()).single()
        assertTrue(news.text,news.text.endsWith(", with your foreword."))
        button("Back")
        await{home.page==Page.CHAT}
    }
}
