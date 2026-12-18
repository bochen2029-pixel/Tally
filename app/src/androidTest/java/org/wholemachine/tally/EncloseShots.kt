package org.wholemachine.tally

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.*
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import java.util.UUID

// Enclosures in the illustrated phone guide (GuideKit): the menu, the review, the chip, the letter and the viewer.
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class EncloseShots:GuideKit() {
    @Test fun v2_enclose(){
        val id=profile()
        station(id)
        val model=show(id)
        icon("Attach photo")
        shows("Enclose a passage")
        shot("265-enclose-menu")
        tap("Enclose a passage")
        // The review is a dialog window, so the shot can't hide a keyboard there. The passage is put in as a paste
        // leaves it, without focusing a field, so no keyboard opens.
        await{model.enclose.review!=null}
        ui.runOnIdle{model.enclose.review!!.let{it.name=GUIDE_CLAUSE_NAME;it.text=GUIDE_CLAUSE}}
        shows("marked as an enclosure")
        shot("266-enclose-review")
        tap("Attach")
        await{model.enclosing?.name==GUIDE_CLAUSE_NAME && model.enclose.review==null}
        ui.onNodeWithTag("letter").performTextReplacement(GUIDE_CLAUSE_LETTER)
        shows("Enclosed with this letter only, as an ordinary letter")
        shot("267-enclose-chip")
        // The letter as Send leaves it, with a reply written for the guide: the chat fixture answers every letter alike.
        ui.runOnIdle{model.enclose.staged=null}
        ui.onNodeWithTag("letter").performTextReplacement("")
        await{model.enclosing==null && model.draft.isEmpty()}
        val t=UUID.randomUUID().toString()
        val receipt=EnclosureFiles(File(app.filesDir,ENCLOSURES_DIR)).write(t,GUIDE_CLAUSE_NAME,GUIDE_CLAUSE,false)
        db.begin(id,t,GUIDE_CLAUSE_LETTER,false,enclosure=receipt)
        db.finish(id,t,true,GUIDE_CLAUSE_REPLY)
        app.changed()
        await{model.book?.letters?.lastOrNull()?.let{it.id==t && it.enclosure==GUIDE_CLAUSE_NAME && it.answer!=null}==true && !model.busy}
        shows("Enclosure · "+GUIDE_CLAUSE_NAME)
        shot("268-enclose-letter")
        click(hasTestTag("enclosure-"+t))
        shows("Sent once with this letter")
        shot("269-enclose-viewer")
        icon("Back")
        await{model.enclose.viewing==null}
    }
}

// Enclosures.
private const val GUIDE_CLAUSE_NAME="Lease, clause 7"
private const val GUIDE_CLAUSE="Clause 7. Hours of trading.\n7.1 Retail units may trade until 00:30.\n7.2 Deliveries before 06:00 only, through the east gate.\n"+
    "7.3 The tenant keeps the frontage lit during trading hours and clear of stock at all times.\n"+
    "7.4 Signage above the fascia needs the station manager’s written consent."
private const val GUIDE_CLAUSE_LETTER="The landlord sent the lease at last. Is clause 7 as harmless as it looks?"
private const val GUIDE_CLAUSE_REPLY="Mostly. Trading until half past twelve covers your last train, and dawn deliveries suit a shop that sleeps late. "+
    "Read 7.4 twice: the sign above the window needs the station manager’s consent in writing, so ask before the painter starts on the gold leaf."
