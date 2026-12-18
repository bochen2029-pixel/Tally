package org.wholemachine.tally

import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * One writer, one published immutable prefix. The SQLite tape is authoritative.
 * Only finished turns form the prefix: a pending ask can still fail or retry.
 * The foreground reader never waits on a rebuild. It uses the last compatible
 * prefix plus the suffix of its own snapshot, keeping appended turns exactly once.
 */
data class HistoryIndex(val profile:String,val generation:Int,val through:Int,val last:String?,
                        val compiled:Map<String,Signal>){
    // The prefix may reach the reader's last letter: hands-free reads its book before it saves
    // the new letter, while the chat already prepares the next one. An entry is only ever used
    // for a letter the reader holds as answered, and a reply never changes.
    fun fits(b:LetterBook):Boolean=profile==b.id && generation==b.versions.size &&
        through<=b.letters.size && (through==0 || b.letters[through-1].id==last)
}
// The last letter stays outside the prefix while it can still be answered: pending, or left
// unanswered until Answer now, a delayed reply or a letter by post claims it. Covered before
// its reply came, it would never get its entry.
private val LetterBook.settledSize get()=letters.size-if(letters.lastOrNull()?.let{it.answer==null && !it.abandoned}==true)1 else 0

class HistoryLane(private val executor: Executor = Executors.newSingleThreadExecutor { task->
    Thread(task,"TallyMemory").apply{isDaemon=true;priority=Thread.MIN_PRIORITY}
}, private val compiler:(Exchange,Int)->Signal=::signal) {
    @Volatile private var live:HistoryIndex?=null
    private var waiting:LetterBook?=null
    private var busy=false
    private var epoch=0L
    private var active:String?=null
    private var generation=0

    fun read(b:LetterBook)=live?.takeIf{it.fits(b)}
    // False in a process that never asked for this book's index, such as a worker writing a
    // letter by post while the app is closed. Nothing is on its way there.
    @Synchronized fun expects(b:LetterBook)=active==b.id && generation==b.versions.size
    @Synchronized fun reset(){
        epoch++
        active=null
        waiting=null
        live=null
    }

    @Synchronized fun prepare(b:LetterBook?) {
        if(b==null || !b.memory.enabled){reset();return}
        if(active!=b.id || generation!=b.versions.size) {
            reset()
            active=b.id
            generation=b.versions.size
        }
        if((read(b)?.through ?: -1)>=b.settledSize)return
        if((waiting?.settledSize ?: -1)<=b.settledSize)waiting=b
        if(busy)return
        busy=true
        try { executor.execute(::drain) } catch(_:Exception){busy=false;waiting=null}
    }

    private fun drain(){
        while(true){
            val task=synchronized(this){
                val next=waiting
                if(next==null){busy=false;return}
                waiting=null
                next to epoch
            }
            val b=task.first
            try {
                val previous=read(b)
                val end=b.settledSize
                if(previous!=null && previous.through>=end)continue
                val map=HashMap(previous?.compiled.orEmpty())
                for(i in (previous?.through ?: 0) until end){
                    val e=b.letters[i]
                    if(e.answer!=null && !e.outgoing && !e.abandoned && e.generation==b.versions.size)
                        map[e.id]=compiler(e,b.versions.size)
                }
                val candidate=HistoryIndex(b.id,b.versions.size,end,b.letters.getOrNull(end-1)?.id,map)
                synchronized(this){
                    if(epoch==task.second && (live?.through ?: -1)<end)live=candidate
                }
            }catch(_:Exception){
                // Keep the previous pointer. A future refresh may retry.
            }
        }
    }
}
