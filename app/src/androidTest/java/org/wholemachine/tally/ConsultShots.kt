package org.wholemachine.tally

import androidx.compose.ui.test.*
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.*
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.util.UUID

// A specialist in the illustrated phone guide (GuideKit): the draft, the form, the review, the answer and its share.
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class ConsultShots:GuideKit() {
    @Test fun u2_specialist(){
        val prompt=original()
        val id=profile(prompt=prompt)
        station(id)
        // Two saved connections: Refuseless writes as Tally, OpenAI answers as the specialist.
        db.settings(id,prompt,"sk-proj-"+"fixture",route=ModelRoute(ModelHost.OPENAI))
        db.settings(id,prompt,null,route=ModelRoute())
        val model=show(id)
        await{model.latest?.routes?.saved?.size==2 && model.latest?.routes?.active?.host==ModelHost.REFUSELESS}
        val question="Is midnight a sensible closing time for a bookshop inside a station?"
        ui.onNodeWithTag("letter").performTextReplacement("Ask a specialist: "+question+"\nThe last train leaves at 00:20, and the café next door shuts at eleven.")
        shows("Ask a specialist · Nothing is sent")
        shot("230-specialist-draft")
        icon("Send")
        await{model.page==Page.CONSULT}
        val desk=ui.runOnIdle{ViewModelProvider(ui.activity)[ConsultModel::class.java]}
        await{desk.book==id && desk.question==question}
        tap("OpenAI")
        await{desk.host==ModelHost.OPENAI}
        val lamps=db.load(id).letters.first{it.user.startsWith("I walked past the old station")}
        scroll(hasTestTag("consult-exchange-"+lamps.id))
        click(hasTestTag("consult-exchange-"+lamps.id))
        await{desk.picked==listOf(lamps.id)}
        ui.onNodeWithTag("consult-passage").performTextReplacement(GUIDE_LEASE)
        scroll(hasText("Ask another model"))
        shot("231-specialist-form")
        scroll(hasTestTag("consult-passage"))
        shot("232-specialist-evidence")
        tap("Review and ask")
        shows("Ask OpenAI?")
        shot("233-specialist-review")
        tap("Cancel")
        // The OpenAI fixture answers every request with "Still here." The guide shows a written answer instead,
        // kept as an answered consult, and the page reads its list again.
        ConsultStore(db).put(id,Consultation(UUID.randomUUID().toString(),System.currentTimeMillis(),ModelHost.OPENAI,"gpt-6.3-astra",
            "OpenAI",question,"your draft, 1 earlier exchange and a pasted passage","answered",answer=GUIDE_SPECIALIST,draft=true))
        ui.runOnIdle{desk.enter("guide-reload",null);desk.enter(id,null)}
        await{desk.history.isNotEmpty() && desk.book==id}
        click(hasText(question) and !hasSetTextAction())
        shows("Specialist’s answer")
        shot("234-specialist-answer")
        await{desk.excerpt.isNotEmpty()}
        ui.onNodeWithTag("consult-excerpt").performTextReplacement(GUIDE_EXCERPT)
        ui.onNodeWithTag("consult-letter").performTextReplacement(GUIDE_ASK_TALLY)
        scroll(hasText("Ask Tally about this"))
        shot("235-specialist-share")
        tap("Ask Tally about this")
        shows("Ask Tally?")
        shot("236-specialist-confirm")
        tap("Cancel")
        icon("Back")
        await{desk.viewing==null}
        icon("Back")
        await{model.page==Page.CHAT && !model.busy}
        // The reply as Ask Tally about this leaves it: the question, then an answer marked with the specialist.
        ui.onNodeWithTag("letter").performTextReplacement("")
        val t=UUID.randomUUID().toString()
        db.begin(id,t,GUIDE_ASK_TALLY,false,browserTurn=true)
        db.finish(id,t,true,GUIDE_TALLY_REPLY,webRefs=specialistReceipt("OpenAI","gpt-6.3-astra"))
        app.changed()
        await{model.book?.letters?.lastOrNull()?.id==t && !model.busy}
        shows("Specialist · OpenAI gpt-6.3-astra")
        shot("237-specialist-reply")
    }
}

// Specialists in the scenes every feature shares: the question a scene leaves for the page.
object ConsultGuide:GuideFixture {
    override fun reset(kit:GuideKit){ConsultSeed.pending=null}
}

// Fictional words.
private const val GUIDE_LEASE="Lease, clause 7. Retail units may trade until 00:30. Deliveries before 06:00 only, through the east gate."
private const val GUIDE_SPECIALIST="Midnight is a reasonable default, but it isn’t the obvious choice here. The last train leaves at 00:20 [1], "+
    "so a midnight close turns away anyone waiting for it, and the café next door has shut by then [1]. Clause 7 allows trading until "+
    "00:30 [3], which would cover that train. The earlier exchange describes a lit, empty waiting room late at night [2]. That suggests "+
    "few customers after eleven, so each late hour may cost more in staff than it earns.\n\nWorth checking: footfall on the concourse "+
    "after 23:00, whether late trading needs the station’s approval, and how staff get home after the last train. The passages don’t say."
private const val GUIDE_EXCERPT="Midnight is a reasonable default, but it isn’t the obvious choice here. The last train leaves at 00:20, "+
    "so a midnight close turns away anyone waiting for it. Clause 7 allows trading until 00:30, which would cover that train. "+
    "Few customers after eleven, so each late hour may cost more in staff than it earns."
private const val GUIDE_ASK_TALLY="Should we stay open for the last train?"
private const val GUIDE_TALLY_REPLY="Stay open for it. The specialist’s arithmetic holds: the lease runs to 00:30 and the last train leaves "+
    "at 00:20 [1]. Where I part ways is the cost. Those twenty minutes are the reason the shop exists. Someone on that platform has "+
    "nowhere warm to wait, and you would be the one light on the concourse. Close at half past twelve, and put the time on the door."
