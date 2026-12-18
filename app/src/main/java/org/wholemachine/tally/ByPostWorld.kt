package org.wholemachine.tally

import java.time.ZoneId

// Letters by post in Tally's world (World.kt, design-014 §3.5). LETTER: this is a letter she chose to take her time
// over, answered now by post or because the writer asked for the reply now (Answer now); or this letter carries such a
// letter along, because the writer wrote again before her reply by post went (LetterBook.carrier, as the chat line
// "Went with your next letter" says it). Its time is when the letter came (its timing decision). A wait or a quiet
// choice isn't by post and says nothing here. Reads only.

fun byPostWorld(ctx:WorldContext):List<WorldLine>{
    val e=ctx.letter ?:return emptyList()
    return byPostLines(e.pause,carriedByPost(ctx.book,e.id),ctx.now,ctx.told,ctx.zone)
}

// When a letter by post that rides along with the letter turn came, or null: one she chose to take her time over, left
// unanswered when the writer wrote again, that this letter's request carries (the rule of inSequence). A letter not yet
// on the tape (hands-free, or the next one in View context) is already last in ctx.book (World.kt, LetterBook.around).
fun carriedByPost(book:LetterBook,turn:String):Long? = book.letters.firstOrNull{
    it.id!=turn && it.unanswered && it.pause?.move==Move.LATER && book.carrier(it.id)?.id==turn
}?.pause?.at

// pause: this letter's own timing decision, if any. carried: when a letter by post that rides along with it came.
fun byPostLines(pause:Pause?,carried:Long?,now:Long,told:Long,zone:ZoneId):List<WorldLine> = buildList{
    fun came(t:Long)=worldWhen(t,now,zone).let{if(it.firstOrNull()?.isUpperCase()==true)"on $it" else it}
    if(pause!=null && pause.move==Move.LATER && pause.claimed){
        val why=if(pause.state==PauseState.AUTOMATIC)"this is your reply by post" else "the writer asked for your reply now"
        add(WorldLine(Tier.LETTER,"You chose to take your time over it. It came ${came(pause.at)}, and $why."))
    }
    if(carried!=null)add(WorldLine(Tier.LETTER,"It carries the letter that came ${came(carried)}, which you chose to take your "+
        "time over: the writer wrote again before your reply by post."))
}
