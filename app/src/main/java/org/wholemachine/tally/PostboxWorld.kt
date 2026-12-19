package org.wholemachine.tally

import java.time.ZoneId

// Post it later in Tally's world (World.kt, design-014 §3.5). LETTER: a posted letter says when the writer wrote it and
// when they set it to post, from the receipt PostStore.post writes with it, or that they wrote it in the reply box of
// her notification without opening Tally (a letter from a postmark, Notices.kt). NOW: the letters still waiting in this
// profile's outbox, by their times only, never their text. One more than three days late no longer posts by itself
// (it waits for Post now or Edit), so it isn't mentioned. Reads only: nothing here writes, preview or not.

// posted/<turn> (option/posted/<turn> in the local key/values): when the letter was written and when it was set to
// post, "created|due". PostStore.post writes it in the transaction that puts the letter on the tape. A letter from a
// notification's reply box was never set to post: "created|due|box", which readPostedReceipt doesn't read.
const val POSTED_RECEIPT="posted/"
fun postedReceipt(w:Waiting)=w.created.toString()+"|"+w.due+(if(w.box)"|box" else "")
fun fromReplyBox(v:String?)=v?.split('|')?.let{it.size==3 && it[2]=="box"}==true
// When it was written (0: not known, a letter from before 0.13) and when it was set to post, or null.
fun readPostedReceipt(v:String?):Pair<Long,Long>?{
    val p=v?.split('|')?.takeIf{it.size==2} ?:return null
    val due=p[1].toLongOrNull()?.takeIf{it>0L} ?:return null
    return (p[0].toLongOrNull()?.coerceAtLeast(0L) ?:0L) to due
}

fun postboxWorld(ctx:WorldContext):List<WorldLine>{
    val raw=runCatching{ctx.app.tape.setting(POSTED_RECEIPT+ctx.turn)}.getOrNull()
    val waiting=runCatching{PostStore(ctx.app).list(ctx.book.id)}.getOrDefault(emptyList())
    return postboxLines(readPostedReceipt(raw),waiting,ctx.turn,ctx.now,ctx.told,ctx.zone,box=fromReplyBox(raw))
}

// Her answer to a letter from the reply box explains a short letter (design-checkin, owner question 7).
const val REPLY_BOX_LINE="The writer wrote this in the reply box of your notification, without opening Tally."

private val moreLetters=listOf("one","two","three","four","five","six","seven","eight","nine","ten","eleven")
// "today at 9 AM" stays as it is; a weekday or a date takes "on": "on Saturday at 6 PM".
private fun postedOn(w:String)=if(w.firstOrNull()?.isUpperCase()==true)"on $w" else w

// receipt: this letter's posted/<turn>, or null when it wasn't posted later. waiting: this profile's outbox. turn: the
// letter the note goes with, never counted as waiting. box: the letter came from a notification's reply box.
fun postboxLines(receipt:Pair<Long,Long>?,waiting:List<Waiting>,turn:String,now:Long,told:Long,zone:ZoneId,box:Boolean=false):List<WorldLine> = buildList{
    if(box)add(WorldLine(Tier.LETTER,REPLY_BOX_LINE))
    else if(receipt!=null){
        val (written,due)=receipt
        // Posted the same day: "at 7:30 AM", as the writer would say it.
        val set="set it to post "+postedOn(worldWhen(due,now,zone).removePrefix("today "))
        add(WorldLine(Tier.LETTER,if(written>0L)"The writer wrote it ${postedOn(worldWhen(written,now,zone))} and $set." else "The writer $set."))
    }
    val next=waiting.filter{it.id!=turn && !it.tooLate(now)}.inPostOrder()
    val first=next.firstOrNull() ?:return@buildList
    val more=next.size-1
    // Its time has come, but it waits for this exchange to end (or for the one being posted now).
    val time=if(first.due>now)"is set to post "+postedOn(worldWhen(first.due,now,zone)) else "is waiting to be posted after this one"
    val rest=if(more>0)", and "+moreLetters.getOrElse(more-1){more.toString()}+" more after it" else ""
    add(WorldLine(Tier.NOW,"Another letter from the writer $time$rest. You'll read ${if(more>0)"them" else "it"} then."))
}
