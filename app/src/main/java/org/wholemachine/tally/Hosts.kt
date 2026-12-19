package org.wholemachine.tally

import kotlinx.serialization.json.*

/* Chat Completions hosts as their documentation describes them, read on 2026-12-17. Each base URL and model list
 * answered 401 or 403 from the right service without a key, never 404. Tally sends these hosts the model, messages,
 * stream, a token budget and only the extras named in their Dialect. Photos go as OpenAI-style image_url parts with a
 * base64 JPEG data URI, which every one of them documents. Reasoning text arrives in reasoning, reasoning_content or
 * reasoning_details and never reaches a letter, because only content is read; ThinkFilter covers models that write
 * <think> into content instead.
 *
 * OpenRouter    https://openrouter.ai/docs/api-reference/overview, /docs/api-reference/authentication (sk-or-v1- keys),
 *               /docs/api-reference/errors (an error after streaming starts is an event with finish_reason "error"),
 *               /docs/guides/best-practices/reasoning-tokens (reasoning.effort, normalized across models),
 *               /docs/guides/routing/provider-selection (unknown parameters are ignored; response_format is a soft preference).
 * Groq          https://console.groq.com/docs/openai (logprobs, logit_bias, top_logprobs and messages[].name are refused),
 *               /docs/api-reference (max_tokens is deprecated for max_completion_tokens), /docs/reasoning (raw reasoning,
 *               the default for some models, writes <think> into content and fails with JSON mode), /docs/vision. Keys gsk_.
 * Mistral       https://docs.mistral.ai/api/endpoint/chat (json_object; image_url as a string or an object; finish_reason
 *               model_length), /api/endpoint/models (capabilities.completion_chat). Keys carry no prefix.
 * Together AI   https://docs.together.ai/reference/chat-completions-1 (finish_reason eos), /docs/inference/openai-compatibility
 *               (GET /v1/models; reasoning_effort on GPT-OSS only; JSON support varies by model),
 *               /docs/administration/api-keys (project keys tgp_v1_; organization keys tgo_v1_ cannot run inference).
 * Perplexity    https://docs.perplexity.ai/openapi-gateway-chat.json and /docs/orchestrator/quickstart: the Orchestrator API
 *               (OpenAI format, GET /orchestrator/v1/models). Sonar chat completions support ended on 2026-09-27. Keys pplx-.
 * Fireworks AI  https://docs.fireworks.ai/api-reference/post-chatcompletions (additionalProperties false: unknown fields are
 *               refused), /api-reference/list-models (GET /v1/accounts/fireworks/models, pageToken), /structured-responses/
 *               structured-response-formatting (for reasoning models, ask for JSON in the prompt). Keys fw_.
 * Cerebras      https://inference-docs.cerebras.ai/api-reference/chat-completions (json_object only with stream false; images
 *               as base64 data URIs), /api-reference/models. Keys csk-.
 * Hugging Face  https://huggingface.co/docs/inference-providers/index and /tasks/chat-completion (Bearer hf_ token with the
 *               Inference Providers permission; GET /v1/models lists the live providers of each model).
 * General       https://platform.gr.inc/docs (read and probed 2026-12-19): Relic-Y2K-20B-Chat, whose knowledge ends in
 * Reasoning     1999, on POST /v1/chat/completions with a Bearer or_ key; 128K tokens of context. It thinks first:
 *               reasoning_content (hundreds of tokens) comes before content, so a small max_tokens leaves content empty.
 *               Tools in the OpenAI shape; sent none, it writes <tool_call> markup as text. response_format is not honored.
 *               BackSearch (search.gr.inc, x-api-key, the same key) searches and reads the web as of 1999-12-31. Never a
 *               connection (ModelHost.offered): only a Y2K correspondence's writer calls it, non-streaming, with the docs'
 *               tool loop (Relic.kt, BackSearch.kt). Its Dialect says what a conservative body carries.
 */
class Dialect(val budget:String="max_tokens",val jsonMode:Boolean,val effort:Boolean=false)

// JSON mode only where the host documents it for every model; elsewhere the prompt asks and the reply is read leniently.
val ModelHost.dialect:Dialect? get()=when(this){
    ModelHost.OPENROUTER->Dialect(jsonMode=true,effort=true)
    ModelHost.GROQ->Dialect("max_completion_tokens",jsonMode=false)
    ModelHost.MISTRAL->Dialect(jsonMode=true)
    ModelHost.TOGETHER->Dialect(jsonMode=false)
    ModelHost.PERPLEXITY->Dialect(jsonMode=true)
    ModelHost.FIREWORKS->Dialect(jsonMode=false)
    ModelHost.CEREBRAS->Dialect(jsonMode=true)
    ModelHost.HUGGINGFACE->Dialect(jsonMode=false)
    ModelHost.RELIC->Dialect(jsonMode=false)
    else->null
}

const val JSON_NOTE="Reply with one JSON object only, with no code fence and no other text."

// A strict host refuses what it does not know, so the body carries nothing else. Letters stream. Decisions arrive
// whole: Cerebras refuses JSON mode while streaming, and every other host here answers either way.
fun Frame.strictChat(r:ModelRoute,d:Dialect):String=buildJsonObject{
    put("model",r.model)
    put("stream",!jsonOnly)
    put("messages",if(jsonOnly)messages().withNote(JSON_NOTE) else messages())
    // A reasoning model counts its thinking in the budget. Decisions get the room the other wires give.
    put(d.budget,if(jsonOnly)maxOf(2048,limit) else limit)
    if(jsonOnly && d.jsonMode)putJsonObject("response_format"){put("type","json_object")}
    val effort=when{!d.effort->null; jsonOnly->"low"; r.effort=="auto"->null; else->r.effort}
    if(effort!=null)putJsonObject("reasoning"){put("effort",effort)}
}.toString()

private fun JsonArray.withNote(note:String)=JsonArray(mapIndexed{i,m->
    val o=m as? JsonObject
    if(i==0 && o?.stringAt("role")=="system")JsonObject(o+("content" to JsonPrimitive(o.stringAt("content").orEmpty()+"\n\n"+note))) else m
})

// Some models write their thinking at the start of content, inside <think>…</think>. While a reply streams the
// block is held back, and the space after it too. Anything else passes unchanged.
class ThinkFilter{
    private var state=0   // 0 deciding, 1 thinking, 2 after the thinking, 3 passing
    private val held=StringBuilder()
    fun pass(part:String):String{
        if(state==3)return part
        held.append(part)
        if(state==0){
            val head=held.trimStart()
            if(head.length<7 && "<think>".startsWith(head))return ""
            if(!head.startsWith("<think>")){state=3;return held.toString().also{held.setLength(0)}}
            val rest=head.substring(7)
            held.setLength(0);held.append(rest);state=1
        }
        if(state==1){
            val end=held.indexOf("</think>")
            if(end<0){
                if(held.length>8)held.delete(0,held.length-8)
                return ""
            }
            val rest=held.substring(end+8)
            held.setLength(0);held.append(rest);state=2
        }
        val text=held.trimStart().toString()
        held.setLength(0)
        if(text.isNotEmpty())state=3
        return text
    }
}

// The finished reply without the thinking: a leading block, or everything before a lone closing tag when the
// host put the opening tag in the prompt. A reply that never left its thinking is empty.
fun withoutThinking(text:String):String{
    val t=text.trimStart()
    val close=t.indexOf("</think>")
    if(t.startsWith("<think>"))return if(close<0)"" else t.substring(close+8).trimStart()
    if(close>=0 && "<think>" !in t.substring(0,close))return t.substring(close+8).trimStart()
    return text
}

// A decision is one JSON object. A host without JSON mode may wrap it in a fence or a sentence: keep the first
// complete object that parses. A reply that already parses, or holds no object, is returned as it came.
fun jsonPart(text:String):String{
    val t=text.trim()
    if(objectIn(t))return text
    var start=t.indexOf('{')
    while(start>=0){
        val end=closingBrace(t,start)
        if(end>start){
            val candidate=t.substring(start,end+1)
            if(objectIn(candidate))return candidate
        }
        start=t.indexOf('{',start+1)
    }
    return text
}
private fun objectIn(s:String)=runCatching{Json.parseToJsonElement(s) is JsonObject}.getOrDefault(false)
private fun closingBrace(s:String,from:Int):Int{
    var depth=0
    var quoted=false
    var escaped=false
    for(i in from until s.length){
        val c=s[i]
        if(quoted){
            if(escaped)escaped=false else if(c=='\\')escaped=true else if(c=='"')quoted=false
            continue
        }
        when(c){
            '"'->quoted=true
            '{'->depth++
            '}'->{depth--;if(depth==0)return i}
        }
    }
    return -1
}
