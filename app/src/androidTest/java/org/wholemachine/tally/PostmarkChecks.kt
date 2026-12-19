package org.wholemachine.tally

import android.app.Notification
import android.app.NotificationManager
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.util.UUID

// Postmarks on a device (Notices.kt): her letter arrives as one conversation per profile, her opening lines under her
// name, private on the lock screen, never while that chat is on screen, and cleared when it opens. The Reply box sends
// the owner's words as an ordinary letter through the feature that posts letters in the background, and the saved
// draft survives it. With nothing able to send them, the words become the draft. Core: it reaches the sender only
// through the registry, and reads the waiting letter by its stored key. Needs notifications allowed for Tally.
@RunWith(AndroidJUnit4::class)
class PostmarkChecks {
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as Fixtures
    private val db=app.tape
    private val shade get()=app.getSystemService(NotificationManager::class.java)
    private var profile:String?=null
    private val reply="Long and strange. The second mechanism was the one I hadn’t drawn, of course.\n\nBut I think it went well."

    private fun waitFor(ms:Long=10_000L,f:()->Boolean){
        val end=SystemClock.uptimeMillis()+ms
        while(!f()){
            if(SystemClock.uptimeMillis()>end)fail("Timed out")
            Thread.sleep(100)
        }
    }
    private fun open():String{
        app.switches.save(emptySet())
        val id=db.settings(null,"You are Tally.","test-chat","Tally")
        profile=id
        app.visibleChat=null
        return id
    }
    // A finished exchange: the owner's letter and her reply on the tape. Its turn.
    private fun exchange(id:String,ask:String,answer:String):String{
        val turn=UUID.randomUUID().toString()
        db.begin(id,turn,ask,false)
        db.finish(id,turn,true,answer)
        return turn
    }
    private fun shown(id:String)=shade.activeNotifications.firstOrNull{it.id==postmarkId(id)}?.notification
    private fun lines(n:Notification?)=n?.let{NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(it)}?.messages.orEmpty()
    private fun replyAction(n:Notification)=n.actions.orEmpty().firstOrNull{it.remoteInputs?.isNotEmpty()==true}
    private fun answer(n:Notification,words:String){
        val action=replyAction(n) ?:return fail("No Reply on the notice")
        val intent=Intent()
        RemoteInput.addResultsToIntent(action.remoteInputs,intent,Bundle().apply{putCharSequence(NOTICE_REPLY_KEY,words)})
        action.actionIntent.send(app,0,intent)
    }

    @After fun clean(){
        profile?.let{id->
            clearPostmark(app,id)
            app.switches.save(emptySet())
            // A letter from the reply box this check left waiting never posts later, during another test class.
            runCatching{db.writableDatabase.execSQL("DELETE FROM local WHERE k=?",arrayOf("option/outbox/$id"))}
        }
    }

    @Test fun herOpeningLinesUnderHerName(){
        val id=open()
        val turn=exchange(id,"How was the exam?",reply)
        postmark(app,id,turn)
        waitFor{shown(id)!=null}
        val n=shown(id)!!
        val last=lines(n).last()
        assertEquals(opening(reply),last.text.toString())
        assertEquals("Tally",last.person?.name?.toString())
        // A conversation notice is titled by Android from the person who wrote (her name); "A letter from Tally" is the
        // builder's title, which MessagingStyle replaces on Android 9 and later.
        assertTrue(n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().contains("Tally"))
        // The lock screen shows only who wrote.
        assertEquals(Notification.VISIBILITY_PRIVATE,n.visibility)
        assertEquals("A letter from Tally",n.publicVersion?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertNull(n.publicVersion?.extras?.getCharSequence(Notification.EXTRA_TEXT))
        // A second letter joins the same conversation, newest last.
        val second=exchange(id,"And now?","Now I'd sleep for a week.")
        postmark(app,id,second)
        waitFor{lines(shown(id)).size==2}
        assertEquals("Now I'd sleep for a week.",lines(shown(id)).last().text.toString())
        // Opening the chat clears it, and the next letter starts a new conversation.
        clearPostmark(app,id)
        waitFor{shown(id)==null}
        waitFor{db.setting("notice/thread/$id")==null}
    }

    @Test fun neverWhileThatChatIsOnScreen(){
        val id=open()
        val turn=exchange(id,"How was the exam?",reply)
        app.visibleChat=id
        postmark(app,id,turn)
        Thread.sleep(500)
        assertNull(shown(id))
        assertNull(db.setting("notice/thread/$id"))
        app.visibleChat=null
    }

    @Test fun aReplyGoesAsALetterAndKeepsTheDraft(){
        val id=open()
        val turn=exchange(id,"How was the exam?",reply)
        db.putDraft(id,"Half a thought about the tap")
        assertTrue(canAnswerFromNotice(app,id))
        postmark(app,id,turn)
        waitFor{shown(id)!=null}
        answer(shown(id)!!,"Thank you. Sleep first, then the tap.")
        // Posted again at once with the owner's words in the conversation, which ends the reply's spinner. In a full
        // suite Post it later's worker often posts the letter within milliseconds, and her answer may then follow it, so
        // the words are looked for anywhere in the conversation or already on the tape as their letter.
        val words="Thank you. Sleep first, then the tap."
        fun posted()=db.load(id).letters.any{it.user==words}
        waitFor{posted() || lines(shown(id)).any{it.text?.toString()==words}}
        shown(id)?.let{n->assertNull(lines(n).lastOrNull{it.text?.toString()==words}?.person?.name?.takeIf{it!="You"})}
        // The words wait to be posted now as an ordinary letter of theirs, or have gone as one; the composer's draft stays.
        val waiting=db.setting("outbox/$id").orEmpty()
        assertTrue(waiting,posted() || (waiting.contains(words) && waiting.contains("\"box\":true")))
        assertEquals("Half a thought about the tap",db.load(id).draft)
        shown(id)?.let{n->assertNull(n.extras.getCharSequence(Notification.EXTRA_SUB_TEXT))}
    }

    @Test fun withNothingToSendItTheWordsBecomeTheDraft(){
        val id=open()
        val turn=exchange(id,"How was the exam?",reply)
        db.putDraft(id,"Half a thought")
        // Everything off, as Text only: nothing can send a letter in the background, so the notice has no Reply.
        app.switches.save(Module.entries.map{it.name}.toSet())
        assertFalse(canAnswerFromNotice(app,id))
        postmark(app,id,turn)
        waitFor{shown(id)!=null}
        assertNull(replyAction(shown(id)!!))
        // A reply that was already on its way when that changed still keeps the owner's words.
        answerFromNotice(app,id,turn,"Later, then.")
        assertEquals("Half a thought\n\nLater, then.",db.load(id).draft)
        waitFor{shown(id)?.extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()==NOTICE_DRAFTED}
        assertNull(db.setting("outbox/$id"))
    }
}
