package org.wholemachine.tally

import android.media.MediaPlayer
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.*

@Composable fun ArchivePage(vm:HomeModel,refs:String,exit:()->Unit){
    val book=vm.book?.id ?:return
    val app=vm.app
    val prefs=app.archivePrefs()
    val canRecall=app.allows(Module.ARCHIVE)
    val links=refs.isNotEmpty()
    var query by rememberSaveable(book){mutableStateOf("")}
    var enabled by remember(book){mutableStateOf(prefs.getBoolean("enabled/"+book,false))}
    var related by remember(book){mutableStateOf(prefs.getBoolean("related/"+book,false))}
    var shortcuts by remember(book){mutableStateOf(prefs.getBoolean("listen/"+book,false))}
    var entries by remember(book,refs){mutableStateOf(emptyList<Passage>())}
    var problem by remember{mutableStateOf("")}
    var loading by remember{mutableStateOf(false)}
    var playing by remember{mutableStateOf<Passage?>(null)}
    var failed by remember{mutableStateOf(false)}
    var confirm by remember{mutableStateOf("")}
    val keyboard=LocalSoftwareKeyboardController.current
    fun save(use:Boolean,extend:Boolean){
        enabled=use;related=extend && use
        if(!use)shortcuts=false
        prefs.edit().putBoolean("enabled/"+book,enabled).putBoolean("related/"+book,related)
            .putBoolean("listen/"+book,shortcuts).apply()
        confirm=""
    }
    LifecycleResumeEffect(book){onPauseOrDispose {playing=null}}
    LaunchedEffect(book,refs,query){
        entries=emptyList();playing=null;failed=false;problem=""
        if(!links && query.isBlank()){loading=false;return@LaunchedEffect}
        loading=true
        if(!links)delay(320)
        try{
            val q=if(links)null else archiveQuery(query)
            if(q!=null && q.terms.isEmpty() && !q.range)problem="Try a distinctive word or a date."
            else entries=withContext(Dispatchers.IO){
                if(q==null)app.recordings.sources(book,refs)
                else app.recordings.search(book,q)
            }
        }catch(e:CancellationException){throw e}
        catch(_:IllegalArgumentException){problem="Check the dates. Use the earlier date first."}
        // A day or an hour that doesn't exist, such as 2026-12-0 while typing, is a date to check too.
        catch(_:java.time.DateTimeException){problem="Check the dates. Use the earlier date first."}
        catch(_:Exception){problem="Search unavailable. Your recordings are still on this phone."}
        loading=false
    }
    playing?.let { p->
        DisposableEffect(p.reference){
            val player=MediaPlayer()
            var open=true
            fun stop(error:Boolean=false){
                if(open && playing==p){failed=error;playing=null}
            }
            player.setOnErrorListener{_,_,_->stop(true);true}
            player.setOnCompletionListener{stop()}
            player.setOnSeekCompleteListener{ mp ->
                if(open && playing==p)runCatching{mp.start()}.onFailure{stop(true)}
            }
            player.setOnPreparedListener{mp->
                if(open && playing==p)runCatching{
                    mp.seekTo((p.ms-900).coerceIn(0,(mp.duration.toLong()-1).coerceAtLeast(0)),MediaPlayer.SEEK_CLOSEST)
                }.onFailure{stop(true)}
            }
            runCatching{
                player.setDataSource(app.meetings.file(p.session).absolutePath)
                player.prepareAsync()
            }.onFailure{stop(true)}
            onDispose{open=false;player.release()}
        }
        LaunchedEffect(p.reference){delay(16000);if(playing==p)playing=null}
    }
    Dialog(onDismissRequest=exit,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding().imePadding()){
            Header(if(links)"Recording sources" else "Search recordings",exit)
            if(!links) {
                OutlinedTextField(query,{query=it.take(240)},Modifier.fillMaxWidth().padding(horizontal=edge).semantics{contentDescription="Transcript search"},
                    placeholder={Text("Words, a date or a range")},singleLine=true,shape=fieldShape,colors=lineColors(),
                    trailingIcon={if(query.isNotBlank())Action(Icons.Outlined.Clear,"Clear search"){query=""}})
            }
            if(loading)LinearProgressIndicator(Modifier.fillMaxWidth().padding(top=8.dp))
            if(failed)Minor("Audio unavailable. The saved words are below.",Modifier.padding(horizontal=edge),Clay)
            LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(horizontal=edge,vertical=14.dp)) {
                if(!links && query.isBlank())item{
                    Text("Find the words",fontFamily=Serif,fontSize=26.sp,color=Ink)
                    Spacer(Modifier.height(8.dp))
                    Minor("Search captions in this profile on the phone. MP3-only recordings have no text to search. Try a name or a date range.")
                    Spacer(Modifier.height(12.dp))
                    Column(Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(15.dp)){
                        Text("offer from Dec 1 to Dec 15",color=Leaf,fontFamily=Serif,fontSize=18.sp)
                        Minor("Or use yesterday, last week, or 2026-12-01 09:00 to 2026-12-01 12:30.",Modifier.padding(top=5.dp))
                    }
                    Spacer(Modifier.height(20.dp))
                    Label("In conversation")
                    ChoiceRow("Recall recordings when I ask","Try “Do you remember who could approve the offer?” in chat or with the ear button.",enabled,canRecall || enabled){
                        if(it)confirm="explicit" else save(false,false)
                    }
                    if(enabled)ChoiceRow("Related questions too","Check other questions for two or more matching words, even without a mention of a meeting.",related,canRecall || related){
                        if(it)confirm="related" else save(true,false)
                    }
                    if(enabled)ChoiceRow("Answer from open chat",
                        "Also accept direct recording questions while the hands-free photo listener is on. Deepgram transcribes them. Your AI provider answers. Your voice and JEV settings apply.",
                        shortcuts,canRecall || shortcuts){
                        shortcuts=it;save(true,related)
                    }
                    if(!canRecall)Minor("Recording recall is off in Circuit breakers.",color=Clay)
                    Minor("Local searches cost no credit. View context in Settings previews the passages selected for a draft.",Modifier.padding(vertical=12.dp))
                }
                if(links || query.isNotBlank())item{
                    if(!loading){
                        Minor(when{
                            problem.isNotBlank()->problem
                            entries.isEmpty() && links->"The original recordings are no longer available."
                            entries.isEmpty()->"No matching captions. Try fewer words or another date."
                            links->"These captions went with your question. Check the original audio for context."
                            else->"On this phone · "+entries.size+" passages shown"
                        })
                        if(entries.isNotEmpty())Minor("Recording start · audio position. Time filters use local start plus audio time, so pauses can shift a match.",Modifier.padding(vertical=6.dp))
                    }
                }
                items(entries,key={it.reference}) { p->
                    Column(Modifier.fillMaxWidth().padding(vertical=10.dp)){
                        Text(p.title.ifBlank{"Recording"},color=Ink,fontFamily=Serif,fontSize=21.sp)
                        Minor(p.label,Modifier.padding(vertical=4.dp),Clay)
                        SelectionContainer{Text(p.words,fontSize=16.sp,lineHeight=23.sp,color=Ink)}
                        val active=p==playing
                        TextButton(onClick={keyboard?.hide();failed=false;playing=if(active)null else p}){
                            Icon(if(active)Icons.Outlined.Stop else Icons.Outlined.PlayArrow,null)
                            Text(if(active)"Stop clip" else "Play at "+clockMark(p.ms))
                        }
                    }
                    HorizontalDivider(color=Rule)
                }
            }
        }
    }
    if(confirm.isNotBlank())AlertDialog(onDismissRequest={confirm=""},
        title={Text(if(confirm=="related")"Look for related recordings?" else "Use captions in replies?",fontFamily=Serif)},
        text={Text((if(confirm=="related")"Other questions can also trigger a lookup. " else "Requests about your past conversations can trigger a lookup. ")+
            "Tally can send up to three matching passages, nearby words, titles and times from this profile to your AI provider. Audio stays here. Answers can include what was said and stay in chat. Enable only for recordings you can share.")},
        confirmButton={TextButton(onClick={save(true,confirm=="related")}){Text("Allow excerpts")}},
        dismissButton={TextButton(onClick={confirm=""}){Text("Cancel")}})
}
