package org.wholemachine.tally

import java.time.ZoneId

// Check-ins in Tally's world (World.kt, design-checkin §2.6), on by default. Her unanswered check-in reaches her next
// request glued, undated, to her earlier reply (Frame.messages), so this line tells her it was a letter of its own, when,
// and that it hasn't been answered. In her words they are letters, not check-ins. Reads only; never on the tape.
// NOW, for a letter of hers (Write first: no letter of the owner's): the check-ins at the tail of the tape.
// LETTER, for the owner's letter: the first since check-ins of hers, named once (the next one follows her reply).

fun checkinWorld(ctx:WorldContext)=checkinLines(ctx.book.letters,ctx.letter,ctx.now,ctx.zone)

// letters: the profile's, with the owner's letter last when there is one (WorldContext's book). letter: the owner's
// letter this note goes with, or null for a letter of hers.
fun checkinLines(letters:List<Exchange>,letter:Exchange?,now:Long,zone:ZoneId=ZoneId.systemDefault()):List<WorldLine>{
    if(letter==null || letter.outgoing)return checkinWaiting(letters,now,zone)
    return checkinAnswered(letters.takeWhile{it.id!=letter.id},now,zone)
}

// Her check-ins among the letters of hers at the tail, oldest first.
private fun checkinTail(letters:List<Exchange>)=letters.takeLastWhile{it.outgoing}.filter{isCheckin(it.id) && it.posted>0L}

// "yesterday at 3:12 PM", "on Saturday at 6 PM"; joined as "A, B and C".
private fun checkinTimes(letters:List<Exchange>,now:Long,zone:ZoneId):String{
    val times=letters.map{e->worldWhen(e.posted,now,zone).let{if(it.firstOrNull()?.isUpperCase()==true)"on $it" else it}}
    return if(times.size<2)times.joinToString("") else times.dropLast(1).joinToString(", ")+" and "+times.last()
}

// "You wrote to them yesterday at 3:12 PM, unprompted, and they haven't answered yet."
fun checkinWaiting(letters:List<Exchange>,now:Long,zone:ZoneId=ZoneId.systemDefault()):List<WorldLine>{
    val tail=checkinTail(letters)
    if(tail.isEmpty())return emptyList()
    return listOf(WorldLine(Tier.NOW,"You wrote to them "+checkinTimes(tail,now,zone)+", unprompted, and they haven't answered yet."))
}

// before: the letters before the owner's. "This is their first letter since you wrote to them today at 3:12 PM."
fun checkinAnswered(before:List<Exchange>,now:Long,zone:ZoneId=ZoneId.systemDefault()):List<WorldLine>{
    val tail=checkinTail(before)
    if(tail.isEmpty())return emptyList()
    return listOf(WorldLine(Tier.LETTER,"This is their first letter since you wrote to them "+checkinTimes(tail,now,zone)+"."))
}
