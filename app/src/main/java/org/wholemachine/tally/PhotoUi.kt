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

import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.layout.ContentScale

@Composable fun ShowPhoto(vm:HomeModel,id:String,exit:()->Unit) {
    val api=remember(id){SpeechApi(vm.app)}
    val scope=rememberCoroutineScope()
    val picture by produceState<ImageBitmap?>(null,id) {
        value=withContext(Dispatchers.IO){vm.pictures.display(id,false)?.asImageBitmap()}
    }
    var search by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var box by remember { mutableStateOf<Region?>(null) }
    var querying by remember { mutableStateOf(false) }
    val keyboard=LocalSoftwareKeyboardController.current
    DisposableEffect(id){onDispose{api.cancel()}}
    Dialog(onDismissRequest=exit,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(10.dp),verticalAlignment=Alignment.CenterVertically) {
                Action(Icons.Outlined.Close,"Close",action=exit)
                Text("Photo",fontFamily=Serif,color=Ink,fontSize=23.sp,modifier=Modifier.weight(1f))
                if(vm.latest?.jev==true && vm.app.allows(Module.LOCATE)) TextButton(onClick={search=!search}){Text(if(search)"Hide search" else "Find with JEV")}
            }
            Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black),contentAlignment=Alignment.Center) {
                picture?.let { img ->
                    Image(img,"Selected photo",modifier=Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
                    box?.let { region ->
                        Canvas(Modifier.fillMaxSize()) {
                            val s=minOf(size.width/img.width,size.height/img.height)
                            val w=img.width*s;val h=img.height*s
                            val a=Offset((size.width-w)/2+region.x*w,(size.height-h)/2+region.y*h)
                            val extent=Size((region.right-region.x)*w,(region.bottom-region.y)*h)
                            drawRect(Color.Black.copy(.65f),a,extent,style=Stroke(5.dp.toPx()))
                            drawRect(Color(0xFFFFBB57),a,extent,style=Stroke(2.5.dp.toPx()))
                        }
                    }
                }
            }
            if(status.isNotEmpty())Minor(status,Modifier.padding(horizontal=edge,vertical=9.dp))
            if(search) Column(Modifier.padding(horizontal=17.dp,vertical=13.dp)) {
                Minor("Find sends this photo and description to TypeSafe JEV. Position is approximate.")
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment=Alignment.CenterVertically) {
                    OutlinedTextField(query,{if(it.length<160)query=it},modifier=Modifier.weight(1f),shape=fieldShape,
                        placeholder={Text("An object to find")},colors=lineColors(),singleLine=true,enabled=!querying)
                    Spacer(Modifier.width(9.dp))
                    Button(enabled=query.isNotBlank() && !querying && picture!=null,onClick={
                        keyboard?.hide()
                        querying=true;box=null;status="Checking…"
                        scope.launch {
                            try {
                                val r=withContext(Dispatchers.IO){api.locate(id,vm.pictures.raw(id),query)}
                                box=r
                                status=if(r==null) "No confident match." else
                                    "Top left ("+(r.x*picture!!.width).toInt()+", "+(r.y*picture!!.height).toInt()+")   ·   Bottom right ("+
                                    (r.right*picture!!.width).toInt()+", "+(r.bottom*picture!!.height).toInt()+") px"
                            } catch(e:Exception) { status=if(e is RequestIssue)e.human else "Couldn’t locate an object." }
                            finally {querying=false}
                        }
                    }){Text("Find")}
                }
            }
        }
    }
}
