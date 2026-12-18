package org.wholemachine.tally

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import kotlinx.coroutines.*
import kotlin.math.roundToInt

@Composable private fun BoxScope.FramedPhoto(image:ImageBitmap,region:Region?,close:Boolean,tap:()->Unit){
    BoxWithConstraints(Modifier.fillMaxSize()){
        val iw=image.width;val ih=image.height
        val vw=constraints.maxWidth;val vh=constraints.maxHeight
        if(vw<1 || vh<1)return@BoxWithConstraints
        val rect=if(close && region!=null)closeUp(region,iw,ih,vw,vh) else FocusCrop(0,0,iw,ih,1f)
        val scale=minOf(vw.toFloat()/rect.width,vh.toFloat()/rect.height)
        val w=(rect.width*scale).roundToInt();val h=(rect.height*scale).roundToInt()
        val dx=(vw-w)/2;val dy=(vh-h)/2
        Canvas(Modifier.fillMaxSize().clickable(onClick=tap).semantics{
            contentDescription=if(close)"Subject close-up" else "Full photo"
        }){
            drawImage(image,IntOffset(rect.left,rect.top),IntSize(rect.width,rect.height),
                IntOffset(dx,dy),IntSize(w,h),filterQuality=FilterQuality.Medium)
            if(!close && region!=null){
                val origin=androidx.compose.ui.geometry.Offset(dx+w*region.x,dy+h*region.y)
                val size=androidx.compose.ui.geometry.Size((region.right-region.x)*w,(region.bottom-region.y)*h)
                drawRect(Color.Black.copy(.55f),origin,size,style=Stroke(4.dp.toPx()))
                drawRect(Color(0xFFFFC475),origin,size,style=Stroke(2.dp.toPx()))
            }
        }
    }
}

@Composable fun ShowPhoto(vm:HomeModel,id:String,shot:Shot?=null,exit:()->Unit) {
    val book=vm.book ?:return
    val api=remember(id){SpeechApi(vm.app)}
    val scope=rememberCoroutineScope()
    val picture by produceState<ImageBitmap?>(null,id) {
        value=withContext(Dispatchers.IO){
            runCatching{(if(shot!=null)shot.upright() else vm.pictures.display(id,false))?.asImageBitmap()}.getOrNull()
        }
    }
    val canFind=vm.latest?.jev==true && vm.app.allows(Module.LOCATE)
    var search by remember(id){mutableStateOf(false)}
    var query by remember(id){mutableStateOf(shot?.subject.orEmpty())}
    var label by remember(id){mutableStateOf(query)}
    var status by remember(id){mutableStateOf("")}
    var box by remember(id){mutableStateOf(shot?.match)}
    var close by remember(id){mutableStateOf(shot?.match!=null)}
    var clean by remember(id){mutableStateOf(false)}
    var querying by remember(id){mutableStateOf(false)}
    var deleting by remember(id){mutableStateOf(false)}
    val keyboard=LocalSoftwareKeyboardController.current
    DisposableEffect(id){onDispose{api.cancel()}}
    fun locate(){
        if(!canFind || querying || query.isBlank())return
        val thing=query.trim()
        keyboard?.hide()
        label=thing
        querying=true;box=null;status="Looking for "+thing+"…";close=false;search=false
        scope.launch {
            try {
                val (match,kept)=withContext(Dispatchers.IO){
                    val bytes=shot?.forLookup() ?:vm.pictures.raw(id)
                    ensureActive()
                    if(vm.app.tape.currentId()!=book.id || !vm.app.allows(Module.LOCATE))throw CancellationException()
                    val r=api.locate(id,bytes,thing)
                    r to shot?.let{s->runCatching{s.describe(thing,r)}.getOrNull()}
                }
                // The open photo follows what was saved, so a turned screen comes back to the same framing.
                if(kept!=null && vm.snapshot===shot)vm.snapshot=kept
                box=match
                close=match!=null
                status=if(match==null)"No confident match. Showing the whole photo." else ""
            }catch(e:CancellationException){throw e}
            catch(e:Exception){status=if(e is RequestIssue)e.human else "Couldn’t reach JEV. The photo is still here."}
            finally{querying=false}
        }
    }
    LaunchedEffect(id){
        if(shot!=null && vm.findOnOpen){
            vm.findOnOpen=false
            when{
                !canFind->status="Photo saved. Add a JEV key and enable JEV · photo to find the subject."
                vm.app.findAllowed(book.id)->locate()
                else->{search=true;status="Saved. Find & remember opens future named shots as close-ups."}
            }
        }
    }
    Dialog(onDismissRequest={if(clean)clean=false else exit()},properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(if(clean)Color.Black else Paper).safeDrawingPadding().imePadding()){
            if(!clean)Row(Modifier.fillMaxWidth().padding(6.dp),verticalAlignment=Alignment.CenterVertically){
                Action(Icons.Outlined.Close,"Close",action=exit)
                Text(label.ifBlank{"Photo"}.replaceFirstChar{it.titlecase()},fontFamily=Serif,color=Ink,fontSize=22.sp,
                    maxLines=2,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
                if(canFind)TextButton(onClick={search=!search},enabled=!querying){
                    Text(if(search)"Hide search" else "Find with JEV")
                }
                if(shot!=null)Action(Icons.Outlined.DeleteOutline,"Delete photo",!querying){deleting=true}
            }
            Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black),contentAlignment=Alignment.Center){
                val img=picture
                if(img!=null)FramedPhoto(img,box,close){clean=!clean}
                else Text("Opening photo…",color=Color.White)
            }
            if(!clean){
                if(querying)LinearProgressIndicator(Modifier.fillMaxWidth())
                if(status.isNotEmpty())Minor(status,Modifier.padding(horizontal=edge,vertical=7.dp))
                if(search){
                    Column(Modifier.padding(horizontal=17.dp,vertical=12.dp)){
                        val rememberShot=shot?.subject?.isNotBlank()==true && !vm.app.findAllowed(book.id)
                        Minor(if(rememberShot)"TypeSafe JEV receives a smaller photo and the subject. Future named shots use the same service. Charges may apply."
                            else "Find sends the image and description to TypeSafe JEV. Positions are approximate.")
                        Row(verticalAlignment=Alignment.CenterVertically){
                            OutlinedTextField(query,{if(it.length<=150)query=it},modifier=Modifier.weight(1f),
                                shape=fieldShape,placeholder={Text("An object to find")},colors=lineColors(),singleLine=true)
                            Spacer(Modifier.width(9.dp))
                            if(!rememberShot)Button(onClick=::locate,enabled=query.isNotBlank() && picture!=null){Text("Find")}
                        }
                        if(rememberShot){
                            Row(Modifier.fillMaxWidth().padding(top=7.dp),horizontalArrangement=Arrangement.SpaceBetween){
                                TextButton(onClick=::locate,enabled=query.isNotBlank() && picture!=null){Text("Find once")}
                                Button(onClick={
                                    vm.app.rememberCloseUps(book.id,true)
                                    locate()
                                },enabled=canFind && query.isNotBlank() && picture!=null,
                                    colors=ButtonDefaults.buttonColors(containerColor=Leaf,contentColor=OnLeaf)){
                                    Text("Find & remember")
                                }
                            }
                        }
                    }
                }else{
                    val region=box
                    val img=picture
                    if(region!=null && img!=null){
                        Row(Modifier.fillMaxWidth().padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically){
                            Text(((region.presence*100).roundToInt()).toString()+"% match",fontSize=15.sp,color=Leaf,modifier=Modifier.weight(1f))
                            FilterChip(close,{close=true},{Text("Close-up")})
                            Spacer(Modifier.width(6.dp))
                            FilterChip(!close,{close=false},{Text("Full photo")})
                        }
                        if(!close)Minor("("+ (region.x*img.width).toInt()+", "+(region.y*img.height).toInt()+") to ("+
                            (region.right*img.width).toInt()+", "+(region.bottom*img.height).toInt()+") px",Modifier.padding(horizontal=edge))
                    }
                    if(shot!=null)Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically){
                        Minor("Saved on this phone",Modifier.weight(1f))
                        if(vm.photo==null && book.pending==null && book.queued.isEmpty())
                            TextButton(enabled=!querying && !vm.busy,onClick={vm.attachShot(shot)}){Text("Attach full photo")}
                    }
                }
            }
        }
    }
    if(deleting && shot!=null)AlertDialog(onDismissRequest={deleting=false},
        title={Text("Delete this photo?",fontFamily=Serif)},
        text={Text("Remove the original and its saved framing from this profile. A copy already attached to a letter stays with that letter.")},
        confirmButton={TextButton(onClick={
            deleting=false
            if(runCatching{shot.delete()}.isSuccess)exit() else status="Couldn’t delete this photo."
        }){Text("Delete")}},dismissButton={TextButton(onClick={deleting=false}){Text("Cancel")}})
}
