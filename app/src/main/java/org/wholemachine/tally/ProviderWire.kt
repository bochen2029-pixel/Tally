package org.wholemachine.tally

import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal fun JsonObject.stringAt(k:String)=(this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.block(k:String)=this[k] as? JsonObject
private fun JsonObject.list(k:String)=this[k] as? JsonArray ?:JsonArray(emptyList())

// Tally owns the dialogue. Each request carries a complete turn with a
// saved persona, optional transient tool status and selected context.
private fun Frame.turns(wire:Wire)=buildJsonArray {
    for(message in messages().drop(1)){
        val m=message.jsonObject
        val who=m.stringAt("role")
        val data=m.getValue("content")
        val picture=data is JsonArray
        // A picture turn's words are its message's own: the date line and the letter (Frame.messages).
        val words=if(picture)data.jsonArray.firstNotNullOfOrNull{(it as? JsonObject)?.takeIf{p->p.stringAt("type")=="text"}?.stringAt("text")}.orEmpty()
            else data.jsonPrimitive.content
        addJsonObject {
            put("role",if(wire==Wire.GEMINI && who=="assistant")"model" else who)
            if(wire!=Wire.GEMINI && !picture)put("content",words)
            else putJsonArray(if(wire==Wire.GEMINI)"parts" else "content"){
                if(words.isNotBlank())addJsonObject{
                    if(wire!=Wire.GEMINI)put("type",if(wire==Wire.RESPONSES)"input_text" else "text")
                    put("text",words)
                }
                if(picture)addJsonObject{
                    when(wire){
                        Wire.RESPONSES->{put("type","input_image");put("image_url","data:image/jpeg;base64,"+jpeg)}
                        Wire.MESSAGES->{
                            put("type","image")
                            putJsonObject("source"){put("type","base64");put("media_type","image/jpeg");put("data",jpeg)}
                        }
                        Wire.GEMINI->putJsonObject("inlineData"){put("mimeType","image/jpeg");put("data",jpeg)}
                        else->error("Unexpected format")
                    }
                }
            }
        }
    }
}

fun Frame.envelope(r:ModelRoute):String{
    if(world!=null)return lowered().envelope(r) // Tally's world: the note, a picture and markers, as plain text and a photo (World.kt)
    if(r.host==ModelHost.REFUSELESS && r.model==MODEL && r.effort=="auto")return body()
    r.host.dialect?.let{return strictChat(r,it)}
    return buildJsonObject {
        if(r.protocol!=Wire.GEMINI){
            put("model",r.model)
            put("stream",true)
        }
        // Keep time-critical background decisions separate from the user's
        // chosen chat effort. Reasoning providers count thinking in the budget.
        val effort=when{
            jsonOnly && "low" in r.modes()->"low"
            r.effort=="auto"->null
            else->r.effort
        }
        val cap=if(jsonOnly)maxOf(2048,limit) else limit
        when(r.protocol){
            Wire.CHAT->{
                put("messages",messages())
                // Several Refuseless models refuse "off" (HTTP 400). All list "low", which thinks inside the budget.
                val thinks=jsonOnly && r.host==ModelHost.REFUSELESS && r.model!=MODEL && r.effort!="off"
                // An Other host cannot be told how much to think. Its decisions get the room the other wires give.
                put("max_tokens",if(thinks || r.host==ModelHost.CUSTOM)cap else limit)
                if(jsonOnly)putJsonObject("response_format"){put("type","json_object")}
                if(r.host==ModelHost.DEEPSEEK){
                    if(jsonOnly || effort=="none")putJsonObject("thinking"){put("type","disabled")}
                    else if(effort!=null)put("reasoning_effort",effort)
                }else if(r.host==ModelHost.REFUSELESS){
                    if(jsonOnly)put("reasoning_effort",if(thinks)"low" else "off")
                    else if(effort!=null)put("reasoning_effort",effort)
                }
            }
            Wire.RESPONSES->{
                put("instructions",webSystem())
                // OpenAI's JSON mode needs the word json in an input message. Instructions do not count.
                put("input",if(!jsonOnly)turns(r.protocol) else buildJsonArray{
                    addJsonObject{put("role","system");put("content","Reply with one json object.")}
                    turns(r.protocol).forEach{add(it)}
                })
                put("store",false)
                put("max_output_tokens",cap)
                if(effort!=null)putJsonObject("reasoning"){put("effort",effort)}
                if(jsonOnly)putJsonObject("text"){putJsonObject("format"){put("type","json_object")}}
            }
            Wire.MESSAGES->{
                put("system",webSystem())
                put("messages",turns(r.protocol))
                put("max_tokens",cap)
                if(effort!=null)putJsonObject("output_config"){put("effort",effort)}
            }
            Wire.GEMINI->{
                putJsonObject("systemInstruction"){putJsonArray("parts"){addJsonObject{put("text",webSystem())}}}
                put("contents",turns(r.protocol))
                putJsonObject("generationConfig"){
                    put("maxOutputTokens",cap)
                    if(jsonOnly)put("responseMimeType","application/json")
                }
            }
        }
    }.toString()
}
fun ChatAccount.post(frame:Frame):Request{
    route.issue()?.let{throw RequestIssue(it)}
    // Only an era's writer calls General Reasoning, with its tools (Era.kt). Never a decision: it doesn't keep to JSON.
    if(!route.host.offered)throw RequestIssue(route.host.label+" writes only the letters of a correspondence from another time.")
    val path=when(route.protocol){
        Wire.CHAT->"chat/completions"
        Wire.MESSAGES->"messages"
        Wire.RESPONSES->"responses"
        Wire.GEMINI->"models/"+route.model+":streamGenerateContent"
    }
    val request=route.request(path,key)
    if(route.protocol==Wire.GEMINI)request.url(route.url(path).newBuilder().addQueryParameter("alt","sse").build())
    val whole=frame.jsonOnly && route.host.dialect!=null
    return request.header("Accept",if(whole)"application/json" else "text/event-stream")
        .header("Accept-Encoding","identity")
        .header("Cache-Control","no-cache, no-transform")
        .post(frame.envelope(route).toRequestBody("application/json; charset=utf-8".toMediaType())).build()
}

// A decision (jsonOnly) is read leniently at the end: the first JSON object in the reply.
class ProviderStream(private val wire:Wire,private val jsonOnly:Boolean=false){
    private val sse=SseLineParser()
    private val chat=AnswerStream()
    private val thinking=ThinkFilter()
    private val visible=StringBuilder()
    private var complete=false
    val done get()=if(wire==Wire.CHAT)chat.done else complete
    fun line(s:String):String?{
        if(wire==Wire.CHAT)return chat.line(s)?.let(thinking::pass)?.takeIf{it.isNotEmpty()}
        var addition:String?=null
        for(signal in sse.line(s)){
            if(signal !is SseLineParser.Signal.Event || done)continue
            val raw=signal.data.trim()
            if(raw.isBlank() || raw=="[DONE]")continue
            val part=consume(raw,signal.type)
            if(part!=null)addition=addition.orEmpty()+part
        }
        return addition
    }
    private fun incomplete():Nothing=throw RequestIssue("The provider did not finish the reply. Your message is saved.")
    // Anthropic's refusal stop can cut a reply off after part of it has streamed. That part is not a letter.
    private fun declined():Nothing=throw RequestIssue("The provider declined this request. Your message is saved.")
    private fun blocks(list:JsonArray,kind:String)=list.joinToString(""){b->
        val node=b as? JsonObject
        if(node?.stringAt("type")==kind)node.stringAt("text").orEmpty() else ""
    }
    fun consume(raw:String,event:String=""):String?{
        if(wire==Wire.CHAT)return chat.consume(raw)?.let(thinking::pass)?.takeIf{it.isNotEmpty()}
        if(complete)return null
        val root=try{Json.parseToJsonElement(raw).jsonObject}catch(_:Exception){incomplete()}
        val type=root.stringAt("type") ?:event
        if(root["error"] is JsonObject || type=="error")incomplete()
        val part=when(wire){
            Wire.MESSAGES->when(type){
                "content_block_start"->root.block("content_block")?.takeIf{it.stringAt("type")=="text"}?.stringAt("text")
                "content_block_delta"->root.block("delta")?.takeIf{it.stringAt("type")=="text_delta"}?.stringAt("text")
                "message_delta"->{
                    val reason=root.block("delta")?.stringAt("stop_reason")
                    if(reason=="refusal")declined()
                    if(reason!=null && reason !in listOf("end_turn","stop_sequence"))incomplete()
                    null
                }
                "message_stop"->{complete=true;null}
                "message"->{
                    if(root.stringAt("stop_reason")=="refusal")declined()
                    if(root.stringAt("stop_reason") !in listOf("end_turn","stop_sequence"))incomplete()
                    complete=true
                    blocks(root.list("content"),"text")
                }
                else->null
            }
            Wire.RESPONSES->when(type){
                "response.output_text.delta","response.refusal.delta"->root.stringAt("delta")
                "response.failed","response.incomplete","response.cancelled"->incomplete()
                else->{
                    val item=root.block("response")?:root
                    if(type=="response.completed" || item.stringAt("status")=="completed"){
                        if(item.stringAt("status")?.let{it!="completed"}==true)incomplete()
                        complete=true
                        if(visible.isEmpty())item.list("output").joinToString(""){value->
                            val row=value.jsonObject
                            if(row.stringAt("type")=="message")blocks(row.list("content"),"output_text") else ""
                        } else null
                    }else null
                }
            }
            Wire.GEMINI->{
                val candidate=root.list("candidates").firstOrNull() as? JsonObject
                val reason=candidate?.stringAt("finishReason")
                if(reason!=null){
                    if(reason!="STOP")incomplete()
                    complete=true
                }
                candidate?.block("content")?.list("parts")?.joinToString(""){value->
                    val segment=value.jsonObject
                    if(segment.stringAt("thought")=="true")"" else segment.stringAt("text").orEmpty()
                }
            }
        }
        if(part.isNullOrEmpty())return null
        visible.append(part)
        return part
    }
    fun finish():String{
        val text=if(wire==Wire.CHAT)withoutThinking(chat.finish()).ifBlank{throw RequestIssue("The model returned no text. You can retry.")}
        else{
            if(!complete || visible.isBlank())incomplete()
            visible.toString()
        }
        return if(jsonOnly)jsonPart(text) else text
    }
}
