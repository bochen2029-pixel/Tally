package org.wholemachine.tally

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Base64
import java.io.ByteArrayOutputStream

// The board as a picture for the model, drawn with android.graphics from the game record (never a screen capture):
// plain wood, the grid, star points, coordinates on all four sides, the stones and a red ring on the last move.
// Flat colours and a 768 px square keep the JPEG small and the coordinates easy to read.
fun boardPicture(board:GoGrid,last:Int,px:Int=768):Bitmap{
    val n=board.n
    val bmp=Bitmap.createBitmap(px,px,Bitmap.Config.ARGB_8888)
    val c=Canvas(bmp)
    c.drawColor(Color.rgb(233,196,134))
    val d=px/(n+1.6f)
    val margin=(px-d*(n-1))/2f
    fun at(i:Int)=margin+i*d
    val ink=Color.rgb(38,27,15)
    val line=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=ink;strokeWidth=maxOf(1.5f,d*.045f)}
    val edge=Paint(line).apply{strokeWidth=maxOf(2.5f,d*.08f)}
    for(i in 0 until n){
        val p=if(i==0 || i==n-1)edge else line
        c.drawLine(at(i),at(0),at(i),at(n-1),p)
        c.drawLine(at(0),at(i),at(n-1),at(i),p)
    }
    val dot=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=ink}
    for(x in 0 until n)for(y in 0 until n)if(hoshi(n,x,y))c.drawCircle(at(x),at(y),d*.12f,dot)
    val label=Paint(Paint.ANTI_ALIAS_FLAG).apply{
        color=ink;textAlign=Paint.Align.CENTER;textSize=minOf(d*.5f,30f)
        typeface=Typeface.create(Typeface.SANS_SERIF,Typeface.BOLD)
    }
    val middle=(label.ascent()+label.descent())/2f
    val gap=d*.78f
    for(i in 0 until n){
        val column=GO_COLS[i].toString()
        c.drawText(column,at(i),at(0)-gap-middle,label)
        c.drawText(column,at(i),at(n-1)+gap-middle,label)
        val row=(n-i).toString()
        c.drawText(row,at(0)-gap,at(i)-middle,label)
        c.drawText(row,at(n-1)+gap,at(i)-middle,label)
    }
    val black=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.rgb(17,17,17)}
    val white=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.rgb(250,250,245)}
    val rim=Paint(Paint.ANTI_ALIAS_FLAG).apply{style=Paint.Style.STROKE;color=Color.rgb(17,17,17);strokeWidth=maxOf(1.5f,d*.05f)}
    val radius=d*.47f
    for(p in board.cells.indices){
        val s=board.cells[p]
        if(s=='.')continue
        c.drawCircle(at(p%n),at(p/n),radius,if(s=='B')black else white)
        c.drawCircle(at(p%n),at(p/n),radius,rim)
    }
    if(last>=0 && board.cells.getOrNull(last)?.let{it!='.'}==true){
        val ring=Paint(Paint.ANTI_ALIAS_FLAG).apply{style=Paint.Style.STROKE;color=Color.rgb(214,44,26);strokeWidth=d*.1f}
        c.drawCircle(at(last%n),at(last/n),d*.24f,ring)
    }
    return bmp
}

fun boardJpeg(board:GoGrid,last:Int,px:Int=768):String{
    val bmp=boardPicture(board,last,px)
    try{
        val out=ByteArrayOutputStream()
        check(bmp.compress(Bitmap.CompressFormat.JPEG,80,out))
        return Base64.encodeToString(out.toByteArray(),Base64.NO_WRAP)
    }finally{bmp.recycle()}
}
