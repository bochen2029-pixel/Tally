package org.wholemachine.tally

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

// OpenRouter as the fixture serves it: a list without Tally's suggestion, then streamed letters.
// TallyRunner's network() hands every openrouter.ai request here.
val openRouterKey="sk-or-"+"v1-"+"0123456789abcdef".repeat(4)
fun openRouterFixture(app:Fixtures,req:Request):Response{
    check(req.header("Authorization")=="Bearer "+openRouterKey)
    val text=when(req.url.encodedPath){
        "/api/v1/models"->{
            check(req.method=="GET" && req.body==null)
            """{"data":[{"id":"openai/gpt-image-2","architecture":{"output_modalities":["image","text"]}},"""+
                """{"id":"~anthropic/claude-sonnet-latest","architecture":{"output_modalities":["text"]}},"""+
                """{"id":"z-ai/glm-5.3","architecture":{"output_modalities":["text"]}}]}"""
        }
        "/api/v1/chat/completions"->{
            val b=Buffer()
            req.body!!.writeTo(b)
            val raw=b.readUtf8()
            val sent=Json.parseToJsonElement(raw).jsonObject
            check("stream_options" !in sent && "reasoning_effort" !in sent)
            // A decision arrives whole; only letters stream.
            if(sent["stream"]==JsonPrimitive(false))"""{"choices":[{"message":{"content":"{\"action\":\"reply\"}"},"finish_reason":"stop"}]}"""
            else{
                app.lastBody=raw
                ": OPENROUTER PROCESSING\n\n"+
                    "data: "+"""{"choices":[{"delta":{"reasoning":"PRIVATE"}}]}"""+"\n\n"+
                    "data: "+"""{"choices":[{"delta":{"content":"Still here, by way of OpenRouter."},"finish_reason":"stop"}]}"""+"\n\n"+
                    "data: "+"""{"choices":[],"usage":{"prompt_tokens":40,"completion_tokens":8}}"""+"\n\ndata: [DONE]\n\n"
            }
        }
        else->error("Unexpected OpenRouter path")
    }
    return Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
        .body(text.toResponseBody((if(text.startsWith("{"))"application/json" else "text/event-stream").toMediaType())).build()
}

@RunWith(AndroidJUnit4::class)
class KeyChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    val db=app.tape
    val model get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    fun waitFor(f:()->Boolean)=ui.waitUntil(24000L){f()}
    fun tap(s:String){
        waitFor{ui.onAllNodes(hasText(s) and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(hasText(s) and isEnabled()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
    }
    @After fun restore(){
        app.switches.save(emptySet())
        db.clearKey()
        db.settings(null,"Test chat","test-chat")
        app.changed()
    }
    // Paste a key Tally recognizes, confirm once, and write: destination, wire, a listed model and Auto effort.
    @Test fun aPastedKeyWorksAfterOneConfirmation(){
        val vm=model
        app.switches.save(emptySet())
        db.configure("typed","0")
        val id=db.settings(null,vm.seed,"test-chat","Tally")
        app.changed()
        waitFor{vm.book?.id==id}
        ui.onNodeWithContentDescription("Settings").performSemanticsAction(SemanticsActions.OnClick)
        val before=app.callsByDestination.size
        ui.onNodeWithTag("key").performTextReplacement(openRouterKey)
        waitFor{vm.route.host==ModelHost.OPENROUTER}
        assertTrue(ui.onAllNodesWithText("OpenRouter · Detected").fetchSemanticsNodes().isNotEmpty())
        assertEquals(before,app.callsByDestination.size)
        tap("Save changes")
        waitFor{ui.onAllNodesWithText("Tally first sends this key alone",substring=true).fetchSemanticsNodes().isNotEmpty()}
        assertEquals(before,app.callsByDestination.size)
        tap("Save connection")
        waitFor{vm.page==Page.CHAT && !vm.busy && db.account()?.route?.host==ModelHost.OPENROUTER}
        // The suggestion isn't offered to this key, so a listed chat model is kept; the image model is passed over.
        val r=db.account()!!.route
        assertEquals("~anthropic/claude-sonnet-latest",r.model)
        assertEquals("auto",r.effort)
        assertEquals(Wire.CHAT,r.protocol)
        assertEquals("https://openrouter.ai/api/v1",r.address())
        assertEquals(openRouterKey,db.account()!!.key)
        assertEquals(listOf("openrouter.ai/api/v1/models"),app.callsByDestination.drop(before))
        ui.onNodeWithTag("letter").performTextReplacement("Are you there?")
        ui.onNodeWithContentDescription("Send").performSemanticsAction(SemanticsActions.OnClick)
        waitFor{!vm.sending && db.load(id).letters.lastOrNull()?.answer=="Still here, by way of OpenRouter."}
        assertEquals("openrouter.ai/api/v1/chat/completions",app.callsByDestination.last())
        assertTrue(app.lastBody.contains("\"model\":\"~anthropic/claude-sonnet-latest\"") && app.lastBody.contains("Are you there?"))
        assertFalse(app.lastBody.contains(openRouterKey))
        assertTrue(db.load(id).letters.none{it.answer?.contains("PRIVATE")==true})
        assertTrue(db.checkChain()>0)
    }
}
