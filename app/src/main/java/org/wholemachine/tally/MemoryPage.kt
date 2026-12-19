package org.wholemachine.tally

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

@Composable fun MemoryPage(vm:HomeModel) {
    val snap=vm.latest ?:return
    val book=snap.book ?:return
    val era=remember(book.id){vm.app.era(book.id)}
    val profile=book.memory
    var filter by rememberSaveable(book.id){mutableIntStateOf(0)}
    var query by rememberSaveable(book.id){mutableStateOf("")}
    var enable by remember { mutableStateOf(false) }
    var disable by remember { mutableStateOf(false) }
    var source by rememberSaveable(book.id){mutableStateOf<String?>(null)}
    val list=rememberLazyListState()
    val rows by produceState<List<MemoryItem>?>(null,book,snap.plans){
        value=withContext(Dispatchers.Default){book.memoryItems(snap.plans,vm.app.historyLane.read(book))}
    }
    val all=rows.orEmpty()
    val matched by produceState<List<MemoryItem>>(emptyList(),rows,query,filter){
        value=withContext(Dispatchers.Default) {
            all.filter { item ->
                val match=when(filter){
                    1->item.mark==Marking.KEEP
                    2->item.unfinished && item.canRecall
                    3->item.reason==RecallReason.YOUR_TASTE || item.reason==RecallReason.THEIR_TASTE
                    4->item.mark==Marking.EXCLUDE || item.mark==Marking.CLOSED
                    else->true
                }
                match && (query.isBlank() || item.source.user.contains(query.trim(),true) ||
                    item.source.answer.orEmpty().contains(query.trim(),true))
            }
        }
    }
    fun back(){
        when{
            source!=null ->source=null
            vm.memoryTarget!=null && vm.memoryFrom!=Page.CHAT ->vm.memoryTarget=null
            else->vm.closePage()
        }
    }
    BackHandler { if(!vm.busy)back() }
    val target=source ?: vm.memoryTarget
    val selected=all.find{it.source.id==target}
    val receipts=profile.receipts[target].orEmpty()
    Column(Modifier.fillMaxSize()){
        Header(if(target==null)"Memory" else if(receipts.isNotEmpty() && source==null)"What came back" else "Original exchange",::back){
            if(target==null)Action(Icons.Outlined.Notes,"View context",!vm.busy){vm.preview()}
        }
        if(target!=null){
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(edge)){
                if(rows==null){CircularProgressIndicator();return@Column}
                if(source==null && receipts.isNotEmpty()){
                    Label("Earlier letters included")
                    Spacer(Modifier.height(8.dp))
                    Minor("These original exchanges went with this request. The reasons you see here stayed on your phone.")
                    for(receipt in receipts){
                        val earlier=all.find{it.source.id==receipt.source} ?:continue
                        Options(earlier.sample.take(90),era.shownDay(earlier.source.posted)+" · "+receipt.reason.explanation,
                            Icons.Outlined.BookmarkBorder){source=earlier.source.id}
                    }
                    HorizontalDivider(color=Rule)
                    Spacer(Modifier.height(16.dp))
                    if(selected==null)Minor("A scheduled letter used these sources.")
                }
                if(selected!=null)key(selected.source.id){MemoryDetail(vm,selected,book)}
            }
            return@Column
        }
        LazyColumn(Modifier.weight(1f).padding(horizontal=edge),state=list,contentPadding=PaddingValues(vertical=18.dp)){
            item {
                Column(Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(16.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Mark(Modifier.size(23.dp),gap=Tint)
                        Text(book.displayName,Modifier.weight(1f).padding(horizontal=10.dp),color=Ink,fontSize=23.sp,
                            fontFamily=Serif,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Switch(checked=profile.enabled,enabled=!vm.busy,onCheckedChange={ on->
                            if(on)enable=true
                            else if(snap.plans.any{it.state=="open" && it.source.isNotBlank()})disable=true
                            else vm.memoryOptions(false,profile.recent)
                        },modifier=Modifier.semantics{contentDescription="Recall earlier letters"})
                    }
                    Text(if(profile.enabled)"Long memory is on" else "Long memory is off",
                        color=Leaf,fontWeight=FontWeight.SemiBold,fontSize=15.sp)
                    Spacer(Modifier.height(5.dp))
                    Minor(if(profile.enabled)"Up to two relevant letters can return in their original words. Your prompt stays exactly as written."
                        else "Browse the tape here. Turn on recall to bring an older exchange back when its subject comes up.")
                    if(profile.enabled){
                        Spacer(Modifier.height(15.dp))
                        Label("Recent exchanges")
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(7.dp)){
                            for(n in horizons)FilterChip(selected=n==profile.recent,
                                onClick={vm.memoryOptions(true,n)},enabled=!vm.busy,
                                label={Text(if(n==0)"Full" else "Last "+n)},
                                colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Leaf,selectedLabelColor=OnLeaf))
                        }
                        Minor("Full keeps the usual 256 KB window. Shorter windows let you try recall sooner. Older letters stay on the tape.")
                    }
                }
                Spacer(Modifier.height(17.dp))
                OutlinedTextField(query,{query=it},modifier=Modifier.fillMaxWidth().testTag("memorySearch"),
                    colors=lineColors(),shape=fieldShape,singleLine=true,placeholder={Text("Search your letters")},
                    leadingIcon={Icon(Icons.Outlined.Search,null)},trailingIcon={if(query.isNotEmpty())Action(Icons.Outlined.Close,"Clear search"){query=""}})
                FlowRow(Modifier.fillMaxWidth().padding(vertical=6.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf("All","Kept","Open","Tastes","Set aside").forEachIndexed{i,name->
                        FilterChip(selected=i==filter,onClick={filter=i},label={Text(name,fontSize=12.sp)},
                            colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Tint,selectedLabelColor=Leaf))
                    }
                }
                Minor(when(filter){
                    3 -> "Possible preferences from your words and the replies. Check the exchange before drawing conclusions."
                    2 -> "Open ideas and linked invitations. A calendar date means a return is scheduled."
                    4 -> "Closed thoughts stay in recent chat. Excluded pairs stay out of future context."
                    else -> "Open a letter to see why it might return, keep it or set it aside."
                })
                Spacer(Modifier.height(14.dp))
            }
            if(rows==null)item{LinearProgressIndicator()}
            else if(matched.isEmpty())item {
                Text(if(all.isEmpty())"Your first letter starts here." else "No matching letters.",
                    Modifier.padding(vertical=18.dp),color=Ink,fontSize=21.sp,fontFamily=Serif)
                if(all.isEmpty())Minor("After the first reply, you can come back to the exchange here.")
            }
            items(matched,key={it.source.id}){item->
                Column(Modifier.fillMaxWidth().clickable(enabled=!vm.busy){source=item.source.id}
                    .testTag("memory-"+item.source.id).padding(vertical=15.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Text(item.category,color=Clay,fontSize=13.sp,fontWeight=FontWeight.Medium,modifier=Modifier.weight(1f))
                        Minor(era.shownDay(item.source.posted))
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(item.sample,color=Ink,fontFamily=Serif,fontSize=18.sp,lineHeight=24.sp,
                        maxLines=3,overflow=TextOverflow.Ellipsis)
                    item.pending?.due?.let{Minor("Return · "+whenText(it),Modifier.padding(top=6.dp),Leaf)}
                    if(item.restriction!=null && item.mark!=Marking.EXCLUDE)Minor(item.restriction,Modifier.padding(top=6.dp))
                }
                HorizontalDivider(color=Rule)
            }
        }
    }
    if(enable)AlertDialog(onDismissRequest={enable=false},title={Text("Let earlier letters return?",fontFamily=Serif)},
        text={Text("This profile can send up to two matching older exchanges to your AI provider with your message, or revisit one linked to a scheduled letter. Selection happens on your phone. No extra model call. Review your letters here and exclude anything private.")},
        confirmButton={TextButton(onClick={enable=false;vm.memoryOptions(true,profile.recent)}){Text("Enable recall")}},
        dismissButton={TextButton(onClick={enable=false}){Text("Cancel")}})
    if(disable)AlertDialog(onDismissRequest={disable=false},title={Text("Pause recall?",fontFamily=Serif)},
        text={Text("This cancels pending letters linked to memories. Your saved exchanges and ordinary agenda items stay here.")},
        confirmButton={TextButton(onClick={disable=false;vm.memoryOptions(false,profile.recent)}){Text("Turn off")}},
        dismissButton={TextButton(onClick={disable=false}){Text("Cancel")}})
}

@Composable private fun MemoryDetail(vm:HomeModel,item:MemoryItem,book:LetterBook){
    val e=item.source
    val m=item.mark
    val snap=vm.latest ?:return
    var exclude by remember {mutableStateOf(false)}
    Label(vm.app.era(book.id).shownDay(e.posted))
    Spacer(Modifier.height(13.dp))
    Text(item.category,color=Ink,fontFamily=Serif,fontSize=26.sp)
    Spacer(Modifier.height(7.dp))
    Minor(when {
        m==Marking.EXCLUDE -> "This pair stays on the tape and out of future context. Other letters may still mention it."
        m==Marking.CLOSED -> "Closed to long recall. It can still be part of the recent conversation."
        item.restriction!=null -> item.restriction+" It stays out of long recall."
        m==Marking.KEEP -> "Kept for later. This gets more weight if its subject comes up again."
        item.unfinished -> "A possible thread to pick up again. You can close it when the question is settled."
        item.reason==RecallReason.YOUR_TASTE -> "Your wording suggests a preference. The original words are the only evidence."
        item.reason==RecallReason.THEIR_TASTE -> "The reply expresses a possible preference. It is never added to the prompt."
        else -> "This exchange can return when several distinctive words match a later message."
    })
    Spacer(Modifier.height(17.dp))
    if(m!=Marking.EXCLUDE){
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(7.dp)){
            for((choice,label) in listOf(Marking.AUTO to "Auto",Marking.KEEP to "Keep",Marking.OPEN to "Unfinished",Marking.CLOSED to "Close")){
                FilterChip(selected=m==choice,label={Text(label)},enabled=!vm.busy && item.mayMark(choice),
                    onClick={if(choice!=m)vm.mark(e.id,choice)},colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Leaf,selectedLabelColor=OnLeaf))
            }
        }
        if(item.pending!=null) {
            Minor("Scheduled for "+whenText(item.pending.due!!)+". Closing or excluding this exchange cancels its return.")
            TextButton(onClick={vm.closeItem(item.pending)},enabled=!vm.busy){Text("Cancel return")}
        }else if(item.canRecall) {
            if(book.memory.enabled && snap.initiative && vm.app.allows(Module.FIRST))
                TextButton(onClick={vm.returnToLetter(item)},enabled=!vm.busy){Text("Schedule a return")}
            else Minor(when{
                !book.memory.enabled -> "Turn on long memory and Write first to schedule a return."
                !vm.app.allows(Module.FIRST) -> "To schedule a return, turn on Agenda and Initiative in Circuit breakers."
                else -> "Turn on Write first in Agenda to schedule a return."
            },Modifier.padding(top=5.dp))
        }
    }
    Spacer(Modifier.height(16.dp))
    HorizontalDivider(color=Rule)
    Spacer(Modifier.height(18.dp))
    Label("You")
    Spacer(Modifier.height(7.dp))
    SelectionContainer{Text(e.user.ifBlank{"Photo"},color=Ink,fontSize=16.sp,lineHeight=23.sp)}
    Spacer(Modifier.height(22.dp))
    Label(book.displayName)
    Spacer(Modifier.height(7.dp))
    SelectionContainer{Text(book.replies.dashes(e.answer.orEmpty()),color=Ink,fontFamily=Serif,fontSize=18.sp,lineHeight=26.sp)}
    Spacer(Modifier.height(16.dp))
    HorizontalDivider(color=Rule)
    TextButton(onClick={if(m==Marking.EXCLUDE)vm.mark(e.id,Marking.AUTO) else exclude=true},enabled=!vm.busy){
        Text(if(m==Marking.EXCLUDE)"Restore to context" else "Exclude from context",color=Clay)
    }
    if(exclude)AlertDialog(onDismissRequest={exclude=false},title={Text("Exclude this exchange?",fontFamily=Serif)},
        text={Text("Both messages stay on the tape. They will be left out of future chat and recall, even with long memory off. Linked returns are cancelled. Other letters and earlier provider requests do not change.")},
        confirmButton={TextButton(onClick={exclude=false;vm.mark(e.id,Marking.EXCLUDE)}){Text("Exclude")}},
        dismissButton={TextButton(onClick={exclude=false}){Text("Cancel")}})
}
