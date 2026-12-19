package org.wholemachine.tally

import kotlinx.serialization.json.*
import java.io.IOException
import java.security.MessageDigest
import java.io.DataOutputStream
import java.security.DigestOutputStream
import java.io.OutputStream

const val PROVIDER = "https://api.refuseless.com/v1"
const val MODEL = "deepseek-v4.1-flash-abliterated-fast"
const val MAX_LETTER = 100_000
const val MAX_PROMPT = 100_000
const val PAST_BYTES = 256_000
const val PAST_PHOTO = "(Photo)"

data class Exchange(val id: String, val user: String, val answer: String? = null,
                    val failure: String? = null, val abandoned: Boolean = false,
                    val photo: String? = null, val outgoing: Boolean = false,
                    val posted:Long=0, val offset:String?=null, val generation:Int=1,
                    val parts:List<String> = emptyList(),val pause:Pause?=null,val recordingRefs:String="",val webRefs:String="",val recordRefs:String="",val browserTurn:Boolean=false,val enclosure:String="") {
    val unanswered get()=answer==null && !abandoned && pause!=null && !pause.claimed
    val canResume get() = answer == null && !abandoned && !unanswered
}
data class Edition(val id: String, val started: Long, val label: String, val count: Int, val name:String="")
data class LetterBook(val id: String, val prompt: String, val letters: List<Exchange>, val created: Long,
                      val versions: List<String>, val draft: String = "",val name:String="",
                      val memory:MemoryProfile=MemoryProfile(),val replies:ReplySettings=ReplySettings(),
                      val lastNote:ReplyNote?=null,val queued:List<String> = emptyList()) {
    val pending get() = letters.lastOrNull()?.takeIf { it.canResume }
    val resting get() = letters.lastOrNull()?.takeIf { it.unanswered && it.pause?.waiting==true }
    val displayName get()=name.ifBlank{"Tally"}
}
// A book read again from the tape, keeping what the book shown already holds: each letter equal to the one at its place
// is that letter, and an unchanged book is the book shown. Equal either way, so nothing on screen changes, but the main
// thread's checks (latest's equality, keys remembered by the book) compare references instead of every letter's words.
fun LetterBook.reusing(shown:LetterBook?):LetterBook{
    if(shown==null || shown.id!=id)return this
    val next=copy(prompt=if(prompt==shown.prompt)shown.prompt else prompt,
        letters=letters.mapIndexed{i,e->shown.letters.getOrNull(i)?.takeIf{it==e} ?:e},
        versions=if(versions==shown.versions)shown.versions else versions,memory=if(memory==shown.memory)shown.memory else memory)
    return if(next==shown)shown else next
}
data class Frame(val prompt: String, val pairs: List<Exchange>, val fresh: String, val omitted: Int,
                 val jpeg: String? = null, val limit: Int = 8192, val jsonOnly: Boolean = false,
                 val recalled:List<Recall> = emptyList(),val archiveNote:String="",val recordingRefs:String="",val webRefs:String="",
                 val webInstruction:String="",val dateline:String="",val world:WorldView?=null,val stamps:Map<String,String> = emptyMap(),
                 val era:Era?=null) {
    fun body(): String = buildJsonObject {
        put("model", MODEL)
        put("stream", true)
        put("max_tokens", limit)
        if (jsonOnly) {
            putJsonObject("response_format") { put("type","json_object") }
            put("reasoning_effort","off")
        }
        put("messages",messages())
    }.toString()
    // An earlier letter of the writer as the wire carries it: its date stamp, when it has one (Dateline.kt), then its words.
    fun wireText(e:Exchange):String=e.onWire().let{w->stamps[e.id]?.let{if(w.isBlank())it else it+"\n\n"+w} ?:w}
    fun messages()=buildJsonArray {
            fun line(role: String, content: String) = addJsonObject {
                put("role", role)
                put("content", content)
            }
            line("system", webSystem())
            var last: String? = null
            for (it in pairs) {
                if (it.outgoing) {
                    if (last != null) last += "\n\n" + it.answer
                } else {
                    if (last != null) line("assistant",last)
                    line("user", wireText(it))
                    last = requireNotNull(it.answer)
                }
            }
            if (last != null) line("assistant",last)
            // The date line heads the letter on the wire only. It never reaches
            // the tape, review or recall. A photo letter carries it in the image turn's words.
            if (jpeg == null) line("user",(if(dateline.isBlank())"" else dateline+"\n\n")+
                if(archiveNote.isBlank())fresh else archiveNote+"\n\nCurrent question\n"+fresh) else addJsonObject {
                put("role","user")
                putJsonArray("content") {
                    val words=listOf(dateline,fresh).filter{it.isNotBlank()}.joinToString("\n\n")
                    if (words.isNotEmpty()) addJsonObject { put("type","text"); put("text",words) }
                    addJsonObject {
                        put("type","image_url")
                        putJsonObject("image_url") { put("url", "data:image/jpeg;base64," + jpeg) }
                    }
                }
            }
    }
}

// A transcript is never summarized into an extra instruction. Include a contiguous
// tail of complete exchanges in their original order. The input is supplied once.
fun frame(prompt: String, history: List<Exchange>, newest: String, budget: Int = PAST_BYTES, jpeg: String? = null): Frame {
    require(prompt.isNotBlank() && prompt.length <= MAX_PROMPT)
    require((newest.isNotBlank() || jpeg != null) && newest.length <= MAX_LETTER)
    // A photo sent without words is an empty letter, and its picture is not sent
    // again. An empty turn is refused outright by some providers, which would
    // fail every later request. Let it stand as what it was.
    val complete = history.filter { it.answer != null && !it.abandoned }
        .map { if (it.user.isBlank() && it.photo != null && !it.outgoing) it.copy(user = PAST_PHOTO) else it }
    var remaining = budget
    var start = complete.size
    for (i in complete.indices.reversed()) {
        val e = complete[i]
        val cost = e.user.toByteArray().size + requireNotNull(e.answer).toByteArray().size + 48
        if (cost > remaining) break
        remaining -= cost
        start = i
    }
    while (start < complete.size && complete[start].outgoing) start++
    return Frame(prompt, complete.subList(start, complete.size), newest, start, jpeg)
}

fun validKey(value: String): Boolean = value.length in 1..4096 && value.all { it.code in 33..126 }

// This is an independent, phone-sized tape format. Hash all fields with byte
// lengths, including the previous digest. No key, headers or hidden model output.
data class Entry(val seq: Long, val stamp: Long, val book: String, val turn: String,
                 val voice: String, val kind: String, val text: String, val photo: String="") {
    fun hash(previous: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        val sink = object : OutputStream() {
            override fun write(b: Int) = Unit
            override fun write(b: ByteArray, off: Int, len: Int) = Unit
        }
        DataOutputStream(DigestOutputStream(sink, md)).use { out ->
            out.write(previous)
            out.writeLong(seq)
            out.writeLong(stamp)
            for (value in listOf(book, turn, voice, kind, text, photo)) {
                val b = value.toByteArray()
                out.writeInt(b.size)
                out.write(b)
            }
        }
        return md.digest()
    }
}

class RequestIssue(val human: String) : IOException(human)
fun rejection(code: Int,provider:String="Refuseless") = RequestIssue(when (code) {
    401 -> "$provider rejected the key. Replace it in settings, then retry."
    402 -> "The provider reports insufficient credit. Check your $provider balance."
    403 -> "$provider denied this request. Check the key and network."
    400,422,413 -> "The provider could not use this request. Check the prompt and message length."
    404 -> "The configured model or endpoint was not found. No other model was used."
    408, 504 -> "The provider timed out. Your message is still here."
    429 -> "The model is busy or rate-limited. Try again in a moment."
    in 500..599 -> "The provider is temporarily unavailable (HTTP $code)."
    else -> "The request stopped (HTTP $code). Your message is saved."
})

// Protocol framing follows the direct provider transport. Only the public
// content delta is read. Reasoning and tool fields never reach UI or storage.
class AnswerStream {
    private val parser = SseLineParser()
    private val output = StringBuilder()
    private var finished = false
    var done = false
        private set

    fun line(s: String): String? {
        var addition: String? = null
        for (signal in parser.line(s)) {
            if (signal is SseLineParser.Signal.Event) {
                val chunk = signal.data.trim()
                if (chunk == "[DONE]") {
                    done = true
                    continue
                }
                if (chunk.isNotEmpty()) {
                    val result = consume(chunk)
                    if (result != null) addition = addition.orEmpty() + result
                }
            }
        }
        return addition
    }
    fun consume(json: String): String? {
        val root = try { Json.parseToJsonElement(json).jsonObject }
            catch (_: Exception) { throw RequestIssue("The reply was unreadable. Your message is saved.") }
        if (root["error"] is JsonObject) throw RequestIssue("The provider interrupted the reply. Try again.")
        val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val delta = choice["delta"] as? JsonObject ?: choice["message"] as? JsonObject
        val reason = (choice["finish_reason"] as? JsonPrimitive)?.contentOrNull
        if (!reason.isNullOrBlank()) {
            // Mistral says model_length at the context limit. Together AI ends a reply with eos.
            if (reason == "length" || reason == "model_length") throw RequestIssue("The reply reached its limit. Try a shorter request.")
            if (reason !in setOf("stop","eos","eos_token","end_turn","stop_sequence")) throw RequestIssue("The provider stopped before sending a complete text reply.")
            finished = true
        }
        val content = (delta?.get("content") as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        if (!content.isNullOrEmpty()) output.append(content)
        return content
    }
    fun finish(): String {
        if (!finished && !done) throw RequestIssue("Connection lost before the reply was complete.")
        if (output.isBlank()) throw RequestIssue("The model returned no text. You can retry.")
        return output.toString()
    }
}
