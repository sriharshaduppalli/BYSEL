package com.bysel.trader.data.fno

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The teaching boards are the fallback that keeps paper F&O practice usable when
 * the exchange blocks the chain. These assertions pin the properties a learner
 * depends on: a real ATM strike, both legs priced, OI present, and an honest
 * source/notes label rather than pretending to be an exchange feed.
 */
class TeachingBoardsTest {

    @Test
    fun `option chain anchors strikes to a live spot when supplied`() {
        val spot = 25_921.8
        val chain = TeachingOptionChain.build("NIFTY", "2026-12-24", liveSpot = spot)

        assertEquals("NIFTY", chain.symbol)
        assertEquals(spot, chain.spot, 0.001)
        assertEquals("synthetic", chain.source)
        assertTrue("should return both legs", chain.contracts.size >= 5)

        // The ATM strike must be near the real spot, not the old hardcoded 24,500.
        val nearest = chain.contracts.minByOrNull { kotlin.math.abs(it.strike - spot) }
        assertNotNull(nearest)
        assertTrue(
            "nearest strike ${nearest!!.strike} should be within one step of $spot",
            kotlin.math.abs(nearest.strike - spot) <= 50.0,
        )

        // Both legs priced and OI present so the chain study charts can render.
        assertTrue(chain.contracts.all { it.callLtp > 0.0 && it.putLtp > 0.0 })
        assertTrue(chain.contracts.any { it.callOi > 0 && it.putOi > 0 })
        assertNotNull(chain.pcr)
        assertTrue(chain.pcr!! > 0.0)
        assertNotNull(chain.atmIv)

        // Honesty: it must say it is a teaching board, and that spot is delayed
        // (not illustrative) because we supplied a real print.
        assertTrue(chain.notes.any { it.contains("Teaching chain", ignoreCase = true) })
        assertTrue(chain.notes.any { it.contains("delayed underlying print", ignoreCase = true) })
        assertTrue(chain.notes.none { it.contains("Spot is illustrative", ignoreCase = true) })
    }

    @Test
    fun `option chain marks spot illustrative when no live print exists`() {
        val chain = TeachingOptionChain.build("NIFTY", "2026-12-24", liveSpot = null)
        assertEquals("synthetic", chain.source)
        assertTrue(chain.contracts.isNotEmpty())
        assertTrue(
            "offline board must admit the spot is illustrative",
            chain.notes.any { it.contains("Spot is illustrative", ignoreCase = true) },
        )
    }

    @Test
    fun `futures board produces priced contracts with margin`() {
        val spot = 25_921.8
        val board = TeachingFutures.build("NIFTY", liveSpot = spot)

        assertEquals("NIFTY", board.symbol)
        assertEquals(spot, board.spot, 0.01)
        assertEquals("synthetic", board.source)
        assertTrue(board.contracts.isNotEmpty())

        board.contracts.forEach { c ->
            assertTrue("contract must have a price", c.last > 0.0)
            assertTrue("contract must have a lot size", c.lotSize > 0)
            assertTrue("margin must be positive", c.marginPerLot > 0.0)
            assertTrue("expiry must be ISO", Regex("""\d{4}-\d{2}-\d{2}""").matches(c.expiry))
        }

        // Successive expiries should carry a positive basis (contango-ish carry).
        val sorted = board.contracts.sortedBy { it.expiry }
        assertTrue(
            "later expiries should not be priced below the front month",
            sorted.last().last >= sorted.first().last,
        )

        assertTrue(board.notes.any { it.contains("Teaching futures board", ignoreCase = true) })
        assertTrue(board.notes.any { it.contains("modelled from the delayed", ignoreCase = true) })
    }

    @Test
    fun `futures ticket preview prices a paper order from the teaching board`() {
        val board = TeachingFutures.build("NIFTY", liveSpot = 25_921.8)
        val contract = board.contracts.first()
        val request = com.bysel.trader.data.models.FuturesTicketPreviewRequest(
            symbol = "NIFTY",
            expiry = contract.expiry,
            lots = 2,
            side = "BUY",
            orderType = "MARKET",
            limitPrice = null,
        )
        val preview = TeachingFutures.preview(request, board)

        assertEquals(contract.lotSize * 2, preview.quantity)
        assertTrue(preview.notionalValue > 0.0)
        assertTrue(preview.estimatedMargin > 0.0)
        assertTrue(preview.estimatedCharges > 0.0)
        assertTrue(preview.maxLossBuffer > 0.0)
    }
}
