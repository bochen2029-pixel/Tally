package org.wholemachine.tally

import android.content.SharedPreferences
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// Regression tests for defects found in the 0.11 functional review of Keep a copy, then (0.14) Keep a copy and the
// lit window from the feature registry: each feature's folders, a tolerant restore and the window's signals.
class CopyTests {
    private val hour=3_600_000L

    @Test fun aReturnTheRestartCancelledPauses(){
        // Before the restart Tally cancels all background work, so a letter by post (or a short wait) from the
        // data now in place has nothing to bring its reply. That letter pauses, so it no longer says "Writing back".
        val since=1_766_000_000_000L
        fun book(vararg letters:Exchange)=LetterBook("b","prompt",letters.toList(),0,listOf("prompt"))
        val posted=Pause(Move.LATER,Basis.LETTER,since-2*hour,since+2*hour)
        val letter=Exchange("t1","A long letter about the lake.",pause=posted)
        assertEquals("t1",book(letter).cancelledReturn(since))
        val wait=Pause(Move.WAIT,Basis.MORE,since-60_000L,since-30_000L)
        assertEquals("t2",book(Exchange("t2","One more thing…",pause=wait)).cancelledReturn(since))
        // Already paused, claimed, answered or left quiet: nothing to do.
        assertNull(book(letter.copy(pause=posted.copy(state=PauseState.HELD))).cancelledReturn(since))
        assertNull(book(letter.copy(pause=posted.copy(state=PauseState.AUTOMATIC))).cancelledReturn(since))
        assertNull(book(letter.copy(answer="Dear writer,")).cancelledReturn(since))
        assertNull(book(Exchange("t3","Good night.",pause=Pause(Move.QUIET,Basis.CLOSING,since-hour))).cancelledReturn(since))
        // A return planned after the restart has its own work, and only the newest letter can be waiting.
        assertNull(book(letter.copy(pause=posted.copy(at=since+1_000L,due=since+3*hour))).cancelledReturn(since))
        assertNull(book(letter,Exchange("t4","And another.",answer="A reply.")).cancelledReturn(since))
    }

    @Test fun aCopyIsCheckedOutsideTheCache(){
        // Android deletes cache files when the phone runs low on space, and a checked copy waits for Replace.
        // It is unpacked in app files, and a refused copy leaves nothing behind.
        val root=Files.createTempDirectory("copy").toFile()
        try{
            val places=CopyPlaces(File(root,"databases"),File(root,"files"),File(root,"cache")){error("No preferences here.")}
            listOf(places.databases,places.files,places.cache).forEach{it.mkdirs()}
            val zip=ByteArrayOutputStream().also{out->
                ZipOutputStream(out).use{z->z.putNextEntry(ZipEntry("photos/a1.jpg"));z.write(ByteArray(4096){it.toByte()});z.closeEntry()}
            }.toByteArray()
            val seen=mutableListOf<String>()
            val refused=assertThrows(CopyProblem::class.java){
                CopyKeeper(places).stage(ByteArrayInputStream(zip),zip.size.toLong(),emptyMap()){_,_->
                    seen+=places.files.list().orEmpty().map{"files/$it"}+places.cache.list().orEmpty().map{"cache/$it"}
                }
            }
            assertEquals("This file isn’t a Tally copy.",refused.human)
            assertTrue(seen.toString(),seen.isNotEmpty() && seen.all{it.startsWith("files/restore-in-")})
            assertTrue(places.files.list().orEmpty().isEmpty() && places.cache.list().orEmpty().isEmpty())
            // What an interrupted run leaves, here or in the cache of an earlier version, goes at the next start.
            // The data kept for undo stays.
            listOf("files/restore-in-1/photos","files/copy-out-2","cache/restore-in-3","files/before-restore").forEach{File(root,it).mkdirs()}
            CopyKeeper(places).sweep()
            assertEquals(listOf("before-restore"),places.files.list()!!.toList())
            assertTrue(places.cache.list().orEmpty().isEmpty())
        }finally{root.deleteRecursively()}
    }

    // ---- 0.14: the registry (design-014 §2.2) ----

    // Two folders as a feature declares them (copyDirs): notes compressed, prints stored as they are.
    private val notes=CopyDir("notes",Regex("notes/[a-z]{1,16}\\.txt"),stored=false)
    private val prints=CopyDir("prints",Regex("prints/$COPY_ID/[a-z]{1,16}\\.png"),stored=true)

    // A phone in a temporary directory, its preferences in memory.
    private fun phone(root:File,name:String):CopyPlaces{
        val prefs=HashMap<String,Prefs>()
        return CopyPlaces(File(root,"$name/databases"),File(root,"$name/files"),File(root,"$name/cache")){prefs.getOrPut(it){Prefs()}}
            .also{p->listOf(p.databases,p.files,p.cache).forEach{it.mkdirs()}}
    }
    private fun put(p:CopyPlaces,name:String,text:String)=File(p.files,name).apply{parentFile!!.mkdirs();writeText(text)}
    private fun sha(b:ByteArray)=MessageDigest.getInstance("SHA-256").digest(b).joinToString(""){"%02x".format(it)}
    // A copy as save() writes one: the entries, then manifest.json with each listed entry's size and SHA-256.
    private fun zipOf(entries:Map<String,ByteArray>,listed:Map<String,ByteArray> =entries):ByteArray=ByteArrayOutputStream().also{out->
        ZipOutputStream(out).use{z->
            for((name,bytes) in entries){z.putNextEntry(ZipEntry(name));z.write(bytes);z.closeEntry()}
            val manifest=buildJsonObject{
                put("format",COPY_FORMAT)
                putJsonArray("entries"){for((name,bytes) in listed)addJsonObject{put("name",name);put("size",bytes.size);put("sha256",sha(bytes))}}
            }
            z.putNextEntry(ZipEntry("manifest.json"));z.write(manifest.toString().toByteArray());z.closeEntry()
        }
    }.toByteArray()
    // What a keeper puts in a copy: stand-ins for the databases and the preferences, then its files.
    private fun copyFrom(k:CopyKeeper):Map<String,ByteArray> =
        linkedMapOf("tally.db" to "letters".toByteArray(),"meetings.db" to "rooms".toByteArray(),"prefs.json" to "{}".toByteArray())+
            k.files(false).associate{it.name to it.file.readBytes()}
    // Checks a copy into a staging folder and swaps it in as the next start does. The database checks between the two
    // need Android, so the stand-ins skip them.
    private fun restore(k:CopyKeeper,p:CopyPlaces,zip:ByteArray):CopyKeeper.Unpacked{
        val dir=File(p.files,"restore-in-check").apply{mkdirs()}
        val copy=k.unpack(ByteArrayInputStream(zip),zip.size.toLong(),dir){_,_->}
        k.ready(CopyStaged(dir,0L,"",CopyCounts(0,0,0L,0,0,0),false,0,0,0,0,0))
        assertEquals("restored",k.applyPending())
        return copy
    }

    @Test fun theRegistryFoldersAreWrittenAllowedAndRestored(){
        val root=Files.createTempDirectory("copy").toFile()
        try{
            val id=UUID.randomUUID().toString()
            val here=phone(root,"here")
            put(here,"photos/a1.jpg","photo")
            put(here,"notes/second.txt","two");put(here,"notes/first.txt","one")
            put(here,"notes/Not Mine.txt","x");put(here,"notes/deeper/third.txt","x")
            put(here,"prints/$id/chart.png","png")
            put(here,"meetings/$id.mp3","mp3")
            val keeper=CopyKeeper(here,listOf(notes,prints))
            // Written: photos, then each folder in registry order, its files in name order and only the names it allows.
            // Meeting audio comes last, and only when the owner asks for it.
            assertEquals(listOf("photos/a1.jpg" to true,"notes/first.txt" to false,"notes/second.txt" to false,"prints/$id/chart.png" to true),
                keeper.files(false).map{it.name to it.stored})
            assertEquals("meetings/$id.mp3",keeper.files(true).last().name)
            // Allowed in a copy by the registry that has these folders, and by no other.
            assertTrue(keeper.files(true).all{CopyKeeper.holds(it.name,listOf(notes,prints))})
            assertFalse(CopyKeeper.holds("notes/first.txt",listOf(prints)))
            assertFalse(CopyKeeper.allowed("notes/first.txt"))
            // Restored: the copy's folders replace another phone's, which wait in before-restore for an undo.
            val there=phone(root,"there")
            File(there.databases,"tally.db").writeText("earlier")
            put(there,"notes/old.txt","old");put(there,"photos/b2.jpg","older")
            val back=CopyKeeper(there,listOf(notes,prints))
            assertTrue(restore(back,there,zipOf(copyFrom(keeper))).left.isEmpty())
            assertEquals("letters",File(there.databases,"tally.db").readText())
            assertEquals(listOf("one","two","png","photo"),
                listOf("notes/first.txt","notes/second.txt","prints/$id/chart.png","photos/a1.jpg").map{File(there.files,it).readText()})
            assertFalse(File(there.files,"notes/old.txt").exists() || File(there.files,"photos/b2.jpg").exists())
            assertEquals("old",File(there.files,"before-restore/notes/old.txt").readText())
            back.undoReady()
            assertEquals("undone",back.applyPending())
            assertEquals("old",File(there.files,"notes/old.txt").readText())
            assertFalse(File(there.files,"notes/first.txt").exists() || File(there.files,"prints").exists())
        }finally{root.deleteRecursively()}
    }

    // A copy made with a feature comes back on a build without it: that feature's folder is checked, then left out.
    @Test fun anUnknownFolderIsCheckedThenLeftOut(){
        val root=Files.createTempDirectory("copy").toFile()
        try{
            val id=UUID.randomUUID().toString()
            val here=phone(root,"here")
            put(here,"photos/a1.jpg","photo");put(here,"notes/first.txt","one");put(here,"prints/$id/chart.png","png")
            val made=copyFrom(CopyKeeper(here,listOf(notes,prints)))
            val there=phone(root,"there")
            put(there,"prints/$id/mine.png","kept")
            val without=CopyKeeper(there,listOf(notes))
            val copy=restore(without,there,zipOf(made))
            assertEquals(listOf("prints/$id/chart.png"),copy.left)
            assertEquals(listOf("tally.db","meetings.db","prefs.json","photos/a1.jpg","notes/first.txt"),copy.kept)
            assertEquals("one",File(there.files,"notes/first.txt").readText())
            assertEquals("photo",File(there.files,"photos/a1.jpg").readText())
            // Never written, and this phone's own files in that folder stay where they are.
            assertFalse(File(there.files,"prints/$id/chart.png").exists() || File(there.files,"before-restore/prints").exists())
            assertEquals("kept",File(there.files,"prints/$id/mine.png").readText())
            // Checked like every entry: a damaged, unlisted or missing one refuses the whole copy.
            val scratch=File(root,"scratch")
            fun refused(zip:ByteArray)=assertThrows(CopyProblem::class.java){
                scratch.deleteRecursively();scratch.mkdirs()
                without.unpack(ByteArrayInputStream(zip),zip.size.toLong(),scratch){_,_->}
            }.human
            assertEquals("prints/$id/chart.png in this copy doesn’t match its checksum. The file is damaged, so nothing was changed.",
                refused(zipOf(made+("prints/$id/chart.png" to "PNG".toByteArray()),made)))
            assertEquals("This copy holds a file its manifest doesn’t list (prints/$id/extra.png).",
                refused(zipOf(made+("prints/$id/extra.png" to "x".toByteArray()),made)))
            assertEquals("This copy is missing prints/$id/chart.png. Nothing was changed.",refused(zipOf(made-"prints/$id/chart.png",made)))
            // Only a plain name in a folder of its own: anything else, or a name a known folder doesn't allow, isn't a copy.
            for(bad in listOf("prints/../tally.db","prints//x.png","prints/./x.png","prints/a\\b.png","../prints/x.png","/prints/x.png",
                    "stray.txt","tally.db/x","Prints/x.png","photos/x.png","meetings/x.mp3","notes/Not Mine.txt","notes/deeper/x.txt"))
                assertEquals(bad,"This file isn’t a Tally copy.",refused(zipOf(made+(bad to "x".toByteArray()))))
        }finally{root.deleteRecursively()}
    }

    // Every feature's folder has a name of its own and none of core's, and its names stay inside it. The name is plain,
    // so a build without that feature leaves the folder out of a restore instead of refusing the copy.
    @Test fun featureFoldersAreUniqueAndPlain(){
        val folders=CopyKeeper.registry()
        assertEquals(Features.all.flatMap{it.copyDirs}.map{it.dir},folders.map{it.dir})
        assertEquals("unique",folders.size,folders.map{it.dir}.toSet().size)
        for(d in folders){
            assertFalse(d.dir,d.dir in CopyKeeper.coreFolders)
            assertTrue(d.dir,d.names.pattern.startsWith(d.dir+"/"))
            assertFalse(d.dir,CopyKeeper.foreign(d.dir+"/x",folders))
            assertTrue(d.dir,CopyKeeper.foreign(d.dir+"/x",folders-d))
        }
        for(core in CopyKeeper.coreFolders)assertFalse(core,CopyKeeper.foreign("$core/x",emptyList()))
    }

    // The lit window: core knows a waiting letter and a reply being written; the features signal the rest.
    @Test fun theWindowReadsTheFeaturesSignals(){
        val move=WindowSignal(yourMove=true,opens="board_book")
        val coming=WindowSignal(onItsWay=true,opens="board_book")
        val plan=WindowSignal(plans=true)
        fun w(letter:Boolean,writing:Boolean,vararg s:WindowSignal)=windowOf(letter,writing,s.toList(),"June","b")
        assertEquals(WindowState(false,false,"All quiet","June"),w(false,false))
        // Your move sends up no smoke of its own, and only Your move opens what its signal names.
        assertEquals(WindowState(false,false,"Your move","June","board_book" to "b"),w(false,false,move))
        assertEquals(WindowState(false,true,"Your move","June","board_book" to "b"),w(false,true,plan,move))
        assertEquals(WindowState(true,true,"A letter is waiting","June"),w(true,true,move))
        assertEquals(WindowState(false,true,"June is writing","June"),w(false,true,coming))
        assertEquals(WindowState(false,true,"A move is on its way","June"),w(false,false,coming,plan))
        assertEquals(WindowState(false,true,"June plans to write","June"),w(false,false,plan))
    }

    // Preferences in memory: what a restore carries (carriedPrefs) lands here.
    private class Prefs:SharedPreferences{
        val values=HashMap<String,Any?>()
        override fun getAll():MutableMap<String,*> = HashMap(values)
        override fun getString(key:String?,defValue:String?)=values[key] as? String ?:defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key:String?,defValues:MutableSet<String>?)=values[key] as? MutableSet<String> ?:defValues
        override fun getInt(key:String?,defValue:Int)=values[key] as? Int ?:defValue
        override fun getLong(key:String?,defValue:Long)=values[key] as? Long ?:defValue
        override fun getFloat(key:String?,defValue:Float)=values[key] as? Float ?:defValue
        override fun getBoolean(key:String?,defValue:Boolean)=values[key] as? Boolean ?:defValue
        override fun contains(key:String?)=key in values
        override fun registerOnSharedPreferenceChangeListener(listener:SharedPreferences.OnSharedPreferenceChangeListener?){}
        override fun unregisterOnSharedPreferenceChangeListener(listener:SharedPreferences.OnSharedPreferenceChangeListener?){}
        override fun edit():SharedPreferences.Editor=Edit()
        inner class Edit:SharedPreferences.Editor{
            private val next=HashMap<String,Any?>()
            private var wipe=false
            private fun keep(key:String?,v:Any?):SharedPreferences.Editor{next[key!!]=v;return this}
            override fun putString(key:String?,value:String?)=keep(key,value)
            override fun putStringSet(key:String?,values:MutableSet<String>?)=keep(key,values)
            override fun putInt(key:String?,value:Int)=keep(key,value)
            override fun putLong(key:String?,value:Long)=keep(key,value)
            override fun putFloat(key:String?,value:Float)=keep(key,value)
            override fun putBoolean(key:String?,value:Boolean)=keep(key,value)
            override fun remove(key:String?)=keep(key,null)
            override fun clear():SharedPreferences.Editor{wipe=true;return this}
            override fun commit():Boolean{
                if(wipe)values.clear()
                for((k,v) in next)if(v==null)values.remove(k) else values[k]=v
                return true
            }
            override fun apply(){commit()}
        }
    }
}
