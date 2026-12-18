package org.wholemachine.tally

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.lifecycle.viewModelScope
import android.widget.Toast
import kotlin.math.*

class MainActivity:ComponentActivity() {
    private val vm by viewModels<HomeModel>()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if(intent.action=="org.wholemachine.tally.TEXT_ONLY" && savedInstanceState==null) {
            (application as TallyApp).switches.plain()
            stopService(Intent(this,VoiceService::class.java))
            stopService(Intent(this,MeetingService::class.java))
            intent.action=Intent.ACTION_MAIN
        }
        enableEdgeToEdge()
        if (intent.getBooleanExtra("agenda",false) && (application as TallyApp).allows(Module.SCHEDULE)) vm.openAgenda=true
        if (intent.getBooleanExtra("meeting",false) && (application as TallyApp).allows(Module.MEETING)) vm.openMeeting=true
        // A feature's notification opens its page (the tally, the Go board), once the tape has loaded.
        if (savedInstanceState==null) Features.all.forEach{runCatching{it.opened(vm,intent)}}
        if (savedInstanceState==null) openBook(vm,intent)
        setContent { Home(vm) }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if(intent.action=="org.wholemachine.tally.TEXT_ONLY") {
            vm.setSwitches(Module.entries.map{it.name}.toSet())
            if(vm.book!=null)vm.page=Page.CHAT
        }
        vm.resume(intent.getBooleanExtra("agenda",false))
        Features.all.forEach{runCatching{it.opened(vm,intent)}}
        openBook(vm,intent)
        if(intent.getBooleanExtra("meeting",false) && vm.app.allows(Module.MEETING)) {
            if(vm.book!=null)vm.page=Page.MEET else vm.openMeeting=true
        }
    }
    override fun onResume() {
        super.onResume()
        if(vm.latest!=null) vm.resume(false)
    }
    override fun onPause(){
        vm.stopPhotoListening()
        vm.pauseDispatch()
        vm.app.visibleChat=null
        vm.app.command.value?.takeIf{it.browser!=null || it.go || it.photo!=null || it.invite!=null || it.meetingFocus!=null}?.let{vm.app.command.compareAndSet(it,null)}
        if(vm.app.meeting.value.session?.brief?.plan?.maySpeak==true)MeetingService.send(vm.app,MeetingService.MUTE)
        super.onPause()
    }
    // Leaving from any page, not just chat, brings the lit window up to date (an Agenda change, a removed key).
    // Turning the phone is not leaving: a reply read aloud keeps playing while the activity is rebuilt around it.
    override fun onStop() { if(!isChangingConfigurations)vm.stopReading();vm.flush();refreshWidgets(vm.app); super.onStop() }
}

// A notification opens its letter's own profile once the tape has loaded. Errands, Post it later and the year-end letter
// send this extra, so core handles it. It keeps its 0.12 name: a notification posted before an update still opens.
const val OPEN_BOOK="errand_book"
fun openBook(vm:HomeModel,intent:Intent){
    val book=intent.getStringExtra(OPEN_BOOK) ?:return
    intent.removeExtra(OPEN_BOOK)
    if((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)!=0)return
    vm.viewModelScope.launch{
        suspend fun ready(test:()->Boolean)=withTimeoutOrNull(15_000L){while(!test())delay(100);true}==true
        if(!ready{vm.latest!=null && !vm.busy && !vm.sending} || vm.app.meeting.value.active)return@launch
        if(vm.book?.id!=book){
            vm.switch(book)
            if(!ready{vm.book?.id==book && !vm.busy})return@launch
        }
        vm.page=Page.CHAT
    }
}

val Ink @Composable get() = MaterialTheme.colorScheme.onBackground
val Muted @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
val Paper @Composable get() = MaterialTheme.colorScheme.background
val Sheet @Composable get() = MaterialTheme.colorScheme.surface
val Tint @Composable get() = MaterialTheme.colorScheme.surfaceVariant
val Leaf @Composable get() = MaterialTheme.colorScheme.primary
val OnLeaf @Composable get() = MaterialTheme.colorScheme.onPrimary
val Clay @Composable get() = MaterialTheme.colorScheme.secondary
val Rule @Composable get() = MaterialTheme.colorScheme.outlineVariant
val Serif = FontFamily.Serif
val edge=23.dp
val fieldShape=RoundedCornerShape(16.dp)

private val dayColors = lightColorScheme(
    primary=Color(0xFF143E35),onPrimary=Color(0xFFFAFCF7), secondary=Color(0xFFB54826),
    background=Color(0xFFFAF8F2),surface=Color(0xFFFFFEFA),onSurface=Color(0xFF182D28),
    onBackground=Color(0xFF172F29),onSurfaceVariant=Color(0xFF586762),
    surfaceVariant=Color(0xFFE5EEE7),outline=Color(0xFF76857D),outlineVariant=Color(0xFFD4DAD3))
private val nightColors = darkColorScheme(
    primary=Color(0xFFA5D9C1),onPrimary=Color(0xFF14382E),secondary=Color(0xFFFFAC86),
    background=Color(0xFF101C1A),surface=Color(0xFF192724),onSurface=Color(0xFFF0F1E9),
    onBackground=Color(0xFFF1F2E9),onSurfaceVariant=Color(0xFFADBBB3),
    surfaceVariant=Color(0xFF203D34),outline=Color(0xFF90A99C),outlineVariant=Color(0xFF374A44))

@Composable fun Home(vm:HomeModel) {
    val dark=isSystemInDarkTheme()
    val context=LocalContext.current
    MaterialTheme(colorScheme=if(dark) nightColors else dayColors) {
        val page=vm.page
        Shortcuts(vm)
        BackHandler(page!=Page.CHAT && page!=Page.START && page!=Page.MEET) { if(!vm.busy)vm.closePage() }
        LaunchedEffect(vm.info) {
            vm.info?.let { Toast.makeText(context,it,Toast.LENGTH_SHORT).show(); vm.info=null }
        }
        Box(Modifier.fillMaxSize().background(Paper).safeDrawingPadding().imePadding(),contentAlignment=Alignment.TopCenter) {
            Box(Modifier.widthIn(max=680.dp).fillMaxSize()) {
                when {
                    vm.fatal -> Text("Tally couldn’t read your local record. The database has been kept intact.",Modifier.padding(32.dp),color=Ink)
                    vm.latest==null -> Mark(Modifier.align(Alignment.Center).size(52.dp))
                    page==Page.CHAT && vm.book!=null -> Chat(vm)
                    page==Page.PROMPT -> EditPrompt(vm)
                    page==Page.AGENDA -> Agenda(vm)
                    page==Page.BACKUP -> BackupPage(vm)
                    page==Page.USAGE -> UsagePage(vm)
                    page==Page.WORLD && vm.book!=null -> WorldPage(vm)
                    page==Page.ADD -> AddItem(vm)
                    page==Page.INSPECT -> Preview(vm)
                    page==Page.MEMORY && vm.book!=null -> MemoryPage(vm)
                    page==Page.REPLIES && vm.book!=null -> RepliesPage(vm)
                    page==Page.PHOTO_SETUP && vm.book!=null -> PhotoSetup(vm)
                    page==Page.MEETING_OPTIONS && vm.book!=null -> MeetingOptions(vm)
                    page==Page.CONTROLS -> Controls(vm)
                    page==Page.VOICE -> VoiceSettings(vm)
                    page==Page.LIBRARY -> Library(vm)
                    // A feature's page (Features.page), or Settings when it needs a profile and none is open.
                    else -> { val p=Features.page(page); if(p!=null && (vm.book!=null || !p.needsBook)) p.content(vm) else Setup(vm) }
                }
                vm.archiveRefs?.let { links -> if(vm.book!=null && vm.app.allows(Module.MEETING))ArchivePage(vm,links){vm.archiveRefs=null} }
                vm.recordsWindow?.takeIf{it.book==vm.book?.id && vm.app.allows(Module.RECORDS)}?.let{window->
                    key(window){RecordsDialog(vm,window){vm.recordsWindow=null}}
                }
                if(vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp).align(Alignment.TopCenter))
                vm.problem?.let { issue ->
                    AlertDialog(onDismissRequest={ vm.problem=null },title={Text("Tally",fontFamily=Serif)},
                        text={ Text(issue) },confirmButton={ TextButton(onClick={vm.problem=null}) { Text("OK") } })
                }
            }
        }
    }
}

enum class Motion { STILL, REST, WRITING }

@Composable fun Mark(modifier:Modifier,color:Color=Ink,gap:Color=Paper,motion:Motion=Motion.STILL) {
    val accent=if(isSystemInDarkTheme()) Color(0xFFFFA176) else Color(0xFFD75931)
    // Only the newest mark moves. Between gestures no frame callback is needed.
    val pulse=if(motion==Motion.STILL)null else remember { Animatable(0f) }
    if(pulse!=null)LaunchedEffect(motion) {
        val writing=motion==Motion.WRITING
        while(android.animation.ValueAnimator.areAnimatorsEnabled()) {
            pulse.snapTo(0f)
            if(!writing)delay(7200)
            pulse.animateTo(1f,tween(if(writing)1280 else 1900,easing=LinearEasing))
            delay(if(writing)100L else 800L)
        }
        pulse.snapTo(0f)
    }
    Canvas(modifier) {
        val w=size.width
        val h=size.height
        val t=pulse?.value ?: 0f
        val energy=if(motion==Motion.WRITING)1f else .57f
        for(i in 0..3) {
            val x=w*(.2f+i*.2f)
            val wave=((t-.103f*i)/.55f).coerceIn(0f,1f)
            val dy=h*.105f*energy*sin(wave*PI.toFloat()).let{it*it}
            drawLine(color,Offset(x,h*.16f-dy),Offset(x,h*.84f-dy*.28f),w*.088f,StrokeCap.Round)
        }
        val lift=energy*h*.08f*sin(t*2f*PI.toFloat())
        val a=Offset(.055f*w,h*.71f-lift)
        val b=Offset(.945f*w,h*.295f+lift)
        drawLine(gap,a,b,w*.165f,StrokeCap.Round)
        drawLine(accent,a,b,w*.098f,StrokeCap.Round)
    }
}

// A small woodcut for the letterhead, drawn at display density.
@Composable fun Landscape(modifier:Modifier,hour:Float?=null) {
    val night=hour!=null && (hour<6 || hour>=18)
    val dark=if(hour==null)isSystemInDarkTheme() else night
    val travel=if(hour==null)0f else ((hour+18f)%12f)/12f
    val px=if(hour==null)248f else 62f+travel*246f
    val py=if(hour==null)58f else 74f-43f*sin(PI.toFloat()*travel)
    val sun=when { night->Color(0xFFFFE8C0);dark->Color(0xFFFFAD80);hour!=null && hour in 9f..15f->Color(0xFFF3B24B);else->Color(0xFFE97544) }
    val ridge=if(dark) Color(0xFF41665C) else Color(0xFFA5BAA9)
    val valley=if(dark) Color(0xFF2D5048) else Color(0xFF4F786A)
    val near=if(dark) Color(0xFF192F2B) else Color(0xFF19463D)
    val shade=if(dark) Color(0xFF0C1515) else Color(0xFF0F312D)
    val sky=when { night->Color(0xFF14263B);dark->Color(0xFF233936);hour!=null && hour in 9f..15f->Color(0xFFCEE5E5);else->Color(0xFFF3EBD9) }
    val cloud=if(dark) Color(0xFF759083) else Color(0xFFFFF6DB)
    Canvas(modifier.clip(RoundedCornerShape(20.dp))) {
        val sx=size.width/360f
        val sy=size.height/136f
        val low=when { night->Color(0xFF69879C);dark->Color(0xFF805449);hour!=null && hour in 9f..15f->Color(0xFFFFF2CE);else->Color(0xFFF4CF9F) }
        drawRect(Brush.verticalGradient(listOf(sky,low)))
        if(night)for (i in 0..34) {
            val x=((41*i+13)%350+5).toFloat()
            val y=((83*i+7*i*i)%53+4).toFloat()
            if(abs(x-px)>19f)drawCircle(sun.copy(if(i%3==0).85f else .45f), (if(i%4==0).95f else .6f)*sy,Offset(x*sx,y*sy))
        }
        drawCircle(sun,sy*(if(night)14f else if(hour==null)32f else 22f),Offset(px*sx,py*sy))
        withTransform({scale(sx,sy,Offset.Zero)}) {
            fun line(x:Float,y:Float,x2:Float,y2:Float,color:Color,width:Float=1f) =
                drawLine(color,Offset(x,y),Offset(x2,y2),width,StrokeCap.Round)
            fun hill(c:Color,path:Path.()->Unit) {
                val h=Path();h.path();h.lineTo(361f,140f);h.lineTo(-1f,140f); h.close()
                drawPath(h,c)
            }
            if(!night)listOf(185f to 38f,270f to 51f,47f to 65f,138f to 56f,291f to 46f).forEach { (x,y) ->
                line(x,y,x+39,y,cloud.copy(.65f),1.1f)
            }
            if(!night)for((x,y) in listOf(95f to 37f,116f to 30f,128f to 43f)) {
                drawPath(Path().apply{moveTo(x-5,y-2);quadraticTo(x-2,y-3,x,y+1);quadraticTo(x+3,y-3,x+6,y-2)},shade,style=Stroke(1.25f,cap=StrokeCap.Round))
            }
            hill(ridge) {
                moveTo(-1f,76f);cubicTo(36f,78f,66f,45f,105f,66f)
                cubicTo(130f,76f,138f,60f,165f,63f);cubicTo(211f,69f,225f,92f,266f,76f)
                cubicTo(304f,56f,330f,80f,361f,62f)
            }
            hill(valley) {
                moveTo(-1f,58f);cubicTo(65f,60f,87f,93f,145f,92f)
                cubicTo(235f,95f,241f,78f,282f,73f);cubicTo(314f,72f,341f,50f,361f,49f)
            }
            drawRect(cloud.copy(.84f),Offset(0f,91f),Size(360f,50f))
            for(i in 0..55) {
                val x=(i*73%350).toFloat();val y=93f+(i*19%37)
                line(x,y,x+8+i%35,y,ridge.copy(.56f),.7f)
            }
            for(i in 0..6) line(px-12f-i,92f+i*3.5f,px+9f+i,92f+i*3.5f,sun.copy(.65f),1f)
            hill(near) {
                moveTo(-1f,76f);cubicTo(91f,78f,114f,113f,205f,121f)
                cubicTo(292f,135f,321f,72f,361f,80f)
            }
            fun pine(x:Float,y:Float,h:Float,c:Color) {
                line(x,y,x,y-h,c,1.25f)
                for(k in 0..5) {
                    val q=k/6f
                    val top=y-h+h*q*.73f
                    val side=h*(.064f+q*.132f)
                    drawPath(Path().apply { moveTo(x,top);lineTo(x-side,top+h*.27f)
                        lineTo(x+side,top+h*.27f);close() },c)
                }
            }
            for(i in 0..21) {
                val x=i*5.5f
                pine(x,83f+x*.217f,(9+(19*i)%32)*(1-x/190),near)
            }
            for(i in 0..14) pine(287+i*5.5f,110-i*1.84f,10f+(i*13%15)+i,near)
            hill(shade) {
                moveTo(-1f,90f);cubicTo(46f,89f,110f,119f,153f,127f)
                cubicTo(256f,147f,309f,100f,361f,104f)
            }
            for(i in 0..4) pine(5f+9*i,110f+i,58f-(i*17%30),shade)
            val x=91f
            drawRect(cloud,Offset(x,96f),Size(25f,15f))
            drawRect(shade,Offset(x+17,96f),Size(8f,15f))
            drawPath(Path().apply { moveTo(x-4,98f);lineTo(x+4,89f);lineTo(x+22,89f);lineTo(x+29,98f);close() },shade)
            drawRect(shade,Offset(x+4,101f),Size(4f,10f))
            drawRect(sun,Offset(x+10,101f),Size(4f,4f))
            drawRect(shade,Offset(x+14,85f),Size(3f,8f))
            pine(78f,111f,31f,shade)
            pine(127f,116f,23f,shade)
            hill(shade) {moveTo(-1f,113f);quadraticTo(80f,94f,167f,132f);lineTo(361f,137f)}
        }
    }
}

@Composable fun Minor(s:String, modifier:Modifier=Modifier, color:Color=Muted) =
    Text(s,modifier,fontSize=13.sp,lineHeight=19.sp,color=color)

@Composable fun Label(s:String) =
    Text(s.uppercase(),fontSize=11.sp,fontWeight=FontWeight.Bold,color=Clay,letterSpacing=1.4.sp)

@Composable fun Action(i:ImageVector,name:String,active:Boolean=true,action:()->Unit) =
    IconButton(onClick=action, enabled=active) {Icon(i,name,Modifier.size(22.dp),tint=if(active)Ink else Muted.copy(.45f))}

@Composable fun Header(title:String,back:()->Unit,right:@Composable RowScope.()->Unit={}) {
    Row(Modifier.fillMaxWidth().heightIn(min=60.dp).padding(horizontal=9.dp),verticalAlignment=Alignment.CenterVertically) {
        Action(Icons.AutoMirrored.Outlined.ArrowBack,"Back",action=back)
        Text(title,Modifier.padding(horizontal=4.dp).weight(1f),fontSize=23.sp,fontFamily=Serif,color=Ink)
        right()
    }
    HorizontalDivider(color=Rule)
}
@Composable fun MainButton(label:String, enabled:Boolean, next:Boolean=true, action:()->Unit) {
    Button(onClick=action,enabled=enabled,modifier=Modifier.fillMaxWidth().heightIn(min=54.dp),
        shape=RoundedCornerShape(16.dp),colors=ButtonDefaults.buttonColors(containerColor=Leaf,contentColor=OnLeaf)) {
        Text(label,fontSize=16.sp,fontWeight=FontWeight.SemiBold)
        if(next) {Spacer(Modifier.width(10.dp));Icon(Icons.AutoMirrored.Outlined.ArrowForward,null,Modifier.size(19.dp))}
    }
}
@Composable fun lineColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor=Sheet,unfocusedContainerColor=Sheet,
    focusedBorderColor=Leaf,unfocusedBorderColor=Rule,focusedTextColor=Ink,unfocusedTextColor=Ink)
