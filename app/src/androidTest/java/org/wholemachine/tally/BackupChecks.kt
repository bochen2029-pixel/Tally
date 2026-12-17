package org.wholemachine.tally

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

// Keep a copy without the system file picker: save the live data to a file and check
// it, refuse a copy with one changed byte, then stage the good copy and swap it into a
// temporary layout that stands in for another phone already in use, and undo that.
@RunWith(AndroidJUnit4::class)
class BackupChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as Fixtures
    private val db=app.tape
    private val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    private val scratch=File(app.cacheDir,"backup-checks-"+UUID.randomUUID())
    private fun await(f:()->Boolean)=ui.waitUntil(30000L){f()}
    private fun visible(t:String){await{ui.onAllNodesWithText(t,substring=true).fetchSemanticsNodes().isNotEmpty()}}
    private fun picture():ByteArray{
        val bmp=Bitmap.createBitmap(24,16,Bitmap.Config.ARGB_8888).apply{eraseColor(0xFF3A6B5C.toInt())}
        return ByteArrayOutputStream().also{bmp.compress(Bitmap.CompressFormat.JPEG,90,it);bmp.recycle()}.toByteArray()
    }
    private fun count(sql:String)=db.readableDatabase.rawQuery(sql,null).use{it.moveToFirst();it.getInt(0)}
    private fun sha(input:InputStream):String{
        val md=MessageDigest.getInstance("SHA-256")
        val b=ByteArray(1 shl 16)
        input.use{while(true){val n=it.read(b);if(n<0)break;md.update(b,0,n)}}
        return md.digest().joinToString(""){"%02x".format(it)}
    }
    private fun forgetPrefs(){for(name in carriedPrefs)app.deleteSharedPreferences("backup-check-"+name)}
    @After fun reset(){
        scratch.deleteRecursively()
        forgetPrefs()
        app.switches.save(emptySet())
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }

    @Test fun saveCheckRestoreAndUndo(){
        val model=vm
        forgetPrefs()
        app.switches.save(emptySet())
        val id=db.settings(null,model.seed,"test-chat","Harbour")
        app.changed()
        await{model.book?.id==id}
        val photo=Pictures(app).store(picture())
        fun turn(q:String,a:String,pic:String?=null){
            val t=UUID.randomUUID().toString()
            db.begin(id,t,q,false,photo=pic)
            db.finish(id,t,true,a)
        }
        turn("The ferry leaves at six.","Then we have the whole evening.")
        turn("Here is the harbour from the deck.","The light on the water is lovely.",photo)
        turn("Shall we keep a log?","One line a day is enough.")
        val plan=Plan.manual(id,"Check the tide table",System.currentTimeMillis()+86_400_000L,"alert")
        assertTrue(db.add(plan))
        val session=app.meetings.start(id,Brief("Harbour board","","","",MeetingMode.AUDIO,false))
        app.meetings.tick(session.id,4000,"saved")
        app.meetings.file(session.id).writeBytes(ByteArray(48_000){(it%251).toByte()})
        app.photoPrefs().edit().putBoolean("offered/$id",true).commit()
        scratch.mkdirs()

        // Save the live data and read the file back.
        val keeper=CopyKeeper(app.copyPlaces())
        val copy=File(scratch,"copy.zip")
        val entries=db.checkChain()
        val saved=copy.outputStream().use{keeper.save(db.writableDatabase,app.meetings.writableDatabase,it,true,"check",1L){_,_->}}
        copy.inputStream().use{keeper.verify(it,saved){_,_->}}
        val m=saved.manifest
        assertEquals(COPY_FORMAT,m["format"]!!.jsonPrimitive.content)
        assertEquals(entries,m["tape"]!!.jsonObject["entries"]!!.jsonPrimitive.int)
        val listed=m["entries"]!!.jsonArray.map{it.jsonObject}
        val names=listed.map{it["name"]!!.jsonPrimitive.content}
        assertTrue(names.toString(),names.containsAll(listOf("tally.db","meetings.db","prefs.json","photos/$photo.jpg","meetings/${session.id}.mp3")))
        assertEquals(count("SELECT count(DISTINCT book) FROM tape WHERE kind='prompt'"),saved.counts.profiles)
        assertEquals(count("SELECT count(*) FROM tape WHERE kind IN ('reply','outreach')"),saved.counts.letters)
        assertEquals(names.count{it.endsWith(".jpg") && !it.startsWith("workshop-results/")},saved.counts.photos)
        assertEquals(names.count{it.endsWith(".mp3")},saved.counts.mp3)
        assertTrue(saved.counts.meetings>=1 && saved.counts.letters>=3)
        ZipFile(copy).use{zip->
            assertEquals(ZipEntry.STORED,zip.getEntry("photos/$photo.jpg").method)
            assertEquals(ZipEntry.STORED,zip.getEntry("meetings/${session.id}.mp3").method)
            for(e in listed)assertEquals(e["sha256"]!!.jsonPrimitive.content,sha(zip.getInputStream(zip.getEntry(e["name"]!!.jsonPrimitive.content))))
        }

        // One changed byte in the letters is refused before anything moves.
        val bad=File(scratch,"tampered.zip")
        ZipFile(copy).use{zip->
            ZipOutputStream(bad.outputStream()).use{out->
                for(e in zip.entries()){
                    val bytes=zip.getInputStream(e).use{it.readBytes()}
                    if(e.name=="tally.db")bytes[bytes.size/2]=(bytes[bytes.size/2]+1).toByte()
                    out.putNextEntry(ZipEntry(e.name))
                    out.write(bytes)
                    out.closeEntry()
                }
            }
        }
        val other=CopyPlaces(File(scratch,"databases"),File(scratch,"files"),File(scratch,"cache")){
            app.getSharedPreferences("backup-check-$it",Context.MODE_PRIVATE)
        }
        listOf(other.databases,other.files,other.cache).forEach{it.mkdirs()}
        val target=CopyKeeper(other)
        val refused=assertThrows(CopyProblem::class.java){bad.inputStream().use{target.stage(it,bad.length(),emptyMap()){_,_->}}}
        assertTrue(refused.human,refused.human.contains("tally.db"))
        assertTrue(other.cache.listFiles().orEmpty().isEmpty() && other.files.listFiles().orEmpty().isEmpty())

        // The other phone already has a profile, a photo and a preference.
        val earlier=Tape(app,File(other.databases,"tally.db").path)
        val june=earlier.settings(null,"A different voice.","test-chat","June")
        earlier.close()
        File(other.files,"photos").mkdirs()
        File(other.files,"photos/old.jpg").writeBytes(picture())
        other.prefs("switches").edit().putBoolean("plain",true).commit()

        val staged=copy.inputStream().use{target.stage(it,copy.length(),CopyKeeper.sealed(db.readableDatabase)){_,_->}}
        assertEquals(saved.counts,staged.counts)
        assertTrue(staged.audio)
        assertEquals(0,staged.keysDropped)
        target.ready(staged)
        assertEquals("restored",target.applyPending())
        val restored=Tape(app,File(other.databases,"tally.db").path)
        try{
            val want=db.load(id).letters.map{Triple(it.user,it.answer,it.photo)}
            assertEquals(3,want.size)
            assertEquals(want,restored.load(id).letters.map{Triple(it.user,it.answer,it.photo)})
            assertEquals(entries,restored.checkChain())
            assertEquals(id,restored.currentId())
            assertTrue(restored.agenda(id).any{it.id==plan.id && it.topic=="Check the tide table"})
            assertEquals(saved.created.toString(),restored.setting("backupAt"))
            assertNull(restored.library().firstOrNull{it.id==june})
        }finally{restored.close()}
        assertTrue(File(other.files,"photos/$photo.jpg").isFile)
        assertFalse(File(other.files,"photos/old.jpg").exists())
        assertEquals(48_000L,File(other.files,"meetings/${session.id}.mp3").length())
        SQLiteDatabase.openDatabase(File(other.databases,"meetings.db").path,null,SQLiteDatabase.OPEN_READONLY).use{room->
            room.rawQuery("SELECT title,status FROM meetings WHERE id=?",arrayOf(session.id)).use{
                assertTrue(it.moveToFirst())
                assertEquals("Harbour board",it.getString(0))
                assertEquals("saved",it.getString(1))
            }
        }
        assertTrue(other.prefs("photoChoices").getBoolean("offered/$id",false))
        assertFalse(other.prefs("switches").getBoolean("plain",true))

        // Undo puts the earlier data back and keeps the restored data for a return.
        assertEquals("restore",target.undoInfo()?.op)
        target.undoReady()
        assertEquals("undone",target.applyPending())
        val back=Tape(app,File(other.databases,"tally.db").path)
        try{assertEquals(listOf(june),back.library().map{it.id})}finally{back.close()}
        assertTrue(File(other.files,"photos/old.jpg").isFile)
        assertFalse(File(other.files,"meetings").exists())
        assertTrue(other.prefs("switches").getBoolean("plain",false))
        assertEquals("undo",target.undoInfo()?.op)

        // Going back to the restored copy keeps the earlier data again, labelled as such.
        target.undoReady()
        assertEquals("returned",target.applyPending())
        val again=Tape(app,File(other.databases,"tally.db").path)
        try{assertEquals(id,again.currentId())}finally{again.close()}
        assertTrue(File(other.files,"photos/$photo.jpg").isFile)
        assertFalse(File(other.files,"photos/old.jpg").exists())
        assertEquals("restore",target.undoInfo()?.op)

        // The page and the Settings row show the last copy.
        db.configure("backupAt",saved.created.toString())
        ui.runOnIdle{model.page=Page.BACKUP}
        visible("Last copy · "+whenText(saved.created))
        visible("Choose a copy")
        ui.runOnIdle{model.closePage()}
        await{model.page==Page.SETTINGS}
        visible("Keep a copy")
        visible("Last copy · ")
    }
}
