package org.wholemachine.tally

import kotlinx.serialization.json.*

/** A user-controlled pause applies only to the text composer. */
enum class MessageTiming(val title:String) {
    INSTANT("Immediate"), PAUSE("Short pause"), MANUAL("Manual")
}
private val unfinished=Regex("""(?i)(?:[,:…—-]|\.{2,}|\b(?:and|or|because|but|one more thing|there's more|let me finish|also|for example|hold on))\s*$""")
fun waitMillis(mode:MessageTiming,last:String):Long? = when(mode) {
    MessageTiming.INSTANT -> 0L
    MessageTiming.MANUAL -> null
    MessageTiming.PAUSE -> if(unfinished.containsMatchIn(last.takeLast(120).trimEnd().replace('’','\'')))8000L else 4000L
}

const val MAX_PARTS=32
fun List<String>.asLetter()=joinToString("\n\n")
fun List<String>.withDraft(draft:String):List<String> =
    if(draft.isNotBlank())this+draft else this
fun List<String>.fits(draft:String=""):Boolean =
    sumOf{it.length}+draft.length+2*(size-1).coerceAtLeast(0)+(if(isNotEmpty() && draft.isNotEmpty())2 else 0)<=MAX_LETTER

// Edit message puts a failed letter back in the box. Answer now keeps the draft that was there, so after a failed
// answer the box holds both: the letter first, as it would have gone along with the draft.
fun setAsideDraft(letter:String,kept:String):String = when {
    kept.isBlank() -> letter
    letter.isBlank() -> kept
    listOf(letter).fits(kept) -> listOf(letter).withDraft(kept).asLetter()
    else -> letter
}

fun storeParts(parts:List<String>):String {
    require(parts.size in 1..MAX_PARTS && parts.all{it.isNotBlank()} && parts.fits())
    return JsonArray(parts.map{JsonPrimitive(it)}).toString()
}
fun loadParts(raw:String?):List<String>{
    if(raw.isNullOrEmpty())return emptyList()
    return Json.parseToJsonElement(raw).jsonArray.map{it.jsonPrimitive.content}.also{
        require(it.size in 1..MAX_PARTS && it.all(String::isNotBlank) && it.fits())
    }
}

// Sent fragments are only a presentation of the immutable ask. Store lengths,
// not extra copies of the words. Discard a corrupt display hint losslessly.
fun splitLetter(text:String,hint:String?):List<String> {
    if(hint.isNullOrBlank())return emptyList()
    return runCatching {
        val sizes=hint.split(',').map{it.toInt()}
        require(sizes.size in 1..MAX_PARTS+1 && sizes.all{it in 1..MAX_LETTER})
        require(sizes.sum()+2*(sizes.size-1)==text.length)
        var start=0
        sizes.map {n->text.substring(start,start+n).also{start+=n+2}}.also{require(it.asLetter()==text)}
    }.getOrDefault(emptyList())
}
