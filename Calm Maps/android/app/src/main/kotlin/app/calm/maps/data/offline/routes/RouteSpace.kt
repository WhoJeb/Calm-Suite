package app.calm.maps.data.offline.routes

import java.util.Locale

/**
 * Whether there's room to build a route area's route files (ADR 0005 decision 7: "a build won't start if free space
 * is below the temporary space plus a margin"). Sizes are estimated from the OpenStreetMap extract, with ratios
 * measured on Melbourne in the spike (a 91 MB extract made 195 MB of route files, and Valhalla's working folder
 * peaked at 655 MB):
 * - the finished `routes.tar` is about [OUTPUT_PER_OSM_BYTE] × the extract;
 * - while building, Valhalla's working files take about [TEMP_PER_OUTPUT] × the finished size;
 * - the extract itself stays until the build is done, and [MARGIN] is kept free for the phone.
 *
 * The Pixel has only about 3.9 GB free, so the check runs before the extract is downloaded (from its size on the
 * server) and again once it's here.
 */
object RouteSpace {
    const val OUTPUT_PER_OSM_BYTE = 2.2
    const val TEMP_PER_OUTPUT = 3.0
    const val MARGIN = 200L * 1024 * 1024

    data class Estimate(val osmBytes: Long, val outputBytes: Long, val neededBytes: Long)

    sealed interface Check {
        data class Fits(val estimate: Estimate) : Check
        data class TooBig(val estimate: Estimate, val freeBytes: Long, val message: String) : Check
    }

    fun estimate(osmBytes: Long): Estimate {
        val output = (osmBytes * OUTPUT_PER_OSM_BYTE).toLong()
        return Estimate(osmBytes, output, osmBytes + (output * TEMP_PER_OUTPUT).toLong() + MARGIN)
    }

    /**
     * Checks [osmBytes] of extract against [freeBytes]. [alreadyHere] is what this build already has on disk (a
     * downloaded extract, finished steps), which is part of the need but no longer of the free space.
     */
    fun check(name: String, osmBytes: Long, freeBytes: Long, alreadyHere: Long = 0): Check {
        val estimate = estimate(osmBytes)
        val available = freeBytes + alreadyHere
        if (available >= estimate.neededBytes) return Check.Fits(estimate)
        val message = "Not enough space to build $name's route files. They need about ${gb(estimate.neededBytes)} free " +
            "while they're built (about ${gb(estimate.outputBytes)} once done), and the phone has ${gb(available)} free. " +
            "Free up some space, then update $name to try again."
        return Check.TooBig(estimate, available, message)
    }

    /** "1.2 GB", "0.3 GB": one decimal, as the phone's storage settings show it. */
    fun gb(bytes: Long): String = String.format(Locale.ROOT, "%.1f GB", bytes / 1_000_000_000.0)
}
