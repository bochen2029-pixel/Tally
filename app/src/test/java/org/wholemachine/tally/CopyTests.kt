package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// Regression tests for defects found in the 0.11 functional review of Keep a copy.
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
}
