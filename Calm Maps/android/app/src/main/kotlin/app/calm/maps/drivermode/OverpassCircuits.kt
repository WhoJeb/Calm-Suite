package app.calm.maps.drivermode

import app.calm.maps.core.drivermode.Course
import app.calm.maps.core.drivermode.OverpassCourses
import app.calm.maps.core.geo.LatLng
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Overpass couldn't answer (no signal, or the free service is busy). */
class CircuitsUnavailable(message: String) : IOException(message)

/**
 * Circuits within 50 km from OpenStreetMap, through the free public Overpass API (ADR 0009 decision 5): one call when
 * the course picker opens, with the app's User-Agent and the position rounded to about 1 km, nothing else about the
 * user. Parsing and joining are `:core`'s [OverpassCourses].
 */
class OverpassCircuits(private val endpoint: String = ENDPOINT) {
    suspend fun near(point: LatLng): List<Course> = withContext(Dispatchers.IO) {
        val body = "data=" + URLEncoder.encode(OverpassCourses.query(point.lat, point.lng), "UTF-8")
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 40_000
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        try {
            connection.outputStream.use { it.write(body.toByteArray()) }
            val code = connection.responseCode
            if (code == 429 || code == 502 || code == 503 || code == 504) {
                throw CircuitsUnavailable("OpenStreetMap's track search is busy. Try again in a minute.")
            }
            if (code !in 200..299) throw CircuitsUnavailable("Couldn't look for tracks (error $code).")
            OverpassCourses.parse(connection.inputStream.use { it.readBytes().decodeToString() })
        } catch (e: CircuitsUnavailable) {
            throw e
        } catch (e: IOException) {
            throw CircuitsUnavailable("No signal to look for tracks.")
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        const val ENDPOINT = "https://overpass-api.de/api/interpreter"
        const val USER_AGENT = "CalmMaps/0.1 (Android)"
    }
}
