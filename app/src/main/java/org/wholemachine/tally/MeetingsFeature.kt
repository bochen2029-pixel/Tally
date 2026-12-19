package org.wholemachine.tally

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

// Meetings: recording, transcripts, invitations and recall (Module.MEETING and the six that require it). Its files:
// Meeting*.kt, Invitation*.kt, ArchivePage.kt, ArchiveQuery.kt, RecordingIndex.kt, RoomFloor.kt, Debrief.kt,
// Listener.kt, ChangeBrief.kt and this one. A source of Tally's world that starts off.
// design-014: each lane writes only directly below its own marker.
object MeetingsFeature:Feature {
    override val id="meetings"
    override val breaker=Module.MEETING
    override val worldTitle="Meetings"
    override val worldByDefault=false
    // A meeting is of the present, and so are its suggestions from today's model: not in a profile of another time (Era.kt).
    override val present=true

    // ·· navigation and chat (lane shell)
    override val pages get()=listOf(FeaturePage(Page.MEET){MeetingPage(it)})
    @Composable override fun SettingsRows(vm:HomeModel){
        if(!vm.app.allows(Module.MEETING))return
        Options("Meeting preferences","Invitations, participation and initiative",Icons.Outlined.Forum){vm.page=Page.MEETING_OPTIONS}
        Options("Meetings","Record, transcribe or invite Tally",Icons.Outlined.Groups){vm.page=Page.MEET}
        Options("Search recordings","Local transcript search and recall in chat",Icons.Outlined.ManageSearch){vm.archiveRefs=""}
    }
    // Under a reply that drew on recordings, also while it is being written.
    @Composable override fun UnderReply(vm:HomeModel,book:LetterBook,e:Exchange,text:String,free:Boolean){
        if(e.recordingRefs.isNotEmpty() && vm.app.allows(Module.MEETING)){
            TextButton(enabled=free,onClick={vm.archiveRefs=e.recordingRefs}){
                Icon(Icons.Outlined.GraphicEq,null,Modifier.size(17.dp))
                Text("Recording sources · "+e.recordingRefs.split('|').size,Modifier.padding(start=6.dp))
            }
        }
    }

    // ·· lifecycle (lane shell)

    // ·· keeping (lane keep)

    // ·· Tally's world (the source is MeetingsWorld.kt; the lead links it here)
    override fun world(ctx:WorldContext)=meetingsWorld(ctx)

}
