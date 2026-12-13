package com.bysel.trader.ui.screens
import com.bysel.trader.ui.format.usFmt

import com.bysel.trader.R
import androidx.compose.ui.res.stringResource

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.bysel.trader.data.WatchlistSymbols
import com.bysel.trader.utils.MarketSession
import com.bysel.trader.ui.format.formatInr
import com.bysel.trader.ui.format.formatSignedPct
import com.bysel.trader.data.models.Quote
import com.bysel.trader.data.models.MarketStatus
import com.bysel.trader.data.models.StockSearchResult
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.bysel.trader.ui.components.appOutlinedTextFieldColors
import com.bysel.trader.ui.components.filterDecimalInput
import com.bysel.trader.ui.components.filterDigitsOnly
import com.bysel.trader.ui.components.PaperPositionSizeHelper
import com.bysel.trader.ui.components.FnoLiteracyMode
import com.bysel.trader.ui.components.FnoLiteracyPrimer
import com.bysel.trader.ui.components.HabitLiteracyCatalog
import com.bysel.trader.ui.components.InfoChip
import com.bysel.trader.ui.components.basisPlainEnglish
import com.bysel.trader.ui.theme.AnimatedAmountText
import com.bysel.trader.ui.theme.LocalAppTheme
import com.bysel.trader.ui.theme.ScreenHeader
import com.bysel.trader.ui.theme.TickPriceText
import com.bysel.trader.ui.theme.MarqueeText
import com.bysel.trader.ui.theme.TradeActionButton
import com.bysel.trader.ui.theme.animatedChangeColor
import com.bysel.trader.ui.theme.byselCardBorder
import com.bysel.trader.ui.theme.byselCardColors
import com.bysel.trader.ui.theme.byselCardElevation
import com.bysel.trader.ui.components.PullToRefreshBox
import com.bysel.trader.ui.components.CompactFilterChip
import com.bysel.trader.ui.components.exclusiveHorizontalScroll
import com.bysel.trader.ui.components.preferVerticalScroll
import com.bysel.trader.ui.components.BindToList
import com.bysel.trader.ui.components.HideOnScrollState
import com.bysel.trader.ui.components.rememberHideOnScrollState
import androidx.compose.animation.animateContentSize
import com.bysel.trader.ui.components.TraceAwareErrorSnackbar
import com.bysel.trader.ui.components.OrderRejectionBanner
import com.bysel.trader.ui.components.RejectionCategory
import com.bysel.trader.ui.components.resolveRejection
import com.bysel.trader.ui.components.StockNotesIcon
import com.bysel.trader.ui.components.StockNotesPreviewText
import com.bysel.trader.ui.components.WatchlistSortMode
import com.bysel.trader.ui.components.sortedByWatchlistMode
import com.bysel.trader.viewmodel.TradingViewModel
import com.bysel.trader.viewmodel.isDerivativesFormMessage
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.saveable.rememberSaveable
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private fun formatVolume(v: Long?): String {
    if (v == null) return "N/A"
    return when {
        v >= 1_000_000 -> usFmt("%.2fM", v / 1_000_000.0)
        v >= 1_000 -> usFmt("%.1fK", v / 1_000.0)
        else -> v.toString()
    }
}

private fun formatCurrency(value: Double): String = formatInr(value)

/** Tape facts from the quote — not a buy/sell signal or model score. */
private fun tapeFlagsForQuote(quote: Quote): List<String> {
    val flags = mutableListOf<String>()
    val spreadPct = if (quote.bid != null && quote.ask != null && quote.last > 0.0) {
        ((quote.ask - quote.bid) / quote.last) * 100.0
    } else {
        0.0
    }
    val intradayRangePct = if (quote.dayHigh != null && quote.dayLow != null && quote.last > 0.0) {
        ((quote.dayHigh - quote.dayLow) / quote.last) * 100.0
    } else {
        0.0
    }
    val volumeRatio = if (quote.volume != null && quote.avgVolume != null && quote.avgVolume > 0) {
        quote.volume.toDouble() / quote.avgVolume
    } else {
        null
    }
    if (abs(quote.pctChange) >= 2.0) flags.add("Move ${formatSignedPct(quote.pctChange)}")
    if (intradayRangePct >= 3.0) flags.add("Range ${usFmt("%.1f", intradayRangePct)}%")
    if (volumeRatio != null && volumeRatio >= 1.5) flags.add("${usFmt("%.1f", volumeRatio)}x vol")
    if (spreadPct >= 0.35) flags.add("Wide spread")
    if (flags.isEmpty()) flags.add("Quiet tape")
    return flags
}

private data class TradeWorkspaceTab(
    @androidx.annotation.StringRes val title: Int,
    @androidx.annotation.StringRes val caption: Int,
)

private val TRADE_WORKSPACE_TABS = listOf(
    TradeWorkspaceTab(R.string.trade_tab_spot, R.string.trade_tab_spot_caption),
    TradeWorkspaceTab(R.string.trade_tab_options, R.string.trade_tab_options_caption),
    TradeWorkspaceTab(R.string.trade_tab_futures, R.string.trade_tab_futures_caption),
)

@Composable
private fun PracticeWalletChip(
    walletBalance: Double,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    AssistChip(
        onClick = onClick,
        modifier = modifier.height(if (compact) 28.dp else 36.dp),
        label = {
            if (walletBalance > 0.0) {
                AnimatedAmountText(
                    amount = walletBalance,
                    formatter = { "₹${usFmt("%,.0f", it)}" },
                    style = if (compact) {
                        MaterialTheme.typography.labelMedium
                    } else {
                        MaterialTheme.typography.labelLarge
                    },
                    color = LocalAppTheme.current.text,
                    fontWeight = FontWeight.Bold,
                )
            } else {
                Text(
                    "Add credit",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        leadingIcon = if (compact) {
            null
        } else {
            {
                Icon(
                    Icons.Filled.AccountBalanceWallet,
                    contentDescription = "Practice wallet",
                    modifier = Modifier.size(18.dp),
                    tint = LocalAppTheme.current.primary,
                )
            }
        },
        colors = AssistChipDefaults.assistChipColors(
            containerColor = LocalAppTheme.current.primary.copy(alpha = 0.14f),
            labelColor = LocalAppTheme.current.text,
            leadingIconContentColor = LocalAppTheme.current.primary,
        ),
    )
}

@Composable
fun TradingScreen(
    isLoading: Boolean,
    error: String?,
    walletBalance: Double,
    marketStatus: MarketStatus?,
    onBuy: (String, Int) -> Unit,
    onSell: (String, Int) -> Unit,
    onRefresh: () -> Unit,
    onAddPracticeCredit: (Double) -> Unit = {},
    onErrorDismiss: () -> Unit,
    onTraceSupportLookup: ((String) -> Unit)? = null,
    openAddFundsRequest: Boolean = false,
    onOpenAddFundsConsumed: () -> Unit = {},
    isActive: Boolean = true,
    viewModel: com.bysel.trader.viewmodel.TradingViewModel,
    onAskAi: (String) -> Unit = { viewModel.askAi(it) },
    onOpenSearch: (() -> Unit)? = null,
    onOpenWatchlists: (() -> Unit)? = null,
    onOpenAdvancedOrders: () -> Unit = {},
    onOpenJournal: (() -> Unit)? = null,
) {
    // Only warm the full quote universe while Trade is the active pager page
    // (adjacent pages stay composed via beyondBoundsPageCount).
    LaunchedEffect(viewModel, isActive) {
        if (isActive) {
            // Do not stop the app-wide stream on leave — Home/Watchlist keep using it.
            viewModel.ensureWatchlistLoaded()
            viewModel.startFastRefresh()
            viewModel.loadAllQuotes()
        }
    }
    // Prefetch browse catalog as soon as Trade is visible (not only when + Add opens).
    LaunchedEffect(isActive) {
        if (isActive) viewModel.ensureSymbolCatalogLoaded()
    }
    val liveQuotes by viewModel.quotes.collectAsStateWithLifecycle()
    val watchlistSymbols by viewModel.watchlist.collectAsStateWithLifecycle()
    val holdings by viewModel.holdings.collectAsStateWithLifecycle()
    val selectedQuote by viewModel.selectedQuote.collectAsStateWithLifecycle()
    val journalSeed by viewModel.journalSeed.collectAsStateWithLifecycle()
    var tradeSheetQuote by remember { mutableStateOf<Quote?>(null) }
    // AI Trade Coach Dialog
    val tradeCoachTip by viewModel.tradeCoachTip.collectAsStateWithLifecycle()
    if (tradeCoachTip != null) {
        Dialog(
            onDismissRequest = { viewModel.clearTradeCoachTip() },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .clickable { viewModel.clearTradeCoachTip() },
                )
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = LocalAppTheme.current.card,
                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Coach says…", fontWeight = FontWeight.Bold, color = LocalAppTheme.current.text)
                        Text(tradeCoachTip ?: "", color = LocalAppTheme.current.text)
                        Button(
                            onClick = { viewModel.clearTradeCoachTip() },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Got it")
                        }
                    }
                }
            }
        }
    }
    var showAddFundsDialog by remember { mutableStateOf(false) }

    LaunchedEffect(openAddFundsRequest) {
        if (openAddFundsRequest) {
            showAddFundsDialog = true
            onOpenAddFundsConsumed()
        }
    }
    var selectedWorkspaceIndex by rememberSaveable { mutableIntStateOf(0) }
    val pendingTradeWorkspace by viewModel.pendingTradeWorkspace.collectAsStateWithLifecycle()
    LaunchedEffect(pendingTradeWorkspace) {
        val index = pendingTradeWorkspace ?: return@LaunchedEffect
        selectedWorkspaceIndex = index
        viewModel.clearPendingTradeWorkspace()
    }

    fun openTradeSheet(quote: Quote) {
        tradeSheetQuote = quote
        viewModel.selectQuoteForTrade(quote)
    }

    fun openTradeSheet(symbol: String) {
        val normalizedSymbol = WatchlistSymbols.normalize(symbol)
        if (normalizedSymbol.isBlank()) {
            return
        }
        val live = WatchlistSymbols.findQuote(liveQuotes, normalizedSymbol)
        val holding = holdings.firstOrNull { WatchlistSymbols.matches(it.symbol, normalizedSymbol) }
        val seedPrice = when {
            live != null && live.last > 0.0 -> live.last
            holding != null && holding.last > 0.0 -> holding.last
            holding != null && holding.avgPrice > 0.0 -> holding.avgPrice
            else -> 0.0
        }
        val seed = live?.takeIf { it.last > 0.0 } ?: Quote(
            symbol = normalizedSymbol,
            last = seedPrice,
            pctChange = live?.pctChange ?: 0.0,
        )
        tradeSheetQuote = seed
        viewModel.selectQuoteForTrade(seed)
    }

    val sheetQuote = tradeSheetQuote?.let { seed ->
        selectedQuote?.takeIf { WatchlistSymbols.matches(it.symbol, seed.symbol) } ?: seed
    }
    sheetQuote?.let { ticketQuote ->
        key(WatchlistSymbols.normalize(ticketQuote.symbol)) {
            TradeBottomSheet(
                quote = ticketQuote,
                walletBalance = walletBalance,
                marketStatus = marketStatus,
                onDismiss = {
                    tradeSheetQuote = null
                    viewModel.clearPreTradeCopilotSignal()
                },
                onBuy = { qty -> onBuy(ticketQuote.symbol, qty) },
                onSell = { qty -> onSell(ticketQuote.symbol, qty) },
                onTraceSupportLookup = onTraceSupportLookup,
                onAddFunds = { showAddFundsDialog = true },
                onOpenSearch = onOpenSearch,
                viewModel = viewModel,
            )
        }
    }

    if (showAddFundsDialog) {
        AddFundsDialog(
            onDismiss = { showAddFundsDialog = false },
            onAddPracticeCredit = { amount ->
                onAddPracticeCredit(amount)
                showAddFundsDialog = false
            },
        )
    }

    val hideOnScroll = rememberHideOnScrollState()
    LaunchedEffect(selectedWorkspaceIndex) {
        if (selectedWorkspaceIndex != 0) hideOnScroll.updateExpanded(true)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LocalAppTheme.current.surface)
    ) {
        AnimatedVisibility(
            visible = hideOnScroll.expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                colors = byselCardColors(),
                elevation = byselCardElevation(),
                border = byselCardBorder(),
                shape = MaterialTheme.shapes.medium,
            ) {
                ScreenHeader(
                    title = "Practice",
                    subtitle = when {
                        marketStatus?.isOpen == true -> "Practice cash · session open"
                        marketStatus != null -> "Practice cash · session closed"
                        else -> "Practice cash"
                    },
                    compact = true,
                    modifier = Modifier.padding(14.dp),
                    trailing = {
                        PracticeWalletChip(
                            walletBalance = walletBalance,
                            onClick = { showAddFundsDialog = true },
                        )
                    },
                )
            }
        }

        val seed = journalSeed
        if (!seed.isNullOrBlank() && onOpenJournal != null) {
            TextButton(
                onClick = { onOpenJournal() },
                modifier = Modifier.padding(horizontal = 8.dp),
            ) {
                Text("Write the journal line for $seed")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ScrollableTabRow(
                selectedTabIndex = selectedWorkspaceIndex,
                modifier = Modifier
                    .weight(1f)
                    .exclusiveHorizontalScroll(),
                edgePadding = 8.dp,
                containerColor = LocalAppTheme.current.surface,
                contentColor = LocalAppTheme.current.text,
                divider = {}
            ) {
                TRADE_WORKSPACE_TABS.forEachIndexed { index, tab ->
                    Tab(
                        selected = selectedWorkspaceIndex == index,
                        onClick = { selectedWorkspaceIndex = index },
                        text = {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    androidx.compose.ui.res.stringResource(tab.title),
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = if (hideOnScroll.expanded) 14.sp else 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (hideOnScroll.expanded) {
                                    Text(
                                        androidx.compose.ui.res.stringResource(tab.caption),
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    )
                }
            }
            if (!hideOnScroll.expanded) {
                PracticeWalletChip(
                    walletBalance = walletBalance,
                    onClick = { showAddFundsDialog = true },
                    compact = true,
                    modifier = Modifier.padding(end = 8.dp),
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxSize()
        ) {
            AnimatedContent(
                targetState = selectedWorkspaceIndex,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    fadeIn(tween(160)) togetherWith fadeOut(tween(100)) using
                        SizeTransform(clip = false) { _, _ -> snap() }
                },
                label = "tradeWorkspace",
            ) { workspace ->
                Box(modifier = Modifier.fillMaxSize()) {
                when (workspace) {
                    0 -> SpotTradingWorkspace(
                        isLoading = isLoading,
                        error = error,
                        marketStatus = marketStatus,
                        onRefresh = onRefresh,
                        onErrorDismiss = onErrorDismiss,
                        onTraceSupportLookup = onTraceSupportLookup,
                        onSelectQuote = { openTradeSheet(it) },
                        onOpenSymbol = { symbol -> openTradeSheet(symbol) },
                        onOpenAdvancedWorkspace = onOpenAdvancedOrders,
                        onOpenDerivativesWorkspace = { selectedWorkspaceIndex = 1 },
                        onOpenSearch = onOpenSearch,
                        onOpenWatchlists = onOpenWatchlists,
                        hideOnScroll = hideOnScroll,
                        viewModel = viewModel,
                    )
                    1 -> DerivativesIntelligenceScreen(viewModel, onAskAi = onAskAi)
                    else -> FuturesRadarScreen(
                        viewModel = viewModel,
                        quotes = liveQuotes,
                        marketStatus = marketStatus,
                        watchlistSymbols = watchlistSymbols,
                        onOpenSpotTrade = { openTradeSheet(it) },
                        onOpenOptions = { selectedWorkspaceIndex = 1 },
                        onOpenAdvanced = onOpenAdvancedOrders,
                        onAskAi = onAskAi,
                    )
                }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun SpotTradingWorkspace(
    isLoading: Boolean,
    error: String?,
    marketStatus: MarketStatus?,
    onRefresh: () -> Unit,
    onErrorDismiss: () -> Unit,
    onTraceSupportLookup: ((String) -> Unit)? = null,
    onSelectQuote: (Quote) -> Unit,
    onOpenSymbol: (String) -> Unit,
    onOpenAdvancedWorkspace: () -> Unit,
    @Suppress("UNUSED_PARAMETER")
    onOpenDerivativesWorkspace: () -> Unit,
    onOpenSearch: (() -> Unit)? = null,
    onOpenWatchlists: (() -> Unit)? = null,
    hideOnScroll: HideOnScrollState,
    viewModel: TradingViewModel,
) {
    var showAddWatchlistDialog by remember { mutableStateOf(false) }
    var watchSearchQuery by remember { mutableStateOf("") }
    var boardModeWatchlist by rememberSaveable { mutableStateOf(true) }
    var sortModeName by rememberSaveable { mutableStateOf(WatchlistSortMode.MOVE.name) }
    val sortMode = remember(sortModeName) {
        runCatching { WatchlistSortMode.valueOf(sortModeName) }.getOrDefault(WatchlistSortMode.MOVE)
    }
    var pendingRemoveSymbol by remember { mutableStateOf<String?>(null) }
    val watchlistBoard by viewModel.watchlistBoard.collectAsStateWithLifecycle()
    val watchlistSymbols by viewModel.watchlist.collectAsStateWithLifecycle()
    LaunchedEffect(error) {
        if (error != null && isDerivativesFormMessage(error)) {
            onErrorDismiss()
        }
    }
    val activeWatchlist = watchlistBoard.active
    val activeWatchlistSymbols = remember(activeWatchlist, watchlistSymbols) {
        WatchlistSymbols.normalizeAll(activeWatchlist?.symbols ?: watchlistSymbols)
    }
    val activeWatchlistName = activeWatchlist?.name?.ifBlank { "My list" } ?: "My list"
    val symbolCatalog by viewModel.symbolCatalog.collectAsStateWithLifecycle()
    val symbolCatalogLoading by viewModel.symbolCatalogLoading.collectAsStateWithLifecycle()
    val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()
    val isSearching by viewModel.isSearching.collectAsStateWithLifecycle()
    val liveQuotes by viewModel.quotes.collectAsStateWithLifecycle()
    val watchlistQuotes = remember(activeWatchlistSymbols, liveQuotes, sortMode) {
        activeWatchlistSymbols
            .mapNotNull { sym -> WatchlistSymbols.findQuote(liveQuotes, sym) }
            .distinctBy { WatchlistSymbols.normalize(it.symbol) }
            .sortedByWatchlistMode(sortMode)
    }
    val missingWatchlistSymbols = remember(activeWatchlistSymbols, liveQuotes) {
        activeWatchlistSymbols.filter { WatchlistSymbols.findQuote(liveQuotes, it) == null }
    }
    val watchlistSyncError by viewModel.watchlistSyncError.collectAsStateWithLifecycle()
    val lastQuoteUpdateAt by viewModel.lastQuoteUpdateAt.collectAsStateWithLifecycle()
    val streamHealth by viewModel.streamHealth.collectAsStateWithLifecycle()
    val statusNow by produceState(initialValue = System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1000)
        }
    }
    val marketTapeOpen = marketStatus?.isOpen == true || MarketSession.isOpen(statusNow)
    val quoteFreshnessLabel = remember(lastQuoteUpdateAt, statusNow, marketTapeOpen) {
        val ageSec = if (lastQuoteUpdateAt <= 0L) {
            Long.MAX_VALUE
        } else {
            ((statusNow - lastQuoteUpdateAt) / 1000L).coerceAtLeast(0L)
        }
        if (!marketTapeOpen) {
            when {
                lastQuoteUpdateAt <= 0L -> "NSE closed"
                ageSec < 60L -> "Closed · last print just now"
                ageSec < 3600L -> "Closed · last print ${ageSec / 60}m ago"
                else -> "Closed · last print ${ageSec / 3600}h ago"
            }
        } else if (lastQuoteUpdateAt <= 0L) {
            "Syncing..."
        } else {
            when {
                ageSec <= 4L -> "Live • just now"
                ageSec < 60L -> "Live • ${ageSec}s ago"
                ageSec < 600L -> "Delayed • ${ageSec / 60}m ago"
                else -> "Stale • ${ageSec / 60}m ago"
            }
        }
    }
    val quoteFreshnessColor = if (!marketTapeOpen) {
        LocalAppTheme.current.textSecondary
    } else if (lastQuoteUpdateAt <= 0L) {
        LocalAppTheme.current.caution
    } else {
        val ageSec = ((statusNow - lastQuoteUpdateAt) / 1000L).coerceAtLeast(0L)
        when {
            ageSec <= 4L -> LocalAppTheme.current.positive
            ageSec < 60L -> LocalAppTheme.current.primary
            ageSec < 600L -> LocalAppTheme.current.caution
            else -> LocalAppTheme.current.negative
        }
    }
    val watchlistListState = rememberLazyListState()
    val liveBoardListState = rememberLazyListState()
    val activeListState = if (boardModeWatchlist) watchlistListState else liveBoardListState
    hideOnScroll.BindToList(activeListState)

    LaunchedEffect(showAddWatchlistDialog) {
        if (showAddWatchlistDialog) {
            viewModel.ensureSymbolCatalogLoaded()
        } else {
            viewModel.clearSearchResults()
        }
    }

    // Live /search while typing — catalog-only filter fails when /symbols didn't load
    // (or for names ranked better by the search API, e.g. "kaynes" → KAYNES).
    LaunchedEffect(showAddWatchlistDialog, watchSearchQuery) {
        if (!showAddWatchlistDialog) return@LaunchedEffect
        val q = watchSearchQuery.trim()
        if (q.isBlank()) {
            viewModel.clearSearchResults()
        } else {
            viewModel.searchStocks(q)
        }
    }

    val popularWatchlistPicks = remember {
        listOf(
            "RELIANCE", "TCS", "INFY", "HDFCBANK", "ICICIBANK",
            "SBIN", "BHARTIARTL", "ITC", "LT", "AXISBANK",
            "BAJFINANCE", "HINDUNILVR", "KOTAKBANK", "ASIANPAINT", "MARUTI",
            "WIPRO", "TITAN", "NTPC", "POWERGRID", "ULTRACEMCO",
        )
    }

    val popularFallback = remember(popularWatchlistPicks) {
        popularWatchlistPicks.map { sym ->
            StockSearchResult(symbol = sym, name = sym, matchType = "popular")
        }
    }

    val browsableStocks = remember(watchSearchQuery, symbolCatalog, searchResults, popularFallback) {
        val query = watchSearchQuery.trim()
        if (query.isBlank()) {
            if (symbolCatalog.isEmpty()) {
                // Never leave the sheet empty while /symbols loads or fails.
                popularFallback
            } else {
                val popularSet = popularWatchlistPicks.toSet()
                val popular = popularWatchlistPicks.mapNotNull { sym ->
                    symbolCatalog.firstOrNull { it.symbol.equals(sym, ignoreCase = true) }
                }
                val rest = symbolCatalog.filterNot { it.symbol.uppercase() in popularSet }
                popular + rest
            }
        } else {
            mergeWatchlistSearchResults(
                query = query,
                catalog = symbolCatalog,
                apiResults = searchResults,
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LocalAppTheme.current.surface)
            .animateContentSize()
    ) {
        AnimatedVisibility(
            visible = hideOnScroll.expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = activeWatchlistName,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppTheme.current.text,
                    )
                    Text(
                        text = if (activeWatchlistSymbols.isEmpty()) {
                            "Search any listed NSE name to start tracking"
                        } else {
                            "${activeWatchlistSymbols.size} tracked · $quoteFreshnessLabel"
                        },
                        fontSize = 11.sp,
                        color = if (activeWatchlistSymbols.isEmpty()) {
                            LocalAppTheme.current.textSecondary
                        } else {
                            quoteFreshnessColor
                        },
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onOpenSearch != null) {
                        IconButton(onClick = onOpenSearch) {
                            Icon(
                                Icons.Filled.Search,
                                contentDescription = "Search stocks",
                                tint = LocalAppTheme.current.primary,
                            )
                        }
                    }
                    if (onOpenWatchlists != null) {
                        TextButton(onClick = onOpenWatchlists) {
                            Text("Lists", fontSize = 12.sp, maxLines = 1)
                        }
                    }
                    Button(
                        onClick = { showAddWatchlistDialog = true },
                        modifier = Modifier.height(36.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) {
                        Text("+ Add", fontSize = 12.sp)
                    }
                }
            }
        }

        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .exclusiveHorizontalScroll(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (watchlistBoard.lists.size > 1) {
                items(watchlistBoard.lists, key = { "list-${it.id}" }) { list ->
                    CompactFilterChip(
                        selected = boardModeWatchlist && list.id == watchlistBoard.activeId,
                        onClick = {
                            boardModeWatchlist = true
                            viewModel.setActiveWatchlist(list.id)
                        },
                        label = list.name,
                    )
                }
            } else {
            item(key = "board-mylist") {
                CompactFilterChip(
                    selected = boardModeWatchlist,
                    onClick = { boardModeWatchlist = true },
                    label = activeWatchlistName,
                )
            }
            }
            item(key = "board-live") {
                CompactFilterChip(
                    selected = !boardModeWatchlist,
                    onClick = { boardModeWatchlist = false },
                    label = "Live board",
                )
            }
            if (boardModeWatchlist && activeWatchlistSymbols.isNotEmpty()) {
                items(WatchlistSortMode.entries.toList(), key = { it.name }) { mode ->
                    CompactFilterChip(
                        selected = sortMode == mode,
                        onClick = { sortModeName = mode.name },
                        label = mode.label,
                    )
                }
            }
            if (hideOnScroll.expanded) {
                item(key = "health") {
                    StreamHealthPill(health = streamHealth)
                }
                item(key = "tools") {
                    TextButton(
                        onClick = onOpenAdvancedWorkspace,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text("Tools", fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }

        pendingRemoveSymbol?.let { symbol ->
            AlertDialog(
                onDismissRequest = { pendingRemoveSymbol = null },
                title = { Text("Remove from My Watchlist?") },
                text = { Text("$symbol will be taken off this device list.") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            viewModel.removeFromWatchlist(symbol)
                            pendingRemoveSymbol = null
                        }
                    ) { Text("Remove") }
                },
                dismissButton = {
                    TextButton(onClick = { pendingRemoveSymbol = null }) { Text("Keep") }
                },
            )
        }

        if (showAddWatchlistDialog) {
            AddToWatchlistSheet(
                query = watchSearchQuery,
                onQueryChange = { watchSearchQuery = it },
                stocks = browsableStocks,
                catalogLoading = symbolCatalogLoading,
                searching = isSearching,
                catalogSize = symbolCatalog.size,
                watchlistSymbols = activeWatchlistSymbols,
                onAdd = { symbol -> viewModel.addToWatchlist(symbol) },
                onRetryCatalog = { viewModel.ensureSymbolCatalogLoaded(force = true) },
                onDismiss = {
                    showAddWatchlistDialog = false
                    watchSearchQuery = ""
                    viewModel.clearSearchResults()
                },
            )
        }

        val hideTransientTimeout = watchlistQuotes.isNotEmpty() &&
            com.bysel.trader.data.repository.NetworkErrorMessages.isTransientQuoteMessage(error)
        if (error != null && !isDerivativesFormMessage(error) && !hideTransientTimeout) {
            TraceAwareErrorSnackbar(
                error = error,
                onDismiss = onErrorDismiss,
                onTraceAction = onTraceSupportLookup,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            )
        }

        if (boardModeWatchlist && watchlistSyncError != null) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                colors = CardDefaults.cardColors(
                    containerColor = LocalAppTheme.current.negative.copy(alpha = 0.14f)
                ),
                shape = RoundedCornerShape(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = watchlistSyncError ?: "",
                        fontSize = 12.sp,
                        color = LocalAppTheme.current.text,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { viewModel.retryWatchlistQuotes() }) {
                        Text("Retry", fontSize = 12.sp)
                    }
                    TextButton(onClick = { viewModel.clearWatchlistSyncError() }) {
                        Text("Dismiss", fontSize = 12.sp)
                    }
                }
            }
        }

        if (isLoading && watchlistQuotes.isEmpty() && !boardModeWatchlist) {
            Column(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                repeat(6) {
                    Card(modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp), colors = CardDefaults.cardColors(containerColor = LocalAppTheme.current.card), shape = RoundedCornerShape(12.dp)) {
                        Box(modifier = Modifier
                            .fillMaxWidth()
                            .height(80.dp)
                            .padding(16.dp)) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                Box(modifier = Modifier
                                    .fillMaxWidth(0.4f)
                                    .height(16.dp)
                                    .background(LocalAppTheme.current.mutedSurface))
                                Spacer(modifier = Modifier.height(8.dp))
                                Box(modifier = Modifier
                                    .fillMaxWidth(0.6f)
                                    .height(14.dp)
                                    .background(LocalAppTheme.current.mutedSurface.copy(alpha = 0.7f)))
                            }
                        }
                    }
                }
            }
        } else if (boardModeWatchlist) {
            // weight(1f) + bounded parent: LazyColumn must not measure unbounded
            // or it lays out every row and the parent clips — no downward scroll.
            PullToRefreshBox(
                isRefreshing = isLoading,
                onRefresh = onRefresh,
                enabled = true,
                modifier = Modifier
                    .weight(1f, fill = true)
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .preferVerticalScroll(),
            ) {
                if (activeWatchlistSymbols.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = "Your watchlist is empty",
                            fontWeight = FontWeight.Bold,
                            color = LocalAppTheme.current.text,
                            fontSize = 16.sp,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Add names from the full NSE catalog, then paper-trade from here.",
                            color = LocalAppTheme.current.textSecondary,
                            fontSize = 13.sp,
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = { showAddWatchlistDialog = true }) {
                            Text("Search & add stocks")
                        }
                        TextButton(onClick = { boardModeWatchlist = false }) {
                            Text("Open live board instead")
                        }
                    }
                } else {
                    LazyColumn(
                        state = watchlistListState,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp),
                        contentPadding = PaddingValues(bottom = 96.dp),
                    ) {
                        item(key = "spot_blotter") {
                            TradePracticeBlotter(
                                viewModel = viewModel,
                                onOpenSymbol = onOpenSymbol,
                            )
                        }
                        if (marketStatus != null) {
                            item(key = "spot_session") {
                                SpotSessionBanner(marketStatus = marketStatus)
                            }
                        }
                        items(watchlistQuotes, key = { WatchlistSymbols.normalize(it.symbol) }) { quote ->
                            key(WatchlistSymbols.normalize(quote.symbol)) {
                            val swipeDismissState = rememberSwipeToDismissBoxState(
                                confirmValueChange = { value ->
                                    if (value == SwipeToDismissBoxValue.EndToStart) {
                                        pendingRemoveSymbol = quote.symbol
                                    }
                                    false
                                }
                            )
                            SwipeToDismissBox(
                                state = swipeDismissState,
                                backgroundContent = {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 6.dp, vertical = 4.dp)
                                            .background(
                                                LocalAppTheme.current.negative.copy(alpha = 0.85f),
                                                RoundedCornerShape(12.dp)
                                            ),
                                        contentAlignment = Alignment.CenterEnd
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(end = 20.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(Icons.Filled.Delete, contentDescription = "Remove", tint = LocalAppTheme.current.onNegative, modifier = Modifier.size(20.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Remove", color = LocalAppTheme.current.onNegative, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                },
                                enableDismissFromStartToEnd = false,
                                enableDismissFromEndToStart = true,
                            ) {
                                TradingQuoteCard(quote) { onSelectQuote(quote) }
                            }
                            }
                        }
                        if (watchlistQuotes.isEmpty() && missingWatchlistSymbols.isEmpty()) {
                            item(key = "watchlist_sort_empty") {
                                Text(
                                    text = "Quotes are still loading for your saved list.",
                                    fontSize = 13.sp,
                                    color = LocalAppTheme.current.textSecondary,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        }
                        if (missingWatchlistSymbols.isNotEmpty()) {
                            items(missingWatchlistSymbols, key = { "missing_$it" }) { symbol ->
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    colors = byselCardColors(),
                                    elevation = byselCardElevation(),
                                    border = byselCardBorder(),
                                    shape = MaterialTheme.shapes.medium,
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = symbol,
                                                fontWeight = FontWeight.SemiBold,
                                                color = LocalAppTheme.current.text,
                                            )
                                            Text(
                                                text = "Quote unavailable · last saved name kept",
                                                fontSize = 12.sp,
                                                color = LocalAppTheme.current.textSecondary,
                                            )
                                        }
                                        TextButton(onClick = { viewModel.retryWatchlistQuotes() }) {
                                            Text("Retry", fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            val pagingItems = viewModel.quotesPagingFlow.collectAsLazyPagingItems()
            val watchlistSet = activeWatchlistSymbols.toSet()
            PullToRefreshBox(
                isRefreshing = isLoading || pagingItems.loadState.refresh is androidx.paging.LoadState.Loading,
                onRefresh = {
                    onRefresh()
                    pagingItems.refresh()
                },
                enabled = true,
                modifier = Modifier
                    .weight(1f, fill = true)
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .preferVerticalScroll(),
            ) {
                LazyColumn(
                    state = liveBoardListState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 8.dp),
                    contentPadding = PaddingValues(bottom = 96.dp),
                ) {
                    item(key = "live_blotter") {
                        TradePracticeBlotter(
                            viewModel = viewModel,
                            onOpenSymbol = onOpenSymbol,
                        )
                    }
                    if (marketStatus != null) {
                        item(key = "live_session") {
                            SpotSessionBanner(marketStatus = marketStatus)
                        }
                    }
                    items(
                        count = pagingItems.itemCount,
                        key = pagingItems.itemKey { it.symbol },
                    ) { index ->
                        val quote = pagingItems[index] ?: return@items
                        val isWatchlisted = quote.symbol.uppercase() in watchlistSet
                        if (isWatchlisted) {
                            val swipeDismissState = rememberSwipeToDismissBoxState(
                                confirmValueChange = { value ->
                                    if (value == SwipeToDismissBoxValue.EndToStart) {
                                        pendingRemoveSymbol = quote.symbol
                                    }
                                    false
                                }
                            )
                            SwipeToDismissBox(
                                state = swipeDismissState,
                                backgroundContent = {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 6.dp, vertical = 4.dp)
                                            .background(
                                                LocalAppTheme.current.negative.copy(alpha = 0.85f),
                                                RoundedCornerShape(12.dp)
                                            ),
                                        contentAlignment = Alignment.CenterEnd
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(end = 20.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(Icons.Filled.Delete, contentDescription = "Remove", tint = LocalAppTheme.current.onNegative, modifier = Modifier.size(20.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Remove", color = LocalAppTheme.current.onNegative, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                },
                                enableDismissFromStartToEnd = false,
                                enableDismissFromEndToStart = true,
                            ) {
                                TradingQuoteCard(quote) { onSelectQuote(quote) }
                            }
                        } else {
                            TradingQuoteCard(quote) { onSelectQuote(quote) }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FuturesRadarScreen(
    viewModel: TradingViewModel,
    quotes: List<Quote>,
    marketStatus: MarketStatus?,
    watchlistSymbols: List<String>,
    onOpenSpotTrade: (Quote) -> Unit,
    onOpenOptions: () -> Unit,
    onOpenAdvanced: () -> Unit,
    onAskAi: (String) -> Unit,
) {
    val futuresContracts by viewModel.futuresContracts.collectAsStateWithLifecycle()
    val loading by viewModel.derivativesLoading.collectAsStateWithLifecycle()
    val foCandles by viewModel.futureCandles.collectAsStateWithLifecycle()
    val foCandlesLoading by viewModel.futureCandlesLoading.collectAsStateWithLifecycle()
    val derivativesError by viewModel.derivativesError.collectAsStateWithLifecycle()
    val savedFuturePractice by viewModel.savedFuturePractice.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.loadInvestorTips("fno") }

    val candidateSymbols = remember(quotes, watchlistSymbols) {
        val watchlistOrder = watchlistSymbols.map { it.uppercase() }
        val rankedQuotes = quotes
            .sortedWith(
                compareByDescending<Quote> { kotlin.math.abs(it.pctChange) }
                    .thenByDescending { it.volume ?: 0L }
            )

        val watchlistCandidates = watchlistOrder.mapNotNull { symbol ->
            rankedQuotes.firstOrNull { it.symbol.uppercase() == symbol }
        }
        (watchlistCandidates + rankedQuotes)
            .distinctBy { it.symbol.uppercase() }
            .take(6)
    }

    val productActionMessage by viewModel.productActionMessage.collectAsStateWithLifecycle()
    val optionChain by viewModel.optionChain.collectAsStateWithLifecycle()
    val marketStatus by viewModel.marketStatus.collectAsStateWithLifecycle()
    // Resume on the underlying of an unfinished drill; otherwise start on NIFTY.
    val startSymbol = savedFuturePractice?.symbol?.takeIf { it.isNotBlank() } ?: "NIFTY"
    var underlyingInput by rememberSaveable { mutableStateOf(startSymbol) }
    var practiceSymbol by rememberSaveable { mutableStateOf(startSymbol) }
    var selectedExpiry by rememberSaveable { mutableStateOf<String?>(null) }
    // One-shot deep-link from the Scanner: preload the tapped symbol before
    // the practice effects below run.
    LaunchedEffect(Unit) {
        viewModel.consumePendingPracticeSymbol()?.let { pending ->
            if (pending != practiceSymbol) {
                underlyingInput = pending
                practiceSymbol = pending
            }
        }
    }
    var marketOpen by remember(marketStatus?.isOpen) {
        mutableStateOf(marketStatus?.isOpen ?: MarketSession.isOpen())
    }
    LaunchedEffect(marketStatus?.isOpen) {
        while (isActive) {
            delay(30_000)
            marketOpen = marketStatus?.isOpen ?: MarketSession.isOpen()
        }
    }
    LaunchedEffect(marketOpen, practiceSymbol) {
        if (!marketOpen) return@LaunchedEffect
        val tape = tapeSymbol(practiceSymbol)
        while (isActive) {
            viewModel.refreshQuotes(symbolsOverride = listOf(tape), showSpinner = false)
            delay(1_500)
        }
    }

    LaunchedEffect(Unit) {
        if (futuresContracts == null) {
            viewModel.loadFuturesContracts(startSymbol)
        }
    }
    // The chart drill and the contract board always describe the same underlying.
    LaunchedEffect(practiceSymbol, selectedExpiry, futuresContracts?.contracts?.firstOrNull()?.expiry) {
        val expiry = selectedExpiry ?: futuresContracts?.contracts?.firstOrNull()?.expiry.orEmpty()
        if (expiry.isNotBlank()) viewModel.loadOptionChain(practiceSymbol, expiry, quiet = true)
    }
    LaunchedEffect(practiceSymbol) {
        val board = futuresContracts
        if (board != null && !board.symbol.equals(practiceSymbol, ignoreCase = true)) {
            underlyingInput = practiceSymbol
            selectedExpiry = null
            viewModel.loadFuturesContracts(practiceSymbol)
        }
    }

    LaunchedEffect(futuresContracts?.symbol, futuresContracts?.generatedAt) {
        val board = futuresContracts ?: return@LaunchedEffect
        val loadedSymbol = board.symbol.trim().uppercase()
        if (loadedSymbol.isNotBlank() && loadedSymbol != practiceSymbol) {
            practiceSymbol = loadedSymbol
            selectedExpiry = null
        }
        val expiries = board.contracts.map { it.expiry }
        if (selectedExpiry.isNullOrBlank() || selectedExpiry !in expiries) {
            selectedExpiry = expiries.firstOrNull()
        }
    }
    val selectedContract = futuresContracts?.contracts?.firstOrNull { it.expiry == selectedExpiry }
        ?: futuresContracts?.contracts?.firstOrNull()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(LocalAppTheme.current.surface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = LocalAppTheme.current.card)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Futures desk",
                        color = LocalAppTheme.current.text,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "Replay real 15-minute bars, go long or short in lots, and book the fill to Portfolio → F&O. Paper only — no cash stock is bought and no P&L is guaranteed.",
                        color = LocalAppTheme.current.textSecondary,
                        fontSize = 12.sp,
                    )
                    Text(
                        "Cash shares 9:15–3:30 IST. F&O has extra closes after 3:15 (CAS ~3:35, derivatives ~3:40).",
                        color = LocalAppTheme.current.textSecondary,
                        fontSize = 11.sp,
                    )
                    marketStatus?.let {
                        Text(
                            text = if (it.isOpen) "Market live: ${it.message}" else "Market status: ${it.message}",
                            color = if (it.isOpen) LocalAppTheme.current.positive else LocalAppTheme.current.negative,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (!derivativesError.isNullOrBlank()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = LocalAppTheme.current.primary.copy(alpha = 0.12f))) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            derivativesError.orEmpty(),
                            color = LocalAppTheme.current.text,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { viewModel.clearDerivativesError() }) {
                            Text("Dismiss")
                        }
                    }
                }
            }
        }

        item {
            FnoLiteracyPrimer(mode = FnoLiteracyMode.FUTURES)
        }

        item {
            com.bysel.trader.ui.components.InvestorTipsCard(
                title = "F&O Tips",
                topicLabel = "",
                tips = emptyList(),
                disclaimer = "",
                compact = true,
                learnLinks = HabitLiteracyCatalog.investorLinksFor("fno"),
                onLearnQuery = onAskAi,
            )
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = LocalAppTheme.current.card)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Futures Contract Loader", color = LocalAppTheme.current.text, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Load a contract to read lot, margin, and basis. Long and short are marked on the candle chart.",
                        color = LocalAppTheme.current.textSecondary,
                        fontSize = 11.sp,
                    )
                    OutlinedTextField(
                        value = underlyingInput,
                        onValueChange = { underlyingInput = it.uppercase() },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Underlying") },
                        placeholder = { Text("NIFTY") },
                        colors = appOutlinedTextFieldColors(containerColor = LocalAppTheme.current.surface),
                        singleLine = true,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .exclusiveHorizontalScroll(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(onClick = { viewModel.loadFuturesContracts(underlyingInput) }) {
                            Text("Load Contracts", maxLines = 1)
                        }
                        OutlinedButton(onClick = onOpenOptions) { Text("Options", maxLines = 1) }
                        OutlinedButton(onClick = onOpenAdvanced) { Text("Advanced", maxLines = 1) }
                    }
                    if (loading) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        item {
            FoCandlePractice(
                symbol = practiceSymbol,
                expiry = selectedContract?.expiry.orEmpty(),
                candles = foCandles,
                loading = foCandlesLoading,
                iv = optionChain
                    ?.takeIf {
                        it.symbol.equals(practiceSymbol, ignoreCase = true) &&
                            !it.source.equals("synthetic", ignoreCase = true)
                    }
                    ?.atmIv
                    ?.takeIf { it > 0.0 }
                    ?: 0.0,
                onReload = { viewModel.loadFoCandles(practiceSymbol, "futures") },
                onExtend = { viewModel.loadFoCandles(practiceSymbol, "futures", extend = true) },
                onLive = {
                    viewModel.loadFoCandles(practiceSymbol, "futures", live = true)
                    val chainExpiry = selectedExpiry
                        ?: futuresContracts?.contracts?.firstOrNull()?.expiry.orEmpty()
                    if (chainExpiry.isNotBlank()) {
                        viewModel.loadOptionChain(practiceSymbol, chainExpiry, quiet = true)
                    }
                },
                onWiden = { viewModel.loadFoCandles(practiceSymbol, "futures", live = true, widen = true) },
                onResetLive = {
                    viewModel.loadFoCandles(practiceSymbol, "futures", live = true, resetLive = true)
                },
                livePrice = underlyingLast(quotes, practiceSymbol),
                marketOpen = marketOpen,
                onSymbol = { practiceSymbol = it },
                future = true,
                lotSize = selectedContract?.lotSize,
                // Futures fills land in productActionMessage; only echo F&O ones here.
                bookNote = derivativesError ?: productActionMessage?.takeIf { it.contains("FUT") || it.contains(" lot") },
                saved = savedFuturePractice,
                onSession = { viewModel.saveFuturePractice(it) },
                onBook = { right, _, price, lots ->
                    val bookExpiry = selectedExpiry ?: futuresContracts?.contracts?.firstOrNull()?.expiry.orEmpty()
                    viewModel.practiceFuture(
                        underlying = practiceSymbol,
                        expiry = bookExpiry,
                        side = if (right == "SHORT") "SELL" else "BUY",
                        price = price,
                        lots = lots,
                    )
                },
                onFlatten = { right, _, price, lots ->
                    val bookExpiry = selectedExpiry ?: futuresContracts?.contracts?.firstOrNull()?.expiry.orEmpty()
                    viewModel.practiceFuture(
                        underlying = practiceSymbol,
                        expiry = bookExpiry,
                        side = if (right == "SHORT") "BUY" else "SELL",
                        price = price,
                        lots = lots,
                    )
                },
            )
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Contract Radar",
                    color = LocalAppTheme.current.text,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                futuresContracts?.let { board ->
                    com.bysel.trader.ui.components.DataSourceBadge(
                        label = com.bysel.trader.ui.components.foDataLabel(board.source, board.generatedAt, board.notes),
                        showDetail = true,
                    )
                }
            }
        }

        val activeContracts = futuresContracts?.contracts ?: emptyList()
        if (activeContracts.isEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = LocalAppTheme.current.card)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("No futures contracts loaded yet.", color = LocalAppTheme.current.text)
                        Text(
                            "Load an underlying (for example RELIANCE, TCS, INFY) to fetch expiry contracts and preview margins.",
                            color = LocalAppTheme.current.textSecondary,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        } else {
            items(activeContracts, key = { it.contractSymbol }) { contract ->
                val linkedQuote = candidateSymbols.firstOrNull { quote ->
                    quote.symbol.uppercase() == futuresContracts?.symbol?.uppercase()
                }
                val selected = selectedExpiry == contract.expiry
                Card(colors = CardDefaults.cardColors(containerColor = LocalAppTheme.current.card)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // weight(1f) prevents AssistChip from crushing this into 1-char-wide vertical text.
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    contract.contractSymbol,
                                    color = LocalAppTheme.current.text,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${formatCurrency(contract.last)} • ${formatSignedPct(contract.pctChange)}",
                                    color = if (contract.pctChange >= 0) LocalAppTheme.current.positive else LocalAppTheme.current.negative,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            AssistChip(
                                onClick = { selectedExpiry = contract.expiry },
                                label = {
                                    Text(
                                        text = if (selected) "Selected" else "Expiry",
                                        maxLines = 1,
                                    )
                                },
                            )
                        }
                        Text(
                            text = "Expiry ${contract.expiry}",
                            color = LocalAppTheme.current.textSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        // FlowRow wraps chips instead of squeezing labels into vertical characters.
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            InfoChip(label = { Text("Lot ${contract.lotSize}", maxLines = 1) })
                            InfoChip(label = { Text("OI ${contract.oi}", maxLines = 1) })
                            InfoChip(label = { Text("Basis ${formatCurrency(contract.basis)}", maxLines = 1) })
                            InfoChip(label = { Text("Mgn/Lot ${formatCurrency(contract.marginPerLot)}", maxLines = 1) })
                        }
                        val notional = contract.lotSize * contract.last
                        Text(
                            "1 lot controls ${formatCurrency(notional)}. Margin is typical cash blocked — a move against you can lose more than margin.",
                            color = LocalAppTheme.current.textSecondary,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                        )
                        Text(
                            basisPlainEnglish(contract.basis, futuresContracts?.spot ?: 0.0),
                            color = LocalAppTheme.current.textSecondary,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                        )
                        if (linkedQuote != null) {
                            OutlinedButton(onClick = { onOpenSpotTrade(linkedQuote) }) {
                                Text("Open Spot", maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

    }
}

@Composable
private fun SpotSessionBanner(marketStatus: MarketStatus) {
    val theme = LocalAppTheme.current
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (marketStatus.isOpen) theme.pnlWash(true, 0.28f)
            else theme.primary.copy(alpha = 0.12f)
        ),
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                text = "\u2B24",
                fontSize = 10.sp,
                color = if (marketStatus.isOpen) theme.positive else theme.primary,
                modifier = Modifier.padding(end = 8.dp, top = 3.dp),
            )
            Text(
                text = if (marketStatus.isOpen) {
                    marketStatus.message
                } else {
                    "NSE closed · Paper trading still available"
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (marketStatus.isOpen) theme.positive else theme.text,
                modifier = Modifier.weight(1f),
                softWrap = true,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 18.sp,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TradePracticeBlotter(
    viewModel: TradingViewModel,
    onOpenSymbol: (String) -> Unit,
) {
    val holdings by viewModel.holdings.collectAsStateWithLifecycle()
    val lastFill by viewModel.lastExecutedOrder.collectAsStateWithLifecycle()
    val foDrill by viewModel.lastPaperFoDrill.collectAsStateWithLifecycle()
    if (holdings.isEmpty() && lastFill == null && foDrill == null) return
    val theme = LocalAppTheme.current
    val fill = lastFill?.takeIf { it.order.symbol.isNotBlank() }
    val headline = when {
        foDrill != null -> foDrill!!.title
        fill != null -> {
            val px = fill.executedPrice ?: 0.0
            val pxLabel = if (px > 0) " @ ${formatCurrency(px)}" else ""
            "Last fill ${fill.order.side} ${fill.order.qty} ${fill.order.symbol}$pxLabel"
        }
        else -> "${holdings.size} open paper name${if (holdings.size == 1) "" else "s"}"
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .exclusiveHorizontalScroll(),
        colors = CardDefaults.cardColors(containerColor = theme.card),
        shape = RoundedCornerShape(10.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "Paper desk",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = theme.primary,
            )
            Text(
                text = headline,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = theme.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            foDrill?.detail?.let { detail ->
                Text(
                    text = detail,
                    fontSize = 10.sp,
                    color = theme.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (holdings.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    holdings.take(6).forEach { holding ->
                        AssistChip(
                            onClick = { onOpenSymbol(holding.symbol) },
                            label = {
                                Text(
                                    "${holding.symbol} ${holding.qty}",
                                    maxLines = 1,
                                    fontSize = 11.sp,
                                )
                            },
                        )
                    }
                    fill?.order?.symbol?.let { symbol ->
                        if (holdings.none { WatchlistSymbols.matches(it.symbol, symbol) }) {
                            AssistChip(
                                onClick = { onOpenSymbol(symbol) },
                                label = { Text("Last $symbol", maxLines = 1, fontSize = 11.sp) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TradingQuoteCard(
    quote: Quote,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val theme = LocalAppTheme.current
    val tapeFlags = remember(quote.symbol, quote.pctChange, quote.volume, quote.avgVolume, quote.bid, quote.ask, quote.dayHigh, quote.dayLow, quote.last) {
        tapeFlagsForQuote(quote)
    }
    Card(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 4.dp),
        colors = byselCardColors(),
        elevation = byselCardElevation(),
        border = byselCardBorder(),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = quote.symbol,
                            style = MaterialTheme.typography.titleSmall,
                            color = theme.text,
                        )
                        StockNotesIcon(symbol = quote.symbol)
                    }
                    TickPriceText(
                        price = quote.last,
                        text = "₹${usFmt("%.2f", quote.last)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = theme.textSecondary,
                        modifier = Modifier.padding(top = 4.dp),
                        fontWeight = null,
                    )
                }

                Text(
                    text = "${if (quote.pctChange > 0) "+" else ""}${usFmt("%.2f", quote.pctChange)}%",
                    style = MaterialTheme.typography.titleSmall,
                    color = animatedChangeColor(quote.pctChange),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "O ₹${usFmt("%.2f", quote.open ?: quote.prevClose ?: quote.last)} · " +
                    "H/L ₹${usFmt("%.2f", quote.dayHigh ?: quote.last)}/${usFmt("%.2f", quote.dayLow ?: quote.last)} · " +
                    "Vol ${formatVolume(quote.volume)}",
                fontSize = 11.sp,
                color = LocalAppTheme.current.textSecondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (tapeFlags.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    tapeFlags.forEach { flag ->
                        Text(
                            text = flag,
                            fontSize = 10.sp,
                            color = theme.textSecondary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(theme.surface.copy(alpha = 0.85f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TradeActionButton(
                    onClick = onClick,
                    isBuy = true,
                    modifier = Modifier.weight(1f),
                    height = 40.dp,
                ) {
                    Text("Practice BUY", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                TradeActionButton(
                    onClick = onClick,
                    isBuy = false,
                    modifier = Modifier.weight(1f),
                    height = 40.dp,
                ) {
                    Text("Practice SELL", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }
}

/** Merge API /search hits (ranked) with local catalog substring matches. */
private fun mergeWatchlistSearchResults(
    query: String,
    catalog: List<StockSearchResult>,
    apiResults: List<StockSearchResult>,
): List<StockSearchResult> {
    val fromCatalog = catalog.filter { stock ->
        stock.symbol.contains(query, ignoreCase = true) ||
            stock.name.contains(query, ignoreCase = true)
    }
    val seen = LinkedHashSet<String>()
    val merged = ArrayList<StockSearchResult>(apiResults.size + fromCatalog.size)
    for (stock in apiResults + fromCatalog) {
        val key = stock.symbol.trim().uppercase()
        if (key.isBlank() || !seen.add(key)) continue
        merged.add(stock)
    }
    return merged
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddToWatchlistSheet(
    query: String,
    onQueryChange: (String) -> Unit,
    stocks: List<StockSearchResult>,
    catalogLoading: Boolean,
    searching: Boolean,
    catalogSize: Int,
    watchlistSymbols: List<String>,
    onAdd: (String) -> Unit,
    onRetryCatalog: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val theme = LocalAppTheme.current
    val queryBlank = query.isBlank()
    val showSearchLoading = searching && stocks.isEmpty() && !queryBlank

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = theme.card,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .padding(horizontal = 16.dp),
        ) {
            Text(
                text = "Add to Watchlist",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = theme.text,
            )
            Text(
                text = when {
                    catalogSize > 0 ->
                        "Browse $catalogSize listed stocks · type a company name or symbol"
                    catalogLoading ->
                        "Search by name anytime · full list loading in background"
                    else ->
                        "Type a company name or symbol to search (e.g. Kaynes, RELIANCE)"
                },
                fontSize = 12.sp,
                color = theme.textSecondary,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )

            if (catalogLoading && catalogSize == 0) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    color = theme.primary,
                    trackColor = theme.textSecondary.copy(alpha = 0.2f),
                )
            }

            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text("Try Kaynes, Reliance, Infosys…", color = theme.textSecondary)
                },
                leadingIcon = {
                    Icon(Icons.Filled.Search, contentDescription = null, tint = theme.textSecondary)
                },
                trailingIcon = {
                    when {
                        searching -> {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .size(20.dp)
                                    .padding(end = 4.dp),
                                strokeWidth = 2.dp,
                                color = theme.primary,
                            )
                        }
                        query.isNotEmpty() -> {
                            IconButton(onClick = { onQueryChange("") }) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear", tint = theme.textSecondary)
                            }
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Search,
                ),
                colors = appOutlinedTextFieldColors(containerColor = theme.surface),
                shape = RoundedCornerShape(14.dp),
            )

            Spacer(modifier = Modifier.height(10.dp))

            when {
                showSearchLoading -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.dp,
                            color = theme.primary,
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Searching…",
                            color = theme.textSecondary,
                            fontSize = 13.sp,
                        )
                    }
                }
                stocks.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = if (queryBlank) {
                                "Stock list unavailable. Retry catalog load, or type a name to search."
                            } else {
                                "No matches for \"$query\". Try the company name (e.g. Kaynes Technology)."
                            },
                            fontSize = 13.sp,
                            color = theme.textSecondary,
                        )
                        if (queryBlank || catalogSize == 0) {
                            TextButton(onClick = onRetryCatalog) {
                                Text("Retry stock list")
                            }
                        }
                    }
                }
                else -> {
                    Text(
                        text = if (queryBlank) {
                            "Popular names first · scroll for the full list (${stocks.size})"
                        } else {
                            "${stocks.size} match${if (stocks.size == 1) "" else "es"}" +
                                if (searching) " · updating…" else ""
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = theme.textSecondary,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                    // Box+fillMaxSize avoids ModalBottomSheet weight/measure quirks that
                    // can clip the list to a few rows (or none) on some devices.
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    ) {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            contentPadding = PaddingValues(bottom = 28.dp),
                        ) {
                            items(stocks, key = { it.symbol }) { result ->
                                val already = watchlistSymbols.any {
                                    it.equals(result.symbol, ignoreCase = true)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !already) { onAdd(result.symbol) }
                                        .padding(vertical = 10.dp, horizontal = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        MarqueeText(
                                            text = result.name.ifBlank { result.symbol },
                                            style = MaterialTheme.typography.titleSmall,
                                            color = theme.text,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            text = result.symbol,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = theme.textSecondary,
                                        )
                                    }
                                    Text(
                                        text = if (already) "Added" else "Add",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (already) theme.positive else theme.primary,
                                        modifier = Modifier.padding(start = 12.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TradeBottomSheet(
    quote: Quote,
    walletBalance: Double,
    marketStatus: MarketStatus?,
    onDismiss: () -> Unit,
    onBuy: (Int) -> Unit,
    onSell: (Int) -> Unit,
    onTraceSupportLookup: ((String) -> Unit)? = null,
    onAddFunds: (() -> Unit)? = null,
    onOpenSearch: (() -> Unit)? = null,
    viewModel: TradingViewModel,
) {
    val haptic = LocalHapticFeedback.current
    val theme = LocalAppTheme.current

    // Dialog, not ModalBottomSheet: the Trade tab lives in a HorizontalPager, and
    // sheet anchors remounting mid-animation (Paper desk tap) can kill the process.
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(onClick = onDismiss)
            )
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(0.92f)
                    .imePadding(),
                color = theme.card,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                shadowElevation = 8.dp,
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .padding(top = 12.dp, bottom = 4.dp)
                            .align(Alignment.CenterHorizontally)
                            .width(40.dp)
                            .height(4.dp)
                            .background(theme.textSecondary.copy(alpha = 0.4f), CircleShape)
                    )
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        TradeBottomSheetContent(
                            quote = quote,
                            walletBalance = walletBalance,
                            marketStatus = marketStatus,
                            onDismiss = onDismiss,
                            onAddFunds = onAddFunds,
                            onOpenSearch = onOpenSearch,
                            onBuy = { qty ->
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onBuy(qty)
                            },
                            onSell = { qty ->
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onSell(qty)
                            },
                            onTraceSupportLookup = onTraceSupportLookup,
                            viewModel = viewModel,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TradeBottomSheetContent(
    quote: Quote,
    walletBalance: Double,
    marketStatus: MarketStatus?,
    onDismiss: () -> Unit,
    onBuy: (Int) -> Unit,
    onSell: (Int) -> Unit,
    onTraceSupportLookup: ((String) -> Unit)? = null,
    onAddFunds: (() -> Unit)? = null,
    onOpenSearch: (() -> Unit)? = null,
    viewModel: TradingViewModel,
) {
    // Saveable so a rotation mid-ticket keeps the half-filled order.
    var quantity by rememberSaveable(quote.symbol) { mutableStateOf("") }
    var tradeType by rememberSaveable(quote.symbol) { mutableStateOf("BUY") }
    var orderType by rememberSaveable(quote.symbol) { mutableStateOf("MARKET") }
    var limitPriceInput by rememberSaveable(quote.symbol) { mutableStateOf(usFmt("%.2f", quote.last)) }
    var triggerPriceInput by rememberSaveable(quote.symbol) { mutableStateOf(usFmt("%.2f", quote.last)) }
    var showConfirmDialog by remember { mutableStateOf(false) }
    val holdings by viewModel.holdings.collectAsStateWithLifecycle()
    val preTradeSignal by viewModel.copilotPreTradeSignal.collectAsStateWithLifecycle()
    val preTradeEstimate by viewModel.preTradeEstimate.collectAsStateWithLifecycle()
    val lastExecutedOrder by viewModel.lastExecutedOrder.collectAsStateWithLifecycle()
    val postTradeReview by viewModel.copilotPostTradeReview.collectAsStateWithLifecycle()
    val productActionMessage by viewModel.productActionMessage.collectAsStateWithLifecycle()
    val copilotPortfolioActions by viewModel.copilotPortfolioActions.collectAsStateWithLifecycle()
    val lastOrderTraceId by viewModel.lastOrderTraceId.collectAsStateWithLifecycle()
    val orderExecutionLoading by viewModel.orderExecutionLoading.collectAsStateWithLifecycle()
    val copilotLoading by viewModel.copilotLoading.collectAsStateWithLifecycle()
    val lastError by viewModel.error.collectAsStateWithLifecycle()

    val qty = quantity.toIntOrNull() ?: 0
    val limitPrice = limitPriceInput.toDoubleOrNull() ?: 0.0
    val triggerPrice = triggerPriceInput.toDoubleOrNull() ?: 0.0
    val stopOrder = orderType == "SL" || orderType == "SLM"
    val localExecutionPrice = when {
        orderType == "LIMIT" && limitPrice > 0.0 -> limitPrice
        orderType == "SL" && limitPrice > 0.0 -> limitPrice
        orderType == "SLM" && triggerPrice > 0.0 -> triggerPrice
        else -> quote.last
    }
    val localTradeValue = qty * localExecutionPrice
    val localBrokerage = localTradeValue * 0.0003
    val localExchangeFee = localTradeValue * 0.00034
    val localGst = (localBrokerage + localExchangeFee) * 0.18
    val localStampDuty = if (tradeType == "BUY") localTradeValue * 0.00015 else 0.0
    val localTotalCharges = localBrokerage + localExchangeFee + localGst + localStampDuty
    val localNetAmount = if (tradeType == "BUY") localTradeValue + localTotalCharges else localTradeValue - localTotalCharges
    val localCanAfford = walletBalance >= localNetAmount
    val isMarketOpen = marketStatus?.isOpen ?: false
    val intradayRangePct = if (quote.dayHigh != null && quote.dayLow != null && quote.last > 0.0) {
        ((quote.dayHigh - quote.dayLow) / quote.last) * 100.0
    } else 0.0
    val spreadPct = if (quote.bid != null && quote.ask != null && quote.last > 0.0) {
        ((quote.ask - quote.bid) / quote.last) * 100.0
    } else 0.0
    val priceGapPct = if (quote.last > 0.0) ((localExecutionPrice - quote.last) / quote.last) * 100.0 else 0.0
    val limitInvalid = (orderType == "LIMIT" || orderType == "SL") && limitPrice <= 0.0
    val triggerInvalid = stopOrder && triggerPrice <= 0.0
    val limitDeviationWarning = orderType == "LIMIT" && abs(priceGapPct) > 3.0
    val limitDeviationHardBlock = orderType == "LIMIT" && abs(priceGapPct) > 8.0
    val localWalletUtilizationPct = if (tradeType == "BUY" && walletBalance > 0.0) {
        ((localNetAmount / walletBalance) * 100.0).coerceAtLeast(0.0)
    } else 0.0
    val localImpactTag = when {
        localTradeValue >= 300_000 || qty >= 350 -> "High impact"
        localTradeValue >= 120_000 || qty >= 150 -> "Medium impact"
        else -> "Low impact"
    }
    val executionPrice = preTradeEstimate?.executionPrice ?: localExecutionPrice
    val tradeValue = preTradeEstimate?.tradeValue ?: localTradeValue
    val totalCharges = preTradeEstimate?.charges?.totalCharges ?: localTotalCharges
    val netAmount = preTradeEstimate?.netAmount ?: localNetAmount
    val canAfford = preTradeEstimate?.canAfford ?: localCanAfford
    val walletUtilizationPct = preTradeEstimate?.walletUtilizationPct ?: localWalletUtilizationPct
    val impactTag = preTradeEstimate?.impactTag ?: localImpactTag
    val effectiveSignal = preTradeEstimate?.signal ?: preTradeSignal
    val estimateWarnings = preTradeEstimate?.warnings ?: emptyList()
    val copilotBlocksTrade = effectiveSignal?.verdict?.equals("BLOCK", ignoreCase = true) == true
    val currentHolding = holdings.firstOrNull { it.symbol.equals(quote.symbol, ignoreCase = true) }
    val currentHoldingPnl = currentHolding?.let { (quote.last - it.avgPrice) * it.qty }
    val lastExecutedForSymbol = lastExecutedOrder?.takeIf {
        it.order.symbol.equals(quote.symbol, ignoreCase = true)
    }

    // Detect if the last error has a structured rejection resolution for this symbol's context
    val rejectionBannerError = remember(lastError, qty) {
        if (qty > 0 && lastError != null && resolveRejection(lastError) != null) lastError else null
    }

    DisposableEffect(quote.symbol) {
        onDispose { viewModel.clearPreTradeCopilotSignal() }
    }

    LaunchedEffect(quote.symbol, qty, tradeType, orderType, limitPriceInput, triggerPriceInput, isMarketOpen) {
        if (qty <= 0 || limitInvalid || triggerInvalid || limitDeviationHardBlock) {
            viewModel.clearPreTradeCopilotSignal()
            return@LaunchedEffect
        }
        delay(250)
        viewModel.fetchPreTradeEstimate(
            com.bysel.trader.data.models.AdvancedOrderRequest(
                symbol = quote.symbol,
                qty = qty,
                side = tradeType,
                orderType = orderType,
                validity = "DAY",
                limitPrice = if (orderType == "LIMIT" || orderType == "SL") limitPrice else null,
                triggerPrice = if (stopOrder) triggerPrice else null,
            )
        )
    }

    LaunchedEffect(quote.symbol) {
        if (copilotPortfolioActions == null) {
            viewModel.loadPortfolioCopilotActions()
        }
    }

    val footerInset = WindowInsets.safeDrawing
        .exclude(WindowInsets.ime)
        .asPaddingValues()
        .calculateBottomPadding()
    // Dialog windows often report 0 nav insets; keep a floor so Close/BUY stay fully on screen.
    val footerBottom = if (footerInset > 8.dp) footerInset else 40.dp

    Column(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .verticalScroll(rememberScrollState())
    ) {
        // Title row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = quote.symbol,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppTheme.current.text
                    )
                    StockNotesIcon(symbol = quote.symbol)
                }
                StockNotesPreviewText(symbol = quote.symbol)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TickPriceText(
                        price = quote.last,
                        text = "₹${usFmt("%.2f", quote.last)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalAppTheme.current.text,
                    )
                    Text(
                        text = "${if (quote.pctChange >= 0) "+" else ""}${usFmt("%.2f", quote.pctChange)}%",
                        style = MaterialTheme.typography.bodyMedium,
                        color = animatedChangeColor(quote.pctChange),
                    )
                }
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Filled.Close, contentDescription = "Close", tint = LocalAppTheme.current.textSecondary)
            }
        }

        // After-hours paper trading is allowed — fill uses last session quote.
        if (!isMarketOpen) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                colors = CardDefaults.cardColors(containerColor = LocalAppTheme.current.primary.copy(alpha = 0.12f)),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = "NSE closed · Paper fills use last session price." +
                        (marketStatus?.message?.takeIf { it.isNotBlank() }?.let { " $it" } ?: ""),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = LocalAppTheme.current.text,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    softWrap = true,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 16.sp,
                )
            }
        }

        // Wallet balance chip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.AccountBalanceWallet,
                    contentDescription = null,
                    tint = LocalAppTheme.current.primary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Wallet", fontSize = 12.sp, color = LocalAppTheme.current.textSecondary)
            }
            AnimatedAmountText(
                amount = walletBalance,
                formatter = { formatCurrency(it) },
                style = MaterialTheme.typography.labelLarge,
                color = LocalAppTheme.current.primary,
                fontWeight = FontWeight.Bold,
            )
        }

        // Price info
        Text(
            text = "Day Range: ₹${usFmt("%.2f", quote.dayLow ?: quote.last)} – ₹${usFmt("%.2f", quote.dayHigh ?: quote.last)}",
            fontSize = 12.sp,
            color = LocalAppTheme.current.textSecondary,
            modifier = Modifier.padding(bottom = 14.dp)
        )

        Card(
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            colors = CardDefaults.cardColors(containerColor = LocalAppTheme.current.surface),
            shape = RoundedCornerShape(10.dp)
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    text = "Ticket context",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = LocalAppTheme.current.text
                )
                Spacer(modifier = Modifier.height(8.dp))
                TradeSummaryLine(
                    label = "Intraday move",
                    value = formatSignedPct(quote.pctChange),
                    valueColor = if (quote.pctChange >= 0) LocalAppTheme.current.positive else LocalAppTheme.current.negative
                )
                TradeSummaryLine(
                    label = "Spread",
                    value = if (quote.bid != null && quote.ask != null) {
                        "${usFmt("%.2f", spreadPct)}%"
                    } else {
                        "— · No live book"
                    }
                )
                TradeSummaryLine(
                    label = "Range",
                    value = "${usFmt("%.1f", intradayRangePct)}%"
                )
                currentHolding?.let { holding ->
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 6.dp),
                        color = LocalAppTheme.current.textSecondary.copy(alpha = 0.15f)
                    )
                    Text(
                        text = "Position Snapshot",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = LocalAppTheme.current.textSecondary,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                    TradeSummaryLine(label = "Holding", value = "${holding.qty} qty")
                    TradeSummaryLine(label = "Average", value = formatCurrency(holding.avgPrice))
                    TradeSummaryLine(
                        label = "Live PnL",
                        value = formatCurrency(currentHoldingPnl ?: 0.0),
                        valueColor = if ((currentHoldingPnl ?: 0.0) >= 0.0) LocalAppTheme.current.positive else LocalAppTheme.current.negative
                    )
                }
            }
        }

        // Buy / Sell toggle
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = { tradeType = "BUY" },
                modifier = Modifier.weight(1f).height(42.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (tradeType == "BUY") LocalAppTheme.current.positive else LocalAppTheme.current.mutedSurface,
                    contentColor = if (tradeType == "BUY") LocalAppTheme.current.onPositive else LocalAppTheme.current.text
                ),
                shape = RoundedCornerShape(10.dp)
            ) { Text("Practice BUY", fontWeight = FontWeight.Bold, maxLines = 1) }
            Button(
                onClick = { tradeType = "SELL" },
                modifier = Modifier.weight(1f).height(42.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (tradeType == "SELL") LocalAppTheme.current.negative else LocalAppTheme.current.mutedSurface,
                    contentColor = if (tradeType == "SELL") LocalAppTheme.current.onNegative else LocalAppTheme.current.text
                ),
                shape = RoundedCornerShape(10.dp)
            ) { Text("Practice SELL", fontWeight = FontWeight.Bold, maxLines = 1) }
        }

        // Order type
        Text("Order Type", fontSize = 12.sp, color = LocalAppTheme.current.textSecondary, modifier = Modifier.padding(bottom = 8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("MARKET", "LIMIT", "SL", "SLM").forEach { otype ->
                AssistChip(
                    onClick = { orderType = otype },
                    label = {
                        Text(if (otype == "SLM") "SL-M" else otype.lowercase().replaceFirstChar { it.uppercase() })
                    },
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = if (orderType == otype) LocalAppTheme.current.primary.copy(alpha = 0.25f) else LocalAppTheme.current.mutedSurface,
                        labelColor = LocalAppTheme.current.text
                    )
                )
            }
        }

        if (stopOrder) {
            Text(
                if (tradeType == "BUY") {
                    "Buy stop queues until the last price reaches the trigger. It is not filled now."
                } else {
                    "Sell stop queues until the last price falls to the trigger. It is not filled now."
                },
                fontSize = 11.sp,
                color = LocalAppTheme.current.textSecondary,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            OutlinedTextField(
                value = triggerPriceInput,
                onValueChange = { triggerPriceInput = filterDecimalInput(it) },
                label = { Text("Trigger Price", color = LocalAppTheme.current.textSecondary) },
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Next,
                ),
                colors = appOutlinedTextFieldColors(containerColor = LocalAppTheme.current.surface),
            )
        }

        if (orderType == "LIMIT" || orderType == "SL") {
            OutlinedTextField(
                value = limitPriceInput,
                onValueChange = { limitPriceInput = filterDecimalInput(it) },
                label = { Text("Limit Price", color = LocalAppTheme.current.textSecondary) },
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Next,
                ),
                colors = appOutlinedTextFieldColors(containerColor = LocalAppTheme.current.surface),
            )
        }

        // Quantity
        OutlinedTextField(
            value = quantity,
            onValueChange = { quantity = filterDigitsOnly(it) },
            label = { Text("Quantity", color = LocalAppTheme.current.textSecondary) },
            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Done,
            ),
            colors = appOutlinedTextFieldColors(containerColor = LocalAppTheme.current.surface),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(1, 5, 10, 25).forEach { quickQty ->
                AssistChip(
                    onClick = { quantity = quickQty.toString() },
                    label = { Text("$quickQty") },
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = LocalAppTheme.current.mutedSurface,
                        labelColor = LocalAppTheme.current.text
                    )
                )
            }
        }
        PaperPositionSizeHelper(
            walletBalance = walletBalance,
            entryPrice = localExecutionPrice,
            onApplyQty = { quantity = it.toString() },
            modifier = Modifier.padding(bottom = 14.dp),
        )

        if (qty > 0) {
            // Charges breakdown card
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                colors = CardDefaults.cardColors(containerColor = LocalAppTheme.current.surface),
                shape = RoundedCornerShape(10.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("Order Summary", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = LocalAppTheme.current.text)
                    Spacer(modifier = Modifier.height(8.dp))
                    TradeSummaryLine("Execution", "₹${usFmt("%.2f", executionPrice)}")
                    TradeSummaryLine("Trade Value", formatCurrency(tradeValue))
                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp), color = LocalAppTheme.current.textSecondary.copy(alpha = 0.15f))
                    // Charges breakdown
                    Text("Charges Breakdown", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = LocalAppTheme.current.textSecondary, modifier = Modifier.padding(bottom = 4.dp))
                    preTradeEstimate?.let { est ->
                        TradeSummaryLine("Brokerage", formatCurrency(est.charges.brokerage))
                        TradeSummaryLine("Exchange Fee", formatCurrency(est.charges.exchangeFee))
                        TradeSummaryLine("GST (18%)", formatCurrency(est.charges.gst))
                        if (tradeType == "BUY") TradeSummaryLine("Stamp Duty", formatCurrency(est.charges.stampDuty))
                    } ?: run {
                        TradeSummaryLine("Brokerage (~0.03%)", formatCurrency(localBrokerage))
                        TradeSummaryLine("Exchange Fee (~0.034%)", formatCurrency(localExchangeFee))
                        TradeSummaryLine("GST (18%)", formatCurrency(localGst))
                        if (tradeType == "BUY") TradeSummaryLine("Stamp Duty (~0.015%)", formatCurrency(localStampDuty))
                    }
                    TradeSummaryLine("Total Charges", formatCurrency(totalCharges))
                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp), color = LocalAppTheme.current.textSecondary.copy(alpha = 0.15f))
                    TradeSummaryLine(
                        if (tradeType == "BUY") "Total Debit" else "Total Credit",
                        formatCurrency(netAmount),
                        valueColor = if (tradeType == "BUY") LocalAppTheme.current.negative else LocalAppTheme.current.positive
                    )
                    if (tradeType == "BUY") {
                        // Wallet utilization progress bar
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Wallet Used", fontSize = 11.sp, color = LocalAppTheme.current.textSecondary)
                            Text("${usFmt("%.1f", walletUtilizationPct)}%", fontSize = 11.sp, color = when {
                                walletUtilizationPct >= 90 -> LocalAppTheme.current.negative
                                walletUtilizationPct >= 60 -> LocalAppTheme.current.caution
                                else -> LocalAppTheme.current.positive
                            })
                        }
                        LinearProgressIndicator(
                            progress = { (walletUtilizationPct / 100.0).toFloat().coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(4.dp).padding(top = 2.dp),
                            color = when {
                                walletUtilizationPct >= 90 -> LocalAppTheme.current.negative
                                walletUtilizationPct >= 60 -> LocalAppTheme.current.caution
                                else -> LocalAppTheme.current.positive
                            },
                            trackColor = LocalAppTheme.current.textSecondary.copy(alpha = 0.15f),
                        )
                    }
                    TradeSummaryLine("Impact", impactTag)
                }
            }

            // Copilot check card
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                colors = CardDefaults.cardColors(containerColor = LocalAppTheme.current.surface),
                shape = RoundedCornerShape(10.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("Pre-trade risk check", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = LocalAppTheme.current.text)
                    Spacer(modifier = Modifier.height(6.dp))
                    if (copilotLoading) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = LocalAppTheme.current.primary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Analyzing order risk...", fontSize = 11.sp, color = LocalAppTheme.current.textSecondary)
                        }
                    } else {
                        effectiveSignal?.let { signal ->
                            val verdictColor = when (signal.verdict.uppercase()) {
                                "GO" -> LocalAppTheme.current.positive
                                "CAUTION" -> LocalAppTheme.current.caution
                                "BLOCK" -> LocalAppTheme.current.negative
                                else -> LocalAppTheme.current.textSecondary
                            }
                            TradeSummaryLine("Verdict", "${signal.verdict} (${signal.confidence}%)", valueColor = verdictColor)
                            signal.flags.take(2).forEach { flag ->
                                Text("• $flag", fontSize = 11.sp, color = LocalAppTheme.current.negative, modifier = Modifier.padding(top = 2.dp))
                            }
                            signal.guidance.take(2).forEach { tip ->
                                Text("• $tip", fontSize = 11.sp, color = LocalAppTheme.current.textSecondary, modifier = Modifier.padding(top = 2.dp))
                            }
                        } ?: Text("Waiting for order inputs...", fontSize = 11.sp, color = LocalAppTheme.current.textSecondary)
                    }
                }
            }

            TicketTrustToolsCard(
                portfolioActions = copilotPortfolioActions,
                lastOrderTraceId = lastOrderTraceId,
                hasEstimate = preTradeEstimate != null,
                onRefreshGuidance = {
                    viewModel.loadPortfolioCopilotActions()
                    if (qty > 0 && !limitInvalid && !triggerInvalid && !limitDeviationHardBlock) {
                        viewModel.fetchPreTradeEstimate(
                            com.bysel.trader.data.models.AdvancedOrderRequest(
                                symbol = quote.symbol,
                                qty = qty,
                                side = tradeType,
                                orderType = orderType,
                                validity = "DAY",
                                limitPrice = if (orderType == "LIMIT" || orderType == "SL") limitPrice else null,
                                triggerPrice = if (stopOrder) triggerPrice else null,
                            )
                        )
                    }
                },
                onTraceSupportLookup = onTraceSupportLookup,
            )

            // Rejection banner if last error applies
            rejectionBannerError?.let { errMsg ->
                OrderRejectionBanner(
                    rawMessage = errMsg,
                    onPrimaryCta = { resolution ->
                        // Each CTA label promises an action; do that action, then clear.
                        when (resolution.category) {
                            RejectionCategory.FUNDS -> onAddFunds?.invoke()
                            RejectionCategory.QUANTITY -> quantity = ((qty / 2).coerceAtLeast(1)).toString()
                            RejectionCategory.PRICE -> limitPriceInput = usFmt("%.2f", quote.last)
                            RejectionCategory.INSTRUMENT -> {
                                onOpenSearch?.invoke()
                                onDismiss()
                            }
                            RejectionCategory.TECHNICAL -> {
                                if (qty > 0) showConfirmDialog = true
                            }
                            else -> Unit
                        }
                        viewModel.clearError()
                    },
                    modifier = Modifier.padding(bottom = 10.dp),
                    onSecondaryCta = { resolution ->
                        when (resolution.category) {
                            RejectionCategory.FUNDS, RejectionCategory.QUANTITY ->
                                quantity = ((qty / 2).coerceAtLeast(1)).toString()
                            RejectionCategory.PRICE -> orderType = "MARKET"
                            else -> Unit
                        }
                        viewModel.clearError()
                    }
                )
            }

            // Warnings
            Text(
                "Impact cues: range ${usFmt("%.1f", intradayRangePct)}% • spread ${usFmt("%.2f", spreadPct)}%",
                fontSize = 11.sp, color = LocalAppTheme.current.textSecondary, modifier = Modifier.padding(bottom = 4.dp)
            )
            estimateWarnings.take(2).forEach { warning ->
                Text("⚠ $warning", fontSize = 12.sp, color = LocalAppTheme.current.negative, modifier = Modifier.padding(top = 4.dp))
            }
            if (estimateWarnings.isEmpty() && tradeType == "BUY" && !canAfford) {
                Text(
                    "⚠ Insufficient funds. Need ${formatCurrency((netAmount - walletBalance).coerceAtLeast(0.0))} more.",
                    fontSize = 12.sp, color = LocalAppTheme.current.negative, modifier = Modifier.padding(top = 4.dp)
                )
            }
            if (tradeType == "SELL" && qty > (currentHolding?.qty ?: 0)) {
                Text(
                    "⚠ You hold ${currentHolding?.qty ?: 0} ${quote.symbol} in the paper book — short selling is not part of practice.",
                    fontSize = 12.sp, color = LocalAppTheme.current.negative, modifier = Modifier.padding(top = 4.dp)
                )
            }
            if (estimateWarnings.isEmpty() && limitDeviationWarning) {
                Text("⚠ Limit is ${usFmt("%.2f", abs(priceGapPct))}% away from market price.", fontSize = 12.sp, color = LocalAppTheme.current.negative, modifier = Modifier.padding(top = 4.dp))
            }
            if (estimateWarnings.isEmpty() && spreadPct >= 0.45) {
                Text("⚠ Wide spread detected. Consider limit order.", fontSize = 12.sp, color = LocalAppTheme.current.negative, modifier = Modifier.padding(top = 4.dp))
            }
            Text("Estimates are indicative; final fill and charges may vary.", fontSize = 11.sp, color = LocalAppTheme.current.textSecondary, modifier = Modifier.padding(top = 6.dp, bottom = 4.dp))
            if (copilotBlocksTrade) {
                Text("Pre-trade checks have blocked this order. Adjust inputs and retry.", fontSize = 12.sp, color = LocalAppTheme.current.negative, modifier = Modifier.padding(top = 4.dp))
            }
        }

        AnimatedVisibility(
            visible = lastExecutedForSymbol != null,
            enter = expandVertically() + fadeIn(tween(220)),
            exit = shrinkVertically() + fadeOut(tween(160)),
        ) {
            val executed = lastExecutedForSymbol ?: return@AnimatedVisibility
            Card(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                colors = CardDefaults.cardColors(containerColor = LocalAppTheme.current.surface),
                shape = RoundedCornerShape(10.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "Execution Feedback",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppTheme.current.text
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    productActionMessage?.takeIf { it.isNotBlank() }?.let { message ->
                        Text(
                            text = message,
                            fontSize = 11.sp,
                            color = LocalAppTheme.current.textSecondary,
                            modifier = Modifier.padding(bottom = 6.dp)
                        )
                    }
                    TradeSummaryLine(
                        label = "Last order",
                        value = "${executed.order.side} ${executed.order.qty} • ${executed.orderStatus ?: executed.status.uppercase()}"
                    )
                    executed.executedPrice?.let { executedPrice ->
                        TradeSummaryLine(label = "Executed", value = formatCurrency(executedPrice))
                    }
                    executed.total?.let { total ->
                        TradeSummaryLine(label = "Notional", value = formatCurrency(total))
                    }
                    executed.charges?.takeIf { it > 0.0 }?.let { charges ->
                        TradeSummaryLine(label = "Charges", value = formatCurrency(charges))
                        executed.netAmount?.let { net ->
                            TradeSummaryLine(
                                label = if (executed.order.side.equals("BUY", ignoreCase = true)) "Paid" else "Received",
                                value = formatCurrency(net)
                            )
                        }
                        Text(
                            text = "Brokerage, STT, GST and stamp duty at typical delivery rates. Real brokers differ.",
                            fontSize = 10.sp,
                            color = LocalAppTheme.current.textSecondary,
                            modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)
                        )
                    }
                    lastOrderTraceId?.takeIf { it.isNotBlank() }?.let { traceId ->
                        TradeSummaryLine(label = "Trace", value = traceId)
                        onTraceSupportLookup?.let { lookup ->
                            OutlinedButton(
                                onClick = { lookup(traceId) },
                                modifier = Modifier.padding(top = 6.dp)
                            ) {
                                Text("Open Trace Support")
                            }
                        }
                    }
                    postTradeReview?.let { review ->
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 6.dp),
                            color = LocalAppTheme.current.textSecondary.copy(alpha = 0.15f)
                        )
                        Text(
                            text = review.summary,
                            fontSize = 11.sp,
                            color = LocalAppTheme.current.text,
                        )
                        TradeSummaryLine(
                            label = "P&L now",
                            value = formatCurrency(review.pnlNow),
                            valueColor = if (review.pnlNow >= 0.0) LocalAppTheme.current.positive else LocalAppTheme.current.negative
                        )
                        review.coaching.take(2).forEach { tip ->
                            Text(
                                text = "• $tip",
                                fontSize = 11.sp,
                                color = LocalAppTheme.current.textSecondary,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                }
            }
        }

        if (limitInvalid) {
            Text("Enter a valid limit price to continue.", fontSize = 12.sp, color = LocalAppTheme.current.negative)
        }
        Spacer(modifier = Modifier.height(12.dp))
    }

        HorizontalDivider(color = LocalAppTheme.current.textSecondary.copy(alpha = 0.12f))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(LocalAppTheme.current.card)
                .padding(horizontal = 20.dp)
                .padding(top = 12.dp, bottom = footerBottom),
        ) {
            if (orderExecutionLoading) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = LocalAppTheme.current.primary
                    )
                    Text(
                        text = "Recording the paper fill and refreshing your book...",
                        fontSize = 11.sp,
                        color = LocalAppTheme.current.textSecondary
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("Close") }
                TradeActionButton(
                    onClick = {
                        if (qty > 0) {
                            showConfirmDialog = true
                        }
                    },
                    isBuy = tradeType == "BUY",
                    enabled = qty > 0 && !limitInvalid && !triggerInvalid && !limitDeviationHardBlock && !copilotBlocksTrade && !orderExecutionLoading &&
                        (if (tradeType == "SELL") qty <= (currentHolding?.qty ?: 0) else canAfford),
                    modifier = Modifier.weight(2f),
                    height = 48.dp,
                ) {
                    if (orderExecutionLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = LocalContentColor.current
                        )
                    } else {
                        Text(
                            when (orderType) {
                                "MARKET" -> tradeType
                                "LIMIT" -> "LIMIT $tradeType"
                                "SL" -> "SL $tradeType"
                                else -> "SL-M $tradeType"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }

    // Order Confirmation Dialog
    if (showConfirmDialog) {
        Dialog(
            onDismissRequest = { showConfirmDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .clickable { showConfirmDialog = false },
                )
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = LocalAppTheme.current.card,
                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "Confirm practice $tradeType",
                            fontWeight = FontWeight.Bold,
                            color = if (tradeType == "BUY") LocalAppTheme.current.positive else LocalAppTheme.current.negative,
                        )
                        Text("${quote.symbol} • $qty share${if (qty == 1) "" else "s"}", color = LocalAppTheme.current.text)
                        Text(
                            when (orderType) {
                                "LIMIT" -> "Limit @ ₹${usFmt("%.2f", limitPrice)}"
                                "SL" -> "Stop-limit. Trigger ₹${usFmt("%.2f", triggerPrice)}, limit ₹${usFmt("%.2f", limitPrice)}. Queued until the trigger."
                                "SLM" -> "Stop-market. Trigger ₹${usFmt("%.2f", triggerPrice)}. Queued until the trigger."
                                else -> "Market"
                            },
                            color = LocalAppTheme.current.text,
                        )
                        Text("Est. value: ₹${usFmt("%,.2f", tradeValue)}", color = LocalAppTheme.current.text)
                        Text("Est. charges: ₹${usFmt("%.2f", totalCharges)}", color = LocalAppTheme.current.text)
                        Text(
                            "Net amount: ₹${usFmt("%,.2f", netAmount)}",
                            fontWeight = FontWeight.Bold,
                            color = LocalAppTheme.current.text,
                        )
                        TradeActionButton(
                            onClick = {
                                showConfirmDialog = false
                                when (orderType) {
                                    "SL", "SLM" -> viewModel.createTriggerOrder(
                                        symbol = quote.symbol,
                                        quantity = qty,
                                        side = tradeType,
                                        triggerPrice = triggerPrice,
                                        orderType = orderType,
                                        limitPrice = if (orderType == "SL") limitPrice else null,
                                    )
                                    "LIMIT" -> viewModel.placeAdvancedOrder(
                                        symbol = quote.symbol,
                                        quantity = qty,
                                        side = tradeType,
                                        orderType = "LIMIT",
                                        limitPrice = limitPrice,
                                    )
                                    else -> if (tradeType == "BUY") onBuy(qty) else onSell(qty)
                                }
                            },
                            isBuy = tradeType == "BUY",
                            modifier = Modifier.fillMaxWidth(),
                            height = 48.dp,
                        ) {
                            Text("Confirm $tradeType", fontWeight = FontWeight.Bold)
                        }
                        TextButton(
                            onClick = { showConfirmDialog = false },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Cancel")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TicketTrustToolsCard(
    portfolioActions: com.bysel.trader.data.models.CopilotPortfolioActionsResponse?,
    lastOrderTraceId: String?,
    hasEstimate: Boolean,
    onRefreshGuidance: () -> Unit,
    onTraceSupportLookup: ((String) -> Unit)? = null,
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        colors = CardDefaults.cardColors(containerColor = LocalAppTheme.current.surface),
        shape = RoundedCornerShape(10.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Trust & Support",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = LocalAppTheme.current.text,
                )
                InfoChip(
                    label = { Text(if (hasEstimate) "Estimate synced" else "Live quote synced") },
                )
            }

            portfolioActions?.let { actions ->
                Text(
                    text = "${actions.priority}: ${actions.rationale}",
                    fontSize = 11.sp,
                    color = LocalAppTheme.current.textSecondary,
                )
                actions.actions.take(2).forEach { action ->
                    Text(
                        text = "• $action",
                        fontSize = 11.sp,
                        color = LocalAppTheme.current.text,
                    )
                }
            } ?: Text(
                text = "Copilot portfolio guidance will appear here as account context refreshes.",
                fontSize = 11.sp,
                color = LocalAppTheme.current.textSecondary,
            )

            lastOrderTraceId?.takeIf { it.isNotBlank() }?.let { traceId ->
                Text(
                    text = "Latest support trace: $traceId",
                    fontSize = 11.sp,
                    color = LocalAppTheme.current.textSecondary,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onRefreshGuidance) {
                    Text("Refresh Guidance")
                }
                if (onTraceSupportLookup != null && !lastOrderTraceId.isNullOrBlank()) {
                    FilledTonalButton(onClick = { onTraceSupportLookup(lastOrderTraceId) }) {
                        Text("Open Trace")
                    }
                }
            }
        }
    }
}

// Keep legacy TradeDialog as a bridge for any external callers
@Composable
fun TradeDialog(
    quote: Quote,
    walletBalance: Double,
    marketStatus: MarketStatus?,
    onDismiss: () -> Unit,
    onBuy: (Int) -> Unit,
    onSell: (Int) -> Unit,
    viewModel: TradingViewModel,
) = TradeBottomSheet(
    quote = quote,
    walletBalance = walletBalance,
    marketStatus = marketStatus,
    onDismiss = onDismiss,
    onBuy = onBuy,
    onSell = onSell,
    onTraceSupportLookup = null,
    viewModel = viewModel,
)

@Composable
private fun TradeSummaryLine(
    label: String,
    value: String,
    valueColor: Color = LocalAppTheme.current.text
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 12.sp, color = LocalAppTheme.current.textSecondary)
        Text(value, fontSize = 12.sp, color = valueColor, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun StreamHealthPill(health: TradingViewModel.StreamHealth) {
    val infiniteTransition = rememberInfiniteTransition(label = "streamPulse")
    val alpha by infiniteTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
        label = "dotAlpha"
    )
    val theme = LocalAppTheme.current
    val dotColor = when (health) {
        TradingViewModel.StreamHealth.LIVE -> theme.positive
        TradingViewModel.StreamHealth.RECONNECTING -> theme.caution
        TradingViewModel.StreamHealth.CLOSED -> theme.textSecondary
        TradingViewModel.StreamHealth.OFFLINE -> theme.textSecondary
    }
    val label = when (health) {
        TradingViewModel.StreamHealth.LIVE -> "Delayed"
        TradingViewModel.StreamHealth.RECONNECTING -> "Reconnecting"
        TradingViewModel.StreamHealth.CLOSED -> "Closed"
        TradingViewModel.StreamHealth.OFFLINE -> "Offline"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .background(
                    color = dotColor.copy(alpha = if (health == TradingViewModel.StreamHealth.LIVE) alpha else 1f),
                    shape = CircleShape
                )
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(label, fontSize = 10.sp, color = dotColor)
    }
}

@Composable
fun AddFundsDialog(
    onDismiss: () -> Unit,
    onAddPracticeCredit: (Double) -> Unit,
) {
    var amount by remember { mutableStateOf("") }
    val presetAmounts = listOf(10000.0, 25000.0, 50000.0, 100000.0)
    val parsedAmount = amount.toDoubleOrNull() ?: 0.0

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = LocalAppTheme.current.card,
        title = {
            Text("Add practice credit", color = LocalAppTheme.current.text, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "BYSEL uses paper money only. Credit your simulation wallet instantly — no UPI or real payment.",
                    fontSize = 12.sp,
                    color = LocalAppTheme.current.textSecondary,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = filterDecimalInput(it, maxFractionDigits = 0) },
                    label = { Text("Amount (\u20B9)", color = LocalAppTheme.current.textSecondary) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done,
                    ),
                    colors = appOutlinedTextFieldColors(containerColor = LocalAppTheme.current.surface),
                )

                Text("Quick Add", fontSize = 12.sp, color = LocalAppTheme.current.textSecondary, modifier = Modifier.padding(bottom = 8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    presetAmounts.forEach { preset ->
                        Button(
                            onClick = { amount = preset.toInt().toString() },
                            modifier = Modifier.weight(1f).height(34.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = LocalAppTheme.current.mutedSurface,
                                contentColor = LocalAppTheme.current.text
                            ),
                            contentPadding = PaddingValues(horizontal = 4.dp)
                        ) {
                            Text("\u20B9${preset.toInt()/1000}K", fontSize = 10.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (parsedAmount > 0) onAddPracticeCredit(parsedAmount)
                },
                enabled = parsedAmount > 0,
                colors = ButtonDefaults.buttonColors(containerColor = LocalAppTheme.current.primary)
            ) {
                Text("Add practice credit", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = LocalAppTheme.current.primary)
            }
        }
    )
}
