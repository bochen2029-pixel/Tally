package org.wholemachine.tally

// Read is evidence of a model response, never an inference from a timer, a send,
// or a local "no reply needed" match. A partial stream can supply live evidence.
fun Exchange.modelResponded(streaming:Boolean=false):Boolean =
    !outgoing && (answer!=null || (pause!=null && pause.basis!=Basis.REQUEST) ||
        (canResume && streaming))

// Reversible rendering. Only assistant text passes through this function.
// Process complete chat snapshots or speech phrases, never individual tokens.
fun ReplySettings.forReader(raw:String):String {
    if(!removeEmDashes || '\u2014' !in raw)return raw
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
        if(prev in "([{")continue
        if(prev !in ",.!?;:…。！？、" && raw[i] !in "”’\"")out.append(',')
        if(hadGap || raw[i] !in "”’\"")out.append(' ')
    }
    return out.toString()
}

private fun Char.spaceBesideDash()=this!='\n' && this!='\r' && isWhitespace()
