package org.wholemachine.tally

import android.content.ContentValues
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.util.UUID

// Go's plates for the bound volume (GoVolume.kt) on a phone: a finished game, saved as the board saves it, gives one plate
// after the first letter at or after its end, and its picture is drawn at the width asked. Without that letter, or with
// Go switched off, there is none.
@RunWith(AndroidJUnit4::class)
class GoVolumeChecks {
    private val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Fixtures
    private val db=app.tape

    @After fun reset(){app.switches.save(emptySet())}

    @Test fun aFinishedGameIsAPlateAfterTheLetterThatFollowedIt(){
        app.switches.save(emptySet())
        val prompt=app.assets.open("tally.txt").bufferedReader().use{it.readText().trimEnd()}
        val id=db.settings(null,prompt,"test-chat","Juniper")
        fun turn(q:String,a:String):String{
            val t=UUID.randomUUID().toString()
            db.begin(id,t,q,false)
            db.finish(id,t,true,a)
            return t
        }
        turn("Your move, and mind the corner.","I took the corner.")
        Thread.sleep(30)
        val end=System.currentTimeMillis()
        val g=GoGame(id,9,'B',created=end-60_000L,moves=listOf(StoneMove(40,at=end-50_000L),StoneMove(PASS,at=end-1_000L),
            StoneMove(PASS,at=end)),phase=GoPhase.FINISHED,since=end,result="B+R")
        db.writableDatabase.insertOrThrow("go_games",null,ContentValues().apply{
            put("book",id);put("id",g.id);put("revision",0);put("active",0);put("body",g.pack())
        })
        Thread.sleep(30)
        val after=turn("Good game.","It was. Another?")
        val book=db.load(id)
        val letters=book.letters.filter{it.answer!=null}
        val plate=app.goPlates(book,letters).single()
        assertEquals(after,plate.after)
        assertTrue(plate.caption,plate.caption.startsWith("Correspondence Go · 9 × 9 · You won by resignation · "))
        val jpeg=requireNotNull(plate.jpeg(600))
        val picture=requireNotNull(BitmapFactory.decodeByteArray(jpeg,0,jpeg.size))
        assertEquals(600,picture.width)
        assertEquals(600,picture.height)
        picture.recycle()
        assertTrue(app.goPlates(book,letters.filter{it.id!=after}).isEmpty())
        assertEquals(1,Features.on(app).flatMap{it.plates(app,book,letters)}.size)
        app.switches.save(setOf(Module.GO.name))
        assertTrue(app.goPlates(book,letters).isEmpty())
        assertTrue(Features.on(app).flatMap{it.plates(app,book,letters)}.isEmpty())
    }
}
