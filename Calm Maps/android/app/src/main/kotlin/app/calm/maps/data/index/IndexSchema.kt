package app.calm.maps.data.index

import app.calm.maps.core.search.Normalise
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/**
 * The tables every index file has, `gnaf.sqlite` and each city's `search.sqlite` alike, so one query path reads them
 * all (ADR 0006 decision 8, ADR 0005 decision 1). Full text is FTS4 on Android's built-in SQLite, contentless
 * (`content=""`: the text lives in the ordinary tables, the FTS table only finds row ids), `tokenize=simple` over
 * text already normalised by `:core`'s [Normalise], with prefix indexes for fast typing.
 *
 * Bump [SCHEMA] whenever a table or the normalisation changes: the download job rebuilds older files.
 */
object IndexSchema {
    const val SCHEMA = 1

    /** Grid cells are zoom-14 Web-Mercator tiles (about 1.9 km across in Melbourne), numbered `x * 2^14 + y`. */
    const val CELL_ZOOM = 14
    private const val CELL_SIDE = 1 shl CELL_ZOOM

    val CREATE: List<String> = listOf(
        "CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)",
        "CREATE TABLE locality(id INTEGER PRIMARY KEY, name TEXT NOT NULL, aliases TEXT, state TEXT, postcode TEXT, lat REAL, lon REAL, source_id TEXT)",
        "CREATE TABLE street(id INTEGER PRIMARY KEY, name TEXT NOT NULL, type TEXT, suffix TEXT, locality_id INTEGER, postcode TEXT, " +
            "lat REAL, lon REAL, cell INTEGER, source TEXT NOT NULL, source_id TEXT)",
        "CREATE VIRTUAL TABLE street_fts USING fts4(content=\"\", street, locality, prefix=\"1,2,3\", tokenize=simple)",
        "CREATE TABLE address(id INTEGER PRIMARY KEY, street_id INTEGER NOT NULL, unit_type TEXT, unit TEXT, level TEXT, " +
            "number_first INTEGER, number_last INTEGER, number_suffix TEXT, lot TEXT, lat REAL NOT NULL, lon REAL NOT NULL, " +
            "cell INTEGER NOT NULL, source TEXT NOT NULL, source_id TEXT)",
        "CREATE TABLE place(id INTEGER PRIMARY KEY, name TEXT, alt_names TEXT, brand TEXT, category TEXT, attributes TEXT, " +
            "unit TEXT, house_number TEXT, street TEXT, locality TEXT, state TEXT, postcode TEXT, country TEXT, " +
            "lat REAL NOT NULL, lon REAL NOT NULL, cell INTEGER NOT NULL, phone TEXT, website TEXT, hours TEXT, source TEXT NOT NULL, source_id TEXT)",
        "CREATE VIRTUAL TABLE place_fts USING fts4(content=\"\", name, brand, category, address, prefix=\"1,2,3\", tokenize=simple)",
        "CREATE TABLE place_cat(category TEXT NOT NULL, cell INTEGER NOT NULL, place_id INTEGER NOT NULL, PRIMARY KEY(category, cell, place_id)) WITHOUT ROWID",
        "CREATE TABLE term(word TEXT PRIMARY KEY, count INTEGER NOT NULL) WITHOUT ROWID",
        "CREATE TABLE term_del(del TEXT NOT NULL, word TEXT NOT NULL, PRIMARY KEY(del, word)) WITHOUT ROWID",
        // Named roads cut into suburbs, for placing street-and-suburb camera sites (ADR 0008 point 3). Keys are `:core`'s
        // SiteNames; geometry is one or more polyline6 lines separated by spaces; the box is in millionths of a degree.
        // Keyed by suburb then street without a rowid, so the lookup needs no second index. Only city files fill it.
        "CREATE TABLE street_line(suburb_norm TEXT NOT NULL, street_norm TEXT NOT NULL, state TEXT, geometry TEXT NOT NULL, " +
            "south INTEGER, west INTEGER, north INTEGER, east INTEGER, PRIMARY KEY(suburb_norm, street_norm)) WITHOUT ROWID",
    )

    /**
     * Made with the tables, before any rows: Android's SQLite keeps temporary files in memory, so building an index
     * over millions of rows afterwards would sort them all in RAM; growing it row by row stays on disk.
     */
    val INDEXES: List<String> = listOf(
        "CREATE INDEX IF NOT EXISTS street_source ON street(source_id)",
        "CREATE INDEX IF NOT EXISTS address_street ON address(street_id, number_first)",
        "CREATE INDEX IF NOT EXISTS address_cell ON address(cell)",
        "CREATE INDEX IF NOT EXISTS locality_name ON locality(name COLLATE NOCASE)",
    )

    /**
     * The `meta` key a file with street lines carries. `street_line` came without a [SCHEMA] bump (search doesn't read
     * it, and a bump would hide older cities from search until rebuilt), so a file without this key predates it.
     */
    const val STREET_LINES_META = "street_lines"

    fun cellOf(lat: Double, lon: Double): Long {
        val x = floor((lon + 180.0) / 360.0 * CELL_SIDE).toLong().coerceIn(0, CELL_SIDE - 1L)
        val r = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        val y = floor((1.0 - ln(tan(r) + 1.0 / cos(r)) / PI) / 2.0 * CELL_SIDE).toLong().coerceIn(0, CELL_SIDE - 1L)
        return x * CELL_SIDE + y
    }

    /** Every cell in the square ring [ring] steps out from the cell holding ([lat], [lon]); ring 0 is that cell. */
    fun ring(lat: Double, lon: Double, ring: Int): List<Long> {
        val centre = cellOf(lat, lon)
        val cx = centre / CELL_SIDE
        val cy = centre % CELL_SIDE
        if (ring == 0) return listOf(centre)
        val out = ArrayList<Long>(8 * ring)
        for (dx in -ring..ring) for (dy in -ring..ring) {
            if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != ring) continue
            val x = cx + dx
            val y = cy + dy
            if (x in 0 until CELL_SIDE && y in 0 until CELL_SIDE) out += x * CELL_SIDE + y
        }
        return out
    }

    /** Roughly how many metres one cell spans at [lat]. */
    fun cellMetres(lat: Double): Double = 40_075_016.686 * cos(Math.toRadians(lat)) / CELL_SIDE

    /**
     * Index text: [Normalise.text], plus the canonical form of words that mean the same (`mount` also gives `mt`,
     * `north` gives `n`, `saint` gives `st`), so a query typed either way finds the row once it is canonicalised too.
     */
    fun ftsText(vararg parts: String?): String {
        val words = LinkedHashSet<String>()
        for (part in parts) {
            if (part.isNullOrBlank()) continue
            for (w in Normalise.words(part)) {
                words += w
                words += Normalise.canonicalWord(w)
            }
        }
        return words.joinToString(" ")
    }
}
