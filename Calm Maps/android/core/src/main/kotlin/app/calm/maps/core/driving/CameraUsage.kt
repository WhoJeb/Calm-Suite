package app.calm.maps.core.driving

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.time.DateTimeException
import java.time.LocalDate

/**
 * The days a mobile camera was actually used at each published location code (GLOSSARY "Mobile camera hotspot"):
 * only codes and dates, nothing about the vehicles or notices they came from. Days are kept sorted and distinct.
 */
class MobileCameraUsage private constructor(private val days: Map<String, IntArray>) {
    /** Every code used at least once. */
    val codes: Set<String> get() = days.keys

    /** The newest day in the data: how fresh it is. */
    val latestDay: LocalDate? = days.values.maxOfOrNull { it.last() }?.let { LocalDate.ofEpochDay(it.toLong()) }

    fun daysAt(code: String): List<LocalDate> = days[code]?.map { LocalDate.ofEpochDay(it.toLong()) }.orEmpty()

    /** How many distinct days the codes in [codes] were used between [from] and [to], both included. */
    fun daysUsed(codes: Collection<String>, from: LocalDate, to: LocalDate): Int {
        val lo = from.toEpochDay().toInt()
        val hi = to.toEpochDay().toInt()
        val single = codes.singleOrNull()
        if (single != null) return days[single]?.count { it in lo..hi } ?: 0
        val seen = HashSet<Int>()
        for (code in codes) days[code]?.forEach { if (it in lo..hi) seen += it }
        return seen.size
    }

    /**
     * A small cache file: a header, then per code its name, how many days, and the days as gaps from the one before.
     * A year of SA's mobile cameras is a few tens of kilobytes.
     */
    fun encode(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(MAGIC)
        writeVarint(out, days.size)
        for ((code, list) in days.toSortedMap()) {
            val name = code.toByteArray(Charsets.UTF_8)
            writeVarint(out, name.size)
            out.write(name)
            writeVarint(out, list.size)
            var previous = 0
            for (d in list) {
                writeVarint(out, d - previous)
                previous = d
            }
        }
        return out.toByteArray()
    }

    companion object {
        private val MAGIC = "CMU1".toByteArray(Charsets.US_ASCII)

        val NONE = MobileCameraUsage(emptyMap())

        fun of(days: Map<String, Collection<LocalDate>>): MobileCameraUsage = MobileCameraUsage(
            days.mapValues { (_, d) -> d.map { it.toEpochDay().toInt() }.distinct().sorted().toIntArray() }.filterValues { it.isNotEmpty() },
        )

        /** Several files' usage (one per financial year) as one. */
        fun merge(parts: List<MobileCameraUsage>): MobileCameraUsage {
            if (parts.size == 1) return parts.single()
            val all = HashMap<String, java.util.TreeSet<Int>>()
            for (part in parts) for ((code, list) in part.days) all.getOrPut(code) { java.util.TreeSet() }.addAll(list.asIterable())
            return MobileCameraUsage(all.mapValues { it.value.toIntArray() })
        }

        /** Reads [encode]'s format; throws [CameraListFormatException] when the bytes aren't that. */
        fun decode(bytes: ByteArray): MobileCameraUsage {
            val bad = { CameraListFormatException("Camera usage cache is damaged") }
            if (bytes.size < MAGIC.size || !bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) throw bad()
            val at = intArrayOf(MAGIC.size)
            fun varint(): Int {
                var result = 0
                var shift = 0
                while (true) {
                    if (at[0] >= bytes.size || shift > 28) throw bad()
                    val b = bytes[at[0]++].toInt() and 0xFF
                    result = result or ((b and 0x7F) shl shift)
                    if (b and 0x80 == 0) return result
                    shift += 7
                }
            }
            val count = varint()
            val days = HashMap<String, IntArray>(count * 2)
            repeat(count) {
                val n = varint()
                if (at[0] + n > bytes.size) throw bad()
                val code = String(bytes, at[0], n, Charsets.UTF_8)
                at[0] += n
                var previous = 0
                val list = IntArray(varint()) { previous += varint(); previous }
                if (list.isNotEmpty()) days[code] = list
            }
            return MobileCameraUsage(days)
        }

        private fun writeVarint(out: ByteArrayOutputStream, value: Int) {
            var v = value
            while (v and 0x7F.inv() != 0) {
                out.write((v and 0x7F) or 0x80)
                v = v ushr 7
            }
            out.write(v)
        }
    }
}

/**
 * South Australia's yearly "Camera Offence Report" (data.sa.gov.au "Expiation Notice System data", CC BY): one row per
 * camera expiation notice, July to June. Read here only for where mobile cameras were used, and on which days.
 *
 * The file also describes each vehicle (make, colour, registration state, speed). None of that is kept: only the
 * `Camera Category`, `Location Code` and `Incident Start Date` columns are looked at.
 */
object SaCameraOffenceReader {
    /** The dataset on data.sa.gov.au's CKAN API; its resources list each year's report. */
    const val PACKAGE_URL = "https://data.sa.gov.au/data/api/3/action/package_show?id=f8647df4-617b-439c-8de2-6aadfc84826a"

    private const val DATE = "Incident Start Date"
    private const val CATEGORY = "Camera Category"
    private const val CODE = "Location Code"
    private const val MOBILE = "MOBILE CAMERA"

    /** Reads the CSV a row at a time (the file is over 100 MB). Throws [CameraListFormatException] when the columns change. */
    fun readMobileUsage(csv: InputStream): MobileCameraUsage {
        val days = HashMap<String, java.util.TreeSet<Int>>()
        var columns: IntArray? = null
        forEachCsvRow(InputStreamReader(csv, Charsets.UTF_8)) { row ->
            val c = columns ?: run {
                val header = row.map { it.trim() }
                val wanted = listOf(DATE, CATEGORY, CODE)
                val missing = wanted.filter { it !in header }
                if (missing.isNotEmpty()) {
                    throw CameraListFormatException("SA camera offence report: missing column(s) ${missing.joinToString()}")
                }
                columns = wanted.map(header::indexOf).toIntArray()
                return@forEachCsvRow
            }
            if (row.getOrNull(c[1])?.trim() != MOBILE) return@forEachCsvRow
            val code = row.getOrNull(c[2])?.trim().orEmpty().ifEmpty { return@forEachCsvRow }
            val day = parseDay(row.getOrNull(c[0]).orEmpty()) ?: return@forEachCsvRow
            days.getOrPut(code) { java.util.TreeSet() } += day
        }
        if (columns == null) throw CameraListFormatException("SA camera offence report: empty file")
        return MobileCameraUsage.of(days.mapValues { (_, d) -> d.map { LocalDate.ofEpochDay(it.toLong()) } })
    }

    /** `1/07/2026` (d/MM/yyyy) as an epoch day; null when it isn't a date. */
    private fun parseDay(text: String): Int? {
        val parts = text.trim().split('/')
        if (parts.size != 3) return null
        val (d, m, y) = parts.map { it.toIntOrNull() ?: return null }
        return try {
            LocalDate.of(y, m, d).toEpochDay().toInt()
        } catch (e: DateTimeException) {
            null
        }
    }

    /**
     * The camera offence reports a [PACKAGE_URL] answer lists, newest financial year first, as (year it starts, URL).
     * Older years' combined files ("2021-2022.zip") are a different layout and are left out.
     */
    fun offenceReportUrls(packageJson: ByteArray): List<Pair<Int, String>> {
        val root = try {
            kotlinx.serialization.json.Json.parseToJsonElement(packageJson.toString(Charsets.UTF_8)).jsonObject
        } catch (e: IllegalArgumentException) {
            throw CameraListFormatException("SA dataset listing isn't JSON")
        }
        val resources = (root["result"] as? JsonObject)?.get("resources") as? JsonArray
            ?: throw CameraListFormatException("SA dataset listing has no resources")
        val name = Regex("""/(\d{4})-(\d{4})-camera-offence-report\.zip$""")
        return resources.mapNotNull { r ->
            val url = ((r as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            if (!url.startsWith("https://")) return@mapNotNull null
            val year = name.find(url)?.groupValues?.get(1)?.toInt() ?: return@mapNotNull null
            year to url
        }.distinctBy { it.first }.sortedByDescending { it.first }
    }
}
