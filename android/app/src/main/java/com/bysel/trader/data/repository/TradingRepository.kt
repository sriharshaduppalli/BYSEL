package com.bysel.trader.data.repository

import com.bysel.trader.data.api.BYSELApiService
import com.bysel.trader.data.api.PortfolioSummary
import com.bysel.trader.data.api.PortfolioValue
import com.bysel.trader.data.api.RetrofitClient
import com.bysel.trader.data.live.LiveMarketDataClient
import com.bysel.trader.data.api.TradeHistory
import com.bysel.trader.data.WatchlistSymbols
import com.bysel.trader.data.local.BYSELDatabase
import com.bysel.trader.data.fno.TeachingFutures
import com.bysel.trader.data.fno.TeachingOptionChain
import com.bysel.trader.data.models.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import retrofit2.HttpException
import java.util.UUID

open class TradingRepository(private val database: BYSELDatabase) {

    private companion object {
        const val IDEMPOTENCY_WINDOW_MILLIS = 10_000L
    }

    private fun normalizeSymbol(value: String): String = value.trim().uppercase()

    private fun normalizeSide(value: String): String = value.trim().uppercase()

    private fun historyCacheKey(symbol: String, period: String = "1mo", interval: String = "1d"): String {
        val normalizedPeriod = period.trim().lowercase().ifBlank { "1mo" }
        val normalizedInterval = interval.trim().lowercase().ifBlank { "1d" }
        return "${normalizeSymbol(symbol)}|$normalizedPeriod|$normalizedInterval"
    }

    private fun buildIdempotencyKey(order: Order): String {
        val windowBucket = System.currentTimeMillis() / IDEMPOTENCY_WINDOW_MILLIS
        val seed = "${normalizeSymbol(order.symbol)}|${normalizeSide(order.side)}|${order.qty}|$windowBucket"
        return "ord-${UUID.nameUUIDFromBytes(seed.toByteArray())}"
    }

    private fun buildTraceId(): String = "trc-${UUID.randomUUID()}"

        suspend fun setDemoHoldings(holdings: List<Holding>) {
            // Overwrite holdings in local DB for demo
            database.holdingDao().clearAll()
            database.holdingDao().insertHoldings(holdings)
        }
    private val apiService: BYSELApiService
        get() = RetrofitClient.apiService
    private val aiApiService: BYSELApiService = RetrofitClient.aiApiService
    private val warmApiService: BYSELApiService = RetrofitClient.warmApiService
    private val liveMarketDataClient = LiveMarketDataClient(apiService)

    // ==================== QUOTES ====================
    private fun isRateLimited(e: Exception): Boolean = NetworkErrorMessages.isRateLimited(e)

    private fun retryAfterMs(e: Exception): Long {
        val header = (e as? HttpException)?.response()?.headers()?.get("Retry-After")
        val seconds = header?.toLongOrNull()
        return ((seconds ?: 2L) * 1000L).coerceIn(800L, 8_000L)
    }

    private suspend fun <T> callWithRateLimitRetry(block: suspend () -> T): T {
        return try {
            block()
        } catch (e: Exception) {
            if (!isRateLimited(e)) throw e
            delay(retryAfterMs(e))
            block()
        }
    }

    private fun toNetworkErrorMessage(e: Exception, fallback: String): String =
        NetworkErrorMessages.forMarket(e, fallback)

    open fun getQuotes(symbols: List<String>): Flow<Result<List<Quote>>> = flow {
        try {
            emit(Result.Loading)
            val symbolString = symbols.joinToString(",")
            val quotes = apiService.getQuotes(symbolString)
            database.quoteDao().insertQuotes(quotes)
            emit(Result.Success(quotes))
        } catch (e: Exception) {
            emit(Result.Error(toNetworkErrorMessage(e, "Failed to refresh quotes")))
        }
    }

    fun getAllQuotesFromApi(): Flow<Result<List<Quote>>> = flow {
        try {
            emit(Result.Loading)
            val quotes = apiService.getAllQuotes()
            database.quoteDao().insertQuotes(quotes)
            emit(Result.Success(quotes))
        } catch (e: Exception) {
            emit(Result.Error(toNetworkErrorMessage(e, "Failed to load quotes")))
        }
    }

    fun streamLiveQuotes(symbols: List<String>): Flow<Result<List<Quote>>> = flow {
        emit(Result.Loading)
        var lastDbWriteAt = 0L
        suspend fun persistIfDue(quotes: List<Quote>) {
            val now = System.currentTimeMillis()
            if (now - lastDbWriteAt < 3_000L) return
            lastDbWriteAt = now
            database.quoteDao().insertQuotes(quotes)
        }
        try {
            liveMarketDataClient.streamQuotes(symbols).collect { quotes ->
                if (quotes.isNotEmpty()) {
                    persistIfDue(quotes)
                    emit(Result.Success(quotes))
                }
            }
        } catch (_: Exception) {
            liveMarketDataClient.pollQuotes(symbols).collect { quotes ->
                if (quotes.isNotEmpty()) {
                    persistIfDue(quotes)
                    emit(Result.Success(quotes))
                }
            }
        }
    }

    fun getCachedQuotes(symbols: List<String>): Flow<List<Quote>> {
        return database.quoteDao().getQuotesBySymbols(symbols)
    }

    fun getAllQuotes(): Flow<List<Quote>> {
        return database.quoteDao().getAllQuotes()
    }

    fun getQuotesPage(page: Int, pageSize: Int): Flow<List<Quote>> {
        val offset = page * pageSize
        return database.quoteDao().getQuotesPaged(pageSize, offset)
    }

    fun quotesPagingSource() = database.quoteDao().quotesPagingSource()

    suspend fun getQuote(symbol: String): Result<Quote> {
        return try {
            val quote = apiService.getQuote(symbol)
            if (quote.last > 0.0) {
                database.quoteDao().insertQuote(quote)
            }
            Result.Success(quote)
        } catch (e: Exception) {
            val cached = cachedQuoteOrNull(symbol)
            if (cached != null) {
                Result.Success(cached)
            } else {
                Result.Error(NetworkErrorMessages.forMarket(e, "Couldn't refresh that price"))
            }
        }
    }

    private suspend fun cachedQuoteOrNull(symbol: String): Quote? {
        val aliases = WatchlistSymbols.aliases(symbol).toList().ifEmpty { listOf(symbol) }
        return try {
            database.quoteDao().getQuotesBySymbols(aliases).firstOrNull().orEmpty()
                .firstOrNull { WatchlistSymbols.matches(it.symbol, symbol) && it.last > 0.0 }
                ?: database.quoteDao().getQuotesBySymbols(aliases).firstOrNull().orEmpty()
                    .firstOrNull { WatchlistSymbols.matches(it.symbol, symbol) }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun getQuoteHistory(symbol: String, period: String = "1mo", interval: String = "1d"): Result<List<HistoryCandle>> {
        return try {
            val history = apiService.getQuoteHistory(symbol, period, interval)
            val cacheKey = historyCacheKey(symbol, period, interval)
            // persist fetched history to local DB
            try {
                val entities = history.map { h ->
                    com.bysel.trader.data.models.HistoryEntity(
                        symbol = cacheKey,
                        timestamp = h.timestamp,
                        open = h.open,
                        high = h.high,
                        low = h.low,
                        close = h.close,
                        volume = h.volume
                    )
                }
                database.historyDao().deleteHistoryForSymbol(cacheKey)
                database.historyDao().insertCandles(entities)
            } catch (_: Exception) {
                // ignore persistence errors
            }
            Result.Success(history)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    // Return locally cached history as a Flow
    fun getCachedHistory(symbol: String, period: String = "1mo", interval: String = "1d") = kotlinx.coroutines.flow.flow {
        try {
            val rows = database.historyDao().getHistoryForSymbol(historyCacheKey(symbol, period, interval))
            val candles = rows.map { r -> HistoryCandle(timestamp = r.timestamp, open = r.open, high = r.high, low = r.low, close = r.close, volume = r.volume) }
            emit(candles)
        } catch (e: Exception) {
            emit(emptyList<HistoryCandle>())
        }
    }

    suspend fun saveHistory(symbol: String, candles: List<HistoryCandle>, period: String = "1mo", interval: String = "1d") {
        try {
            val cacheKey = historyCacheKey(symbol, period, interval)
            val entities = candles.map { h ->
                com.bysel.trader.data.models.HistoryEntity(
                    symbol = cacheKey,
                    timestamp = h.timestamp,
                    open = h.open,
                    high = h.high,
                    low = h.low,
                    close = h.close,
                    volume = h.volume
                )
            }
            database.historyDao().deleteHistoryForSymbol(cacheKey)
            database.historyDao().insertCandles(entities)
        } catch (_: Exception) {
            // ignore
        }
    }

    // ==================== HOLDINGS ====================
    fun getHoldings(): Flow<Result<List<Holding>>> = flow {
        // Cache-first so reopen shows last holdings while the network catch-up runs.
        var servedCache = false
        try {
            val cached = database.holdingDao().getAllHoldings().first()
            if (cached.isNotEmpty()) {
                emit(Result.Success(cached))
                servedCache = true
            } else {
                emit(Result.Loading)
            }
        } catch (_: Exception) {
            emit(Result.Loading)
        }
        try {
            val holdings = callWithRateLimitRetry { apiService.getHoldings() }
            database.holdingDao().clearAll()
            database.holdingDao().insertHoldings(holdings)
            emit(Result.Success(holdings))
        } catch (e: Exception) {
            if (!servedCache) {
                emit(Result.Error(NetworkErrorMessages.forHoldings(e)))
            }
        }
    }

    fun getCachedHoldings(): Flow<List<Holding>> {
        return database.holdingDao().getAllHoldings()
    }

    suspend fun getHolding(symbol: String): Result<Holding> {
        return try {
            val holding = apiService.getHolding(symbol)
            database.holdingDao().insertHolding(holding)
            Result.Success(holding)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    // ==================== TRADING OPERATIONS ====================
    suspend fun placeOrder(order: Order): Result<OrderResponse> {
        return try {
            val normalizedOrder = order.copy(
                symbol = normalizeSymbol(order.symbol),
                side = normalizeSide(order.side),
            )
            val idempotencyKey = normalizedOrder.idempotencyKey ?: buildIdempotencyKey(normalizedOrder)
            val traceId = buildTraceId()
            val response = apiService.placeOrder(
                order = normalizedOrder.copy(idempotencyKey = idempotencyKey),
                idempotencyKey = idempotencyKey,
                traceId = traceId,
            )
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun buyStock(symbol: String, quantity: Int): Result<OrderResponse> {
        return try {
            val order = Order(symbol = normalizeSymbol(symbol), qty = quantity, side = "BUY")
            val idempotencyKey = order.idempotencyKey ?: buildIdempotencyKey(order)
            val traceId = buildTraceId()
            val response = apiService.buyStock(
                order = order.copy(idempotencyKey = idempotencyKey),
                idempotencyKey = idempotencyKey,
                traceId = traceId,
            )
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun sellStock(symbol: String, quantity: Int): Result<OrderResponse> {
        return try {
            val order = Order(symbol = normalizeSymbol(symbol), qty = quantity, side = "SELL")
            val idempotencyKey = order.idempotencyKey ?: buildIdempotencyKey(order)
            val traceId = buildTraceId()
            val response = apiService.sellStock(
                order = order.copy(idempotencyKey = idempotencyKey),
                idempotencyKey = idempotencyKey,
                traceId = traceId,
            )
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun loadTradeHistory(): Result<List<TradeHistory>> {
        return try {
            Result.Success(apiService.getTradeHistory())
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    fun getTradeHistory(): Flow<Result<List<TradeHistory>>> = flow {
        try {
            emit(Result.Loading)
            val history = apiService.getTradeHistory()
            emit(Result.Success(history))
        } catch (e: Exception) {
            emit(Result.Error(e.message ?: "Unknown error"))
        }
    }

    fun getTradeHistoryForSymbol(symbol: String): Flow<Result<List<TradeHistory>>> = flow {
        try {
            emit(Result.Loading)
            val history = apiService.getTradeHistoryForSymbol(symbol)
            emit(Result.Success(history))
        } catch (e: Exception) {
            emit(Result.Error(e.message ?: "Unknown error"))
        }
    }

    // ==================== PORTFOLIO ====================
    suspend fun getPortfolioSummary(): Result<PortfolioSummary> {
        return try {
            val summary = apiService.getPortfolio()
            Result.Success(summary)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getPortfolioValue(): Result<PortfolioValue> {
        return try {
            val value = apiService.getPortfolioValue()
            Result.Success(value)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    // ==================== ALERTS ====================
    suspend fun createAlert(alert: Alert): Result<Alert> {
        return try {
            val createdAlert = apiService.createAlert(alert)
            database.alertDao().insertAlert(createdAlert)
            Result.Success(createdAlert)
        } catch (e: Exception) {
            // Persist locally so the Alerts tab still shows the user action.
            database.alertDao().insertAlert(alert)
            val msg = e.message.orEmpty()
            // Common: API wrote the alert, but response createdAt (ISO datetime) failed Long parse.
            if (e is com.google.gson.JsonSyntaxException ||
                msg.contains("NumberFormatException", ignoreCase = true) ||
                msg.contains("Expected a long", ignoreCase = true)
            ) {
                Result.Success(alert)
            } else {
                Result.Error(msg.ifBlank { "Unknown error" })
            }
        }
    }

    fun getActiveAlerts(): Flow<List<Alert>> {
        return database.alertDao().getActiveAlerts()
    }

    suspend fun deleteAlert(alertId: Int): Result<Unit> {
        return try {
            apiService.deleteAlert(alertId)
            database.alertDao().deactivateAlert(alertId)
            Result.Success(Unit)
        } catch (e: Exception) {
            database.alertDao().deactivateAlert(alertId)
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun deactivateAlert(alertId: Int): Result<Unit> {
        return try {
            // Deactivate without deleting - useful for triggered alerts
            database.alertDao().deactivateAlert(alertId)
            Result.Success(Unit)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getAllAlerts(): Result<List<Alert>> {
        return try {
            val alerts = apiService.getAlerts()
            Result.Success(alerts)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    // ==================== SEARCH ====================
    suspend fun searchStocks(query: String): Result<List<StockSearchResult>> {
        return try {
            val normalizedQuery = query.trim()
            if (normalizedQuery.isBlank()) {
                return Result.Success(emptyList())
            }
            val results = apiService.searchStocks(normalizedQuery)
                .map { it.normalized() }
                .filter { it.symbol.isNotBlank() }
            Result.Success(results)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }
    // ==================== WALLET ====================
    suspend fun getWallet(): Result<WalletBalance> {
        return try {
            val wallet = apiService.getWallet()
            Result.Success(wallet)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun addFunds(amount: Double): Result<WalletResponse> {
        return try {
            val response = apiService.addFunds(WalletTransaction(amount = amount))
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun withdrawFunds(amount: Double): Result<WalletResponse> {
        return try {
            val response = apiService.withdrawFunds(WalletTransaction(amount = amount))
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    // ==================== MARKET STATUS ====================
    suspend fun getMarketStatus(): Result<MarketStatus> {
        return try {
            val status = apiService.getMarketStatus()
            Result.Success(status)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getIntradayTips(limit: Int = 4, advanceShare: Double? = null): Result<IntradayTipsResponse> {
        return try {
            val response = apiService.getIntradayTips(limit = limit, advanceShare = advanceShare)
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Intraday tips failed")
        }
    }

    suspend fun getInvestorTips(topic: String = "long_term", limit: Int = 4): Result<InvestorTipsResponse> {
        return try {
            val response = apiService.getInvestorTips(topic = topic, limit = limit)
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Investor tips failed")
        }
    }

    suspend fun getMarketNews(symbols: List<String> = emptyList(), limit: Int = 5): Result<MarketNewsResponse> {
        return try {
            val symbolQuery = symbols.map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct().joinToString(",").takeIf { it.isNotBlank() }
            val response = apiService.getMarketNews(symbols = symbolQuery, limit = limit)
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(NetworkErrorMessages.forNews(e))
        }
    }

    suspend fun getMarketMovers(limit: Int = 10): Result<MarketMoversResponse> {
        return try {
            val response = apiService.getMarketMovers(limit = limit)
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(toNetworkErrorMessage(e, "Failed to load market movers"))
        }
    }

    suspend fun getAllSymbols(): Result<List<StockSearchResult>> {
        return try {
            val symbols = apiService.getAllSymbols()
                .map { it.normalized() }
                .filter { it.symbol.isNotBlank() }
            Result.Success(symbols)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    // ==================== AI STOCK ASSISTANT ====================
    private fun toAiErrorMessage(e: Exception, fallback: String): String {
        val raw = e.message.orEmpty()
        return when {
            isRateLimited(e) ->
                "AI is rate-limited right now. Wait a few seconds and try again."
            e is java.net.SocketTimeoutException ||
                raw.contains("timeout", ignoreCase = true) ||
                raw.contains("timed out", ignoreCase = true) ->
                "AI is taking too long. Please try again in a few seconds."
            NetworkErrorMessages.isExplicitOffline(e) ->
                "No internet connection. Check your network and retry."
            raw.contains("503") || raw.contains("502") || raw.contains("504") ->
                "AI server is temporarily unavailable. Please retry shortly."
            raw.isNotBlank() -> "$fallback ($raw)"
            else -> fallback
        }
    }

    /** Cheap ping that wakes the Render free-tier instance before the user opens chat. */
    suspend fun warmAiBackend(): Result<Unit> {
        return try {
            // Same host as market API — use short warm client, not the 90s AI client.
            warmApiService.healthCheck()
            Result.Success(Unit)
        } catch (e: Exception) {
            Result.Error(toAiErrorMessage(e, "AI warmup failed"))
        }
    }

    /** Cheap market-API ping — /health only. Do not call /warmup (it kicks Yahoo on the only instance). */
    suspend fun warmMarketBackend(): Result<Unit> {
        return try {
            warmApiService.healthCheck()
            Result.Success(Unit)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Market warmup failed")
        }
    }

    suspend fun aiAsk(
        query: String,
        chatHistory: List<ConversationTurn>? = null,
        tier: String = "fast",
        watchlist: List<String>? = null,
        screenContext: Map<String, String>? = null,
        orderSnapshotBase64: String? = null,
        orderRows: List<Map<String, String>>? = null,
    ): Result<AiAssistantResponse> {
        var lastError: Exception? = null
        repeat(2) { attempt ->
            try {
                val response = aiApiService.aiAsk(
                    AiQuery(
                        query = query,
                        conversationHistory = chatHistory,
                        tier = tier,
                        watchlist = watchlist,
                        screenContext = screenContext,
                        orderSnapshotBase64 = orderSnapshotBase64,
                        orderRows = orderRows,
                    )
                )
                return Result.Success(response)
            } catch (e: Exception) {
                lastError = e
                if (attempt == 0 && isRateLimited(e)) {
                    delay(retryAfterMs(e))
                } else {
                    return Result.Error(toAiErrorMessage(e, "AI request failed"))
                }
            }
        }
        return Result.Error(toAiErrorMessage(lastError ?: Exception("rate limited"), "AI request failed"))
    }

    suspend fun aiAnalyze(symbol: String): Result<StockAnalysis> {
        return try {
            val analysis = aiApiService.aiAnalyze(symbol)
            Result.Success(analysis)
        } catch (e: Exception) {
            Result.Error(toAiErrorMessage(e, "Analysis failed"))
        }
    }

    suspend fun aiAnalyzeFast(symbol: String): Result<StockAnalysis> {
        return try {
            val analysis = aiApiService.aiAnalyzeFast(symbol)
            Result.Success(analysis)
        } catch (e: Exception) {
            Result.Error(toAiErrorMessage(e, "Fast analysis failed"))
        }
    }

    suspend fun aiPredict(symbol: String): Result<StockPredictionResponse> {
        return try {
            val prediction = aiApiService.aiPredict(symbol)
            Result.Success(prediction)
        } catch (e: Exception) {
            Result.Error(toAiErrorMessage(e, "Prediction failed"))
        }
    }

    suspend fun getStockRecommendations(limit: Int = 10): Result<StockRecommendationsResponse> {
        return try {
            val recommendations = aiApiService.getStockRecommendations(limit)
            Result.Success(recommendations)
        } catch (e: Exception) {
            Result.Error(toAiErrorMessage(e, "Recommendations failed"))
        }
    }

    suspend fun getPracticeIdeas(limit: Int = 6): Result<PracticeIdeasResponse> {
        return try {
            val ideas = aiApiService.getPracticeIdeas(limit)
            Result.Success(ideas)
        } catch (e: Exception) {
            Result.Error(toAiErrorMessage(e, "Practice ideas failed"))
        }
    }

    // ==================== ENHANCED AI ANALYSIS (LEVEL 2) ====================
    suspend fun aiAnalyzeEnhanced(symbol: String, query: String? = null): Result<EnhancedStockAnalysisResponse> {
        return try {
            val response = aiApiService.aiAnalyzeEnhanced(symbol, query)
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(toAiErrorMessage(e, "Enhanced analysis failed"))
        }
    }

    suspend fun aiAnalyzeQueryIntent(query: String): Result<Map<String, Any>> {
        return try {
            val response = apiService.aiAnalyzeQueryIntent(mapOf("query" to query))
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun aiGetConfidenceBreakdown(
        symbol: String,
        prediction: Map<String, Any>? = null,
        modelAccuracy: Double? = 65.0
    ): Result<ConfidenceBreakdownResponse> {
        return try {
            val response = apiService.aiGetConfidenceBreakdown(symbol, prediction, modelAccuracy)
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    // ==================== PORTFOLIO HEALTH ====================
    suspend fun getPortfolioHealth(): Result<PortfolioHealthScore> {
        return try {
            val health = callWithRateLimitRetry { apiService.getPortfolioHealth() }
            Result.Success(health)
        } catch (e: Exception) {
            Result.Error(NetworkErrorMessages.forHoldings(e))
        }
    }

    suspend fun getPaperPortfolioRisk(): Result<PaperPortfolioRisk> {
        return try {
            val risk = callWithRateLimitRetry { apiService.getPaperPortfolioRisk() }
            Result.Success(risk)
        } catch (e: Exception) {
            Result.Error(NetworkErrorMessages.forHoldings(e))
        }
    }

    // ==================== PHASE 1: MF, SIP, IPO, ETF ====================
    suspend fun getMutualFunds(
        category: String? = null,
        query: String? = null,
        sortBy: String? = null,
        sortOrder: String? = null,
        limit: Int? = null,
    ): Result<List<MutualFund>> {
        return try {
            val funds = apiService.getMutualFunds(
                category = category,
                query = query,
                sortBy = sortBy,
                sortOrder = sortOrder,
                limit = limit,
            )
            Result.Success(funds)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun compareMutualFunds(schemeCodes: List<String>): Result<MutualFundCompareResponse> {
        val normalized = schemeCodes.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (normalized.size < 2) {
            return Result.Error("Select at least 2 funds to compare")
        }
        return try {
            val response = apiService.compareMutualFunds(normalized.joinToString(","))
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun recommendMutualFunds(
        riskProfile: String,
        goal: String? = null,
        horizonYears: Int = 5,
        limit: Int = 5,
    ): Result<MutualFundRecommendationResponse> {
        return try {
            val response = apiService.recommendMutualFunds(
                riskProfile = riskProfile,
                goal = goal,
                horizonYears = horizonYears,
                limit = limit,
            )
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getMutualFundDetail(schemeCode: String): Result<MutualFund> {
        return try {
            val fund = apiService.getMutualFundDetail(schemeCode)
            Result.Success(fund)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun createSipPlan(request: SipPlanRequest): Result<SipPlan> {
        return try {
            val plan = apiService.createSipPlan(request)
            Result.Success(plan)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getSipPlans(): Result<List<SipPlan>> {
        return try {
            val plans = apiService.getSipPlans()
            Result.Success(plans)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun updateSipPlan(sipId: String, request: SipPlanUpdateRequest): Result<SipPlan> {
        return try {
            val plan = apiService.updateSipPlan(sipId, request)
            Result.Success(plan)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun pauseSipPlan(sipId: String): Result<SipPlan> {
        return try {
            val plan = apiService.pauseSipPlan(sipId)
            Result.Success(plan)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun resumeSipPlan(sipId: String): Result<SipPlan> {
        return try {
            val plan = apiService.resumeSipPlan(sipId)
            Result.Success(plan)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getIpoListings(status: String? = null, refresh: Boolean = false): Result<List<IPOListing>> {
        return try {
            val listings = apiService.getIpoListings(status, if (refresh) true else null)
            Result.Success(listings)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getIpoDetail(ipoId: String): Result<IPOListing> {
        return try {
            val listing = apiService.getIpoDetail(ipoId)
            Result.Success(listing)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun applyIpo(request: IPOApplicationRequest): Result<IPOApplicationResponse> {
        return try {
            val response = apiService.applyIpo(request)
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getMyIpoApplications(): Result<List<IPOApplication>> {
        return try {
            val applications = apiService.getMyIpoApplications()
            Result.Success(applications)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getEtfInstruments(category: String? = null, query: String? = null): Result<List<ETFInstrument>> {
        return try {
            val etfs = apiService.getEtfInstruments(category = category, query = query)
            Result.Success(etfs)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    // ==================== MARKET HEATMAP ====================
    suspend fun getMarketHeatmap(wakeOnFailure: Boolean = true): Result<MarketHeatmap> {
        return try {
            Result.Success(apiService.getMarketHeatmap())
        } catch (first: Exception) {
            if (!wakeOnFailure) {
                return Result.Error(
                    first.message
                        ?: "Heatmap unavailable. Retry in a moment."
                )
            }
            // If the host is asleep, a short wake ping then one heatmap retry.
            return try {
                warmMarketBackend()
                Result.Success(apiService.getMarketHeatmap())
            } catch (second: Exception) {
                Result.Error(
                    second.message
                        ?: first.message
                        ?: "Heatmap unavailable. Retry in a moment."
                )
            }
        }
    }

    suspend fun getMarketScanner(
        mode: String = "long_term",
        limit: Int = 30,
        forceRefresh: Boolean = false,
    ): Result<ScannerResponse> {
        return try {
            val normalizedMode = when (mode) {
                "swing", "high_quality", "momentum", "value", "custom", "quality_screen" -> mode
                else -> "long_term"
            }
            val pageSize = if (normalizedMode == "custom") 40 else limit.coerceIn(5, 40)
            val response = try {
                apiService.getMarketScanner(
                    mode = normalizedMode,
                    limit = pageSize,
                    forceRefresh = forceRefresh,
                )
            } catch (first: ClassCastException) {
                // Retrofit 2.10 can leave a lock Object in the method cache after a
                // failed first parse; Retry then shows "Object cannot be cast to ServiceMethod".
                RetrofitClient.rebuildMainApiService()
                apiService.getMarketScanner(
                    mode = normalizedMode,
                    limit = pageSize,
                    forceRefresh = forceRefresh,
                )
            }
            Result.Success(response)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val raw = e.message.orEmpty()
            val friendly = if (
                e is ClassCastException ||
                e is IllegalArgumentException ||
                raw.contains("ServiceMethod", ignoreCase = true) ||
                raw.contains("Unable to create converter", ignoreCase = true)
            ) {
                "Scanner failed to start. Close BYSEL fully and open Scanner again."
            } else {
                raw.ifBlank { "Scanner unavailable. Retry in a moment." }
            }
            Result.Error(friendly)
        }
    }

    suspend fun getLiveScans(
        mode: String,
        limit: Int = 20,
        forceRefresh: Boolean = false,
    ): Result<LiveScanResponse> {
        return try {
            Result.Success(apiService.getLiveScans(mode = mode, limit = limit, forceRefresh = forceRefresh))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Error(e.message.orEmpty().ifBlank { "Live scans unavailable. Retry in a moment." })
        }
    }

    suspend fun getFoScans(forceRefresh: Boolean = false): Result<FoScanResponse> {
        return try {
            Result.Success(apiService.getFoScans(forceRefresh = forceRefresh))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Error(e.message.orEmpty().ifBlank { "F&O scans unavailable. Retry in a moment." })
        }
    }

    suspend fun getFoPerformance(): Result<FoPerformanceResponse> {
        return try {
            Result.Success(apiService.getFoPerformance())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Error(e.message.orEmpty().ifBlank { "Track record unavailable. Retry in a moment." })
        }
    }

    suspend fun getScreensMeta(): Result<ScreensMetaResponse> {
        return try {
            Result.Success(apiService.getScreensMeta())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Error(e.message.orEmpty().ifBlank { "Screen builder unavailable." })
        }
    }

    suspend fun runCustomScreen(definition: ScreenDefinitionModel): Result<CustomScreenRunResponse> {
        return try {
            Result.Success(apiService.runCustomScreen(definition))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: retrofit2.HttpException) {
            val detail = try {
                e.response()?.errorBody()?.string()?.substringAfter("detail\":\"")?.substringBefore("\"")
            } catch (_: Exception) { null }
            Result.Error(detail ?: "This screen could not run. Check the filters.")
        } catch (e: Exception) {
            Result.Error(e.message.orEmpty().ifBlank { "Screen run failed. Retry in a moment." })
        }
    }

    suspend fun getSavedScreens(): Result<List<SavedScreenModel>> {
        return try {
            Result.Success(apiService.getSavedScreens())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Error(e.message.orEmpty().ifBlank { "Saved screens unavailable." })
        }
    }

    suspend fun saveCustomScreen(definition: ScreenDefinitionModel): Result<SavedScreenModel> {
        return try {
            Result.Success(apiService.saveCustomScreen(definition))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Error(e.message.orEmpty().ifBlank { "Could not save the screen." })
        }
    }

    suspend fun deleteCustomScreen(screenId: Int): Result<Boolean> {
        return try {
            apiService.deleteCustomScreen(screenId)
            Result.Success(true)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Error(e.message.orEmpty().ifBlank { "Could not delete the screen." })
        }
    }

    suspend fun getFiiDii(forceRefresh: Boolean = false): Result<FiiDiiResponse> {
        return try {
            Result.Success(apiService.getFiiDii(forceRefresh))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Error(e.message.orEmpty().ifBlank { "Flows unavailable." })
        }
    }

    suspend fun getDeals(forceRefresh: Boolean = false): Result<DealsResponse> {
        return try {
            Result.Success(apiService.getDeals(forceRefresh))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Error(e.message.orEmpty().ifBlank { "Deals unavailable." })
        }
    }

    suspend fun getDelivery(forceRefresh: Boolean = false): Result<DeliveryResponse> {
        return try {
            Result.Success(apiService.getDelivery(forceRefresh))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Error(e.message.orEmpty().ifBlank { "Delivery data unavailable." })
        }
    }

    suspend fun getMarketValuation(forceRefresh: Boolean = false): Result<ValuationResponse> {
        return try {
            Result.Success(apiService.getMarketValuation(forceRefresh))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Error(e.message.orEmpty().ifBlank { "Valuation unavailable." })
        }
    }

    suspend fun getScannerXray(symbol: String): Result<ScannerRow> {
        return try {
            val key = normalizeSymbol(symbol)
            if (key.isBlank()) return Result.Error("Missing symbol")
            Result.Success(apiService.getScannerXray(key))
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getScannerScoreHistory(symbol: String, days: Int = 90): Result<ScoreHistoryResponse> {
        return try {
            val key = normalizeSymbol(symbol)
            if (key.isBlank()) return Result.Error("Missing symbol")
            val window = if (days <= 30) 30 else 90
            Result.Success(apiService.getScannerScoreHistory(key, window))
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getSectorDetail(sectorName: String): Result<HeatmapSector> {
        return try {
            val sector = apiService.getSectorDetail(sectorName)
            Result.Success(sector)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getSignalLabBuckets(
        limitPerBucket: Int = 8,
        forceRefresh: Boolean = false,
    ): Result<SignalLabBucketsResponse> {
        return try {
            val normalizedLimit = limitPerBucket.coerceIn(3, 20)
            val response = apiService.getSignalLabBuckets(
                limitPerBucket = normalizedLimit,
                forceRefresh = forceRefresh,
            )
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    // ==================== ADVANCED ORDER ENGINE ====================
    suspend fun placeAdvancedOrder(request: AdvancedOrderRequest): Result<AdvancedOrderResponse> {
        return try {
            val response = apiService.placeAdvancedOrder(request)
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun createTriggerOrder(request: AdvancedOrderRequest): Result<TriggerOrderSummary> {
        return try {
            val response = apiService.createTriggerOrder(request)
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getTriggerOrders(): Result<List<TriggerOrderSummary>> {
        return try {
            val response = apiService.getTriggerOrders()
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun evaluateTriggerOrders(symbols: List<String> = emptyList()): Result<TriggerEvaluationResponse> {
        return try {
            val symbolQuery = symbols.joinToString(",").takeIf { it.isNotBlank() }
            val response = apiService.evaluateTriggers(symbolQuery)
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun createBasketOrder(request: BasketOrderRequest): Result<BasketOrderResponse> {
        return try {
            val response = apiService.createBasketOrder(request)
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getBasketOrders(): Result<List<BasketOrderResponse>> {
        return try {
            val response = apiService.getBasketOrders()
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun executeBasketOrder(basketId: Int): Result<BasketOrderResponse> {
        return try {
            val response = apiService.executeBasketOrder(basketId)
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    // ==================== DERIVATIVES INTELLIGENCE ====================
    suspend fun getOptionChain(symbol: String, expiry: String): Result<OptionChainResponse> {
        return try {
            val response = apiService.getOptionChain(symbol = symbol, expiry = expiry)
            if (response.contracts.isEmpty() || response.source.equals("missing", ignoreCase = true)) {
                // The exchange often blocks the chain while still serving the
                // underlying print. Fall back to the teaching board anchored to
                // that real spot rather than dead-ending the learner on an error.
                Result.Success(
                    TeachingOptionChain.build(
                        symbol = symbol,
                        expiry = expiry,
                        liveSpot = response.spot.takeIf { it > 0.0 },
                    )
                )
            } else {
                Result.Success(response)
            }
        } catch (e: Exception) {
            // Network/HTTP failure: still give a usable classroom chain.
            Result.Success(
                TeachingOptionChain.build(
                    symbol = symbol,
                    expiry = expiry,
                    liveSpot = null,
                )
            )
        }
    }

    suspend fun practiceOption(request: PaperOptionPracticeRequest): Result<OrderResponse> {
        return try {
            val response = apiService.practiceOption(request)
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(
                NetworkErrorMessages.forException(
                    e,
                    "Couldn't book this paper option. Check practice cash and retry.",
                )
            )
        }
    }

    suspend fun practiceFuture(request: PaperFuturePracticeRequest): Result<OrderResponse> {
        return try {
            val response = apiService.practiceFuture(request)
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(
                NetworkErrorMessages.forException(
                    e,
                    "Couldn't book this paper future. Check practice cash and retry.",
                )
            )
        }
    }

    suspend fun previewStrategy(request: StrategyPreviewRequest): Result<StrategyPreviewResponse> {
        return try {
            val response = apiService.previewStrategy(request)
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(
                NetworkErrorMessages.forException(
                    e,
                    "Couldn't preview this paper recipe. Check the legs and retry.",
                )
            )
        }
    }

    suspend fun getFuturesContracts(symbol: String): Result<FuturesContractsResponse> {
        return try {
            val response = apiService.getFuturesContracts(symbol = symbol)
            if (response.contracts.isEmpty() || response.source.equals("missing", ignoreCase = true)) {
                // Same reasoning as the option chain: keep the paper-trading path
                // usable on a teaching board anchored to whatever spot we got.
                Result.Success(
                    TeachingFutures.build(
                        symbol = symbol,
                        liveSpot = response.spot.takeIf { it > 0.0 },
                    )
                )
            } else {
                Result.Success(response)
            }
        } catch (e: Exception) {
            Result.Success(TeachingFutures.build(symbol = symbol, liveSpot = null))
        }
    }

    suspend fun previewFuturesTicket(request: FuturesTicketPreviewRequest): Result<FuturesTicketPreviewResponse> {
        return try {
            val response = apiService.previewFuturesTicket(request)
            Result.Success(response)
        } catch (e: Exception) {
            // Keep the paper ticket usable on the teaching board rather than
            // leaving the learner with a dead end.
            try {
                Result.Success(
                    TeachingFutures.preview(
                        request,
                        TeachingFutures.build(symbol = request.symbol, liveSpot = null),
                    )
                )
            } catch (_: Exception) {
                Result.Error(
                    NetworkErrorMessages.forException(
                        e,
                        "The exchange futures contract did not load, so this paper ticket has no price.",
                    )
                )
            }
        }
    }

    // ==================== WEALTH OS ====================
    suspend fun addFamilyMember(request: FamilyMemberRequest): Result<FamilyMemberSummary> {
        return try {
            val response = apiService.addFamilyMember(request)
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getFamilyDashboard(): Result<FamilyDashboardResponse> {
        return try {
            val response = apiService.getFamilyDashboard()
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun createGoal(request: GoalPlanRequest): Result<GoalPlanResponse> {
        return try {
            val response = apiService.createGoal(request)
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getGoals(): Result<List<GoalPlanResponse>> {
        return try {
            val response = apiService.getGoals()
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun linkGoalInvestment(goalId: Int, request: GoalLinkRequest): Result<GoalPlanResponse> {
        return try {
            val response = apiService.linkGoalInvestment(goalId, request)
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    // ==================== AI COPILOT ====================
    suspend fun getPreTradeEstimate(
        order: AdvancedOrderRequest,
        walletBalance: Double? = null,
        marketOpen: Boolean? = null,
    ): Result<PreTradeEstimateResponse> {
        return try {
            val response = apiService.getPreTradeEstimate(
                PreTradeEstimateRequest(
                    order = order,
                    walletBalance = walletBalance,
                    marketOpen = marketOpen,
                )
            )
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun preTradeCopilot(
        order: AdvancedOrderRequest,
        walletBalance: Double? = null,
        marketOpen: Boolean? = null,
    ): Result<CopilotSignal> {
        return try {
            val response = apiService.getPreTradeCopilot(
                CopilotPreTradeRequest(
                    order = order,
                    walletBalance = walletBalance,
                    marketOpen = marketOpen,
                )
            )
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun postTradeCopilot(orderId: Int, note: String? = null): Result<CopilotPostTradeResponse> {
        return try {
            val response = apiService.getPostTradeCopilot(CopilotPostTradeRequest(orderId = orderId, note = note))
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun portfolioCopilotActions(): Result<CopilotPortfolioActionsResponse> {
        return try {
            val response = apiService.getPortfolioCopilotActions()
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getOrderByTrace(traceId: String): Result<OrderTraceLookupResponse> {
        return try {
            val response = apiService.getOrderByTrace(traceId.trim())
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getInvestorPortfolios(): Result<List<InvestorPortfolio>> {
        return try {
            val response = apiService.getInvestorPortfolios()
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }

    suspend fun getInvestorPortfolioInsights(
        maxChangesPerInvestor: Int = 3,
        ideaLimit: Int = 8,
    ): Result<InvestorPortfolioInsightsResponse> {
        return try {
            val response = apiService.getInvestorPortfolioInsights(
                maxChangesPerInvestor = maxChangesPerInvestor.coerceIn(1, 8),
                ideaLimit = ideaLimit.coerceIn(3, 20),
            )
            Result.Success(response)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Unknown error")
        }
    }
}

sealed class Result<out T> {
    object Loading : Result<Nothing>()
    data class Success<T>(val data: T) : Result<T>()
    data class Error(val message: String) : Result<Nothing>()
}
