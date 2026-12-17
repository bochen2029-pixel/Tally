package org.wholemachine.tally

import android.database.sqlite.SQLiteDatabase
import android.os.Build
import kotlinx.serialization.json.*
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// Lane results: workshop results kept with provenance (roadmap Stage 5) and the phone's monthly
// workshop limit. A kept result is one `results` row (Results.kt defines the columns) and a folder
// files/workshop-results/<id>/ holding the returned files under files/ with provenance.json beside
// them. The .zip export adds code.py, input/<name> and output.txt from the row in the same layout,
// so every path and SHA-256 in provenance.json names an entry of the zip.
const val RESULTS_DIR="workshop-results"
const val RESULT_FORMAT="tally-workshop-result 1"
const val RESULT_OUTPUT=200*1024
private val prettyJson=Json{prettyPrint=true}
private val keptPath=Regex("""files/[A-Za-z0-9][A-Za-z0-9._ -]{0,79}""")

fun sha256Hex(data:ByteArray):String=MessageDigest.getInstance("SHA-256").digest(data).joinToString(""){"%02x".format(it)}
fun isResultId(id:String)=runCatching{UUID.fromString(id).toString()==id}.getOrDefault(false)
fun resultPath(p:String)=keptPath.matches(p) && ".." !in p

// Who drafted the code in the editor, and the code as drafted. A run compares what it ran with it.
class CodeOrigin(val provider:String,val model:String,val code:String,val edited:Boolean=false){
    fun ran(script:String)=CodeOrigin(provider,model,script,edited || script!=code)
}
// One run, captured as it starts. ended and problem are filled in when it finishes.
class RunFacts(val lease:String,val task:String,val code:String,val origin:CodeOrigin?,val inputName:String,val input:String,
               val minutes:Int,val opened:Long,val started:Long,val from:String=""){
    var ended=0L
    var problem=""
}
// A returned file as provenance lists it. path is set only for a kept copy.
class ResultFile(val name:String,val size:Long,val sha:String,val type:String,val check:String,val path:String="",val note:String="")

// The Output panel as shown, one line per block.
fun runText(lines:List<RunLine>)=lines.joinToString("\n"){it.text.trimEnd('\n')}
// The longest start of s whose UTF-8 fits in limit bytes. Never splits a character.
fun capUtf8(s:String,limit:Int):String{
    var bytes=0
    var i=0
    while(i<s.length){
        val cp=s.codePointAt(i)
        val n=when{cp<0x80->1;cp<0x800->2;cp<0x10000->3;else->4}
        if(bytes+n>limit)break
        bytes+=n
        i+=Character.charCount(cp)
    }
    return s.substring(0,i)
}

private fun iso(t:Long)=if(t>0)Instant.ofEpochMilli(t).toString() else null
fun provenanceOf(id:String,saved:Long,run:RunFacts,output:String,trimmed:Boolean,files:List<ResultFile>,
                 sessionEnded:Long,version:String,build:Long):JsonObject=buildJsonObject{
    put("format",RESULT_FORMAT)
    put("id",id)
    put("kept",iso(saved))
    put("task",run.task)
    putJsonObject("code"){
        val bytes=run.code.toByteArray()
        put("path","code.py");put("size",bytes.size);put("sha256",sha256Hex(bytes))
        val o=run.origin
        if(o==null)put("origin","written")
        else{put("origin","drafted");put("provider",o.provider);put("model",o.model);put("editedAfterDraft",o.edited)}
    }
    if(run.input.isEmpty())put("input",JsonNull) else putJsonObject("input"){
        val bytes=run.input.toByteArray()
        put("name",run.inputName);put("path","input/"+run.inputName);put("size",bytes.size);put("sha256",sha256Hex(bytes))
        put("inComputer",WORKSHOP_INPUT+run.inputName)
    }
    putJsonObject("output"){
        val bytes=output.toByteArray()
        put("path","output.txt");put("size",bytes.size);put("sha256",sha256Hex(bytes));put("trimmed",trimmed)
    }
    putJsonArray("files"){
        for(f in files)addJsonObject{
            put("name",f.name)
            put("kept",f.path.isNotEmpty())
            if(f.path.isNotEmpty())put("path",f.path)
            put("size",f.size)
            if(f.sha.isNotEmpty())put("sha256",f.sha)
            put("type",f.type)
            put("check",f.check)
            if(f.note.isNotEmpty())put("note",f.note)
        }
    }
    putJsonObject("computer"){
        put("service","E2B");put("template",E2B_TEMPLATE);put("internet",false);put("sessionLimitMinutes",run.minutes)
        put("sessionStarted",iso(run.opened));put("runStarted",iso(run.started));put("runEnded",iso(run.ended))
        put("sessionEnded",iso(sessionEnded))
    }
    if(run.problem.isNotEmpty())put("problem",run.problem)
    if(run.from.isNotEmpty())put("rerunOf",run.from)
    putJsonObject("tally"){put("version",version);put("build",build)}
}

private fun JsonObject.pText(k:String)=(this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonObject.pObj(k:String)=this[k] as? JsonObject
private fun JsonObject.pLong(k:String)=(this[k] as? JsonPrimitive)?.longOrNull ?:0L
private fun JsonObject.pYes(k:String)=(this[k] as? JsonPrimitive)?.booleanOrNull==true
fun resultFiles(p:JsonObject):List<ResultFile> =(p["files"] as? JsonArray).orEmpty().mapNotNull{e->
    val o=e as? JsonObject ?:return@mapNotNull null
    ResultFile(o.pText("name"),o.pLong("size"),o.pText("sha256"),o.pText("type"),o.pText("check"),
        o.pText("path").takeIf(::resultPath).orEmpty(),o.pText("note"))
}
fun resultOrigin(p:JsonObject,code:String):CodeOrigin?=p.pObj("code")?.takeIf{it.pText("origin")=="drafted"}
    ?.let{CodeOrigin(it.pText("provider"),it.pText("model"),code,it.pYes("editedAfterDraft"))}

fun bytesWord(n:Long)=when{n==1L->"1 byte";n<1024->"$n bytes";else->sizeLabel(n)}
fun shortSha(s:String)=if(s.length>=12)"SHA-256 "+s.take(12)+"…" else ""
private fun drafter(code:JsonObject)=code.pText("provider")+(code.pText("model").let{if(it.isEmpty())"" else " ($it)"})
private fun localClock(iso:String,zone:ZoneId)=
    runCatching{Instant.parse(iso).atZone(zone).format(DateTimeFormatter.ofPattern("h:mm:ss a"))}.getOrNull()
private fun between(a:String,b:String)=runCatching{(Instant.parse(b).toEpochMilli()-Instant.parse(a).toEpochMilli()+500)/1000}.getOrNull()

// The provenance in plain words, for the result page.
fun provenanceWords(p:JsonObject,zone:ZoneId=ZoneId.systemDefault()):List<String> = buildList{
    p.pObj("code")?.let{code->
        add(when{
            code.pText("origin")!="drafted"->"You wrote or pasted the code. No model drafted it."
            code.pYes("editedAfterDraft")->"The code was drafted by "+drafter(code)+" and edited before it ran."
            else->"The code was drafted by "+drafter(code)+" and ran as drafted."
        })
    }
    if(p.pText("rerunOf").isNotEmpty())add("It ran again from an earlier kept result.")
    val input=p.pObj("input")
    add(if(input==null)"No input." else "Input: "+input.pText("name")+", "+bytesWord(input.pLong("size"))+", read from "+input.pText("inComputer")+".")
    p.pObj("computer")?.let{box->
        add("Ran in a temporary E2B computer ("+box.pText("template")+") with no internet access and a "+
            box.pLong("sessionLimitMinutes")+"-minute session limit.")
        localClock(box.pText("sessionStarted"),zone)?.let{add("The session started at $it.")}
        val start=localClock(box.pText("runStarted"),zone)
        val took=between(box.pText("runStarted"),box.pText("runEnded"))
        if(start!=null)add("The run started at $start"+(if(took!=null)" and took "+(when(took){0L->"under a second";1L->"1 second";else->"$took seconds"}) else "")+".")
        add(localClock(box.pText("sessionEnded"),zone)?.let{"The session ended at $it."} ?:"The session was still open when this was kept.")
    }
    p.pObj("output")?.let{out->
        add(when{
            out.pYes("trimmed")->"Output: the first "+sizeLabel(out.pLong("size"))+" was kept."
            out.pLong("size")==0L->"No text output."
            else->"Output: "+bytesWord(out.pLong("size"))+"."
        })
    }
    val files=resultFiles(p)
    val kept=files.count{it.path.isNotEmpty()}
    add(when{
        files.isEmpty()->"No files came back."
        kept==files.size->if(kept==1)"1 file came back and passed its type check." else "$kept files came back and passed their type checks."
        else->"$kept of "+files.size+" files kept. The others weren’t brought back or failed the type check."
    })
    p.pText("problem").takeIf{it.isNotEmpty()}?.let{add("The run reported: $it")}
    p.pObj("tally")?.pText("version")?.takeIf{it.isNotEmpty()}?.let{add("Kept by Tally $it.")}
}

// One line for "Ask Tally about this". No keys, tokens or sandbox ID ever enter provenance.
fun provenanceLine(p:JsonObject,zone:ZoneId=ZoneId.systemDefault()):String{
    val code=p.pObj("code")
    val how=when{
        code==null->"code"
        code.pText("origin")!="drafted"->"code written by the writer"
        code.pYes("editedAfterDraft")->"code drafted by "+drafter(code)+" and edited"
        else->"code drafted by "+drafter(code)
    }
    val input=p.pObj("input")?.let{"input "+it.pText("name")+" ("+bytesWord(it.pLong("size"))+")"} ?:"no input"
    val kept=resultFiles(p).count{it.path.isNotEmpty()}
    val day=runCatching{Instant.parse(p.pText("kept")).atZone(zone).format(DateTimeFormatter.ofPattern("MMM d, yyyy",Locale.US))}.getOrDefault("")
    return ("Kept workshop result"+(if(day.isEmpty())"" else " from $day")+": Python "+how+", "+input+
        ", run in a temporary E2B computer without internet, "+(if(kept==1)"1 file" else "$kept files")+" kept.").plain(400)
}

class ResultRow(val id:String,val created:Long,val task:String,val files:Int)
class SavedResult(val id:String,val book:String,val created:Long,val task:String,val code:String,val inputName:String,
                  val input:String,val output:String,val provenance:JsonObject,val provenanceText:String){
    val files get()=resultFiles(provenance)
    val origin get()=resultOrigin(provenance,code)
}

private val tidied=AtomicBoolean(false)
class ResultStore(private val app:TallyApp){
    private val root get()=File(app.filesDir,RESULTS_DIR)
    private val db:SQLiteDatabase get()=app.tape.writableDatabase.also(::resultsReady)

    // Copies the checked files into app storage, writes provenance.json beside them, then adds the row.
    fun keep(book:String,run:RunFacts,shown:String,found:List<OutputFile>,sessionEnded:Long):String{
        val id=UUID.randomUUID().toString()
        val clean=shown.replace("\u0000","")
        val output=capUtf8(clean,RESULT_OUTPUT)
        val part=File(root,"$id.part")
        val home=File(root,id)
        try{
            part.deleteRecursively()
            val folder=File(part,"files")
            if(!folder.mkdirs())throw IOException("Couldn’t prepare the result folder.")
            val taken=HashSet<String>()
            val files=found.map{f->
                val data=f.data
                val type=outputMime(f.name) ?:"application/octet-stream"
                when{
                    data==null->ResultFile(f.name,f.size,"",type,if("file check" in f.note)"failed" else "not checked",note=f.note)
                    !verifyOutput(f.name,data)->ResultFile(f.name,data.size.toLong(),sha256Hex(data),type,"failed",note=f.note)
                    else->{
                        val name=freeName(f.name,taken)
                        File(folder,name).writeBytes(data)
                        ResultFile(f.name,data.size.toLong(),sha256Hex(data),type,"passed","files/$name",f.note)
                    }
                }
            }
            val info=app.packageManager.getPackageInfo(app.packageName,0)
            @Suppress("DEPRECATION") val build=if(Build.VERSION.SDK_INT>=28)info.longVersionCode else info.versionCode.toLong()
            val saved=System.currentTimeMillis()
            val text=prettyJson.encodeToString(JsonElement.serializer(),
                provenanceOf(id,saved,run,output,output.length<clean.length,files,sessionEnded,info.versionName.orEmpty(),build))
            File(part,"provenance.json").writeText(text)
            if(!part.renameTo(home))throw IOException("Couldn’t finish the result folder.")
            db.execSQL("INSERT INTO results(id,book,created,task,code,input_name,input,output,files,provenance) VALUES(?,?,?,?,?,?,?,?,?,?)",
                arrayOf<Any>(id,book,saved,run.task,run.code,if(run.input.isEmpty())"" else run.inputName,run.input,output,
                    files.count{it.path.isNotEmpty()},text))
            return id
        }catch(e:Exception){
            part.deleteRecursively();home.deleteRecursively()
            throw e
        }
    }
    private fun freeName(name:String,taken:MutableSet<String>):String{
        var candidate=name
        var n=1
        while(!taken.add(candidate)){n++;candidate=name.substringBeforeLast('.').take(70)+"-"+n+"."+name.substringAfterLast('.')}
        return candidate
    }

    fun list(book:String):List<ResultRow>{
        tidy()
        return db.rawQuery("SELECT id,created,task,files FROM results WHERE book=? ORDER BY created DESC",arrayOf(book)).use{c->
            buildList{while(c.moveToNext())add(ResultRow(c.getString(0),c.getLong(1),c.getString(2),c.getInt(3)))}
        }
    }
    fun load(id:String):SavedResult?=
        db.rawQuery("SELECT id,book,created,task,code,input_name,input,output,provenance FROM results WHERE id=?",arrayOf(id)).use{c->
            if(!c.moveToFirst())return@use null
            val text=c.getString(8)
            SavedResult(c.getString(0),c.getString(1),c.getLong(2),c.getString(3),c.getString(4),c.getString(5),c.getString(6),
                c.getString(7),runCatching{Json.parseToJsonElement(text).jsonObject}.getOrDefault(JsonObject(emptyMap())),text)
        }
    // The kept copy of a returned file, or null when it isn't on this phone.
    fun fileOf(id:String,f:ResultFile):File?=
        if(isResultId(id) && resultPath(f.path))File(File(root,id),f.path).takeIf{it.isFile} else null

    // One .zip: code.py, input/<name>, output.txt, files/… and provenance.json. Returns how many kept files were missing.
    fun export(id:String,sink:OutputStream):Int{
        val r=load(id) ?:throw IOException("This result is no longer on this phone.")
        var missing=0
        ZipOutputStream(BufferedOutputStream(sink,1 shl 16)).use{zip->
            fun put(name:String,data:ByteArray){zip.putNextEntry(ZipEntry(name));zip.write(data);zip.closeEntry()}
            put("code.py",r.code.toByteArray())
            if(r.input.isNotEmpty() && inputName(r.inputName)==r.inputName)put("input/"+r.inputName,r.input.toByteArray())
            put("output.txt",r.output.toByteArray())
            for(f in r.files){
                if(f.path.isEmpty())continue
                val file=fileOf(id,f)
                if(file==null){missing++;continue}
                zip.putNextEntry(ZipEntry(f.path))
                file.inputStream().use{it.copyTo(zip,1 shl 16)}
                zip.closeEntry()
            }
            put("provenance.json",File(File(root,id),"provenance.json").takeIf{it.isFile}?.readBytes() ?:r.provenanceText.toByteArray())
        }
        return missing
    }
    fun remove(id:String){
        require(isResultId(id))
        db.execSQL("DELETE FROM results WHERE id=?",arrayOf(id))
        File(root,id).deleteRecursively()
    }
    // Once per process: folders an interrupted keep left behind, an hour or more ago.
    private fun tidy(){
        if(!tidied.compareAndSet(false,true))return
        val before=System.currentTimeMillis()-3_600_000L
        root.listFiles()?.forEach{f->
            if(f.lastModified()>before)return@forEach
            val known=isResultId(f.name) && db.rawQuery("SELECT 1 FROM results WHERE id=?",arrayOf(f.name)).use{it.moveToFirst()}
            if(!known)f.deleteRecursively()
        }
    }
}

// ---- The monthly workshop limit, for the whole phone ----

const val MONTH_KEY="workshopMonthly"
val MONTH_CHOICES=listOf(0,30,60,120)
private fun minutesWord(n:Long)=if(n==1L)"1 minute" else "$n minutes"
// limit in minutes (0 is no limit), used in seconds.
class MonthUse(val limit:Int,val used:Long){
    val usedMinutes get()=(used+59)/60
    val left get()=(limit*60L-used).coerceAtLeast(0L)
    fun usedLine()=if(limit>0)"Used this month: $usedMinutes of $limit minutes" else "Used this month: "+minutesWord(usedMinutes)
    // Review and run refuses a session the rest of the month can't hold in full.
    fun refusal(session:Int):String?{
        if(limit<=0 || left>=session*60L)return null
        val m=left/60
        return if(m<=0)"This month’s workshop time is used up: $usedMinutes of $limit minutes. Raise the monthly limit, or wait until next month."
        else "Only "+minutesWord(m)+" left of this month’s workshop limit, fewer than the $session-minute session limit. "+
            // The shortest session is 2 minutes. Below that, no shorter session fits.
            (if(m>=2)"Choose a shorter session or raise the monthly limit." else "Raise the monthly limit, or wait until next month.")
    }
}
fun monthKey(t:Long,zone:ZoneId=ZoneId.systemDefault()):String=YearMonth.from(Instant.ofEpochMilli(t).atZone(zone)).toString()
// The whole minutes a lease allows, in seconds.
fun sessionSeconds(until:Long,now:Long)=((until-now+30_000L)/60_000L).coerceAtLeast(1L)*60L
// What one session counts. end: when closure was confirmed; 0 when no computer ran;
// below 0 when closure is unknown, which counts the whole session limit.
fun sessionCharge(started:Long,end:Long,limit:Long):Long=when{
    end<0L->limit
    end==0L->0L
    else->((end-started+999L)/1000L).coerceIn(0L,limit)
}

object WorkshopMonth{
    private fun db(app:TallyApp)=app.tape.writableDatabase.also(::resultsReady)
    fun limit(app:TallyApp)=app.tape.setting(MONTH_KEY)?.toIntOrNull()?.takeIf{it in MONTH_CHOICES} ?:0
    fun setLimit(app:TallyApp,minutes:Int){
        require(minutes in MONTH_CHOICES)
        app.tape.configure(MONTH_KEY,minutes.toString())
    }
    // Open sessions count in full until their closure is settled.
    fun usage(app:TallyApp,now:Long=System.currentTimeMillis())=MonthUse(limit(app),
        db(app).rawQuery("SELECT coalesce(sum(coalesce(used_s,limit_s)),0) FROM workshop_time WHERE month=?",arrayOf(monthKey(now)))
            .use{if(it.moveToFirst())it.getLong(0) else 0L})
    fun open(app:TallyApp,lease:String,started:Long,seconds:Long)=db(app).execSQL(
        "INSERT OR IGNORE INTO workshop_time(lease,month,started,limit_s) VALUES(?,?,?,?)",arrayOf<Any>(lease,monthKey(started),started,seconds))
    fun settle(app:TallyApp,lease:String,end:Long){
        val db=db(app)
        db.beginTransaction()
        try{
            val row=db.rawQuery("SELECT started,limit_s FROM workshop_time WHERE lease=? AND used_s IS NULL",arrayOf(lease)).use{
                if(it.moveToFirst())it.getLong(0) to it.getLong(1) else null
            }
            if(row!=null)db.execSQL("UPDATE workshop_time SET used_s=? WHERE lease=?",arrayOf<Any>(sessionCharge(row.first,end,row.second),lease))
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
}
