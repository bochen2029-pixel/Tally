package org.wholemachine.tally

import android.content.Context
import android.graphics.*
import android.util.AtomicFile
import androidx.exifinterface.media.ExifInterface
import java.io.*
import java.util.UUID

// Originals are independent of the reduced, metadata-free attachments used by
// chat. Each profile has its own directory. No public media or global catalog.
data class Shot(val file:File,val subject:String="",val match:Region?=null){
    fun describe(what:String,region:Region?):Shot {
        val meta=AtomicFile(File(file.parentFile,file.name+".info"))
        val out=meta.startWrite()
        try {
            val data=DataOutputStream(out)
            data.writeUTF(what.take(160))
            data.writeBoolean(region!=null)
            if(region!=null)with(region){
                data.writeFloat(x);data.writeFloat(y);data.writeFloat(right);data.writeFloat(bottom);data.writeFloat(presence)
            }
            data.flush()
            meta.finishWrite(out)
        }catch(e:Exception){meta.failWrite(out);throw e}
        return copy(subject=what,match=region)
    }
    fun delete(){
        check(file.delete() || !file.exists())
        AtomicFile(File(file.parentFile,file.name+".info")).delete()
    }
    companion object {
        fun read(f:File)=runCatching {
            DataInputStream(AtomicFile(File(f.parentFile,f.name+".info")).openRead()).use { data ->
                val label=data.readUTF().take(160)
                val box=if(data.readBoolean())with(data){
                    Region(readFloat(),readFloat(),readFloat(),readFloat(),readFloat()).takeIf{it.valid()}
                } else null
                Shot(f,label,box)
            }
        }.getOrElse{Shot(f)}
    }
}

class CameraRoll(context:Context,book:String){
    private val dir=File(context.filesDir,"camera/"+UUID.fromString(book))
    fun staging():File{
        check(dir.isDirectory || dir.mkdirs())
        return File(dir,UUID.randomUUID().toString()+".part")
    }
    fun save(tmp:File,subject:String):Shot{
        require(tmp.parentFile==dir && tmp.extension=="part" && tmp.length()>0)
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeFile(tmp.path,bounds)
        require(bounds.outWidth>0 && bounds.outHeight>0)
        val dest=File(dir,tmp.nameWithoutExtension+".jpg")
        check(!dest.exists() && tmp.renameTo(dest))
        val shot=Shot(dest,subject)
        return runCatching{shot.describe(subject,null)}.getOrDefault(shot)
    }
    fun photos():List<Shot> = dir.listFiles()?.filter{it.isFile && it.extension=="jpg"}
        ?.sortedByDescending{it.lastModified()}?.map(Shot::read).orEmpty()
}

fun Shot.upright(limit:Int=4096):Bitmap{
    val dims=BitmapFactory.Options().apply{inJustDecodeBounds=true}
    BitmapFactory.decodeFile(file.path,dims)
    require(dims.outWidth>0 && dims.outHeight>0)
    val exif=ExifInterface(file)
    var sample=1
    while(maxOf(dims.outWidth,dims.outHeight)/sample>limit ||
        dims.outWidth.toLong()*dims.outHeight/sample/sample>13_000_000L)sample*=2
    val raw=BitmapFactory.decodeFile(file.path,BitmapFactory.Options().apply{inSampleSize=sample})
        ?:error("Unable to read image")
    if(!exif.isFlipped && exif.rotationDegrees==0)return raw
    val matrix=Matrix().apply{
        if(exif.isFlipped)postScale(-1f,1f)
        postRotate(exif.rotationDegrees.toFloat())
    }
    return Bitmap.createBitmap(raw,0,0,raw.width,raw.height,matrix,true).also{if(it!==raw)raw.recycle()}
}

fun Shot.forLookup():ByteArray {
    val raw=upright(3072)
    val ratio=minOf(1f,1536f/maxOf(raw.width,raw.height))
    val image=Bitmap.createScaledBitmap(raw,(raw.width*ratio).toInt().coerceAtLeast(1),
        (raw.height*ratio).toInt().coerceAtLeast(1),true)
    if(raw!==image)raw.recycle()
    return try{
        ByteArrayOutputStream().also{check(image.compress(Bitmap.CompressFormat.JPEG,88,it))}.toByteArray()
    }finally{image.recycle()}
}
