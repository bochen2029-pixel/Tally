package org.wholemachine.tally

import android.database.sqlite.SQLiteDatabase

// The schema is core (design-014 §2.3). Tape.onCreate and Tape.onUpgrade (Tape.kt) create every table a feature keeps
// from here, so removing a feature never touches the tape: its table stays, unused. Changes are additive only; never
// rebuild the tape or its hash chain.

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

// Schema v4: correspondence games.
fun createGoGames(db:SQLiteDatabase){
    db.execSQL("""CREATE TABLE go_games(id TEXT PRIMARY KEY,book TEXT NOT NULL,revision INTEGER NOT NULL,
        active INTEGER NOT NULL, body TEXT NOT NULL)""")
    db.execSQL("CREATE UNIQUE INDEX current_go ON go_games(book) WHERE active=1")
}

// Schema 5 is additive. Never rebuild the tape or its hash chain.
// Wagers: a claim with a date, backed by the writer ("me") or Tally ("agent"),
// settled by the writer. The tape records creation (kind 'plan') and settlement
// (kind 'closed') with turn_id = wager id, the way the agenda does.
fun createWagers(db:SQLiteDatabase){
    db.execSQL("""CREATE TABLE IF NOT EXISTS wagers(
        id TEXT PRIMARY KEY, book TEXT NOT NULL, claim TEXT NOT NULL,
        backer TEXT NOT NULL CHECK(backer IN ('me','agent')),
        created INTEGER NOT NULL, due INTEGER NOT NULL,
        state TEXT NOT NULL DEFAULT 'open' CHECK(state IN ('proposed','open','held','missed','void')),
        stake TEXT NOT NULL DEFAULT '', note TEXT NOT NULL DEFAULT '',
        settled INTEGER NOT NULL DEFAULT 0, source TEXT NOT NULL DEFAULT '', notified INTEGER NOT NULL DEFAULT 0)""")
    db.execSQL("CREATE INDEX IF NOT EXISTS wager_due ON wagers(state,due)")
    db.execSQL("CREATE INDEX IF NOT EXISTS wager_book ON wagers(book,created)")
}

// Usage: one row per local day, service and kind of call. Counts only; never bodies.
fun createUsage(db:SQLiteDatabase){
    db.execSQL("""CREATE TABLE IF NOT EXISTS usage(
        day TEXT NOT NULL, service TEXT NOT NULL, kind TEXT NOT NULL,
        calls INTEGER NOT NULL DEFAULT 0, failed INTEGER NOT NULL DEFAULT 0,
        sent INTEGER NOT NULL DEFAULT 0, received INTEGER NOT NULL DEFAULT 0,
        PRIMARY KEY(day,service,kind))""")
}

// Schema 6 is additive. Keep IF NOT EXISTS: ErrandStore heals a table made by an older build with this.
// kind: look (Look into it) or check (Check again). web: 0 none, 1 search, 2 read the page again.
// state: planned, running, ready (written, waiting for a turn to finish), done, unchanged, failed, cancelled.
private val errandColumns=listOf("kind TEXT NOT NULL DEFAULT 'look'","question TEXT NOT NULL DEFAULT ''",
    "due INTEGER NOT NULL DEFAULT 0","web INTEGER NOT NULL DEFAULT 0","records INTEGER NOT NULL DEFAULT 0",
    "query TEXT NOT NULL DEFAULT ''","reply TEXT NOT NULL DEFAULT ''","replied INTEGER NOT NULL DEFAULT 0",
    "baseline TEXT NOT NULL DEFAULT ''","state TEXT NOT NULL DEFAULT 'planned'","why TEXT NOT NULL DEFAULT ''",
    "wait INTEGER NOT NULL DEFAULT 0","attempt INTEGER NOT NULL DEFAULT 0","finished INTEGER NOT NULL DEFAULT 0",
    "sources TEXT NOT NULL DEFAULT ''","letter TEXT NOT NULL DEFAULT ''")
fun createErrands(db:SQLiteDatabase){
    db.execSQL("CREATE TABLE IF NOT EXISTS errands(id TEXT PRIMARY KEY, book TEXT NOT NULL, created INTEGER NOT NULL, "+
        errandColumns.joinToString(", ")+")")
    // A table made by the 0.12 wiring build has only its first three columns.
    val have=db.rawQuery("PRAGMA table_info(errands)",null).use{c->buildSet{while(c.moveToNext())add(c.getString(1))}}
    for(column in errandColumns)if(column.substringBefore(' ') !in have)db.execSQL("ALTER TABLE errands ADD COLUMN "+column)
    db.execSQL("CREATE INDEX IF NOT EXISTS errand_book ON errands(book,created)")
    db.execSQL("CREATE INDEX IF NOT EXISTS errand_state ON errands(state,due)")
}

// Schema 6 is additive. Keep IF NOT EXISTS: resultsReady (Results.kt) runs this again on a database made by
// the 0.12 wiring stub, then adds the columns that stub lacked.
fun createResults(db:SQLiteDatabase){
    db.execSQL("""CREATE TABLE IF NOT EXISTS results(
        id TEXT PRIMARY KEY, book TEXT NOT NULL, created INTEGER NOT NULL,
        task TEXT NOT NULL DEFAULT '', code TEXT NOT NULL DEFAULT '', input_name TEXT NOT NULL DEFAULT '',
        input TEXT NOT NULL DEFAULT '', output TEXT NOT NULL DEFAULT '', files INTEGER NOT NULL DEFAULT 0,
        provenance TEXT NOT NULL DEFAULT '')""")
    db.execSQL("CREATE INDEX IF NOT EXISTS results_by_book ON results(book,created)")
    // One row per E2B session for the monthly limit. used_s stays null until its closure is settled.
    db.execSQL("""CREATE TABLE IF NOT EXISTS workshop_time(
        lease TEXT PRIMARY KEY, month TEXT NOT NULL, started INTEGER NOT NULL, limit_s INTEGER NOT NULL, used_s INTEGER)""")
}
