package org.wholemachine.tally

import java.util.Locale
import kotlin.math.*

// Match one final hands-free command. Partial ASR, model replies and meetings
// never pass through this parser. A plain photo has no lookup target.
data class PhotoOrder(val subject:String="")
private val takePhoto=Regex("""(?i)^(?:(?:hey|hi|hello)\s+(?:tally|tali|tallye|talley|tallie|tyler)[\s,.!?]+)?(?:please[,\s]+)?(?:(?:can|could|would|will) you )?(?:please )?(?:(?:take|snap|capture|shoot)(?: me)? (?:a |one |the )?(?:picture|photo|pic|photograph|snapshot|shot)(?: of (.+))?|photograph (.+))$""")
private val unsafePhrase=Regex("""(?i)\b(?:not|don['’]?t|never|cancel|actually|instead|or|and|then|if|unless|except|stop|without|wait|send|share|post|upload|later|tomorrow|please|secretly)\b""")
fun photoOrder(text:String):PhotoOrder? {
    if(text.length>240)return null
    val clean=text.trim().replace(Regex("""\s+""")," ").trimEnd('.','!','?')
        .replace(Regex("(?i),? please$"),"").trim()
    val m=takePhoto.matchEntire(clean) ?:return null
    val named=m.groupValues[1].ifEmpty{m.groupValues[2]}.trim()
    if(named.isEmpty())return PhotoOrder()
    val subject=named.replace(Regex("""(?i)^(?:a|an|the)\s+"""),"").trim()
    if(subject.length !in 1..100 || !subject.any(Char::isLetterOrDigit) ||
        unsafePhrase.containsMatchIn(subject) || subject.any{!it.isLetterOrDigit() && it !in " -'’"} ||
        subject.lowercase(Locale.ROOT) in setOf("a","an","the","of","no","me","myself"))return null
    return PhotoOrder(subject)
}

// The open-chat listener only waits for a wake phrase. Until it hears one the microphone is not
// busy: typing, Memory and a reply that comes due go on as they do without it.
fun VoiceState.busy()=mode.isNotEmpty() &&
    !(mode==VoiceService.PHOTOS && (status.startsWith("Hey Tally") || status=="Starting…"))

// Opening the camera stops a short wait. A letter by post stays planned: a picture is not a new letter.
fun LetterBook.cameraHoldsReturn()=resting?.pause?.let{it.live && it.move!=Move.LATER}==true

data class FocusCrop(val left:Int,val top:Int,val width:Int,val height:Int,val zoom:Float)

// Calculate in upright image pixels. Fit the subject, including near an edge.
// The smaller the detection, the more context we retain. Never upscale beyond
// 1.6 output pixels per source pixel, except for a modest 1.4× on small files.
fun closeUp(r:Region,iw:Int,ih:Int,vw:Int,vh:Int):FocusCrop {
    require(iw>0 && ih>0 && vw>0 && vh>0)
    require(r.valid())
    val w=(r.right-r.x)*iw
    val h=(r.bottom-r.y)*ih
    val fit=min(vw.toFloat()/iw,vh.toFloat()/ih)
    val size=sqrt((r.right-r.x)*(r.bottom-r.y))
    val maxZoom=1.75f+2.25f*((size-.035f)/.16f).coerceIn(0f,1f)
    val scale=minOf(vw/(w*1.24f),vh/(h*1.24f),fit*maxZoom,max(1.6f,fit*1.4f)).coerceAtLeast(fit)
    val width=ceil(vw/scale).toInt().coerceIn(1,iw)
    val height=ceil(vh/scale).toInt().coerceIn(1,ih)
    val left=(((r.x+r.right)*iw-width)/2).roundToInt().coerceIn(0,iw-width)
    val top=(((r.y+r.bottom)*ih-height)/2).roundToInt().coerceIn(0,ih-height)
    return FocusCrop(left,top,width,height,min(vw.toFloat()/width,vh.toFloat()/height)/fit)
}
