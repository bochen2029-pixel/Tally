package org.wholemachine.tally

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight

// Read is evidence of a model response, never an inference from a timer, a send,
// or a local "no reply needed" match. A partial stream can supply live evidence. A postscript rests with a letter by
// post on the phone alone, with no timing request, so no model has read it until its reply.
fun Exchange.modelResponded(streaming:Boolean=false):Boolean =
    !outgoing && (answer!=null || (pause!=null && pause.basis!=Basis.REQUEST && pause.basis!=Basis.POSTSCRIPT) ||
        (canResume && streaming))

// Reversible rendering. Only assistant text passes through this function.
// Process complete chat snapshots or speech phrases, never individual tokens.
internal fun ReplySettings.dashes(raw:String):String =
    if(removeEmDashes)withoutLongDashes(raw) else raw

internal fun withoutLongDashes(text:String):String {
    val raw=if('&' in text)text.replace("&mdash;","\u2014",true).replace("&#8212;","\u2014")
        .replace("&#x2014;","\u2014",true) else text
    if('\u2014' !in raw)return raw
    val out=StringBuilder(raw.length)
    var i=0
    while(i<raw.length){
        if(raw[i]!='\u2014'){out.append(raw[i++]);continue}
        val start=i
        while(i<raw.length && (raw[i]=='\u2014' || raw[i].spaceBesideDash()))i++
        val end=out.indexOfLast{!it.spaceBesideDash()}+1
        if(end==0 || out[end-1]=='\n' || out[end-1]=='\r'){
            // Keep the indentation on a line starting with a dash.
            if(i==raw.length || raw[i]=='\n' || raw[i]=='\r')out.append('…')
            continue
        }
        val hadGap=end<out.length || i>start+1
        out.setLength(end)
        if(i==raw.length || raw[i] in "\r\n,.!?;:…)]}。，！？、")continue
        val prev=out.last()
        // An opening bracket or quote takes the next words as they are.
        if(prev in "([{“‘" || (prev=='"' && (end==1 || out[end-2].isWhitespace() || out[end-2] in "([{")))continue
        // A quote after the dash closes the words before it, unless a letter follows and it opens the next ones.
        val closing=raw[i]=='”' || (raw[i] in "’\"" && raw.getOrNull(i+1)?.isLetterOrDigit()!=true)
        if(prev !in ",.!?;:…。！？、" && !closing)out.append(',')
        if(hadGap || !closing)out.append(' ')
    }
    return out.toString()
}

private fun Char.spaceBesideDash()=this!='\n' && this!='\r' && isWhitespace()

private data class Emphasis(val count:Int,val start:Int,val opening:Int)

// Preserve original letters and code. Close emphasis across token boundaries
// using the accumulated reply. Never flash the opening stars of an unfinished span.
fun ReplySettings.displayReply(raw:String,streaming:Boolean=false):AnnotatedString{
    val src=dashes(raw)
    if('*' !in src)return AnnotatedString(src)
    val out=StringBuilder(src.length)
    val spans=ArrayList<AnnotatedString.Range<SpanStyle>>()
    val open=mutableListOf<Emphasis>()
    var code=0
    var i=0
    var lineStart=true
    while(i<src.length){
        val ch=src[i]
        if(ch=='`'){
            val from=i
            while(i<src.length && src[i]=='`')i++
            if(code==0)code=i-from else if(code==i-from)code=0
            out.append(src,from,i)
            lineStart=false
            continue
        }
        if(code==0 && ch=='\\' && src.getOrNull(i+1)=='*'){
            out.append('*')
            i+=2
            lineStart=false
            continue
        }
        if(ch!='*' || code>0){
            out.append(ch)
            if(ch=='\n')lineStart=true else if(!ch.isWhitespace())lineStart=false
            i++
            continue
        }
        val start=i
        while(i<src.length && src[i]=='*')i++
        val n=i-start
        val prev=src.getOrNull(start-1)
        val next=src.getOrNull(i)
        val close=prev!=null && !prev.isWhitespace() && next?.isLetterOrDigit()!=true
        val begin=next!=null && !next.isWhitespace() && prev?.isLetterOrDigit()!=true
        when{
            lineStart && n==1 && (next==' ' || next=='\t')->out.append('•')
            close && open.lastOrNull()?.count==n->{
                val mark=open.removeAt(open.lastIndex)
                val style=SpanStyle(fontStyle=if(n!=2)FontStyle.Italic else null,
                    fontWeight=if(n>=2)FontWeight.Bold else null)
                if(mark.start<out.length)spans+=AnnotatedString.Range(style,mark.start,out.length)
            }
            begin && n<=3 && open.size<8 && next!='.' && next!='/'->open+=Emphasis(n,out.length,start)
            streaming && next==null && n<=3->Unit
            else->out.append(src,start,i)
        }
        lineStart=false
    }
    if(!streaming && open.isNotEmpty()){
        // Unbalanced emphasis can be a pattern or ordinary punctuation.
        val first=open.first()
        out.setLength(first.start)
        out.append(src,first.opening,src.length)
        spans.removeAll{it.end>first.start}
    }
    return AnnotatedString(out.toString(),spanStyles=spans)
}

fun ReplySettings.forReader(raw:String):String=displayReply(raw).text

private val multiplication=Regex("""(?<=\d)\s*\*\s*(?=\d)""")
// Live speech may split "*Done.*" after the period. Remove unmatched
// delimiters on each side as well. The screen still preserves literal stars.
fun speechText(raw:String):String{
    if('*' !in raw && '•' !in raw)return raw
    return multiplication.replace(raw," times ").replace("*","").replace("•","").trim()
}
