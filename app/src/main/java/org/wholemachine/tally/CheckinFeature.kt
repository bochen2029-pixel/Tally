package org.wholemachine.tally

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Check-ins (design-checkin): now and then through the day, inside the owner's hours, Tally writes first by herself,
// not too much. It never writes a letter itself: at a random minute a free decision (Checkin.kt) either hands the
// feature that writes letters of hers one more (Features.writeFirst, Write first's) or lets the window pass. Off in every
// profile until the owner picks a rhythm; Module.CHECKIN requires Write first's breaker. Its files: Checkin.kt (the pure
// core), CheckinWork.kt, CheckinWorld.kt, CheckinPage.kt and this one. They name no Write first words and reach it only
// through the registry and core Tape calls. Removing it: these files and their tests and checks, the registry line,
// Module.CHECKIN with its requires line, Page.CHECKIN and the fence entry. writeFirst keeps its default.
object CheckinFeature:Feature {
    override val id="checkin"
    override val breaker=Module.CHECKIN
    override val worldTitle="Check-ins"

    // ·· navigation
    override val pages get()=listOf(FeaturePage(Page.CHECKIN,back=Page.SETTINGS){CheckinPage(it)})
    @Composable override fun SettingsRows(vm:HomeModel){
        if(!vm.app.allows(Module.CHECKIN))return
        val book=vm.book ?:return
        val revision by vm.app.revision.collectAsState()
        val plan by produceState<CheckinPlan?>(null,revision,book.id){value=withContext(Dispatchers.IO){checkinPlanOf(vm.app,book.id)}}
        Options("Check-ins",plan?.let{checkinRow(it)} ?:"",Icons.Outlined.MailOutline){vm.page=Page.CHECKIN}
    }

    // ·· lifecycle
    override fun recover(app:TallyApp){if(app.allows(Module.CHECKIN))checkinRecover(app)}
    override fun resumed(app:TallyApp){checkinResumed(app)}
    override fun disarm(app:TallyApp){checkinDisarm(app)}
    override fun chatFree(app:TallyApp,book:String){checkinChatFree(app,book)}

    // ·· Tally's world
    override fun world(ctx:WorldContext)=checkinWorld(ctx)
}
