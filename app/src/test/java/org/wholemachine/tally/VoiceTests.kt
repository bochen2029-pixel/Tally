package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test

// Regression tests for defects found in the functional review of voice: conversation mode, timers and the open-chat listener.
class VoiceTests {
    private val said="I think the room has too many windows."

    // Conversation mode hears the whole reply on one socket, so the third "yeah" used to arrive as three words:
    // enough to cut the reply off and send "Okay. Right. Yeah." as the next letter.
    @Test fun acknowledgmentsDoNotAddUpToAnInterruption(){
        assertEquals(Floor.IGNORE,floor("Okay. Right. Yeah",said))
        assertEquals(Floor.IGNORE,floor("Yeah, okay",said))
        assertEquals(Floor.IGNORE,floor("Mm-hmm. Mm-hmm",said))
        assertEquals(Floor.IGNORE,floor("Mhmm",said))
        // What was let pass stays behind, so a later cue is still a cue, and nothing more than one.
        assertEquals("wait",spokenAfter("Yeah. Okay. Wait","Yeah. Okay."))
        assertEquals(Floor.GIVE,floor(spokenAfter("Yeah. Okay. Wait","Yeah. Okay"),said))
        assertEquals(Floor.GIVE,floor(spokenAfter("Mm-hmm. Stop","Mm-hmm."),said))
        assertTrue(pauseOnly(spokenAfter("Yeah. Wait.","Yeah")))
        assertFalse(pauseOnly(spokenAfter("Yeah. Wait, what about the clock?","Yeah.")))
        assertEquals("",spokenAfter("Yeah.","yeah"))
        // A transcript revised from its start, or a longer word, is judged whole as before.
        assertEquals("yes i meant the house",spokenAfter("Yes, I meant the house","Yeah"))
        assertEquals("yeahs",spokenAfter("yeahs","yeah"))
        assertEquals("but why",spokenAfter("But why",""))
        // Real speech still takes the floor, and a word said after cutting in is still an answer.
        assertEquals(Floor.GIVE,floor(spokenAfter("Yeah. But what about the door","Yeah."),said))
        assertEquals(Floor.GIVE,floor("Oh wait hold on",said))
        assertEquals(Floor.IGNORE,floor("the room has too many",said))
        assertFalse(pauseOnly("Yes."))
    }

    @Test fun aPoliteTimerRequestStillSetsATimer(){
        assertEquals(300,secondsFor("Can you please set a timer for five minutes?"))
        assertEquals(600,secondsFor("Could you please start a 10 minute timer"))
        assertEquals(300,secondsFor("Please can you set a timer for 5 minutes"))
        assertEquals(1800,secondsFor("Could you set a timer for half an hour, please?"))
        assertNull(secondsFor("Can you please not set a timer for five minutes"))
        assertNull(secondsFor("Can you please set a timer for five to ten minutes"))
    }

    // Waiting for its wake phrase, the open-chat listener holds nothing up: a reply that comes back by itself
    // and the Memory page go on around it, as typing and sending already did. One rule decides it everywhere:
    // VoiceState.busy (PhotoCommand.kt).
    @Test fun theOpenChatListenerIsNotAVoiceSession(){
        assertFalse(VoiceState().busy())
        assertFalse(VoiceState(VoiceService.PHOTOS,"Hey Tally · photos only").busy())
        assertFalse(VoiceState(VoiceService.PHOTOS,"Hey Tally · meeting invitations and photos").busy())
        assertTrue(VoiceState(VoiceService.PHOTOS,"Listening to you…",true).busy())
        assertTrue(VoiceState(VoiceService.PHOTOS,"Waiting for a reply…").busy())
        assertTrue(VoiceState(VoiceService.HOT,"Listening for Hey Tally or Hi Tally").busy())
        assertTrue(VoiceState(VoiceService.ONCE,"Dictating · tap to finish",true).busy())
        // A transcript held for review after the session ended is no session either.
        assertFalse(VoiceState(status="JEV held this turn for review.",draft="hello",book="b").busy())
    }
}
