package org.wholemachine.tally

import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Chapters in Tally's world (design-014 §3.5). Ambient, while the correspondence has chapters: the one this letter
// falls in, by its title as chat shows it and the day of its first letter. A new letter joins the chapter that opens
// last; while that one has no letter in view yet (its letters excluded in Memory), nothing is said. Reads only.
fun chaptersWorld(ctx:WorldContext):List<WorldLine> =
    runCatching{chaptersLines(ctx.book,ChapterStore(ctx.app.tape).list(ctx.book.id),ctx.now,ctx.zone)}.getOrDefault(emptyList())

private val chapterSince=DateTimeFormatter.ofPattern("MMMM d",Locale.US)
private val chapterSinceYear=DateTimeFormatter.ofPattern("MMMM d, yyyy",Locale.US)

fun chaptersLines(book:LetterBook,chapters:List<Chapter>,now:Long,zone:ZoneId):List<WorldLine>{
    val span=chapterSpans(book.letters,chapters,book.chapterLetters(),zone).lastOrNull() ?:return emptyList()
    val place=HashMap<String,Int>(book.letters.size*2)
    book.letters.forEachIndexed{i,e->place[e.id]=i}
    if(chapters.filter{it.start in place}.maxByOrNull{place.getValue(it.start)}?.start!=span.chapter.start)return emptyList()
    // On the reader's calendar (worldMoment, worldDay): hers in a profile of another time.
    val year=worldMoment(now,zone).year
    val since=span.from?.let{worldDay(it,zone)}?.let{", since "+it.format(if(it.year==year)chapterSince else chapterSinceYear)}.orEmpty()
    return listOf(WorldLine(Tier.AMBIENT,"This part of your correspondence is the chapter "+worldQuote(span.title)+since+"."))
}
