package org.wholemachine.tally

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.util.UUID

// Typing in chat (design-015 D26): a keystroke recomposes the message box and the lines above it, never a letter, as
// chat's own count of composed letters (LetterCompositions) shows. A letter that arrives is composed, so the count is
// alive. No service is called.
@RunWith(AndroidJUnit4::class)
class ChatChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Fixtures
    private val db=app.tape
    private val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    private fun await(f:()->Boolean)=ui.waitUntil(30000L){f()}
    private fun composed()=ui.runOnIdle{LetterCompositions.count}
    private fun exchange(book:String,user:String,reply:String){
        val t=UUID.randomUUID().toString()
        db.begin(book,t,user,false)
        db.finish(book,t,true,reply)
    }
    @After fun reset(){
        app.switches.save(emptySet())
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }

    @Test fun aKeystrokeComposesNoLetter(){
        val model=vm
        app.switches.save(emptySet())
        db.configure("typed","0");db.configure("speak","0")
        val id=db.settings(null,model.seed,"test-chat","Tally")
        for(i in 1..6)exchange(id,"Letter $i about the lamps on the platform.","Reply $i: the lamps stay lit until the last train.")
        app.changed()
        await{model.book?.id==id && model.book?.letters?.size==6 && model.page==Page.CHAT && !model.busy && !model.sending && app.visibleChat==id}
        val box=ui.onNodeWithTag("letter")
        // The first character takes away what an empty box offers and brings what a draft can become, which changes the
        // room the letters have, so the count starts after it.
        box.performTextReplacement("T")
        ui.waitForIdle()
        val before=composed()
        val line="The lamps again tonight"
        for(n in 2..line.length){
            box.performTextReplacement(line.take(n))
            ui.waitForIdle()
        }
        assertEquals(line,model.draft)
        assertEquals("a keystroke composed a letter",before,composed())
        // A letter that arrives is composed: the count is alive.
        box.performTextReplacement("")
        exchange(id,"One more.","Of course.")
        app.changed()
        await{model.book?.letters?.size==7}
        ui.waitForIdle()
        assertTrue(composed()>before)
    }
}
