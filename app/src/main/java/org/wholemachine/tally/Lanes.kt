package org.wholemachine.tally

import android.database.sqlite.SQLiteDatabase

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
