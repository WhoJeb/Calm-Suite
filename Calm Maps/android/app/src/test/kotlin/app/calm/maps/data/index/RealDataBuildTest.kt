package app.calm.maps.data.index

import app.calm.maps.core.driving.UnmatchedReason
import app.calm.maps.core.driving.VicCameraReader
import app.calm.maps.core.driving.matchStreetSites
import app.calm.maps.core.geo.LatLng
import app.calm.maps.data.driving.StreetLineFiles
import app.calm.maps.core.search.Search
import app.calm.maps.data.index.gnaf.FileRanges
import app.calm.maps.data.index.gnaf.GnafIndexBuilder
import app.calm.maps.data.index.gnaf.RangedZip
import app.calm.maps.data.index.gnaf.ZipWalk
import app.calm.maps.data.index.osm.OsmIndexBuilder
import app.calm.maps.data.index.osm.OsmNode
import app.calm.maps.data.index.osm.OsmWay
import app.calm.maps.data.index.osm.PbfReader
import app.calm.maps.data.index.osm.PbfWriter
import app.calm.maps.data.index.gnaf.Bbox
import app.calm.maps.data.search.OnPhoneIndexSource
import app.calm.maps.data.search.PlaceSearch
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong

/**
 * Full builds from real downloads, timed on the Mac to judge them for the phone. Skipped unless the files are named:
 *
 * - `GNAF_ZIP=/path/g-naf_…_gda2020_psv.zip` builds all of Victoria's addresses (`GNAF_OUT` keeps the result);
 * - `OSM_PBF=/path/Melbourne.osm.pbf` builds Melbourne's places (`OSM_OUT` keeps it);
 * - with `OSM_PBF`, `OSM_SAMPLE_OUT=/path/x.osm.pbf` also cuts the small Fitzroy sample used by [OsmIndexTest].
 *
 * Each prints wall time, peak Java heap and peak process memory (RSS, which includes SQLite's own memory), the output
 * size, and how long typical searches take on the result.
 */
class RealDataBuildTest {
    private val now = Instant.parse("2026-12-19T00:00:00Z")
    private val fitzroy = LatLng(-37.7995, 144.9780)

    @Test
    fun victoriasGnaf() {
        val zipPath = System.getenv("GNAF_ZIP")
        assumeTrue("GNAF_ZIP not set", zipPath != null)
        val work = File(System.getenv("GNAF_WORK") ?: System.getProperty("java.io.tmpdir"), "gnaf-build").apply { mkdirs() }
        val out = File(System.getenv("GNAF_OUT") ?: File(work, "gnaf.sqlite").path)
        val zip = RangedZip(FileRanges(File(zipPath!!)))
        val builder = GnafIndexBuilder("VIC", JdbcSql, work)
        val wanted = zip.entries.filter { builder.wants(it.name) }
        println("G-NAF: reading ${wanted.size} entries, ${wanted.sumOf { it.compressedSize } / 1_000_000} MB compressed of ${File(zipPath).length() / 1_000_000} MB")
        val stats = measure("G-NAF VIC") {
            var last = -1
            builder.build(out, mapOf("gnaf_release" to "2026-11"), wanted.sumOf { it.size }, { p ->
                val pct = (p * 100).toInt()
                if (pct / 10 != last / 10) { println("  ${pct}% at ${elapsed()} s"); last = pct }
            }) { w, use -> ZipWalk.ranged(zip, w, use) }
        }
        println("G-NAF VIC: $stats, ${out.length() / 1_000_000} MB")
        timeSearches(out, listOf("12 smith st fitzroy", "12 smith st collingwood", "3/12 smith st", "12 smth st fitzroy", "1 collins st melbourne", "45 st kilda rd st kilda", "smith st", "12 smith st"))
    }

    @Test
    fun melbournesPlaces() {
        val pbf = System.getenv("OSM_PBF")
        assumeTrue("OSM_PBF not set", pbf != null)
        val file = File(pbf!!)
        System.getenv("OSM_SAMPLE_OUT")?.let { cutSample(file, File(it)) }
        val out = File(System.getenv("OSM_OUT") ?: File(System.getProperty("java.io.tmpdir"), "melbourne-search.sqlite").path)
        val stats = measure("OSM Melbourne") {
            OsmIndexBuilder(JdbcSql, Bbox(-38.6, 144.3, -37.4, 145.6)).build(out, file.length(), mapOf("name" to "Melbourne"), {}) { file.inputStream() }
        }
        println("OSM Melbourne: $stats, ${out.length() / 1_000_000} MB")
        streetLineReport(out)
        timeSearches(out, listOf("servo", "bottle-o", "chemist", "maccas", "bunnings", "cafe", "servo fitzroy", "woolies", "pharmacy"))
    }

    /**
     * What the street lines add to a city file (its size with the table emptied and vacuumed, against as built), and
     * how many of Victoria's real mobile camera sites (the December 2026 list in test resources) they place.
     */
    private fun streetLineReport(file: File) {
        // Both copies vacuumed, so only the table's own pages differ.
        val with = File(file.path + ".lines")
        val without = File(file.path + ".no-lines")
        file.copyTo(with, overwrite = true)
        file.copyTo(without, overwrite = true)
        JdbcSql.write(with).use { db -> db.exec("VACUUM") }
        JdbcSql.write(without).use { db ->
            db.exec("DELETE FROM street_line")
            db.exec("VACUUM")
        }
        val rows = JdbcSql.read(file).use { db -> db.firstLong("SELECT COUNT(*) FROM street_line") }
        val suburbs = JdbcSql.read(file).use { db -> db.firstLong("SELECT COUNT(DISTINCT suburb_norm) FROM street_line") }
        println("Street lines: $rows rows in $suburbs suburbs, adding ${(with.length() - without.length()) / 1_000} kB (${with.length() / 1_000} kB with, ${without.length() / 1_000} kB without, both vacuumed)")
        with.delete()
        without.delete()

        val vic = VicCameraReader.readMobileSites(
            requireNotNull(javaClass.getResourceAsStream("/driving/vic-mobile-camera-locations-december-2026.xlsx")).readBytes(), now,
        )
        val t0 = System.nanoTime()
        val m = StreetLineFiles(listOf(file), JdbcSql).use { matchStreetSites(vic, it) }
        val ms = (System.nanoTime() - t0) / 1_000_000
        val inArea = m.shownCount + m.notFoundCount
        println(
            "VIC mobile sites: ${vic.size} in the list; ${m.shownCount} shown, ${m.notFoundCount} in a downloaded suburb but not found, " +
                "${m.needDownloadCount} outside the download. Of the ${inArea} in downloaded suburbs, " +
                "${"%.1f".format(100.0 * m.shownCount / inArea.coerceAtLeast(1))}% placed. Matching took $ms ms.",
        )
        m.unmatched.filter { it.reason == UnmatchedReason.NO_SUCH_STREET }.forEach { println("  not found: ${it.alert.label}") }
    }

    /** `INDEX_FILE=/path/x.sqlite INDEX_QUERIES="q1;q2"`: the index's own candidates and the ranked results, no build. */
    @Test
    fun searchesOnABuiltFile() {
        val path = System.getenv("INDEX_FILE")
        assumeTrue("INDEX_FILE not set", path != null)
        val queries = System.getenv("INDEX_QUERIES")?.split(';').orEmpty()
        IndexFile(JdbcSql.read(File(path!!))).use { index ->
            for (q in queries) {
                val candidates = index.find(Search().parse(q), fitzroy)
                println("  \"$q\" candidates: " + candidates.take(12).joinToString(" | ") { c ->
                    val a = c.place.address
                    "${a.unit?.let { "$it/" }.orEmpty()}${a.houseNumber ?: ""} ${a.street} ${a.locality}" + if (c.nearestListed != null) " (closest)" else ""
                })
            }
        }
        timeSearches(File(path), queries)
    }

    /** Fitzroy and Collingwood, Brunswick St to Hoddle St: every place, the suburb nodes, and the kept ways' nodes. */
    private fun cutSample(from: File, to: File) {
        val box = Bbox(-37.8075, 144.9750, -37.7975, 144.9900)
        val places = ArrayList<OsmNode>()
        val ways = ArrayList<OsmWay>()
        var stamp: Long? = null
        PbfReader(wantNodes = false).read(from.inputStream(), onHeader = { stamp = it.replicationTimestamp }, onWay = { w -> if (OsmIndexBuilder.category(w.tags) != null) ways += w })
        val need = ways.flatMap { it.refs.toList() }.toSet()
        val coords = HashMap<Long, OsmNode>()
        PbfReader(wantWays = false).read(
            from.inputStream(),
            onNode = { n ->
                val keep = (OsmIndexBuilder.category(n.tags) != null || n.tags["place"] == "suburb") && box.contains(n.lat, n.lon)
                if (keep) places += n
            },
            onCoord = { id, lat, lon -> if (id in need) coords[id] = OsmNode(id, lat, lon, emptyMap()) },
        )
        val keptWays = ways.filter { w ->
            val pts = w.refs.toList().mapNotNull { coords[it] }
            pts.isNotEmpty() && box.contains(pts.map { it.lat }.average(), pts.map { it.lon }.average())
        }
        val wayNodes = keptWays.flatMap { it.refs.toList() }.toSet().mapNotNull { coords[it] }
        val suburbs = PbfReaderSuburbs.near(from, setOf("Fitzroy", "Collingwood", "Abbotsford", "Carlton", "Fitzroy North"))
        to.outputStream().use { PbfWriter.write(it, (places + wayNodes + suburbs).distinctBy { it.id }, keptWays, timestamp = stamp) }
        println("Sample: ${places.size} place nodes, ${keptWays.size} ways, ${to.length()} bytes")
    }

    private object PbfReaderSuburbs {
        fun near(file: File, names: Set<String>): List<OsmNode> {
            val out = ArrayList<OsmNode>()
            PbfReader(wantWays = false).read(file.inputStream(), onNode = { n -> if (n.tags["place"] == "suburb" && n.tags["name"] in names) out += n })
            return out
        }
    }

    private fun timeSearches(file: File, queries: List<String>) = runBlocking {
        val engine = PlaceSearch(Search(), OnPhoneIndexSource({ listOf(file) }, JdbcSql))
        engine.search("warm up", fitzroy, now)
        for (q in queries) {
            val t0 = System.nanoTime()
            val results = engine.search(q, fitzroy, now).results
            val ms = (System.nanoTime() - t0) / 1_000_000.0
            val top = results.take(3).joinToString(" | ") { r ->
                val a = r.place.address
                listOfNotNull(r.place.name, listOfNotNull(a.unit?.let { "$it/" }.orEmpty() + (a.houseNumber ?: ""), a.street, a.locality, a.postcode).joinToString(" ").trim())
                    .joinToString(", ") + if (r.nearestListed != null) " (closest house)" else ""
            }
            println("  \"$q\": ${"%.1f".format(ms)} ms, ${results.size} results: $top")
        }
    }

    private var started = 0L
    private fun elapsed() = (System.nanoTime() - started) / 1_000_000_000

    /** Runs [block], sampling Java heap and process RSS every 100 ms. */
    private fun <T> measure(label: String, block: () -> T): String {
        val peakHeap = AtomicLong()
        val peakRss = AtomicLong()
        // ProcessHandle isn't in android.jar's API, but the test JVM (17) has it.
        val handle = Class.forName("java.lang.ProcessHandle")
        val pid = handle.getMethod("pid").invoke(handle.getMethod("current").invoke(null)) as Long
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val sampler = Thread {
            val rt = Runtime.getRuntime()
            while (running.get()) {
                peakHeap.accumulateAndGet(rt.totalMemory() - rt.freeMemory(), ::maxOf)
                runCatching {
                    val p = ProcessBuilder("ps", "-o", "rss=", "-p", pid.toString()).start()
                    p.inputStream.bufferedReader().readText().trim().toLongOrNull()?.let { kb -> peakRss.accumulateAndGet(kb * 1024, ::maxOf) }
                    p.waitFor()
                }
                Thread.sleep(100)
            }
        }.apply { isDaemon = true; start() }
        started = System.nanoTime()
        val result = block()
        val seconds = (System.nanoTime() - started) / 1e9
        running.set(false)
        sampler.join()
        return "$label: ${"%.1f".format(seconds)} s, peak heap ${peakHeap.get() / 1_000_000} MB, peak RSS ${peakRss.get() / 1_000_000} MB, " +
            "max heap ${Runtime.getRuntime().maxMemory() / 1_000_000} MB; $result"
    }
}
