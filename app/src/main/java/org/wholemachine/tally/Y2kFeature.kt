package org.wholemachine.tally

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val ERA_PREFIX="y2k/"
private val epoch=LocalDateTime.of(1999,12,31,12,0)
private val last=LocalDateTime.of(2000,12,31,23,59,59)
private val heading=DateTimeFormatter.ofPattern("EEEE, MMMM d, uuuu",Locale.US)

// Virtual time runs from noon on New Year's Eve independently of phone time zone.
// An out-of-range restored timestamp cannot advance the calendar beyond 2000.
internal fun y2kMoment(start:Long,now:Long):LocalDateTime {
    val elapsed=Duration.between(Instant.ofEpochMilli(start),Instant.ofEpochMilli(now)).seconds
    return epoch.plusSeconds(elapsed.coerceIn(0L,Duration.between(epoch,last).seconds))
}

internal fun y2kVoice(prompt:String):String = prompt
    .replace("This phone keeps the record and calls a remote language model for each turn. ","")
    .replace("the words they write or dictate, and any picture they share with you now.","and the words they write.")
    .replace("The app can give you a later turn to revisit something. Between calls you have no running awareness. A scheduled return is an opportunity to take a second look. ","")
    .replace(" A reminder is booked only when the app records it. Let the agenda confirm it.","")
    .replace("You are an AI. You get the portion of your history supplied to you, and the words they write. Your history starts here. ","")
    .replace("You are an AI. Your history starts here. ","")

// Keep the whole saved voice, including any edits. Anchor only Tally's own
// built-in persona. A custom correspondent should never be renamed.
internal fun y2kSystem(prompt:String, date:String):String {
    val voice=y2kVoice(prompt)
    val tally=voice.startsWith("You are Tally. This is one long correspondence,")
    val identity=if(tally)"Your name is Tally. You are writing to a friend. Write back in your own voice, with your particular tastes, dry humor and affection. Skip formal greetings and offers of assistance. Your name is Tally." else ""
    return listOf("Today's date is "+date+".",
        voice,
        identity).filter{it.isNotBlank()}.joinToString("\n\n")
}

private class Y2kEra(private val app:TallyApp, private val start:Long):Era {
    override val route=ModelRoute(ModelHost.RELIC)
    override val missing get()=if(app.allows(Module.Y2K))"Enter a General Reasoning key in Settings." else "Turn on Y2K correspondences in Circuit breakers."
    override val sources="Web of 1999"
    override val account:ChatAccount? by lazy {
        if(!app.allows(Module.Y2K))null else
            runCatching{app.tape.serviceKey("gr")}.getOrNull()?.takeIf(::validKey)?.let{ChatAccount(route,it)}
    }
    override fun lived(t:ZonedDateTime):ZonedDateTime =
        y2kMoment(start,t.toInstant().toEpochMilli()).atZone(ZoneOffset.UTC)
    override fun forWriter(frame:Frame):Frame {
        val date=heading.format(y2kMoment(start,System.currentTimeMillis()))
        return frame.copy(prompt=y2kSystem(frame.prompt,date),world=null,jpeg=null,
            webInstruction="",archiveNote="",recordingRefs="",dateline="")
    }
    override fun write(api:Transport,frame:Frame,emit:(String)->Unit):Written {
        val primary=account ?:throw RequestIssue(missing)
        return relicLetter(api,RelicKeys(primary.key),forWriter(frame),emit)
    }
}

object Y2kFeature:Feature {
    override val id="y2k"
    override val breaker=Module.Y2K
    override fun era(app:TallyApp,book:String):Era? {
        val value=app.tape.setting(ERA_PREFIX+book) ?:return null
        return Y2kEra(app,value.toLongOrNull() ?:System.currentTimeMillis())
    }
    fun way(vm:HomeModel)=NewWay(id,problem={
        when {
            !vm.app.allows(breaker)->"Enable Y2K correspondences in Circuit breakers first."
            vm.grInput.isNotBlank() && (!validKey(vm.grInput.trim()) || !vm.grInput.trim().startsWith("or_"))->"Paste only the General Reasoning key."
            else->null
        }
    },ready={app->
        val input=vm.grInput.trim()
        if(input.isNotBlank())app.tape.setServiceKey("gr",input)
        else if(vm.clearGr)app.tape.setServiceKey("gr","")
        if(!vm.clearGr && runCatching{app.tape.serviceKey("gr")}.getOrNull().isNullOrBlank())
            throw RequestIssue("Enter your General Reasoning key.")
    }){book,now->mapOf(ERA_PREFIX+book to now.toString())}

    @Composable override fun NewBookRows(vm:HomeModel){
        val selected=vm.newWay?.by==id
        ChoiceRow("Y2K mode","Start a fresh chat with Tally on December 31, 1999. This choice stays with the conversation.",selected,!vm.busy){
            vm.chooseEra(it)
        }
    }
    @Composable override fun LibraryRows(vm:HomeModel){
        ChoiceRow("Y2K for new chats","Existing letters stay where they are.",vm.defaultEra,!vm.busy){vm.preferEra(it)}
    }
}

@Composable fun Y2kKey(vm:HomeModel){
    val saved=remember(vm.latest,vm.page){!vm.app.tape.setting("gr").isNullOrBlank()}
    Minor("Relic · Text chat and the web of 1999",color=Leaf)
    Spacer(Modifier.height(7.dp))
    Minor(when{
        vm.clearGr->"Save to remove your key from all Y2K chats. Your letters will stay on this phone."
        saved->"Using your saved General Reasoning key for Y2K chats."
        else->"Bring your General Reasoning key from platform.gr.inc. Relic and BackSearch use the same key and may incur charges."
    })
    Spacer(Modifier.height(6.dp))
    OutlinedTextField(vm.grInput,{vm.grInput=it.trim();vm.clearGr=false},
        label={Text(if(saved && !vm.clearGr)"Replace key · optional" else "General Reasoning key")},
        singleLine=true,enabled=!vm.busy,colors=lineColors(),shape=fieldShape,
        visualTransformation=PasswordVisualTransformation(),
        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,autoCorrectEnabled=false),
        modifier=Modifier.fillMaxWidth().testTag("grKey"))
    if(saved && vm.page==Page.SETTINGS)TextButton(enabled=!vm.busy,onClick={vm.grInput="";vm.clearGr=!vm.clearGr}){
        Text(if(vm.clearGr)"Keep saved key" else "Remove General Reasoning key")
    }
}
