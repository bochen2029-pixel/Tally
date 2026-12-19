package org.wholemachine.tally

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.graphics.drawable.IconCompat
import kotlinx.serialization.json.*
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.concurrent.thread

// Postmarks (design-checkin §2.5, design-015 #6). Every letter from her arrives the same way, whichever part of the app
// wrote it: one conversation per profile in the shade, under her name, with the opening of each letter, newest last,
// and a Reply box under them. An answer written there goes as an ordinary letter of the owner's while Tally stays
// closed (Feature.sendNow), and her answer comes back into the same conversation.
// Core: no feature's words here. Callers pass the profile and the letter's turn; the words come from the tape when the
// caller doesn't have them. The conversation holds what came since the owner last opened that chat
// (notice/thread/<book>, five lines at most); opening the chat clears it (clearPostmark, Chat.kt). Private: the lock
// screen shows only "A letter from <name>". Silent in quiet hours, as quietly() makes a notice (Quiet.kt). Never posted
// while that chat is on screen. A letter alerts; the conversation posted again after a reply doesn't.

const val POSTMARK_OPENING=300
const val POSTMARK_LINE=120
const val POSTMARK_THREAD=5
const val NOTICE_REPLY_KEY="reply"
const val NOTICE_DRAFTED="Saved as a draft in Tally."
private const val THREAD="notice/thread/"
private const val NOTICE_CHANNEL="letters"
private const val REPLY_ADDRESS="tally-notice://reply/"

// One line of a profile's conversation: the opening of a letter of hers (turn: that letter's), or words the owner wrote
// in the reply box (mine; turn: the letter of hers they answered).
data class NoticeLine(val turn:String,val text:String,val at:Long,val mine:Boolean=false)

// The opening of a letter as the conversation shows it: its paragraphs as single line breaks, cut at a word with an
// ellipsis when it is longer than max. Pure.
fun opening(letter:String,max:Int=POSTMARK_OPENING):String=
    cutAtWord(letter.lines().map{it.trim()}.filter{it.isNotEmpty()}.joinToString("\n"),max)

// The first line of her letter, as the collapsed shade and the notice's text show it, cut the same way. Pure.
fun postmarkLine(letter:String,max:Int=POSTMARK_LINE):String=
    cutAtWord(letter.lineSequence().map{it.trim()}.firstOrNull{it.isNotEmpty()}.orEmpty(),max)

private fun cutAtWord(t:String,max:Int):String{
    if(t.length<=max)return t
    var cut=t.take(max-1)
    if(cut.last().isHighSurrogate())cut=cut.dropLast(1)
    val space=cut.indexOfLast{it.isWhitespace()}
    return (if(space>max/2)cut.take(space) else cut).trimEnd{it.isWhitespace() || it in ",;:"}+"…"
}

// A letter joins the conversation once: postmarked again, its line moves to the end. Five lines stay, newest last.
fun List<NoticeLine>.plusLine(line:NoticeLine,keep:Int=POSTMARK_THREAD):List<NoticeLine> =
    (filterNot{!line.mine && !it.mine && it.turn==line.turn}+line).takeLast(keep)

// The words are kept as the tape keeps them (tapeText). A value that doesn't read is an empty conversation.
fun encodeThread(list:List<NoticeLine>):String=buildJsonArray{
    for(l in list)addJsonObject{
        put("turn",l.turn);put("text",tapeText(l.text));put("at",l.at)
        if(l.mine)put("mine",true)
    }
}.toString()
fun decodeThread(raw:String?):List<NoticeLine> = runCatching{
    if(raw.isNullOrBlank())emptyList() else Json.parseToJsonElement(raw).jsonArray.mapNotNull{v->
        val o=v as? JsonObject ?:return@mapNotNull null
        val text=(o["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if(text.isBlank())null
        else NoticeLine((o["turn"] as? JsonPrimitive)?.contentOrNull.orEmpty(),text,(o["at"] as? JsonPrimitive)?.longOrNull ?:0L,
            (o["mine"] as? JsonPrimitive)?.booleanOrNull==true)
    }
}.getOrDefault(emptyList())

// The Reply intent's data: the profile whose conversation it is, and the letter of hers it answers. Distinct per profile,
// so one profile's conversation never takes over another's Reply.
fun replyAddress(book:String,turn:String)=REPLY_ADDRESS+URLEncoder.encode(book,"UTF-8")+"/"+URLEncoder.encode(turn,"UTF-8")
fun replyTarget(address:String?):Pair<String,String>?{
    val p=address?.takeIf{it.startsWith(REPLY_ADDRESS)}?.removePrefix(REPLY_ADDRESS)?.split('/')?.takeIf{it.size==2} ?:return null
    val book=runCatching{URLDecoder.decode(p[0],"UTF-8")}.getOrNull()?.takeIf{it.isNotBlank()} ?:return null
    return book to runCatching{URLDecoder.decode(p[1],"UTF-8")}.getOrDefault("")
}

fun postmarkId(book:String)=("letters/"+book).hashCode()

// Her letter in the shade. turn: the letter's turn on the tape. name: the profile's display name, letter: the words,
// when the caller has them.
fun postmark(app:TallyApp,book:String,turn:String,name:String?=null,letter:String?=null,now:Long=System.currentTimeMillis()){
    if(app.visibleChat==book)return
    runCatching{
        val m=app.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel(NOTICE_CHANNEL,"Agenda and letters",NotificationManager.IMPORTANCE_DEFAULT))
        if(!m.areNotificationsEnabled())return
        val words=letter?.takeIf{it.isNotBlank()} ?:app.letterWords(book,turn)
        val lines=app.changeThread(book){it.plusLine(NoticeLine(turn,words?.let(::opening) ?:"A new letter is waiting.",now))}
        showPostmark(app,book,name,lines,alert=true)
    }
}

// The owner opened that chat: the conversation in the shade goes, and the next letter starts a new one.
fun clearPostmark(app:TallyApp,book:String){
    runCatching{app.getSystemService(NotificationManager::class.java).cancel(postmarkId(book))}
    thread(name="postmark-clear"){runCatching{app.tape.writableDatabase.execSQL("DELETE FROM local WHERE k=?",arrayOf("option/$THREAD$book"))}}
}

// Something can send an answer from the reply box now (a blank text only asks).
fun canAnswerFromNotice(app:TallyApp,book:String)=Features.on(app).any{runCatching{it.sendNow(app,book,"")}.getOrDefault(false)}

// The words from the reply box. They go as the owner's own letter through the feature that posts letters in the
// background, and the conversation is posted again at once with them as its newest line, which Android needs to end
// the reply's spinner. When nothing can send them, they become that profile's draft, after a blank line if one is there.
fun answerFromNotice(app:TallyApp,book:String,turn:String,words:String,now:Long=System.currentTimeMillis()){
    val text=words.trim()
    var note:String?=null
    if(text.isNotEmpty() && !Features.on(app).any{runCatching{it.sendNow(app,book,text)}.getOrDefault(false)})
        note=if(runCatching{keepAsDraft(app,book,text)}.isSuccess)NOTICE_DRAFTED else "Couldn’t send or save this reply. Open Tally to write it."
    runCatching{
        val lines=if(text.isEmpty())app.changeThread(book){it}
            else app.changeThread(book){it.plusLine(NoticeLine(turn,opening(text),now,mine=true))}
        showPostmark(app,book,null,lines,alert=false,note=note)
    }
}

// The Reply box of a postmark (manifest, not exported).
class NoticeReply:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        val app=context.applicationContext as? TallyApp ?:return
        val (book,turn)=replyTarget(intent.dataString) ?:return
        val words=RemoteInput.getResultsFromIntent(intent)?.getCharSequence(NOTICE_REPLY_KEY)?.toString().orEmpty()
        val done=goAsync()
        thread(name="notice-reply"){try{answerFromNotice(app,book,turn,words)}finally{done.finish()}}
    }
}

// Her words on the tape for this turn: the latest reply or letter of hers, or null.
private fun TallyApp.letterWords(book:String,turn:String):String? = runCatching{
    tape.readableDatabase.rawQuery("SELECT body FROM tape WHERE book=? AND turn_id=? AND voice='agent' AND kind IN ('reply','outreach') "+
        "ORDER BY seq DESC LIMIT 1",arrayOf(book,turn)).use{if(it.moveToFirst())it.getString(0) else null}
}.getOrNull()?.takeIf{it.isNotBlank()}

private fun TallyApp.profileName(book:String):String = runCatching{
    tape.readableDatabase.rawQuery("SELECT v FROM local WHERE k=?",arrayOf("name/$book")).use{if(it.moveToFirst())it.getString(0) else null}
}.getOrNull().orEmpty().trim().ifBlank{"Tally"}

// One change to a profile's conversation, in one transaction, so a letter and a reply arriving together both stay.
private fun TallyApp.changeThread(book:String,change:(List<NoticeLine>)->List<NoticeLine>):List<NoticeLine>{
    val db=tape.writableDatabase
    db.beginTransaction()
    try{
        val before=decodeThread(tape.setting(THREAD+book))
        val next=change(before)
        if(next!=before)tape.configure(THREAD+book,encodeThread(next))
        db.setTransactionSuccessful()
        return next
    }finally{db.endTransaction()}
}

private fun keepAsDraft(app:TallyApp,book:String,text:String){
    val db=app.tape.writableDatabase
    db.beginTransaction()
    try{
        val old=db.rawQuery("SELECT v FROM local WHERE k=?",arrayOf("draft/$book")).use{if(it.moveToFirst())it.getString(0) else null}.orEmpty()
        app.tape.putDraft(book,if(old.isBlank())text else old.trimEnd()+"\n\n"+text)
        db.setTransactionSuccessful()
    }finally{db.endTransaction()}
    app.changed()
}

private fun showPostmark(app:TallyApp,book:String,name:String?,lines:List<NoticeLine>,alert:Boolean,note:String?=null){
    if(lines.isEmpty())return
    val m=app.getSystemService(NotificationManager::class.java)
    val id=postmarkId(book)
    val who=name?.trim()?.takeIf{it.isNotEmpty()} ?:app.profileName(book)
    val her=Person.Builder().setName(who).setKey("tally/$book").setIcon(IconCompat.createWithResource(app,R.mipmap.ic_launcher)).build()
    val style=NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
    for(l in lines)style.addMessage(NotificationCompat.MessagingStyle.Message(l.text,l.at,if(l.mine)null else her))
    val open=Intent(app,MainActivity::class.java).putExtra(OPEN_BOOK,book)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    val tap=PendingIntent.getActivity(app,id,open,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    val title="A letter from $who"
    val public=NotificationCompat.Builder(app,NOTICE_CHANNEL).setSmallIcon(R.drawable.notification).setContentTitle(title).build()
    val hers=lines.lastOrNull{!it.mine}
    val n=NotificationCompat.Builder(app,NOTICE_CHANNEL).setSmallIcon(R.drawable.notification)
        .setContentTitle(title).setContentText(postmarkLine(hers?.text ?:lines.last().text))
        .setStyle(style).setCategory(NotificationCompat.CATEGORY_MESSAGE).setWhen(lines.last().at).setShowWhen(true)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(public)
        .setAutoCancel(true).setContentIntent(tap).setOnlyAlertOnce(!alert)
        .setSilent(!Unattended.mayNotify(app)).setAllowSystemGeneratedContextualActions(false)
    if(note!=null)n.setSubText(note)
    if(hers!=null && canAnswerFromNotice(app,book)){
        val input=RemoteInput.Builder(NOTICE_REPLY_KEY).setLabel("Write back to $who").build()
        val reply=Intent(app,NoticeReply::class.java).setData(Uri.parse(replyAddress(book,hers.turn)))
        // Mutable: Android writes the reply into it (RemoteInput, Android 12 and later). Explicit, to this app's receiver.
        val send=PendingIntent.getBroadcast(app,id,reply,PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        n.addAction(NotificationCompat.Action.Builder(IconCompat.createWithResource(app,R.drawable.notification),"Reply",send)
            .addRemoteInput(input).setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false).setAllowGeneratedReplies(false).build())
    }
    m.notify(id,n.build())
}
