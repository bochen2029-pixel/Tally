package org.wholemachine.tally

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Picture
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.LineHeightSpan
import android.text.style.StyleSpan
import androidx.compose.ui.text.font.FontStyle
import java.io.File
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// Text is set at four times its size and drawn scaled down, so rounded glyph
// advances stay under a quarter point and the spacing reads evenly in print.
private const val FINE=4f
private const val INDENT=16f
private const val STAMP=10.5f
private val GREEN=0xFF143E35.toInt()
private val ORANGE=0xFFB54826.toInt()
private val INK=0xFF1B2523.toInt()
private val SOFT=0xFF3D4B46.toInt()
private val MUTED=0xFF66736E.toInt()
private val BAR=0xFFA9BCB2.toInt()
// A drawn photo stays referenced by the document until it is written, so the
// photos in one book share a fixed budget of decoded pixels. Up to about
// 45 photos print at full sharpness (about 190 dpi); more share the budget.
private const val PHOTO_BUDGET=96L shl 20
private const val PHOTO_LEAST=60_000L
private const val PHOTO_DPI=2.6f
const val VOLUME_SHARP_PHOTOS=45

data class BoundVolume(val file:File,val pages:Int,val letters:Int,val made:Long)

fun volumeVersion(context:Context):String=runCatching{
    context.packageManager.getPackageInfo(context.packageName,0).versionName
}.getOrNull().orEmpty()

// The one way a book is made, for the page and for the checks. Letters are set
// one at a time and each finished page is handed to the document; no page is
// kept as a bitmap. The PDF lands in the cache until the writer saves a copy.
fun bindVolume(context:Context,book:LetterBook,options:VolumeOptions,now:Long=System.currentTimeMillis(),
               onWrite:()->Unit={},onPage:(Int)->Unit={}):BoundVolume {
    val letters=book.volumeLetters(options,now)
    require(letters.isNotEmpty()){"No letters to bind"}
    val dir=File(context.cacheDir,"volume").apply{mkdirs()}
    dir.listFiles()?.forEach{it.delete()}
    val out=File(dir,volumeFileName(book.displayName,now)+".pdf")
    val part=File(dir,out.name+".part")
    // Pictures features add among the letters (Go's finished games): asked for once, each drawn only as it is set.
    val plates=if(!options.plates)emptyMap() else (context.applicationContext as? TallyApp)?.volumePlates(book,letters).orEmpty().groupBy{it.after}
    val doc=PdfDocument()
    try {
        val setter=VolumeSetter(context,doc,book,options,letters,plates,onPage)
        // Chapters: the type is first set on scrap paper, to learn the page each chapter opens on for the contents.
        if(setter.parts.isNotEmpty())PdfDocument().let{scrap->
            try{setter.pageOf=VolumeSetter(context,scrap,book,options,letters,plates,{onPage(0)}).also{it.rough=true;it.bind(now,volumeVersion(context))}.opened}
            finally{runCatching{scrap.close()}}
        }
        val pages=setter.bind(now,volumeVersion(context))
        onWrite()
        part.outputStream().buffered(1 shl 16).use{doc.writeTo(it)}
        check(part.renameTo(out))
        return BoundVolume(out,pages,volumeCount(letters),now)
    } catch(e:Throwable) {
        part.delete()
        throw e
    } finally {
        runCatching{doc.close()}
    }
}

// The plates of a book from every feature that is on (Feature.plates), each after a letter the book prints. A feature
// that fails adds none.
fun TallyApp.volumePlates(book:LetterBook,letters:List<Exchange>):List<VolumePlate>{
    val printed=letters.mapTo(hashSetOf()){it.id}
    return Features.on(this).flatMap{f->runCatching{f.plates(this,book,letters)}.getOrDefault(emptyList())}.filter{it.after in printed}
}

// The first pages of a finished book, for the preview. Only these are rendered.
fun volumePreview(file:File,count:Int,width:Int):List<Bitmap> {
    val fd=ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY)
    val pdf=try{PdfRenderer(fd)}catch(e:Exception){fd.close();throw e}
    return pdf.use{r->
        (0 until min(count,r.pageCount)).map{i->
            r.openPage(i).use{p->
                val h=(width.toLong()*p.height/p.width).toInt().coerceAtLeast(1)
                Bitmap.createBitmap(width,h,Bitmap.Config.ARGB_8888).also{
                    it.eraseColor(Color.WHITE)
                    p.render(it,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
    }
}

// An empty line between paragraphs takes half a line, as in a printed letter.
private class VolumeGap:LineHeightSpan {
    override fun chooseHeight(text:CharSequence,start:Int,end:Int,spanstartv:Int,lineHeight:Int,fm:Paint.FontMetricsInt){
        fm.descent=fm.ascent+(fm.descent-fm.ascent)/2
        fm.bottom=fm.descent
    }
}

private class VolumeSetter(val context:Context,val doc:PdfDocument,val book:LetterBook,val o:VolumeOptions,
                           val letters:List<Exchange>,val plates:Map<String,List<VolumePlate>>,val onPage:(Int)->Unit) {
    class Plate(val file:File,val w:Int,val h:Int,val dw:Float,val dh:Float)
    val pw=o.paper.width.toFloat()
    val ph=o.paper.height.toFloat()
    val left=52f
    val right=pw-52f
    val width=right-left
    val top=66f
    val bottom=ph-62f
    val name=book.displayName
    var page:PdfDocument.Page?=null
    var number=0
    var y=0f
    var month=""
    val canvas:Canvas get()=page!!.canvas
    val serif:Typeface=Typeface.SERIF
    val italic:Typeface=Typeface.create(Typeface.SERIF,Typeface.ITALIC)
    val sans:Typeface=Typeface.SANS_SERIF
    val body=ink(serif,10.4f,INK)
    val mine=ink(sans,9.1f,SOFT)
    val dayInk=ink(italic,11.5f,GREEN)
    val headLeft=ink(sans,6.6f,MUTED,.16f)
    val headRight=ink(sans,6.6f,MUTED,.16f).apply{textAlign=Paint.Align.RIGHT}
    val folio=ink(serif,8.4f,MUTED).apply{textAlign=Paint.Align.CENTER}
    val stampInk=ink(sans,6.8f,GREEN,.08f)
    val dotInk=ink(sans,6.8f,MUTED,.08f)
    val revisitInk=ink(sans,6.8f,ORANGE,.12f)
    val fill=Paint(Paint.ANTI_ALIAS_FLAG)
    val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply{style=Paint.Style.STROKE;strokeCap=Paint.Cap.ROUND}
    val photoPaint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val photos=if(o.photos)letters.count{!it.outgoing && it.photo!=null} else 0
    val photoBytes=if(photos==0)0L else (PHOTO_BUDGET/photos).coerceAtLeast(PHOTO_LEAST)
    // Chapters (ChapterText.kt): the parts with a letter in this book, the page each one opened on in this
    // setting, and those pages as a first setting found them. A rough setting draws no photos.
    val parts=volumeParts(book,o,letters)
    val opened=HashMap<String,Int>()
    var pageOf:Map<String,Int>?=null
    var rough=false

    fun bind(now:Long,version:String):Int {
        try {
            title()
            volumeDedication(o.dedication).takeIf{it.isNotEmpty()}?.let{dedication(it)}
            o.foreword?.let{foreword(it)}
            if(parts.isNotEmpty())contents()
            month=letters.firstNotNullOfOrNull{it.volumeTime()}?.format(volumeMonth).orEmpty()
            open()
            var day:LocalDate?=null
            val openers=parts.associateBy{it.first.id}
            for(e in letters){
                val at=e.volumeTime()
                if(at!=null)month=at.format(volumeMonth)
                val part=openers[e.id]
                if(part!=null)opener(part)
                val fresh=at!=null && (part!=null || at.toLocalDate()!=day)
                if(at!=null)day=at.toLocalDate()
                exchange(e,at,fresh)
                plates[e.id]?.forEach{figure(it)}
            }
            shut()
            colophon(now,version)
            return number
        } finally {
            page?.let{page=null;doc.finishPage(it)}
        }
    }

    fun ink(face:Typeface,size:Float,color:Int,tracking:Float=0f)=
        TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply{
            typeface=face;textSize=size*FINE;this.color=color;letterSpacing=tracking
        }

    // Leading is the distance between baselines in points, whatever the font's own metrics.
    fun lay(text:CharSequence,p:TextPaint,w:Float,leading:Float,align:Layout.Alignment=Layout.Alignment.ALIGN_NORMAL,
            justify:Boolean=false):StaticLayout {
        val m=p.fontMetrics
        val plain=align==Layout.Alignment.ALIGN_NORMAL
        return StaticLayout.Builder.obtain(text,0,text.length,p,(w*FINE).toInt().coerceAtLeast(1))
            .setAlignment(align).setIncludePad(false).setLineSpacing(leading*FINE-(m.descent-m.ascent),1f)
            .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
            .setHyphenationFrequency(if(plain)Layout.HYPHENATION_FREQUENCY_NORMAL else Layout.HYPHENATION_FREQUENCY_NONE)
            .apply{if(justify)setJustificationMode(Layout.JUSTIFICATION_MODE_INTER_WORD)}
            .build()
    }

    fun open(furniture:Boolean=true){
        number++
        page=doc.startPage(PdfDocument.PageInfo.Builder(o.paper.width,o.paper.height,number).create())
        y=top
        if(furniture)furniture()
    }
    fun shut(){
        val p=page ?:return
        page=null
        doc.finishPage(p)
        onPage(number)
    }
    fun next(){shut();open()}
    fun space(h:Float){if(y>top)y+=h}
    fun need(h:Float){if(y+h>bottom && y>top)next()}

    // Running head: the correspondence on the left-hand page, the month on the right.
    fun furniture(){
        val c=canvas
        c.save()
        c.scale(1/FINE,1/FINE)
        if(number%2==0)c.drawText(name.uppercase(),left*FINE,40f*FINE,headLeft)
        else c.drawText(month.ifBlank{name}.uppercase(),right*FINE,40f*FINE,headRight)
        c.drawText(number.toString(),pw/2*FINE,(ph-34f)*FINE,folio)
        c.restore()
    }

    fun write(s:String,x:Float,base:Float,p:TextPaint):Float {
        val c=canvas
        c.save();c.scale(1/FINE,1/FINE);c.drawText(s,x*FINE,base*FINE,p);c.restore()
        return x+p.measureText(s)/FINE
    }

    // Four strokes and the slash, as on the app's icon.
    fun mark(x:Float,y:Float,s:Float){
        val c=canvas
        pen.color=GREEN;pen.strokeWidth=s*.088f
        for(i in 0..3){val sx=x+s*(.2f+i*.2f);c.drawLine(sx,y+s*.16f,sx,y+s*.84f,pen)}
        val ax=x+.055f*s;val ay=y+.71f*s;val bx=x+.945f*s;val by=y+.295f*s
        pen.color=Color.WHITE;pen.strokeWidth=s*.165f;c.drawLine(ax,ay,bx,by,pen)
        pen.color=ORANGE;pen.strokeWidth=s*.098f;c.drawLine(ax,ay,bx,by,pen)
    }

    // Draws lines from..to-1 at the current position. The lines are recorded in a
    // picture whose own units are the fine units, so the line range a Layout reads
    // from the clip is exact and no neighbouring line is recorded out of sight.
    fun slice(l:StaticLayout,x:Float,from:Int,to:Int){
        val a=l.getLineTop(from)
        val b=l.getLineTop(to)
        val pad=(14*FINE).toInt()
        val pic=Picture()
        val pc=pic.beginRecording(l.width+2*pad,b-a+2*pad)
        pc.translate(pad.toFloat(),(pad-a).toFloat())
        pc.clipRect(-pad,if(from==0)a-pad else a+1,l.width+pad,if(to==l.lineCount)b+pad else b-2)
        l.draw(pc)
        pic.endRecording()
        val c=canvas
        c.save()
        c.translate(x-pad/FINE,y-pad/FINE)
        c.scale(1/FINE,1/FINE)
        c.drawPicture(pic)
        c.restore()
        y+=(b-a)/FINE
    }
    fun put(l:StaticLayout,x:Float)=slice(l,x,0,l.lineCount)
    fun opening(l:StaticLayout)=l.getLineTop(min(2,l.lineCount))/FINE
    fun blank(l:StaticLayout,i:Int)=l.text.subSequence(l.getLineStart(i),l.getLineEnd(i)).isBlank()

    // Breaks inside a letter between lines, never leaving one line alone at the
    // foot or the head of a page when the letter has more to give.
    fun flow(l:StaticLayout,x:Float,bar:Boolean){
        val n=l.lineCount
        var line=0
        while(line<n){
            val start=l.getLineTop(line)
            val room=(bottom-y)*FINE
            var end=line
            while(end<n && l.getLineTop(end+1)-start<=room)end++
            if(end<n){
                if(end-line<min(2,n-line) && y>top){
                    next()
                    while(line<n && blank(l,line))line++
                    continue
                }
                if(n-end==1 && end-line>=3)end--
                if(end==line)end=line+1
            }
            val y0=y
            if(bar){
                fill.color=BAR
                canvas.drawRect(x-INDENT+3f,y0+(l.getLineBaseline(line)-start)/FINE-7f,x-INDENT+4f,
                    y0+(l.getLineBaseline(end-1)-start)/FINE+2.4f,fill)
            }
            slice(l,x,line,end)
            line=end
            if(line<n){
                next()
                while(line<n && blank(l,line))line++
            }
        }
    }

    fun title(){
        open(false)
        val first=letters.firstNotNullOfOrNull{it.volumeTime()}
        val box=RectF(left,94f,right,94f+width/2.34f)
        drawVolumeLake(canvas,box,first?.let{it.hour+it.minute/60f} ?: 12f)
        y=box.bottom+46f
        val fits=ink(serif,28f,GREEN).measureText(name)/FINE
        val size=if(fits<=width)28f else max(18f,28f*width/fits)
        put(lay(name,ink(serif,size,GREEN),width,size*1.22f,Layout.Alignment.ALIGN_CENTER),left)
        y+=8f
        put(lay("A correspondence",ink(italic,12.5f,MUTED),width,17f,Layout.Alignment.ALIGN_CENTER),left)
        y+=24f
        mark(pw/2-9f,y,18f)
        y+=18f+24f
        put(lay(volumeSpan(letters),ink(serif,10.5f,INK),width,15f,Layout.Alignment.ALIGN_CENTER),left)
        y+=3f
        put(lay(volumeLettersLabel(volumeCount(letters)),ink(italic,9.5f,MUTED),width,14f,Layout.Alignment.ALIGN_CENTER),left)
        shut()
    }

    fun colophon(now:Long,version:String){
        open(false)
        y=ph*.6f
        mark(pw/2-7f,y,14f)
        y+=14f+16f
        val note=ink(italic,8.6f,MUTED)
        val narrow=width*.82f
        val x=left+(width-narrow)/2
        put(lay(volumeColophon(version,now,letters,pages=number),note,narrow,12.6f,Layout.Alignment.ALIGN_CENTER),x)
        letters.firstNotNullOfOrNull{it.volumeTime()}?.let{
            y+=7f
            put(lay("The lake on the title page is drawn in the light of "+it.format(volumeClock)+", "+it.format(volumeDate)+".",
                note,narrow,12.6f,Layout.Alignment.ALIGN_CENTER),x)
        }
        shut()
    }

    // The owner's dedication, on a page of its own after the title page.
    fun dedication(words:String){
        open(false)
        y=ph*.3f
        val narrow=width*.8f
        put(lay(words,ink(italic,12f,INK),narrow,17f,Layout.Alignment.ALIGN_CENTER),left+(width-narrow)/2)
        shut()
    }

    // Her foreword, before the contents: headed like them, set like her letters and signed with her name and its day.
    fun foreword(f:VolumeForeword){
        open(false)
        y=top+26f
        put(lay("Foreword",ink(italic,14f,GREEN),width,19f,Layout.Alignment.ALIGN_CENTER),left)
        y+=6f
        fill.color=ORANGE
        canvas.drawRect(pw/2-9f,y,pw/2+9f,y+.8f,fill)
        y+=.8f+22f
        flow(lay(styled(f.text),body,width,14.6f,justify=true),left,false)
        val sign=lay(name,ink(italic,11f,GREEN),width,15f,Layout.Alignment.ALIGN_OPPOSITE)
        val day=f.day()
        val dated=if(day.isEmpty())null else lay(day.uppercase(),ink(sans,6.6f,MUTED,.14f),width,10f,Layout.Alignment.ALIGN_OPPOSITE)
        space(12f)
        need(sign.height/FINE+(dated?.let{3f+it.height/FINE} ?:0f))
        put(sign,left)
        if(dated!=null){
            y+=3f
            put(dated,left)
        }
        shut()
    }

    // Chapters. The contents follow the title page: each chapter with its dates and the page it opens on.
    fun contents(){
        open(false)
        y=top+26f
        put(lay("Contents",ink(italic,14f,GREEN),width,19f,Layout.Alignment.ALIGN_CENTER),left)
        y+=6f
        fill.color=ORANGE
        canvas.drawRect(pw/2-9f,y,pw/2+9f,y+.8f,fill)
        y+=.8f+22f
        val nameInk=ink(serif,10.8f,INK)
        val factInk=ink(sans,6.6f,MUTED,.08f)
        val pageInk=ink(serif,10.8f,INK).apply{textAlign=Paint.Align.RIGHT}
        for(p in parts){
            val name=lay(p.title,nameInk,width-36f,14.6f)
            val facts=lay(p.dates+"  ·  "+volumeLettersLabel(p.count),factInk,width-36f,10f)
            if(y+(name.height+facts.height)/FINE+2f>bottom && y>top){shut();open(false)}
            pageOf?.get(p.first.id)?.let{write(it.toString(),right,y+name.getLineBaseline(0)/FINE,pageInk)}
            put(name,left)
            y+=2f
            put(facts,left)
            y+=11f
        }
        shut()
    }
    // A chapter opens on a fresh page: the mark, its title, its note and its dates, then the day's heading.
    fun opener(p:ChapterSpan){
        if(y>top)next()
        opened[p.first.id]=number
        y=top+26f
        mark(pw/2-6f,y,12f)
        y+=12f+15f
        put(lay(p.title,ink(serif,17f,GREEN),width,22f,Layout.Alignment.ALIGN_CENTER),left)
        if(p.chapter.note.isNotEmpty()){
            y+=5f
            put(lay(p.chapter.note,ink(italic,10f,MUTED),width,14f,Layout.Alignment.ALIGN_CENTER),left)
        }
        y+=9f
        put(lay((p.dates+"  ·  "+volumeLettersLabel(p.count)).uppercase(),ink(sans,6.6f,MUTED,.14f),width,10f,Layout.Alignment.ALIGN_CENTER),left)
        y+=10f
    }

    fun heading(at:ZonedDateTime,lead:Float){
        val l=lay(at.format(volumeDay),dayInk,width,15f,Layout.Alignment.ALIGN_CENTER)
        space(24f)
        need(l.height/FINE+20f+lead)
        put(l,left)
        y+=5f
        fill.color=ORANGE
        canvas.drawRect(pw/2-9f,y,pw/2+9f,y+.8f,fill)
        y+=.8f+14f
    }

    fun stamp(at:ZonedDateTime?,outgoing:Boolean,label:String="Revisited"){
        mark(left,y+1.4f,7.2f)
        var x=left+11.5f
        val base=y+7.6f
        if(at!=null)x=write(at.format(volumeClock),x,base,stampInk)
        if(outgoing){
            if(at!=null)x=write("  ·  ",x,base,dotInk)
            write(label.uppercase(),x,base,revisitInk)
        }
        y+=STAMP
    }

    fun exchange(e:Exchange,at:ZonedDateTime?,fresh:Boolean){
        val reply=lay(replyText(e),body,width,14.6f,justify=true)
        val column=width-INDENT
        var plate:Plate?=null
        var note=""
        if(!e.outgoing && e.photo!=null){
            plate=if(photoBytes>0)framed(e.photo,column) else null
            if(plate==null)note="(Photo)"
        }
        val words=if(e.outgoing)"" else volumeText(e.user)
        val under=if(e.outgoing || e.enclosure.isEmpty())"" else enclosureLine(e.enclosure)
        val letter=if(note.isEmpty() && words.isEmpty() && under.isEmpty())null else lay(writerText(note,words,under),mine,column,13.2f)
        val lead=plate?.dh ?: letter?.let{opening(it)} ?: (STAMP+opening(reply))
        if(fresh && at!=null)heading(at,lead) else space(20f)
        if(plate!=null){
            need(plate.dh)
            photo(plate,left+INDENT)
            if(letter!=null)y+=7f
        }
        if(letter!=null)flow(letter,left+INDENT,true)
        if(plate!=null || letter!=null)space(10f)
        need(STAMP+opening(reply))
        stamp(at,e.outgoing,Features.mark(e)?.label ?:"Revisited")
        flow(reply,left,false)
    }

    // Replies, and her foreword, read as they do in chat: the em dash preference, and emphasis without stars.
    fun replyText(e:Exchange):CharSequence=styled(e.answer.orEmpty())
    fun styled(words:String):CharSequence {
        val shown=book.replies.displayReply(volumeText(words))
        val s=SpannableStringBuilder(shown.text)
        for(r in shown.spanStyles){
            val italic=r.item.fontStyle==FontStyle.Italic
            val bold=(r.item.fontWeight?.weight ?:400)>=600
            val style=when{italic && bold->Typeface.BOLD_ITALIC;bold->Typeface.BOLD;italic->Typeface.ITALIC;else->continue}
            if(r.start<r.end && r.end<=s.length)s.setSpan(StyleSpan(style),r.start,r.end,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return gaps(s)
    }
    fun writerText(note:String,words:String,under:String=""):CharSequence {
        val s=SpannableStringBuilder(note)
        if(note.isNotEmpty()){
            s.setSpan(StyleSpan(Typeface.ITALIC),0,note.length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if(words.isNotEmpty())s.append('\n')
        }
        s.append(words)
        if(under.isNotEmpty()){
            if(s.isNotEmpty())s.append("\n\n")
            s.append(under,StyleSpan(Typeface.ITALIC),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return gaps(s)
    }
    fun gaps(s:SpannableStringBuilder):CharSequence {
        var i=s.indexOf("\n\n")
        while(i>=0){
            s.setSpan(VolumeGap(),i+1,i+2,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            i=s.indexOf("\n\n",i+1)
        }
        return s
    }

    // A plate a feature adds after a letter (Go's finished game): its picture centred, at most the width of a letter, and
    // its caption under it. A rough setting only makes room for it, and a picture that won't draw leaves its room empty.
    fun figure(p:VolumePlate){
        val side=min(width-INDENT,(bottom-top)*.5f)
        val caption=lay(p.caption.uppercase(),ink(sans,6.6f,MUTED,.12f),width,10f,Layout.Alignment.ALIGN_CENTER)
        space(18f)
        need(side+8f+caption.height/FINE)
        val x=left+(width-side)/2
        val bytes=if(rough)null else try{p.jpeg((side*PHOTO_DPI).roundToInt())}catch(e:Exception){null}
        val bmp=bytes?.let{BitmapFactory.decodeByteArray(it,0,it.size,BitmapFactory.Options().apply{inPreferredConfig=Bitmap.Config.RGB_565})}
        if(bmp!=null)try{canvas.drawBitmap(bmp,null,RectF(x,y,x+side,y+side),photoPaint)}finally{bmp.recycle()}
        y+=side+8f
        put(caption,left)
    }

    fun framed(id:String,column:Float):Plate? {
        if(id.isEmpty() || !id.all{it.isLetterOrDigit()})return null
        val f=File(File(context.filesDir,"photos"),"$id.jpg")
        if(!f.isFile)return null
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeFile(f.path,bounds)
        if(bounds.outWidth<=0 || bounds.outHeight<=0)return null
        val s=min(column/bounds.outWidth,(bottom-top)*.55f/bounds.outHeight)
        return Plate(f,bounds.outWidth,bounds.outHeight,bounds.outWidth*s,bounds.outHeight*s)
    }
    // About 190 dpi at the printed size, within this photo's share of the budget.
    // Decoded, scaled, drawn once and released.
    fun photo(p:Plate,x:Float){
        if(rough){y+=p.dh;return}
        var tw=min(p.w.toFloat(),p.dw*PHOTO_DPI)
        var th=tw*p.h/p.w
        val over=sqrt(tw*th*4f/photoBytes)
        if(over>1f){tw/=over;th/=over}
        val w=tw.roundToInt().coerceAtLeast(1)
        val h=th.roundToInt().coerceAtLeast(1)
        var sample=1
        while(p.w/(sample*2)>=w && p.h/(sample*2)>=h)sample*=2
        val raw=BitmapFactory.decodeFile(p.file.path,BitmapFactory.Options().apply{inSampleSize=sample}) ?:return
        val bmp=if(raw.width>w+1)Bitmap.createScaledBitmap(raw,w,h,true).also{if(it!==raw)raw.recycle()} else raw
        try{canvas.drawBitmap(bmp,null,RectF(x,y,x+p.dw,y+p.dh),photoPaint)}finally{bmp.recycle()}
        y+=p.dh
    }
}

private fun volumeAlpha(color:Int,a:Float)=(color and 0xFFFFFF) or ((a*255).roundToInt() shl 24)

// The lake from the letterhead, at a given hour, for the title page.
private fun drawVolumeLake(c:Canvas,box:RectF,hour:Float){
    val night=hour<6f || hour>=18f
    val noon=hour in 9f..15f
    val travel=((hour+18f)%12f)/12f
    val px=62f+travel*246f
    val py=74f-43f*sin(PI.toFloat()*travel)
    val sun=(when{night->0xFFFFE8C0;noon->0xFFF3B24B;else->0xFFE97544}).toInt()
    val ridge=(if(night)0xFF41665C else 0xFFA5BAA9).toInt()
    val valley=(if(night)0xFF2D5048 else 0xFF4F786A).toInt()
    val near=(if(night)0xFF192F2B else 0xFF19463D).toInt()
    val shade=(if(night)0xFF0C1515 else 0xFF0F312D).toInt()
    val sky=(when{night->0xFF14263B;noon->0xFFCEE5E5;else->0xFFF3EBD9}).toInt()
    val low=(when{night->0xFF69879C;noon->0xFFFFF2CE;else->0xFFF4CF9F}).toInt()
    val cloud=(if(night)0xFF759083 else 0xFFFFF6DB).toInt()
    val p=Paint(Paint.ANTI_ALIAS_FLAG)
    val w=box.width()
    val h=box.height()
    c.save()
    c.translate(box.left,box.top)
    c.clipPath(Path().apply{addRoundRect(RectF(0f,0f,w,h),h*.075f,h*.075f,Path.Direction.CW)})
    val sx=w/360f
    val sy=h/136f
    p.shader=LinearGradient(0f,0f,0f,h,sky,low,Shader.TileMode.CLAMP)
    c.drawRect(0f,0f,w,h,p)
    p.shader=null
    if(night)for(i in 0..34){
        val x=((41*i+13)%350+5).toFloat()
        val y=((83*i+7*i*i)%53+4).toFloat()
        if(abs(x-px)>19f){
            p.color=volumeAlpha(sun,if(i%3==0).85f else .45f)
            c.drawCircle(x*sx,y*sy,(if(i%4==0).95f else .6f)*sy,p)
        }
    }
    p.color=sun
    c.drawCircle(px*sx,py*sy,sy*(if(night)14f else 22f),p)
    c.scale(sx,sy)
    fun line(x:Float,y:Float,x2:Float,y2:Float,color:Int,width:Float=1f){
        p.style=Paint.Style.STROKE;p.strokeCap=Paint.Cap.ROUND;p.strokeWidth=width;p.color=color
        c.drawLine(x,y,x2,y2,p)
        p.style=Paint.Style.FILL
    }
    fun hill(color:Int,shape:Path.()->Unit){
        val path=Path();path.shape();path.lineTo(361f,140f);path.lineTo(-1f,140f);path.close()
        p.color=color
        c.drawPath(path,p)
    }
    if(!night){
        for((x,y) in listOf(185f to 38f,270f to 51f,47f to 65f,138f to 56f,291f to 46f))line(x,y,x+39,y,volumeAlpha(cloud,.65f),1.1f)
        for((x,y) in listOf(95f to 37f,116f to 30f,128f to 43f)){
            p.style=Paint.Style.STROKE;p.strokeWidth=1.25f;p.strokeCap=Paint.Cap.ROUND;p.color=shade
            c.drawPath(Path().apply{moveTo(x-5,y-2);quadTo(x-2,y-3,x,y+1);quadTo(x+3,y-3,x+6,y-2)},p)
            p.style=Paint.Style.FILL
        }
    }
    hill(ridge){
        moveTo(-1f,76f);cubicTo(36f,78f,66f,45f,105f,66f)
        cubicTo(130f,76f,138f,60f,165f,63f);cubicTo(211f,69f,225f,92f,266f,76f)
        cubicTo(304f,56f,330f,80f,361f,62f)
    }
    hill(valley){
        moveTo(-1f,58f);cubicTo(65f,60f,87f,93f,145f,92f)
        cubicTo(235f,95f,241f,78f,282f,73f);cubicTo(314f,72f,341f,50f,361f,49f)
    }
    p.color=volumeAlpha(cloud,.84f)
    c.drawRect(0f,91f,360f,141f,p)
    for(i in 0..55){
        val x=(i*73%350).toFloat();val y=93f+(i*19%37)
        line(x,y,x+8+i%35,y,volumeAlpha(ridge,.56f),.7f)
    }
    for(i in 0..6)line(px-12f-i,92f+i*3.5f,px+9f+i,92f+i*3.5f,volumeAlpha(sun,.65f),1f)
    hill(near){
        moveTo(-1f,76f);cubicTo(91f,78f,114f,113f,205f,121f)
        cubicTo(292f,135f,321f,72f,361f,80f)
    }
    fun pine(x:Float,y:Float,tall:Float,color:Int){
        line(x,y,x,y-tall,color,1.25f)
        p.color=color
        for(k in 0..5){
            val q=k/6f
            val crown=y-tall+tall*q*.73f
            val side=tall*(.064f+q*.132f)
            c.drawPath(Path().apply{moveTo(x,crown);lineTo(x-side,crown+tall*.27f);lineTo(x+side,crown+tall*.27f);close()},p)
        }
    }
    for(i in 0..21){
        val x=i*5.5f
        pine(x,83f+x*.217f,(9+(19*i)%32)*(1-x/190),near)
    }
    for(i in 0..14)pine(287+i*5.5f,110-i*1.84f,10f+(i*13%15)+i,near)
    hill(shade){
        moveTo(-1f,90f);cubicTo(46f,89f,110f,119f,153f,127f)
        cubicTo(256f,147f,309f,100f,361f,104f)
    }
    for(i in 0..4)pine(5f+9*i,110f+i,58f-(i*17%30),shade)
    val x=91f
    p.color=cloud;c.drawRect(x,96f,x+25f,111f,p)
    p.color=shade;c.drawRect(x+17f,96f,x+25f,111f,p)
    c.drawPath(Path().apply{moveTo(x-4,98f);lineTo(x+4,89f);lineTo(x+22,89f);lineTo(x+29,98f);close()},p)
    c.drawRect(x+4f,101f,x+8f,111f,p)
    p.color=sun;c.drawRect(x+10f,101f,x+14f,105f,p)
    p.color=shade;c.drawRect(x+14f,85f,x+17f,93f,p)
    pine(78f,111f,31f,shade)
    pine(127f,116f,23f,shade)
    hill(shade){moveTo(-1f,113f);quadTo(80f,94f,167f,132f);lineTo(361f,137f)}
    c.restore()
}
