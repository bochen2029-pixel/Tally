package org.wholemachine.tally

import kotlinx.serialization.json.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.security.MessageDigest
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class RecordSource(val title:String,val slug:String,val action:String,val scope:String) {
    MAIL("Gmail","gmail","GMAIL_FETCH_EMAILS","Recent inbox headers and previews"),
    CALENDAR("Calendar","googlecalendar","GOOGLECALENDAR_EVENTS_LIST","Primary calendar · 30 days back, 60 ahead"),
    TASKS("Google Tasks","googletasks","GOOGLETASKS_LIST_TASKS","Default task list · includes completed tasks"),
    LOCAL("Agenda","","","To-dos and reminders on this phone");
    companion object {val connected get()=entries.filter{it!=LOCAL}}
}

data class SourceAccount(val kind:RecordSource,val id:String,val label:String) {
    val shortName get()=if(label==id)id else label+" · "+id.takeLast(8)
}
data class RecordItem(
    val kind:RecordSource,val account:String,val uid:String,val title:String,
    val detail:String="",val people:String="",val at:Long=0,val end:Long=0,val state:String="",
    val link:String="",val modified:Long=0,val group:String="",val dateOnly:String=""
){
    val dayOnly get()=dateOnly.isNotEmpty()
    // An all-day event ends at the start of the day after its last day. A task has no end.
    fun lastDay():LocalDate?=runCatching{
        LocalDate.parse(dateOnly).plusDays(if(end>at)maxOf(1L,Math.round((end-at)/86_400_000.0))-1 else 0L)
    }.getOrNull()
    fun stamp():String=when{
        dayOnly->lastDay()?.toString()?.takeIf{it>dateOnly}?.let{dateOnly+" to "+it} ?:dateOnly
        at<=0->""
        end<=at -> whenText(at)
        localDate(at).toLocalDate()==localDate(end).toLocalDate()->
            whenText(at)+" – "+localDate(end).format(DateTimeFormatter.ofPattern("h:mm a"))
        else -> whenText(at)+" to "+whenText(end)
    }
    val fingerprint:String by lazy {
        val fields=listOf(kind.name,account,uid,title,detail,people,at.toString(),end.toString(),state,link,modified.toString(),group,dateOnly)
        val value=JsonArray(fields.map{JsonPrimitive(it)}).toString()
        java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))
    }
}
// The saved record a reply cited, by the fingerprint it had then. A mail read or unread since is still that record.
fun citedRecord(rows:List<RecordItem>,print:String):RecordItem? = rows.firstOrNull{it.fingerprint==print}
    ?: rows.firstOrNull{it.kind==RecordSource.MAIL && it.copy(state=if(it.state=="Unread")"Message" else "Unread").fingerprint==print}
data class RecordBatch(val items:List<RecordItem>,val cursor:String?,val anchor:Long,val pages:Int=1)

internal fun JsonObject.word(vararg keys:String):String {
    for(k in keys)stringAt(k)?.trim()?.takeIf{it.isNotEmpty()}?.let{return it}
    return ""
}
internal fun JsonObject.child(name:String)=this[name] as? JsonObject ?:JsonObject(emptyMap())
internal fun JsonObject.nodes(name:String)=(this[name] as? JsonArray).orEmpty().mapNotNull{it as? JsonObject}
internal fun recordError():Nothing=throw RequestIssue("Composio returned an unfamiliar response. Saved records were kept.")
private val white=Regex("""[\s\p{Cc}\p{Cf}]+""")
internal fun String.plain(max:Int)=white.replace(this," ").trim().take(max)
private fun recordTime(raw:String):Long {
    if(raw.isBlank())return 0
    raw.toLongOrNull()?.let{return if(it in 1..9_999_999_999L)it*1000 else it}
    return runCatching{Instant.parse(raw).toEpochMilli()}.getOrNull()
        ?:runCatching{OffsetDateTime.parse(raw).toInstant().toEpochMilli()}.getOrNull()
        ?:runCatching{ZonedDateTime.parse(raw,DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()}.getOrNull()
        ?:runCatching{LocalDate.parse(raw).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()}.getOrDefault(0)
}
private fun recordDay(raw:String)=runCatching{LocalDate.parse(raw.take(10)).toString()}.getOrDefault("")
fun googleRecordLink(kind:RecordSource,url:String):String {
    if(url.length>1500 || url.any{it.isISOControl() || it=='\\'})return ""
    val u=url.toHttpUrlOrNull()?:return ""
    if(!u.isHttps || u.port!=443 || u.username.isNotEmpty() || u.password.isNotEmpty())return ""
    return when(kind){
        RecordSource.CALENDAR-> u.host in setOf("calendar.google.com","www.google.com") && u.encodedPath.startsWith("/calendar")
        RecordSource.MAIL->u.host=="mail.google.com" && u.encodedPath.startsWith("/mail/")
        RecordSource.TASKS->u.host=="tasks.google.com" && u.encodedPath.startsWith("/task/")
        else->false
    }.let{if(it)u.toString() else ""}
}

private fun JsonObject.entry(source:SourceAccount):RecordItem? {
    val uid=word("messageId","message_id","id","eventId","taskId")
    if(uid.length !in 1..512 || uid.any{it.isISOControl()})recordError()
    if(word("deleted")=="true" || word("status") in setOf("cancelled","canceled","deleted"))return null
    val updated=recordTime(word("updated","updatedAt"))
    return when(source.kind){
        RecordSource.MAIL->{
            val headers=(child("payload").nodes("headers")+nodes("headers")).associate{it.word("name").lowercase() to it.word("value")}
            val labels=((this["labelIds"] ?:this["label_ids"]) as? JsonArray).orEmpty().mapNotNull{(it as? JsonPrimitive)?.contentOrNull}
            if("TRASH" in labels || "SPAM" in labels)return null
            val thread=word("threadId","thread_id").take(256)
            val link=if(thread.matches(Regex("[a-fA-F0-9]{6,40}")))"https://mail.google.com/mail/#all/"+thread else ""
            val sent=word("internalDate","messageTimestamp","message_timestamp","date","timestampTime","timestamp")
            RecordItem(source.kind,source.id,uid,word("subject","Subject").ifBlank{child("preview").word("subject")}.ifBlank{headers["subject"].orEmpty()}.plain(220).ifBlank{"(No subject)"},
                word("snippet","preview","messagePreview").ifBlank{child("preview").word("body","snippet","text")}.ifBlank{word("messageText","message_text")}.plain(500),
                word("sender","from","From").ifBlank{headers["from"].orEmpty()}.plain(280),
                recordTime(sent.ifBlank{headers["date"].orEmpty()}),state=if("UNREAD" in labels)"Unread" else "Message",
                link=link,modified=updated,group=thread)
        }
        RecordSource.CALENDAR->{
            val start=child("start")
            val finish=child("end")
            val guests=nodes("attendees")
            val me=guests.firstOrNull{it.word("self")=="true"}
            val status=when {
                me?.word("responseStatus")=="declined"->"Declined"
                me?.word("responseStatus")=="needsAction"->"Invitation"
                me?.word("responseStatus")=="tentative" || word("status")=="tentative"->"Tentative"
                me?.word("responseStatus")=="accepted"->"Accepted"
                child("organizer").word("self")=="true"->"Organizing"
                else->"On calendar"
            }
            val names=(listOf(child("organizer"))+guests).map{it.word("displayName","email")}.filter{it.isNotEmpty()}.distinct().take(8)
            val detail=listOf(word("location"),word("description")).filter{it.isNotBlank()}.joinToString(" · ")
            RecordItem(source.kind,source.id,uid,word("summary","title").plain(220).ifBlank{"(Untitled event)"},
                detail.plain(500),names.joinToString(", ").plain(280),recordTime(start.word("dateTime","date")),
                recordTime(finish.word("dateTime","date")),status,googleRecordLink(source.kind,word("htmlLink")),
                updated,word("recurringEventId","iCalUID").take(256),recordDay(start.word("date")))
        }
        RecordSource.TASKS->{
            val due=recordDay(word("due"))
            RecordItem(source.kind,source.id,uid,word("title").plain(220).ifBlank{"(Untitled task)"},word("notes").plain(500),
                at=recordTime(due),state=if(word("status")=="completed")"Completed" else "Open",
                link=googleRecordLink(source.kind,word("webViewLink")),modified=updated,group=word("parent").take(256),dateOnly=due)
        }
        RecordSource.LOCAL->recordError()
    }
}

fun unpackRecords(payload:JsonObject,account:SourceAccount,anchor:Long):RecordBatch {
    if(payload["successful"]!=JsonPrimitive(true) || payload.word("error").isNotBlank())
        throw RequestIssue("Composio could not read "+account.kind.title+". Check the account and its permissions. Your saved records are unchanged.")
    val raw=payload["data"]
    val data=if(raw is JsonPrimitive && raw.isString)runCatching{Json.parseToJsonElement(raw.content)}.getOrNull() else raw
    val o=data as? JsonObject ?:recordError()
    val names=when(account.kind){
        RecordSource.MAIL->listOf("messages","emails","items")
        RecordSource.CALENDAR->listOf("items","events")
        RecordSource.TASKS->listOf("items","tasks")
        else->recordError()
    }
    val bucket=names.firstNotNullOfOrNull{o[it]} ?: if((o.word("resultSizeEstimate","total")== "0" ||
        o.word("kind") in setOf("calendar#events","tasks#tasks")) && o.word("nextPageToken").isEmpty())JsonArray(emptyList()) else recordError()
    val list=bucket as? JsonArray ?:recordError()
    if(list.size>250 || o.word("truncated","is_truncated")=="true" || o["error"] is JsonObject || o.word("error").isNotBlank())recordError()
    val cursor=o.word("nextPageToken","next_page_token").ifEmpty{null}
    if(cursor!=null && cursor.length>4096)recordError()
    return RecordBatch(list.mapNotNull{(it as? JsonObject ?:recordError()).entry(account)},cursor,anchor)
}
