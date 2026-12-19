package app.calm.maps.core.drivermode

import kotlin.test.Test
import kotlin.test.assertEquals

/** A corner's number from its tightest radius, 1 the tightest, on the user's chosen scale (ADR 0009 decision 1). */
class GradeScaleTest {
    @Test
    fun `one to six`() {
        val radii = listOf(8.0, 19.9, 20.0, 34.0, 50.0, 70.0, 120.0, 149.0, 150.0, 340.0)
        assertEquals(listOf(1, 1, 2, 2, 3, 4, 5, 5, 6, 6), radii.map { GradeScale.ONE_TO_SIX.grade(it) })
    }

    @Test
    fun `one to ten`() {
        val radii = listOf(10.0, 15.0, 25.0, 40.0, 60.0, 80.0, 110.0, 160.0, 200.0, 300.0)
        assertEquals((1..10).toList(), radii.map { GradeScale.ONE_TO_TEN.grade(it) })
    }

    @Test
    fun `the grade never depends on anything but the radius`() {
        // The same 45 m corner: a 3 on 1-6, a 5 on 1-10, whoever drives it.
        assertEquals(3, GradeScale.ONE_TO_SIX.grade(45.0))
        assertEquals(5, GradeScale.ONE_TO_TEN.grade(45.0))
    }
}
