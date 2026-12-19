package app.calm.maps.data.index

import app.calm.maps.core.place.Categories
import app.calm.maps.core.search.StreetTypes
import app.calm.maps.core.search.Typos
import app.calm.maps.core.search.Vocabulary
import java.io.File

/**
 * Writes one index file (ADR 0006 decision 8): creates the tables, takes localities, streets, addresses and places,
 * keeps the word list for typo tolerance as it goes, and [finish]es with the indexes, the `term`/`term_del` tables
 * and the `meta` rows. Used by both builders: G-NAF ([GnafIndexBuilder]) and OpenStreetMap ([OsmIndexBuilder]).
 *
 * Callers wrap batches of rows in [SqlDb.transaction]; the writer doesn't, so a big load is one transaction per batch.
 */
class IndexWriter(val db: SqlDb) : AutoCloseable {
    private val wordCounts = HashMap<String, Int>()
    private val vocabulary = Vocabulary()
    private val opened = mutableListOf<SqlStatement>()

    private fun statement(sql: String): Lazy<SqlStatement> = lazy { db.prepare(sql).also { opened += it } }

    private val insertLocality by statement("INSERT INTO locality(id, name, aliases, state, postcode, lat, lon, source_id) VALUES(?,?,?,?,?,?,?,?)")
    private val insertStreet by statement(
        "INSERT INTO street(id, name, type, suffix, locality_id, postcode, lat, lon, cell, source, source_id) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
    )
    private val insertStreetFts by statement("INSERT INTO street_fts(docid, street, locality) VALUES(?,?,?)")
    private val insertAddress by statement(
        "INSERT INTO address(street_id, unit_type, unit, level, number_first, number_last, number_suffix, lot, lat, lon, cell, source, source_id) " +
            "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
    )
    private val insertPlace by statement(
        "INSERT INTO place(id, name, alt_names, brand, category, attributes, unit, house_number, street, locality, state, postcode, country, " +
            "lat, lon, cell, phone, website, hours, source, source_id) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
    )
    private val insertPlaceFts by statement("INSERT INTO place_fts(docid, name, brand, category, address) VALUES(?,?,?,?,?)")
    private val insertPlaceCat by statement("INSERT OR IGNORE INTO place_cat(category, cell, place_id) VALUES(?,?,?)")

    fun create() {
        db.exec("PRAGMA journal_mode=OFF")
        db.exec("PRAGMA synchronous=OFF")
        db.exec("PRAGMA page_size=4096")
        db.exec("PRAGMA cache_size=-32768")
        IndexSchema.CREATE.forEach(db::exec)
        IndexSchema.INDEXES.forEach(db::exec)
    }

    fun meta(key: String, value: String) {
        db.prepare("INSERT OR REPLACE INTO meta(key, value) VALUES(?,?)").use { it.run(key, value) }
    }

    fun locality(id: Long, name: String, aliases: List<String>, state: String?, postcode: String?, lat: Double?, lon: Double?, sourceId: String?) {
        insertLocality.run(id, name, aliases.joinToString("|").ifEmpty { null }, state, postcode, lat, lon, sourceId)
    }

    /**
     * One street in one locality. [name] is the display name without its type (`Smith`, `St Kilda`); [type] and
     * [suffix] are short forms (`st`, `n`); [extraWords] are other spellings to find it by (`street`, `north`).
     * [localityWords] is the locality's name and aliases, for full text.
     */
    fun street(
        id: Long, name: String, type: String?, suffix: String?, localityId: Long?, localityWords: String,
        postcode: String?, lat: Double, lon: Double, source: String, sourceId: String?, extraWords: String? = null,
    ) {
        insertStreet.run(id, name, type, suffix, localityId, postcode, lat, lon, IndexSchema.cellOf(lat, lon), source, sourceId)
        val streetText = IndexSchema.ftsText(name, type, type?.let(StreetTypes::fullName), suffix, extraWords)
        val localityText = IndexSchema.ftsText(localityWords)
        insertStreetFts.run(id, streetText, localityText)
        count(streetText)
        count(localityText)
    }

    fun address(
        streetId: Long, unitType: String?, unit: String?, level: String?, numberFirst: Int?, numberLast: Int?, numberSuffix: String?,
        lot: String?, lat: Double, lon: Double, source: String, sourceId: String?,
    ) {
        insertAddress.run(streetId, unitType, unit, level, numberFirst, numberLast, numberSuffix, lot, lat, lon, IndexSchema.cellOf(lat, lon), source, sourceId)
    }

    /** One place: its row, its full text (name, brand, category words, address words) and its category cell. */
    fun place(id: Long, p: IndexPlace) {
        val cell = IndexSchema.cellOf(p.lat, p.lon)
        insertPlace.run(
            id, p.name, p.altNames.joinToString("|").ifEmpty { null }, p.brand, p.category,
            p.attributes.entries.joinToString("|") { "${it.key}=${it.value}" }.ifEmpty { null },
            p.unit, p.houseNumber, p.street, p.locality, p.state, p.postcode, p.country,
            p.lat, p.lon, cell, p.phone, p.website, p.hours, p.source, p.sourceId,
        )
        val nameText = IndexSchema.ftsText(*(listOf(p.name) + p.altNames).toTypedArray())
        val brandText = IndexSchema.ftsText(p.brand, p.brand?.replace(Regex("[^\\p{L}\\p{N}]"), ""))
        val categoryText = p.category?.let(::categoryWords).orEmpty()
        val addressText = IndexSchema.ftsText(p.street, p.locality)
        insertPlaceFts.run(id, nameText, brandText, categoryText, addressText)
        count(nameText); count(brandText); count(categoryText); count(addressText)
        p.category?.let { insertPlaceCat.run(it, cell, id) }
    }

    /** Every word that names [category]: its key, display name, plain words and the Australian aliases (`servo`). */
    private fun categoryWords(category: String): String {
        val c = Categories[category]
        return IndexSchema.ftsText(
            category.replace('_', ' '), c?.displayName, *(c?.words.orEmpty().toTypedArray()), *vocabulary.wordsFor(category).toTypedArray(),
        )
    }

    private fun count(text: String) {
        if (text.isEmpty()) return
        for (w in text.split(' ')) if (w.isNotEmpty()) wordCounts.merge(w, 1, Int::plus)
    }

    /** The indexes, the word list and its one-letter deletions (ADR 0006 decision 4.4), and `ANALYZE`. */
    fun finish(meta: Map<String, String>) {
        db.transaction {
            db.prepare("INSERT INTO term(word, count) VALUES(?,?)").use { s -> wordCounts.forEach { (w, n) -> s.run(w, n) } }
            db.prepare("INSERT OR IGNORE INTO term_del(del, word) VALUES(?,?)").use { s ->
                wordCounts.keys.forEach { w -> if (Typos.allowedEdits(w) > 0) Typos.deletions(w).forEach { s.run(it, w) } }
            }
            (meta + ("schema" to IndexSchema.SCHEMA.toString())).forEach { (k, v) -> meta(k, v) }
        }
        db.exec("INSERT INTO street_fts(street_fts) VALUES('optimize')")
        db.exec("INSERT INTO place_fts(place_fts) VALUES('optimize')")
        db.exec("ANALYZE")
    }

    val words: Int get() = wordCounts.size

    override fun close() {
        opened.forEach { runCatching { it.close() } }
        opened.clear()
    }

    companion object {
        /** Builds into `<file>.part`, then renames over [file], so a reader never opens a half-built index. */
        fun <T> atomically(file: File, opener: SqlOpener, build: (IndexWriter) -> T): T {
            file.parentFile?.mkdirs()
            val part = File(file.path + ".part")
            part.delete()
            File(part.path + "-journal").delete()
            val result = opener.write(part).use { db ->
                IndexWriter(db).use { w ->
                    w.create()
                    build(w)
                }
            }
            if (file.exists() && !file.delete()) error("Can't replace $file")
            if (!part.renameTo(file)) error("Can't move $part to $file")
            return result
        }
    }
}

/** One place as the index stores it (ADR 0006 decision 8's `place` table). */
data class IndexPlace(
    val name: String?,
    val altNames: List<String> = emptyList(),
    val brand: String? = null,
    val category: String? = null,
    val attributes: Map<String, String> = emptyMap(),
    val unit: String? = null,
    val houseNumber: String? = null,
    val street: String? = null,
    val locality: String? = null,
    val state: String? = null,
    val postcode: String? = null,
    val country: String = "AU",
    val lat: Double,
    val lon: Double,
    val phone: String? = null,
    val website: String? = null,
    val hours: String? = null,
    val source: String,
    val sourceId: String?,
)
