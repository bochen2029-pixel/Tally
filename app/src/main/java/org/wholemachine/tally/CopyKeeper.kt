package org.wholemachine.tally

import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import kotlinx.serialization.json.*
import java.io.*
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// Keep a copy. One .zip holds a whole installation: both databases settled into
// single files, the carried preferences as JSON, letter photos, camera originals,
// each feature's folders (copyDirs in Features.all) and optionally meeting MP3s, which
// stay core because CopyDir can't say "only when the owner includes audio".
// manifest.json is written last and lists the size and SHA-256 of every other entry.
// A restore is staged and checked in full before a marker asks the next process start
// to swap it in. The data it replaces moves to before-restore, and an undo swaps back
// by the same mechanism.
const val COPY_FORMAT="tally-backup 1"
// A turn, meeting or result ID as names in a copy carry it. Features use it in their copyDirs.
const val COPY_ID="[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
private const val COPY_MEETINGS_SCHEMA=1
// browser-cleanup stays behind: it tracks this phone's own open Kernel sessions.
val carriedPrefs=listOf("switches","web-tools","photoChoices","recordingRecall","meeting-preferences")

class CopyProblem(val human:String):Exception(human)

// Where one installation keeps its data. Tests point this at a temporary layout.
class CopyPlaces(val databases:File,val files:File,val cache:File,val prefs:(String)->SharedPreferences)
fun Context.copyPlaces()=CopyPlaces(getDatabasePath("tally.db").parentFile!!,filesDir,cacheDir){getSharedPreferences(it,Context.MODE_PRIVATE)}

data class CopyCounts(val profiles:Int,val letters:Int,val lastLetter:Long,val meetings:Int,val photos:Int,val mp3:Int)
class CopySaved(val manifest:JsonObject,val text:String,val created:Long,val bytes:Long,val counts:CopyCounts)
class CopyStaged(val dir:File,val created:Long,val version:String,val counts:CopyCounts,val audio:Boolean,val audioKept:Int,
                 val keysKept:Int,val keysReplaced:Int,val keysDropped:Int,val keysAdded:Int)
class CopyUndo(val op:String,val at:Long,val bytes:Long)

fun copySize(n:Long):String=when{
    n<(1L shl 20)->String.format(Locale.US,"%d KB",(n+1023)/1024)
    n<(10L shl 20)->String.format(Locale.US,"%.1f MB",n/1048576.0)
    n<(1L shl 30)->String.format(Locale.US,"%.0f MB",n/1048576.0)
    else->String.format(Locale.US,"%.1f GB",n/1073741824.0)
}

// folders: the features' folders this build carries. Tests pass their own.
class CopyKeeper(val places:CopyPlaces,private val folders:List<CopyDir> =registry()){
    private val ready get()=File(places.files,"restore-ready")
    private val before get()=File(places.files,"before-restore")
    private val keep get()=File(places.files,"restore-keep")
    private val old get()=File(places.files,"before-restore.old")
    private val marker get()=File(places.files,"restore.marker")
    private val status get()=File(places.files,"restore.status")
    // Everything a restore replaces. Side files move with their database, so a
    // journal can never meet a different main file. A folder this build doesn't know stays put.
    private val parts=listOf("tally.db","tally.db-wal","tally.db-shm","tally.db-journal",
        "meetings.db","meetings.db-wal","meetings.db-shm","meetings.db-journal")+coreFolders+folders.map{it.dir}
    private fun live(x:String)=if(".db" in x)File(places.databases,x) else File(places.files,x)

    internal class Item(val name:String,val file:File,val stored:Boolean)
    private class Listed(val name:String,val size:Long,val sha:String)
    private class Letters(val schema:Int,val entries:Int,val head:String,val profiles:Int,val letters:Int,val last:Long)
    private class Rooms(val schema:Int,val ids:List<String>)
    private class About(val op:String,val id:String,val at:Long)
    private class CountingOut(out:OutputStream):FilterOutputStream(out){
        var count=0L
        override fun write(b:Int){out.write(b);count++}
        override fun write(b:ByteArray,off:Int,len:Int){out.write(b,off,len);count+=len}
        override fun close(){flush()}
    }
    private class CountingIn(input:InputStream):FilterInputStream(input){
        var count=0L
        override fun read():Int=super.read().also{if(it>=0)count++}
        override fun read(b:ByteArray,off:Int,len:Int):Int=super.read(b,off,len).also{if(it>0)count+=it}
    }

    // ---- Save ----

    fun save(tally:SQLiteDatabase,meetings:SQLiteDatabase,sink:OutputStream,audio:Boolean,version:String,code:Long,
             step:(String,Float)->Unit):CopySaved{
        val work=fresh("copy-out")
        try{
            step("Taking a snapshot…",0.01f)
            val liveTally=File(places.databases,"tally.db")
            val liveRooms=File(places.databases,"meetings.db")
            val need=listOf(liveTally,liveRooms).sumOf{it.length()+File(it.path+"-wal").length()}+(48L shl 20)
            if(places.cache.usableSpace<need)throw CopyProblem("There isn’t enough free space to prepare a copy. Free up "+copySize(need)+" and try again.")
            val tallyCopy=File(work,"tally.db")
            val roomCopy=File(work,"meetings.db")
            snapshot(tally,liveTally,tallyCopy)
            snapshot(meetings,liveRooms,roomCopy)
            val created=System.currentTimeMillis()
            step("Checking the letters…",0.04f)
            val letters=settle(tallyCopy,TAPE_VERSION,"letters"){db,v->readLetters(db,v)}
            val rooms=settle(roomCopy,COPY_MEETINGS_SCHEMA,"meetings"){db,v->readRooms(db,v)}
            val prefs=File(work,"prefs.json").apply{writeText(prefsJson().toString())}
            val items=mutableListOf(Item("tally.db",tallyCopy,false),Item("meetings.db",roomCopy,false),Item("prefs.json",prefs,false))
            items+=files(audio)
            val total=items.sumOf{if(it.stored)2*it.file.length() else it.file.length()}.coerceAtLeast(1L)
            var done=0L
            val buffer=ByteArray(1 shl 16)
            val counter=CountingOut(sink)
            val zip=ZipOutputStream(BufferedOutputStream(counter,1 shl 16))
            try{
                val written=items.mapNotNull{item->put(zip,item,buffer){n->done+=n;step("Writing the copy…",0.08f+0.7f*done/total)}}
                val counts=CopyCounts(letters.profiles,letters.letters,letters.last,rooms.ids.size,
                    written.count{isPhoto(it.name)},written.count{it.name.endsWith(".mp3")})
                val manifest=buildJsonObject{
                    put("format",COPY_FORMAT)
                    putJsonObject("app"){put("version",version);put("code",code)}
                    put("created",created)
                    putJsonObject("schema"){put("tally",letters.schema);put("meetings",rooms.schema)}
                    putJsonObject("counts"){
                        put("profiles",counts.profiles);put("letters",counts.letters);put("lastLetter",counts.lastLetter)
                        put("meetings",counts.meetings);put("photos",counts.photos);put("mp3",counts.mp3)
                    }
                    putJsonObject("tape"){put("entries",letters.entries);put("head",letters.head)}
                    put("audio",audio)
                    putJsonArray("entries"){for(e in written)addJsonObject{put("name",e.name);put("size",e.size);put("sha256",e.sha)}}
                }
                val text=manifest.toString()
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(text.toByteArray())
                zip.closeEntry()
                zip.close()
                step("Writing the copy…",0.8f)
                return CopySaved(manifest,text,created,counter.count,counts)
            }finally{runCatching{zip.close()}}
        }finally{work.deleteRecursively()}
    }

    // Holding the write lock, no writer can commit or checkpoint, so the main file
    // and its WAL are copied as one consistent state. Readers carry on meanwhile.
    private fun snapshot(db:SQLiteDatabase,live:File,into:File){
        db.beginTransaction()
        try{
            live.copyTo(into,overwrite=true)
            val wal=File(live.path+"-wal")
            if(wal.isFile && wal.length()>0)wal.copyTo(File(into.path+"-wal"),overwrite=true)
        }finally{db.endTransaction()}
    }

    // Folds a WAL into its main file, then checks the result. Leaves one clean file.
    private fun <T> settle(file:File,newest:Int,what:String,read:(SQLiteDatabase,Int)->T):T{
        val db=try{SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS)}
            catch(_:Exception){throw CopyProblem("The $what in this copy can’t be opened.")}
        val result=try{
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)",null).use{it.moveToFirst()}
            db.rawQuery("PRAGMA journal_mode=DELETE",null).use{it.moveToFirst()}
            val report=db.rawQuery("PRAGMA integrity_check",null).use{c->buildList{while(c.moveToNext())add(c.getString(0))}}
            if(report!=listOf("ok"))throw CopyProblem("The $what in this copy are damaged.")
            val version=db.version
            if(version>newest)throw CopyProblem("This copy comes from a newer Tally. Update Tally on this phone, then try again.")
            if(version<1)throw CopyProblem("The $what in this copy aren’t from Tally.")
            read(db,version)
        }catch(e:CopyProblem){throw e}
        catch(_:Exception){throw CopyProblem("The $what in this copy can’t be read.")}
        finally{db.close()}
        tidy(file)
        return result
    }
    private fun tidy(file:File){
        if(File(file.path+"-wal").length()>0L)throw CopyProblem("Tally couldn’t settle a database in this copy.")
        for(s in listOf("-wal","-shm","-journal"))File(file.path+s).delete()
    }

    // The same check as Tape.checkChain, over any open database.
    private fun readLetters(db:SQLiteDatabase,schema:Int):Letters{
        if(!db.tables().containsAll(listOf("tape","local")))throw CopyProblem("This copy doesn’t hold Tally letters.")
        var last=ByteArray(32)
        var n=0
        db.rawQuery("SELECT seq,stamped_ms,book,turn_id,voice,kind,body,photo,hash FROM tape ORDER BY seq",null).use{c->
            while(c.moveToNext()){
                n++
                val row=Entry(c.getLong(0),c.getLong(1),c.getString(2),c.getString(3),c.getString(4),c.getString(5),c.getString(6),c.getString(7))
                val h=row.hash(last)
                if(row.seq!=n.toLong() || !h.contentEquals(c.getBlob(8)))throw CopyProblem("The letters in this copy fail their hash check at entry $n.")
                last=h
            }
        }
        return Letters(schema,n,last.hex(),
            db.number("SELECT count(DISTINCT book) FROM tape WHERE kind='prompt'").toInt(),
            db.number("SELECT count(*) FROM tape WHERE kind IN ('reply','outreach')").toInt(),
            db.number("SELECT max(stamped_ms) FROM tape WHERE kind IN ('ask','reply','outreach')"))
    }
    private fun readRooms(db:SQLiteDatabase,schema:Int):Rooms{
        if("meetings" !in db.tables())throw CopyProblem("The meetings in this copy aren’t from Tally.")
        return Rooms(schema,db.rawQuery("SELECT id FROM meetings",null).use{c->buildList{while(c.moveToNext())add(c.getString(0))}})
    }

    // The files a copy carries beside the databases and preferences, in this order: letter photos, camera originals,
    // each feature's folder in registry order and, when the owner asks for them, meeting MP3s.
    internal fun files(audio:Boolean):List<Item> = pictures()+folders.flatMap{kept(it)}+(if(audio)recordings() else emptyList())
    private fun pictures():List<Item>{
        val list=mutableListOf<Item>()
        File(places.files,"photos").listFiles()?.sortedBy{it.name}?.forEach{f->
            val name="photos/"+f.name
            if(f.isFile && photoName.matches(name))list+=Item(name,f,true)
        }
        File(places.files,"camera").listFiles()?.sortedBy{it.name}?.forEach{dir->
            dir.listFiles()?.sortedBy{it.name}?.forEach{f->
                val name="camera/"+dir.name+"/"+f.name
                if(f.isFile && cameraName.matches(name))list+=Item(name,f,true)
            }
        }
        return list
    }
    // A feature's folder: every file whose name it allows, in name order. Its rows travel in tally.db.
    private fun kept(d:CopyDir):List<Item>{
        val root=File(places.files,d.dir)
        return root.walkTopDown().filter{it.isFile}.map{d.dir+"/"+it.relativeTo(root).invariantSeparatorsPath to it}
            .filter{d.names.matches(it.first)}.sortedBy{it.first}.map{Item(it.first,it.second,d.stored)}.toList()
    }
    private fun recordings()=File(places.files,"meetings").listFiles()?.sortedBy{it.name}
        ?.filter{it.isFile && audioName.matches("meetings/"+it.name)}?.map{Item("meetings/"+it.name,it,true)}.orEmpty()
    fun audioOnPhone():Pair<Int,Long> = recordings().let{list->list.size to list.sumOf{it.file.length()}}

    // Images and MP3s are stored as they are. A file that disappears before it is
    // read is left out. One that changes while it is written stops the copy.
    private fun put(zip:ZipOutputStream,item:Item,buffer:ByteArray,tick:(Int)->Unit):Listed?{
        val first=sha256()
        var length=0L
        val input=try{FileInputStream(item.file)}catch(_:FileNotFoundException){return null}
        if(!item.stored){
            zip.putNextEntry(ZipEntry(item.name))
            input.use{while(true){val n=it.read(buffer);if(n<0)break;zip.write(buffer,0,n);first.update(buffer,0,n);length+=n;tick(n)}}
            zip.closeEntry()
            return Listed(item.name,length,first.digest().hex())
        }
        val crc=CRC32()
        input.use{while(true){val n=it.read(buffer);if(n<0)break;crc.update(buffer,0,n);first.update(buffer,0,n);length+=n;tick(n)}}
        val entry=ZipEntry(item.name)
        entry.method=ZipEntry.STORED;entry.size=length;entry.compressedSize=length;entry.crc=crc.value
        zip.putNextEntry(entry)
        val second=sha256()
        var sent=0L
        FileInputStream(item.file).use{
            while(sent<length){
                val n=it.read(buffer,0,minOf(buffer.size.toLong(),length-sent).toInt())
                if(n<0)break
                zip.write(buffer,0,n);second.update(buffer,0,n);sent+=n;tick(n)
            }
        }
        val hash=first.digest()
        if(sent!=length || !hash.contentEquals(second.digest()))throw CopyProblem(item.name+" changed while Tally was saving it. Try again.")
        zip.closeEntry()
        return Listed(item.name,length,hash.hex())
    }

    // Reads the written file back and checks every entry against the manifest.
    fun verify(input:InputStream,saved:CopySaved,step:(String,Float)->Unit){
        val expected=entries(saved.manifest).associateBy{it.name}
        val total=expected.values.sumOf{it.size}.coerceAtLeast(1L)
        val seen=mutableSetOf<String>()
        var manifestOk=false
        var done=0L
        val buffer=ByteArray(1 shl 16)
        try{
            ZipInputStream(BufferedInputStream(input,1 shl 16)).use{zip->
                while(true){
                    val e=zip.nextEntry ?:break
                    if(e.name=="manifest.json"){
                        manifestOk=readSmall(zip)?.contentEquals(saved.text.toByteArray())==true
                        continue
                    }
                    val want=expected[e.name] ?:throw CopyProblem("The saved file holds something Tally didn’t write. Try saving again.")
                    if(!seen.add(e.name))throw CopyProblem("The saved file repeats an entry. Try saving again.")
                    val md=sha256()
                    var size=0L
                    while(true){
                        val n=zip.read(buffer);if(n<0)break
                        md.update(buffer,0,n);size+=n;done+=n
                        step("Checking the saved file…",0.8f+0.2f*done/total)
                    }
                    if(size!=want.size || md.digest().hex()!=want.sha)throw CopyProblem("The saved file doesn’t match what Tally wrote. Try saving again.")
                }
            }
        }catch(e:CopyProblem){throw e}
        catch(_:IOException){throw CopyProblem("The saved file can’t be read back. Try saving again.")}
        if(!manifestOk || seen.size!=expected.size)throw CopyProblem("The saved file is incomplete. Try saving again.")
    }

    // ---- Restore ----

    // Unpacks a copy into a staging directory and checks all of it: entry names, every hash,
    // both databases, the tape chain and the schema. Nothing outside the staging
    // directory changes. Keys sealed on another phone are settled here.
    fun stage(input:InputStream,length:Long,phone:Map<String,String>,step:(String,Float)->Unit):CopyStaged{
        val dir=fresh("restore-in")
        try{
            val room=(64L shl 20)+length.coerceAtLeast(0L)
            if(length>0 && places.cache.usableSpace<room)
                throw CopyProblem("Checking this copy needs about "+copySize(room)+" of free space. Free up space and try again.")
            val copy=unpack(input,length,dir,step)
            val manifest=copy.manifest
            step("Checking the letters…",0.8f)
            val letters=settle(File(dir,"tally.db"),TAPE_VERSION,"letters"){db,v->readLetters(db,v)}
            val tape=manifest["tape"] as? JsonObject
            if(tape.text("entries")?.toIntOrNull()!=letters.entries || tape.text("head")!=letters.head)
                throw CopyProblem("The letters in this copy don’t match its manifest. Nothing was changed.")
            val rooms=settle(File(dir,"meetings.db"),COPY_MEETINGS_SCHEMA,"meetings"){db,v->readRooms(db,v)}
            val prefs=runCatching{Json.parseToJsonElement(File(dir,"prefs.json").readText()).jsonObject}.getOrNull()
            if(prefs==null || prefs.values.any{it !is JsonObject})throw CopyProblem("The preferences in this copy are unreadable.")
            step("Checking keys…",0.9f)
            val created=manifest.text("created")?.toLongOrNull() ?:0L
            val keys=settleLocal(File(dir,"tally.db"),phone,created)
            val audio=manifest.text("audio")=="true"
            val linked=if(audio)0 else linkAudio(dir,rooms.ids)
            step("Checked",1f)
            return CopyStaged(dir,created,(manifest["app"] as? JsonObject).text("version").orEmpty(),
                CopyCounts(letters.profiles,letters.letters,letters.last,rooms.ids.size,
                    copy.kept.count{isPhoto(it)},copy.kept.count{it.endsWith(".mp3")}),
                audio,linked,keys[0],keys[1],keys[2],keys[3])
        }catch(e:Throwable){dir.deleteRecursively();throw e}
    }

    // What a checked copy brings back (kept) and what it leaves out (left), with its manifest.
    internal class Unpacked(val manifest:JsonObject,val kept:List<String>,val left:List<String>)

    // Writes a copy's entries into dir and checks each one against the manifest: its name, size and SHA-256, nothing
    // missing and nothing unlisted. A file in a folder this build doesn't know (a removed feature's) is checked the same
    // way and then left out, never written, so a copy made with a feature comes back on a build without it.
    internal fun unpack(input:InputStream,length:Long,dir:File,step:(String,Float)->Unit):Unpacked{
        val got=HashMap<String,Listed>()
        val left=mutableListOf<String>()
        var raw:ByteArray?=null
        val buffer=ByteArray(1 shl 16)
        val counted=CountingIn(input)
        try{
            ZipInputStream(BufferedInputStream(counted,1 shl 16)).use{zip->
                var since=0L
                while(true){
                    val e=zip.nextEntry ?:break
                    if(e.isDirectory)continue
                    val name=e.name
                    if(name=="manifest.json"){
                        if(raw!=null)throw CopyProblem("This file isn’t a Tally copy.")
                        raw=readSmall(zip) ?:throw CopyProblem("This file isn’t a Tally copy.")
                        continue
                    }
                    val known=holds(name,folders)
                    if((!known && !foreign(name,folders)) || name in got)throw CopyProblem("This file isn’t a Tally copy.")
                    val out=if(known)File(dir,name).apply{parentFile!!.mkdirs()} else null
                    val md=sha256()
                    var size=0L
                    out?.let{FileOutputStream(it)}.use{o->
                        while(true){
                            val n=zip.read(buffer);if(n<0)break
                            md.update(buffer,0,n);size+=n
                            if(o!=null){
                                o.write(buffer,0,n);since+=n
                                if(since>(8L shl 20)){
                                    since=0
                                    if(dir.usableSpace<(48L shl 20))throw CopyProblem("There isn’t enough free space on this phone to check this copy.")
                                }
                            }
                            if(length>0)step("Reading the copy…",0.75f*counted.count/length)
                        }
                    }
                    got[name]=Listed(name,size,md.digest().hex())
                    if(!known)left+=name
                }
            }
        }catch(e:CopyProblem){throw e}
        catch(_:IOException){
            throw CopyProblem(if(dir.usableSpace<(48L shl 20))"There isn’t enough free space on this phone to check this copy."
                else "This file isn’t a complete Tally copy. Nothing was changed.")
        }
        val manifest=raw?.let{runCatching{Json.parseToJsonElement(it.decodeToString()).jsonObject}.getOrNull()}
            ?:throw CopyProblem("This file isn’t a Tally copy.")
        if(manifest.text("format")!=COPY_FORMAT)throw CopyProblem("This copy was made in a format this Tally can’t read. Update Tally and try again.")
        val listed=entries(manifest)
        if(listed.map{it.name}.toSet().size!=listed.size)throw CopyProblem("This file isn’t a Tally copy.")
        for(want in listed){
            val have=got[want.name] ?:throw CopyProblem("This copy is missing "+want.name+". Nothing was changed.")
            if(have.size!=want.size || have.sha!=want.sha)
                throw CopyProblem(want.name+" in this copy doesn’t match its checksum. The file is damaged, so nothing was changed.")
        }
        (got.keys-listed.map{it.name}.toSet()).firstOrNull()?.let{throw CopyProblem("This copy holds a file its manifest doesn’t list ($it).")}
        for(n in listOf("tally.db","meetings.db","prefs.json"))if(n !in got)throw CopyProblem("This copy is missing $n. Nothing was changed.")
        return Unpacked(manifest,listed.map{it.name}-left.toSet(),left)
    }

    // Sealed values only open with the Keystore key of the phone that sealed them.
    // Keep those that open here. Otherwise use this phone's value for the same key, or
    // drop it. Keys entered on this phone that the copy lacks stay too.
    private fun settleLocal(file:File,phone:Map<String,String>,created:Long):IntArray{
        val counts=IntArray(4)
        val db=try{SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS)}
            catch(_:Exception){throw CopyProblem("The letters in this copy can’t be opened.")}
        try{
            db.beginTransaction()
            try{
                val staged=sealed(db)
                for((k,v) in staged){
                    if(KeyVault.open(v)!=null){counts[0]++;continue}
                    val mine=phone[k]?.takeIf{KeyVault.open(it)!=null}
                    if(mine!=null){db.execSQL("UPDATE local SET v=? WHERE k=?",arrayOf(mine,k));counts[1]++}
                    else{db.execSQL("DELETE FROM local WHERE k=?",arrayOf(k));counts[2]++}
                }
                for((k,v) in phone){
                    if(k in staged)continue
                    val there=db.rawQuery("SELECT v FROM local WHERE k=?",arrayOf(k)).use{if(it.moveToFirst())it.getString(0) else null}
                    if(there.isNullOrBlank() && KeyVault.open(v)!=null){
                        db.execSQL("INSERT OR REPLACE INTO local(k,v) VALUES(?,?)",arrayOf(k,v));counts[3]++
                    }
                }
                // The restored data has a copy as of this file.
                if(created>0)db.execSQL("INSERT OR REPLACE INTO local(k,v) VALUES('option/backupAt',?)",arrayOf(created.toString()))
                db.setTransactionSuccessful()
            }finally{db.endTransaction()}
        }finally{db.close()}
        tidy(file)
        return counts
    }

    // A copy without audio keeps the recordings this phone already has for the same
    // meetings. A hard link costs no space; the swap moves both directories.
    private fun linkAudio(dir:File,ids:List<String>):Int{
        var n=0
        for(id in ids){
            val name="meetings/$id.mp3"
            if(!audioName.matches(name))continue
            val have=File(places.files,name)
            val want=File(dir,name)
            if(!have.isFile || want.exists())continue
            want.parentFile!!.mkdirs()
            val ok=runCatching{android.system.Os.link(have.path,want.path)}.isSuccess ||
                (dir.usableSpace>have.length()+(64L shl 20) && runCatching{have.copyTo(want)}.isSuccess)
            if(ok)n++
        }
        return n
    }

    // Moves a checked copy next to the live data and asks the next start to swap it in.
    fun ready(staged:CopyStaged){
        check(File(staged.dir,"tally.db").isFile)
        ready.deleteRecursively()
        if(!staged.dir.renameTo(ready)){
            staged.dir.copyRecursively(ready,overwrite=true)
            staged.dir.deleteRecursively()
        }
        check(File(ready,"tally.db").isFile)
        mark("restore")
    }
    fun undoReady(){
        check(File(before,"tally.db").isFile)
        mark("undo")
    }
    fun cancelPending(){marker.delete();ready.deleteRecursively()}
    private fun mark(op:String){
        val tmp=File(places.files,"restore.marker.tmp")
        FileOutputStream(tmp).use{it.write((op+" "+UUID.randomUUID()).toByteArray());it.fd.sync()}
        if(!tmp.renameTo(marker))throw IOException("Couldn’t mark the restore")
    }

    // Runs before anything opens a database. Every step is a rename, recorded so that
    // an interrupted swap can be put back exactly. Returns null when nothing was pending.
    fun applyPending():String?{
        if(!marker.isFile)return null
        val words=runCatching{marker.readText().trim().split(' ')}.getOrDefault(emptyList())
        val op=words.getOrNull(0).orEmpty()
        val id=words.getOrNull(1).orEmpty()
        if((op!="restore" && op!="undo") || id.isEmpty()){marker.delete();return null}
        about(before)?.takeIf{it.id==id}?.let{marker.delete();return note(outcome(op,it.op))}
        val source=if(op=="undo")before else ready
        if(keep.exists() && !rollback(source))return note("stuck")
        if(!File(source,"tally.db").isFile){marker.delete();return note("missing")}
        // An undo trades what's here for what was set aside, so the label of the kept data
        // flips: undoing a restore keeps the restored copy ("undo"), and going back to it
        // keeps the earlier data again ("restore").
        val kept=if(op=="undo" && about(before)?.op=="undo")"restore" else op
        return try{
            swap(source,kept,id)
            note(outcome(op,kept))
        }catch(_:Exception){
            // The marker stays only if the earlier state couldn't be put back, so the
            // next start tries again. The original data waits in restore-keep.
            if(rollback(source)){marker.delete();note("failed")} else note("stuck")
        }
    }
    private fun swap(source:File,op:String,id:String){
        keep.deleteRecursively()
        if(!keep.mkdirs())throw IOException("Couldn’t prepare the swap")
        places.databases.mkdirs()
        val present=parts.filter{live(it).exists()}
        write(File(keep,"journal"),present.joinToString("\n"))
        write(File(keep,"prefs.json"),prefsJson().toString())
        for(x in present)move(live(x),File(keep,x))
        for(x in parts)File(source,x).takeIf{it.exists()}?.let{move(it,live(x))}
        val prefs=File(source,"prefs.json").takeIf{it.isFile}?.let{Json.parseToJsonElement(it.readText()).jsonObject}
        applyPrefs(prefs ?:JsonObject(emptyMap()))
        write(File(keep,"about.json"),buildJsonObject{put("op",op);put("id",id);put("at",System.currentTimeMillis())}.toString())
        // Commit: the replaced data becomes the undo point.
        old.deleteRecursively()
        if(before.exists())move(before,old)
        move(keep,before)
        marker.delete()
    }
    private fun rollback(source:File):Boolean=try{
        if(!before.exists() && old.exists())move(old,before)
        val journal=File(keep,"journal")
        if(journal.isFile){
            val present=journal.readLines().toSet()
            for(x in parts){
                val saved=File(keep,x)
                val now=live(x)
                if(x in present){
                    if(saved.exists()){
                        if(now.exists())putBack(now,File(source,x))
                        move(saved,now)
                    }
                }else if(now.exists())putBack(now,File(source,x))
            }
            File(keep,"prefs.json").takeIf{it.isFile}?.let{applyPrefs(Json.parseToJsonElement(it.readText()).jsonObject)}
        }
        keep.deleteRecursively()
        true
    }catch(_:Exception){false}
    private fun putBack(now:File,home:File){
        home.parentFile?.mkdirs()
        if(home.exists() || !now.renameTo(home))now.deleteRecursively()
    }
    private fun move(from:File,to:File){
        to.parentFile?.mkdirs()
        if(!from.renameTo(to))throw IOException("Couldn’t move "+from.name)
    }
    private fun write(f:File,text:String){
        val tmp=File(f.path+".tmp")
        FileOutputStream(tmp).use{it.write(text.toByteArray());it.fd.sync()}
        if(!tmp.renameTo(f))throw IOException("Couldn’t write "+f.name)
    }
    // "returned": an undo that went back to the restored copy.
    private fun outcome(op:String,kept:String)=when{op=="restore"->"restored";kept=="undo"->"undone";else->"returned"}
    private fun note(s:String):String{
        runCatching{status.writeText(s+" "+System.currentTimeMillis())}
        return s
    }
    // Leftovers from finished work, run once at start-up. The small ones go first so a
    // long delete of an old undo point can't meet a copy started right after launch.
    fun sweep(){
        if(marker.exists())return
        ready.deleteRecursively()
        for(d in listOf(places.files,places.cache))
            d.listFiles()?.filter{it.name.startsWith("copy-out-") || it.name.startsWith("restore-in-")}?.forEach{it.deleteRecursively()}
        old.deleteRecursively()
    }
    fun undoInfo():CopyUndo?{
        if(!File(before,"tally.db").isFile)return null
        val a=about(before) ?:return null
        // A recording a copy without audio linked into the data in place stays when this goes, so it frees nothing.
        return CopyUndo(a.op,a.at,before.walkTopDown().filter{it.isFile && !shared(it)}.sumOf{it.length()})
    }
    private fun shared(f:File)=runCatching{android.system.Os.stat(f.path).st_nlink>1L}.getOrDefault(false)
    fun dropUndo(){if(!marker.exists())before.deleteRecursively()}
    fun lastStatus():Pair<String,Long>?=runCatching{
        val w=status.readText().trim().split(' ')
        w[0] to w[1].toLong()
    }.getOrNull()
    private fun about(dir:File):About?=runCatching{
        val o=Json.parseToJsonElement(File(dir,"about.json").readText()).jsonObject
        About(o.text("op")!!,o.text("id")!!,o.text("at")!!.toLong())
    }.getOrNull()

    // ---- Preferences ----

    fun prefsJson():JsonObject=buildJsonObject{
        for(name in carriedPrefs)putJsonObject(name){
            for((k,v) in places.prefs(name).all)when(v){
                is Boolean->putJsonObject(k){put("b",v)}
                is Int->putJsonObject(k){put("i",v)}
                is Long->putJsonObject(k){put("l",v)}
                is Float->putJsonObject(k){put("f",v)}
                is String->putJsonObject(k){put("s",v)}
                is Set<*>->putJsonObject(k){putJsonArray("set"){for(s in v)if(s is String)add(s)}}
                else->{}
            }
        }
    }
    private fun applyPrefs(json:JsonObject){
        for(name in carriedPrefs){
            val edit=places.prefs(name).edit().clear()
            (json[name] as? JsonObject)?.forEach{(k,cell)->
                val c=cell as? JsonObject ?:return@forEach
                val set=c["set"] as? JsonArray
                val p=c.values.firstOrNull() as? JsonPrimitive
                when{
                    set!=null->edit.putStringSet(k,set.mapNotNull{(it as? JsonPrimitive)?.contentOrNull}.toSet())
                    p==null->{}
                    "b" in c->p.booleanOrNull?.let{edit.putBoolean(k,it)}
                    "i" in c->p.intOrNull?.let{edit.putInt(k,it)}
                    "l" in c->p.longOrNull?.let{edit.putLong(k,it)}
                    "f" in c->p.floatOrNull?.let{edit.putFloat(k,it)}
                    "s" in c->p.contentOrNull?.let{edit.putString(k,it)}
                    else->{}
                }
            }
            if(!edit.commit())throw IOException("Couldn’t save preferences")
        }
    }

    // ---- Helpers ----

    // In app files, not the cache: Android deletes cache files when the phone runs low on space, and a
    // checked copy waits here for Replace. sweep() clears what an interrupted run leaves behind.
    private fun fresh(prefix:String):File{
        places.files.listFiles()?.filter{it.name.startsWith("$prefix-")}?.forEach{it.deleteRecursively()}
        return File(places.files,prefix+"-"+UUID.randomUUID()).also{if(!it.mkdirs())throw CopyProblem("Tally couldn’t use its temporary storage.")}
    }
    private fun entries(m:JsonObject):List<Listed> = try{
        m["entries"]!!.jsonArray.map{
            val o=it.jsonObject
            Listed(o["name"]!!.jsonPrimitive.content,o["size"]!!.jsonPrimitive.long,o["sha256"]!!.jsonPrimitive.content)
        }
    }catch(_:Exception){throw CopyProblem("This copy’s manifest is unreadable.")}
    private fun readSmall(input:InputStream,limit:Int=4 shl 20):ByteArray?{
        val out=ByteArrayOutputStream()
        val b=ByteArray(8192)
        while(true){
            val n=input.read(b)
            if(n<0)break
            out.write(b,0,n)
            if(out.size()>limit)return null
        }
        return out.toByteArray()
    }
    private fun sha256()=MessageDigest.getInstance("SHA-256")
    private fun ByteArray.hex()=joinToString(""){"%02x".format(it)}
    private fun JsonObject?.text(k:String)=(this?.get(k) as? JsonPrimitive)?.contentOrNull
    private fun SQLiteDatabase.number(sql:String):Long=rawQuery(sql,null).use{if(it.moveToFirst() && !it.isNull(0))it.getLong(0) else 0L}
    private fun SQLiteDatabase.tables():Set<String> =
        rawQuery("SELECT name FROM sqlite_master WHERE type='table'",null).use{c->buildSet{while(c.moveToNext())add(c.getString(0))}}

    companion object {
        private val photoName=Regex("photos/[A-Za-z0-9_-]{1,128}\\.jpg")
        private val cameraName=Regex("camera/$COPY_ID/[A-Za-z0-9_-]{1,128}\\.jpg(\\.info)?")
        private val audioName=Regex("meetings/$COPY_ID\\.mp3")
        private val fixed=setOf("tally.db","meetings.db","prefs.json")
        // Core's own folders: letter photos, camera originals and meeting MP3s. Features add theirs (copyDirs).
        internal val coreFolders=listOf("photos","camera","meetings")
        internal fun registry()=Features.all.flatMap{it.copyDirs}
        // What a copy may hold: the databases, the preferences, core's files and those each folder allows.
        fun allowed(name:String)=holds(name,registry())
        internal fun holds(name:String,folders:List<CopyDir>)=name in fixed || photoName.matches(name) ||
            cameraName.matches(name) || audioName.matches(name) || folders.any{it.names.matches(name)}
        // A file in a folder this build doesn't know, such as a removed feature's: a plain folder name, then a path of
        // plain parts. A restore checks it against the manifest and leaves it out.
        private val folderName=Regex("[a-z0-9][a-z0-9_-]{0,63}")
        internal fun foreign(name:String,folders:List<CopyDir>):Boolean{
            val path=name.split('/')
            return path.size in 2..17 && name.length<=1024 && folderName.matches(path[0]) && path[0] !in coreFolders &&
                folders.none{it.dir==path[0]} &&
                path.drop(1).all{p->p.isNotEmpty() && p.length<=255 && p!="." && p!=".." && p.none{it=='\\' || it<' ' || it=='\u007f'}}
        }
        // The photo count: letter photos and camera originals, never a JPG in a feature's folder (a kept result's chart).
        fun isPhoto(name:String)=name.endsWith(".jpg") && (name.startsWith("photos/") || name.startsWith("camera/"))
        private val base64=Regex("[A-Za-z0-9+/]+={0,2}")
        // IV, tag and at least one byte, Base64. Hex digests and plain options never qualify.
        fun looksSealed(v:String)=v.length>=40 && v.length%4==0 && base64.matches(v) && v.any{it !in "0123456789abcdef"}
        // The sealed values a database holds: the provider bank and any option/... key.
        fun sealed(db:SQLiteDatabase):Map<String,String> =
            db.rawQuery("SELECT k,v FROM local WHERE k='secret' OR k LIKE 'option/%'",null).use{c->
                buildMap<String,String>{while(c.moveToNext()){val v=c.getString(1) ?:continue;if(looksSealed(v))put(c.getString(0),v)}}
            }
    }
}
