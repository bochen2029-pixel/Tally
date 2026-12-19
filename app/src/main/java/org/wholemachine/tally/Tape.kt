package org.wholemachine.tally

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

/**
 * All enduring conversation state is projected from immutable events. Mutable
 * preferences and unsent drafts live in a separate table in the same transaction.
 * Unlike a desktop Tape file this layout works with API 26's built-in SQLite.
 */
const val TAPE_VERSION = 6
// The words of a tape line as SQLite will keep them. Android hands it text as UTF-16, and SQLite drops a byte-order
// mark at the start (pasted from a file saved with one) and joins half of a surrogate pair (an emoji cut in two) to
// the next character. The line would then differ from the words its hash was taken over and fail every later check,
// and Keep a copy with it. So the mark goes and the half becomes U+FFFD before the hash is taken.
fun tapeText(s:String):String {
    val t=s.trimStart(Char(0xFEFF),Char(0xFFFE))
    if(t.none{it.isSurrogate()})return t
    val out=StringBuilder(t.length)
    var i=0
    while(i<t.length){
        val c=t[i]
        if(c.isHighSurrogate() && i+1<t.length && t[i+1].isLowSurrogate()){out.append(c).append(t[i+1]);i+=2}
        else{out.append(if(c.isSurrogate())Char(0xFFFD) else c);i++}
    }
    return out.toString()
}
class Tape(context: Context, name: String = "tally.db") : SQLiteOpenHelper(context, name, null, TAPE_VERSION) {
    init { setWriteAheadLoggingEnabled(true) }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE tape (
             seq INTEGER PRIMARY KEY,
             stamped_ms INTEGER NOT NULL,
             book TEXT NOT NULL,
             turn_id TEXT NOT NULL,
             voice TEXT NOT NULL CHECK(voice IN ('me','agent','system')),
             kind TEXT NOT NULL CHECK(kind IN ('prompt','ask','retry','reply','failed','aside','outreach','plan','closed')),
             body TEXT NOT NULL,
             photo TEXT NOT NULL,
             hash BLOB NOT NULL CHECK(length(hash)=32))""")
        db.execSQL("""CREATE TABLE agenda(
             id TEXT PRIMARY KEY, book TEXT NOT NULL, topic TEXT NOT NULL, due INTEGER,
             mode TEXT NOT NULL, state TEXT NOT NULL DEFAULT 'open', origin TEXT NOT NULL, attempt INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("CREATE INDEX by_due ON agenda(state,due)")
        db.execSQL("CREATE INDEX book_line ON tape(book,seq)")
        db.execSQL("CREATE INDEX kind_line ON tape(kind,book,seq)")
        db.execSQL("CREATE UNIQUE INDEX single_reply ON tape(turn_id) WHERE kind='reply'")
        db.execSQL("CREATE UNIQUE INDEX single_ask ON tape(turn_id) WHERE kind='ask'")
        db.execSQL("""CREATE TRIGGER next_line BEFORE INSERT ON tape
            WHEN NEW.seq <> coalesce((SELECT max(seq) FROM tape),0)+1
            OR (NEW.kind='ask' AND EXISTS(SELECT 1 FROM tape WHERE kind='ask' AND turn_id=NEW.turn_id))
            OR (NEW.kind='reply' AND EXISTS(SELECT 1 FROM tape WHERE kind='reply' AND turn_id=NEW.turn_id))
            BEGIN SELECT RAISE(ABORT,'Not a new entry'); END""")
        for (op in listOf("UPDATE","DELETE")) {
            db.execSQL("CREATE TRIGGER no_$op BEFORE $op ON tape BEGIN SELECT RAISE(ABORT,'Append only'); END")
        }
        db.execSQL("CREATE TABLE local (k TEXT PRIMARY KEY, v TEXT NOT NULL)")
        addMemory(db)
        createRecordCache(db)
        createGoGames(db)
        createWagers(db)
        createUsage(db)
        createErrands(db)
        createResults(db)
    }

    // v2 is additive. Never rebuild the immutable tape or its hash chain.
    private fun addMemory(db:SQLiteDatabase) {
        db.execSQL("ALTER TABLE agenda ADD COLUMN source TEXT NOT NULL DEFAULT ''")
        db.execSQL("""CREATE TABLE memory_marks(
            book TEXT NOT NULL, source TEXT NOT NULL, mark TEXT NOT NULL, PRIMARY KEY(book,source))""")
        db.execSQL("""CREATE TABLE recall_log(
            book TEXT NOT NULL, reply TEXT NOT NULL, source TEXT NOT NULL, why TEXT NOT NULL,
            PRIMARY KEY(book,reply,source))""")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        check(old in 1..5 && new==TAPE_VERSION)
        if(old<2)addMemory(db)
        if(old<3)createRecordCache(db)
        if(old<4)createGoGames(db)
        if(old<5){createWagers(db);createUsage(db)}
        if(old<6){createErrands(db);createResults(db)}
    }
    private fun <T> edit(block: SQLiteDatabase.() -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        return try { db.block().also { db.setTransactionSuccessful() } } finally { db.endTransaction() }
    }
    private fun SQLiteDatabase.getValue(k: String): String? =
        rawQuery("SELECT v FROM local WHERE k=?",arrayOf(k)).use { if (it.moveToFirst()) it.getString(0) else null }
    // Every local value goes through tapeText as a tape line does: a feature's JSON with a title or a quote cut at its
    // limit through an emoji would otherwise come back joined to its closing quote, and fail to parse.
    private fun SQLiteDatabase.put(k: String, v: String) {
        execSQL("INSERT OR REPLACE INTO local(k,v) VALUES(?,?)",arrayOf(k,tapeText(v)))
    }
    private fun SQLiteDatabase.record(book: String, turn: String, kind: String, voice: String, text: String, image: String="") {
        val (seq, previous) = rawQuery("SELECT seq,hash FROM tape ORDER BY seq DESC LIMIT 1",null).use {
            if (it.moveToFirst()) it.getLong(0)+1 to it.getBlob(1) else 1L to ByteArray(32)
        }
        val row = Entry(seq,System.currentTimeMillis(),book,turn,voice,kind,tapeText(text),image)
        execSQL("INSERT INTO tape VALUES(?,?,?,?,?,?,?,?,?)",arrayOf(seq,row.stamp,book,turn,voice,kind,row.text,image,row.hash(previous)))
        if (kind=="reply" || kind=="outreach") put("offset/$seq",localDate(row.stamp).offset.id)
    }
    fun checkChain(): Int {
        var last = ByteArray(32)
        var n = 0
        readableDatabase.rawQuery("SELECT * FROM tape ORDER BY seq",null).use {
            while (it.moveToNext()) {
                val row = Entry(it.getLong(0),it.getLong(1),it.getString(2),it.getString(3),it.getString(4),it.getString(5),it.getString(6),it.getString(7))
                n++
                val h = row.hash(last)
                check(row.seq == n.toLong() && h.contentEquals(it.getBlob(8))) { "Tape verification failed on line $n." }
                last = h
            }
        }
        return n
    }

    private fun SQLiteDatabase.bank():Accounts{
        val blob=getValue("secret") ?:return Accounts()
        val raw=KeyVault.open(blob)?:throw RequestIssue("The phone could not unlock the provider settings. Remove the saved keys and enter them again.")
        return Accounts.decode(raw)
    }
    private fun SQLiteDatabase.saveBank(bank:Accounts){
        if(bank.entries.isEmpty())execSQL("DELETE FROM local WHERE k='secret'")
        else put("secret",KeyVault.seal(bank.encode()))
    }
    fun accounts()=readableDatabase.bank()
    fun account()=accounts().current
    fun keepWebKey(value:String)=edit{
        val bank=bank()
        check(bank.active!=ModelHost.DEEPSEEK)
        val route=bank.entries[ModelHost.DEEPSEEK]?.route?:ModelRoute(ModelHost.DEEPSEEK)
        saveBank(bank.select(route,value,activate=false))
    }
    fun secret()=account()?.key
    fun removeAccount(host:ModelHost)=edit{
        val bank=bank()
        if(bank.active==host)getValue("active")?.let{stopWaiting(it)}
        saveBank(bank.without(host))
    }
    fun clearKey() = edit {
        getValue("active")?.let{stopWaiting(it)}
        execSQL("DELETE FROM local WHERE k='secret'")
    }
    fun setting(k:String) = readableDatabase.getValue("option/$k")
    fun configure(k:String,v:String)=edit { put("option/$k",v) }
    fun serviceKey(k:String) = setting(k)?.takeIf { it.isNotBlank() }?.let(KeyVault::open)
    fun setServiceKey(k:String,v:String) {
        require(k=="deepgram" || k=="jev" || k=="gr" || k.matches(Regex("(?:kernel|e2b)/[a-f0-9-]{36}")))
        require(v.isBlank() || validKey(v))
        configure(k, if(v.isBlank()) "" else KeyVault.seal(v))
    }
    // A saved draft stops a short wait. A letter by post still comes, and the draft stays in the box (design-015, D1).
    fun putDraft(id: String, draft: String) = edit {
        if(draft.isNotBlank())giveWay(id)
        put("draft/$id",draft)
    }
    fun currentId() = readableDatabase.getValue("active")

    private fun SQLiteDatabase.holding(id:String)=!getValue("hold/$id").isNullOrBlank()
    fun hold(id:String,expected:List<String>,next:String)=edit {
        check(currentId()==id && loadParts(getValue("hold/$id"))==expected)
        check(tail(id)?.second !in setOf("ask","retry","failed") || lastPause(id)!=null)
        // Sent, the parts join a letter by post as its postscript (LetterBook.joining); a short wait stops here.
        giveWay(id)
        put("hold/$id",storeParts(expected+next))
        put("draft/$id","")
    }
    fun resumeEditing(id:String,expected:List<String>,draft:String):String=edit {
        check(currentId()==id && loadParts(getValue("hold/$id"))==expected)
        require(expected.isNotEmpty() && expected.fits(draft))
        val all=expected.withDraft(draft).asLetter()
        put("draft/$id",all)
        execSQL("DELETE FROM local WHERE k=?",arrayOf("hold/$id"))
        all
    }

    // options: a new book's own settings (a way to begin it, HomeModel.newWay), written with it in this transaction.
    fun settings(book: String?, input: String, newKey: String?, display:String?=null, initialReplies:ReplySettings?=null,
                 route:ModelRoute?=null, options:(String)->Map<String,String> = {emptyMap()}): String {
        require(input.isNotBlank() && input.length<=MAX_PROMPT)
        if(newKey!=null)require(validKey(newKey))
        val id = book ?: UUID.randomUUID().toString()
        val own=if(book==null)options(id) else emptyMap()
        edit {
            val changed=if(route!=null || newKey!=null){
                val bank=bank()
                val target=route ?: ModelRoute()
                saveBank(bank.select(target,newKey))
                newKey!=null || target!=bank.current?.route
            }else false
            if(book==null && initialReplies!=null)put("replies/$id",initialReplies.packed)
            for((k,v) in own)put("option/$k",v)
            val old = rawQuery("SELECT body FROM tape WHERE book=? AND kind='prompt' ORDER BY seq DESC LIMIT 1",arrayOf(id)).use {
                if (it.moveToFirst()) it.getString(0) else null
            }
            if(display!=null) {
                require(display.length<=36 && !display.any { it.isISOControl() })
                put("name/$id",display.trim())
            }
            if (input != old) {
                if(old!=null){cancelLinked(id); stopWaiting(id,closed=true)}
                record(id,"","prompt","me",input)
            }
            getValue("active")?.takeIf{it!=id}?.let{giveWay(it)}
            if(changed)stopWaiting(id)
            put("active",id)
        }
        return id
    }

    // Another profile opens: a short wait of the one left stops, its letter by post still comes (Delayed.attempt).
    fun switch(id: String) = edit {
        check(rawQuery("SELECT seq FROM tape WHERE book=? AND kind='prompt' LIMIT 1",arrayOf(id)).use { it.moveToFirst() })
        getValue("active")?.takeIf{it!=id}?.let{giveWay(it)}
        put("active",id)
    }

    fun library(): List<Edition> = readableDatabase.rawQuery("""
        SELECT a.book, min(a.stamped_ms),
           coalesce((SELECT substr(b.body,1,96) FROM tape b WHERE b.book=a.book AND b.kind='ask' ORDER BY b.seq LIMIT 1),
                    (SELECT substr(b.body,1,96) FROM tape b WHERE b.book=a.book AND b.kind='prompt' ORDER BY b.seq DESC LIMIT 1)),
           sum(CASE WHEN a.kind='reply' THEN 1 ELSE 0 END),
           coalesce((SELECT v FROM local WHERE k=('name/'||a.book)),'')
        FROM tape a GROUP BY a.book ORDER BY max(a.seq) DESC
        """,null).use { cur -> buildList {
            while (cur.moveToNext()) add(Edition(cur.getString(0),cur.getLong(1),cur.getString(2),cur.getInt(3),cur.getString(4)))
        } }

    fun load(id: String): LetterBook {
        val history = mutableListOf<Exchange>()
        val versions = mutableListOf<String>()
        var started = 0L
        readableDatabase.rawQuery(
            """SELECT kind,turn_id,body,stamped_ms,photo,zone.v,parts.v,decision.v,recordings.v,web.v,docs.v,browser.v,enclosed.v FROM tape
                LEFT JOIN local zone ON zone.k=('offset/'||seq)
                LEFT JOIN local parts ON parts.k=('parts/'||turn_id)
                LEFT JOIN local decision ON decision.k=('turn/'||turn_id)
                LEFT JOIN local recordings ON recordings.k=('recordings/'||turn_id)
                LEFT JOIN local web ON web.k=('web/'||turn_id)
                LEFT JOIN local docs ON docs.k=('docs/'||turn_id)
                LEFT JOIN local browser ON browser.k=('browser/'||turn_id)
                LEFT JOIN local enclosed ON enclosed.k=('option/enclosure/'||turn_id)
                WHERE book=? AND kind NOT IN ('plan','closed') ORDER BY seq""", arrayOf(id)
        ).use { rows ->
            while (rows.moveToNext()) {
                val kind = rows.getString(0)
                val turn = rows.getString(1)
                val body = rows.getString(2)
                when (kind) {
                    "prompt" -> {
                        if (versions.isEmpty()) started = rows.getLong(3)
                        versions.add(body)
                    }
                    "ask" -> history.add(Exchange(turn, body, photo=rows.getString(4).ifEmpty { null },
                        generation=versions.size,parts=splitLetter(body,rows.getString(6)),pause=Pause.read(rows.getString(7)),recordRefs=rows.getString(10).orEmpty(),browserTurn=rows.getString(11)!=null,enclosure=enclosureTitle(rows.getString(12))))
                    "outreach" -> history.add(Exchange(turn,"",answer=body,outgoing=true,posted=rows.getLong(3),offset=rows.getString(5),generation=versions.size))
                    else -> {
                        val at = history.lastIndex
                        val prior = history[at]
                        check(prior.id==turn && prior.canResume)
                        history[at] = when (kind) {
                            "reply" -> prior.copy(answer=body, failure=null,posted=rows.getLong(3),offset=rows.getString(5),recordingRefs=rows.getString(8).orEmpty(),webRefs=rows.getString(9).orEmpty())
                            "failed" -> prior.copy(failure=body)
                            "retry" -> prior.copy(failure=null)
                            "aside" -> prior.copy(abandoned=true)
                            else -> error("Unknown tape record")
                        }
                    }
                }
            }
        }
        val db=readableDatabase
        val marks=mutableMapOf<String,Marking>()
        db.rawQuery("SELECT source,mark FROM memory_marks WHERE book=?",arrayOf(id)).use { c ->
            while(c.moveToNext()) Marking.entries.find { it.name==c.getString(1) }?.let{ marks[c.getString(0)]=it }
        }
        val receipts=mutableMapOf<String,MutableList<Recall>>()
        db.rawQuery("SELECT reply,source,why FROM recall_log WHERE book=? ORDER BY rowid",arrayOf(id)).use { c ->
            while(c.moveToNext()) RecallReason.entries.find{it.name==c.getString(2)}?.let {
                receipts.getOrPut(c.getString(0)){mutableListOf()}.add(Recall(c.getString(1),it))
            }
        }
        val memory=MemoryProfile(db.getValue("recall/$id")=="1",
            db.getValue("recent/$id")?.toIntOrNull()?.takeIf{it in horizons} ?: 0,marks,receipts)
        return LetterBook(id,versions.last(),history,started,versions,db.getValue("draft/$id").orEmpty(),
            db.getValue("name/$id").orEmpty(),memory,ReplySettings.read(db.getValue("replies/$id")),
            ReplyNote.read(db.getValue("lastReply/$id")),loadParts(db.getValue("hold/$id")))
    }

    fun replySettings(id:String,value:ReplySettings)=edit {
        require(currentId()==id && ReplySettings.read(value.packed)==value)
        if(!value.chooseTurn || (!value.later && lastPause(id)?.second?.move==Move.LATER))stopWaiting(id)
        put("replies/$id",value.packed)
    }

    fun observation(id:String,value:ReplyNote)=edit {
        if(tail(id)==(value.turn to "reply") && currentId()==id &&
            getValue("lastReply/$id")?.substringBefore('|')==value.turn)put("lastReply/$id",value.packed)
    }
    fun activeTurn(id:String,turn:String,completed:Boolean=false):Boolean {
        val tail=readableDatabase.tail(id) ?:return false
        return currentId()==id && tail.first==turn && (if(completed)tail.second=="reply" else tail.second in setOf("ask","retry"))
    }

    private fun SQLiteDatabase.cancelLinked(book:String,source:String?=null) {
        val items=agenda(book).filter{it.mode=="wake" && it.state=="open" && it.source!="" && (source==null || it.source==source)}
        for(p in items){
            execSQL("UPDATE agenda SET state='cancelled' WHERE id=?",arrayOf(p.id))
            record(book,p.id,"closed","system","cancelled")
        }
    }
    fun memoryOptions(book:String,enabled:Boolean,recent:Int)=edit {
        require(recent in horizons && currentId()==book)
        put("recall/$book",if(enabled)"1" else "0")
        put("recent/$book",recent.toString())
        if(!enabled)cancelLinked(book)
    }
    private fun SQLiteDatabase.actualPair(book:String,source:String) = rawQuery(
        "SELECT 1 FROM tape WHERE book=? AND turn_id=? AND kind='reply'",arrayOf(book,source)
    ).use{it.moveToFirst()}
    fun mark(book:String,source:String,mark:Marking)=edit {
        require(currentId()==book && actualPair(book,source))
        if(mark==Marking.AUTO)execSQL("DELETE FROM memory_marks WHERE book=? AND source=?",arrayOf(book,source))
        else execSQL("INSERT OR REPLACE INTO memory_marks VALUES(?,?,?)",arrayOf(book,source,mark.name))
        if(mark==Marking.CLOSED || mark==Marking.EXCLUDE)cancelLinked(book,source)
    }
    private fun SQLiteDatabase.receipt(book:String,turn:String,selected:List<Recall>) {
        for(r in selected.take(2))if(r.source!=turn && actualPair(book,r.source)){
            execSQL("INSERT OR IGNORE INTO recall_log VALUES(?,?,?,?)",arrayOf(book,turn,r.source,r.reason.name))
        }
    }

    private fun SQLiteDatabase.tail(id: String): Pair<String,String>? =
        rawQuery("SELECT turn_id,kind FROM tape WHERE book=? AND kind IN ('ask','retry','reply','failed','aside','outreach') ORDER BY seq DESC LIMIT 1", arrayOf(id)).use {
            if (it.moveToFirst()) it.getString(0) to it.getString(1) else null
        }

    // A waiting turn is a real ask. It has no fabricated assistant text and
    // its operational state never changes a hash-linked event.
    private fun SQLiteDatabase.lastPause(id:String,expected:String?=null):Pair<String,Pause>?{
        val last=tail(id) ?:return null
        if(last.second!="ask" || (expected!=null && last.first!=expected))return null
        val p=Pause.read(getValue("turn/"+last.first)) ?:return null
        return if(p.claimed)null else last.first to p
    }
    private fun SQLiteDatabase.stopWaiting(id:String,closed:Boolean=false,expected:String?=null):Boolean {
        val (turn,p)=lastPause(id,expected) ?:return false
        if(!p.live && !closed)return false
        put("turn/$turn",p.copy(state=if(closed)PauseState.CONTINUED else PauseState.HELD).packed)
        return true
    }
    // Writing or another profile stops only a short wait (Pause.givesWay).
    private fun SQLiteDatabase.giveWay(id:String):Boolean = lastPause(id)?.second?.givesWay==true && stopWaiting(id)
    fun pauseReturn(id:String,turn:String)=edit{stopWaiting(id,expected=turn)}
    // Quiet hours or the daily budget hold a letter by post: it stays open with a later due time (Quiet.kt). In any
    // profile, as it comes in any profile.
    fun moveReturn(id:String,turn:String,due:Long):Boolean=edit{
        val moved=lastPause(id,turn)?.second?.postponed(due) ?:return@edit false
        put("turn/$turn",moved.packed)
        true
    }
    fun rest(id:String,turn:String,choice:Pause):Boolean=edit{
        if(currentId()!=id || tail(id)!=(turn to "ask") || getValue("turn/$turn")!=null ||
            !ReplySettings.read(getValue("replies/$id")).chooseTurn || choice.state!=PauseState.OPEN ||
            Pause.read(choice.packed)!=choice)return@edit false
        put("turn/$turn",choice.packed)
        true
    }
    fun claimAnswer(id:String,turn:String,automatic:Boolean,now:Long,savedDraft:String?=null):Boolean=edit{
        val p=lastPause(id,turn)?.second ?:return@edit false
        if(!p.claimable(automatic,now,currentId()==id,holding(id),!getValue("draft/$id").isNullOrBlank(),
                ReplySettings.read(getValue("replies/$id")).chooseTurn))return@edit false
        if(savedDraft!=null)put("draft/$id",savedDraft)
        put("turn/$turn",p.copy(state=if(automatic)PauseState.AUTOMATIC else PauseState.CLAIMED).packed)
        true
    }

    fun begin(id: String, turn: String, text: String, retry: Boolean, keepDraft: String = "", photo: String? = null,
              waiting:List<String> = emptyList(), extra:String="",recordRefs:String="",browserTurn:Boolean=false,enclosure:String="",searchNext:Boolean=false) = edit {
        val tail = tail(id)
        check(loadParts(getValue("hold/$id"))==waiting)
        if (retry) {
            require(waiting.isEmpty())
            check(lastPause(id)==null)
            check(tail?.first == turn && tail.second in setOf("ask","failed","retry"))
            record(id,turn,"retry","system","Retry requested")
        } else {
            check(tail == null || tail.second in setOf("aside","reply","outreach") || lastPause(id)!=null)
            if(tail?.second=="ask")stopWaiting(id,closed=true)
            require((text.isNotBlank() || photo!=null) && text.length <= MAX_LETTER)
            if(waiting.isNotEmpty()){
                val parts=waiting.withDraft(extra)
                check(currentId()==id && photo==null && parts.asLetter()==text)
                put("parts/$turn",parts.joinToString(","){it.length.toString()})
                execSQL("DELETE FROM local WHERE k=?",arrayOf("hold/$id"))
            }
            record(id,turn,"ask","me",text,photo.orEmpty())
            if(searchNext)put("option/periodRequest/$turn","1")
            if(recordRefs.isNotEmpty())put("docs/$turn",recordRefs)
            if(browserTurn)put("browser/$turn","1")
            if(enclosure.isNotEmpty()){put("option/enclosure/$turn",enclosure);execSQL("DELETE FROM local WHERE k=?",arrayOf("option/enclosing/$id"))}
        }
        put("draft/$id",keepDraft)
    }

    fun finish(id: String, turn: String, success: Boolean, body: String, selected:List<Recall> = emptyList(), note:ReplyNote?=null,recordingRefs:String="",webRefs:String="",addition:String?=null) = edit {
        val tail = tail(id)
        check(lastPause(id)==null)
        check(tail?.first == turn && tail.second in setOf("ask","retry"))
        require(body.isNotBlank())
        // A second message sent while reading joins the first in the same
        // transaction as the answer. Existing inSequence() groups both on replay.
        val addressed=if(success && !addition.isNullOrBlank()){
            require(addition.length<=MAX_LETTER)
            put("turn/$turn",Pause(Move.QUIET,Basis.MORE,System.currentTimeMillis(),state=PauseState.CONTINUED).packed)
            val next=UUID.randomUUID().toString()
            record(id,next,"ask","me",addition)
            put("draft/$id","")
            next
        }else turn
        record(id,addressed,if (success) "reply" else "failed",if (success) "agent" else "system",body)
        if(success)receipt(id,addressed,selected)
        if(success && recordingRefs.isNotEmpty())put("recordings/$addressed",recordingRefs)
        if(success && webRefs.isNotEmpty())put("web/$addressed",webRefs)
        if(success && note!=null && note.turn==turn)put("lastReply/$id",note.copy(turn=addressed).packed)
    }

    fun aside(id: String, turn: String, savedDraft: String) = edit {
        val tail = tail(id)
        check(lastPause(id)==null)
        check(tail?.first == turn && tail.second in setOf("ask","failed","retry"))
        record(id,turn,"aside","system","Set aside")
        put("draft/$id",savedDraft)
    }

    fun awake(id: String): Boolean = readableDatabase.getValue("awake/$id")=="1"
    fun setAwake(id: String, on: Boolean) = edit {
        put("awake/$id",if (on) "1" else "0")
        if (!on) execSQL("UPDATE agenda SET state='paused' WHERE book=? AND mode='wake' AND state='open'",arrayOf(id))
    }
    fun agenda(id: String? = null, onlyDue: Long? = null): List<Plan> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (id!=null) { clauses+="book=?"; args+=id }
        if (onlyDue!=null) { clauses+="due<=? AND state='open'"; args+=onlyDue.toString() }
        val where = if(clauses.isEmpty()) "" else " WHERE "+clauses.joinToString(" AND ")
        return readableDatabase.rawQuery(
            "SELECT id,book,topic,due,mode,state,origin,attempt,source FROM agenda"+where+
            " ORDER BY state='open' DESC, due IS NULL, due, rowid DESC",args.toTypedArray()).use { c ->
            buildList { while(c.moveToNext()) add(Plan(c.getString(0),c.getString(1),c.getString(2),
                if (c.isNull(3)) null else c.getLong(3),c.getString(4),c.getString(5),c.getString(6),c.getLong(7),c.getString(8))) }
        }
    }
    fun latest(book: String): Long = readableDatabase.rawQuery(
        "SELECT max(seq) FROM tape WHERE book=? AND kind NOT IN ('closed','plan')",arrayOf(book)
    ).use { it.moveToFirst(); it.getLong(0) }

    fun add(p: Plan, expected: Long? = null): Boolean = edit {
        if (expected!=null && (latest(p.book)!=expected || !awake(p.book) || currentId()!=p.book)) return@edit false
        if (secondFollowUp(p,agenda(p.book))) return@edit false
        if(p.source.isNotBlank()) {
            if(p.mode!="wake" || !awake(p.book) || currentId()!=p.book || getValue("recall/"+p.book)!="1" ||
                agenda(p.book).any{it.state=="open" && it.source==p.source} ||
                load(p.book).memoryItems().none{it.source.id==p.source && it.canRecall})return@edit false
        }
        execSQL("INSERT INTO agenda(id,book,topic,due,mode,origin,source) VALUES(?,?,?,?,?,?,?)",
            arrayOf<Any?>(p.id,p.book,p.topic,p.due,p.mode,p.origin,p.source))
        record(p.book,p.id,"plan",if(p.origin=="model") "agent" else "me",p.topic)
        true
    }
    fun claim(p: Plan, now: Long): Boolean = edit {
        if(p.mode=="wake" && (holding(p.book) || !errandMayFollow(tail(p.book)?.second,lastPause(p.book)?.second)))return@edit false
        execSQL("UPDATE agenda SET attempt=? WHERE id=? AND state='open' AND attempt=0 AND due<=?",
            arrayOf<Any>(now,p.id,now))
        rawQuery("SELECT changes()",null).use { it.moveToFirst(); it.getInt(0)==1 }
    }
    fun closePlan(p: Plan, state: String, letter: String? = null, expected: Long? = null,selected:List<Recall> = emptyList()): Boolean = edit {
        val live = agenda(p.book).firstOrNull { it.id==p.id } ?: return@edit false
        if (live.state!="open") return@edit false
        // A letter goes on the tape between turns only, never inside an exchange still open: pending, claimed by
        // Answer now or a return (neither writes a tape line), failed and awaiting Retry, or with parts waiting.
        val between = letter==null || (!holding(p.book) && errandMayFollow(tail(p.book)?.second,lastPause(p.book)?.second))
        val usable = between && (expected==null || (latest(p.book)==expected && currentId()==p.book && awake(p.book)))
        val outcome = if (usable) state else "superseded"
        execSQL("UPDATE agenda SET state=? WHERE id=?",arrayOf(outcome,p.id))
        record(p.book,p.id,"closed","system",outcome)
        if (letter!=null && usable) {
            stopWaiting(p.book,closed=true)
            record(p.book,p.id,"outreach","agent",letter)
            receipt(p.book,p.id,selected)
        }
        usable
    }
    // The tally: one wagers row write and its tape line in one transaction, turn_id = wager id.
    // 'plan' records a new wager in the backer's voice, 'closed' its settlement, as the agenda does.
    fun wager(book:String,id:String,kind:String,voice:String,body:String,write:String,args:Array<out Any?>):Boolean = edit {
        require(write.startsWith("INSERT INTO wagers(") || write.startsWith("UPDATE wagers SET "))
        require(if(kind=="plan") voice=="me" || voice=="agent" else kind=="closed" && voice=="system")
        execSQL(write,args)
        if(rawQuery("SELECT changes()",null).use { it.moveToFirst(); it.getInt(0) }!=1) return@edit false
        record(book,id,kind,voice,body)
        true
    }
    // Errands: one errands row change and its tape line in one transaction, turn_id = errand id, as the tally does.
    // A letter goes on as 'outreach' only between turns, never inside an exchange that is still open or failed.
    // A letter Tally left unanswered has ended its exchange (errandMayFollow, Agenda.kt).
    fun errand(book:String,id:String,kind:String,body:String,write:String,args:Array<out Any?>):Boolean = edit {
        require(write.startsWith("INSERT INTO errands(") || write.startsWith("UPDATE errands SET "))
        require(kind=="plan" || kind=="closed" || kind=="outreach")
        if(kind=="outreach" && !errandMayFollow(tail(book)?.second,lastPause(book)?.second)) return@edit false
        execSQL(write,args)
        if(rawQuery("SELECT changes()",null).use { it.moveToFirst(); it.getInt(0) }!=1) return@edit false
        record(book,id,kind,when(kind){"plan"->"me";"outreach"->"agent";else->"system"},body)
        true
    }
    // Year in letters: the look-back letter the owner asked for goes on between turns too, once (Lookback.kt).
    fun lookback(book:String,id:String,letter:String):Boolean = edit {
        require(isLookback(id) && letter.isNotBlank())
        if(rawQuery("SELECT 1 FROM tape WHERE turn_id=? AND kind='outreach'",arrayOf(id)).use{it.moveToFirst()}) return@edit true
        if(holding(book) || !errandMayFollow(tail(book)?.second,lastPause(book)?.second)) return@edit false
        record(book,id,"outreach","agent",letter)
        true
    }
    fun claimPlanner(id:String, seq:Long):Boolean = edit {
        if (!awake(id) || currentId()!=id || latest(id)!=seq || getValue("plan/$id")==seq.toString()) return@edit false
        put("plan/$id",seq.toString())
        true
    }
    fun planningStatus(id:String) = readableDatabase.getValue("planning/$id")
    fun setPlanningStatus(id:String,message:String) = edit { put("planning/$id",message) }
}
