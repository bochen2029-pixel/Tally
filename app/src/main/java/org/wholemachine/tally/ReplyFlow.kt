package org.wholemachine.tally

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.delay
import kotlin.math.*

// Coalesce the answer at the display boundary. A burst followed by a pause
// still gets painted even when no further network packet arrives.
internal class ReplyFeed(private val display:(String)->Unit):java.io.Closeable {
    private val main=android.os.Handler(android.os.Looper.getMainLooper())
    private val words=StringBuilder()
    private var scheduled=false
    private var closed=false
    private val update=Runnable {
        synchronized(this){
            scheduled=false
            if(!closed)display(words.toString())
        }
    }
    @Synchronized fun add(piece:String){
        if(closed || piece.isEmpty())return
        val start=words.isEmpty()
        words.append(piece)
        if(!scheduled){
            scheduled=true
            main.postDelayed(update,if(start)0L else 16L)
        }
    }
    @Synchronized override fun close(){
        closed=true
        main.removeCallbacks(update)
    }
}

// Like FID's reveal pacer, catch up fast on bursts without pacing the network,
// durable receipt, or speech. The UI never constructs text outside the reply.
class ReplyPace {
    private var credit=0.0
    fun advance(source:String,shown:Int,seconds:Double,finishIn:Double?=null):Int{
        if(shown>=source.length)return source.length
        if(finishIn!=null && finishIn<=0)return source.length
        val dt=seconds.coerceIn(0.0,.05)
        val left=source.length-shown
        val speed=max(65.0+5.0*left,if(finishIn==null)0.0 else left/max(.001,finishIn))
        val amount=credit+speed*dt
        val count=amount.toInt()
        credit=amount-count
        var end=(shown+count).coerceAtMost(source.length)
        if(end>0 && end<source.length && source[end-1].isHighSurrogate() && source[end].isLowSurrogate())end++
        if(end>=source.length)credit=0.0
        return end
    }
}

@Composable fun progressiveText(turn:String,words:String,complete:Boolean,animate:Boolean):String{
    val pace=remember(turn){ReplyPace()}
    var shown by remember(turn){mutableIntStateOf(if(complete || !animate)words.length else 0)}
    val current by rememberUpdatedState(words)
    val done by rememberUpdatedState(complete)
    val behind=animate && shown<words.length
    LaunchedEffect(turn,behind){
        if(!behind)return@LaunchedEffect
        var last=0L
        var deadline=0L
        while(shown<current.length){
            withFrameNanos{now->
                if(done && deadline==0L)deadline=now+360_000_000L
                val delta=if(last==0L)1.0/60 else (now-last)/1.0e9
                last=now
                shown=pace.advance(current,shown,delta,if(deadline==0L)null else (deadline-now)/1.0e9)
            }
        }
    }
    if(!behind)return words
    return words.take(shown.coerceAtLeast(if(words.first().isHighSurrogate())2 else 1))
}

@Composable fun ReplyActivity(label:String,turn:String){
    val start=remember(turn){SystemClock.elapsedRealtime()}
    var ticks by remember(turn){mutableIntStateOf(0)}
    LaunchedEffect(turn){
        while(true){
            delay(320)
            ticks=((SystemClock.elapsedRealtime()-start)/320).toInt()
        }
    }
    Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.padding(vertical=3.dp)){
        Text(label.ifBlank{"Working"}.trimEnd('…'),color=Leaf,fontSize=14.sp)
        Text(".".repeat(1+ticks%3),color=Clay,fontSize=15.sp,modifier=Modifier.width(19.dp))
        val sec=ticks*320/1000
        if(sec>=2)Text(sec.toString()+" s",color=Muted,fontSize=12.sp,fontFamily=FontFamily.Monospace)
    }
}
