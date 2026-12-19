package app.calm.maps.data.index.gnaf

import app.calm.maps.core.search.StreetTypes
import app.calm.maps.data.index.IndexSchema
import app.calm.maps.data.index.IndexText
import app.calm.maps.data.index.IndexWriter
import app.calm.maps.data.index.SqlDb
import app.calm.maps.data.index.SqlOpener
import app.calm.maps.data.index.SqlStatement
import app.calm.maps.data.index.list
import app.calm.maps.data.index.splitPipes
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream

/** A box in WGS 84 degrees, for keeping only one city's addresses. */
data class Bbox(val south: Double, val west: Double, val north: Double, val east: Double) {
    fun contains(lat: Double, lon: Double): Boolean = lat in south..north && lon in west..east

    companion object {
        /** From a city download's area (`:core`'s box, which is west-south-east-north). */
        fun of(area: app.calm.maps.core.offline.Bbox) = Bbox(area.south, area.west, area.north, area.east)
    }
}

/** How a G-NAF build went: rows kept, and the output file's size. */
data class GnafBuildStats(val localities: Int, val streets: Int, val addresses: Long, val words: Int, val bytes: Long)

/**
 * Builds one state's `gnaf.sqlite` (ADR 0005 decision 5, ADR 0006 decision 8) from G-NAF's pipe-separated files, read
 * as a stream (one zip entry after another, in whatever order they come), so the phone never holds a table in memory:
 *
 * 1. **Stage:** each wanted file goes row by row into a temporary SQLite file (retired rows skipped; with a [Bbox], only
 *    addresses inside it). Rows are keyed by the number inside their G-NAF id (`GAVIC420532632` → 420532632), so the
 *    big tables are rowid tables and joins are rowid lookups. The small authority tables (flat types, street types,
 *    suffixes) are kept in memory.
 * 2. **Join** in SQL, from the staging file attached to the output: localities with aliases, centre and most common
 *    postcode; streets (one per street in a locality, written through [IndexWriter] so full text and the typo word list
 *    are kept); then every address with its default geocode, street by street.
 * 3. **Finish:** the word list and `meta`; the staging file is deleted.
 *
 * Android's SQLite keeps temporary files in RAM, so nothing here sorts millions of rows: every index exists before its
 * rows go in, and every GROUP BY and join follows an index.
 */
class GnafIndexBuilder(
    private val state: String,
    private val opener: SqlOpener,
    private val workDir: File,
    private val bbox: Bbox? = null,
) {
    private val stateFiles = listOf(LOCALITY, LOCALITY_ALIAS, STREET_LOCALITY, ADDRESS_DETAIL, ADDRESS_DEFAULT_GEOCODE).map { "${state}_${it}_psv.psv" }.toSet()
    private val authorityFiles = listOf(FLAT_TYPE_AUT, STREET_TYPE_AUT, STREET_SUFFIX_AUT).map { "Authority_Code_${it}_psv.psv" }.toSet()

    /** The zip entries this build reads, by file name (the folders don't matter). */
    fun wants(entryName: String): Boolean {
        val file = entryName.substringAfterLast('/')
        return file in stateFiles || file in authorityFiles
    }

    private val flatTypes = HashMap<String, String>()
    private val streetTypes = HashMap<String, String>()
    private val suffixes = HashMap<String, String>()
    private val statements = HashMap<String, SqlStatement>()
    private val prefixes = HashMap<String, Int>()

    /**
     * A G-NAF id as a number, for rowid keys: the digits, times 16, plus a small code for the letters in front, since
     * ids differ only by them (`VIC3621346` and `VICL3621346` are two streets). Null for an id with no digits.
     */
    private fun number(pid: String): Long? {
        var i = 0
        while (i < pid.length && !pid[i].isDigit()) i++
        val digits = pid.substring(i).toLongOrNull() ?: return null
        val prefix = prefixes.getOrPut(pid.substring(0, i)) { prefixes.size }
        require(prefix < 16) { "Too many G-NAF id prefixes" }
        return digits * 16 + prefix
    }

    /**
     * Builds [out] from the entries [walk] hands over (see [ZipWalk]). [expectedBytes] is the total uncompressed size of
     * the wanted entries (or an estimate), for progress; [meta] goes into the file's `meta` table.
     *
     * **Resumable.** The staging file and a checkpoint beside it stay in [workDir] until the build finishes. Called
     * again after a stop (an exception from [walk] or [progress], or the process ending), it skips the state's files
     * already staged, stages a file that was cut off mid-way again from its start, and redoes the joins. The checkpoint
     * belongs to one release, state and box (from [meta]'s `gnaf_url` or `gnaf_release`); another starts over. The
     * small authority files are read every time: they are kept in memory.
     */
    fun build(
        out: File,
        meta: Map<String, String>,
        expectedBytes: Long,
        progress: (Float) -> Unit,
        walk: (wanted: (String) -> Boolean, use: (name: String, size: Long, stream: InputStream) -> Unit) -> Unit,
    ): GnafBuildStats {
        workDir.mkdirs()
        val stagingFile = File(workDir, "gnaf-staging-$state.sqlite")
        val key = listOf(meta["gnaf_url"] ?: meta["gnaf_release"].orEmpty(), state, bbox?.toString().orEmpty()).joinToString("|")
        val checkpoints = StagingCheckpoint.Store(File(workDir, "gnaf-staging-$state.json"))
        var checkpoint: StagingCheckpoint = checkpoints.load()?.takeIf { it.key == key && stagingFile.isFile }
            ?: StagingCheckpoint(key).also {
                deleteStaging(stagingFile)
                checkpoints.save(it)
            }
        prefixes.clear()
        prefixes.putAll(checkpoint.prefixes)
        var done = checkpoint.stagedBytes
        var finished = false
        try {
            opener.write(stagingFile).use { stg ->
                createStaging(stg)
                // A file cut off mid-way: its rows so far go, and it's staged again from its start.
                checkpoint.current?.let { file ->
                    TABLE_OF[file.removePrefix("${state}_")]?.let { stg.exec("DELETE FROM $it") }
                    checkpoint = checkpoint.copy(current = null)
                    checkpoints.save(checkpoint)
                }
                val staged = checkpoint.staged
                walk({ name -> wants(name) && name.substringAfterLast('/') !in staged }) { name, _, stream ->
                    val file = name.substringAfterLast('/')
                    val isStateFile = file in stateFiles
                    if (isStateFile) checkpoint = checkpoint.copy(current = file).also(checkpoints::save)
                    val counted = Counting(stream) { n ->
                        done += n
                        progress((STAGE_SHARE * done / expectedBytes.coerceAtLeast(1)).toFloat().coerceAtMost(STAGE_SHARE))
                    }
                    stage(stg, file, counted)
                    if (isStateFile) {
                        checkpoint = checkpoint.copy(current = null, staged = checkpoint.staged + file, stagedBytes = done, prefixes = HashMap(prefixes))
                        checkpoints.save(checkpoint)
                    }
                }
                statements.values.forEach { it.close() }
                statements.clear()
                progress(STAGE_SHARE)
                summarise(stg)
            }
            progress(0.75f)
            val stats = IndexWriter.atomically(out, opener) { w ->
                join(w, stagingFile, progress)
                val words = w.words
                w.finish(meta + ("state" to state) + ("source" to SOURCE))
                GnafBuildStats(
                    localities = countOf(w.db, "SELECT COUNT(*) FROM locality").toInt(),
                    streets = countOf(w.db, "SELECT COUNT(*) FROM street").toInt(),
                    addresses = countOf(w.db, "SELECT COUNT(*) FROM address"),
                    words = words,
                    bytes = 0,
                )
            }
            progress(1f)
            finished = true
            return stats.copy(bytes = out.length())
        } finally {
            statements.values.forEach { runCatching { it.close() } }
            statements.clear()
            if (finished) {
                deleteStaging(stagingFile)
                checkpoints.delete()
            }
        }
    }

    /** Throws away a staging file and its checkpoint, for a build that won't be resumed (failed for good, or deleted). */
    fun discardStaging() {
        deleteStaging(File(workDir, "gnaf-staging-$state.sqlite"))
        StagingCheckpoint.Store(File(workDir, "gnaf-staging-$state.json")).delete()
    }

    private fun deleteStaging(stagingFile: File) {
        stagingFile.delete()
        File(stagingFile.path + "-journal").delete()
    }

    // ---- Stage ---------------------------------------------------------------------------------------------------

    private fun createStaging(stg: SqlDb) {
        // A rollback journal (not OFF), so a process ended mid-batch leaves the staging file as it was at the last
        // commit, which a later run carries on from. synchronous=OFF still: only a power cut could lose a batch, and
        // the checkpoint is written after the rows, so a lost batch is staged again.
        stg.exec("PRAGMA journal_mode=TRUNCATE")
        stg.exec("PRAGMA synchronous=OFF")
        stg.exec("PRAGMA cache_size=-32768")
        stg.exec("CREATE TABLE IF NOT EXISTS s_locality(pid TEXT PRIMARY KEY, name TEXT)")
        stg.exec("CREATE TABLE IF NOT EXISTS s_locality_alias(locality_pid TEXT, name TEXT)")
        stg.exec("CREATE INDEX IF NOT EXISTS s_locality_alias_pid ON s_locality_alias(locality_pid)")
        stg.exec("CREATE TABLE IF NOT EXISTS s_street(num INTEGER PRIMARY KEY, pid TEXT, name TEXT, type_code TEXT, suffix_code TEXT, locality_pid TEXT)")
        stg.exec(
            "CREATE TABLE IF NOT EXISTS s_address(num INTEGER PRIMARY KEY, pid TEXT, street_num INTEGER, flat_type TEXT, flat TEXT, level TEXT, " +
                "number_first INTEGER, number_last INTEGER, number_suffix TEXT, lot TEXT, postcode TEXT)",
        )
        // Grows row by row (on disk), so the per-street summaries and the street-by-street join need no sorting.
        stg.exec("CREATE INDEX IF NOT EXISTS s_address_street ON s_address(street_num, postcode)")
        stg.exec("CREATE TABLE IF NOT EXISTS s_geocode(num INTEGER PRIMARY KEY, lat REAL, lon REAL, cell INTEGER)")
        // What a run stopped during the joins left: made again from the staged rows.
        for (t in listOf("s_street_centre", "s_street_postcode", "s_flat_type", "s_street_id")) stg.exec("DROP TABLE IF EXISTS $t")
    }

    private fun stage(stg: SqlDb, file: String, input: InputStream) {
        when (file) {
            "${state}_${LOCALITY}_psv.psv" -> rows(stg, input) { c, f ->
                if (f[c("DATE_RETIRED")] == null) st(stg, "INSERT OR REPLACE INTO s_locality VALUES(?,?)").run(f[c("LOCALITY_PID")], f[c("LOCALITY_NAME")])
            }
            "${state}_${LOCALITY_ALIAS}_psv.psv" -> rows(stg, input) { c, f ->
                if (f[c("DATE_RETIRED")] == null) st(stg, "INSERT INTO s_locality_alias VALUES(?,?)").run(f[c("LOCALITY_PID")], f[c("NAME")])
            }
            "${state}_${STREET_LOCALITY}_psv.psv" -> rows(stg, input) { c, f ->
                if (f[c("DATE_RETIRED")] != null) return@rows
                val pid = f[c("STREET_LOCALITY_PID")] ?: return@rows
                val num = number(pid) ?: return@rows
                st(stg, "INSERT OR REPLACE INTO s_street VALUES(?,?,?,?,?,?)")
                    .run(num, pid, f[c("STREET_NAME")], f[c("STREET_TYPE_CODE")], f[c("STREET_SUFFIX_CODE")], f[c("LOCALITY_PID")])
            }
            "${state}_${ADDRESS_DEFAULT_GEOCODE}_psv.psv" -> rows(stg, input) { c, f ->
                if (f[c("DATE_RETIRED")] != null) return@rows
                val num = f[c("ADDRESS_DETAIL_PID")]?.let { number(it) } ?: return@rows
                val lat = f[c("LATITUDE")]?.toDoubleOrNull() ?: return@rows
                val lon = f[c("LONGITUDE")]?.toDoubleOrNull() ?: return@rows
                if (bbox != null && !bbox.contains(lat, lon)) return@rows
                st(stg, "INSERT OR REPLACE INTO s_geocode VALUES(?,?,?,?)").run(num, lat, lon, IndexSchema.cellOf(lat, lon))
            }
            "${state}_${ADDRESS_DETAIL}_psv.psv" -> rows(stg, input) { c, f ->
                if (f[c("DATE_RETIRED")] != null) return@rows
                val pid = f[c("ADDRESS_DETAIL_PID")] ?: return@rows
                val num = number(pid) ?: return@rows
                val street = f[c("STREET_LOCALITY_PID")]?.let { number(it) } ?: return@rows
                st(stg, "INSERT OR REPLACE INTO s_address VALUES(?,?,?,?,?,?,?,?,?,?,?)").run(
                    num, pid, street, f[c("FLAT_TYPE_CODE")],
                    join(f[c("FLAT_NUMBER_PREFIX")], f[c("FLAT_NUMBER")], f[c("FLAT_NUMBER_SUFFIX")]),
                    join(f[c("LEVEL_NUMBER_PREFIX")], f[c("LEVEL_NUMBER")], f[c("LEVEL_NUMBER_SUFFIX")]) ?: f[c("LEVEL_TYPE_CODE")],
                    f[c("NUMBER_FIRST")]?.toLongOrNull(), f[c("NUMBER_LAST")]?.toLongOrNull(),
                    join(f[c("NUMBER_FIRST_PREFIX")], f[c("NUMBER_FIRST_SUFFIX")]),
                    join(f[c("LOT_NUMBER_PREFIX")], f[c("LOT_NUMBER")], f[c("LOT_NUMBER_SUFFIX")]),
                    f[c("POSTCODE")],
                )
            }
            "Authority_Code_${FLAT_TYPE_AUT}_psv.psv" -> codes(input, flatTypes)
            "Authority_Code_${STREET_TYPE_AUT}_psv.psv" -> codes(input, streetTypes)
            "Authority_Code_${STREET_SUFFIX_AUT}_psv.psv" -> codes(input, suffixes)
            else -> Unit
        }
    }

    private fun st(stg: SqlDb, sql: String) = statements.getOrPut(sql) { stg.prepare(sql) }

    /** Reads a PSV file's header, then hands each row's fields to [row], [BATCH] rows to a transaction. */
    private fun rows(stg: SqlDb, input: InputStream, row: (col: (String) -> Int, fields: Array<String?>) -> Unit) {
        val reader = input.bufferedReader(Charsets.UTF_8)
        val header = reader.readLine()?.removePrefix("\uFEFF")?.split('|') ?: return
        val index = header.withIndex().associate { it.value.trim() to it.index }
        val col: (String) -> Int = { name -> index[name] ?: error("G-NAF column $name missing") }
        val fields = arrayOfNulls<String>(header.size)
        var done = false
        while (!done) {
            stg.transaction {
                var n = 0
                while (n < BATCH) {
                    val line = reader.readLine()
                    if (line == null) {
                        done = true
                        break
                    }
                    if (line.isEmpty()) continue
                    splitPipes(line, fields)
                    row(col, fields)
                    n++
                }
            }
        }
    }

    private fun codes(input: InputStream, into: MutableMap<String, String>) {
        input.bufferedReader(Charsets.UTF_8).readLines().drop(1).forEach { line ->
            val parts = line.split('|')
            if (parts.size >= 2 && parts[0].isNotBlank()) into[parts[0].trim()] = parts[1].trim()
        }
    }

    /** Per street: its centre, address count and most common postcode, each read in index order (no sorting). */
    private fun summarise(stg: SqlDb) {
        stg.exec("CREATE TABLE s_street_centre(street_num INTEGER PRIMARY KEY, lat REAL, lon REAL, n INTEGER)")
        stg.exec(
            "INSERT INTO s_street_centre SELECT a.street_num, AVG(g.lat), AVG(g.lon), COUNT(*) " +
                "FROM s_address a JOIN s_geocode g ON g.num = a.num GROUP BY a.street_num",
        )
        stg.exec("CREATE TABLE s_street_postcode(street_num INTEGER, postcode TEXT, n INTEGER)")
        stg.exec("CREATE INDEX s_street_postcode_num ON s_street_postcode(street_num, n)")
        stg.exec(
            "INSERT INTO s_street_postcode SELECT street_num, postcode, COUNT(*) FROM s_address " +
                "WHERE postcode IS NOT NULL GROUP BY street_num, postcode",
        )
        stg.exec("CREATE TABLE s_flat_type(code TEXT PRIMARY KEY, name TEXT)")
        stg.exec("CREATE TABLE s_street_id(num INTEGER PRIMARY KEY, id INTEGER)")
        stg.transaction {
            stg.prepare("INSERT INTO s_flat_type VALUES(?,?)").use { s -> flatTypes.forEach { (code, name) -> s.run(code, unitType(name)) } }
        }
    }

    // ---- Join ----------------------------------------------------------------------------------------------------

    private fun join(w: IndexWriter, stagingFile: File, progress: (Float) -> Unit) {
        val db = w.db
        db.exec("ATTACH DATABASE '${stagingFile.path.replace("'", "''")}' AS stg")
        try {
            val localities = localities(w)
            progress(0.78f)

            // Streets: one per street in a locality that has addresses, in staging order so ids follow it.
            db.transaction {
                db.prepare("INSERT INTO stg.s_street_id VALUES(?,?)").use { map ->
                    var streetId = 0L
                    db.query(
                        "SELECT s.num, s.pid, s.name, s.type_code, s.suffix_code, s.locality_pid, c.lat, c.lon, " +
                            "(SELECT p.postcode FROM stg.s_street_postcode p WHERE p.street_num = s.num ORDER BY p.n DESC LIMIT 1) " +
                            "FROM stg.s_street s JOIN stg.s_street_centre c ON c.street_num = s.num ORDER BY s.num",
                    ) { r ->
                        val name = r.string(2) ?: return@query
                        val typeCode = r.string(3)
                        val suffixCode = r.string(4)
                        val locality = r.string(5)?.let { localities[it] }
                        streetId++
                        w.street(
                            id = streetId, name = IndexText.titleCase(name),
                            type = typeCode?.let { StreetTypes.short(it) ?: streetTypes[it]?.lowercase() ?: it.lowercase() },
                            suffix = suffixCode?.lowercase(),
                            localityId = locality?.first, localityWords = locality?.second.orEmpty(),
                            postcode = r.string(8), lat = r.double(6), lon = r.double(7), source = SOURCE, sourceId = r.string(1),
                            extraWords = listOfNotNull(typeCode, suffixCode?.let { suffixes[it] }).joinToString(" "),
                        )
                        map.run(r.long(0), streetId)
                    }
                }
            }
            progress(0.82f)

            // Addresses, street by street (CROSS JOIN keeps the street as the outer loop, so there is nothing to sort).
            db.exec(
                "INSERT INTO address(street_id, unit_type, unit, level, number_first, number_last, number_suffix, lot, lat, lon, cell, source, source_id) " +
                    "SELECT m.id, ft.name, a.flat, a.level, a.number_first, a.number_last, a.number_suffix, a.lot, g.lat, g.lon, g.cell, '$SOURCE', a.pid " +
                    "FROM stg.s_street_id m CROSS JOIN stg.s_address a ON a.street_num = m.num CROSS JOIN stg.s_geocode g ON g.num = a.num " +
                    "LEFT JOIN stg.s_flat_type ft ON ft.code = a.flat_type",
            )
            progress(0.95f)
        } finally {
            db.exec("DETACH DATABASE stg")
        }
    }

    /** Writes the localities; returns pid → (id, name and aliases for full text). */
    private fun localities(w: IndexWriter): Map<String, Pair<Long, String>> {
        val db = w.db
        // Most common postcode, and the centre weighted by addresses, from the per-street summaries.
        val postcodes = HashMap<String, Pair<String, Long>>()
        db.query(
            "SELECT s.locality_pid, p.postcode, SUM(p.n) FROM stg.s_street s JOIN stg.s_street_postcode p ON p.street_num = s.num " +
                "GROUP BY s.locality_pid, p.postcode",
        ) { r ->
            val pid = r.string(0) ?: return@query
            val pc = r.string(1) ?: return@query
            val n = r.long(2)
            if ((postcodes[pid]?.second ?: -1) < n) postcodes[pid] = pc to n
        }
        val centres = HashMap<String, Pair<Double, Double>>()
        db.query(
            "SELECT s.locality_pid, SUM(c.lat * c.n) / SUM(c.n), SUM(c.lon * c.n) / SUM(c.n) FROM stg.s_street s " +
                "JOIN stg.s_street_centre c ON c.street_num = s.num GROUP BY s.locality_pid",
        ) { r -> r.string(0)?.let { centres[it] = r.double(1) to r.double(2) } }

        val out = HashMap<String, Pair<Long, String>>()
        db.transaction {
            var id = 0L
            db.query(
                "SELECT l.pid, l.name, (SELECT group_concat(a.name, '|') FROM stg.s_locality_alias a WHERE a.locality_pid = l.pid) " +
                    "FROM stg.s_locality l ORDER BY l.pid",
            ) { r ->
                val pid = r.string(0) ?: return@query
                val name = IndexText.titleCase(r.string(1) ?: return@query)
                val aliases = r.string(2)?.split('|')?.map(IndexText::titleCase)?.filter { it != name }?.distinct().orEmpty()
                val centre = centres[pid]
                id++
                w.locality(id, name, aliases, state, postcodes[pid]?.first, centre?.first, centre?.second, pid)
                out[pid] = id to (listOf(name) + aliases).joinToString(" ")
            }
        }
        return out
    }

    private fun countOf(db: SqlDb, sql: String): Long = db.list(sql) { it.long(0) }.first()

    /** Counts bytes as they are read, for progress. */
    private class Counting(input: InputStream, private val onRead: (Int) -> Unit) : FilterInputStream(input) {
        override fun read(): Int = super.read().also { if (it >= 0) onRead(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) onRead(it) }
    }

    companion object {
        const val SOURCE = "GNAF"
        const val LOCALITY = "LOCALITY"
        const val LOCALITY_ALIAS = "LOCALITY_ALIAS"
        const val STREET_LOCALITY = "STREET_LOCALITY"
        const val ADDRESS_DETAIL = "ADDRESS_DETAIL"
        const val ADDRESS_DEFAULT_GEOCODE = "ADDRESS_DEFAULT_GEOCODE"
        const val FLAT_TYPE_AUT = "FLAT_TYPE_AUT"
        const val STREET_TYPE_AUT = "STREET_TYPE_AUT"
        const val STREET_SUFFIX_AUT = "STREET_SUFFIX_AUT"

        /** The staging table each of a state's files goes into (file name without the state's prefix). */
        private val TABLE_OF = mapOf(
            "${LOCALITY}_psv.psv" to "s_locality",
            "${LOCALITY_ALIAS}_psv.psv" to "s_locality_alias",
            "${STREET_LOCALITY}_psv.psv" to "s_street",
            "${ADDRESS_DETAIL}_psv.psv" to "s_address",
            "${ADDRESS_DEFAULT_GEOCODE}_psv.psv" to "s_geocode",
        )

        /** Share of progress for staging (reading the files); the joins take the rest. */
        private const val STAGE_SHARE = 0.7f
        private const val BATCH = 20_000

        private fun join(vararg parts: String?): String? = parts.filterNotNull().joinToString("").ifEmpty { null }


        /** A flat type as `:core` writes it: `UNIT` → `unit`, `APARTMENT` → `apt`, `SUITE` → `suite`. */
        fun unitType(name: String): String = when (val n = name.lowercase()) {
            "apartment" -> "apt"
            else -> n
        }
    }
}
