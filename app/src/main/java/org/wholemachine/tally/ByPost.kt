package org.wholemachine.tally

// Lane: letters by post. Tally may take time over a letter that deserves it and write back hours later.
// The decision rides on Room for quiet (Participation.kt); the return reuses Delayed and its worker.

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private const val HOUR=3_600_000L
// A letter this long can be weighed for a later reply even with a question in it.
const val LONG_LETTER=600
private const val LETTER_LIMIT=12_000

// Night runs from 22:00 to 08:00 local time. A reply due then waits for the morning.
fun morningAfter(t:Long,zone:ZoneId=ZoneId.systemDefault()):Long {
    val date=Instant.ofEpochMilli(t).atZone(zone)
    if(date.hour in 8..21)return t
    return date.plusDays(if(date.hour>=22)1 else 0).withHour(8).withMinute(0)
        .withSecond(0).withNano(0).toInstant().toEpochMilli()
}
fun laterDue(at:Long,hours:Int,tonight:Boolean=false,zone:ZoneId=ZoneId.systemDefault()):Long =
    (at+hours*HOUR).let{if(tonight)it else morningAfter(it,zone)}

private val askedTonight=Regex("""(?i)\b(?:write|reply|respond|answer|get back|hear (?:back )?from you|send)\b[^.!?\n]{0,60}\b(?:tonight|this evening|before bed)\b|\b(?:tonight|this evening)\b[^.!?\n]{0,30}\b(?:is fine|works|is okay|is ok|would be (?:nice|lovely|great))\b""")
fun asksTonight(text:String)=askedTonight.containsMatchIn(text.replace('’','\''))

private val takesTime=Regex("""(?i)\b(?:take (?:your|some) time|no rush|no hurry|in your own time|when you(?:'ve| have) had (?:a chance|time)|think (?:about it|about this|it over|this over|on it)|sleep on it|mull (?:it|this) over|get back to me|write (?:me )?back (?:later|when)|reply (?:later|whenever)|whenever you(?:'re| are) ready)\b""")
private val pressing=Regex("""(?i)\b(?:urgent(?:ly)?|emergency|asap|right away|immediately|right now|as soon as (?:possible|you can)|answer now|reply now)\b""")

// The local gate for a possible later reply. The timing decision itself still prefers an answer.
fun LetterBook.considered(text:String):Boolean {
    val t=text.trim().replace('’','\'')
    return replies.later && t.length<=LETTER_LIMIT && !privateText(t) && !pressing.containsMatchIn(t) &&
        (t.length>=LONG_LETTER || takesTime.containsMatchIn(t))
}

// "7 PM", "7:15 PM" or "8 AM tomorrow", rounded to the quarter hour.
fun aroundTime(due:Long,now:Long,zone:ZoneId=ZoneId.systemDefault(),locale:Locale=Locale.getDefault()):String {
    val quarter=15*60_000L
    val t=Instant.ofEpochMilli((due+quarter/2)/quarter*quarter).atZone(zone)
    val clock=t.format(DateTimeFormatter.ofPattern(if(t.minute==0)"h a" else "h:mm a",locale))
    return when(ChronoUnit.DAYS.between(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(),t.toLocalDate())){
        0L -> clock
        1L -> "$clock tomorrow"
        else -> clock+" "+t.format(DateTimeFormatter.ofPattern("EEEE",locale))
    }
}

// A letter written while one waits by post (this book as it stood before the letter went on the tape). It joins that
// letter as a postscript and is answered with it at its time: the pause it rests with (design-015 §3.3). Once that time
// has come it is answered at once, carrying it (pause null). Either way no timing request is made. Null leaves it to the
// ordinary rules: a letter that presses (Answer now still answers both at once), one that couldn't go along with it, or
// a third unanswered letter, answered at once with the two before it. A "no reply needed" note is never carried along
// (inSequence), so it isn't one of the two.
class Joining(val pause:Pause?)
fun LetterBook.joining(text:String,now:Long):Joining?{
    val e=resting ?:return null
    val p=e.pause ?:return null
    val t=text.trim().replace('’','\'')
    if(p.move!=Move.LATER || p.basis!=Basis.LETTER || !p.live || !replies.later || t.isEmpty() || pressing.containsMatchIn(t) ||
        letters.filterNot{it.abandoned}.asReversed().takeWhile{it.unanswered}.count{it.pause?.basis!=Basis.REQUEST}>1 ||
        e.generation!=versions.size || e.user.length+text.length+2>MAX_LETTER)return null
    return Joining(if(now<p.due)Pause(Move.LATER,Basis.POSTSCRIPT,now,p.due) else null)
}
// The postscript waiting with a letter by post: the next letter, added to it and still waiting too.
fun LetterBook.postscriptOf(turn:String):Exchange?{
    val i=letters.indexOfFirst{it.id==turn}
    if(i<0)return null
    return letters.drop(i+1).firstOrNull{!it.abandoned}
        ?.takeIf{it.unanswered && it.pause?.basis==Basis.POSTSCRIPT && it.pause.waiting}
}
// The letter by post a postscript goes with: the unanswered letter before it.
fun LetterBook.joined(turn:String):Exchange?{
    val i=letters.indexOfFirst{it.id==turn}
    if(i<1 || letters[i].pause?.basis!=Basis.POSTSCRIPT)return null
    return letters.take(i).lastOrNull{!it.abandoned}?.takeIf{it.unanswered && it.pause?.move==Move.LATER}
}

// The line under a letter by post (LaterReceipt), pure. allowed: Turn taking and Letters by post, and the profile's
// Let Tally choose and Let Tally write back later. working: its reply is being written now.
fun LetterBook.laterLine(e:Exchange,note:Pause,latest:Boolean,allowed:Boolean,working:Boolean,now:Long,
                         zone:ZoneId=ZoneId.systemDefault(),locale:Locale=Locale.getDefault()):String = when {
    working -> "Writing back…"
    !latest || note.state==PauseState.CONTINUED -> when {
        carrier(e.id)!=null -> "Went with your next letter"
        postscriptOf(e.id)!=null -> "Goes with your next letter"
        else -> "Left unanswered"
    }
    note.state==PauseState.HELD || (note.live && !allowed) -> "Return paused"
    now>=note.due -> "Reply due"
    else -> "Writing back · around "+aroundTime(note.due,now,zone,locale)+
        joined(e.id)?.pause?.let{" · with your letter of "+letterClock(it.at,now,zone,locale)}.orEmpty()
}
// When the letter a postscript goes with came: "10:47 PM", with its weekday once that is two days back or more.
private fun letterClock(t:Long,now:Long,zone:ZoneId,locale:Locale):String{
    val at=Instant.ofEpochMilli(t).atZone(zone)
    val clock=at.format(DateTimeFormatter.ofPattern(if(at.minute==0)"h a" else "h:mm a",locale))
    return if(ChronoUnit.DAYS.between(at.toLocalDate(),Instant.ofEpochMilli(now).atZone(zone).toLocalDate())<2)clock
        else clock+" "+at.format(DateTimeFormatter.ofPattern("EEEE",locale))
}

// Mirrors inSequence: the next exchange whose request carried an unanswered letter along.
// Over the whole tape: excluding that exchange later takes the letter out with it, but it still went.
fun LetterBook.carrier(turn:String):Exchange? {
    val carry=ArrayDeque<Exchange>()
    for(e in letters) when {
        e.abandoned -> {}
        e.unanswered -> if(e.pause?.basis!=Basis.REQUEST){
            carry.addLast(e)
            if(carry.size>2)carry.removeFirst()
        }
        else -> {
            val found=carry.firstOrNull{it.id==turn}
            if(found!=null)return e.takeIf{!e.outgoing && e.photo==null && e.generation==found.generation}
            if(!e.canResume)carry.clear()
        }
    }
    return null
}

// A letter by post may come in a profile that isn't open, so the tap opens its own profile (core openBook, MainActivity.kt),
// as a letter posted later does.
private fun openProfile(app:TallyApp,book:String,turn:String):PendingIntent{
    val open=Intent(app,MainActivity::class.java).apply {
        flags=Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(OPEN_BOOK,book)
    }
    return PendingIntent.getActivity(app,turn.hashCode(),open,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}
fun notifyLetter(app:TallyApp,book:String,turn:String,name:String) {
    val m=app.getSystemService(NotificationManager::class.java)
    m.createNotificationChannel(NotificationChannel("letters","Agenda and letters",NotificationManager.IMPORTANCE_DEFAULT))
    if(!m.areNotificationsEnabled())return
    val message=Notification.Builder(app,"letters").setSmallIcon(R.drawable.notification)
        .setContentTitle("A letter from "+name).setContentText("Written back by post.")
        .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).setContentIntent(openProfile(app,book,turn)).quietly(app).build()
    runCatching{m.notify(turn.hashCode(),message)}
}

// Never silently (design-015, D2): a letter by post that paused by itself says so once, without a sound at any hour. Its
// grace passed, the key was removed, a breaker or a switch is off, or the budget is None. The tap opens its profile.
fun pausedNotice(name:String)=(name+"’s letter by post is paused") to "Answer now writes it."
// Once per return: later/paused/<turn> remembers that it was told. True the first time only.
fun firstPauseNotice(get:(String)->String?,put:(String,String)->Unit,turn:String,now:Long):Boolean{
    val key="later/paused/$turn"
    if(get(key)!=null)return false
    put(key,now.toString())
    return true
}
fun notifyPaused(app:TallyApp,book:String,turn:String,name:String){
    runCatching{
        if(!firstPauseNotice({app.tape.setting(it)},{k,v->app.tape.configure(k,v)},turn,System.currentTimeMillis()))return
        val m=app.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel("letters","Agenda and letters",NotificationManager.IMPORTANCE_DEFAULT))
        if(!m.areNotificationsEnabled())return
        val (title,text)=pausedNotice(name)
        // Quiet as quietly() makes a notification in quiet hours (Quiet.kt): a group child whose summary would alert, and
        // no summary is posted.
        val message=Notification.Builder(app,"letters").setSmallIcon(R.drawable.notification)
            .setContentTitle(title).setContentText(text).setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true)
            .setContentIntent(openProfile(app,book,turn)).setGroup("tally-quiet").setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY).build()
        m.notify(turn.hashCode(),message)
    }
}

@Composable fun LaterSetting(vm:HomeModel,opts:ReplySettings,update:(ReplySettings)->Unit) {
    val name=vm.book?.displayName ?: "Tally"
    val allowed=vm.app.allows(Module.LATER)
    val usable=opts.chooseTurn && allowed
    Row(Modifier.fillMaxWidth().padding(top=12.dp),verticalAlignment=Alignment.CenterVertically){
        Text("Let "+name+" write back later",Modifier.weight(1f).padding(end=6.dp),fontWeight=FontWeight.Medium,
            color=if(usable)Ink else Muted,fontSize=15.sp)
        Switch(opts.later,{update(opts.copy(later=it))},enabled=usable,
            modifier=Modifier.semantics{contentDescription="Let the profile write back later"})
    }
    Minor(when {
        !allowed -> "Letters by post is off in Circuit breakers."
        !opts.chooseTurn -> "Needs Let "+name+" choose. A long or thoughtful letter can then be answered hours later."
        else -> "For a long or reflective letter, "+name+" may write back 1 to 12 hours later, moved to 8 AM if it would fall at night. A letter you write meanwhile goes with it as a postscript. That later reply is a paid request made while the app may be closed. On Android 12 and later it comes on time; battery saver or a restart can still delay it. Answer now always works."
    })
}

@Composable fun LaterReceipt(vm:HomeModel,e:Exchange,note:Pause,latest:Boolean,free:Boolean,working:Boolean) {
    var details by remember{mutableStateOf(false)}
    var now by remember{mutableLongStateOf(System.currentTimeMillis())}
    // Keyed on the due time too: quiet hours can move it later while this line is on screen, and the clock must
    // keep running to the new time ("8 AM tomorrow" becomes "8 AM" after midnight, then "Reply due").
    LaunchedEffect(note.live,latest,note.due){
        while(note.live && latest && now<note.due+60_000){delay(30_000);now=System.currentTimeMillis()}
    }
    val book=vm.book ?:return
    val name=book.displayName
    val allowed=vm.app.allows(Module.TURNS) && vm.app.allows(Module.LATER) && book.replies.let{it.chooseTurn && it.later}
    val active=latest && note.live && allowed
    val moved=!latest || note.state==PauseState.CONTINUED
    val carried=if(moved)book.carrier(e.id) else null
    // This letter by post waits with the postscript the writer added to it (LetterBook.joining).
    val joinedBy=if(moved && carried==null)book.postscriptOf(e.id) else null
    val postscript=note.basis==Basis.POSTSCRIPT
    val at=aroundTime(note.due,now)
    val text=book.laterLine(e,note,latest,allowed,working,now)
    Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.End){
        Row(Modifier.clickable{details=true}.padding(vertical=5.dp,horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
            Icon(if(active)Icons.Outlined.Mail else Icons.Outlined.PauseCircle,null,Modifier.size(16.dp),tint=Clay)
            Text(text,Modifier.padding(horizontal=7.dp),color=Muted,fontSize=13.sp)
            Icon(Icons.Outlined.Info,null,Modifier.size(15.dp),tint=Muted)
        }
        if(latest && !working && book.queued.isEmpty()){
            Row(verticalAlignment=Alignment.CenterVertically){
                if(active)TextButton(enabled=free,onClick=vm::stopWaiting){Text("Cancel return")}
                FilledTonalButton(onClick={vm.answerNow(e.id)},enabled=free,
                    colors=ButtonDefaults.filledTonalButtonColors(containerColor=Tint,contentColor=Leaf)) {
                    Text("Answer now")
                }
            }
        }
    }
    if(details)AlertDialog(onDismissRequest={details=false},title={Text("About this letter",fontFamily=Serif)},text={
        Column(Modifier.verticalScroll(rememberScrollState())){
            Text(note.basis.label)
            Spacer(Modifier.height(13.dp))
            Minor(when {
                postscript -> "Matched on this phone. No timing request was made."
                note.checked -> "A separate timing decision was confirmed by JEV."
                else -> "A separate timing decision was made through your AI provider."
            })
            Minor("Your letter · "+whenText(note.at),Modifier.padding(top=6.dp))
            if(postscript)book.joined(e.id)?.pause?.let{Minor("The letter it goes with · "+whenText(it.at),Modifier.padding(top=3.dp))}
            if(active)Minor("Reply planned · "+whenText(note.due),Modifier.padding(top=3.dp))
            if(active)QuietHeldNote(vm.app,"post/"+e.id,note.due)
            Spacer(Modifier.height(12.dp))
            Minor(when {
                moved && carried!=null -> "You wrote again first, so this letter went along with your next one, in its original words. No separate reply is planned."
                joinedBy!=null -> "Your next letter joined this one as a postscript, so both are answered in one reply."
                moved -> "The conversation moved on. No reply is queued for this letter."
                active -> "Around $at, $name writes back with a paid request, even if the app is closed or another profile is open. On Android 12 and later it comes on time; battery saver or a restart can still delay it. A reply more than 12 hours late is paused instead, and a notification says so. "+
                    (if(postscript)"One reply answers this postscript and the letter before it. Another letter before then is answered at once, with both."
                    else "Typing doesn’t stop it. A text letter you send before then goes with it as a postscript; an urgent one is answered at once, with it.")+" Answer now always works."
                else -> "The return is paused. Nothing will be sent by itself. Answer now still works."
            })
        }
    },confirmButton={TextButton(onClick={details=false}){Text("Close")}})
}
