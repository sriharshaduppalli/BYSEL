package com.bysel.trader.portfolio

import com.bysel.trader.data.fno.FoContractFacts
import com.bysel.trader.data.models.Holding
import com.bysel.trader.data.models.Quote
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Marks a booked paper option or future from the underlying price.
 * Option prices use the volatility saved with the fill. A fill with no saved
 * volatility uses a 16% teaching assumption. They are not traded option prints.
 */
object PaperFoMark {
    private val IST: ZoneId = ZoneId.of("Asia/Kolkata")
    private val MONTHS = listOf(
        "JAN", "FEB", "MAR", "APR", "MAY", "JUN",
        "JUL", "AUG", "SEP", "OCT", "NOV", "DEC",
    )
    private val WEEKLY_MONTH = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "O", "N", "D")
    private val MONTHLY_OPTION = Regex(
        "^([A-Z][A-Z0-9]*?)(\\d{2})(JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC)(\\d+)(CE|PE)$",
    )
    private val WEEKLY_OPTION = Regex(
        "^([A-Z][A-Z0-9]*?)(\\d{2})([1-9OND])(\\d{2})(\\d+)(CE|PE)$",
    )
    private val LEGACY_OPTION = Regex(
        "^([A-Z][A-Z0-9]*?)(\\d{2})(JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC)(CE|PE)(\\d+)$",
    )
    private val FUTURE = Regex(
        "^([A-Z][A-Z0-9]*?)(\\d{2})(JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC)FUT$",
    )

    fun optionSymbol(underlying: String, expiry: String, strike: Double, call: Boolean): String? {
        val root = underlying.trim().uppercase().filter { it.isLetterOrDigit() }
        if (root.isEmpty() || strike <= 0.0) return null
        val date = runCatching { LocalDate.parse(expiry.trim().take(10)) }.getOrNull() ?: return null
        val month = MONTHS.getOrNull(date.monthValue - 1) ?: return null
        val kind = if (call) "CE" else "PE"
        val yy = (date.year % 100).toString().padStart(2, '0')
        val strikeI = strike.toInt()
        val monthly = FoContractFacts.monthlyExpiry(YearMonth.from(date))
        if (FoContractFacts.isWeeklyIndex(root) && date != monthly) {
            val code = WEEKLY_MONTH.getOrNull(date.monthValue - 1) ?: return null
            val day = date.dayOfMonth.toString().padStart(2, '0')
            return "$root$yy$code$day$strikeI$kind"
        }
        return "$root$yy$month$strikeI$kind"
    }

    fun futureSymbol(underlying: String, expiry: String): String? {
        val root = underlying.trim().uppercase().filter { it.isLetterOrDigit() }
        if (root.isEmpty()) return null
        val date = runCatching { LocalDate.parse(expiry.trim().take(10)) }.getOrNull() ?: return null
        val month = MONTHS.getOrNull(date.monthValue - 1) ?: return null
        val yy = (date.year % 100).toString().padStart(2, '0')
        return "$root$yy${month}FUT"
    }

    fun note(symbol: String): String? {
        val parsed = parse(symbol) ?: return null
        return if (parsed.call == null) {
            "Marked from the underlying price. Not the futures contract last."
        } else {
            "Marked from the underlying. A fill with no saved volatility uses a 16% teaching assumption, not a traded option price."
        }
    }

    fun apply(holding: Holding, quotes: List<Quote>, ivBySymbol: Map<String, Double> = emptyMap()): Holding {
        val parsed = parse(holding.symbol) ?: return holding
        val spot = underlyingLast(parsed.root, quotes)
        if (spot <= 0.0) return holding
        val iv = ivBySymbol[holding.symbol.trim().uppercase()] ?: 0.16
        val last = if (parsed.call == null) {
            spot
        } else {
            premium(spot, parsed.strike, daysUntil(parsed), iv, parsed.call)
        }
        val pnl = (last - holding.avgPrice) * holding.qty
        if (holding.last == last && holding.pnl == pnl) return holding
        return holding.copy(last = last, pnl = pnl)
    }

    fun premium(spot: Double, strike: Double, days: Double, iv: Double, call: Boolean): Double {
        if (spot <= 0.0 || strike <= 0.0) return 0.0
        val t = days.coerceAtLeast(1.0) / 365.0
        val vol = iv.coerceIn(0.08, 0.80)
        val sqrtT = sqrt(t)
        val d1 = (ln(spot / strike) + (0.065 + 0.5 * vol * vol) * t) / (vol * sqrtT)
        val d2 = d1 - vol * sqrtT
        val discount = exp(-0.065 * t)
        val price = if (call) {
            spot * normCdf(d1) - strike * discount * normCdf(d2)
        } else {
            strike * discount * normCdf(-d2) - spot * normCdf(-d1)
        }
        return price.coerceAtLeast(0.05)
    }

    private data class Parsed(
        val root: String,
        val expiry: LocalDate,
        val call: Boolean?,
        val strike: Double,
    )

    private fun parse(symbol: String): Parsed? {
        val raw = symbol.trim().uppercase()
        MONTHLY_OPTION.matchEntire(raw)?.let { match ->
            val year = 2000 + (match.groupValues[2].toIntOrNull() ?: return null)
            val month = MONTHS.indexOf(match.groupValues[3]) + 1
            val strike = match.groupValues[4].toDoubleOrNull() ?: return null
            if (month <= 0 || strike <= 0.0 || year !in 2000..2099) return null
            val expiry = FoContractFacts.monthlyExpiry(YearMonth.of(year, month))
            return Parsed(match.groupValues[1], expiry, match.groupValues[5] == "CE", strike)
        }
        WEEKLY_OPTION.matchEntire(raw)?.let { match ->
            val year = 2000 + (match.groupValues[2].toIntOrNull() ?: return null)
            val month = WEEKLY_MONTH.indexOf(match.groupValues[3]) + 1
            val day = match.groupValues[4].toIntOrNull() ?: return null
            val strike = match.groupValues[5].toDoubleOrNull() ?: return null
            val expiry = runCatching { LocalDate.of(year, month, day) }.getOrNull() ?: return null
            if (strike <= 0.0) return null
            return Parsed(match.groupValues[1], expiry, match.groupValues[6] == "CE", strike)
        }
        LEGACY_OPTION.matchEntire(raw)?.let { match ->
            val day = match.groupValues[2].toIntOrNull() ?: return null
            val month = MONTHS.indexOf(match.groupValues[3]) + 1
            val strike = match.groupValues[5].toDoubleOrNull() ?: return null
            val expiry = legacyExpiry(month, day) ?: return null
            if (strike <= 0.0) return null
            return Parsed(match.groupValues[1], expiry, match.groupValues[4] == "CE", strike)
        }
        FUTURE.matchEntire(raw)?.let { match ->
            val digits = match.groupValues[2].toIntOrNull() ?: return null
            val month = MONTHS.indexOf(match.groupValues[3]) + 1
            if (month <= 0) return null
            // 20–99 is the contract year (NIFTY26DECFUT). 01–19 is an older
            // day-stamped symbol (NIFTY09OCTFUT) from before the exchange form.
            val expiry = if (digits >= 20) {
                FoContractFacts.monthlyExpiry(YearMonth.of(2000 + digits, month))
            } else {
                legacyExpiry(month, digits) ?: return null
            }
            return Parsed(match.groupValues[1], expiry, null, 0.0)
        }
        return null
    }

    private fun legacyExpiry(month: Int, day: Int): LocalDate? {
        if (month !in 1..12 || day !in 1..31) return null
        val today = LocalDate.now(IST)
        val date = runCatching { LocalDate.of(today.year, month, day) }.getOrNull() ?: return null
        return if (date.isBefore(today)) date.plusYears(1) else date
    }

    private fun daysUntil(parsed: Parsed): Double {
        val today = LocalDate.now(IST)
        return ChronoUnit.DAYS.between(today, parsed.expiry).toDouble().coerceAtLeast(1.0)
    }

    private fun underlyingLast(root: String, quotes: List<Quote>): Double {
        val keys = when (root) {
            "NIFTY" -> listOf("NIFTY50", "NIFTY", "^NSEI")
            "BANKNIFTY" -> listOf("BANKNIFTY", "NIFTYBANK")
            else -> listOf(root)
        }
        val bySymbol = quotes.associateBy { it.symbol.trim().uppercase() }
        return keys.firstNotNullOfOrNull { key -> bySymbol[key]?.last?.takeIf { it > 0.0 } } ?: 0.0
    }

    private fun normCdf(x: Double): Double = 0.5 * (1.0 + erf(x / sqrt(2.0)))

    private fun erf(x: Double): Double {
        val sign = if (x >= 0.0) 1.0 else -1.0
        val ax = abs(x)
        val t = 1.0 / (1.0 + 0.3275911 * ax)
        val y = 1.0 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * exp(-ax * ax)
        return sign * y
    }
}
