package org.wholemachine.tally

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.*

import android.app.NotificationManager
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Build
import java.time.*
import java.time.format.DateTimeFormatter

@Composable fun rememberAskNotifications(vm:HomeModel):()->Unit {
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if(!allowed)vm.info="Notifications are off. Scheduled items still appear inside Tally."
    }
    return {
        if(Build.VERSION.SDK_INT>=33 && !vm.app.getSystemService(NotificationManager::class.java).areNotificationsEnabled())
            permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }
}

@Composable fun Agenda(vm:HomeModel) {
    val snap=vm.latest ?:return
    val ask=rememberAskNotifications(vm)
    val pending=snap.plans.filter{it.state=="open"}
    val done=snap.plans.filter{it.state!="open"}.reversed()
    // Why a letter of hers was held back (AgendaVoice: L3 or the JEV review), by plan.
    val held=remember(snap.plans){ snap.book?.id?.let{b->runCatching{AgendaVoice.drops(vm.app.tape.setting(AgendaVoice.key(b))).associate{it.plan to it.reason}}.getOrNull()}.orEmpty() }
    var showDone by remember { mutableStateOf(false) }
    var enable by remember { mutableStateOf(false) }
    var cancel by remember { mutableStateOf<Plan?>(null) }
    Column(Modifier.fillMaxSize()) {
        Header("Agenda",vm::closePage) {
            if(vm.app.allows(Module.RECORDS))Action(Icons.Outlined.Search,"Search my records",!vm.busy){vm.openRecords()}
            Action(Icons.Outlined.Add,"New item",!vm.busy){vm.invitation=null;vm.page=Page.ADD}
        }
        LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(horizontal=edge,vertical=17.dp)) {
            item {
                Column(Modifier.clip(fieldShape).background(Tint).padding(16.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text("Write first",color=Ink,fontFamily=Serif,fontSize=23.sp,modifier=Modifier.weight(1f))
                    Switch(checked=snap.initiative && vm.app.allows(Module.FIRST),onCheckedChange={on ->
                            if (on) enable=true else vm.enable(false)
                        },enabled=!vm.busy && snap.keySet && vm.app.allows(Module.FIRST),modifier=Modifier.semantics{contentDescription="Allow initiative"})
                    }
                    Minor(if(!vm.app.allows(Module.FIRST)) "Initiative is off in Circuit breakers." else if(snap.initiative) "Tally can plan reminders and revisit unfinished thoughts. Turn off to pause automatic letters."
                        else "Allow Tally to pick up an unfinished thought later, even when the app is closed.")
                    if(snap.initiative && snap.status!=null) {
                        Spacer(Modifier.height(8.dp));Minor("Last review · "+snap.status,color=Leaf)
                    }
                }
                Spacer(Modifier.height(25.dp))
                Label("Up next")
                Spacer(Modifier.height(10.dp))
            }
            if(pending.isEmpty()) item {
                Text("Nothing scheduled",color=Ink,fontFamily=Serif,fontSize=22.sp,modifier=Modifier.padding(top=16.dp,bottom=6.dp))
                Minor("Keep a to-do, set a timer or choose a day for a reminder.")
            }
            items(pending,key={it.id}) { p ->
                Row(Modifier.fillMaxWidth().padding(vertical=13.dp),verticalAlignment=Alignment.CenterVertically) {
                    if(p.mode=="todo") Action(Icons.Outlined.RadioButtonUnchecked,"Mark done",!vm.busy){vm.closeItem(p)}
                    else Icon(if(p.mode=="wake") Icons.Outlined.MailOutline else Icons.Outlined.Schedule,null,tint=Clay,
                        modifier=Modifier.padding(start=1.dp,end=14.dp).size(21.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.topic,color=Ink,fontSize=16.sp,lineHeight=22.sp)
                        Minor((when(p.mode) {"todo"->"To-do";"wake"->"Letter";else->"Reminder"})+
                            (if(p.origin=="model")" by "+(snap.book?.displayName ?: "Tally") else "")+(p.due?.let{ " · "+whenText(it) } ?: ""))
                        if(p.source.isNotEmpty() && vm.app.allows(Module.MEMORY))
                            TextButton(onClick={vm.openMemory(p.source)}){Text("Original exchange")}
                    }
                    if(p.mode!="todo") Action(Icons.Outlined.Close,"Cancel item",!vm.busy){cancel=p}
                }
                HorizontalDivider(color=Rule)
            }
            if (done.isNotEmpty()) item {
                Spacer(Modifier.height(19.dp))
                TextButton(onClick={showDone=!showDone}){
                    Text((if(showDone)"Hide history" else "History")+" ("+done.size+")")
                    Icon(if(showDone)Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,null)
                }
            }
            if(showDone) items(done,key={it.id}) { p ->
                Column(Modifier.fillMaxWidth().padding(vertical=9.dp)) {
                    Text(p.topic,color=Muted,fontSize=15.sp)
                    Minor(when(p.state) { "due"->"Reminder reached";"written"->"Letter added";"quiet"->"Stayed quiet"
                        "held"->"Held"+(held[p.id]?.let{": $it"} ?:"")
                        "superseded"->"Conversation changed";"paused"->"Cancelled when paused";else->p.state.replaceFirstChar{it.titlecase()} }+
                        (p.due?.let{ " · "+whenText(it)}?:""))
                }
            }
            item {
                Spacer(Modifier.height(28.dp))
                Minor("On Android 12 and later reminders come on time; battery saver or a restart can still delay one. Use the phone’s clock for time-critical alarms.")
                if (!vm.app.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
                    TextButton(onClick={
                        val intent=android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,vm.app.packageName)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        vm.app.startActivity(intent)
                    }) {Text("Notification settings")}
                }
            }
        }
        Box(Modifier.padding(horizontal=edge,vertical=12.dp)){
            MainButton("Add to agenda",!vm.busy){vm.invitation=null;vm.page=Page.ADD}
        }
    }
    if(enable) AlertDialog(onDismissRequest={enable=false},title={Text("Let Tally write first?",fontFamily=Serif)},
        text={Text("After each reply, a separate paid request can review the latest exchange, your prompt and local time. It may save a to-do, a reminder or one later check-in. A check-in uses another paid request with recent text and can stay quiet. Automatic letters are scheduled between 9 am and 9 pm. No photos go into these requests.")},
        confirmButton={TextButton(onClick={enable=false;vm.enable(true);ask()}){Text("Enable")}},
        dismissButton={TextButton(onClick={enable=false}){Text("Cancel")}})
    cancel?.let { p -> AlertDialog(onDismissRequest={cancel=null},title={Text("Cancel this item?")},text={Text(p.topic)},
        confirmButton={TextButton(onClick={cancel=null;vm.closeItem(p)}){Text("Cancel item")}},
        dismissButton={TextButton(onClick={cancel=null}){Text("Keep")}}) }
}

@Composable fun AddItem(vm:HomeModel) {
    val context=LocalContext.current
    val ask=rememberAskNotifications(vm)
    val source=vm.invitation
    // Kept through a rotation, which recreates the screen.
    var label by rememberSaveable { mutableStateOf(source?.sample.orEmpty()) }
    var what by rememberSaveable { mutableIntStateOf(if(source==null)0 else 2) }
    var letter by rememberSaveable { mutableStateOf(source!=null) }
    var minutes by rememberSaveable { mutableStateOf("15") }
    var then by rememberSaveable { mutableStateOf(LocalDateTime.now().plusHours(1).withSecond(0).withNano(0)) }
    val future=then.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val allow=vm.latest?.initiative==true && vm.app.allows(Module.FIRST)
    Column(Modifier.fillMaxSize()){
        Header(if(source==null)"New item" else "Return to this letter",vm::closePage)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(edge)){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(9.dp)){
                listOf("To-do","Timer","Date").forEachIndexed { i,t ->
                    if(source==null || i!=0) FilterChip(selected=what==i,onClick={what=i},label={Text(t)},modifier=Modifier.heightIn(min=45.dp))
                }
            }
            Spacer(Modifier.height(18.dp))
            OutlinedTextField(label,{if(it.length<=400)label=it},modifier=Modifier.fillMaxWidth().testTag("topic"),shape=fieldShape,
                label={Text(if(what==0)"What needs doing?" else "What should come back?")},minLines=2,maxLines=5,colors=lineColors())
            Spacer(Modifier.height(16.dp))
            if(what==1) {
                OutlinedTextField(minutes,{s->if(s.length<=6 && s.all{it.isDigit()}) minutes=s},modifier=Modifier.fillMaxWidth(),
                    label={Text("Minutes")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),
                    shape=fieldShape,colors=lineColors())
            }
            if(what==2) {
                Options("Date",then.format(DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy")),Icons.Outlined.CalendarToday) {
                    DatePickerDialog(context,{_,y,m,d->then=LocalDateTime.of(LocalDate.of(y,m+1,d),then.toLocalTime())},
                        then.year,then.monthValue-1,then.dayOfMonth).show()
                }
                Options("Time",then.format(DateTimeFormatter.ofPattern("h:mm a")),Icons.Outlined.Schedule) {
                    TimePickerDialog(context,{_,h,m->then=then.withHour(h).withMinute(m)},then.hour,then.minute,
                        android.text.format.DateFormat.is24HourFormat(context)).show()
                }
            }
            if(what!=0 && allow && source==null) {
                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text("Invite a letter",color=Ink,fontSize=17.sp,modifier=Modifier.weight(1f))
                    Switch(checked=letter,onCheckedChange={letter=it})
                }
            }
            Spacer(Modifier.height(12.dp))
            Minor(when {
                what==0 -> "Check it off when you’re done. To-dos live here on your phone."
                source!=null -> "One paid follow-up may send this topic, the original exchange and recent letters to your AI provider. The profile must be open. On Android 12 and later it starts on time; battery saver or a restart can still delay it."
                letter -> "At this time Tally can send this topic and recent text to your AI provider for a paid follow-up. Keep this thread active. On Android 12 and later it starts on time; battery saver or a restart can still delay it."
                else -> "A local notification only. On Android 12 and later it comes on time, even while the phone sleeps; battery saver can still delay it."
            })
        }
        Box(Modifier.padding(horizontal=edge,vertical=12.dp)){
            MainButton("Save item",label.isNotBlank() && !vm.busy,false) {
                val now=System.currentTimeMillis()
                val due=when(what) { 2->future;1->now+(minutes.toLongOrNull() ?: 0)*60000L;else -> null }
                if (due!=null && due<=now) vm.problem="Choose a time in the future."
                else {
                    vm.addPlan(label,when { what==0 ->"todo";letter->"wake";else->"alert"},due)
                    if(due!=null)ask()
                }
            }
        }
    }
}
