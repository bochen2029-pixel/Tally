package org.wholemachine.tally

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.*
import kotlinx.coroutines.delay

private val grants=listOf(Manifest.permission.CAMERA,Manifest.permission.RECORD_AUDIO)
private fun Context.missingPhotoGrants()=grants.filter{checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED}
fun Context.photoPrefs()=getSharedPreferences("photoChoices",Context.MODE_PRIVATE)
fun Context.findAllowed(id:String)=photoPrefs().getBoolean("find/$id",false)
internal fun Context.rememberCloseUps(id:String,on:Boolean){
    photoPrefs().edit().putBoolean("find/$id",on).putBoolean("offered/$id",true).apply()
}

// Upgrade path for a profile that used to get stuck at the pre-filled Find
// field. Make the choice while the user can still use their hands.
@Composable fun OfferCloseUps(vm:HomeModel,id:String,mode:String){
    val app=vm.app
    if(vm.latest?.jev!=true || vm.latest?.deepgram!=true || !app.allows(Module.LOCATE) ||
        !app.allows(Module.HOT) || !app.allows(Module.CAMERA) || app.findAllowed(id))return
    val prefs=app.photoPrefs()
    if(prefs.getBoolean("offered/$id",false) || (!app.cameraArmed(id) && !prefs.contains("find/$id") &&
        mode!=VoiceService.HOT && app.missingPhotoGrants().isNotEmpty()))return
    var answered by remember(id){mutableStateOf(false)}
    if(answered)return
    Column(Modifier.fillMaxWidth().padding(horizontal=edge,vertical=5.dp).clip(fieldShape)
        .background(Tint).padding(horizontal=14.dp,vertical=9.dp)){
        Text("Hands-free close-ups",fontFamily=Serif,fontSize=19.sp,color=Leaf)
        Minor("Say “take a picture of the steering wheel” to save and zoom in. Named shots send a smaller image and subject to TypeSafe JEV. Charges may apply.",Modifier.padding(top=4.dp))
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            TextButton(onClick={app.rememberCloseUps(id,false);answered=true}){Text("Keep local")}
            Button(onClick={app.rememberCloseUps(id,true);answered=true;vm.info="Automatic close-ups on for this profile."},
                colors=ButtonDefaults.buttonColors(containerColor=Leaf,contentColor=OnLeaf)){Text("Enable close-ups")}
        }
    }
}

@Composable fun PhotoListening(vm:HomeModel,b:LetterBook,clear:Boolean){
    val ctx=LocalContext.current
    val owner=LocalLifecycleOwner.current
    val state by owner.lifecycle.currentStateAsState()
    val photos=vm.app.cameraArmed(b.id)
    val enabled=vm.app.allows(Module.HOT) && vm.latest?.deepgram==true &&
        !vm.quietCamera && (photos || vm.app.briefsArmed(b.id))
    val ready=enabled && clear && state==Lifecycle.State.RESUMED && b.pending==null && b.queued.isEmpty()
    DisposableEffect(ready,b.id){
        onDispose {
            // A recording question this listener heard is now the letter waiting for its reply. Stopping the
            // microphone service for that letter would cancel its own request.
            val asking=vm.book?.pending!=null && !vm.sending && vm.app.delayedTurn.value==null &&
                vm.app.voice.value.let{it.mode==VoiceService.PHOTOS && it.busy()}
            if(ready && !asking)vm.stopPhotoListening()
        }
    }
    LaunchedEffect(ready,b.id){
        if(!ready)return@LaunchedEffect
        delay(350)
        if(vm.app.visibleChat!=b.id || vm.app.voice.value.mode.isNotBlank() || vm.app.voice.value.draft!=null ||
            vm.app.command.value!=null || vm.camera!=null)return@LaunchedEffect
        if(Manifest.permission.RECORD_AUDIO in ctx.missingPhotoGrants() ||
            (photos && !vm.app.briefsArmed(b.id) && ctx.missingPhotoGrants().isNotEmpty())){
            vm.info="Check access in Meeting preferences or Hands-free photos."
            return@LaunchedEffect
        }
        try{ VoiceService.start(ctx,VoiceService.PHOTOS) }
        catch(_:Exception){vm.info="Check microphone access in your listening preferences."}
    }
}

@Composable fun ChoiceRow(title:String,hint:String,yes:Boolean,enabled:Boolean=true,change:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth().padding(vertical=13.dp),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f).padding(end=10.dp)){
            Text(title,color=Ink,fontSize=16.sp)
            Minor(hint,Modifier.padding(top=5.dp))
        }
        Switch(yes,change,enabled=enabled,modifier=Modifier.semantics{contentDescription=title})
    }
}

@Composable fun PhotoSetup(vm:HomeModel){
    val b=vm.book ?:return
    val ctx=LocalContext.current
    val pref=ctx.photoPrefs()
    var listening by remember(b.id){mutableStateOf(pref.getBoolean("listen/"+b.id,false))}
    var find by remember(b.id){mutableStateOf(ctx.findAllowed(b.id))}
    var missing by remember{mutableStateOf(ctx.missingPhotoGrants())}
    var denied by remember{mutableStateOf(false)}
    val keys=vm.latest ?:return
    val voice=keys.deepgram && vm.app.allows(Module.HOT) && vm.app.allows(Module.CAMERA)
    val locate=keys.jev && vm.app.allows(Module.LOCATE)
    val grant=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        missing=ctx.missingPhotoGrants();denied=missing.isNotEmpty()
    }
    LifecycleResumeEffect(b.id){ missing=ctx.missingPhotoGrants();onPauseOrDispose{} }
    Column(Modifier.fillMaxSize()){
        Header("Hands-free photos",vm::closePage)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=14.dp)){
            Label("Camera · "+b.displayName)
            Spacer(Modifier.height(10.dp))
            Text("“Hey Tally, take a picture of the lamp.”",fontFamily=Serif,fontSize=24.sp,lineHeight=30.sp,color=Ink)
            Spacer(Modifier.height(14.dp))
            Column(Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(15.dp)){
                Text(if(missing.isEmpty())"Camera and mic ready" else "Allow access in advance",color=Leaf,fontSize=17.sp)
                Minor("Camera · "+(if(grants[0] in missing)"Needs access" else "Allowed")+
                    "     Mic · "+(if(grants[1] in missing)"Needs access" else "Allowed"),Modifier.padding(top=6.dp))
                if(missing.isNotEmpty()){
                    Minor("Choose While using the app for both. Tally checks silently when you return.",Modifier.padding(top=7.dp))
                    TextButton(onClick={if(denied)ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+ctx.packageName)))
                        else grant.launch(missing.toTypedArray())}){Text(if(denied)"Open Android settings" else "Allow camera and mic")}
                }
            }
            ChoiceRow("Listen when chat opens",
                "Listens locally for Hey Tally or Hi Tally in open chat. After a match Deepgram receives a short lead-in and your words. Nearby voices can trigger a shot. Recording questions require separate permission in Search recordings.",
                listening,voice || listening){listening=it}
            HorizontalDivider(color=Rule)
            ChoiceRow("Find the subject automatically",
                "Named photos go straight to a close-up. A smaller photo and subject go to TypeSafe JEV. Charges may apply. Plain shots stay local.",
                find,locate || find){find=it}
            if(voice && locate)Minor(when{
                !find->"Named photos will wait for you to tap Find."
                missing.isNotEmpty()->"Allow camera and mic above for a hands-free shot."
                listening->"Ready in open chat after saving. Say the subject and the close-up opens automatically."
                else->"After saving, tap the ear in chat to start listening."
            },Modifier.padding(bottom=10.dp),if(find && missing.isEmpty())Leaf else Clay)
            HorizontalDivider(color=Rule)
            if(!keys.deepgram || !keys.jev){
                Minor("Add Deepgram for voice and a TypeSafe key for close-ups.",Modifier.padding(top=12.dp),Clay)
                TextButton(onClick={vm.page=Page.VOICE}){Text("Voice & JEV")}
            }
            if(!vm.app.allows(Module.HOT) || !vm.app.allows(Module.CAMERA) || !vm.app.allows(Module.LOCATE))
                Minor("Check Camera, Wake words and JEV · photo in Circuit breakers.",Modifier.padding(top=10.dp),Clay)
            Minor("Point the back camera before speaking. The original stays in Saved photos. Tap Stop in chat to pause. Save these settings again to resume.",Modifier.padding(vertical=14.dp))
        }
        Box(Modifier.padding(horizontal=edge,vertical=12.dp)){
            MainButton("Save photo settings",true,false){
                pref.edit().putBoolean("listen/"+b.id,listening).apply()
                if(locate || ctx.findAllowed(b.id))ctx.rememberCloseUps(b.id,find)
                vm.quietCamera=false
                vm.page=Page.CHAT
                vm.info="Photo settings saved for this profile."
            }
        }
    }
}
