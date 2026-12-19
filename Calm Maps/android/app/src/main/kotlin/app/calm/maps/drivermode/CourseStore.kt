package app.calm.maps.drivermode

import android.content.Context
import app.calm.maps.core.drivermode.Course
import app.calm.maps.core.drivermode.CourseFile
import app.calm.maps.core.drivermode.GradeScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Saved Driver mode courses: recorded sighting laps and picked OpenStreetMap circuits, one small JSON file each under
 * `files/drivermode/courses/` (ADR 0009 decision 5), so a course drives again with no signal. Also the chosen
 * 1–6 or 1–10 scale.
 */
class CourseStore private constructor(context: Context) {
    private val dir = File(context.filesDir, "drivermode/courses")
    private val prefs = context.getSharedPreferences("drivermode", Context.MODE_PRIVATE)

    private val coursesFlow = MutableStateFlow<List<Course>>(emptyList())
    /** Saved courses, newest first; filled by [load]. */
    val courses: StateFlow<List<Course>> = coursesFlow.asStateFlow()

    private val scaleFlow = MutableStateFlow(GradeScale.named(prefs.getString(KEY_SCALE, null)))
    val scale: StateFlow<GradeScale> = scaleFlow.asStateFlow()

    fun setScale(scale: GradeScale) {
        prefs.edit().putString(KEY_SCALE, scale.name).apply()
        scaleFlow.value = scale
    }

    suspend fun load(): List<Course> = withContext(Dispatchers.IO) {
        val read = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            .mapNotNull { f -> runCatching { CourseFile.decode(f.readText()) }.getOrNull() }
            .sortedByDescending { it.createdAtMillis }
        coursesFlow.value = read
        read
    }

    /** Saves [course] (replacing one with the same id). */
    suspend fun save(course: Course) = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val tmp = File(dir, "${safe(course.id)}.json.tmp")
        tmp.writeText(CourseFile.encode(course))
        tmp.renameTo(File(dir, "${safe(course.id)}.json"))
        load()
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        File(dir, "${safe(id)}.json").delete()
        load()
    }

    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9._-]"), "_")

    companion object {
        private const val KEY_SCALE = "scale"

        @Volatile private var instance: CourseStore? = null

        fun get(context: Context): CourseStore =
            instance ?: synchronized(this) { instance ?: CourseStore(context.applicationContext).also { instance = it } }
    }
}
