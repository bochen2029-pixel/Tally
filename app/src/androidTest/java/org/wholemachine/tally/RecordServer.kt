package org.wholemachine.tally

import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

class RecordServer {
    @Volatile var fail=false
    @Volatile var changed=false
    @Volatile var inactive=false
    @Volatile var reads=0
    fun answer(r:Request):Response{
        check(r.header("x-api-key")=="test-connector")
        check(r.header("Authorization")==null && r.url.isHttps && r.url.port==443 && r.url.host=="backend.composio.dev")
        val path=r.url.encodedPath.removePrefix("/api/v3.1/")
        var status=200
        val content=when(path){
            "connected_accounts"->{
                check(r.method=="GET" && r.url.queryParameter("user_ids")=="night-shelf")
                buildJsonObject{ putJsonArray("items"){
                    for(kind in RecordSource.connected){
                        addJsonObject{
                            put("id","ca_"+kind.slug)
                            putJsonObject("toolkit"){put("slug",kind.slug)}
                            put("user_id","night-shelf");put("status",if(inactive)"EXPIRED" else "ACTIVE")
                            put("alias",when(kind){
                                RecordSource.MAIL->"Bookshop"
                                RecordSource.CALENDAR->"Shop calendar"
                                else->"Opening list"
                            })
                        }
                    }
                    addJsonObject{
                        put("id","ca_someone");put("status","ACTIVE");put("user_id","another")
                        putJsonObject("toolkit"){put("slug","gmail")}
                    }
                }}.toString()
            }
            "tool_router/session"->"""{"session_id":"trs_fixture"}"""
            "tool_router/session/trs_fixture/link"->"""{"redirect_url":"https://app.composio.dev/link/lt_sample"}"""
            else->{
                val kind=RecordSource.connected.single{path=="tools/execute/"+it.action}
                val buf=Buffer()
                r.body!!.writeTo(buf)
                val json=Json.parseToJsonElement(buf.readUtf8()).jsonObject
                check(r.method=="POST" && json.word("user_id")=="night-shelf")
                check(json.word("connected_account_id")=="ca_"+kind.slug)
                val a=json.child("arguments")
                reads++
                if(fail)status=503
                val records=when(kind){
                    RecordSource.MAIL->{
                        check(a.word("include_payload")=="false" && a["label_ids"].toString()=="""["INBOX"]""")
                        when{
                            changed->"""{"messages":[]}"""
                            a.word("page_token")=="second"->"""{"messages":[{"messageId":"mail-old","subject":"Lamp inventory","snippet":"Two brass lamps."}]}"""
                            else->"""{"nextPageToken":"second","messages":[{"messageId":"mail-1","subject":"Bookshop delivery","sender":"Ada Mills","messageTimestamp":"2026-12-15T14:20:00Z","preview":{"body":"Could we bring the shelves over on Friday instead?"},"threadId":"abc1248f","labelIds":["INBOX","UNREAD"]}]}"""
                        }
                    }
                    RecordSource.CALENDAR->{
                        check(a.word("calendarId")=="primary" && a.word("timeMin").isNotBlank())
                        val s=if(changed)"accepted" else "needsAction"
                        """{"items":[{"id":"event-1","summary":"Bookshop delivery window","location":"North entrance","start":{"dateTime":"2026-12-18T16:00:00Z"},"end":{"dateTime":"2026-12-18T17:00:00Z"},"status":"confirmed","attendees":[{"self":true,"responseStatus":"$s"},{"displayName":"Ada Mills"}],"htmlLink":"https://calendar.google.com/calendar/event?eid=Example"}]}"""
                    }
                    RecordSource.TASKS->{
                        check(a.word("tasklist_id")=="@default")
                        """{"items":[{"id":"task-1","title":"Bookshop van rental","notes":"Confirm the delivery date before booking.","due":"2026-12-17T00:00:00Z","status":"needsAction"}]}"""
                    }
                    else->error("Unrecognized operation")
                }
                """{"successful":true,"data":$records,"error":null}"""
            }
        }
        return Response.Builder().request(r).protocol(Protocol.HTTP_1_1).message("fixture").code(status)
            .body(content.toResponseBody("application/json".toMediaType())).build()
    }
}
