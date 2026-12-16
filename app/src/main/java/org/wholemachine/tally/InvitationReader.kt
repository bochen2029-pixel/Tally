package org.wholemachine.tally

import android.content.Context
import java.util.concurrent.TimeUnit

fun Context.meetingPrefs()=getSharedPreferences("meeting-preferences",Context.MODE_PRIVATE)
fun Context.meetingDefaults(id:String)=MeetingDefaults.read(meetingPrefs().getString(id,null))
fun TallyApp.briefsArmed(id:String)=allows(Module.INVITES) && meetingDefaults(id).listen
fun TallyApp.cameraArmed(id:String)=allows(Module.CAMERA) && photoPrefs().getBoolean("listen/"+id,false)

class InvitationReader(private val app:TallyApp){
    private val api=Transport(app.client.newBuilder().callTimeout(10,TimeUnit.SECONDS).build())
    fun stop()=api.stop()
    fun parse(words:String,prior:String?=null):Invitation?{
        val edit=prior!=null
        if(words.isBlank() || words.length>2500 || (!edit && invitationBlocked(words)))return null
        if(!app.allows(Module.INVITES))return null
        val local=localInvitation(words,edit)
        val key=runCatching{app.tape.account()}.getOrNull() ?:return local
        return try{
            val raw=api.receive(invitationFrame(words,prior),key){}
            if(!app.allows(Module.INVITES) || api.stopped)null
            else readInvitation(raw,words,edit)
        }catch(_:Exception){
            if(api.stopped || !app.allows(Module.INVITES))null else local
        }
    }
}

fun invitationBrief(app:TallyApp,id:String,seed:String,invite:Invitation?,judge:Boolean):Brief{
    val defaults=app.meetingDefaults(id)
    val p=defaults.resolve(invite ?:Invitation("",""))
    val mode=when{
        invite==null->MeetingMode.AUDIO
        p.role==Participation.LISTEN->MeetingMode.CAPTIONS
        else->MeetingMode.CUES
    }
    return Brief("","",invite?.focus?:seed,"",mode,judge,plan=p)
}
