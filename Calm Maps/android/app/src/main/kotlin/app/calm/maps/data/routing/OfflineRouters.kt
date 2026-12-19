package app.calm.maps.data.routing

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The phone's open routers, one per route area in use (each holds its `routes.tar` memory-mapped and a small tile
 * cache). At most [MAX_OPEN] are kept; the least recently used closes first, and a router whose area was rebuilt
 * or deleted is closed when [forget] is called for it.
 */
class OfflineRouters(context: Context) {
    private val app = context.applicationContext
    private val template: String by lazy {
        app.assets.open(ValhallaConfig.TEMPLATE_ASSET).bufferedReader().use { it.readText() }
    }
    private val open = LinkedHashMap<String, Opened>(4, 0.75f, true)

    private class Opened(val area: OfflineRouteArea, val handle: Long)

    /** The route provider for [area], or null when offline routing isn't possible on this phone. */
    fun routes(area: OfflineRouteArea): RouteProvider? =
        if (ValhallaNative.isAvailable) ValhallaOfflineRouteProvider { action, body -> call(area, action, body) } else null

    /** Speed limits from [area]'s route files, through the same `trace_attributes` request as online. */
    fun speedLimits(area: OfflineRouteArea): SpeedLimitProvider? =
        if (ValhallaNative.isAvailable) {
            ValhallaSpeedLimits(limiter = RateLimiter(intervalMillis = 0), post = { _, body -> call(area, "trace_attributes", body) })
        } else {
            null
        }

    /** Closes [areaId]'s router, if open (its files are about to be replaced or deleted). */
    fun forget(areaId: String) {
        val closing = synchronized(open) { open.remove(areaId) } ?: return
        ValhallaNative.close(closing.handle)
    }

    private suspend fun call(area: OfflineRouteArea, action: String, body: String): String = withContext(Dispatchers.Default) {
        val handle = handleFor(area) ?: throw RoutingException(RoutingFailure.OFFLINE_UNAVAILABLE)
        ValhallaNative.call(handle, action, body)
    }

    private fun handleFor(area: OfflineRouteArea): Long? {
        val closed = mutableListOf<Long>()
        val handle = synchronized(open) {
            open[area.id]?.takeIf { it.area == area }?.let { return@synchronized it.handle }
            open.remove(area.id)?.let { closed += it.handle }
            val h = ValhallaNative.open(ValhallaConfig.forRouting(template, area.tarPath))
            if (h == 0L) {
                Log.w(TAG, "Can't open the route files of ${area.id}")
                null
            } else {
                open[area.id] = Opened(area, h)
                while (open.size > MAX_OPEN) {
                    val eldest = open.entries.first()
                    open.remove(eldest.key)
                    closed += eldest.value.handle
                }
                h
            }
        }
        closed.forEach(ValhallaNative::close)
        return handle
    }

    private companion object {
        const val TAG = "OfflineRouters"
        const val MAX_OPEN = 2
    }
}
