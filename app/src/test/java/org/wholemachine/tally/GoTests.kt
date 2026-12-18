package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test

class GoTests{
    private fun play(vararg labels:String):GoGrid=GoGrid(9).apply{for(v in labels)play(vertexPoint(v,9)!!)}
    @Test fun invitationsAreDeliberate(){
        for(s in listOf("lets play Go","Let's play Go!","Hey Tally, let’s play a game of Go.","Play Go","Can we play Go?","resume our Go game","open the go board"))
            assertTrue(s,wantsGo(s))
        for(s in listOf("What is Go?", "Don't play Go", "Let's go", "They said let's play Go.","Let's play golf.","Write a Go program","\"let’s play go\""))
            assertFalse(s,wantsGo(s))
        // The owner's own words went to chat as a letter instead of opening the board.
        for(s in listOf("Hey Tally, go play Go with me","Let's go play Go","Can we go play Go?"))assertTrue(s,wantsGo(s))
        for(s in listOf("Let's go play golf.","Go away","Go play outside"))assertFalse(s,wantsGo(s))
    }
    @Test fun capturesAndSuicide(){
        val b=play("A2","A1","B1")
        assertEquals(1,b.byBlack)
        assertEquals('.',b.cells[72])
        assertEquals(0,b.numbers[72])
        assertTrue(b.issue(72)!!.contains("liberties"))
        assertNotNull(b.issue(73))
        assertEquals(3,b.ply)
    }
    @Test fun positionalSuperko(){
        val b=play("C4","C3","B3","B2","D3","D2","H8","C1","C2")
        assertEquals(1,b.byBlack)
        assertTrue(b.issue(vertexPoint("C3",9)!!)!!.contains("Superko"))
        assertNull(b.issue(PASS))
    }
    @Test fun boardAndScore(){
        for(n in listOf(9,13,19)){
            for(p in 0 until n*n)assertEquals(p,vertexPoint(vertex(p,n),n))
            assertNull(vertexPoint("I5",n))
        }
        val b=play("A1","J9")
        assertEquals(1,b.area().black);assertEquals(1,b.area().white)
        assertEquals("W+6.5",b.area().result)
        assertEquals(81,b.area(setOf(8)).black)
        assertEquals(1,b.area().black)
    }
    @Test fun clockAndNotes(){
        val at=1234L
        val g=GoGame("profile",9,'B').played(StoneMove(0,"First",at),"route")
        assertEquals(GoPhase.READY,g.phase)
        val thinking=g.copy(phase=GoPhase.ASKING,due=at)
        val answer=goChoice(g,"""{"move":"J1","minutes":5000,"note":"A long way from you."}""")
        val sealed=thinking.seal(answer,at+5)
        assertEquals(at+GO_WINDOW,sealed.due)
        assertEquals(sealed,GoGame.read(g.book,g.id,0,sealed.pack()))
        assertFalse(GoSgf.export(sealed).contains(answer.move.note))
        assertEquals(1,sealed.tick(at+GO_WINDOW-1).moves.size)
        val done=sealed.tick(at+GO_WINDOW)
        assertEquals(GoPhase.YOURS,done.phase)
        assertEquals(2,done.moves.size)
        assertEquals(0,done.takeBack().moves.size)
        assertEquals("B+T",g.tick(at+GO_WINDOW).result)
        assertEquals(GoPhase.YOURS,thinking.seal(answer.copy(minutes=0),at+5).phase)
        for(v in listOf("A9","I9","Z90"))assertThrows(RequestIssue::class.java){goChoice(g,"""{"move":"$v"}""")}
        val f=goFrame(g,"My voice")
        assertTrue(f.prompt.startsWith("My voice"))
        assertTrue(f.pairs.isEmpty() && f.jsonOnly)
        assertTrue(f.fresh.contains("First"))
    }
    @Test fun doublePassAndResume(){
        val g=GoGame("profile",9,'B').played(StoneMove(PASS,"",1),"route")
        val done=g.copy(phase=GoPhase.SEALED,pending=StoneMove(PASS),due=3L).tick(4)
        assertEquals(GoPhase.COUNT,done.phase)
        assertEquals(GoPhase.READY,done.copy(reset=2).next(8,"route").played(StoneMove(PASS,"",10),"route").phase)
    }
    @Test fun sgfRoundTripAndIsolation(){
        val g=GoGame("profile",19,'B',moves=listOf(StoneMove(0,"Square ] and \\ slash."),StoneMove(PASS),StoneMove(360,"Corner")))
        val encoded=GoSgf.export(g)
        assertTrue(encoded.contains(";B[aa]"));assertTrue(encoded.contains(";W[]"));assertTrue(encoded.contains(";B[ss]"))
        val imported=GoSgf.read(encoded,"archive")
        assertEquals(GoPhase.REVIEW,imported.phase)
        assertEquals(g.moves,imported.moves)
        assertEquals(g.grid.cells,imported.grid.cells)
        for(file in listOf("(;GM[1]SZ[19];B[aa];W[aa])","(;GM[1]SZ[19];W[aa])","(;SZ[9]AB[aa])","(;SZ[9](;B[aa])(;B[bb]))","(;SZ[999])","(;SZ[9];B[aa]"))
            assertThrows(IllegalArgumentException::class.java){GoSgf.read(file,"p")}
    }
}
