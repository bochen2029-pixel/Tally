package org.wholemachine.tally

import android.database.sqlite.SQLiteDatabase
import java.util.UUID

// Schema v3. The correspondence ledger stays immutable. Imported data is a
// replaceable projection, so an account can be forgotten without deleting a letter.
fun createRecordCache(db:SQLiteDatabase){
    db.execSQL("""CREATE TABLE record_owner(book TEXT PRIMARY KEY, owner TEXT NOT NULL,
        sealed TEXT NOT NULL, revision TEXT NOT NULL)""")
    db.execSQL("""CREATE TABLE record_stream(book TEXT NOT NULL, kind TEXT NOT NULL,
        account TEXT NOT NULL, label TEXT NOT NULL, revision TEXT NOT NULL, last_read INTEGER NOT NULL,
        cursor TEXT, anchor INTEGER NOT NULL, pages INTEGER NOT NULL, PRIMARY KEY(book,kind))""")
    db.execSQL("""CREATE TABLE record_item(book TEXT NOT NULL, kind TEXT NOT NULL, account TEXT NOT NULL,
        uid TEXT NOT NULL, title TEXT NOT NULL, detail TEXT NOT NULL, people TEXT NOT NULL,
        stamp INTEGER NOT NULL, until_ms INTEGER NOT NULL, state TEXT NOT NULL, link TEXT NOT NULL,
        modified INTEGER NOT NULL, related TEXT NOT NULL, date_only TEXT NOT NULL,
        PRIMARY KEY(book,kind,account,uid))""")
    db.execSQL("CREATE INDEX record_time ON record_item(book,stamp)")
}
data class RecordOwner(val book:String,val owner:String,val revision:String)
data class RecordStream(val account:SourceAccount,val revision:String,val readAt:Long=0,
                        val cursor:String?=null,val anchor:Long=0,val pages:Int=0){
    val more get()=cursor!=null && pages<8
}
data class RecordShelf(val owner:RecordOwner?,val streams:List<RecordStream>,val rows:List<RecordItem>)

class RecordCache(private val tape:Tape){
    private val db get()=tape.writableDatabase
    private fun <T> transaction(block:SQLiteDatabase.()->T):T{
        val base=db
        base.beginTransactionNonExclusive()
        return try{base.block().also{base.setTransactionSuccessful()}}finally{base.endTransaction()}
    }
    private fun SQLiteDatabase.verify(book:String,expected:RecordOwner?){
        if(book!=tape.currentId() || owner(book)!=expected)throw RequestIssue("The profile or connection changed. Reopen My records.")
    }
    fun owner(book:String):RecordOwner?=db.rawQuery("SELECT owner,revision FROM record_owner WHERE book=?",arrayOf(book)).use{
        if(!it.moveToFirst())null else RecordOwner(book,it.getString(0),it.getString(1))
    }
    fun reader(app:TallyApp,binding:RecordOwner):ConnectedReader{
        val value=db.rawQuery("SELECT sealed FROM record_owner WHERE book=? AND revision=?",
            arrayOf(binding.book,binding.revision)).use{if(it.moveToFirst())KeyVault.open(it.getString(0)) else null}
            ?:throw RequestIssue("Save the Composio key again to continue.")
        return ConnectedReader(app.client,binding.owner,value){
            app.allows(Module.CONNECTED) && tape.currentId()==binding.book && owner(binding.book)==binding
        }
    }
    fun configure(book:String,expected:RecordOwner?,user:String,key:String):RecordOwner{
        require(ownerOk(user) && validKey(key) && user!=key && hintFor(key)==null && !key.startsWith("sk-"))
        val sealed=KeyVault.seal(key)
        val new=RecordOwner(book,user,UUID.randomUUID().toString())
        transaction{
            verify(book,expected)
            clear(book)
            execSQL("INSERT INTO record_owner VALUES(?,?,?,?)",arrayOf(book,user,sealed,new.revision))
        }
        return new
    }
    private fun SQLiteDatabase.clear(book:String){
        for(table in listOf("record_item","record_stream","record_owner"))delete(table,"book=?",arrayOf(book))
    }
    fun forget(binding:RecordOwner)=transaction{
        verify(binding.book,binding)
        clear(binding.book)
    }
    private fun streams(book:String):List<RecordStream> = db.rawQuery(
        "SELECT kind,account,label,revision,last_read,cursor,anchor,pages FROM record_stream WHERE book=?",arrayOf(book)).use{c->
        buildList{
            while(c.moveToNext())add(RecordStream(SourceAccount(RecordSource.valueOf(c.getString(0)),c.getString(1),c.getString(2)),
                c.getString(3),c.getLong(4),c.getString(5),c.getLong(6),c.getInt(7)))
        }
    }
    fun detach(binding:RecordOwner,prior:RecordStream)=transaction{
        verify(binding.book,binding)
        if(prior !in streams(binding.book))throw RequestIssue("That source changed. Reopen My records.")
        val args=arrayOf(binding.book,prior.account.kind.name)
        delete("record_item","book=? AND kind=?",args)
        delete("record_stream","book=? AND kind=?",args)
    }
    fun sync(client:ConnectedReader,binding:RecordOwner,prior:RecordStream?,target:SourceAccount,more:Boolean){
        val same=prior!=null && prior.account.id==target.id && prior.account.kind==target.kind
        val next=if(more)requireNotNull(prior).also{require(same && it.more)} else null
        val batch=client.refresh(target,next?.anchor ?:System.currentTimeMillis(),next?.cursor,
            if(same && next==null)prior.pages.coerceIn(1,8) else 1)
        client.checkOpen()
        commit(binding,prior,target,batch,more,client::checkOpen)
    }
    // Compare the previous revision at commit, even for the same account.
    // A late response cannot restore a detached source or overwrite a newer refresh.
    internal fun commit(binding:RecordOwner,prior:RecordStream?,account:SourceAccount,batch:RecordBatch,
                        more:Boolean=false,live:()->Unit={}){
        val book=binding.book
        val kind=account.kind
        require(kind!=RecordSource.LOCAL && batch.pages in 1..8)
        val pages=batch.pages+if(more)requireNotNull(prior).pages else 0
        require(pages<=8)
        if(more)require(prior!=null && prior.account.id==account.id && prior.more && prior.anchor==batch.anchor)
        val unique=linkedMapOf<String,RecordItem>()
        for(row in batch.items){
            require(row.kind==kind && row.account==account.id)
            val prev=unique[row.uid]
            if(prev==null || row.modified>=prev.modified)unique[row.uid]=row
        }
        transaction{
            verify(book,binding)
            if(streams(book).firstOrNull{it.account.kind==kind}!=prior)
                throw RequestIssue("Another refresh finished first. Reopen My records.")
            live()
            val args=arrayOf(book,kind.name)
            if(!more)delete("record_item","book=? AND kind=?",args)
            for(row in unique.values){
                if(more){
                    val old=rawQuery("SELECT modified FROM record_item WHERE book=? AND kind=? AND account=? AND uid=?",
                        arrayOf(book,kind.name,account.id,row.uid)).use{if(it.moveToFirst())it.getLong(0) else -1L}
                    if(old>=row.modified)continue
                }
                execSQL("INSERT OR REPLACE INTO record_item VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    arrayOf<Any?>(book,kind.name,account.id,row.uid,row.title,row.detail,row.people,row.at,row.end,row.state,row.link,
                        row.modified,row.group,row.dateOnly))
            }
            execSQL("INSERT OR REPLACE INTO record_stream VALUES(?,?,?,?,?,?,?,?,?)",
                arrayOf<Any?>(book,kind.name,account.id,account.label,UUID.randomUUID().toString(),
                    if(more)prior!!.readAt else System.currentTimeMillis(),batch.cursor,batch.anchor,pages))
            live()
        }
    }
    fun shelf(book:String,agenda:Boolean=true):RecordShelf=transaction{
        val binding=owner(book)
        val streams=streams(book)
        val rows=mutableListOf<RecordItem>()
        if(binding!=null)rawQuery("""SELECT i.kind,i.account,i.uid,i.title,i.detail,i.people,i.stamp,i.until_ms,
              i.state,i.link,i.modified,i.related,i.date_only FROM record_item i JOIN record_stream s
              ON s.book=i.book AND s.kind=i.kind AND s.account=i.account WHERE i.book=? ORDER BY i.stamp DESC""",
              arrayOf(book)).use{c->
            while(c.moveToNext())rows+=RecordItem(RecordSource.valueOf(c.getString(0)),c.getString(1),c.getString(2),
                c.getString(3),c.getString(4),c.getString(5),c.getLong(6),c.getLong(7),c.getString(8),c.getString(9),
                c.getLong(10),c.getString(11),c.getString(12))
        }
        if(agenda)for(p in tape.agenda(book)){
            if(p.mode=="wake")continue
            rows+=RecordItem(RecordSource.LOCAL,book,p.id,p.topic.plain(350),at=p.due ?:0,
                state=if(p.state=="open")if(p.mode=="todo")"To-do" else "Reminder" else p.state.replaceFirstChar{it.uppercaseChar()})
        }
        RecordShelf(binding,streams,rows)
    }
}
