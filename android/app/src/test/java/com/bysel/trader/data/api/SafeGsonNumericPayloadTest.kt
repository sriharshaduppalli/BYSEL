package com.bysel.trader.data.api

import com.google.gson.annotations.SerializedName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The backend sends some numeric fields as pre-formatted strings with Indian
 * thousands separators (e.g. current_price = "2,646.60", support_1 = "1,269.00").
 * The app model declares them as Double. SafeGsonFactory must strip the separator
 * or every price-bearing screen would silently lose its value.
 */
class SafeGsonNumericPayloadTest {

    private data class PricePayload(
        @SerializedName("current_price") val currentPrice: Double? = null,
        val price: Double? = null,
    )

    private data class LevelsPayload(
        @SerializedName("support_1") val support1: Double? = null,
        @SerializedName("resistance_1") val resistance1: Double? = null,
        @SerializedName("stop_loss") val stopLoss: Double? = null,
    )

    private val gson = SafeGsonFactory.create()

    @Test
    fun `comma formatted price string parses to double`() {
        val json = """{"current_price":"2,646.60","price":"1,284.70"}"""
        val out = gson.fromJson(json, PricePayload::class.java)
        assertEquals(2646.60, out.currentPrice!!, 0.001)
        assertEquals(1284.70, out.price!!, 0.001)
    }

    @Test
    fun `comma formatted trading levels parse to double`() {
        val json = """{"support_1":"1,269.00","resistance_1":"1,401.70","stop_loss":"1,240.69"}"""
        val out = gson.fromJson(json, LevelsPayload::class.java)
        assertEquals(1269.00, out.support1!!, 0.001)
        assertEquals(1401.70, out.resistance1!!, 0.001)
        assertEquals(1240.69, out.stopLoss!!, 0.001)
    }

    @Test
    fun `plain numbers and nulls still parse`() {
        val numeric = gson.fromJson("""{"current_price":2646.6}""", PricePayload::class.java)
        assertEquals(2646.6, numeric.currentPrice!!, 0.001)

        val nulled = gson.fromJson("""{"current_price":null,"price":null}""", PricePayload::class.java)
        assertNull(nulled.currentPrice)
        assertNull(nulled.price)
    }

    @Test
    fun `junk values degrade to null instead of crashing`() {
        for (junk in listOf("\"\"", "\"null\"", "\"n/a\"", "\"undefined\"")) {
            val json = """{"current_price":$junk}"""
            val out = gson.fromJson(json, PricePayload::class.java)
            // Must not throw; value is absent rather than a wrong number.
            assertNull("expected null for $junk", out.currentPrice)
        }
    }
}
