package org.wholemachine.tally

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// My records: this profile's saved sources, searched on the phone, and their Composio connections. Its files:
// RecordCache.kt, RecordConnections.kt, RecordData.kt, RecordSearch.kt, RecordsDialog.kt, ConnectedReader.kt and this
// one. Not a source of Tally's world: excerpts the owner shares close the loop. design-014: each lane writes only
// directly below its own marker.
object RecordsFeature:Feature {
    override val id="records"
    override val breaker=Module.RECORDS
    // Today's mail, calendar and tasks: not in a profile of another time (Era.kt).
    override val present=true

    // ·· navigation and chat (lane shell)
    @Composable override fun LibraryRows(vm:HomeModel){
        if(vm.app.allows(Module.RECORDS))Options("My records","Search saved sources and Agenda",Icons.Outlined.FolderOpen){vm.openRecords()}
    }
    @Composable override fun SettingsRows(vm:HomeModel){
        if(vm.app.allows(Module.RECORDS))Options("Connected records","Gmail, Calendar and Google Tasks · Composio",Icons.Outlined.FolderOpen){vm.openRecords(setup=true)}
    }
    // A question about the owner's own records: Send opens the search, and nothing is shared until the owner reviews.
    override fun claim(vm:HomeModel,book:LetterBook,draft:String):DraftClaim?{
        if((book.queued.isNotEmpty() && !vm.sending) || !vm.app.allows(Module.RECORDS) || !recordQuestion(draft))return null
        return DraftClaim("search your records",true,{free->
            Row(Modifier.fillMaxWidth().clickable(enabled=free){vm.openRecords()}.padding(horizontal=edge,vertical=9.dp),
                verticalAlignment=Alignment.CenterVertically){
                Icon(Icons.Outlined.FolderOpen,null,Modifier.size(17.dp),tint=Leaf)
                Text("Search my records · Review before sharing",Modifier.padding(start=7.dp),fontSize=13.sp,color=Leaf)
            }
        }){it.openRecords()}
    }
    @Composable override fun UnderReply(vm:HomeModel,book:LetterBook,e:Exchange,text:String,free:Boolean){
        if(e.recordRefs.isNotBlank() && vm.app.allows(Module.RECORDS) && text.isNotEmpty()){
            TextButton(enabled=free,onClick={vm.openRecords(refs=e.recordRefs)}){
                Icon(Icons.Outlined.FolderOpen,null,Modifier.size(17.dp))
                Text("My sources · "+e.recordRefs.split('|').size,Modifier.padding(start=6.dp))
            }
        }
    }

    // ·· lifecycle (lane shell)

    // ·· keeping (lane keep)

    // ·· Tally's world (none)

}

fun HomeModel.openRecords(setup:Boolean=false,refs:String=""){
    val b=book ?:return
    if(!app.allows(Module.RECORDS) || sending || busy)return
    pauseDispatch()
    stopPhotoListening()
    recordsWindow=RecordWindow(b.id,setup,refs)
}
