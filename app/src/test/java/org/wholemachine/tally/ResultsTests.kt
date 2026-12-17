package org.wholemachine.tally

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

class ResultsTests {
    private val utc=ZoneId.of("UTC")
    private val png=byteArrayOf(0x89.toByte(),0x50,0x4E,0x47,0x0D,0x0A,0x1A,0x0A,0)
    private fun facts(origin:CodeOrigin?,input:String="day,minutes\nMon,31")=
        RunFacts("4f1c2d3e-0000-4000-8000-000000000000","chart my runs","print(2)",origin,"runs.csv",input,5,
            1_766_000_000_000L,1_766_000_005_000L).also{it.ended=1_766_000_013_000L}
    private fun kept(run:RunFacts,output:String="Fastest day: Tue",trimmed:Boolean=false,ended:Long=0L)=provenanceOf("r-1",1_766_000_020_000L,run,output,trimmed,
        listOf(ResultFile("chart.png",png.size.toLong(),sha256Hex(png),"image/png","passed","files/chart.png"),
            ResultFile("big.csv",11_000_000L,"","text/csv","not checked",note="Not brought back · over 10 MB")),ended,"0.12.0",20L)
    private fun JsonObject.at(vararg path:String):JsonPrimitive{
        var o=this
        for(k in path.dropLast(1))o=o[k]!!.jsonObject
        return o[path.last()]!!.jsonPrimitive
    }

    @Test fun provenanceRecordsTheRun(){
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",sha256Hex("abc".toByteArray()))
        val run=facts(CodeOrigin("Refuseless",MODEL,"print(1)").ran("print(2)"))
        val p=kept(run)
        assertEquals(RESULT_FORMAT,p.at("format").content)
        assertEquals("chart my runs",p.at("task").content)
        assertEquals("code.py",p.at("code","path").content)
        assertEquals(sha256Hex("print(2)".toByteArray()),p.at("code","sha256").content)
        assertEquals("drafted",p.at("code","origin").content)
        assertEquals("Refuseless",p.at("code","provider").content)
        assertEquals(MODEL,p.at("code","model").content)
        assertTrue(p.at("code","editedAfterDraft").boolean)
        assertEquals("runs.csv",p.at("input","name").content)
        assertEquals("input/runs.csv",p.at("input","path").content)
        assertEquals(18,p.at("input","size").int)
        assertEquals(sha256Hex("day,minutes\nMon,31".toByteArray()),p.at("input","sha256").content)
        assertEquals("/home/user/input/runs.csv",p.at("input","inComputer").content)
        assertEquals(sha256Hex("Fastest day: Tue".toByteArray()),p.at("output","sha256").content)
        assertFalse(p.at("output","trimmed").boolean)
        val files=p["files"]!!.jsonArray.map{it.jsonObject}
        assertEquals(listOf(true,false),files.map{it["kept"]!!.jsonPrimitive.boolean})
        assertEquals("files/chart.png",files[0]["path"]!!.jsonPrimitive.content)
        assertEquals(sha256Hex(png),files[0]["sha256"]!!.jsonPrimitive.content)
        assertEquals("passed",files[0]["check"]!!.jsonPrimitive.content)
        assertNull(files[1]["path"])
        assertEquals("Not brought back · over 10 MB",files[1]["note"]!!.jsonPrimitive.content)
        assertEquals(E2B_TEMPLATE,p.at("computer","template").content)
        assertFalse(p.at("computer","internet").boolean)
        assertEquals(5,p.at("computer","sessionLimitMinutes").int)
        assertEquals("2025-12-17T19:33:20Z",p.at("computer","sessionStarted").content)
        assertEquals("2025-12-17T19:33:33Z",p.at("computer","runEnded").content)
        assertEquals(JsonNull,p["computer"]!!.jsonObject["sessionEnded"])
        assertEquals("0.12.0",p.at("tally","version").content)
        assertNull(p["rerunOf"])
        // Read back: paths are only ever the kept-file shape.
        val listed=resultFiles(p)
        assertEquals(listOf("files/chart.png",""),listed.map{it.path})
        assertEquals("",resultFiles(buildJsonObject{putJsonArray("files"){addJsonObject{put("name","x");put("path","files/../../tally.db")}}}).single().path)
        assertEquals("Refuseless",resultOrigin(p,"print(2)")?.provider)
        assertTrue(resultOrigin(p,"print(2)")!!.edited)
    }

    @Test fun codeOriginAndHandWrittenRuns(){
        assertFalse(CodeOrigin("OpenAI","gpt-6.3-astra","print(1)").ran("print(1)").edited)
        assertTrue(CodeOrigin("OpenAI","gpt-6.3-astra","print(1)").ran("print(1) ").edited)
        // Run again keeps an earlier edit on record even when the code is unchanged since.
        assertTrue(CodeOrigin("OpenAI","gpt-6.3-astra","print(1)",edited=true).ran("print(1)").edited)
        val own=kept(facts(null,input="").also{it.problem="The run reached the session’s time limit."})
        assertEquals("written",own.at("code","origin").content)
        assertNull(own["code"]!!.jsonObject["provider"])
        assertEquals(JsonNull,own["input"])
        assertEquals("The run reached the session’s time limit.",own.at("problem").content)
        assertNull(resultOrigin(own,"print(2)"))
        val words=provenanceWords(own,utc)
        assertTrue(words.contains("You wrote or pasted the code. No model drafted it."))
        assertTrue(words.contains("No input."))
        assertTrue(words.contains("The run reported: The run reached the session’s time limit."))
    }

    @Test fun plainWordsAndTheAskLine(){
        val p=kept(facts(CodeOrigin("Refuseless",MODEL,"print(2)").ran("print(2)")),ended=1_766_000_030_000L)
        val words=provenanceWords(p,utc)
        assertTrue(words.toString(),words.contains("The code was drafted by Refuseless ($MODEL) and ran as drafted."))
        assertTrue(words.toString(),words.contains("Input: runs.csv, 18 bytes, read from /home/user/input/runs.csv."))
        assertTrue(words.toString(),words.any{it.contains("(code-interpreter-v1) with no internet access and a 5-minute session limit")})
        assertTrue(words.toString(),words.any{it.startsWith("The run started at ") && it.endsWith(" and took 8 seconds.")})
        assertTrue(words.toString(),words.any{it.startsWith("The session ended at ")})
        assertTrue(words.toString(),words.contains("1 of 2 files kept. The others weren’t brought back or failed the type check."))
        assertTrue(words.toString(),words.contains("Kept by Tally 0.12.0."))
        assertTrue(provenanceWords(kept(facts(null))).contains("The session was still open when this was kept."))
        val line=provenanceLine(p,utc)
        assertEquals("Kept workshop result from Dec 17, 2025: Python code drafted by Refuseless ($MODEL), input runs.csv (18 bytes), "+
            "run in a temporary E2B computer without internet, 1 file kept.",line)
        assertTrue(canShareOutput(line))
        assertTrue(provenanceLine(kept(facts(null,input="")),utc).contains("code written by the writer, no input"))
    }

    @Test fun outputIsCappedOnACharacter(){
        val wide="é".repeat(150_000)
        val cut=capUtf8(wide,RESULT_OUTPUT)
        assertEquals(RESULT_OUTPUT/2,cut.length)
        assertTrue(cut.toByteArray().size<=RESULT_OUTPUT)
        assertEquals("abc",capUtf8("abc",10))
        assertEquals("😀",capUtf8("😀😀",7))
        assertEquals("",capUtf8("😀",3))
        val shown=runText(listOf(RunLine("out","Fastest day: Tue (29 min)\n"),RunLine("err","a warning line\n"),RunLine("result","np.int64(93)")))
        assertEquals("Fastest day: Tue (29 min)\na warning line\nnp.int64(93)",shown)
        assertTrue(provenanceWords(kept(facts(null),output=cut,trimmed=true)).contains("Output: the first 200 KB was kept."))
    }

    @Test fun namesAndPaths(){
        assertTrue(resultPath("files/chart.png"))
        assertTrue(resultPath("files/my chart.png"))
        assertFalse(resultPath("files/../tally.db"))
        assertFalse(resultPath("files/a..png"))
        assertFalse(resultPath("../files/chart.png"))
        assertFalse(resultPath("provenance.json"))
        assertTrue(isResultId(UUID.randomUUID().toString()))
        assertFalse(isResultId("../x"))
        assertFalse(isResultId("4F1C2D3E-0000-4000-8000-000000000000"))
        assertEquals("SHA-256 ba7816bf8f01…",shortSha(sha256Hex("abc".toByteArray())))
        assertEquals("1 byte",bytesWord(1))
        assertEquals("2 KB",bytesWord(2048))
    }

    @Test fun keptChartsArentCountedAsPhotosInACopy(){
        // Keep a copy says "Saved … 3 photos" and the restore shows "… · 3 photos". A kept result's JPG chart isn't one.
        val id=UUID.randomUUID().toString()
        val names=listOf("tally.db","photos/a1.jpg","camera/$id/shot.jpg","camera/$id/shot.jpg.info","meetings/$id.mp3",
            "workshop-results/$id/provenance.json","workshop-results/$id/files/chart.jpg","workshop-results/$id/files/figure-1.jpg")
        assertTrue(names.all(CopyKeeper::allowed))
        assertEquals(2,names.count(CopyKeeper::isPhoto))
    }

    @Test fun monthlyMath(){
        // A session counts from its start to confirmed closure, in whole seconds, never beyond its limit.
        assertEquals(300L,sessionCharge(0L,-1L,300L))
        assertEquals(0L,sessionCharge(1_000L,0L,300L))
        assertEquals(43L,sessionCharge(1_000L,43_500L,300L))
        assertEquals(300L,sessionCharge(0L,400_000L,300L))
        assertEquals(0L,sessionCharge(5_000L,1_000L,300L))
        val now=1_766_000_000_000L
        assertEquals(300L,sessionSeconds(now+5*60_000L,now))
        assertEquals(120L,sessionSeconds(now+2*60_000L-40L,now))
        assertEquals("Used this month: 12 of 60 minutes",MonthUse(60,12*60L).usedLine())
        assertEquals("Used this month: 0 of 30 minutes",MonthUse(30,0L).usedLine())
        assertEquals("Used this month: 3 minutes",MonthUse(0,125L).usedLine())
        assertEquals("Used this month: 1 minute",MonthUse(0,1L).usedLine())
        // Review and run refuses when the rest of the month can't hold the whole session.
        assertNull(MonthUse(0,99_999L).refusal(10))
        assertNull(MonthUse(30,25*60L).refusal(5))
        assertNotNull(MonthUse(30,25*60L+1).refusal(5))
        assertEquals("Only 4 minutes left of this month’s workshop limit, fewer than the 5-minute session limit. Choose a shorter session or raise the monthly limit.",
            MonthUse(30,26*60L).refusal(5))
        assertNull(MonthUse(30,26*60L).refusal(2))
        // With 1 minute left not even the 2-minute session fits, so there is no shorter session to choose.
        assertEquals("Only 1 minute left of this month’s workshop limit, fewer than the 2-minute session limit. Raise the monthly limit, or wait until next month.",
            MonthUse(30,28*60L+30).refusal(2))
        assertEquals("Only 1 minute left of this month’s workshop limit, fewer than the 5-minute session limit. Raise the monthly limit, or wait until next month.",
            MonthUse(30,28*60L+30).refusal(5))
        assertTrue(MonthUse(30,28*60L).refusal(5)!!.endsWith("Choose a shorter session or raise the monthly limit."))
        assertEquals("This month’s workshop time is used up: 30 of 30 minutes. Raise the monthly limit, or wait until next month.",MonthUse(30,30*60L).refusal(2))
        assertEquals(0L,MonthUse(60,4000L).left)
        // used rounds up and left rounds down, so the two always add up to the limit.
        val u=MonthUse(60,55*60L+30)
        assertEquals(56L,u.usedMinutes)
        assertEquals(4L,u.left/60)
        // The month is the phone's own.
        val eve=ZonedDateTime.of(2026,12,31,23,30,0,0,ZoneId.of("America/New_York")).toInstant().toEpochMilli()
        assertEquals("2026-12",monthKey(eve,ZoneId.of("America/New_York")))
        assertEquals("2027-01",monthKey(eve,utc))
        assertEquals(listOf(0,30,60,120),MONTH_CHOICES)
    }
}
