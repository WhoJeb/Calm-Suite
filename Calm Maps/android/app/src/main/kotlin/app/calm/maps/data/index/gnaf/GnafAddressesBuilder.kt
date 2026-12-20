package app.calm.maps.data.index.gnaf

import app.calm.maps.data.index.SqlOpener
import app.calm.maps.data.index.runReporting
import app.calm.maps.data.offline.CityBuildJob
import app.calm.maps.data.offline.CityPart
import app.calm.maps.data.offline.CityPartBuilder
import app.calm.maps.data.offline.PartResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** One G-NAF release on data.gov.au: its zip (GDA2020, pipe-separated) and its month, `2026-11`. */
data class GnafRelease(val zipUrl: String, val version: String)

/**
 * G-NAF addresses built on the phone from the national zip (ADR 0005 decision 5). If data.gov.au answers range
 * requests (it did on 2026-12-19), only one state's files are read out of the zip, about 250 MB of 1.7 GB for
 * Victoria; otherwise the whole zip is streamed once and the other states skipped.
 *
 * Two uses:
 * - **A city download's ADDRESSES part** ([build]): a city in an Australian state other than the home state carries
 *   that state's addresses inside its box, as `gnaf.sqlite` in its folder. A city in the home state (its addresses
 *   are already on the phone) or outside Australia (OSM `addr:*` in its `search.sqlite` serve instead) gets nothing,
 *   reported as an empty part.
 * - **The home state's file** ([buildState]): all of one state, `addresses/<state>/gnaf.sqlite`.
 */
class GnafAddressesBuilder(
    private val opener: SqlOpener,
    /** The state whose addresses are kept on the phone on their own ([app.calm.maps.data.index.HomeAddresses]), or null. */
    private val homeState: () -> String?,
    private val findRelease: suspend () -> GnafRelease = ::latestRelease,
) : CityPartBuilder {
    override val part: CityPart = CityPart.ADDRESSES
    override val isAvailable: Boolean = true

    override suspend fun build(job: CityBuildJob): PartResult {
        val centre = job.area.center
        val state = GnafStates.at(centre.lat, centre.lng)
        if (state == null || state == homeState()) return PartResult(0, null)
        val out = File(job.folder, FILE_NAME)
        val work = File(job.folder, "gnaf-work")
        val release = findRelease()
        keepingWorkForResume(work) {
            job.runReporting { report -> buildFile(state, Bbox.of(job.area), job.cityId, release, out, work, report) }
        }
        return PartResult(out.length(), release.version)
    }

    /**
     * All of [state]'s addresses into [out] (`addresses/<state>/gnaf.sqlite`), using [work] for the staging file.
     * [progress] gets thousandths; the build stops (with a cancellation) once [isStopped] turns true. The old file,
     * if any, keeps working until the new one replaces it. Stopped or cut off, [work] is kept and the next call carries
     * on from it ([GnafIndexBuilder.build]).
     */
    suspend fun buildState(
        state: String,
        out: File,
        work: File,
        progress: suspend (done: Long, total: Long) -> Unit,
        isStopped: () -> Boolean = { false },
    ): PartResult {
        val release = findRelease()
        withContext(Dispatchers.IO) {
            keepingWorkForResume(work) {
                runReporting(progress, isStopped) { report -> buildFile(state, null, state, release, out, work, report) }
            }
        }
        return PartResult(out.length(), release.version)
    }

    /**
     * Runs [block], then deletes [work] if it finished or failed for good. A stop (cancellation) or a dropped connection
     * ([IOException]) keeps it: the downloaded entries and the staging file are where the next run carries on.
     */
    private suspend fun <T> keepingWorkForResume(work: File, block: suspend () -> T): T {
        val result = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            work.deleteRecursively()
            throw e
        }
        work.deleteRecursively()
        return result
    }

    /** The newest release data.gov.au lists (or the one known to this build when it can't be asked). */
    suspend fun newestRelease(): GnafRelease = findRelease()

    private fun buildFile(state: String, bbox: Bbox?, area: String, release: GnafRelease, out: File, work: File, progress: (Float) -> Unit) {
        work.mkdirs()
        val builder = GnafIndexBuilder(state, opener, work, bbox)
        val meta = mapOf("gnaf_release" to release.version, "gnaf_url" to release.zipUrl, "credit" to CREDIT, "area" to area) +
            (bbox?.let { mapOf("bbox" to "${it.south},${it.west},${it.north},${it.east}") } ?: emptyMap())
        val ranged = HttpRanges.probe(release.zipUrl, USER_AGENT)
        if (ranged != null) {
            val zip = RangedZip(ranged)
            val expected = zip.entries.filter { builder.wants(it.name) }.sumOf { it.size }
            // Each entry is saved to disk first (resuming byte by byte), then staged from there. While bytes arrive the
            // last progress is reported again, which is where a stopped job stops.
            var last = 0f
            val tracked: (Float) -> Unit = { f -> last = f; progress(f) }
            val raw = File(work, "entries")
            // Saved entries belong to one zip: another release (same file names) starts the folder over.
            val source = File(raw, "source")
            val id = "${release.zipUrl} ${ranged.length}"
            if (runCatching { source.readText() }.getOrNull() != id) {
                raw.deleteRecursively()
                raw.mkdirs()
                source.writeText(id)
            }
            builder.build(out, meta, expected, tracked) { wanted, use ->
                ZipWalk.rangedViaDisk(zip, raw, wanted, checkStopped = { progress(last) }, use = use)
            }
        } else {
            // The host doesn't answer ranges: the whole zip is streamed, so a stop means reading it again, but the
            // state's files already staged are skipped.
            val c = URL(release.zipUrl).openConnection() as HttpURLConnection
            c.setRequestProperty("User-Agent", USER_AGENT)
            c.connectTimeout = 30_000
            c.readTimeout = 60_000
            try {
                builder.build(out, meta, STREAMED_ESTIMATE, progress) { wanted, use -> ZipWalk.streamed(c.inputStream, wanted, use) }
            } finally {
                c.disconnect()
            }
        }
    }

    companion object {
        /** The addresses file, in `addresses/<state>/` or a city download's folder. */
        const val FILE_NAME = "gnaf.sqlite"
        const val USER_AGENT = "CalmMaps/0.1 (Android)"

        /** The licence's attribution, shown in the app's credits and written into each file's `meta`. */
        const val CREDIT = "Incorporates or developed using G-NAF © Geoscape Australia licensed by the Commonwealth of Australia " +
            "under the Open Geo-coded National Address File (G-NAF) End User Licence Agreement."

        /** data.gov.au's catalogue entry for G-NAF (CKAN). */
        const val PACKAGE_URL = "https://data.gov.au/data/api/3/action/package_show?id=geocoded-national-address-file-g-naf"

        /** The release current on 2026-12-19, used if the catalogue can't be read. */
        val FALLBACK = GnafRelease(
            "https://data.gov.au/data/dataset/19432f89-dc3a-4ef3-b943-5326ef1dbecc/resource/f489b44e-2ed5-4937-81e2-7d6808f9ac80/" +
                "download/g-naf_nov26_allstates_gda2020_psv_121.zip",
            "2026-11",
        )

        /**
         * Roughly what Victoria's wanted files add up to unzipped, for progress when streaming the whole zip. Other states
         * differ, so there progress is only rough.
         */
        private const val STREAMED_ESTIMATE = 900_000_000L

        private val MONTHS = listOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")

        /**
         * The newest GDA2020 pipe-separated zip in data.gov.au's catalogue answer, by its name (`NOV 2026 - Geoscape
         * G-NAF - GDA2020`), or null when none is there.
         */
        fun releaseFrom(catalogue: String): GnafRelease? {
            val root = runCatching { Json.parseToJsonElement(catalogue).jsonObject }.getOrNull() ?: return null
            val resources = (root["result"] as? JsonObject)?.get("resources")?.jsonArray ?: return null
            return resources.mapNotNull { r ->
                val o = r.jsonObject
                val name = o["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val url = o["url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                if (!name.contains("GDA2020", ignoreCase = true) || !url.endsWith(".zip", ignoreCase = true)) return@mapNotNull null
                val m = Regex("([A-Za-z]{3})[A-Za-z]*\\s+(\\d{4})").find(name) ?: return@mapNotNull null
                val month = MONTHS.indexOf(m.groupValues[1].uppercase()) + 1
                if (month == 0) return@mapNotNull null
                GnafRelease(url, "%s-%02d".format(m.groupValues[2], month))
            }.maxByOrNull { it.version }
        }

        suspend fun latestRelease(): GnafRelease = withContext(Dispatchers.IO) {
            runCatching {
                val c = URL(PACKAGE_URL).openConnection() as HttpURLConnection
                c.setRequestProperty("User-Agent", USER_AGENT)
                c.connectTimeout = 15_000
                c.readTimeout = 15_000
                try {
                    releaseFrom(c.inputStream.readAllText())
                } finally {
                    c.disconnect()
                }
            }.getOrNull() ?: FALLBACK
        }
    }
}
