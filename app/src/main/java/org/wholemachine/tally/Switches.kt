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

import android.content.Context

enum class Module(val title:String,val detail:String) {
    WAGERS("The tally","Keep wagers with a date, settle them and keep score."),
    WORKSHOP("Workshop","Run a task in a temporary E2B computer after approval, with your own key."),
    CONSULT("Specialists","Ask a second model a scoped question with evidence you choose, then let Tally answer."),
    ERRANDS("Errands","Let Tally look into a question later and write back with sources, when you ask."),
    CHAPTERS("Chapters","Let Tally propose chapter breaks and names for a correspondence when you ask."),
    TRIAL("Try a voice","Test a draft prompt on one letter. The trial reply is never saved."),
    ENCLOSE("Enclosures","Send a text file or a long passage with a letter after you review it."),
    POSTBOX("Post it later","Hold a letter you wrote and send it at a time you choose."),
    BROWSER("Kernel browser","Open a temporary hosted browser after approval. Cleanup still runs with this switch off."),
    GO("Correspondence Go","Open the board and allow moves for a game you start. Turning this off stops new calls. The clock keeps running."),
    Y2K("Y2K correspondences","Write to Tally from 1999 in a correspondence begun that way, on General Reasoning with your key. Off, those letters wait. They never go to your provider."),
    PHOTO("Photo input","Attach a picture to a letter."),
    SEARCH("Web search","Allow explicit searches with a direct DeepSeek key. Enable per profile in Web access."),
    RECORDS("My records","Search this profile’s selected records on the phone and review excerpts before sharing."),
    CONNECTED("Composio","Allow manual connections and refreshes. Turn off to work from saved records."),
    AUTO_SEARCH("Automatic search","Let your model decide if a public question needs sources. Enable per profile in Web access."),
    FETCH("Read web pages","Read a public URL you supply. Enable per profile in Web access."),
    CAMERA("Camera","Take a photo in Tally, including explicit hands-free requests while chat is open."),
    SKY("Lake light","See the lake now or in the light of an earlier letter."),
    MOTION("Moving mark","Animate the tally mark and smooth bursts of incoming text. Turn off for immediate updates."),
    MEMORY("Long memory","Allow each profile to recall earlier exchanges. Turn it on for a profile in Memory."),
    STYLE("Reply length","Let each profile choose a short cue for a particular turn."),
    DATELINE("Dates on letters","Date a letter written after a pause so Tally knows time has passed. Enable per profile in Reply style."),
    WORLD("Tally’s world","Tell Tally with each letter what is going on in the correspondence: a game, a bet that’s due, an errand. Choose the sources per profile in Settings."),
    TIMING("Message timing","Allow several typed messages to go together. Choose timing in Reply style."),
    TURNS("Turn taking","Allow this profile to wait or leave a message unanswered when enabled in Reply style."),
    LATER("Letters by post","Let Tally take time over a letter that deserves it and write back later. Enable per profile in Reply style."),
    SCHEDULE("Agenda","Local timers, to-dos and dated reminders."),
    CLOCK("Clock shortcut","Send a clear hands-free timer request to Android Clock."),
    FIRST("Initiative","Allow the agenda to plan and send letters when Write first is on."),
    CHECKIN("Check-ins","Let Tally check in now and then while Write first is on. Choose the rhythm per profile in Check-ins."),
    INPUT("Deepgram input","Stream dictation to Nova-3."),
    HOT("Wake words","Listen locally for Hey Tally and Hi Tally."),
    OUTPUT("Spoken replies","Let Deepgram read replies in Thalia’s voice."),
    OVERLAP("Interruptions","Two-way audio for conversation mode."),
    MEETING("Meetings","Local recording, playback and private history."),
    INVITES("Meeting invitations","Interpret a spoken brief or a change of direction with your AI provider."),
    ROOM("Room speech","Allow Join only with separate permission in each meeting."),
    ARCHIVE("Recording recall","Allow this profile to use matching captions in chat when enabled in Search recordings."),
    PROMPTER("Silent suggestions","Let your AI provider read the meeting brief and selected transcript excerpts."),
    WATCH("JEV · meetings","Check finalized speech against the meeting brief."),
    WEB_CHECK("JEV · web","Allow an optional check for questions needing current web information."),
    SPOKEN_CHECK("JEV · speech","Check completeness and intent before auto-send."),
    TURN_CHECK("JEV · turn taking","Allow a second opinion on a proposed pause. Enable it in Reply style."),
    REVIEW("JEV · replies","Allow optional observation and one pre-delivery retry. Configure in Reply style."),
    NOTE_CHECK("JEV · initiative","Review unsolicited letters before delivery."),
    LOCATE("JEV · photo","Allow Find with JEV on a selected image.")
}

// Private preferences are available before loading a database, native engine or
// worker. An all-off snapshot persists across process death and device reboots.
class Switches(ctx:Context) {
    private val pref=ctx.getSharedPreferences("switches",Context.MODE_PRIVATE)
    var off by mutableStateOf(if (pref.getBoolean("plain",false)) Module.entries.map { it.name }.toSet()
        else pref.getStringSet("off",emptySet()).orEmpty().toSet())
        private set
    fun requires(m:Module):List<Module> = when(m) {
        Module.CONNECTED -> listOf(Module.RECORDS)
        Module.OVERLAP -> listOf(Module.OUTPUT,Module.HOT)
        Module.CLOCK,Module.SPOKEN_CHECK -> listOf(Module.HOT)
        Module.HOT -> listOf(Module.INPUT)
        Module.FIRST -> listOf(Module.SCHEDULE)
        Module.NOTE_CHECK,Module.CHECKIN -> listOf(Module.FIRST)
        Module.LOCATE,Module.CAMERA -> listOf(Module.PHOTO)
        Module.PROMPTER -> listOf(Module.MEETING,Module.INPUT)
        Module.WATCH -> listOf(Module.PROMPTER)
        Module.AUTO_SEARCH -> listOf(Module.SEARCH)
        Module.WEB_CHECK -> listOf(Module.AUTO_SEARCH)
        Module.ARCHIVE -> listOf(Module.MEETING)
        Module.INVITES -> listOf(Module.MEETING)
        Module.ROOM -> listOf(Module.OUTPUT,Module.PROMPTER,Module.WATCH)
        Module.TURN_CHECK -> listOf(Module.TURNS)
        Module.LATER -> listOf(Module.TURNS)
        else -> emptyList()
    }
    fun allows(m:Module):Boolean = m.name !in off && requires(m).all(::allows)
    fun blockedBy(m:Module,s:Snapshot):String? {
        val waiting=requires(m).filterNot(::allows)
        if(waiting.isNotEmpty())return "Turn on "+waiting.joinToString(" and "){it.title}
        return when {
            m in setOf(Module.WATCH,Module.WEB_CHECK,Module.SPOKEN_CHECK,Module.NOTE_CHECK,Module.LOCATE,Module.REVIEW,Module.TURN_CHECK) && !s.jev ->
                "Add a TypeSafe key in Voice & JEV"
            m in setOf(Module.INPUT,Module.HOT,Module.OUTPUT,Module.OVERLAP,Module.PROMPTER,Module.CLOCK) && !s.deepgram ->
                "Add a Deepgram key in Voice & JEV"
            (m==Module.PROMPTER || m==Module.FIRST) && !s.keySet -> "Add an AI key in Settings"
            m==Module.FIRST && !s.initiative -> "Write first is off in Agenda"
            m==Module.REVIEW && s.book?.replies?.review==ReviewMode.OFF -> "Review is off for this profile"
            m==Module.TURNS && s.book?.replies?.chooseTurn!=true -> "This profile always replies"
            m==Module.TURN_CHECK && s.book?.replies?.checkTurn!=true -> "Optional check is off for this profile"
            m==Module.MEMORY && s.book?.memory?.enabled!=true -> "Recall is off for this profile"
            m==Module.OVERLAP && !(s.speak && s.interrupt) -> "Turn on Conversation mode in Voice & JEV"
            else -> null
        }
    }
    val plain get()=off.size==Module.entries.size
    fun save(values:Set<String>) {
        val snapshot=values.toSet()
        check(pref.edit().putStringSet("off",snapshot).putBoolean("plain",snapshot.size==Module.entries.size).commit())
        off=snapshot
    }
    fun plain()=save(Module.entries.map { it.name }.toSet())
}

@Composable fun Controls(vm:HomeModel) {
    val board=vm.app.switches
    val meeting by vm.app.meeting.collectAsState()
    Column(Modifier.fillMaxSize()){
        Header("Circuit breakers",vm::closePage)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(edge)) {
            Column(Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(17.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Mark(Modifier.size(24.dp),gap=Tint)
                    Text(if(board.plain)"Text only" else "Keep the conversation",Modifier.padding(start=10.dp),fontSize=20.sp,fontFamily=Serif,color=Ink)
                }
                Spacer(Modifier.height(10.dp))
                Minor("Turn off all extras in one tap. Your key, prompt and history stay intact. Switch features back on one at a time.")
                Spacer(Modifier.height(14.dp))
                MainButton("Text only",!board.plain,false){vm.setSwitches(Module.entries.map{it.name}.toSet())}
            }
            Spacer(Modifier.height(16.dp))
            if(meeting.active)Minor("Recording now. Text only or switching off Meetings saves and stops it. Other switches leave the MP3 running. Disabled services stay off for this recording.",color=Clay)
            else Minor("A switch allows a feature. You still decide when to use the microphone or enable automatic letters. Timers may be late if you pause the agenda.")
            Spacer(Modifier.height(8.dp))
            for(m in Module.entries) {
                when(m) {
                    Module.PHOTO -> {Spacer(Modifier.height(19.dp));Label("Conversation")}
                    Module.INPUT -> {Spacer(Modifier.height(19.dp));Label("Voice")}
                    Module.MEETING -> {Spacer(Modifier.height(19.dp));Label("Meeting mode")}
                    Module.SPOKEN_CHECK -> {Spacer(Modifier.height(19.dp));Label("Judgment")}
                    else -> {}
                }
                val enabled=m.name !in board.off
                Row(Modifier.fillMaxWidth().padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f).padding(end=13.dp)){
                        Text(m.title,color=Ink,fontSize=16.sp,fontWeight=FontWeight.Medium)
                        Minor(m.detail)
                        if(enabled) {
                            val status=if(m in meeting.disabled)"Off until the next recording" else vm.latest?.let { board.blockedBy(m,it) }
                            if(status!=null)Minor(status,color=Clay)
                        }
                    }
                    Switch(checked=enabled,onCheckedChange={checked ->
                        vm.setSwitches(if(checked) board.off-m.name else board.off+m.name)
                    },modifier=Modifier.semantics {contentDescription=m.title})
                }
                HorizontalDivider(color=Rule)
            }
            Spacer(Modifier.height(16.dp))
            Minor("With JEV off, hands-free turns and automatic letters skip those checks. Disable wake words or initiative to stop those actions entirely.")
            TextButton(onClick={vm.setSwitches(emptySet())}){Text("Allow all modules")}
            Minor("You can also long-press Tally’s launcher icon and select Text only.")
        }
    }
}
