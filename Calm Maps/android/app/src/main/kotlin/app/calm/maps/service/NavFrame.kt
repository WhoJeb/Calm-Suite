package app.calm.maps.service

import app.calm.maps.core.driving.AlertChip
import app.calm.maps.core.driving.SpeedRing
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.guidance.GuidanceCards
import java.time.LocalDateTime

/**
 * Everything the navigation screen (mockup 06) and the drive's notification draw at one moment, published by the
 * drive ([ActiveDrive], kept alive by [NavigationService]; ADR 0004 decision 5). Every number in it was decided by
 * `:core`; the screen only draws it.
 *
 * @property ring the speed ring; null on a walk or a ride, which get no car-only parts (ADR 0007 amendment 2026-12-20).
 * @property alert the chip beside the ring; always null on a walk or a ride.
 * @property position where to draw the car: on the route while on it, else where GPS says.
 * @property bearing which way the car is heading, degrees clockwise from north (the camera turns to it).
 * @property rerouting off the route and a new one has been asked for.
 * @property waitingForGps no fix has come yet: the cards are as at the start of the route.
 * @property demo the pretend car is driving, not GPS.
 */
data class NavFrame(
    val cards: GuidanceCards,
    val ring: SpeedRing?,
    val alert: AlertChip?,
    val arrival: LocalDateTime,
    val minutesLeft: Int,
    val distanceLeft: String,
    val position: LatLng,
    val bearing: Double,
    val arrived: Boolean,
    val rerouting: Boolean = false,
    val waitingForGps: Boolean = false,
    val demo: Boolean = false,
)
