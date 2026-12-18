package org.wholemachine.tally

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import kotlinx.coroutines.*
import java.text.DateFormat
import java.util.Date

@Composable fun PhotoTools(vm:HomeModel,b:LetterBook,pick:()->Unit) {
    when{
        vm.photoMenu -> AlertDialog(onDismissRequest={vm.photoMenu=false},
            title={Text(if(vm.app.allows(Module.ENCLOSE))"Photos and enclosures" else "Photos",fontFamily=Serif)},
            text={Column(Modifier.verticalScroll(rememberScrollState())) {
                if(vm.app.allows(Module.CAMERA))Options("Take a photo","Save the full frame on this phone",Icons.Outlined.PhotoCamera){vm.openCamera()}
                Options("Choose from phone","Attach a picture to your draft",Icons.Outlined.Image){vm.photoMenu=false;pick()}
                Options("Saved photos","Photos taken in this profile",Icons.Outlined.Collections){vm.photoMenu=false;vm.roll=true}
                // Back from this page lands on Settings, so open it the way Settings is opened:
                // with this profile's name, prompt and connection, not what an earlier visit left.
                Options("Hands-free photos","Set up voice and automatic close-ups",Icons.Outlined.RecordVoiceOver){vm.photoMenu=false;vm.toSettings();vm.page=Page.PHOTO_SETUP}
                EncloseOptions(vm)
            }},
            confirmButton={TextButton(onClick={vm.photoMenu=false}){Text("Cancel")}})
        vm.camera!=null -> LensCamera(vm,vm.camera!!)
        vm.snapshot!=null -> {
            val shot=vm.snapshot!!
            ShowPhoto(vm,shot.file.nameWithoutExtension,shot){vm.snapshot=null;vm.findOnOpen=false}
        }
        vm.roll -> Roll(vm,b)
    }
}

@Composable private fun Roll(vm:HomeModel,b:LetterBook){
    val shots by produceState<List<Shot>?>(null,b.id){
        value=withContext(Dispatchers.IO){CameraRoll(vm.app,b.id).photos()}
    }
    Dialog(onDismissRequest={vm.roll=false},properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding()){
            Header("Saved photos",{vm.roll=false})
            Minor("On this phone · "+b.displayName,Modifier.padding(horizontal=edge,vertical=12.dp))
            if(shots==null)LinearProgressIndicator(Modifier.fillMaxWidth())
            else if(shots!!.isEmpty()) {
                Text("No photos yet",fontFamily=Serif,fontSize=24.sp,color=Ink,modifier=Modifier.padding(edge))
                if(vm.app.allows(Module.CAMERA))TextButton(onClick={vm.roll=false;vm.openCamera()},modifier=Modifier.padding(horizontal=12.dp)){Text("Take a photo")}
            } else LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(horizontal=edge)){
                items(shots!!,key={it.file.name}){shot->
                    val img by produceState<ImageBitmap?>(null,shot.file){
                        value=withContext(Dispatchers.IO){runCatching{shot.upright(360).asImageBitmap()}.getOrNull()}
                    }
                    Row(Modifier.fillMaxWidth().clickable{vm.findOnOpen=false;vm.snapshot=shot}.padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
                        Box(Modifier.size(84.dp).clip(fieldShape).background(Tint)){
                            img?.let{Image(it,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)}
                        }
                        Column(Modifier.weight(1f).padding(horizontal=14.dp)){
                            Text(shot.subject.ifBlank{"Photo"}.replaceFirstChar{it.titlecase()},fontFamily=Serif,fontSize=20.sp,color=Ink)
                            Minor(DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT).format(Date(shot.file.lastModified())))
                            if(shot.match!=null)Minor("Close-up saved",color=Leaf)
                        }
                        Icon(Icons.Outlined.ChevronRight,null,tint=Leaf)
                    }
                    HorizontalDivider(color=Rule)
                }
            }
        }
    }
}
