package org.wholemachine.tally

import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay

@Composable fun PartBubbles(parts:List<String>,answered:Boolean=false,abandoned:Boolean=false,considered:Boolean=false) {
    Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.End,verticalArrangement=Arrangement.spacedBy(5.dp)) {
        parts.forEach { words ->
            Box(Modifier.padding(start=29.dp).clip(RoundedCornerShape(18.dp,18.dp,4.dp,18.dp))
                .background(if(abandoned)Sheet else Tint).padding(horizontal=15.dp,vertical=10.dp)){
                SelectionContainer{Text(words,color=if(abandoned)Muted else Ink,fontSize=16.sp,lineHeight=24.sp)}
            }
        }
        Row(Modifier.padding(end=5.dp),verticalAlignment=Alignment.CenterVertically){
            val label=when{
                abandoned->"Saved on phone"
                answered->"Reply received"
                considered->"Timing decided"
                else->"Saved on phone"
            }
            Icon(if(answered)Icons.Outlined.DoneAll else Icons.Outlined.Done,null,Modifier.size(16.dp),tint=if(answered)Leaf else Muted)
            Text(label,Modifier.padding(start=5.dp),fontSize=12.sp,color=Muted)
        }
    }
}

@Composable fun WaitingBar(vm:HomeModel,b:LetterBook,free:Boolean) {
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    val deadline=vm.sendAt
    var left by remember(deadline){mutableLongStateOf((deadline-SystemClock.elapsedRealtime()).coerceAtLeast(0))}
    DisposableEffect(b.id){onDispose{vm.pauseDispatch()}}
    LaunchedEffect(b.id,deadline){
        if(deadline==0L)return@LaunchedEffect
        while(true){
            left=(deadline-SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            if(left==0L)break
            delay(minOf(200L,left))
        }
        if(lifecycle.currentState==Lifecycle.State.RESUMED)vm.dispatchIfDue(b.id,deadline)
        else vm.pauseDispatch()
    }
    val adding=vm.draft.isNotBlank()
    val waiting=deadline>0 && left>0
    HorizontalDivider(color=Rule)
    Row(Modifier.fillMaxWidth().background(Sheet).padding(start=16.dp,end=10.dp,top=3.dp,bottom=3.dp),
        verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f)){
            Text(if(waiting)"Sending in "+((left+999)/1000)+" s" else "Waiting for you",
                color=Ink,fontWeight=FontWeight.Medium,fontSize=14.sp)
            Minor(when{
                b.queued.size==MAX_PARTS ->"Part limit reached"
                adding->"Add or send all"
                b.queued.size==1->"1 part · local"
                else->b.queued.size.toString()+" parts · local"
            })
        }
        if(waiting)Action(Icons.Outlined.Pause,"Pause sending",free,vm::pauseDispatch)
        Action(Icons.Outlined.Edit,"Edit together",free,vm::editTogether)
        Button(onClick={vm.send()},enabled=free,shape=RoundedCornerShape(15.dp),
            colors=ButtonDefaults.buttonColors(containerColor=Leaf,contentColor=OnLeaf),
            contentPadding=PaddingValues(horizontal=13.dp,vertical=11.dp)) {
            Text(if(adding)"Send all" else "Send now",fontSize=14.sp)
        }
    }
}
