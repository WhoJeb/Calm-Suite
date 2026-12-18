package app.calm.maps.core.links

import app.calm.maps.core.geo.LatLng

/**
 * Decodes openstreetmap.org's short links (`osm.org/go/<code>`), the same way the site does
 * (openstreetmap-website `lib/short_link.rb`): each character holds 3 interleaved bits of x and y,
 * and each trailing `-` takes one step off the zoom.
 */
internal object OsmShortCode {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_~"

    fun decode(code: String): LinkTarget.Coordinate? {
        var x = 0L
        var y = 0L
        var z = 0
        var zOffset = 0
        // Old short links used `@` where `~` is now.
        for (c in code.replace('@', '~')) {
            var t = ALPHABET.indexOf(c)
            if (t < 0) {
                if (c != '-') return null
                zOffset -= 1
                continue
            }
            repeat(3) {
                x = (x shl 1) or (if (t and 32 != 0) 1 else 0)
                t = t shl 1
                y = (y shl 1) or (if (t and 32 != 0) 1 else 0)
                t = t shl 1
            }
            z += 3
        }
        if (z == 0 || z > 32) return null
        x = x shl (32 - z)
        y = y shl (32 - z)
        val lon = x * 360.0 / 4294967296.0 - 180.0
        val lat = y * 180.0 / 4294967296.0 - 90.0
        val zoom = z - 8 - Math.floorMod(zOffset, 3)
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return LinkTarget.Coordinate(LatLng(lat, lon), zoom = zoom.toDouble())
    }
}
