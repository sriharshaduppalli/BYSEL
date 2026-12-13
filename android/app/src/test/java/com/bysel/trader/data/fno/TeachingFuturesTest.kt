package com.bysel.trader.data.fno

import com.bysel.trader.data.models.FuturesTicketPreviewRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TeachingFuturesTest {

    @Test
    fun niftyBoardHasThreeExpiriesAndIndexLot() {
        val board = TeachingFutures.build("NIFTY")
        assertEquals("NIFTY", board.symbol)
        assertEquals("synthetic", board.source)
        assertEquals(3, board.contracts.size)
        assertEquals(65, board.contracts.first().lotSize) // NSE/FAOP/70616
        assertTrue(board.spot > 0.0)
        assertTrue(board.contracts.all { it.marginPerLot > 0.0 })
        val exchange = Regex("""^[A-Z0-9]+\d{2}(JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC)FUT$""")
        assertTrue(board.contracts.all { exchange.matches(it.contractSymbol) })
    }

    @Test
    fun previewBuyUsesLoadedExpiry() {
        val board = TeachingFutures.build("NIFTY")
        val expiry = board.contracts[1].expiry
        val preview = TeachingFutures.preview(
            FuturesTicketPreviewRequest(
                symbol = "NIFTY",
                expiry = expiry,
                side = "BUY",
                lots = 2,
            ),
            board,
        )
        assertEquals("BUY", preview.side)
        assertEquals(2, preview.lots)
        assertEquals(130, preview.quantity)
        assertEquals(expiry, preview.expiry)
        assertTrue(preview.estimatedMargin > 0.0)
    }
}
