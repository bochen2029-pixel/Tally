package org.wholemachine.tally

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Correspondence Go in the bound volume (design-015 #4, its stretch): each finished game's last position as a plate, drawn
// as Tally is shown the board (GoSight.kt), after the first letter at or after the game's end and captioned with its
// result. The book asks every feature that is on through Feature.plates, so a book made without Go prints none.

private val goPlateDay=DateTimeFormatter.ofPattern("MMMM d, yyyy",Locale.US)
private val goDecided=Regex("""[BW]\+.+""")

// A game ends with its last stone, or when the 72 hours of a move ran out, as Year in letters counts it.
fun goEnded(g:GoGame):Long=if(g.result.endsWith("+T"))g.deadline else maxOf(g.since,g.created,g.moves.lastOrNull()?.at ?:0L)

// The letter a game's plate follows: the first completed letter of the correspondence (all) at or after the game's end,
// when the book prints that letter. A game that ended after the last letter waits for a later book.
fun goPlateAfter(all:List<Exchange>,printed:Set<String>,end:Long):String? =
    all.firstOrNull{it.answer!=null && !it.abandoned && it.posted>=end}?.id?.takeIf{it in printed}

// "Correspondence Go · 9 × 9 · You won by resignation · December 3, 2026". name: Tally's name in this profile.
fun goPlateCaption(g:GoGame,name:String,zone:ZoneId=ZoneId.systemDefault()):String{
    val how=when{
        g.result.endsWith("+R")->"by resignation"
        g.result.endsWith("+T")->"on time"
        else->"by "+g.result.substringAfter('+')+" points"
    }
    return "Correspondence Go · "+g.n+" × "+g.n+" · "+(if(g.result.firstOrNull()==g.human)"You" else name)+" won "+how+" · "+
        Instant.ofEpochMilli(goEnded(g)).atZone(zone).toLocalDate().format(goPlateDay)
}

// The plates of a book: its finished games (not imported ones), in the order they ended. A picture is drawn only when the
// book is set, at the size it prints.
fun TallyApp.goPlates(book:LetterBook,letters:List<Exchange>):List<VolumePlate>{
    if(!allows(Module.GO) || letters.isEmpty())return emptyList()
    val printed=letters.mapTo(hashSetOf()){it.id}
    return go.games(book.id).filter{it.phase==GoPhase.FINISHED && goDecided.matches(it.result) && it.moves.isNotEmpty()}
        .sortedBy{goEnded(it)}.mapNotNull{g->
            goPlateAfter(book.letters,printed,goEnded(g))?.let{after->VolumePlate(after,goPlateCaption(g,book.displayName)){px->goPlateJpeg(g,px)}}
        }
}
private fun goPlateJpeg(g:GoGame,px:Int):ByteArray{
    val bmp=boardPicture(g.grid,g.moves.lastOrNull()?.point ?:PASS,px.coerceIn(240,1200))
    try{
        val out=ByteArrayOutputStream()
        check(bmp.compress(Bitmap.CompressFormat.JPEG,88,out))
        return out.toByteArray()
    }finally{bmp.recycle()}
}
