package app.calm.maps.data.settings

import android.content.SharedPreferences
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.map.MapStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The map's last view and the first-launch location ask, kept between runs (ADR 0006 amendment 2026-12-20). */
class MapMemoryTest {
    private val adelaide = LatLng(-34.9285, 138.6007)
    private val glenelg = LatLng(-34.9799, 138.5156)

    @Test
    fun aFreshInstallHasNoSavedViewAndHasNotAskedForLocation() {
        val memory = MapMemory(FakePrefs())
        assertNull(memory.savedView())
        assertFalse(memory.locationAsked)
    }

    @Test
    fun aSettledViewComesBackNextTime() {
        val prefs = FakePrefs()
        MapMemory(prefs).offer(adelaide, 12.5, nowMillis = 1_000)
        val saved = MapMemory(prefs).savedView()!!
        assertEquals(adelaide.lat, saved.centre.lat, 1e-5)
        assertEquals(adelaide.lng, saved.centre.lng, 1e-5)
        assertEquals(12.5, saved.zoom, 1e-6)
        assertEquals(1_000L, saved.savedAtMillis)
    }

    @Test
    fun viewsAreThrottledButGoingToTheBackgroundSavesAtOnce() {
        val memory = MapMemory(FakePrefs())
        memory.offer(adelaide, 12.0, nowMillis = 10_000)
        memory.offer(glenelg, 12.0, nowMillis = 11_000)
        assertEquals(adelaide.lat, memory.savedView()!!.centre.lat, 1e-5)
        memory.offer(glenelg, 12.0, nowMillis = 11_000 + MapStart.SAVE_EVERY_MILLIS)
        assertEquals(glenelg.lat, memory.savedView()!!.centre.lat, 1e-5)
        memory.offer(adelaide, 12.0, nowMillis = 16_001 + 1, now = true)
        assertEquals(adelaide.lat, memory.savedView()!!.centre.lat, 1e-5)
    }

    @Test
    fun locationIsAskedForOnce() {
        val prefs = FakePrefs()
        MapMemory(prefs).markLocationAsked()
        assertTrue(MapMemory(prefs).locationAsked)
    }
}

/** Just enough [SharedPreferences] for the stores, in memory; edits apply when committed or applied. */
private class FakePrefs : SharedPreferences {
    private val values = mutableMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = values.toMutableMap()
    override fun getString(key: String, defValue: String?) = values[key] as String? ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?) = values[key] as MutableSet<String>? ?: defValues
    override fun getInt(key: String, defValue: Int) = values[key] as Int? ?: defValue
    override fun getLong(key: String, defValue: Long) = values[key] as Long? ?: defValue
    override fun getFloat(key: String, defValue: Float) = values[key] as Float? ?: defValue
    override fun getBoolean(key: String, defValue: Boolean) = values[key] as Boolean? ?: defValue
    override fun contains(key: String) = key in values
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        private val removed = mutableSetOf<String>()
        private var clear = false
        override fun putString(key: String, value: String?) = apply { pending[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values }
        override fun putInt(key: String, value: Int) = apply { pending[key] = value }
        override fun putLong(key: String, value: Long) = apply { pending[key] = value }
        override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
        override fun remove(key: String) = apply { removed += key }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean {
            if (clear) values.clear()
            removed.forEach(values::remove)
            values.putAll(pending)
            return true
        }
        override fun apply() {
            commit()
        }
    }
}
