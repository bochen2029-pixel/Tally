package org.wholemachine.tally

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.Locale

fun clockMark(ms: Long):String {
    val sec=ms.coerceAtLeast(0)/1000
    return if(sec>=3600) String.format(Locale.US,"%d:%02d:%02d",sec/3600,(sec/60)%60,sec%60)
        else String.format(Locale.US,"%02d:%02d",sec/60,sec%60)
}
enum class MeetingMode { AUDIO, CAPTIONS, CUES }
data class Brief(val title:String, val name:String, val focus:String, val notes:String,
                 val mode:MeetingMode, val judge:Boolean, val kbps:Int=48,val plan:MeetingPlan=MeetingPlan())
data class Session(val id:String, val book:String, val started:Long, val brief:Brief, val duration:Long, val status:String)
data class Moment(val seq:Long, val ms:Long, val kind:String, val text:String, val source:Long=0,
                  val topic:Int=0)
val cueKinds=setOf("say","ask","note","speak")
data class MeetingState(
    val active:Boolean=false, val session:Session?=null, val paused:Boolean=false, val closing:Boolean=false,
    val ms:Long=0, val interim:String="",val lines:List<Moment> = emptyList(),val cue:Moment?=null,
    val evaluating:Boolean=false,val question:Boolean=false,val problem:String?=null,
    val calls:Int=0,val votes:Int=0,val connected:Boolean=false,val stoppedId:String?=null,
    val issue:String?=null,val marked:Int=0,val interrupted:Boolean=false,
    val disabled:Set<Module> = emptySet(),val muted:Boolean=false,val speaking:Boolean=false,
    val changing:Boolean=false,val direction:String=""
)

// Breakers can only narrow an active recording's permissions. The user
// chooses again at the beginning of the next session.
fun TallyApp.inMeeting(m:Module)=allows(m) && m !in meeting.value.disabled

fun MeetingState.limit(blocked:Set<Module>):MeetingState {
    if(!active || closing)return this
    val removed=blocked-disabled
    if(removed.isEmpty())return this
    val noCaptions=Module.INPUT in removed
    val noCues=noCaptions || Module.PROMPTER in removed
    val b=session?.brief
    val message=when {
        noCaptions && b?.mode!=MeetingMode.AUDIO -> "Captions off for this meeting. Local recording continues."
        noCues && b?.mode==MeetingMode.CUES -> "Suggestions off for this meeting. Captions continue."
        Module.WATCH in removed && b?.judge==true -> "JEV off for this meeting. Using local matching."
        else -> issue
    }
    val hush=noCues || removed.any{it==Module.WATCH || it==Module.OUTPUT || it==Module.ROOM}
    return copy(disabled=disabled+blocked,issue=message,interim=if(noCaptions)"" else interim,
        muted=muted || hush,speaking=speaking && !hush,
        connected=connected && !noCaptions,cue=if(noCues)null else cue,
        question=question && !noCues,evaluating=evaluating && !noCues)
}

class MeetingVault(private val ctx:Context):SQLiteOpenHelper(ctx,"meetings.db",null,1) {
    init { setWriteAheadLoggingEnabled(true) }
    override fun onCreate(db:SQLiteDatabase) {
        db.execSQL("""CREATE TABLE meetings (
           id TEXT PRIMARY KEY, book TEXT NOT NULL, started INTEGER NOT NULL, title TEXT NOT NULL,
           listener TEXT NOT NULL, focus TEXT NOT NULL, notes TEXT NOT NULL, mode TEXT NOT NULL,
           judge INTEGER NOT NULL, kbps INTEGER NOT NULL, duration INTEGER NOT NULL, status TEXT NOT NULL)""")
        db.execSQL("""CREATE TABLE moments (
           seq INTEGER PRIMARY KEY, session TEXT NOT NULL REFERENCES meetings(id) ON DELETE CASCADE,
           ms INTEGER NOT NULL, kind TEXT NOT NULL, body TEXT NOT NULL, source INTEGER NOT NULL, topic INTEGER NOT NULL)""")
        db.execSQL("CREATE INDEX recording_turn ON moments(session,seq)")
        db.execSQL("CREATE INDEX recording_time ON meetings(book,started)")
    }
    override fun onConfigure(db:SQLiteDatabase){db.setForeignKeyConstraintsEnabled(true)}
    override fun onUpgrade(db:SQLiteDatabase,old:Int,new:Int){error("Keep original recordings")}
    override fun onOpen(db:SQLiteDatabase) {
        super.onOpen(db)
        // The vault has one process and one connection pool for its lifetime.
        // A new process may find a recording left open. Never restart its mic.
        if(!db.isReadOnly)db.execSQL("UPDATE meetings SET status='interrupted' WHERE status='recording'")
    }
    fun start(book:String,b:Brief):Session {
        val s=Session(UUID.randomUUID().toString(),book,System.currentTimeMillis(),b,0,"recording")
        writableDatabase.execSQL("INSERT INTO meetings VALUES(?,?,?,?,?,?,?,?,?,?,0,'recording')",
            arrayOf<Any>(s.id,book,s.started,b.title,b.name,b.focus,b.notes,b.mode.name,if(b.judge)1 else 0,b.kbps))
        return s
    }
    fun file(id:String):File {
        require(UUID.fromString(id).toString()==id)
        return File(File(ctx.filesDir,"meetings").also{it.mkdirs()},"$id.mp3")
    }
    fun inventory(book:String):List<Session> = readableDatabase.rawQuery(
        "SELECT * FROM meetings WHERE book=? ORDER BY started DESC",arrayOf(book)
    ).use {c-> buildList {
        while(c.moveToNext())add(Session(c.getString(0),c.getString(1),c.getLong(2),
            Brief(c.getString(3),c.getString(4),c.getString(5),c.getString(6),MeetingMode.valueOf(c.getString(7)),c.getInt(8)==1,c.getInt(9)),
            c.getLong(10),c.getString(11)))
    } }
    fun journal(id:String):List<Moment> = readableDatabase.rawQuery(
        "SELECT seq,ms,kind,body,source,topic FROM moments WHERE session=? ORDER BY seq",arrayOf(id)
    ).use { c -> buildList {
        while(c.moveToNext())add(Moment(c.getLong(0),c.getLong(1),c.getString(2),c.getString(3),c.getLong(4),c.getInt(5)))
    } }
    fun append(id:String,ms:Long,kind:String,text:String,source:Long=0,topic:Int=0):Moment {
        val n=writableDatabase.compileStatement("INSERT INTO moments(session,ms,kind,body,source,topic) VALUES(?,?,?,?,?,?)").use {
            it.bindString(1,id);it.bindLong(2,ms);it.bindString(3,kind);it.bindString(4,text)
            it.bindLong(5,source);it.bindLong(6,topic.toLong());it.executeInsert()
        }
        return Moment(n,ms,kind,text,source,topic)
    }
    fun tick(id:String,time:Long,status:String="recording")=writableDatabase.execSQL(
        "UPDATE meetings SET duration=?, status=? WHERE id=?",arrayOf<Any>(time,status,id)
    )
    fun reviseFocus(id:String,focus:String)=writableDatabase.execSQL(
        "UPDATE meetings SET focus=? WHERE id=? AND status='recording'",arrayOf(focus,id))
    fun saveReview(id:String,rows:List<Moment>) {
        val db=writableDatabase
        db.beginTransaction()
        try {
            check(journal(id).none{it.kind in outcomes})
            rows.forEach{append(id,it.ms,it.kind,it.text,it.source,it.topic)}
            db.setTransactionSuccessful()
        } finally {db.endTransaction()}
    }
    fun remove(id:String) {
        val f=file(id)
        require(readableDatabase.rawQuery("SELECT id FROM meetings WHERE id=? AND status!='recording'",arrayOf(id)).use {it.moveToFirst()})
        check(!f.exists() || f.delete())
        writableDatabase.delete("meetings","id=?",arrayOf(id))
    }
}

fun meetingText(s:Session,rows:List<Moment>):String=buildString {
    appendLine(s.brief.title)
    appendLine(whenText(s.started)+"   ·   "+clockMark(s.duration))
    if(s.brief.focus.isNotBlank()){appendLine();appendLine("Watch for");appendLine(s.brief.focus)}
    appendLine()
    appendLine("Times refer to recorded audio. AI cues are suggestions, not spoken words.")
    val byId=rows.associateBy{it.seq}
    for(m in rows) {
        if(m.kind in outcomes)appendLine(watchList(s.brief).getOrNull(m.topic-1).orEmpty())
        if(m.kind!="open" || m.source!=0L)append(clockMark(m.ms)+"   ")
        if(m.kind!="line")append("["+m.kind.uppercase()+"] ")
        append(m.text)
        byId[m.source]?.let{append("   (source "+clockMark(it.ms)+")")}
        appendLine()
    }
}

// Tape's Jump3r encoder. A single writer feeds complete mono PCM frames, and
// forces its file periodically so an interrupted recording retains an MP3 prefix.
class RecordingFile(file:File,kbps:Int):AutoCloseable {
    private val codec=VoiceEncoder(RATE,1,kbps)
    private val out=FileOutputStream(file.also { check(it.createNewFile()) })
    private val buffer=ByteArray(8192)
    private var count=0L
    val ms:Long get()=count*1000/RATE
    fun write(pcm:ShortArray,n:Int) {
        require(n in 0..pcm.size)
        var offset=0
        while(offset<n){
            val size=minOf(n-offset,buffer.size/2)
            for(i in 0 until size) {
                val v=pcm[offset+i].toInt()
                buffer[2*i]=v.toByte();buffer[2*i+1]=(v shr 8).toByte()
            }
            val bytes=codec.encode(buffer,0,size*2)
            if(bytes>0)out.write(codec.output,0,bytes)
            count+=size
            offset+=size
        }
    }
    fun force(){out.fd.sync()}
    override fun close() {
        try { val bytes=codec.flush(); if(bytes>0)out.write(codec.output,0,bytes);force() }
        finally {try{out.close()}finally{codec.close()}}
    }
}
