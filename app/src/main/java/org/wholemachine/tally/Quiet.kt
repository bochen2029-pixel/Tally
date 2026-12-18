package org.wholemachine.tally

import android.app.ActivityManager
import android.app.Notification
import android.app.TimePickerDialog
import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

// Lane quiet: quiet hours and a daily budget for background paid requests. Phone-wide, not per profile.
// The plan, today's count and the last few held requests live in the tape's local key/values
// (option/quiet/...), so they travel with Keep a copy.

// The answer to one request for background work. ok: the caller may make ONE paid background
// request now, and it has been counted. Otherwise at is the earliest time to try again (the end of
// quiet hours, or tomorrow when the day's budget is spent) and why is one short sentence for the UI.
data class Allowance(val ok:Boolean,val at:Long,val why:String="")

private const val DAY_MINUTES=24*60
// Background requests a day: no limit, 3, 10, 25 or none.
private val budgetChoices=listOf<Int?>(null,3,10,25,0)

// start and end are minutes after local midnight. A start after the end runs overnight, and equal times
// mean no quiet hours. limit is background requests a day: null for no limit, 0 for none.
data class QuietPlan(val on:Boolean=false,val start:Int=22*60,val end:Int=8*60,val limit:Int?=null){
    val packed get()=listOf(if(on)"1" else "0",start,end,limit ?:"").joinToString("|")
    // The end of the quiet hours that contain now, or null outside them. The hours are wall-clock times, so a
    // DST change shortens or lengthens the night; an end skipped by a spring-forward gap ends at the change.
    fun until(now:Long,zone:ZoneId=ZoneId.systemDefault()):Long?{
        if(!on || start==end)return null
        val t=Instant.ofEpochMilli(now).atZone(zone)
        val minute=t.hour*60+t.minute
        val day=when{
            start<end -> if(minute in start until end)t.toLocalDate() else return null
            minute>=start -> t.toLocalDate().plusDays(1)
            minute<end -> t.toLocalDate()
            else -> return null
        }
        return wallClock(day,end,zone,now)
    }
    fun allowance(now:Long,used:Int,zone:ZoneId=ZoneId.systemDefault(),locale:Locale=Locale.getDefault()):Allowance{
        until(now,zone)?.let{return Allowance(false,it,"Quiet hours until "+clockAt(it,zone,locale)+".")}
        val cap=limit
        if(cap==null || used<cap)return Allowance(true,now)
        // Held to the next local midnight, or to the end of the quiet hours that cover it.
        val midnight=nextMidnight(now,zone)
        return Allowance(false,until(midnight,zone) ?:midnight,
            if(cap==0)"The background budget is set to None." else "Today’s background budget is spent.")
    }
    companion object {
        fun read(v:String?):QuietPlan=runCatching{
            val p=v!!.split('|')
            require(p.size==4)
            val start=p[1].toInt()
            val end=p[2].toInt()
            require(start in 0 until DAY_MINUTES && end in 0 until DAY_MINUTES)
            QuietPlan(p[0]=="1",start,end,if(p[3].isEmpty())null else p[3].toInt().also{require(it in 0..1000)})
        }.getOrDefault(QuietPlan())
    }
}

// The instant of a wall-clock minute on a local date, later than after: the change itself for a time that a
// DST gap skips, and the second of two for a time an overlap repeats once the first has passed.
private fun wallClock(date:LocalDate,minute:Int,zone:ZoneId,after:Long):Long{
    val local=date.atTime(minute/60,minute%60)
    zone.rules.getTransition(local)?.takeIf{it.isGap}?.let{return it.instant.toEpochMilli()}
    val early=local.atZone(zone)
    val t=early.toInstant().toEpochMilli()
    return if(t>after)t else early.withLaterOffsetAtOverlap().toInstant().toEpochMilli()
}
private fun nextMidnight(now:Long,zone:ZoneId=ZoneId.systemDefault()):Long=
    Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

private fun clockPattern(minute:Int,locale:Locale)=DateTimeFormatter.ofPattern(if(minute==0)"h a" else "h:mm a",locale)
// "10 PM" or "7:30 AM".
private fun clockText(minuteOfDay:Int,locale:Locale=Locale.getDefault()):String=
    LocalTime.of(minuteOfDay/60,minuteOfDay%60).format(clockPattern(minuteOfDay%60,locale))
private fun clockAt(t:Long,zone:ZoneId=ZoneId.systemDefault(),locale:Locale=Locale.getDefault()):String=
    Instant.ofEpochMilli(t).atZone(zone).let{it.format(clockPattern(it.minute,locale))}

// A letter by post held to a later time stays open, within the bounds a stored pause allows (36 hours
// from the letter). Null when it can't move that far; the caller pauses the return instead.
fun Pause.postponed(due:Long):Pause?=copy(due=due).takeIf{live && move==Move.LATER && due>this.due && Pause.read(it.packed)==it}

// The latest a Write first plan about the letter at [at] is still made: within the hour. One held by quiet hours or
// the daily budget to [held] gets an hour from then, and when Android runs it later still (a phone asleep at 8 AM),
// it is made up to 36 hours after its letter, the bound a hold keeps to.
fun planDeadline(at:Long,held:Long):Long=if(held>0L)maxOf(held+3_600_000L,at+36*3_600_000L) else at+3_600_000L

// One held request for the page: its kind, the caller's reference, why, its new time and when it was held.
data class HeldRequest(val kind:String,val ref:String,val why:String,val at:Long,val held:Long)
private const val KEPT=6
private fun readHeld(v:String?):List<HeldRequest> = if(v.isNullOrBlank())emptyList() else runCatching{
    Json.parseToJsonElement(v).jsonArray.mapNotNull{e->
        val o=e as? JsonObject ?:return@mapNotNull null
        fun s(k:String)=(o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        HeldRequest(s("kind"),s("ref"),s("why"),s("at").toLongOrNull() ?:return@mapNotNull null,s("held").toLongOrNull() ?:0L)
    }
}.getOrDefault(emptyList())
private fun packHeld(list:List<HeldRequest>)=buildJsonArray{
    for(h in list)addJsonObject{put("kind",h.kind);put("ref",h.ref);put("why",h.why);put("at",h.at);put("held",h.held)}
}.toString()
// Asking again for the same item replaces its line instead of adding one.
private fun HeldRequest.sameAs(o:HeldRequest)=if(ref.isNotEmpty() || o.ref.isNotEmpty())ref==o.ref else kind==o.kind && at==o.at

// The plan, today's count and the held list, read and written through get and put. One lock for the
// process: workers run at the same time, and the day's count must not lose an update.
class QuietBook(private val get:(String)->String?,private val put:(String,String)->Unit){
    constructor(app:TallyApp):this({app.tape.setting(it)},{k,v->app.tape.configure(k,v)})
    fun plan()=QuietPlan.read(get(PLAN))
    fun configure(plan:QuietPlan)=put(PLAN,plan.packed)
    fun used(now:Long,zone:ZoneId=ZoneId.systemDefault())=countOn(get(COUNT),dayOf(now,zone))
    fun held()=readHeld(get(HELD))
    fun ask(kind:String,ref:String,now:Long,zone:ZoneId=ZoneId.systemDefault()):Allowance=synchronized(lock){
        val day=dayOf(now,zone)
        val used=countOn(get(COUNT),day)
        val a=plan().allowance(now,used,zone)
        if(a.ok)put(COUNT,"$day|${used+1}")
        else runCatching{
            val entry=HeldRequest(kind,ref,a.why,a.at,now)
            put(HELD,packHeld((listOf(entry)+held().filterNot{it.sameAs(entry)}).take(KEPT)))
        }
        a
    }
    // A held request whose caller moved it later still (a letter by post kept out of the night) shows its real time.
    fun retime(ref:String,at:Long)=synchronized(lock){
        if(ref.isNotEmpty())held().takeIf{list->list.any{it.ref==ref}}?.let{list->
            put(HELD,packHeld(list.map{if(it.ref==ref)it.copy(at=at) else it}))}
    }
    // A request that went ahead after all (a Go move at its deadline) leaves the held list.
    fun forget(ref:String)=synchronized(lock){
        if(ref.isNotEmpty())held().takeIf{list->list.any{it.ref==ref}}?.let{list->put(HELD,packHeld(list.filterNot{it.ref==ref}))}
    }
    // An allowed request whose work was already claimed (by Android running a worker again, two workers at once, or
    // Answer now) makes no request, so its count goes back. now is the time it asked with, so it counts off that day.
    fun giveBack(now:Long,zone:ZoneId=ZoneId.systemDefault())=synchronized(lock){
        val day=dayOf(now,zone)
        val used=countOn(get(COUNT),day)
        if(used>0)put(COUNT,"$day|${used-1}")
    }
    companion object {
        private val lock=Any()
        private const val PLAN="quiet/plan"
        private const val COUNT="quiet/count"
        private const val HELD="quiet/held"
        private fun dayOf(now:Long,zone:ZoneId)=Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString()
        private fun countOn(v:String?,day:String)=v?.split('|')?.takeIf{it.size==2 && it[0]==day}?.get(1)?.toIntOrNull() ?:0
    }
}

// (Initiative is already the meeting-initiative enum in Invitation.kt.)
object Unattended {
    // Every paid request that Tally starts without the owner present asks here first.
    // kind: "post" (a letter by post), "first" (Write first), "go" (a Go move), "errand", "followup".
    fun ask(app:TallyApp,kind:String,now:Long=System.currentTimeMillis()):Allowance=askFor(app,kind,"",now)
    // The same, with ref naming the item ("post/<turn>", "go/<game>/<rev>"), so its own screen can find the
    // reason and asking again for it replaces its line on the page. Settings that can't be read change nothing.
    fun askFor(app:TallyApp,kind:String,ref:String,now:Long=System.currentTimeMillis()):Allowance=
        runCatching{QuietBook(app).ask(kind,ref,now)}.getOrElse{Allowance(true,now)}
    // False during quiet hours: notifications then arrive silently.
    fun mayNotify(app:TallyApp,now:Long=System.currentTimeMillis()):Boolean=
        runCatching{QuietBook(app).plan().until(now)==null}.getOrDefault(true)
    fun plan(app:TallyApp)=QuietBook(app).plan()
    fun configure(app:TallyApp,plan:QuietPlan)=QuietBook(app).configure(plan)
    fun used(app:TallyApp,now:Long=System.currentTimeMillis())=QuietBook(app).used(now)
    fun held(app:TallyApp)=QuietBook(app).held()
    fun forget(app:TallyApp,ref:String){runCatching{QuietBook(app).forget(ref)}}
    fun retime(app:TallyApp,ref:String,at:Long){runCatching{QuietBook(app).retime(ref,at)}}
    fun giveBack(app:TallyApp,now:Long){runCatching{QuietBook(app).giveBack(now)}}
    // Tally is on screen. A Go move asked for now answers a stone the owner just played, like the reply to a
    // letter they send, so it never asks.
    fun present():Boolean=runCatching{
        val info=ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        info.importance<=ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }.getOrDefault(false)
}

// During quiet hours Tally's notifications still post, without sound, vibration or a heads-up: each is a group
// child whose summary would alert, and no summary is posted. setSilent does the same from Android 12; this
// works from Android 8 on the default-importance channels Tally creates.
fun Notification.Builder.quietly(context:Context):Notification.Builder{
    val app=context.applicationContext as? TallyApp ?:return this
    return if(Unattended.mayNotify(app))this else setGroup("tally-quiet").setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
}

// The Settings row's subtitle.
fun quietNote(app:TallyApp):String=runCatching{
    val now=System.currentTimeMillis()
    val plan=Unattended.plan(app)
    val used=Unattended.used(app,now)
    val quiet=when{
        !plan.on || plan.start==plan.end -> "No quiet hours"
        else -> plan.until(now)?.let{"Quiet until "+clockAt(it)} ?:("Quiet "+clockText(plan.start)+" to "+clockText(plan.end))
    }
    quiet+" · "+when(plan.limit){
        null -> if(used==0)"no limit" else "$used today, no limit"
        0 -> "none in the background"
        else -> "$used of ${plan.limit} today"
    }
}.getOrDefault("No quiet hours · no limit")

private fun kindName(kind:String)=when(kind){
    "post"->"Letter by post"
    "first"->"Write first"
    "go"->"Correspondence Go"
    "errand"->"Errand"
    "followup"->"Check-again"
    else->kind.replaceFirstChar{it.uppercase()}
}
private fun budgetName(n:Int?)=when(n){null->"No limit";0->"None";else->n.toString()}
// "11:04 PM" today, "Dec 16, 11:04 PM" on another day.
private fun heldText(t:Long,now:Long):String{
    val z=localDate(t)
    return z.format(DateTimeFormatter.ofPattern(if(z.toLocalDate()==localDate(now).toLocalDate())"h:mm a" else "MMM d, h:mm a",Locale.getDefault()))
}

// Under a held item on its own screen: why it moved, while the time it moved to still stands.
@Composable fun QuietHeldNote(app:TallyApp,ref:String,at:Long){
    val h=remember(ref,at){runCatching{Unattended.held(app).firstOrNull{it.ref==ref && it.at==at}}.getOrNull()} ?:return
    Minor("Moved · "+h.why,Modifier.padding(top=3.dp),Clay)
}
// On the board, for a move held while you were away.
@Composable fun QuietGoNote(app:TallyApp,g:GoGame,revision:Long){
    val ref="go/"+g.id+"/"+g.rev
    val h=remember(ref,revision){runCatching{Unattended.held(app).firstOrNull{it.ref==ref}}.getOrNull()}
    if(h==null || h.at<=System.currentTimeMillis())return
    Minor("Held while you were away. "+h.why,Modifier.fillMaxWidth().padding(7.dp),Clay)
}

@Composable fun QuietPage(vm:HomeModel){
    val app=vm.app
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val revision by app.revision.collectAsState()
    var plan by remember{mutableStateOf(runCatching{Unattended.plan(app)}.getOrDefault(QuietPlan()))}
    var now by remember{mutableLongStateOf(System.currentTimeMillis())}
    LaunchedEffect(Unit){while(true){delay(30_000);now=System.currentTimeMillis()}}
    val used=remember(revision,plan,now/60_000){runCatching{Unattended.used(app,now)}.getOrDefault(0)}
    val held=remember(revision,plan){runCatching{Unattended.held(app)}.getOrDefault(emptyList())}
    fun change(next:QuietPlan){
        plan=next
        scope.launch{
            if(withContext(Dispatchers.IO){runCatching{Unattended.configure(app,next)}.isFailure})
                vm.problem="Couldn’t save the change. Check storage and try again."
            app.changed()
        }
    }
    fun pick(minute:Int,set:(Int)->Unit)=TimePickerDialog(context,{_,h,m->set(h*60+m)},minute/60,minute%60,
        DateFormat.is24HourFormat(context)).show()
    Column(Modifier.fillMaxSize()){
        Header("Quiet hours and budget",vm::closePage)
        Column(Modifier.verticalScroll(rememberScrollState()).weight(1f).padding(horizontal=edge,vertical=18.dp)){
            Label("Every profile on this phone")
            Spacer(Modifier.height(7.dp))
            Text("While you’re away",fontFamily=Serif,color=Ink,fontSize=26.sp)
            Minor("Some paid requests start without you: letters by post, Write first plans and letters, Go moves made while you’re away, and errands and check-agains. These settings hold them. Anything you start yourself never counts, such as a letter you send or set to post later, Answer now or Retry.",
                Modifier.padding(top=6.dp))
            Spacer(Modifier.height(6.dp))
            ChoiceRow("Quiet hours","Nothing paid starts in the background during these hours. Tally’s notifications arrive silently, with no sound, vibration or pop-up. Letters still arrive and the Lit window still lights.",
                plan.on){change(plan.copy(on=it))}
            Options("Starts",clockText(plan.start),Icons.Outlined.Bedtime){pick(plan.start){change(plan.copy(start=it))}}
            Options("Ends",clockText(plan.end),Icons.Outlined.WbSunny){pick(plan.end){change(plan.copy(end=it))}}
            Minor(when{
                plan.start==plan.end -> "Start and end are the same, so there are no quiet hours."
                !plan.on -> "Off. Background requests can start at any hour."
                else -> plan.until(now)?.let{"Quiet now, until "+clockAt(it)+"."}
                    ?:("Quiet from "+clockText(plan.start)+" to "+clockText(plan.end)+(if(plan.start>plan.end)" the next morning." else "."))
            },color=Leaf)
            Minor("Held work starts when quiet hours end. Letters, Go moves and wager reminders arrive without a sound. Your own Agenda reminders and timers still ring.",
                Modifier.padding(top=6.dp))
            Spacer(Modifier.height(22.dp))
            HorizontalDivider(color=Rule)
            Spacer(Modifier.height(18.dp))
            Label("Background budget")
            Text("Background requests a day",Modifier.padding(top=6.dp),fontFamily=Serif,fontSize=22.sp,color=Ink)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical=6.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                budgetChoices.forEach{n->
                    FilterChip(plan.limit==n,{change(plan.copy(limit=n))},label={Text(budgetName(n),fontSize=13.sp)},
                        colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Leaf,selectedLabelColor=OnLeaf))
                }
            }
            Column(Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(16.dp)){
                Text(when(plan.limit){null->"$used today";0->"None allowed";else->"$used of ${plan.limit} today"},
                    color=Ink,fontFamily=Serif,fontSize=22.sp)
                Minor(when(plan.limit){
                    null -> "Counted from midnight. With no limit, nothing waits for the count."
                    0 -> "Nothing starts in the background. A letter by post waits for Answer now. A Go move still goes before its 72-hour clock runs out."
                    else -> "Counted from midnight. Once the budget is spent, held work waits until midnight, or until quiet hours end."
                },Modifier.padding(top=3.dp))
            }
            Minor("Each count is one background task, usually a single paid request to your AI provider. Usage lists every call.",
                Modifier.padding(top=8.dp))
            Spacer(Modifier.height(22.dp))
            HorizontalDivider(color=Rule)
            Spacer(Modifier.height(18.dp))
            Label("Held lately")
            if(held.isEmpty())Minor("Nothing has been held.",Modifier.padding(top=8.dp))
            held.forEach{h->
                Column(Modifier.fillMaxWidth().padding(vertical=10.dp)){
                    Text(kindName(h.kind),color=Ink,fontSize=16.sp,fontWeight=FontWeight.Medium)
                    Minor(h.why)
                    Minor("New time · "+aroundTime(h.at,now)+"  ·  held "+heldText(h.held,now),color=Leaf)
                }
                HorizontalDivider(color=Rule)
            }
            Spacer(Modifier.height(12.dp))
            Minor("Work already held keeps its new time when you change these settings. Answer now still works for a letter by post.")
        }
    }
}
