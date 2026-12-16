package org.wholemachine.tally

import kotlinx.serialization.json.*
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

internal const val COMPOSIO="https://backend.composio.dev/api/v3.1"
fun ownerOk(value:String)=value.length in 1..128 && hintFor(value)==null &&
    !value.startsWith("sk-") && !value.startsWith("ak_") &&
    value.none{it.isWhitespace() || it.isISOControl() || it in ",/?#&"}
private val safeId=Regex("""[A-Za-z0-9_-]{3,180}""")
internal fun connectionLink(raw:String):String{
    val u=raw.toHttpUrlOrNull() ?:recordError()
    if(!u.isHttps || u.host !in setOf("app.composio.dev","connect.composio.dev","backend.composio.dev","composio.dev") ||
        u.username.isNotEmpty() || u.password.isNotEmpty() || u.port!=443)recordError()
    return u.toString()
}

internal fun accountsFor(o:JsonObject,owner:String):List<SourceAccount>{
    if(o["items"] !is JsonArray)recordError()
    return o.nodes("items").mapNotNull{row->
        val kind=RecordSource.connected.firstOrNull{it.slug==row.child("toolkit").word("slug").lowercase()}?:return@mapNotNull null
        val id=row.word("id")
        if(!safeId.matches(id) || row.word("user_id")!=owner || row.word("status")!="ACTIVE" ||
            row.word("is_disabled")=="true" || row.child("auth_config").word("is_disabled")=="true" ||
            row.child("experimental").word("account_type")=="SHARED")return@mapNotNull null
        SourceAccount(kind,id,row.word("alias","word_id").plain(80).ifBlank{id})
    }
}

internal fun readArgs(kind:RecordSource,anchor:Long,cursor:String?):JsonObject=buildJsonObject{
    when(kind){
        RecordSource.MAIL->{
            put("user_id","me");put("max_results",25);put("verbose",false)
            put("include_payload",false);put("include_spam_trash",false)
            putJsonArray("label_ids"){add("INBOX")}
            if(cursor!=null)put("page_token",cursor)
        }
        RecordSource.CALENDAR->{
            put("calendarId","primary");put("maxResults",60);put("singleEvents",true)
            put("timeMin",Instant.ofEpochMilli(anchor).minus(30,ChronoUnit.DAYS).toString())
            put("timeMax",Instant.ofEpochMilli(anchor).plus(60,ChronoUnit.DAYS).toString())
            put("orderBy","startTime");put("showDeleted",false)
            put("fields","nextPageToken,kind,items(id,updated,summary,status,description,location,start,end,htmlLink,recurringEventId,organizer(displayName,email,self),attendees(displayName,email,self,responseStatus))")
            if(cursor!=null)put("pageToken",cursor)
        }
        RecordSource.TASKS->{
            put("tasklist_id","@default");put("maxResults",60);put("showDeleted",false)
            put("showCompleted",true);put("showHidden",true)
            if(cursor!=null)put("pageToken",cursor)
        }
        RecordSource.LOCAL->error("Agenda stays local")
    }
}

// The API key is scoped to this reader. No prompt, account response, redirect
// or model output can choose an execution URL, tool name or arguments.
class ConnectedReader(
    private val client:OkHttpClient,private val owner:String,private val key:String,
    private val allowed:()->Boolean={true}
){
    init{require(ownerOk(owner) && validKey(key))}
    @Volatile private var stopped=false
    @Volatile private var active:Call?=null
    fun cancel(){stopped=true;active?.cancel()}
    fun checkOpen(){if(stopped || !allowed())throw RequestIssue("Refresh paused. Your previous copy is still here.")}
    private fun call(path:String,body:JsonObject?=null):JsonObject{
        checkOpen()
        try{
            val builder=Request.Builder().url(COMPOSIO+path).header("x-api-key",key).header("Accept","application/json")
            if(body!=null)builder.post(body.toString().toRequestBody("application/json".toMediaType()))
            val call=client.newCall(builder.build())
            active=call
            checkOpen()
            call.timeout().timeout(32,TimeUnit.SECONDS)
            return call.execute().use{res->
                if(!res.isSuccessful)throw RequestIssue(when(res.code){
                    401,403->"Composio declined access. Check the project key and account permissions."
                    429->"Composio is busy. Try again later."
                    else->"Composio could not complete this request (HTTP "+res.code+"). Check your account or try again."
                })
                val bodyBytes=res.peekBody(3_000_001)
                if(bodyBytes.contentLength()>3_000_000)recordError()
                checkOpen()
                Json.parseToJsonElement(bodyBytes.string()).jsonObject
            }
        }catch(e:RequestIssue){throw e}
        catch(_:Exception){throw RequestIssue("Couldn’t reach Composio or read its response. Try again when connected.")}
        finally{active=null}
    }
    fun list():List<SourceAccount>{
        val found=mutableListOf<SourceAccount>()
        var cursor=""
        repeat(10){
            val u=(COMPOSIO+"/connected_accounts").toHttpUrl().newBuilder()
                .addQueryParameter("user_ids",owner).addQueryParameter("statuses","ACTIVE")
                .addQueryParameter("limit","50")
            if(cursor.isNotBlank())u.addQueryParameter("cursor",cursor)
            val o=call("/connected_accounts?"+u.build().encodedQuery)
            found+=accountsFor(o,owner)
            cursor=o.word("next_cursor")
            if(cursor.isEmpty())return found.distinctBy{it.kind to it.id}
        }
        throw RequestIssue("Too many connections to check. Use a dedicated Composio user ID.")
    }
    fun connect(kind:RecordSource):String {
        require(kind!=RecordSource.LOCAL)
        val session=call("/tool_router/session",buildJsonObject{
            put("user_id",owner);putJsonObject("toolkits"){putJsonArray("enable"){add(kind.slug)}}
        }).word("session_id")
        if(!safeId.matches(session))recordError()
        return connectionLink(call("/tool_router/session/"+session+"/link",buildJsonObject{
            put("toolkit",kind.slug)
        }).word("redirect_url"))
    }
    fun refresh(account:SourceAccount,anchor:Long,cursor:String?,depth:Int):RecordBatch{
        require(account.kind!=RecordSource.LOCAL && safeId.matches(account.id) && depth in 1..8)
        if(list().none{it.id==account.id && it.kind==account.kind})throw RequestIssue(
            "This account is no longer active for this user. Check accounts before trying again.")
        val rows=mutableListOf<RecordItem>()
        var token=cursor
        val seen=mutableSetOf<String>()
        if(cursor!=null)seen+=cursor
        repeat(depth){i->
            val o=call("/tools/execute/"+account.kind.action,buildJsonObject{
                put("user_id",owner);put("connected_account_id",account.id)
                put("version","latest");put("allow_tracing",false)
                put("arguments",readArgs(account.kind,anchor,token))
            })
            val page=unpackRecords(o,account,anchor)
            rows+=page.items
            token=page.cursor
            if(page.cursor==null)return RecordBatch(rows,null,anchor,i+1)
            if(!seen.add(page.cursor))recordError()
        }
        return RecordBatch(rows,token,anchor,depth)
    }
}
