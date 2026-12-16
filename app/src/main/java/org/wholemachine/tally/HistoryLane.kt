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
    fun fits(b:LetterBook):Boolean=profile==b.id && generation==b.versions.size &&
        through<=b.settledSize && (through==0 || b.letters[through-1].id==last)
}
private val LetterBook.settledSize get()=letters.size-if(pending==null)0 else 1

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
