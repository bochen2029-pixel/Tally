package org.wholemachine.tally

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Settings → <name>’s world (Page.WORLD): a switch per source for this profile (Feature.worldTitle, worldOn,
// setWorldOn), then the exact note the next letter would carry, built as View context builds its request (worldPeek),
// and the lines that didn't fit. A source whose feature is off in Circuit breakers says so and adds nothing. With Tally’s
// world itself off there (Module.WORLD, also by Text only) no note goes at all, and the page says so once.
@Composable fun WorldPage(vm:HomeModel){
    val b=vm.book ?:return
    val app=vm.app
    val name=b.displayName
    val scope=rememberCoroutineScope()
    val revision by app.revision.collectAsState()
    // The profile's sources: a profile of another time has only the timeless ones (Era.kt).
    val sources=remember(b.id){Features.inBook(app,b.id).filter{it.worldTitle.isNotEmpty()}}
    val stored by produceState(emptyMap<String,Boolean>(),b.id,revision){
        value=withContext(Dispatchers.IO){sources.associate{f->f.id to runCatching{f.worldOn(app,b.id)}.getOrDefault(f.worldByDefault)}}
    }
    // A switch moves at once; the stored value catches up when the page reads it again.
    var moved by remember(b.id){mutableStateOf(emptyMap<String,Boolean>())}
    val draft=vm.draft
    val photo=vm.photo
    val peek by produceState<WorldPeek?>(null,b.id,revision,draft,photo){
        value=withContext(Dispatchers.IO){runCatching{
            val next=b.pending?.user ?:draft
            val f=conversation(b,next.ifBlank{"…"},app.allows(Module.MEMORY),
                jpeg=if((b.pending?.photo ?:photo)!=null)"preview" else null,lane=app.historyLane)
            app.worldPeek(b,f)
        }.getOrNull()}
    }
    Column(Modifier.fillMaxSize()){
        Header(name+"’s world",vm::closePage)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=18.dp)){
            Minor("With each letter, the app tells $name what is going on in this correspondence: a game in progress, a bet that’s due, an errand on its way. "+
                "The note goes to your AI provider with that letter only and is never saved on the tape. News goes once. What still stands goes with every letter.")
            val allowed=app.allows(Module.WORLD)
            if(!allowed)Minor("Tally’s world is off in Circuit breakers, so your letters go without this note.",Modifier.padding(top=10.dp),Clay)
            Spacer(Modifier.height(20.dp))
            Label("Sources for this profile")
            Spacer(Modifier.height(4.dp))
            for(f in sources){
                val live=f.breaker?.let(app::allows) ?:true
                val on=moved[f.id] ?:stored[f.id] ?:f.worldByDefault
                Row(Modifier.fillMaxWidth().padding(vertical=9.dp),verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f).padding(end=10.dp)){
                        Text(f.worldTitle,color=if(live && allowed)Ink else Muted,fontSize=16.sp)
                        if(!live)Minor("Off in Circuit breakers",Modifier.padding(top=3.dp))
                    }
                    Switch(on && live && allowed,{yes->
                        moved=moved+(f.id to yes)
                        scope.launch{
                            withContext(Dispatchers.IO){runCatching{f.setWorldOn(app,b.id,yes)}}
                            app.changed()
                        }
                    },enabled=live && allowed,modifier=Modifier.semantics{contentDescription=f.worldTitle})
                }
            }
            Spacer(Modifier.height(16.dp));HorizontalDivider(color=Rule);Spacer(Modifier.height(20.dp))
            Label("Around your next letter")
            val p=peek
            when{
                p==null->Minor("Reading…",Modifier.padding(top=8.dp))
                p.text.isEmpty()->Minor(if(allowed)"Nothing to tell $name with your next letter right now." else "Nothing, while Tally’s world is off in Circuit breakers.",
                    Modifier.padding(top=8.dp))
                else->{
                    Minor("The note your next letter would carry, after its date line and before your words.",Modifier.padding(top=8.dp))
                    SelectionContainer{
                        Text(p.text,Modifier.padding(top=10.dp).fillMaxWidth().clip(fieldShape).background(Tint).padding(14.dp),
                            fontSize=12.sp,lineHeight=17.sp,fontFamily=FontFamily.Monospace,color=Ink)
                    }
                }
            }
            if(p!=null && p.left.isNotEmpty()){
                Spacer(Modifier.height(18.dp))
                Label("Left out for room")
                Minor("The note keeps to 2,400 characters. These didn’t fit this time:",Modifier.padding(top=8.dp))
                for(l in p.left)Minor("· "+(l.short ?:l.text).lineSequence().first().let{if(it.length>140)it.take(139).trimEnd()+"…" else it},
                    Modifier.padding(top=4.dp))
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
