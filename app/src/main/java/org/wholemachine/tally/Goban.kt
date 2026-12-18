package org.wholemachine.tally

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlin.math.*

internal fun hoshi(n:Int,x:Int,y:Int):Boolean{
    val line=if(n==9)2 else 3
    val outer=listOf(line,n-1-line)
    return (x in outer && y in outer) || (x==n/2 && y==n/2) ||
        (n==19 && (x in outer && y==9 || y in outer && x==9))
}

// Draw and hit-test in the same square. Panning never sends a move.
@Composable fun Goban(board:GoGrid,last:Int,proposed:Int?,numbers:Boolean,score:GoArea?,dead:Set<Int>,
                     zoomed:Boolean,tap:(Int)->Unit){
    val n=board.n
    var offset by remember(n,zoomed){mutableStateOf(Offset.Zero)}
    val onPoint by rememberUpdatedState(tap)
    val sizeFactor=if(zoomed)2f else 1f
    val ink=Color(0xFF523620)
    val labelPaint=remember{android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{
        textAlign=android.graphics.Paint.Align.CENTER
        typeface=android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL)
    }}
    val annotation=if(last>=0)"Last move "+vertex(last,n) else "No stone selected"
    Canvas(Modifier.widthIn(max=560.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))
        .background(Color(0xFFEBCA94)).testTag("goban")
        .semantics{contentDescription="$n by $n Go board. $annotation."}
        .then(if(!zoomed)Modifier else Modifier.pointerInput(n){detectTransformGestures{_,pan,_,_->
            val r=size.width/2f
            offset=Offset((offset.x+pan.x).coerceIn(-r,r),(offset.y+pan.y).coerceIn(-r,r))
        }})
        .pointerInput(n,zoomed){detectTapGestures{pt->
            val unit=size.width*sizeFactor/(n+1.52f)
            val rel=(pt-offset-Offset(size.width/2f,size.height/2f))/unit
            val x=(rel.x+n/2).roundToInt()
            val y=(rel.y+n/2).roundToInt()
            if(x in 0 until n && y in 0 until n)onPoint(y*n+x)
        }}
    ){
        val d=size.width*sizeFactor/(n+1.52f)
        val span=d*(n-1)
        val middle=center+offset
        val origin=middle-Offset(span/2,span/2)
        fun point(x:Int,y:Int)=origin+Offset(x*d,y*d)
        fun pos(p:Int)=point(p%n,p/n)
        fun label(text:String,at:Offset,height:Float,color:Color){
            labelPaint.textSize=height;labelPaint.color=color.toArgb()
            drawContext.canvas.nativeCanvas.drawText(text,at.x,at.y-(labelPaint.ascent()+labelPaint.descent())/2,labelPaint)
        }
        drawRect(Brush.linearGradient(listOf(Color(0xFFF6DEAB),Color(0xFFEBC58C),Color(0xFFE2B676))))
        for(i in 0..65){
            val x=(i+.17f*sin(i.toFloat()))*size.width/65
            drawLine(ink.copy(.036f),Offset(x,0f),Offset(x+size.width*.013f,size.height),max(1f,d*.016f))
        }
        for(i in 0 until n){
            val weight=if(i==0 || i==n-1).95.dp.toPx() else .60.dp.toPx()
            drawLine(ink,point(i,0),point(i,n-1),weight)
            drawLine(ink,point(0,i),point(n-1,i),weight)
            val fs=min(d*.52f,14.dp.toPx()*sizeFactor)
            val g=.83f*d
            label(GO_COLS[i].toString(),point(i,0)-Offset(0f,g),fs,ink)
            label(GO_COLS[i].toString(),point(i,n-1)+Offset(0f,g),fs,ink)
            label((n-i).toString(),point(0,i)-Offset(g,0f),fs,ink)
            label((n-i).toString(),point(n-1,i)+Offset(g,0f),fs,ink)
            for(y in 0 until n)if(hoshi(n,i,y))drawCircle(ink,d*.108f,point(i,y))
        }
        if(proposed!=null && proposed>=0 && score==null){
            val q=pos(proposed)
            drawLine(Color(0xBB1E6552),point(0,proposed/n),point(n-1,proposed/n),1.6.dp.toPx())
            drawLine(Color(0xBB1E6552),point(proposed%n,0),point(proposed%n,n-1),1.6.dp.toPx())
            drawCircle(if(board.side=='B')Color(0xB525292C) else Color(0xCFFFFFFF),.46f*d,q)
            drawCircle(Color(0xFFBD4321),.48f*d,q,style=Stroke(d*.082f))
        }
        for(p in board.cells.indices){
            val loc=pos(p)
            val black=board.cells[p]=='B'
            val stone=board.cells[p]!='.'
            if(stone){
                val radius=d*.464f
                drawCircle(Color.Black.copy(.24f),radius,loc+Offset(.024f*d,.05f*d))
                val colors=if(black)listOf(Color(0xFF484D4B),Color(0xFF1B201E),Color(0xFF080C0B))
                    else listOf(Color.White,Color(0xFFFAF9F4),Color(0xFFC8C3B9))
                drawCircle(Brush.radialGradient(colors,loc-Offset(d*.15f,d*.19f),.69f*d),radius,loc)
                drawCircle(ink.copy(.52f),radius,loc,style=Stroke(d*.022f))
                if(p==last && score==null)drawCircle(if(numbers)Color(0xFFEA6438) else if(black)Color.White else Color(0xFFC04922),
                    d*(if(numbers).421f else .185f),loc,style=Stroke(d*.055f))
                if(numbers && score==null){
                    val v=board.numbers[p].toString()
                    label(v,loc,d*when(v.length){1->.52f;2->.45f;else->.34f},if(black)Color.White else Color.Black)
                }
            }
            if(score!=null && (!stone || p in dead) && score.owner[p]!='.'){
                val q=if(score.owner[p]=='B')Color.Black else Color.White
                val a=d*.35f
                val originMark=loc-Offset(a/2,a/2)
                drawRect(q,originMark,Size(a,a))
                drawRect(ink,originMark,Size(a,a),style=Stroke(d*.035f))
            }
            // Replay shows earlier positions, where a group marked dead at the count may not be on the board yet.
            if(p in dead && stone){
                val v=d*.27f
                for(j in listOf(-1,1))drawLine(Color(0xFFE56239),loc-Offset(v,v*j),loc+Offset(v,v*j),d*.085f)
            }
        }
    }
}
