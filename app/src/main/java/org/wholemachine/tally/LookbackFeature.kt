package org.wholemachine.tally

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.HistoryEdu
import androidx.compose.runtime.Composable

// Year in letters and On this day. Always on. Its files: Lookback.kt, LookbackText.kt and this one.
// design-014: each lane writes only directly below its own marker.
object LookbackFeature:Feature {
    override val id="lookback"
    override val breaker:Module?=null
    override val worldTitle="Year in letters"
    // It counts our years ("On this day in 2025"): a profile of another time goes without it (Era.kt).
    override val present=true

    // ·· navigation and chat (lane shell)
    override val pages get()=listOf(FeaturePage(Page.YEAR){YearPage(it)})
    @Composable override fun LibraryRows(vm:HomeModel){
        Options("Year in letters","A look back at a year of writing",Icons.Outlined.HistoryEdu){vm.page=Page.YEAR}
    }
    // On this day, at the top of chat. It also brings a year-end letter that waited for an exchange to finish.
    @Composable override fun AboveLetters(vm:HomeModel,book:LetterBook,free:Boolean){OnThisDayLine(vm,book,free)}
    override fun mark(e:Exchange)=if(isLookback(e.id))LetterMark(id,"Looking back") else null

    // ·· lifecycle (lane shell)

    // ·· keeping (lane keep)

    // ·· Tally's world (the source is LookbackWorld.kt; the lead links it here)
    override fun world(ctx:WorldContext)=lookbackWorld(ctx)

}
