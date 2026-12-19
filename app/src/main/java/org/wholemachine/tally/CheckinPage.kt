package org.wholemachine.tally

import android.app.NotificationManager
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.*
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

// Settings → Check-ins (design-checkin §2.2, §2.7), per profile: the rhythm, the hours, what it needs, the next window
// (never the minute) and the last six decisions. Picking a rhythm the first time asks Android, once per phone, to let
// Tally run without battery limits, and asks for notifications.

// The Settings row's subtitle.
fun checkinRow(plan:CheckinPlan,locale:Locale=Locale.getDefault()):String=
    if(!plan.on)"Off" else plan.rhythm.label+" · "+checkinHours(plan.start,locale)+" to "+checkinHours(plan.end,locale)

private fun checkinHours(minute:Int,locale:Locale=Locale.getDefault()):String=
    LocalTime.of(minute/60,minute%60).format(DateTimeFormatter.ofPattern(if(minute%60==0)"h a" else "h:mm a",locale))

private class CheckinView(val state:CheckinState,val slot:CheckinSlot?,val lately:List<CheckinLine>)

// The owner's choices are saved one after another, in the order made.
@OptIn(ExperimentalCoroutinesApi::class)
private val checkinSaves=Dispatchers.IO.limitedParallelism(1)

private fun checkinView(app:TallyApp,book:String):CheckinView{
    val s=checkinState(app,book)
    return CheckinView(s,checkinArmed(app,book),checkinLately(s.log,s.outcomes,checkinDrops(app,book)))
}

private fun checkinExempt(context:Context)=runCatching{
    context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
}.getOrDefault(false)

private fun checkinNotices(context:Context)=runCatching{
    context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
}.getOrDefault(true)

@Composable fun CheckinPage(vm:HomeModel){
    val app=vm.app
    val book=vm.book ?:return
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val revision by app.revision.collectAsState()
    var plan by remember(book.id){mutableStateOf(checkinPlanOf(app,book.id))}
    var view by remember(book.id){mutableStateOf<CheckinView?>(null)}
    var back by remember{mutableIntStateOf(0)}
    var battery by remember{mutableStateOf(false)}
    var shown by remember{mutableStateOf<CheckinLine?>(null)}
    LifecycleResumeEffect(book.id){back++;onPauseOrDispose{}}
    LaunchedEffect(book.id,revision,plan,back){view=withContext(Dispatchers.IO){runCatching{checkinView(app,book.id)}.getOrNull()}}
    val exempt=remember(back){checkinExempt(context)}
    val notices=remember(back){checkinNotices(context)}
    val ask=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){allowed->
        if(!allowed)vm.info="Notifications are off: check-ins would arrive unseen. Her letters still land in chat."
        back++
    }
    fun askNotices(){
        if(Build.VERSION.SDK_INT>=33 && !checkinNotices(context))ask.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }
    fun change(next:CheckinPlan){
        val first=!plan.on && next.on
        plan=next.clamped()
        scope.launch{
            if(withContext(checkinSaves){runCatching{checkinChoose(app,book.id,next)}.isFailure})
                vm.problem="Couldn’t save the change. Check storage and try again."
            app.changed()
        }
        if(first){
            // Once per phone, and only while Android still limits Tally's battery.
            val asked=runCatching{app.tape.setting(CHECKIN_BATTERY)=="1"}.getOrDefault(true)
            if(!asked && !checkinExempt(context))battery=true else askNotices()
        }
    }
    fun pick(minute:Int,set:(Int)->Unit)=TimePickerDialog(context,{_,h,m->set(h*60+m)},minute/60,minute%60,
        DateFormat.is24HourFormat(context)).show()
    fun openBattery(request:Boolean){
        runCatching{
            context.startActivity(if(request)Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,Uri.parse("package:"+context.packageName))
                else Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }.onFailure{runCatching{context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))}}
    }
    Column(Modifier.fillMaxSize()){
        Header("Check-ins",vm::closePage)
        Column(Modifier.verticalScroll(rememberScrollState()).weight(1f).padding(horizontal=edge,vertical=18.dp)){
            Label(book.displayName+" · this profile")
            Spacer(Modifier.height(7.dp))
            Text("Check-ins",fontFamily=Serif,color=Ink,fontSize=26.sp)
            Minor("Tally can write first now and then during the day, a few lines about something from your letters or what’s going on around them, when you haven’t written for a while. It works while the app is closed.",
                Modifier.padding(top=6.dp))
            if(!app.allows(Module.CHECKIN))Minor("Check-ins are off in Circuit breakers. Your choices here are kept.",
                Modifier.padding(top=6.dp),Leaf)
            Spacer(Modifier.height(14.dp))
            Label("Rhythm")
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical=6.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                CheckinRhythm.entries.forEach{r->
                    FilterChip(plan.rhythm==r,{change(plan.copy(rhythm=r))},label={Text(r.label,fontSize=13.sp)},
                        colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Leaf,selectedLabelColor=OnLeaf))
                }
            }
            Minor(when(plan.rhythm){
                CheckinRhythm.OFF -> "Off. Tally writes first only when Write first plans a letter."
                CheckinRhythm.NOW_AND_THEN -> "At most one a day, and not every day."
                CheckinRhythm.FEW -> "At most three a day, at least three hours apart."
            })
            Spacer(Modifier.height(10.dp))
            Options("Starts",checkinHours(plan.start),Icons.Outlined.WbSunny){pick(plan.start){change(plan.copy(start=it))}}
            Options("Ends",checkinHours(plan.end),Icons.Outlined.Bedtime){pick(plan.end){change(plan.copy(end=it))}}
            Minor("Within 9 AM to 9 PM, the hours Write first keeps.")
            Spacer(Modifier.height(20.dp))
            HorizontalDivider(color=Rule)
            Spacer(Modifier.height(16.dp))
            Label("What it needs")
            val facts=view?.state?.facts
            CheckinNeed("Write first on for this profile",facts?.writeFirst!=false,"Turn on Write first in Agenda.")
            CheckinNeed("This profile open in Tally",true,"Tally writes first only in the profile you have open.")
            CheckinNeed("Notifications",notices,"Notifications are off: check-ins would arrive unseen.",
                if(notices)null else "Allow"){
                if(Build.VERSION.SDK_INT>=33)ask.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                else runCatching{context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName))}
            }
            CheckinNeed(if(exempt)"Battery · Not limited" else "Battery · Optimized",exempt,
                "Let Tally run on time, so check-ins come while the phone sleeps.","Change"){openBattery(false)}
            Spacer(Modifier.height(20.dp))
            HorizontalDivider(color=Rule)
            Spacer(Modifier.height(16.dp))
            Label("Next")
            Text(view?.let{checkinNext(it.slot,it.state.facts,plan)} ?:"…",Modifier.padding(top=6.dp),fontFamily=Serif,fontSize=20.sp,color=Ink)
            val lately=view?.lately.orEmpty()
            if(lately.isNotEmpty()){
                Spacer(Modifier.height(18.dp))
                Label("Lately")
                for(l in lately)Text(l.label+(if(l.text!=null)" · Show" else ""),
                    Modifier.fillMaxWidth().clickable(enabled=l.text!=null){shown=l}.padding(vertical=6.dp),color=if(l.text!=null)Leaf else Ink,fontSize=15.sp)
            }
            Spacer(Modifier.height(20.dp))
            Minor("Each check-in is one paid request to your AI provider, made while Tally may be closed. Deciding when costs nothing. Quiet hours and the daily budget apply.")
        }
    }
    if(battery)AlertDialog(onDismissRequest={},
        title={Text("Check-ins on time")},
        text={Text("So check-ins come on time while the phone sleeps, let Tally run without battery limits. Android asks next.")},
        confirmButton={TextButton({
            battery=false
            scope.launch(Dispatchers.IO){runCatching{app.tape.configure(CHECKIN_BATTERY,"1")}}
            openBattery(true)
            askNotices()
        }){Text("Continue")}},
        dismissButton={TextButton({
            battery=false
            scope.launch(Dispatchers.IO){runCatching{app.tape.configure(CHECKIN_BATTERY,"1")}}
            askNotices()
        }){Text("Not now")}})
    shown?.let{l->AlertDialog(onDismissRequest={shown=null},
        title={Text("Not sent")},
        text={Text(l.text.orEmpty(),Modifier.verticalScroll(rememberScrollState()))},
        confirmButton={TextButton({shown=null}){Text("Close")}})}
}

// One need: its state, and a fix when it isn't met.
@Composable private fun CheckinNeed(title:String,met:Boolean,fix:String,action:String?=null,act:()->Unit={}){
    Row(Modifier.fillMaxWidth().padding(vertical=7.dp),verticalAlignment=Alignment.CenterVertically){
        Icon(if(met)Icons.Outlined.CheckCircle else Icons.Outlined.Info,null,Modifier.size(20.dp),tint=if(met)Leaf else Muted)
        Column(Modifier.weight(1f).padding(start=12.dp)){
            Text(title,color=Ink,fontSize=15.sp)
            if(!met)Minor(fix)
        }
        if(action!=null)TextButton(act){Text(action)}
    }
}
