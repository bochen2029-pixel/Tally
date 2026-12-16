package org.wholemachine.tally

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

// Imported images are decoded, oriented and re-encoded without copying their EXIF.
class Pictures(private val context: Context) {
    private val dir get() = File(context.filesDir,"photos").also { it.mkdirs() }
    private fun file(id:String) = File(dir,"$id.jpg")
    fun raw(id:String) = file(id).readBytes()
    fun add(uri: Uri): String {
        require(uri.scheme=="content")
        val resolver = context.contentResolver
        val o = BitmapFactory.Options().apply { inJustDecodeBounds=true }
        resolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it,null,o) }
        require(o.outWidth>0 && o.outHeight>0)
        var sample=1
        while (maxOf(o.outWidth,o.outHeight)/sample>3072) sample*=2
        val exif=runCatching { resolver.openInputStream(uri)!!.use { ExifInterface(it) } }.getOrNull()
        val raw=resolver.openInputStream(uri)!!.use {
            BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply { inSampleSize=sample })
        } ?: error("Unreadable picture")
        val scale = minOf(1f,1536f/maxOf(raw.width,raw.height))
        val adjust=Matrix().apply {
            if (exif?.isFlipped==true) postScale(-1f,1f)
            postRotate((exif?.rotationDegrees ?: 0).toFloat())
            postScale(scale,scale)
        }
        val image=Bitmap.createBitmap(raw,0,0,raw.width,raw.height,adjust,true)
        if (image!==raw) raw.recycle()
        val buffer=ByteArrayOutputStream()
        try { check(image.compress(Bitmap.CompressFormat.JPEG,86,buffer)) }
        finally { image.recycle() }
        val bytes=buffer.toByteArray()
        return store(bytes)
    }
    fun store(bytes:ByteArray):String {
        val id=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val to = file(id)
        if (!to.exists()) {
            val tmp=File.createTempFile("pic",null,dir)
            tmp.writeBytes(bytes)
            check(tmp.renameTo(to))
        }
        return id
    }
    fun encoded(id:String):String {
        val ref=file(id)
        if (!ref.isFile) throw RequestIssue("The photo is unavailable. Set this message aside and choose a photo again.")
        return Base64.encodeToString(ref.readBytes(),Base64.NO_WRAP)
    }
    fun display(id:String,small:Boolean): Bitmap? = BitmapFactory.decodeFile(file(id).absolutePath,
        BitmapFactory.Options().apply { inSampleSize = if(small) 4 else 1 })
}
