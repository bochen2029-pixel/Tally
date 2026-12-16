package org.wholemachine.tally

import android.Manifest
import android.app.KeyguardManager
import android.content.pm.PackageManager
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.*
import kotlinx.coroutines.*

class Shutter(val book:String,val order:PhotoOrder?){
    var automatic by mutableStateOf(order!=null)
    var saving by mutableStateOf(false)
    var error by mutableStateOf("")
}

@Composable fun LensCamera(vm:HomeModel,request:Shutter) {
    val context=LocalContext.current
    val owner=LocalLifecycleOwner.current
    val lifecycle by owner.lifecycle.currentStateAsState()
    val executor=remember(context){ContextCompat.getMainExecutor(context)}
    val store=remember(request){CameraRoll(vm.app,request.book)}
    val preview=remember(context){PreviewView(context).apply {
        implementationMode=PreviewView.ImplementationMode.COMPATIBLE
        scaleType=PreviewView.ScaleType.FIT_CENTER
    }}
    val target=request.order?.subject.orEmpty()
    fun permitted()=ContextCompat.checkSelfPermission(context,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED
    var allowed by remember { mutableStateOf(permitted()) }
    var grantedOnce by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){
        allowed=it
        if(!it){ request.automatic=false;request.error="Camera access is off. Allow it in Android settings or return to chat." }
    }
    LaunchedEffect(request){
        if(!allowed && !grantedOnce){
            grantedOnce=true
            permission.launch(Manifest.permission.CAMERA)
        }
    }
    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    var ready by remember {mutableStateOf(false)}
    var attempt by remember {mutableIntStateOf(0)}
    fun fail(message:String){
        request.automatic=false
        request.error=message
        request.saving=false
    }
    if(allowed) {
        DisposableEffect(owner,preview,attempt){
            val future=ProcessCameraProvider.getInstance(context)
            val stream=Observer<PreviewView.StreamState>{ready=it==PreviewView.StreamState.STREAMING}
            var binding:ProcessCameraProvider?=null
            var disposed=false
            val live=Preview.Builder().build()
            val still=ImageCapture.Builder().setFlashMode(ImageCapture.FLASH_MODE_OFF)
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
            preview.previewStreamState.observe(owner,stream)
            future.addListener({
                if(!disposed)try {
                    val provider=future.get()
                    binding=provider
                    live.setSurfaceProvider(preview.surfaceProvider)
                    provider.bindToLifecycle(owner,CameraSelector.DEFAULT_BACK_CAMERA,live,still)
                    capture=still
                }catch(_:Exception){fail("The back camera is unavailable. Close other camera apps and try again.")}
            },executor)
            onDispose {
                disposed=true
                preview.previewStreamState.removeObserver(stream)
                binding?.unbind(live,still)
                capture=null;ready=false
            }
        }
        LifecycleResumeEffect(request){
            if(!permitted())allowed=false
            onPauseOrDispose{request.automatic=false}
        }
        LaunchedEffect(attempt,ready,lifecycle){
            if(!ready && lifecycle==Lifecycle.State.RESUMED){
                delay(12000)
                if(!ready && !request.saving && request.error.isEmpty())fail("Camera preview didn’t start. Try again or go back.")
            }
        }
    }
    fun shoot(){
        val still=capture ?:return
        if(request.saving || vm.camera!==request)return
        request.automatic=false
        if(!ready || !permitted() || !preview.isShown || !preview.hasWindowFocus() ||
            context.getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
            !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
            vm.page!=Page.CHAT || request.book!=vm.book?.id || !vm.app.allows(Module.CAMERA)){
            fail("Keep Tally open and the screen unlocked to take a photo.")
            return
        }
        request.saving=true
        request.error=""
        val file=try {store.staging()}catch(_:Exception){fail("The photo couldn’t be saved. Check available storage.");return}
        val callback=object:ImageCapture.OnImageSavedCallback{
            override fun onImageSaved(result:ImageCapture.OutputFileResults){
                val shot=try{store.save(file,target)}catch(_:Exception){
                    file.delete()
                    fail("Couldn’t save the photo. Check available storage.")
                    return
                }
                if(vm.camera===request && vm.book?.id==request.book){
                    vm.camera=null
                    vm.snapshot=shot
                    vm.findOnOpen=target.isNotBlank() && owner.lifecycle.currentState==Lifecycle.State.RESUMED &&
                        vm.page==Page.CHAT && vm.app.allows(Module.CAMERA)
                }
            }
            override fun onError(error:ImageCaptureException){
                file.delete()
                fail("Couldn’t take the photo. Hold the phone steady and try again.")
            }
        }
        try{
            still.targetRotation=preview.display?.rotation ?: Surface.ROTATION_0
            still.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(),executor,callback)
        }catch(_:Exception){file.delete();fail("Camera interrupted. Try the shutter again.")}
    }
    LaunchedEffect(request.automatic,ready,capture,lifecycle){
        if(request.automatic && ready && capture!=null && lifecycle==Lifecycle.State.RESUMED){
            delay(950)
            if(request.automatic)shoot()
        }
    }
    fun exit(){request.automatic=false;vm.camera=null}
    Dialog(onDismissRequest={if(!request.saving)exit()},properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding()){
            Row(Modifier.padding(8.dp),verticalAlignment=Alignment.CenterVertically){
                Action(Icons.Outlined.Close,"Cancel camera",!request.saving){exit()}
                Text(target.ifBlank{"Camera"},fontFamily=Serif,fontSize=23.sp,color=Ink,maxLines=1,modifier=Modifier.weight(1f))
                Minor("Back camera",Modifier.padding(end=10.dp))
            }
            Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black),contentAlignment=Alignment.Center){
                if(allowed) AndroidView(factory={preview},modifier=Modifier.fillMaxSize())
                if(!ready && request.error.isEmpty())CircularProgressIndicator(color=Color.White)
            }
            Column(Modifier.fillMaxWidth().padding(horizontal=edge,vertical=14.dp),horizontalAlignment=Alignment.CenterHorizontally){
                Minor(when{
                    request.error.isNotBlank()->request.error
                    request.saving->"Saving to this phone…"
                    !allowed->"Allow camera access to take a photo."
                    request.automatic->if(ready)"Hold still. Taking one photo…" else "Opening the camera…"
                    else->"The original stays in Saved photos."
                })
                Spacer(Modifier.height(12.dp))
                when{
                    !allowed -> MainButton("Allow camera",true,false){permission.launch(Manifest.permission.CAMERA)}
                    request.error.isNotEmpty() && !ready->MainButton("Try again",true,false){request.error="";attempt++}
                    else -> MainButton(if(request.automatic)"Take now" else "Take photo",ready && !request.saving,false){shoot()}
                }
            }
        }
    }
}
