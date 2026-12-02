package com.kerim.tivi.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** TV guide storage: programmes are written once in the background and only queried per visible channel */
class EpgDb(ctx: Context) : SQLiteOpenHelper(ctx, "epg.db", null, 1) {
    // the guide can read while the TV programme is being written in the background
    init { setWriteAheadLoggingEnabled(true) }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE prog (pid TEXT, ch TEXT, start INTEGER, stop INTEGER, title TEXT, descr TEXT)")
        db.execSQL("CREATE INDEX prog_idx ON prog(pid, ch, start)")
        db.execSQL("CREATE TABLE names (pid TEXT, name TEXT, ch TEXT)")
        db.execSQL("CREATE INDEX names_idx ON names(pid, name)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS prog"); db.execSQL("DROP TABLE IF EXISTS names"); onCreate(db)
    }

    fun hasData(pid: String): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM prog WHERE pid=? LIMIT 1", arrayOf(pid)).use { it.moveToFirst() }

    fun count(pid: String): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM prog WHERE pid=?", arrayOf(pid)).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun clear(pid: String) {
        writableDatabase.delete("prog", "pid=?", arrayOf(pid))
        writableDatabase.delete("names", "pid=?", arrayOf(pid))
    }

    /** Writes in batches inside transactions */
    inner class Writer(private val pid: String) {
        private val db = writableDatabase
        private var n = 0
        private val cv = ContentValues()
        init { db.beginTransaction() }

        fun prog(ch: String, start: Long, stop: Long, title: String, desc: String) {
            cv.clear()
            cv.put("pid", pid); cv.put("ch", ch); cv.put("start", start); cv.put("stop", stop)
            cv.put("title", title); cv.put("descr", desc)
            db.insert("prog", null, cv)
            if (++n % 3000 == 0) { db.setTransactionSuccessful(); db.endTransaction(); db.beginTransaction() }
        }

        fun name(name: String, ch: String) {
            cv.clear(); cv.put("pid", pid); cv.put("name", name); cv.put("ch", ch)
            db.insert("names", null, cv)
        }

        fun count() = n

        fun finish(ok: Boolean) {
            if (ok) db.setTransactionSuccessful()
            db.endTransaction()
        }
    }

    fun programmes(pid: String, ch: String, from: Long, to: Long): List<Programme> {
        val out = ArrayList<Programme>()
        readableDatabase.rawQuery(
            "SELECT start, stop, title, descr FROM prog WHERE pid=? AND ch=? AND stop>? AND start<? ORDER BY start",
            arrayOf(pid, ch, from.toString(), to.toString())
        ).use { c -> while (c.moveToNext()) out.add(Programme(c.getLong(0), c.getLong(1), c.getString(2) ?: "", c.getString(3) ?: "")) }
        return out
    }

    fun idForName(pid: String, name: String): String? =
        readableDatabase.rawQuery("SELECT ch FROM names WHERE pid=? AND name=? LIMIT 1", arrayOf(pid, name)).use {
            if (it.moveToFirst()) it.getString(0) else null
        }
}
