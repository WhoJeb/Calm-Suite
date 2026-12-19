package app.calm.maps.data.index.osm

import app.calm.maps.data.index.SqlOpener
import app.calm.maps.data.index.gnaf.Bbox
import app.calm.maps.data.index.gnaf.GnafStates
import app.calm.maps.data.index.runReporting
import app.calm.maps.data.offline.CityBuildJob
import app.calm.maps.data.offline.CityPart
import app.calm.maps.data.offline.CityPartBuilder
import app.calm.maps.data.offline.OfflineFiles
import app.calm.maps.data.offline.PartResult
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneOffset

/**
 * A city download's SEARCH part (ADR 0005 decisions 1–3): downloads the city's OpenStreetMap extract into the job's
 * folder (resuming with `Range` if cut off, also across the job's retries), builds `search.sqlite` beside it with
 * [OsmIndexBuilder], then deletes the raw file. Overture places are not read yet (GeoParquet on Android is still to
 * choose).
 *
 * [extractUrl] says where a city's extract is: BBBike's ready-cut city when there is one ([bbbikeUrl]), else a
 * Geofabrik region (which would need cutting to the area as it streams; not done yet). Outside Australia the extract's
 * `addr:*` addresses go in too, since there is no G-NAF there.
 */
class OsmSearchBuilder(
    private val opener: SqlOpener,
    private val extractUrl: (cityName: String) -> String = ::bbbikeUrl,
    private val download: (url: String, to: File, progress: (Float) -> Unit) -> Unit = ::downloadResuming,
) : CityPartBuilder {
    override val part: CityPart = CityPart.SEARCH
    override val isAvailable: Boolean = true

    override suspend fun build(job: CityBuildJob): PartResult {
        job.folder.mkdirs()
        val url = extractUrl(job.name)
        val raw = File(job.folder, RAW_FILE)
        val out = File(job.folder, OfflineFiles.SEARCH_FILE)
        val centre = job.area.center
        // Outside Australia a place's country comes from its `addr:country`; "ZZ" (unknown) when it has none.
        val country = if (GnafStates.at(centre.lat, centre.lng) != null) "AU" else "ZZ"
        val stats = job.runReporting { report ->
            download(url, raw) { report(DOWNLOAD_SHARE * it) }
            OsmIndexBuilder(opener, Bbox.of(job.area), country, gnafFiles = homeAddressFiles(job.folder)).build(
                out, raw.length(),
                mapOf("osm_url" to url, "credit" to OsmIndexBuilder.CREDIT, "area" to job.cityId, "name" to job.name),
                { report(DOWNLOAD_SHARE + (1 - DOWNLOAD_SHARE) * it) },
            ) { raw.inputStream() }
        }
        val version = (stats.timestamp?.let { Instant.ofEpochSecond(it) } ?: Instant.ofEpochMilli(raw.lastModified()))
            .atZone(ZoneOffset.UTC).toLocalDate().toString()
        raw.delete()
        return PartResult(out.length(), version)
    }

    companion object {
        /** The raw extract while it downloads and is read, in the job's folder. */
        const val RAW_FILE = "osm-extract.osm.pbf"
        const val USER_AGENT = "CalmMaps/0.1 (Android)"
        private const val DOWNLOAD_SHARE = 0.3f

        /**
         * The home state's `addresses/<state>/gnaf.sqlite`, beside `cities/` (ADR 0005 decision 1), found from the
         * job's `cities/<id>.building/` folder; their street points name suburbs where OSM has no boundaries.
         */
        fun homeAddressFiles(jobFolder: File): List<File> {
            val root = jobFolder.absoluteFile.parentFile?.parentFile ?: return emptyList()
            return File(root, "addresses").listFiles()?.map { File(it, "gnaf.sqlite") }?.filter { it.isFile }.orEmpty()
        }

        /** BBBike's ready-cut city extract: `Melbourne` → `…/osm/bbbike/Melbourne/Melbourne.osm.pbf`. */
        fun bbbikeUrl(cityName: String): String {
            val name = cityName.replace(" ", "")
            return "https://download.bbbike.org/osm/bbbike/$name/$name.osm.pbf"
        }

        /**
         * Downloads [url] to [to], carrying on from a partial file (`<to>.part`) with a `Range` request when the host
         * allows it, also across job runs. The partial file's validator (the server's `ETag`, else `Last-Modified`) is
         * kept beside it (`<to>.part.validator`) and sent as `If-Range`, so a file that changed on the server since
         * (BBBike's weekly extract) is fetched again from the start instead of being glued onto the old one.
         *
         * Returns true when [to] is complete, false when [shouldStop] stopped it part-way (the partial file is kept). A
         * dropped connection is retried a few times, then thrown as an [IOException].
         */
        fun downloadResuming(url: String, to: File, progress: (Float) -> Unit, shouldStop: () -> Boolean = { false }): Boolean {
            val part = File(to.path + ".part")
            val validatorFile = File(to.path + ".part.validator")
            if (to.isFile && to.length() > 0) return true
            var attempt = 0
            while (true) {
                try {
                    val validator = validatorFile.takeIf { it.isFile }?.readText()?.takeIf { it.isNotBlank() }
                    val have = if (part.exists() && validator != null) part.length() else 0L
                    val c = URL(url).openConnection() as HttpURLConnection
                    c.connectTimeout = 30_000
                    c.readTimeout = 60_000
                    c.setRequestProperty("User-Agent", USER_AGENT)
                    if (have > 0) {
                        c.setRequestProperty("Range", "bytes=$have-")
                        c.setRequestProperty("If-Range", validator)
                    }
                    try {
                        val code = c.responseCode
                        val append = have > 0 && code == HttpURLConnection.HTTP_PARTIAL
                        if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) throw IOException("Extract download answered $code")
                        // A fresh start (no partial file, a changed file, or a host that ignores ranges): remember what
                        // this copy is, so a later run can ask for the rest of the same one.
                        if (!append) validatorFile.writeText(c.getHeaderField("ETag") ?: c.getHeaderField("Last-Modified") ?: "")
                        val total = (if (append) have else 0L) + c.contentLengthLong.coerceAtLeast(0)
                        var done = if (append) have else 0L
                        c.inputStream.use { input ->
                            FileOutputStream(part, append).use { output ->
                                val buf = ByteArray(1 shl 16)
                                while (true) {
                                    if (shouldStop()) return false
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    output.write(buf, 0, n)
                                    done += n
                                    if (total > 0) progress((done.toFloat() / total).coerceAtMost(1f))
                                }
                            }
                        }
                        if (total > 0 && done < total) throw IOException("Extract download ended early at $done of $total bytes")
                    } finally {
                        c.disconnect()
                    }
                    if (!part.renameTo(to)) throw IOException("Can't move $part")
                    validatorFile.delete()
                    return true
                } catch (e: IOException) {
                    if (++attempt > 5) throw e
                    Thread.sleep(2_000L * attempt)
                }
            }
        }
    }
}
