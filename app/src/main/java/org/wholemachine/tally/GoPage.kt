package org.wholemachine.tally

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import kotlinx.coroutines.*

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import kotlin.math.roundToInt

private fun goClock(time:Long):String {
    val minutes=((time+59999)/60000).coerceAtLeast(0)
    return when{minutes==0L->"Now";minutes<60->"$minutes min";else->(minutes/60).toString()+" h "+minutes%60+" min"}
}

@Composable private fun RowScope.GoPlayer(label:String,dark:Boolean,current:Boolean,captured:Int){
    Row(Modifier.weight(1f).clip(fieldShape).background(if(current)Tint else Paper)
        .padding(horizontal=10.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
        Box(Modifier.size(17.dp).clip(androidx.compose.foundation.shape.CircleShape)
            .background(if(dark)Color(0xFF191D1B) else Color(0xFFFFFCF5))
            .border(1.dp,Muted,androidx.compose.foundation.shape.CircleShape))
        Column(Modifier.padding(start=8.dp)){
            Text(label,color=Ink,fontSize=15.sp,maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.SemiBold)
            Minor((if(dark)"Black" else "White")+" · "+captured+" taken")
        }
    }
}

@Composable fun GoPage(vm:HomeModel){
    val book=vm.book?:return
    val app=vm.app
    val desk=app.go
    val context=LocalContext.current
    val notify=rememberAskNotifications(vm)
    val keyboard=LocalSoftwareKeyboardController.current
    val scope=rememberCoroutineScope()
    val revision by desk.revision.collectAsState()
    val route=vm.latest?.routes?.active
    var games by remember(book.id){mutableStateOf<List<GoGame>?>(null)}
    var selected by remember(book.id){mutableStateOf<String?>(null)}
    var size by remember{mutableIntStateOf(19)}
    var human by remember{mutableStateOf('B')}
    var note by remember{mutableStateOf("")}
    var controls by remember{mutableStateOf(false)}
    var history by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var rules by remember{mutableStateOf(false)}
    var confirm by remember{mutableStateOf("")}
    var preview by remember{mutableStateOf<Int?>(null)}
    var position by remember{mutableStateOf<Int?>(null)}
    var numbering by remember{mutableStateOf(false)}
    var zoom by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    // The game's id outlives a screen rebuilt behind Android's save dialog (a rotation there), so the file isn't left empty.
    var export by androidx.compose.runtime.saveable.rememberSaveable{mutableStateOf<String?>(null)}
    var now by remember{mutableLongStateOf(System.currentTimeMillis())}
    val active=games?.firstOrNull{it.active}
    val current=if(selected==null)active else games?.firstOrNull{it.id==selected}
    val reviewing=position!=null
    val n=current?.n?:size
    val steps=current?.moves.orEmpty()
    val cursor=(position?:steps.size).coerceIn(0,steps.size)
    val grid=remember(current?.id,current?.rev,cursor,n){
        if(current!=null && cursor==steps.size)current.grid else GoGrid(n).replay(steps,cursor)
    }
    val scoring=current!=null && !reviewing && (current.phase==GoPhase.COUNT || current.phase==GoPhase.FINISHED && current.result.endsWith(".5"))
    val score=if(scoring)grid.area(current!!.dead) else null
    val own=current?.phase==GoPhase.YOURS && !reviewing
    val talk=rememberGoTalk() // the letters under the board (GoTalkUi.kt)
    fun resetPanel(){
        preview=null;position=null;note="";numbering=false;zoom=false;error="";controls=false;history=false
    }
    fun select(g:GoGame?){
        selected=g?.id;resetPanel()
        if(g!=null && !g.active){position=g.moves.size;numbering=true}
    }
    LaunchedEffect(book.id,revision){
        try{
            games=withContext(Dispatchers.IO){desk.games(book.id)}
        }catch(_:Exception){error="Could not load the saved games."}
    }
    LaunchedEffect(current?.id,current?.rev){
        if(current?.clock==true){
            while(true){
                now=System.currentTimeMillis()
                if(current.tick(now)!==current){
                    withContext(Dispatchers.IO){desk.refresh(current,now)}
                    break
                }
                delay(1000)
            }
        }
    }
    // The move is asked for by a background job that Android can hold back (offline, or on a network it hasn't
    // validated), which left the board waiting with no reason and no Retry. With the board open it asks here after
    // a few seconds instead, unless quiet hours or the budget hold the move. The claim in wake keeps it to one call.
    var offline by remember{mutableStateOf(false)}
    LaunchedEffect(current?.id,current?.rev){
        offline=false
        val g=current?.takeIf{it.phase==GoPhase.READY} ?:return@LaunchedEffect
        while(true){
            delay(5000)
            val held=withContext(Dispatchers.IO){runCatching{Unattended.held(app).any{it.ref=="go/"+g.id+"/"+g.rev && it.at>System.currentTimeMillis()}}.getOrDefault(false)}
            offline=!held && runCatching{context.getSystemService(android.net.ConnectivityManager::class.java)?.activeNetwork==null}.getOrDefault(false)
            if(held || offline)continue
            withContext(Dispatchers.IO){runCatching{desk.wake(g.id,g.rev,true,Transport(app.client))}}
            break
        }
    }
    fun write(old:GoGame?,next:GoGame,after:()->Unit={}){
        if(busy)return
        busy=true;error=""
        scope.launch{
            try{
                val saved=withContext(Dispatchers.IO){
                    if(old==null)desk.start(next) else desk.save(old,next)
                }
                if(saved==null)error="The position changed. Check the board again."
                else{
                    selected=saved.id;preview=null;note="";position=null
                    now=System.currentTimeMillis()
                    after()
                }
            }catch(e:CancellationException){throw e}
            catch(_:Exception){error="Couldn’t save the move. Check the board before retrying."}
            finally{busy=false}
        }
    }
    fun play(p:Int){
        val g=current?:return
        val issue=g.grid.issue(p)
        if(issue!=null){error=issue;return}
        keyboard?.hide()
        write(g,g.played(StoneMove(p,note.trim(),System.currentTimeMillis()),route?.boardDestination().orEmpty()))
    }
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-go-sgf")){uri->
        val g=export
        if(uri!=null && g!=null)scope.launch{
            val ok=withContext(Dispatchers.IO){runCatching{
                val text=GoSgf.export(requireNotNull(desk.get(g)))
                requireNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use{it.write(text)}
            }.isSuccess}
            vm.info=if(ok)"Game saved as SGF." else "Couldn’t save the file."
        }
    }
    val read=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)scope.launch{
            busy=true
            try{
                val saved=withContext(Dispatchers.IO){
                    val out=java.io.ByteArrayOutputStream()
                    requireNotNull(context.contentResolver.openInputStream(uri)).use{f->
                        val block=ByteArray(8192)
                        while(true){val m=f.read(block);if(m<0)break;require(out.size()+m<=300000);out.write(block,0,m)}
                    }
                    desk.start(GoSgf.read(out.toString("UTF-8"),book.id))
                }
                select(saved)
            }catch(_:Exception){error="Choose a single legal game, up to 300 KB, with no setup stones or variations and 6.5 komi."}
            finally{busy=false}
        }
    }
    Column(Modifier.fillMaxSize()){
        Header("Correspondence Go",vm::closePage){
            Action(Icons.Outlined.History,"Games",!busy){history=true}
            Box{
                Action(Icons.Outlined.MoreVert,"Game options",!busy){controls=true}
                DropdownMenu(controls,{controls=false},containerColor=Sheet){
                    fun click(){controls=false}
                    DropdownMenuItem({Text("How to play")},{click();rules=true})
                    DropdownMenuItem({Text("Open SGF for review")},{click();read.launch(arrayOf("*/*"))})
                    if(current!=null){
                        DropdownMenuItem({Text("Save SGF")},{click();export=current.id;save.launch("Tally-Go-"+current.id.take(8)+".sgf")})
                        if(current.active && !reviewing){
                            if(steps.indices.any{sideOf(it)==current.human})
                                DropdownMenuItem({Text("Take back a turn")},{click();confirm="Undo"})
                            DropdownMenuItem({Text("Resign")},{click();confirm="Resign"})
                        }
                    }
                }
            }
        }
        if(games==null){LinearProgressIndicator(Modifier.fillMaxWidth());return@Column}
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=12.dp,vertical=8.dp),
            horizontalAlignment=Alignment.CenterHorizontally){
            if(current==null){
                Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
                    Text("New game",fontFamily=Serif,fontSize=22.sp,color=Ink,modifier=Modifier.weight(1f))
                    for(k in listOf(9,13,19)){
                        FilterChip(size==k,{size=k;preview=null;zoom=false},{Text("$k × $k",fontSize=13.sp)},
                            modifier=Modifier.padding(start=4.dp),
                            colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Leaf,selectedLabelColor=OnLeaf))
                    }
                }
            }else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                GoPlayer(current.black,true,grid.side=='B' && current.active && !scoring,grid.byBlack)
                GoPlayer(current.white,false,grid.side=='W' && current.active && !scoring,grid.byWhite)
            }
            Spacer(Modifier.height(8.dp))
            Goban(grid,steps.getOrNull(cursor-1)?.point?:PASS,preview,numbering,score,current?.dead.orEmpty(),zoom){p->
                error=""
                if(!busy && !reviewing){
                    if(current?.phase==GoPhase.COUNT && grid.cells[p]!='.'){
                        val group=grid.chain(p).members
                        write(current,current.copy(dead=if(p in current.dead)current.dead-group else current.dead+group))
                    }else if(own || (current==null && human=='B')){
                        val issue=grid.issue(p)
                        preview=if(issue==null && preview!=p)p else null
                        error=issue.orEmpty()
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(start=7.dp),verticalAlignment=Alignment.CenterVertically){
                val last=steps.getOrNull(cursor-1)
                val label=if(current==null)"Black plays first" else if(cursor==0)"Opening position"
                    else "Move "+cursor+"  ·  "+stoneName(sideOf(cursor-1))+" "+vertex(last!!.point,n)
                Text(label,color=Ink,fontSize=14.sp,modifier=Modifier.weight(1f))
                if(current!=null){
                    Action(Icons.Outlined.Numbers,"Number moves",!scoring){numbering=!numbering}
                    Action(Icons.Outlined.Replay,if(reviewing)"Live board" else "Review moves",steps.isNotEmpty()){
                        preview=null;position=if(reviewing)null else steps.size;numbering=position!=null
                    }
                }
                Action(if(zoom)Icons.Outlined.ZoomOut else Icons.Outlined.ZoomIn,if(zoom)"Whole board" else "Zoom board"){zoom=!zoom}
            }
            if(error.isNotBlank())Minor(error,Modifier.fillMaxWidth().padding(6.dp),Clay)
            if(current==null){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Text("Your stones",Modifier.weight(1f).padding(start=6.dp),fontSize=15.sp,color=Ink)
                    for(c in listOf('B','W'))FilterChip(human==c,{human=c;preview=null},{Text(stoneName(c))},
                        modifier=Modifier.padding(start=7.dp),
                        colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Leaf,selectedLabelColor=OnLeaf))
                }
                Minor(book.displayName+" can reply now or within 3 days. You have no clock. Chinese area · White +6.5.",Modifier.fillMaxWidth().padding(6.dp))
                Minor("One call per turn to "+(route?.host?.label?:"your provider")+" with this profile’s prompt, the board and game notes. Calls can run in the background and cost credit.",Modifier.fillMaxWidth().padding(6.dp))
                GoTalkSwitches(vm,book)
            }else{
                if(reviewing && steps.isNotEmpty()){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Action(Icons.Outlined.SkipPrevious,"Previous move",cursor>0){position=cursor-1}
                        Slider(cursor.toFloat(),{position=it.roundToInt()},modifier=Modifier.weight(1f),valueRange=0f..steps.size.toFloat())
                        Action(Icons.Outlined.SkipNext,"Next move",cursor<steps.size){position=cursor+1}
                    }
                }
                val last=steps.getOrNull(cursor-1)
                if(!last?.note.isNullOrBlank())Column(Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(14.dp)){
                    val who=if(sideOf(cursor-1)=='B')current.black else current.white
                    Minor(who+if(last!!.at!=0L)"  ·  "+whenText(last.at) else "",color=Leaf)
                    Text(book.replies.forReader(last.note),Modifier.padding(top=6.dp),fontSize=17.sp,lineHeight=23.sp,
                        fontFamily=Serif,fontStyle=FontStyle.Italic,color=Ink)
                }
                if(!reviewing){
                    if(own){
                        OutlinedTextField(note,{note=it.take(300)},Modifier.fillMaxWidth().padding(top=6.dp).testTag("move-note"),
                            maxLines=4,shape=fieldShape,colors=lineColors(),placeholder={Text("Leave a note with this stone…")})
                    }
                    if(current.phase==GoPhase.FAILED)Minor(current.problem,Modifier.fillMaxWidth().padding(7.dp),Clay)
                    // Offline, the game bar's one state line says so (goStateLine, GoTalkUi.kt).
                    if(current.phase==GoPhase.READY)QuietGoNote(app,current,revision)
                    if(score!=null){
                        Text(score.caption,fontFamily=Serif,fontSize=22.sp,color=Ink)
                        Minor("Black "+score.black+"   ·   White "+score.white+" + 6.5")
                        if(current.phase==GoPhase.COUNT)Minor("Tap dead groups to mark or restore them. Resume play if the position is unsettled.",Modifier.padding(9.dp))
                    }
                    // A sealed move is already chosen and can't run out of time: the game bar's state line says when it
                    // arrives, and no deadline shows.
                    if(current.clock && current.phase!=GoPhase.SEALED)Minor("Deadline · "+whenText(current.deadline)+"\n"+goClock(current.deadline-now)+" left on this turn",Modifier.fillMaxWidth().padding(10.dp))
                }
            }
        }
        HorizontalDivider(color=Rule)
        Row(Modifier.goBar(talk).padding(horizontal=14.dp,vertical=11.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            when{
                current==null -> {
                    TextButton(onClick={rules=true}){Text("Rules")}
                    Box(Modifier.weight(1f)){
                        MainButton(if(route==null)"Set up a provider" else if(human=='W')"Let "+book.displayName+" open" else preview?.let{"Play "+vertex(it,n)}?:"Start as Black",!busy,false){
                            if(route==null){vm.toSettings();return@MainButton}
                            notify()
                            val now=System.currentTimeMillis()
                            val g=GoGame(book.id,n,human,book.displayName).next(now,route.boardDestination())
                            write(null,if(human=='B' && preview!=null)g.played(StoneMove(preview!!,"",now),route.boardDestination()) else g)
                        }
                    }
                }
                reviewing || !current.active->{
                    if(!current.active)Minor(if(current.phase==GoPhase.REVIEW)current.result.ifBlank{"Review"} else current.describe(),Modifier.weight(1f))
                    Box(Modifier.weight(1.55f)){
                        MainButton(if(current.active)"Back to game" else if(active==null)"New game" else "Current game",true,false){
                            if(current.active)resetPanel() else select(active)
                        }
                    }
                }
                own->{
                    TextButton(onClick={confirm="Pass"},enabled=!busy){Text("Pass")}
                    Box(Modifier.weight(1f)){
                        MainButton(preview?.let{"Play "+vertex(it,n)}?:"Tap an intersection",!busy && preview!=null,false){play(preview!!)}
                    }
                }
                current.phase==GoPhase.COUNT->{
                    TextButton(onClick={write(current,current.copy(reset=steps.size).next(System.currentTimeMillis(),route?.boardDestination().orEmpty()))},enabled=!busy){Text("Resume play")}
                    Box(Modifier.weight(1f)){
                        MainButton("Accept count",!busy,false){write(current,current.end(score!!.result))}
                    }
                }
                else->{
                    Text(goStateLine(app,current,now,revision,offline),fontFamily=Serif,fontSize=19.sp,color=Leaf,modifier=Modifier.weight(1f).padding(10.dp))
                    if(current.phase==GoPhase.FAILED)TextButton(onClick={confirm="Retry"},enabled=!busy && route!=null){Text("Retry")}
                    else TextButton(onClick=vm::closePage){Text("Back to chat")}
                }
            }
        }
        GoTalk(vm,book,current,talk)
    }
    if(confirm.isNotBlank() && current!=null)AlertDialog(onDismissRequest={confirm=""},title={Text(confirm+"?",fontFamily=Serif)},
        text={Text(when(confirm){
            "Pass"->"Pass this move and include any note. Two passes start scoring."
            "Retry"->"Request a new move from "+route?.host?.label+". A previous request may have been billed. The original clock still applies."
            "Undo"->"Take back your last stone or pass, including any reply. The previous call may have been billed."
            else->"End this game and give the win to "+current.name+"."
        })},confirmButton={TextButton(onClick={
            when(confirm){
                "Pass"->play(PASS)
                "Retry"->write(current,current.copy(phase=GoPhase.READY,destination=route!!.boardDestination(),problem="",due=0))
                "Undo"->write(current,current.takeBack())
                else->write(current,current.end((if(current.human=='B')"W" else "B")+"+R"))
            }
            confirm=""
        }){Text(confirm)}},dismissButton={TextButton(onClick={confirm=""}){Text("Cancel")}})
    if(rules)AlertDialog(onDismissRequest={rules=false},title={Text("How to play",fontFamily=Serif)},text={
        Text("Place one stone on an empty intersection. Tap again to clear a preview. Zoom in and drag to line up a small point.\n\nConnected stones share their adjacent empty points. Enclose a group to capture it. No suicide or repeating a board. Columns skip I.\n\nTwo passes start counting. Mark dead groups. Living stones plus surrounded points count. White adds 6.5.\n\n"+book.displayName+" chooses her move and delivery delay in a single call. Her clock is 72 hours. A missing move at the deadline loses on time. Android may deliver alerts later. Your turns have no limit.",Modifier.verticalScroll(rememberScrollState()))
    },confirmButton={TextButton(onClick={rules=false}){Text("Got it")}})
    if(history)AlertDialog(onDismissRequest={history=false},title={Text("Games",fontFamily=Serif)},text={
        Column(Modifier.verticalScroll(rememberScrollState())){
            if(games.isNullOrEmpty())Minor("Start a game or open a single SGF to review it locally.")
            for(g in games.orEmpty())Options(g.black+" · "+g.white,
                g.n.toString()+" × "+g.n+" · "+g.moves.size+" moves · "+day(g.created)+"\n"+g.describe(),Icons.Outlined.GridOn){select(g)}
        }
    },confirmButton={TextButton(onClick={history=false;read.launch(arrayOf("*/*"))}){Text("Open SGF")}},
        dismissButton={TextButton(onClick={history=false}){Text("Close")}})
}
