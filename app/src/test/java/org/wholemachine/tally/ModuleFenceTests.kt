package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.io.File

// The module fence (design-014 §2.3). A feature's own words appear only in its own files (sources and tests, matched by
// file name below), Features.kt and Schema.kt. Removing a feature then means deleting its files and its lines in
// Features.all, the Module enum (with any requires() line) and the Page enum; nothing else should fail to compile.
// What still leaks today is LEFTOVERS: per feature and file, the number of lines that carry its words. Those numbers
// only shrink. A lane that moves code may lower them, never raise them or add a file; the lead tightens them at
// integration from the map this test prints. Comments, strings and test names don't count. Core names that carry a
// feature's word (the schema's creators, the between-turns rule errandMayFollow in Agenda.kt) don't count either, and
// Unattended and quietly() in Quiet.kt are the core background gate, not words of quiet hours.
// The device checks and the guide's scenes (androidTest) are fenced the same way, with their own leftovers (design-015,
// lane quality): a feature's checks and its shot file (<prefix>Shots.kt, with its GuideFixture) go by its names, and a
// few checks named otherwise by checks (LaterChecks is letters by post's).
class ModuleFenceTests {
    private class Fence(val id:String,val files:List<String>,vararg words:String,val checks:List<String> = emptyList()){
        val words=Regex(words.joinToString("|"))
        fun owns(name:String)=files.any{Regex(it+"""\w*\.kt""").matches(name)}
        fun ownsCheck(name:String)=owns(name) || checks.any{Regex(it+"""\w*\.kt""").matches(name)}
    }
    private val fences=listOf(
        Fence("y2k",listOf("Y2k","BackSearch","Relic"),"""\bModule\.Y2K\b""","""\b(?:Y2kEra|RelicKeys|BackSearch\w*|backSearch\w*|relicBody|relicLetter|relicDecoded|y2kMoment)\b"""),
        Fence("postbox",listOf("Postbox","PostLater"),"""\bModule\.POSTBOX\b""","""\bPage\.OUTBOX\b""",
            """\b\w*(?:Postbox|PostLater|PostStore|PostWorker|PostSeed|PostCards?|PostHold|Outbox)\w*""","""\b(?:postLater|outbox|postbox)\w*"""),
        Fence("kernel",listOf("Kernel"),"""\bModule\.BROWSER\b""","""\bPage\.BROWSER\b""","""\b\w*(?:Kernel|Browser)\w*""",
            """\bkernel\w*""","""\bbrowser(?:s|Invitation|Address)\b"""),
        Fence("wagers",listOf("Wager"),"""\bModule\.WAGERS\b""","""\bPage\.TALLY\b""","""\b\w*Wager\w*""","""\bwager\w*""","""\bWAGER_\w+""",
            """\b(?:KeepBet|draftBet|replyBet|TallyPage|openTally)\b""",checks=listOf("TallyChecks")),
        Fence("volume",listOf("Volume"),"""\bPage\.BOOK\b""",
            """\b(?:BoundVolume|VolumeState|VolumeModel|VolumeRange|VolumePaper|VolumeOptions|BookPage|bindVolume)\b""",
            """\bvolume[A-Z]\w*""","""\bVOLUME_\w+"""),
        Fence("chapters",listOf("Chapter"),"""\bModule\.CHAPTERS\b""","""\bPage\.CHAPTERS\b""","""\b\w*Chapter\w*""","""\bchapter\w*""",
            """\bCHAPTER_\w+"""),
        Fence("lookback",listOf("Lookback"),"""\bPage\.YEAR\b""","""\b\w*(?:Lookback|OnThisDay|YearPage|YearLook)\w*""",
            """\b(?:lookback|onThisDay)\w*""","""\bLook(?:Wagers|Game|Meetings|Record|Kind|Letter|Span|Quote|Recalled|Excerpt)\b""",
            """\blook[A-Z]\w*""","""\byear(?:Look|Wagers|Games|Meetings)\b""","""\b(?:outgoingMark|isLookback)\b""","""\bLOOK(?:BACK)?_\w+"""),
        Fence("workshop",listOf("Workshop","Results","ResultStore"),"""\bModule\.WORKSHOP\b""","""\bPage\.(?:WORKSHOP|RESULTS)\b""",
            """\b\w*Workshop\w*""","""\bworkshop\w*""","""\bWORKSHOP_\w+""","""\bE2[bB]\w*""","""\bResult(?:Store|sPage|sModel|Row|File)\b""",
            """\bSavedResult\b""","""\b(?:resultsReady|resultShare|askAboutResult|canShareOutput|isResultId|RESULTS_DIR)\b"""),
        Fence("consult",listOf("Consult"),"""\bModule\.CONSULT\b""","""\bPage\.CONSULT\b""","""\b\w*(?:Consult|Specialist)\w*""",
            """\b(?:consult|specialist)\w*""","""\b(?:CONSULT|SPECIALIST)_\w+"""),
        Fence("errands",listOf("Errand"),"""\bModule\.ERRANDS\b""","""\bPage\.ERRANDS\b""","""\b\w*Errand\w*""","""\berrand\w*""",
            """\bERRAND_\w+"""),
        // Android's BroadcastReceiver.goAsync() is no word of Go's.
        Fence("go",listOf("Go"),"""\bModule\.GO\b""","""\bPage\.GO\b""","""\b\w*Go(?:[A-Z]\w*)?\b""","""\bgo(?!Async\b)[A-Z]\w*""","""\.go\b""",
            """\bGO_\w+""","""\bGoban\b""","""\bBoard\w*""","""\bboard(?:ed|[A-Z]\w*)\b"""),
        Fence("records",listOf("Record(?!ing)","RecordsDialog","ConnectedReader","ConnectionTests"),
            """\bModule\.(?:RECORDS|CONNECTED)\b""","""\bRecord(?!ing|VoiceOver\b)\w*""","""\brecord(?!ingRefs\b|Refs\b|ing\w*\b)[A-Z]\w*""",
            """\b\w+Records\b""","""\brecords(?:Window)?\b""","""\bConnectedReader\b"""),
        Fence("meetings",listOf("Meeting","Invitation","Archive","RecordingIndex","RoomFloor","Debrief","Listener","ChangeBrief"),
            """\bModule\.(?:MEETING|INVITES|ROOM|ARCHIVE|PROMPTER|WATCH)\b""","""\bPage\.(?:MEET|MEETING_OPTIONS)\b""",
            """\b\w*Meeting\w*""","""\bmeeting\w*""",checks=listOf("RecordingChecks","RoomChecks","SpokenMeetingChecks")),
        Fence("bypost",listOf("ByPost","LaterTests"),"""\bModule\.LATER\b""",
            """\b(?:LaterSetting|LaterReceipt|laterDue|asksTonight|morningAfter|LONG_LETTER|notifyLetter)\b""",checks=listOf("LaterChecks")),
        Fence("agenda",listOf("Agenda","Wakes","CalendarUi"),"""\bModule\.(?:SCHEDULE|FIRST)\b""","""\bPage\.AGENDA\b""",
            """\b\w*Agenda\w*""","""\bWakes\b""","""\b(?:ConsiderWorker|AddItem)\b"""),
        Fence("checkin",listOf("Checkin"),"""\bModule\.CHECKIN\b""","""\bPage\.CHECKIN\b""","""\b\w*Checkin\w*""","""\bcheckin[A-Z]\w*"""),
        Fence("quiet",listOf("Quiet"),"""\bPage\.QUIET\b""","""\bQuiet[A-Z]\w*""","""\bquietNote\b"""),
        Fence("trial",listOf("Trial"),"""\bModule\.TRIAL\b""","""\bPage\.TRIAL\b""","""\b\w*(?:Trial|TryVoice)\w*""","""\btrial\w*""",
            """\bTRIAL_\w+"""),
        Fence("enclose",listOf("Enclos"),"""\bModule\.ENCLOSE\b""","""\b\w*Enclos\w*""","""\benclos(?!ure\b)\w*""",
            """\b(?:ENCLOSE|ENCLOSURES?|STAGED_ENCLOSURES?)\w*""","""\bonWire\b"""),
    )
    private val everyone=setOf("Features.kt","Schema.kt","ModuleFenceTests.kt")
    private val coreNames=Regex("""\b(?:createRecordCache|createGoGames|createWagers|createUsage|createErrands|createResults|errandMayFollow)\b""")

    // Base 014 (from next 77a7cf6 plus the base commit: 182 entries, 584 lines), lowered by lane shell (the loops of design
    // §2.2) and at integration, after keep, world and View context moved to the registry and the note. Only shrink.
    private val leftovers:Map<String,Map<String,Int>> = mapOf(
        "agenda" to mapOf("Chat.kt" to 2,"ErrandWork.kt" to 2,"HomeModel.kt" to 16,"MainActivity.kt" to 3,
            "MemoryPage.kt" to 2,"Postbox.kt" to 2,"RecordConnections.kt" to 1,"RecordsDialog.kt" to 1,
            "Switches.kt" to 4,"TurnTaking.kt" to 2,"VoiceService.kt" to 4),
        "bypost" to mapOf("HomeModel.kt" to 1,"Participation.kt" to 1,"Postbox.kt" to 1,"QuietTests.kt" to 2,
            "Switches.kt" to 1,"TurnTaking.kt" to 5,"TurnUi.kt" to 2,"Widget.kt" to 1),
        "checkin" to mapOf("Switches.kt" to 1),
        "chapters" to mapOf("Volume.kt" to 4,"VolumePress.kt" to 3,"VolumeText.kt" to 3),
        "consult" to mapOf("Enclosures.kt" to 1,"Trial.kt" to 2),
        "enclose" to mapOf("Chat.kt" to 8,"Exchange.kt" to 1,"GoTalkUi.kt" to 2,"HomeModel.kt" to 9,
            "PhotoTools.kt" to 2,"PostLater.kt" to 6,"Postbox.kt" to 2,"Switches.kt" to 1,"Tape.kt" to 1,
            "VoiceUi.kt" to 1,"VolumePress.kt" to 1,"VolumeText.kt" to 1),
        "errands" to mapOf("Lookback.kt" to 2,"LookbackTests.kt" to 2,"LookbackText.kt" to 3,"Tape.kt" to 1),
        "go" to mapOf("Lookback.kt" to 3,"LookbackTests.kt" to 5,"LookbackText.kt" to 4,"MainActivity.kt" to 1,
            "QcTests.kt" to 8,"QuickActions.kt" to 3,"Quiet.kt" to 1,"Transport.kt" to 1,"VoiceService.kt" to 1),
        "kernel" to mapOf("Consult.kt" to 1,"ConsultTests.kt" to 1,"Enclosures.kt" to 1,"HomeModel.kt" to 1,
            "QuickActions.kt" to 1,"Transport.kt" to 1,"VoiceService.kt" to 3,"WorkshopBox.kt" to 1,
            "WorkshopTests.kt" to 2),
        "lookback" to mapOf("Tape.kt" to 2),
        "meetings" to mapOf("Backup.kt" to 10,"Chat.kt" to 6,"Consult.kt" to 2,"CopyKeeper.kt" to 4,"GoTalkUi.kt" to 2,
            "HomeModel.kt" to 18,"Lookback.kt" to 7,"LookbackTests.kt" to 5,"LookbackText.kt" to 5,
            "MainActivity.kt" to 10,"PostLater.kt" to 4,"Postbox.kt" to 1,"ProviderPanel.kt" to 1,"QcTests.kt" to 1,
            "QuickActions.kt" to 6,"RecordsDialog.kt" to 1,"Switches.kt" to 12,"Transport.kt" to 6,"TurnTaking.kt" to 3,
            "VoiceService.kt" to 10,"VoiceUi.kt" to 1,"Wagers.kt" to 1,"Wakes.kt" to 1),
        "quiet" to mapOf("ByPost.kt" to 1,"GoPage.kt" to 1,"Setup.kt" to 1),
        "records" to mapOf("CalendarUi.kt" to 1,"Chat.kt" to 1,"ErrandTests.kt" to 11,"ErrandText.kt" to 6,
            "ErrandWork.kt" to 21,"Errands.kt" to 8,"HomeModel.kt" to 10,"MainActivity.kt" to 2,"Switches.kt" to 1,
            "Transport.kt" to 1,"VoiceService.kt" to 1,"VoiceUi.kt" to 1,"WebDecision.kt" to 1,"WebRequests.kt" to 1),
        "volume" to mapOf("ChapterTests.kt" to 15,"ChapterText.kt" to 3,"Chapters.kt" to 7,"EncloseTests.kt" to 1,
            "Lookback.kt" to 1),
        "wagers" to mapOf("Lookback.kt" to 7,"LookbackTests.kt" to 10,"LookbackText.kt" to 6,"Tape.kt" to 1),
        "workshop" to mapOf("Consult.kt" to 4,"ConsultTests.kt" to 1,"Enclosures.kt" to 2),
    )
    // androidTest (design-015): what still leaks once GuideShots became GuideKit and a shot file per feature. TallyRunner's
    // fixtures, core checks that drive a feature and the bound volume of the chapters scene. Only shrink.
    private val deviceLeftovers:Map<String,Map<String,Int>> = mapOf(
        "agenda" to mapOf("PhoneChecks.kt" to 5,"WorldChecks.kt" to 3),
        "bypost" to mapOf("QuietChecks.kt" to 1),
        "chapters" to mapOf("TallyRunner.kt" to 1),
        "go" to mapOf("TallyRunner.kt" to 6,"WorldChecks.kt" to 5),
        "kernel" to mapOf("TallyRunner.kt" to 2),
        "meetings" to mapOf("BackupChecks.kt" to 5,"TallyRunner.kt" to 6),
        "records" to mapOf("ErrandChecks.kt" to 1,"TallyRunner.kt" to 2),
        "volume" to mapOf("ChapterChecks.kt" to 7,"ChapterShots.kt" to 3),
        "workshop" to mapOf("TallyRunner.kt" to 3),
    )

    private val root=listOf(File("src"),File("app/src")).first{File(it,"main/java/org/wholemachine/tally").isDirectory}
    private val main=File(root,"main/java/org/wholemachine/tally")
    private val tests=File(root,"test/java/org/wholemachine/tally")
    private val device=File(root,"androidTest/java/org/wholemachine/tally")

    // Code only: comments, strings and characters become spaces, so lines keep their numbers.
    private fun codeOnly(text:String):String{
        val out=StringBuilder(text.length)
        fun blank(from:Int,to:Int){for(k in from until to)out.append(if(text[k]=='\n')'\n' else ' ')}
        var i=0
        while(i<text.length){
            when{
                text.startsWith("//",i)->{val j=text.indexOf('\n',i).let{if(it<0)text.length else it};blank(i,j);i=j}
                text.startsWith("/*",i)->{val j=text.indexOf("*/",i+2).let{if(it<0)text.length else it+2};blank(i,j);i=j}
                text.startsWith("\"\"\"",i)->{
                    var j=text.indexOf("\"\"\"",i+3).let{if(it<0)text.length else it+3}
                    while(j<text.length && text[j]=='"')j++
                    blank(i,j);i=j
                }
                text[i]=='"' || text[i]=='\''->{
                    val q=text[i]
                    var j=i+1
                    while(j<text.length && text[j]!=q && text[j]!='\n')j+=if(text[j]=='\\')2 else 1
                    j=minOf(j+1,text.length)
                    blank(i,j);i=j
                }
                else->{out.append(text[i]);i++}
            }
        }
        return out.toString()
    }

    private class Hit(val line:Int,val code:String)
    // "id File.kt" to the lines of that file that carry the feature's words: main and test, or androidTest (checks).
    private fun scan(checks:Boolean=false):Map<String,List<Hit>>{
        val found=sortedMapOf<String,List<Hit>>()
        for(dir in if(checks)listOf(device) else listOf(main,tests))for(file in dir.listFiles().orEmpty().filter{it.name.endsWith(".kt")}.sortedBy{it.name}){
            if(file.name in everyone)continue
            var code=codeOnly(file.readText())
            if(dir!=main)code=code.replace(Regex("""\bfun\s+\w+"""),"fun _")
            val lines=code.replace(coreNames,"_").split('\n')
            for(f in fences){
                if(if(checks)f.ownsCheck(file.name) else f.owns(file.name))continue
                val hits=lines.withIndex().filter{f.words.containsMatchIn(it.value)}.map{Hit(it.index+1,it.value.trim())}
                if(hits.isNotEmpty())found[f.id+" "+file.name]=hits
            }
        }
        return found
    }

    private fun printed(found:Map<String,List<Hit>>)=found.entries.groupBy{it.key.substringBefore(' ')}.entries.joinToString("\n"){(id,files)->
        "        \"$id\" to mapOf("+files.joinToString(","){"\""+it.key.substringAfter(' ')+"\" to "+it.value.size}+"),"
    }
    private fun fence(found:Map<String,List<Hit>>,allowed:Map<String,Map<String,Int>>,where:String,move:String,map:String){
        fun limit(key:String)=allowed[key.substringBefore(' ')]?.get(key.substringAfter(' ')) ?:0
        val grown=found.filter{(key,hits)->hits.size>limit(key)}
        if(grown.isEmpty())return
        fail(buildString{
            appendLine("A feature's words reached $where outside it. $move Lines that carry them now:")
            for((key,hits) in grown){
                appendLine("  $key: ${hits.size} lines, ${limit(key)} allowed")
                for(h in hits.take(8))appendLine("    ${h.line}: ${h.code.take(110)}")
            }
            appendLine("Every count now (for the lead, to tighten $map):")
            append(printed(found))
        })
    }

    @Test fun featureWordsStayInTheirOwnFiles()=fence(scan(),leftovers,"a file","Move the code into the feature (its "+
        "<Name>Feature.kt hook or its\nown files), or into core without the feature's words.","LEFTOVERS")

    // design-015: removing a feature deletes its checks and its shot file and touches no other androidTest file. A core
    // scene that shows features (Tally's world) seeds them through their GuideFixture.
    @Test fun checksAndGuideScenesStayInTheirOwnFiles()=fence(scan(checks=true),deviceLeftovers,"an androidTest file",
        "Move the check into the feature's own\nchecks, or the scene into its <prefix>Shots.kt (a core scene reaches it through the "+
            "feature's GuideFixture).","deviceLeftovers")

    // GuideKit finds a feature's fixture by its registry object's name (WagersFeature: WagersGuide). One named otherwise,
    // or kept outside the feature's own files, would never run.
    @Test fun guideFixturesAreNamedForTheirFeature(){
        val fixture=Regex("""\bobject\s+(\w+)\s*:\s*GuideFixture\b""")
        val names=Features.all.associateBy{it::class.simpleName!!.removeSuffix("Feature")+"Guide"}
        val found=device.listFiles().orEmpty().filter{it.name.endsWith(".kt")}.flatMap{file->
            fixture.findAll(codeOnly(file.readText())).map{it.groupValues[1] to file.name}.toList()}
        assertTrue("some feature has a guide fixture",found.isNotEmpty())
        for((name,file) in found){
            val f=names[name]
            assertNotNull("$name in $file is named for no feature (WagersFeature: WagersGuide)",f)
            assertTrue("$name lives in $file, outside ${f!!.id}'s files",fences.first{it.id==f.id}.ownsCheck(file))
        }
    }

    @Test fun everyFeatureIsFencedAndHasItsOwnFile(){
        val ids=Features.all.map{it.id}
        assertEquals("ids are unique",ids.size,ids.toSet().size)
        // A fence may outlive its feature: removing one (its files, its line in Features.all, its Module and Page entries)
        // leaves its words nowhere, so its fence and leftovers here need no edit.
        assertEquals("every registered feature is fenced",emptyList<String>(),ids-fences.map{it.id}.toSet())
        for(f in Features.all){
            val name=f::class.simpleName+".kt"
            assertTrue("$name exists",File(main,name).isFile)
            assertTrue("$name belongs to ${f.id}",fences.first{it.id==f.id}.owns(name))
            assertTrue("${f.id} is lower case",f.id=="y2k" || f.id.matches(Regex("[a-z]+")))
        }
        assertEquals("leftovers name only fenced features",emptySet<String>(),leftovers.keys-fences.map{it.id}.toSet())
        assertEquals("device leftovers name only fenced features",emptySet<String>(),deviceLeftovers.keys-fences.map{it.id}.toSet())
    }

    // The scanner itself: code counts; comments, strings and characters don't, and files belong by name.
    @Test fun onlyCodeCounts(){
        val errands=fences.first{it.id=="errands"}
        val code=codeOnly("val a=ErrandStore(app) // ErrandStore\nval b=\"ErrandStore \$x\" + 'E'\n/* ErrandStore\n ErrandStore */ val c=1\n"+
            "val d=\"\"\"\nErrandStore\n\"\"\"")
        assertEquals(listOf(true,false,false,false,false,false,false),code.split('\n').map{errands.words.containsMatchIn(it)})
        assertTrue(errands.owns("ErrandsWorld.kt") && errands.owns("ErrandTests.kt") && errands.owns("ErrandsFeature.kt"))
        assertFalse(errands.owns("Chat.kt"))
        assertFalse(fences.first{it.id=="records"}.owns("RecordingIndex.kt"))
        assertTrue(fences.first{it.id=="meetings"}.owns("RecordingIndex.kt"))
        // androidTest: a feature's checks and shot file go by its names, a few checks by their own; the kit is core.
        assertTrue(errands.ownsCheck("ErrandShots.kt") && errands.ownsCheck("ErrandsWorldChecks.kt"))
        val bypost=fences.first{it.id=="bypost"}
        assertTrue(bypost.ownsCheck("LaterChecks.kt") && bypost.ownsCheck("ByPostShots.kt"))
        assertFalse(bypost.owns("LaterChecks.kt"))
        assertTrue(fences.first{it.id=="wagers"}.ownsCheck("TallyChecks.kt"))
        assertTrue(fences.first{it.id=="go"}.ownsCheck("GoShots.kt"))
        for(core in listOf("GuideKit.kt","GuideShots.kt","ChatChecks.kt","WorldChecks.kt","TallyRunner.kt"))
            assertTrue(core,fences.none{it.ownsCheck(core)})
        // A widget's receiver finishing in the background calls goAsync(), Android's word; Go's own words still count.
        val go=fences.first{it.id=="go"}
        assertFalse(go.words.containsMatchIn("val done=goAsync()"))
        assertTrue(go.words.containsMatchIn("app.goFollows(book)"))
        assertTrue(go.words.containsMatchIn("goAsyncMove()"))
    }

    // Lane shell (design-014 §2.2): every feature page has one owner, Features.page finds it (routes, Back, Send), and
    // Back from it goes somewhere else. The pages the core routes itself belong to no feature.
    @Test fun featurePagesAreUniqueAndFound(){
        val pages=Features.all.flatMap{f->f.pages.map{f.id to it}}
        assertTrue("some feature has a page",pages.isNotEmpty())
        assertEquals("one owner per page",pages.size,pages.map{it.second.page}.toSet().size)
        for((id,p) in pages){
            val found=Features.page(p.page)
            assertNotNull("$id ${p.page}",found)
            assertEquals("$id ${p.page}",p.page,found!!.page)
            assertEquals("$id ${p.page} back",p.back,found.back)
            assertEquals("$id ${p.page} sends",p.sends,found.sends)
            assertNotEquals("$id ${p.page} goes back elsewhere",p.page,p.back)
            assertNull("Back from $id ${p.page} lands on a core page",Features.page(p.back))
        }
        for(core in listOf(Page.START,Page.CHAT,Page.SETTINGS,Page.PROMPT,Page.LIBRARY,Page.WORLD,Page.BACKUP,Page.CONTROLS))
            assertNull("$core is core",Features.page(core))
    }

    // design-014 §3.5: twelve sources; the workshop, Kernel, records and enclosures add nothing, and a trial never gets
    // the world. Meetings start off. The titles are the switches' labels on the World page.
    @Test fun worldSourcesFollowTheDesign(){
        assertEquals(setOf("kernel","workshop","records","trial","enclose","y2k"),Features.all.filter{it.worldTitle.isEmpty()}.map{it.id}.toSet())
        val titles=Features.all.map{it.worldTitle}.filter{it.isNotEmpty()}
        assertEquals("titles are unique",titles.size,titles.toSet().size)
        assertEquals(listOf("meetings"),Features.all.filter{!it.worldByDefault}.map{it.id})
        assertEquals(listOf("lookback","quiet","volume"),Features.all.filter{it.breaker==null}.map{it.id}.sorted())
    }
}
