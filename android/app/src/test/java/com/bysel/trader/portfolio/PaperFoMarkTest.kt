package com.bysel.trader.portfolio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PaperFoMarkTest {

    @Test
    fun optionSymbolMatchesExchangeMonthlyForm() {
        assertEquals(
            "RELIANCE26DEC1600CE",
            PaperFoMark.optionSymbol("reliance", "2026-12-29", 1600.0, call = true),
        )
        assertEquals(
            "BANKNIFTY27JAN52000PE",
            PaperFoMark.optionSymbol("banknifty", "2027-01-26", 52000.4, call = false),
        )
    }

    @Test
    fun niftyWeeklyUsesMonthCodeAndDay() {
        assertEquals(
            "NIFTY26D1524500CE",
            PaperFoMark.optionSymbol("NIFTY", "2026-12-15", 24500.0, call = true),
        )
        assertEquals(
            "NIFTY26DEC24500PE",
            PaperFoMark.optionSymbol("NIFTY", "2026-12-29", 24500.0, call = false),
        )
    }

    @Test
    fun futureSymbolIsYearAndMonth() {
        assertEquals("NIFTY26DECFUT", PaperFoMark.futureSymbol("NIFTY", "2026-12-29"))
        assertEquals("RELIANCE27JANFUT", PaperFoMark.futureSymbol("RELIANCE", "2027-01-26"))
        assertNull(PaperFoMark.futureSymbol("   ", "2026-12-29"))
    }
}
