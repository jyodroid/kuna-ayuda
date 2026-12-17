package com.jyodroid.kunasismoayuda.server.services

import com.jyodroid.kunasismoayuda.server.services.QuakeAlertGrid.Cell
import com.jyodroid.kunasismoayuda.server.services.QuakeAlertGrid.CellImpact
import com.jyodroid.kunasismoayuda.server.upstream.CountryBBoxes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class QuakeAlertGridTest {

    @Test
    fun cells_snap_to_the_south_west_corner() {
        assertEquals(Cell(4.5, -74.5), QuakeAlertGrid.cellOf(4.711, -74.072))
        assertEquals(Cell(-1.0, -77.0), QuakeAlertGrid.cellOf(-0.6, -76.6))
    }

    @Test
    fun topic_name_format_is_stable() {
        // The client builds the same string (phase 2): changing this format breaks every subscription.
        assertEquals("quake_CO_4.5_-74.5_i5_d200", QuakeAlertGrid.topic("co", Cell(4.5, -74.5), 5, 200))
    }

    @Test
    fun negative_zero_is_written_as_zero() {
        val cell = QuakeAlertGrid.cellOf(-0.0, 10.2)
        assertEquals("quake_CO_0.0_10.0_i4_d50", QuakeAlertGrid.topic("CO", cell, 4, 50))
    }

    @Test
    fun event_at_150_km_with_mmi_v_reaches_only_the_matching_variants() {
        val impact = CellImpact(Cell(4.5, -74.5), distanceKm = 150.0, mmi = 5.0)
        val topics = QuakeAlertGrid.topicsFor("CO", impact).toSet()
        assertEquals(
            setOf(
                "quake_CO_4.5_-74.5_i4_d200", "quake_CO_4.5_-74.5_i4_d300",
                "quake_CO_4.5_-74.5_i5_d200", "quake_CO_4.5_-74.5_i5_d300",
            ),
            topics,
        )
    }

    @Test
    fun impacts_stay_in_the_country_and_within_range() {
        val impacts = QuakeAlertGrid.impacts(3.45, -76.53, 6.0, 10.0, CountryBBoxes.COLOMBIA, 300.0)
        assertTrue(impacts.isNotEmpty())
        assertTrue(impacts.all { it.distanceKm <= 300.0 })
        assertTrue(impacts.all { CountryBBoxes.COLOMBIA.contains(it.cell.centerLat, it.cell.centerLon) })
        // Cells are judged at their centre: the epicentre's own cell is within half a diagonal (~39 km)
        // and gets the strongest MMI.
        val own = impacts.single { it.cell == QuakeAlertGrid.cellOf(3.45, -76.53) }
        assertTrue(own.distanceKm <= 40.0)
        assertEquals(impacts.maxOf { it.mmi }, own.mmi, 1e-9)
    }

    @Test
    fun a_cell_is_measured_at_its_centre_not_its_nearest_edge() {
        // Epicentre just south of the cell [4.5..5.0]: its edge is ~1 km away, its centre ~29 km.
        val impacts = QuakeAlertGrid.impacts(4.49, -74.25, 5.0, 10.0, CountryBBoxes.COLOMBIA, 300.0)
        val cell = impacts.single { it.cell == Cell(4.5, -74.5) }
        assertEquals(29.0, cell.distanceKm, 2.0)
        // So a 50 km user there is not reached by a quake whose centre distance is over 50 km.
        val far = QuakeAlertGrid.impacts(4.0, -74.25, 5.0, 10.0, CountryBBoxes.COLOMBIA, 300.0)
            .single { it.cell == Cell(4.5, -74.5) }
        assertTrue(far.distanceKm > 50.0)
        assertTrue(QuakeAlertGrid.topicsFor("CO", far).none { it.endsWith("_d50") })
    }

    @Test
    fun the_epicentres_own_cell_is_judged_at_the_epicentre() {
        // An M4.8, 10 km deep, right under Cali: the cell centre is ~37 km off, but people there may be
        // right above the quake, so the cell is judged at distance 0.
        val impacts = QuakeAlertGrid.impacts(3.45, -76.53, 4.8, 10.0, CountryBBoxes.COLOMBIA, 300.0)
        val own = impacts.single { it.cell == QuakeAlertGrid.cellOf(3.45, -76.53) }
        assertEquals(0.0, own.distanceKm, 1e-9)
        assertTrue(own.mmi >= 4.5, "MMI ${own.mmi}")
        assertTrue(QuakeAlertGrid.topicsFor("CO", own).any { it.endsWith("_i4_d50") })
    }
}
