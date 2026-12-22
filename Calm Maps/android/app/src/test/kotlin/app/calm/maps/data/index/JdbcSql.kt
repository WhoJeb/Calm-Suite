package app.calm.maps.data.index

import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet

/** The index's SQL seam over sqlite-jdbc, so builders and queries run in JVM tests against real SQLite FTS4. */
object JdbcSql : SqlOpener {
    override fun read(file: File): SqlDb = JdbcSqlDb(connect(file, readOnly = true))
    override fun write(file: File): SqlDb = JdbcSqlDb(connect(file, readOnly = false))

    private fun connect(file: File, readOnly: Boolean): Connection {
        val config = org.sqlite.SQLiteConfig()
        if (readOnly) config.setReadOnly(true)
        return DriverManager.getConnection("jdbc:sqlite:${file.path}", config.toProperties())
    }
}

private class JdbcSqlDb(private val c: Connection) : SqlDb {
    private var depth = 0

    override fun exec(sql: String) {
        c.createStatement().use { it.execute(sql) }
    }

    override fun prepare(sql: String): SqlStatement {
        val s = c.prepareStatement(sql)
        return object : SqlStatement {
            override fun run(vararg values: Any?) {
                bind(s, values.toList())
                s.execute()
            }

            override fun close() = s.close()
        }
    }

    override fun query(sql: String, args: List<Any?>, row: (SqlRow) -> Unit) {
        c.prepareStatement(sql).use { s ->
            // Like Android's rawQuery, arguments go in as text.
            bind(s, args.map { it?.toString() })
            s.executeQuery().use { rs ->
                val r = RsRow(rs)
                while (rs.next()) row(r)
            }
        }
    }

    override fun <T> transaction(block: () -> T): T {
        if (depth++ == 0) c.autoCommit = false
        try {
            val result = block()
            if (depth == 1) c.commit()
            return result
        } catch (e: Throwable) {
            if (depth == 1) c.rollback()
            throw e
        } finally {
            if (--depth == 0) c.autoCommit = true
        }
    }

    override fun close() = c.close()

    private fun bind(s: PreparedStatement, values: List<Any?>) {
        values.forEachIndexed { i, v ->
            when (v) {
                null -> s.setNull(i + 1, java.sql.Types.NULL)
                is Long -> s.setLong(i + 1, v)
                is Int -> s.setLong(i + 1, v.toLong())
                is Double -> s.setDouble(i + 1, v)
                else -> s.setString(i + 1, v.toString())
            }
        }
    }
}

private class RsRow(private val rs: ResultSet) : SqlRow {
    override fun long(i: Int) = rs.getLong(i + 1)
    override fun double(i: Int) = rs.getDouble(i + 1)
    override fun string(i: Int): String? = rs.getString(i + 1)
    override fun isNull(i: Int): Boolean {
        rs.getObject(i + 1)
        return rs.wasNull()
    }
}
