package org.wholemachine.tally

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

// A bound volume is chosen and set on the phone. None of this reaches a service.
enum class VolumeRange(val title:String){ ALL("All"), YEAR("This year"), RECENT("Last 30 days"), SINCE("From a date") }
enum class VolumePaper(val title:String,val width:Int,val height:Int,val measure:String){
    A5("A5",420,595,"148 × 210 mm"), HALF_LETTER("Half letter",396,612,"5.5 × 8.5 in")
}
// foreword: Tally's kept foreword, printed after the title page (VolumeForeword.kt). dedication: the owner's one line.
// plates: the pictures features add among the letters (Feature.plates), in the PDF only.
data class VolumeOptions(val range:VolumeRange=VolumeRange.ALL,val sinceDay:Long=0L,val paper:VolumePaper=VolumePaper.A5,
                         val photos:Boolean=true,val excluded:Boolean=false,val chapters:List<Chapter> = emptyList(),
                         val foreword:VolumeForeword?=null,val dedication:String="",val plates:Boolean=true)

internal val volumeDay:DateTimeFormatter=DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy",Locale.US)
internal val volumeClock:DateTimeFormatter=DateTimeFormatter.ofPattern("h:mm a",Locale.US)
internal val volumeDate:DateTimeFormatter=DateTimeFormatter.ofPattern("MMMM d, yyyy",Locale.US)
internal val volumeMonth:DateTimeFormatter=DateTimeFormatter.ofPattern("MMMM yyyy",Locale.US)
private val volumeMonthDay=DateTimeFormatter.ofPattern("MMMM d",Locale.US)

// A letter keeps the local clock it was saved under, as its postmark does.
fun Exchange.volumeTime(zone:ZoneId=ZoneId.systemDefault()):ZonedDateTime? {
    if(posted<=0L)return null
    val own=offset?.let{runCatching{ZoneOffset.of(it)}.getOrNull()}
    return Instant.ofEpochMilli(posted).atZone(own ?: zone)
}

// Completed letters only. Waiting, unanswered, failed and set-aside turns stay out,
// and so do exchanges marked Exclude in Memory unless the writer asks for them.
fun LetterBook.volumeLetters(o:VolumeOptions,now:Long=System.currentTimeMillis(),zone:ZoneId=ZoneId.systemDefault()):List<Exchange> {
    val from=if(o.range==VolumeRange.RECENT)now-30L*86_400_000L else Long.MIN_VALUE
    // This year and From a date go by the day a letter is dated on its own clock, the day its heading prints.
    val first=when(o.range){
        VolumeRange.YEAR -> Instant.ofEpochMilli(now).atZone(zone).toLocalDate().withDayOfYear(1)
        VolumeRange.SINCE -> LocalDate.ofEpochDay(o.sinceDay)
        else -> null
    }
    return letters.filter{ it.answer!=null && !it.abandoned && it.posted>=from &&
        (first==null || it.volumeTime(zone)?.toLocalDate()?.let{day->day>=first}==true) &&
        (o.excluded || memory.marks[it.id]!=Marking.EXCLUDE) }
}

// The parts of a book: its chapters (ChapterText.kt) among the letters it prints, when the owner chose them. The one line
// that names them, for the PDF, the Markdown and the foreword's facts.
fun volumeParts(book:LetterBook,o:VolumeOptions,letters:List<Exchange>,zone:ZoneId=ZoneId.systemDefault())=chapterSpans(book.letters,o.chapters,letters,zone)

// Both sides count: your letter and its reply, or one unprompted letter.
fun volumeCount(letters:List<Exchange>)=letters.count{it.outgoing}+2*letters.count{!it.outgoing}
fun volumeLettersLabel(n:Int)=if(n==1)"1 letter" else "$n letters"
fun volumePagesLabel(n:Int)=if(n==1)"1 page" else "$n pages"

fun volumeSpan(letters:List<Exchange>,zone:ZoneId=ZoneId.systemDefault()):String {
    val days=letters.mapNotNull{it.volumeTime(zone)?.toLocalDate()}
    val a=days.minOrNull() ?:return ""
    val b=days.max()
    return when {
        a==b -> a.format(volumeDate)
        a.year==b.year && a.month==b.month -> a.format(volumeMonthDay)+"–"+b.dayOfMonth+", "+b.year
        a.year==b.year -> a.format(volumeMonthDay)+" – "+b.format(volumeDate)
        else -> a.format(volumeDate)+" – "+b.format(volumeDate)
    }
}

// Tally-<name>-<date>, without the stutter of an unnamed profile.
fun volumeFileName(name:String,now:Long,zone:ZoneId=ZoneId.systemDefault()):String {
    val date=Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString()
    val safe=name.replace(Regex("""[^\p{L}\p{N} _-]"""),"").trim().replace(Regex("""\s+"""),"-").take(36)
    return if(safe.isEmpty() || safe.equals("Tally",true)) "Tally-$date" else "Tally-$safe-$date"
}

internal fun volumeText(s:String)=s.replace("\r\n","\n").replace('\r','\n').replace(Regex("\n{3,}"),"\n\n").trimStart('\n').trimEnd()

// A letter's lines in Markdown read as they do in chat: every line break is kept, and a mark that would
// start a heading, a quote or a code block, or make a heading of the line above, is escaped.
private val markdownOpening=Regex("""^( {0,3})(#{1,6}(?=[ \t]|$)|>|`{3,}|~{3,}|=+[ \t]*$|-+[ \t]*$)""")
internal fun volumeMarkdownLines(text:String):List<String> {
    val lines=text.split('\n')
    return lines.mapIndexed{i,line->
        val kept=markdownOpening.replace(line){m->
            val (indent,mark)=m.destructured
            indent+if(mark[0]=='`' || mark[0]=='~')mark.map{"\\$it"}.joinToString("") else "\\"+mark
        }
        if(line.isNotBlank() && lines.getOrNull(i+1)?.isNotBlank()==true)"$kept  " else kept
    }
}

// The same letters as the PDF, as plain Markdown. Replies read as they do in chat.
fun writeVolumeMarkdown(book:LetterBook,o:VolumeOptions,version:String,now:Long,out:Appendable,zone:ZoneId=ZoneId.systemDefault()){
    val letters=book.volumeLetters(o,now,zone)
    val name=book.displayName
    out.append("# ").append(name).append("\n\n*A correspondence*\n\n")
    if(letters.isNotEmpty())out.append(volumeSpan(letters,zone)).append(" · ")
    out.append(volumeLettersLabel(volumeCount(letters))).append("\n\n---\n")
    // Before the letters, as in the PDF: the owner's dedication, then Tally's foreword, signed. Each closes with a rule.
    volumeDedication(o.dedication).takeIf{it.isNotEmpty()}?.let{out.append("\n*").append(it.replace("*","\\*")).append("*\n\n---\n")}
    o.foreword?.let{f->
        out.append("\n## Foreword\n\n").append(volumeMarkdownLines(book.replies.forReader(volumeText(f.text))).joinToString("\n"))
        out.append("\n\n*").append(name).append(f.day(zone).let{if(it.isEmpty())"" else " · $it"}).append("*\n\n---\n")
    }
    var day:LocalDate?=null
    // Chapters (ChapterText.kt): a heading above each chapter's first letter, and the days one level down.
    val parts=volumeParts(book,o,letters,zone).associateBy{it.first.id}
    for(e in letters){
        val at=e.volumeTime(zone)
        val part=parts[e.id]
        if(part!=null){
            out.append("\n## ").append(part.title).append('\n')
            if(part.chapter.note.isNotEmpty())out.append("\n*").append(part.chapter.note.replace("*","\\*")).append("*\n")
        }
        if(at!=null && (part!=null || at.toLocalDate()!=day)){
            day=at.toLocalDate()
            out.append(if(parts.isEmpty())"\n## " else "\n### ").append(at.format(volumeDay)).append('\n')
        }
        if(!e.outgoing){
            val words=volumeText(e.user)
            val lines=buildList{
                if(e.photo!=null)add("(Photo)")
                if(e.photo!=null && words.isNotEmpty())add("")
                if(words.isNotEmpty())addAll(volumeMarkdownLines(words))
                if(e.enclosure.isNotEmpty()){if(isNotEmpty())add("");add(enclosureLine(e.enclosure))}
            }
            out.append('\n')
            for(line in lines)out.append(if(line.isBlank())">" else "> $line").append('\n')
        }
        out.append("\n**").append(name).append("**")
        if(at!=null)out.append(" · ").append(at.format(volumeClock))
        if(e.outgoing)out.append(" · ").append(Features.mark(e)?.label ?:"Revisited")
        out.append("\n\n").append(volumeMarkdownLines(book.replies.forReader(volumeText(e.answer.orEmpty()))).joinToString("\n")).append('\n')
    }
    out.append("\n---\n\n*").append(volumeColophon(version,now,letters,zone)).append("*\n")
}

fun volumeColophon(version:String,now:Long,letters:List<Exchange>,zone:ZoneId=ZoneId.systemDefault(),pages:Int?=null):String =
    "Made on this phone with Tally"+(if(version.isBlank())"" else " $version")+" on "+
        Instant.ofEpochMilli(now).atZone(zone).format(volumeDate)+". "+volumeLettersLabel(volumeCount(letters))+
        (if(pages==null)"" else ", "+volumePagesLabel(pages))+"."
