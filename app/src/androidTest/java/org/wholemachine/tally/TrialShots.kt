package org.wholemachine.tally

import androidx.compose.ui.test.*
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.*
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

// Try a voice in the illustrated phone guide (GuideKit): the editor, the letter chosen, the confirm and the result.
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class TrialShots:GuideKit() {
    @Test fun v1_trial(){
        val id=profile()
        bookshop(id)
        // The chat fixture answers this letter in two plain sentences, the voice the draft below asks for.
        val kiosk=past(id,at(1,21,15),GUIDE_KIOSK_LETTER,GUIDE_KIOSK_REPLY)
        val model=show(id)
        // A sentence added at the end of the prompt, where the editor's cursor leaves it in view.
        val draft=original()+"\n\n"+GUIDE_TRIAL_LINE
        icon("Settings")
        tap("Edit prompt")
        await{model.page==Page.PROMPT}
        ui.onNodeWithTag("fullPrompt").performTextReplacement(draft)
        shows("One letter · the reply isn’t saved")
        shot("260-trial-editor")
        tap("Try this voice")
        await{model.page==Page.TRIAL}
        val desk=ui.runOnIdle{ViewModelProvider(ui.activity)[TrialModel::class.java]}
        await{desk.book==id}
        click(hasTestTag("trial-letter-"+kiosk))
        await{desk.past==kiosk && !desk.own}
        shows("The draft prompt and this letter will be sent, and nothing else.")
        shot("261-trial-choose")
        tap("Try it")
        shows("Try this voice?")
        shot("262-trial-confirm")
        click(hasTestTag("trial-confirm"))
        await{desk.reply!=null && !desk.running}
        await{ui.onAllNodesWithTag("trial-original").fetchSemanticsNodes().isNotEmpty()}
        shot("263-trial-result")
        // The switch: the exchanges before the letter go too. Nothing is sent from here.
        tap("Try another letter")
        await{desk.shown==null}
        icon("With the letters before it")
        await{desk.context}
        shows("exchanges before this letter go too")
        shot("264-trial-context")
        icon("Back")
        await{model.page==Page.PROMPT}
        // The draft is still in the editor. Nothing was saved and nothing reached the tape.
        Assert.assertEquals(draft,model.promptEdit)
        Assert.assertEquals(original(),db.load(id).prompt)
        Assert.assertEquals(5,db.load(id).letters.size)
    }
}

// Try a voice: the chat fixture answers a letter that ends with this question in two plain sentences.
private const val GUIDE_KIOSK_LETTER="We have the lease on the old kiosk by platform two. Which name would suit a bookshop in a railway station?"
private const val GUIDE_KIOSK_REPLY="A station already has a vocabulary of its own: platforms, departures, the last train, the waiting room. "+
    "I’d borrow from it rather than invent. The Waiting Room has a warmth to it, and it tells people exactly where to find you."
private const val GUIDE_TRIAL_LINE="This month, keep every letter short: two sentences at most, the practical answer first."
