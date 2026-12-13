package com.bysel.trader.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstSessionTest {
    @Test
    fun starterPackIsThreeCashNames() {
        assertEquals(3, FirstSession.PICK_COUNT)
        assertEquals(6, FirstSession.STARTER_NAMES.size)
        assertTrue(FirstSession.STARTER_NAMES.containsAll(listOf("RELIANCE", "TCS", "HDFCBANK")))
        // Funded practice wallet so paper F&O is bookable on day one
        // (₹25,000 could not cover a single NIFTY options or futures lot).
        assertEquals(500_000.0, FirstSession.STARTER_CREDIT, 0.01)
    }
}
