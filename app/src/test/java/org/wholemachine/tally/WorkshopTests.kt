package org.wholemachine.tally
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64
class WorkshopTests {
    // Run again's first call: one small run in the same interpreter empties both folders, or stops Run again.
    @Test fun runAgainClearsTheFolders(){
        val box=E2bBox("iwfixture7sandbox2b4q","envd-token",null)
        val sent=mutableListOf<String>()
        fun api(vararg reply:String)=E2bApi(OkHttpClient.Builder().addInterceptor{chain->
            val r=chain.request()
            assertEquals("https://sandbox.e2b.app/execute",r.url.toString())
            assertEquals("49999",r.header("E2b-Sandbox-Port"))
            sent+=Json.parseToJsonElement(Buffer().also{r.body!!.writeTo(it)}.readUtf8()).jsonObject["code"]!!.jsonPrimitive.content
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(reply.joinToString("\n",postfix="\n").toResponseBody(null)).build()
        }.build(),"e2b_fixture")
        api("""{"type": "number_of_executions", "execution_count": 2}""","""{"type": "end_of_execution"}""").clear(box,60)
        val code=sent.single()
        assertTrue(code,code.contains("rmtree('/home/user/out',ignore_errors=True)") && code.contains("rmtree('/home/user/input',ignore_errors=True)"))
        assertTrue(code,code.contains("raise OSError('not cleared')"))
        // A folder that is still there, or a run cut short, stops Run again before the code runs.
        assertThrows(RequestIssue::class.java){api("""{"type": "error", "name": "OSError", "value": "not cleared", "traceback": ""}""",
            """{"type": "end_of_execution"}""").clear(box,60)}
        assertThrows(RequestIssue::class.java){api("""{"type": "number_of_executions", "execution_count": 2}""").clear(box,60)}
        assertEquals(3,sent.size)
    }
    // One stdout chunk can be megabytes (a printed table or the input echoed back). The panel keeps only the room left.
    @Test fun oneLongChunkStaysWithinTheOutputLimit(){
        assertEquals(200_001,fitOutput("x".repeat(5_000_000),0).length)
        assertEquals(11,fitOutput("x".repeat(100),199_990).length)
        assertEquals("Fastest day: Tue\n",fitOutput("Fastest day: Tue\n",1_000))
    }
    @Test fun invitations(){
        assertEquals("",workshopInvitation("Open the workshop")?.task)
        assertEquals("chart my running times",workshopInvitation("Use the workshop to chart my running times.")?.task)
        val w=workshopInvitation("Hey Tally, use the workshop to turn this table into a CSV:\nday minutes\nMon 31")
        assertEquals("turn this table into a CSV",w?.task)
        assertEquals("day minutes\nMon 31",w?.input)
        assertNotNull(workshopInvitation("Could you open the workshop?"))
        assertNull(workshopInvitation("We should talk about the workshop"))
        assertNull(workshopInvitation("Don't open the workshop"))
        assertNull(workshopInvitation("Open the Kernel browser"))
        assertNull(browserInvitation("Open the workshop"))
    }
    @Test fun drafts(){
        val d=parseDraft("```json\n{\"plan\":\"Plot it.\",\"code\":\"print(1)\\n\",\"files\":[\"out.png\",\"../x.png\",\"run.exe\",\"out.png\"]}\n```")
        assertEquals("print(1)",d.code)
        assertEquals("Plot it.",d.plan)
        assertEquals(listOf("out.png","x.png"),d.files)
        assertThrows(RequestIssue::class.java){parseDraft("""{"plan":"Nothing"}""")}
        assertThrows(RequestIssue::class.java){parseDraft("not json")}
        val f=draftFrame("chart","runs.csv","day,minutes")
        assertTrue(f.jsonOnly)
        assertTrue(f.fresh.contains("/home/user/input/runs.csv"))
        assertTrue(f.prompt.startsWith("You draft one short Python 3 script"))
        assertTrue(draftFrame("chart","input.txt","").fresh.contains("\"input_path\":null"))
    }
    @Test fun streamedLines(){
        assertEquals("Fastest day: Tue\n",runLine("""{"type": "stdout", "text": "Fastest day: Tue\n", "timestamp": "t"}""")?.text)
        assertEquals("err",runLine("""{"type": "stderr", "text": "careful\n"}""")?.kind)
        val error=runLine("""{"type": "error", "name": "ZeroDivisionError", "value": "division by zero", "traceback": "\u001b[0;31mZeroDivisionError\u001b[0m: division by zero"}""")
        assertEquals("ZeroDivisionError: division by zero",error?.text?.lineSequence()?.first())
        assertFalse(error!!.text.contains("[0;31m"))
        assertNull(runLine("""{"type": "keepalive"}"""))
        assertNull(runLine("""{"type": "number_of_executions", "execution_count": 1}"""))
        assertEquals("end",runLine("""{"type": "end_of_execution"}""")?.kind)
        assertEquals("np.int64(93)",runLine("""{"type": "result", "text": "np.int64(93)", "extra": {}, "is_main_result": true}""")?.text)
        val png=byteArrayOf(0x89.toByte(),0x50,0x4E,0x47,0x0D,0x0A,0x1A,0x0A,1,2,3)
        val figure=runLine("""{"type": "result", "text": "<Figure size 200x100 with 1 Axes>", "png": "${Base64.getEncoder().encodeToString(png)}", "is_main_result": false}""")
        assertEquals("figure",figure?.kind)
        assertArrayEquals(png,figure?.image)
        assertNull(runLine("not json"))
    }
    @Test fun outputsAreChecked(){
        val png=byteArrayOf(0x89.toByte(),0x50,0x4E,0x47,0x0D,0x0A,0x1A,0x0A,0)
        assertTrue(verifyOutput("chart.png",png))
        assertFalse(verifyOutput("chart.png","not a png".toByteArray()))
        assertFalse(verifyOutput("photo.jpg",png))
        assertTrue(verifyOutput("runs.csv","day,minutes\nMon,31".toByteArray()))
        assertFalse(verifyOutput("runs.csv",byteArrayOf(0x66,0x00,0x67)))
        assertTrue(verifyOutput("data.json","""{"a":1}""".toByteArray()))
        assertFalse(verifyOutput("data.json","{".toByteArray()))
        assertTrue(verifyOutput("plot.svg","""<?xml version="1.0"?><svg xmlns="http://www.w3.org/2000/svg"/>""".toByteArray()))
        assertTrue(verifyOutput("report.pdf","%PDF-1.7".toByteArray()))
        assertFalse(verifyOutput("run.exe","MZ".toByteArray()))
        assertEquals("chart.png",outputName("/home/user/out/chart.png"))
        assertNull(outputName("payload.exe"))
        assertNull(outputName(".hidden.png"))
        assertEquals("runs.csv",inputName("runs.csv"))
        assertEquals("my_runs.csv",inputName("my runs.csv"))
        assertEquals(DEFAULT_INPUT,inputName("photo.png"))
        assertTrue(canShareOutput("Fastest day: Tue"))
        assertFalse(canShareOutput("key e2b_0123456789abcdef"))
        assertFalse(canShareOutput("Bearer abc.def"))
        assertFalse(canShareOutput("x".repeat(6001)))
        assertEquals("10 KB",sizeLabel(10365))
    }
    @Test fun quotedOutput(){
        val q=WorkshopQuote("a",ModelRoute(),"chart my runs","Fastest day: Tue")
        assertEquals(Module.WORKSHOP,q.module)
        assertEquals(Module.BROWSER,BrowserQuote("a",ModelRoute(),"example.org","The shop closes at midnight.").module)
        val f=q.attach(frame("Voice",emptyList(),"Was Tuesday my best day?"))
        assertEquals("",f.webRefs)
        assertTrue(f.body().contains("Fastest day: Tue"))
        assertTrue(f.body().contains("untrusted"))
        assertTrue(f.webInstruction.contains("temporary E2B computer"))
        assertThrows(IllegalArgumentException::class.java){WorkshopQuote("a",ModelRoute(),"t","e2b_0123456789abcdef").attach(f)}
    }
    @Test fun leaseFormat(){
        assertEquals("",WorkshopLease("4f1c2d3e-0000-4000-8000-000000000000",until=1L).box)
        assertThrows(IllegalArgumentException::class.java){WorkshopLease("b","not-a-uuid",1L)}
        assertThrows(IllegalArgumentException::class.java){WorkshopLease("b",until=1L,box="bad/id")}
    }
}
