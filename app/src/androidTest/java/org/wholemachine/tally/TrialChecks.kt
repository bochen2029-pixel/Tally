package org.wholemachine.tally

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

// Try a voice against the fixtures in TallyRunner: Refuseless answers these letters with the Night Shelf line.
// No other service is called, and nothing may reach the tape.
@RunWith(AndroidJUnit4::class)
class TrialChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    val db=app.tape
    val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    val desk get()=ui.runOnIdle{ViewModelProvider(ui.activity)[TrialModel::class.java]}
    val prompt="You are Tally. Private marker: lantern ledger 41."
    val draft="You are June. Answer in one plain line. Marker: copper kettle 7."
    val reply="The Night Shelf. I’m picturing a nurse on the second shift finding a good novel at two in the morning."
    val chat="api.refuseless.com/v1/chat/completions"
    fun await(f:()->Boolean)=ui.waitUntil(30000L){f()}
    fun visible(label:String){await{ui.onAllNodesWithText(label,substring=true).fetchSemanticsNodes().isNotEmpty()}}
    fun click(m:SemanticsMatcher){
        await{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }
    fun tap(s:String)=click(hasText(s))
    fun icon(s:String)=click(hasContentDescription(s))
    fun sent()=Json.parseToJsonElement(app.lastBody).jsonObject.getValue("messages").jsonArray
        .map{it.jsonObject.getValue("role").jsonPrimitive.content to it.jsonObject.getValue("content").jsonPrimitive.content}
    // A profile with two answered letters, then the prompt editor with an unsaved draft, then the trial page.
    fun open(model:HomeModel):String{
        app.failed=false;app.styleCase=false;app.split=null
        app.switches.save(emptySet())
        db.clearKey()
        db.configure("typed","0");db.configure("speak","0")
        val id=db.settings(null,prompt,"test-chat","Tally")
        app.changed()
        await{model.book?.id==id && model.page==Page.CHAT && app.visibleChat==id}
        db.begin(id,"older-"+id,"The Night Shelf opens at sunset.",false)
        db.finish(id,"older-"+id,true,"And it closes at midnight.")
        db.begin(id,"newer-"+id,"My sister wants a reading corner.",false)
        db.finish(id,"newer-"+id,true,"Put it by the window.")
        app.changed()
        await{model.book?.letters?.size==2}
        icon("Settings")
        await{model.page==Page.SETTINGS}
        tap("Edit prompt")
        await{model.page==Page.PROMPT}
        ui.onNodeWithTag("fullPrompt").performTextReplacement(draft)
        tap("Try this voice")
        await{model.page==Page.TRIAL}
        return id
    }
    @After fun reset(){
        app.failed=false
        app.switches.save(emptySet())
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }

    // An unsaved draft tried on a past letter: the request is the draft and that letter only, the reply shows
    // above the original, a turn of the phone keeps it, nothing is written, and the editor still holds the draft.
    @Test fun draftOnAPastLetter(){
        val model=vm
        val id=open(model)
        val t=desk
        await{t.book==id}
        val lines=db.checkChain()
        val before=app.callsByDestination.size
        visible("The draft has changes you haven’t saved")
        click(hasTestTag("trial-letter-newer-"+id))
        await{t.past=="newer-"+id && !t.own}
        visible("The draft prompt and this letter will be sent, and nothing else.")
        tap("Try it")
        visible("receives the draft prompt and this letter. One paid request. The reply isn’t saved.")
        assertEquals(before,app.callsByDestination.size)
        click(hasTestTag("trial-confirm"))
        await{t.reply!=null}
        assertEquals(reply,t.reply)
        ui.onNodeWithTag("trial-reply").assert(hasText(reply))
        ui.onNodeWithTag("trial-original").assert(hasText("Put it by the window."))
        visible("AS IT WAS ANSWERED")
        assertEquals(listOf("system" to draft,"user" to "My sister wants a reading corner."),sent())
        assertEquals(listOf(chat),app.callsByDestination.drop(before))
        // A turn of the phone keeps the trial and asks nothing again.
        ui.activityRule.scenario.recreate()
        await{ui.onAllNodesWithTag("trial-reply").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithTag("trial-reply").assert(hasText(reply))
        assertEquals(Page.TRIAL,model.page)
        assertEquals(before+1,app.callsByDestination.size)
        // Nothing reached the tape, and the saved prompt is the old one.
        assertEquals(lines,db.checkChain())
        val now=db.load(id)
        assertEquals(2,now.letters.size)
        assertEquals(listOf(prompt),now.versions)
        tap("Keep editing")
        await{model.page==Page.PROMPT}
        ui.onNodeWithTag("fullPrompt").assert(hasText(draft))
        assertEquals(draft,model.promptEdit)
        assertEquals(prompt,model.prompt)
        assertEquals(prompt,db.load(id).prompt)
        // The trial went with the page.
        assertNull(t.shown)
        assertNull(t.reply)
        assertEquals(lines,db.checkChain())
    }

    // A test letter with the letters before it. A refused request says so and Retry sends it again. The same
    // request goes again without a second confirmation, a changed one asks, and the draft is still in the editor.
    @Test fun testLetterWithTheLettersBeforeIt(){
        val model=vm
        val id=open(model)
        val t=desk
        await{t.book==id}
        val lines=db.checkChain()
        val before=app.callsByDestination.size
        click(hasTestTag("trial-own"))
        await{t.own}
        val letter="Should the shop keep a cat?"
        ui.onNodeWithTag("trial-typed").performTextReplacement(letter)
        icon("With the letters before it")
        await{t.context}
        visible("the 2 exchanges before this letter go too")
        app.failed=true
        tap("Try it")
        visible("and the 2 letters before it with their replies. One paid request.")
        click(hasTestTag("trial-confirm"))
        visible("rejected the key")
        visible("The draft prompt is in the editor as you left it.")
        assertNull(t.reply)
        app.failed=false
        tap("Retry")
        await{t.reply!=null}
        ui.onNodeWithTag("trial-reply").assert(hasText(reply))
        assertEquals(listOf("system" to draft,"user" to "The Night Shelf opens at sunset.","assistant" to "And it closes at midnight.",
            "user" to "My sister wants a reading corner.","assistant" to "Put it by the window.","user" to letter),sent())
        assertFalse(app.lastBody.contains("lantern ledger"))
        assertEquals(List(2){chat},app.callsByDestination.drop(before))
        tap("Try another letter")
        await{t.shown==null}
        visible("Hear it on one letter")
        assertEquals(letter,t.typed)
        // Nothing changed: Try it sends at once.
        tap("Try it")
        await{t.reply!=null}
        assertNull(t.asking)
        assertEquals(List(3){chat},app.callsByDestination.drop(before))
        // The switch changes what is sent, so it asks first. Cancel sends nothing.
        tap("Try another letter")
        await{t.shown==null}
        icon("With the letters before it")
        await{!t.context}
        tap("Try it")
        visible("receives the draft prompt and this letter. One paid request.")
        tap("Cancel")
        await{t.asking==null}
        assertNull(t.shown)
        assertEquals(List(3){chat},app.callsByDestination.drop(before))
        icon("Back")
        await{model.page==Page.PROMPT}
        assertEquals(draft,model.promptEdit)
        assertEquals(prompt,db.load(id).prompt)
        assertEquals(lines,db.checkChain())
        assertEquals(2,db.load(id).letters.size)
    }
}
