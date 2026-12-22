package app.calm.maps.data.index

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteStatement
import java.io.Closeable
import java.io.File

/**
 * The little SQL the index needs, behind one seam: Android's built-in SQLite on the phone, sqlite-jdbc in JVM tests
 * (so FTS4 behaves the same in both). The index files are plain SQLite, not Room: they are built and replaced whole
 * (ADR 0006 decision 8).
 *
 * Arguments are bound as text on Android (its `rawQuery` takes strings), so compare them against plain columns or use
 * them in arithmetic, where SQLite converts them; numbers that must stay numbers (LIMIT, IN lists) are written inline.
 */
interface SqlDb : Closeable {
    fun exec(sql: String)

    /** A statement run many times with new values: inserts while building. */
    fun prepare(sql: String): SqlStatement

    fun query(sql: String, args: List<Any?> = emptyList(), row: (SqlRow) -> Unit)

    fun <T> transaction(block: () -> T): T
}

interface SqlStatement : Closeable {
    /** Binds [values] in order (null, Long, Int, Double, String) and runs the statement. */
    fun run(vararg values: Any?)
}

/** One row of a result, read by column position. */
interface SqlRow {
    fun long(i: Int): Long
    fun double(i: Int): Double
    fun string(i: Int): String?
    fun isNull(i: Int): Boolean
}

fun <T> SqlDb.list(sql: String, args: List<Any?> = emptyList(), map: (SqlRow) -> T): List<T> {
    val out = ArrayList<T>()
    query(sql, args) { out += map(it) }
    return out
}

fun SqlDb.firstLong(sql: String, args: List<Any?> = emptyList()): Long? = list(sql, args) { if (it.isNull(0)) null else it.long(0) }.firstOrNull()

/** Opens index files: read-only for search, read-write for a build. */
interface SqlOpener {
    fun read(file: File): SqlDb
    fun write(file: File): SqlDb
}

/** Android's built-in SQLite (FTS4, no FTS5: ADR 0006 decision 8). */
object AndroidSql : SqlOpener {
    override fun read(file: File): SqlDb =
        AndroidSqlDb(SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS))

    override fun write(file: File): SqlDb =
        AndroidSqlDb(SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.NO_LOCALIZED_COLLATORS))
}

private class AndroidSqlDb(private val db: SQLiteDatabase) : SqlDb {
    override fun exec(sql: String) {
        // PRAGMAs that answer with a row (journal_mode) must go through a query on Android.
        if (sql.trimStart().startsWith("PRAGMA", ignoreCase = true)) db.rawQuery(sql, null).use { it.moveToFirst() } else db.execSQL(sql)
    }

    override fun prepare(sql: String): SqlStatement = AndroidStatement(db.compileStatement(sql))

    override fun query(sql: String, args: List<Any?>, row: (SqlRow) -> Unit) {
        db.rawQuery(sql, args.map { it?.toString() }.toTypedArray()).use { c ->
            val r = CursorRow(c)
            while (c.moveToNext()) row(r)
        }
    }

    override fun <T> transaction(block: () -> T): T {
        db.beginTransactionNonExclusive()
        try {
            val result = block()
            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
        }
    }

    override fun close() = db.close()
}

private class AndroidStatement(private val s: SQLiteStatement) : SqlStatement {
    override fun run(vararg values: Any?) {
        s.clearBindings()
        values.forEachIndexed { i, v ->
            val at = i + 1
            when (v) {
                null -> s.bindNull(at)
                is Long -> s.bindLong(at, v)
                is Int -> s.bindLong(at, v.toLong())
                is Double -> s.bindDouble(at, v)
                is Float -> s.bindDouble(at, v.toDouble())
                else -> s.bindString(at, v.toString())
            }
        }
        s.execute()
    }

    override fun close() = s.close()
}

private class CursorRow(private val c: Cursor) : SqlRow {
    override fun long(i: Int) = c.getLong(i)
    override fun double(i: Int) = c.getDouble(i)
    override fun string(i: Int): String? = c.getString(i)
    override fun isNull(i: Int) = c.isNull(i)
}
