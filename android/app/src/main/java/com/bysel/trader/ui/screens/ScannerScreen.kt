package com.bysel.trader.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bysel.trader.alerts.AlertsManager
import com.bysel.trader.data.CustomScannerFilters
import com.bysel.trader.data.ScannerBoard
import com.bysel.trader.data.ScannerBoards
import com.bysel.trader.data.WatchlistSymbols
import com.bysel.trader.data.models.ScannerAnomaly
import com.bysel.trader.data.models.ScannerPillar
import com.bysel.trader.data.models.ScannerRow
import com.bysel.trader.data.models.ScoreHistoryResponse
import com.bysel.trader.data.models.LiveScanResponse
import com.bysel.trader.data.models.LiveScanRow
import com.bysel.trader.data.models.FoScanResponse
import com.bysel.trader.data.models.FoScanRow
import com.bysel.trader.data.models.FoPerformanceResponse
import com.bysel.trader.data.models.ScreenFilterModel
import com.bysel.trader.data.models.ScreenDefinitionModel
import com.bysel.trader.data.models.SavedScreenModel
import com.bysel.trader.data.models.ScreensMetaResponse
import com.bysel.trader.data.models.FiiDiiResponse
import com.bysel.trader.data.models.DealsResponse
import com.bysel.trader.data.models.ValuationResponse
import com.bysel.trader.data.models.DealRowModel
import com.bysel.trader.data.models.DeliveryResponse
import com.bysel.trader.ui.components.CompactFilterChip
import com.bysel.trader.ui.components.HabitLiteracyCatalog
import com.bysel.trader.ui.components.exclusiveHorizontalScroll
import com.bysel.trader.ui.components.rememberHideOnScrollState
import com.bysel.trader.ui.format.usFmt
import com.bysel.trader.ui.format.formatSignedPct
import com.bysel.trader.ui.theme.AppTheme
import com.bysel.trader.ui.theme.LocalAppTheme
import com.bysel.trader.ui.theme.byselCardBorder
import com.bysel.trader.ui.theme.byselCardColors
import com.bysel.trader.ui.theme.byselCardElevation
import com.bysel.trader.viewmodel.TradingViewModel
import java.util.Locale

private enum class ScannerModeChip(val apiMode: String, val title: String) {
    LONG_TERM("long_term", "Long-term"),
    SWING("swing", "Swing"),
    HIGH_QUALITY("high_quality", "High Quality"),
    MOMENTUM("momentum", "QM Leaders"),
    VALUE("value", "Value"),
    QUALITY_SCREEN("quality_screen", "Quality screen"),
    CUSTOM("custom", "Custom"),
    SCREENS("screens", "My screens"),
    LIVE("live", "Live scans"),
    FLOWS("flows", "Flows"),
    FNO("fno", "F&O"),
}

/** ScanX-style live scans, served from /market/scanner/live. */
private enum class LiveScanChip(val apiMode: String, val title: String) {
    UNUSUAL_VOLUME("unusual_volume", "Unusual volume"),
    AT_52W_HIGH("at_52w_high", "52W high"),
    NEAR_52W_HIGH("near_52w_high", "Near 52W high"),
    AT_52W_LOW("at_52w_low", "52W low"),
    NEAR_52W_LOW("near_52w_low", "Near 52W low"),
    FALL_FROM_HIGH("fall_from_52w_high", "Fallen 5%+"),
    RISE_FROM_LOW("rise_from_52w_low", "Risen 5%+"),
    PIVOT_BREAKOUT("pivot_breakout", "Pivot breakout"),
    PIVOT_BREAKDOWN("pivot_breakdown", "Pivot breakdown"),
    DAY_HIGH("day_high", "Day high"),
    DAY_LOW("day_low", "Day low"),
    OPEN_AT_HIGH("open_at_high", "Open at high"),
    OPEN_AT_LOW("open_at_low", "Open at low"),
    INTRADAY_RECOVERY("intraday_recovery", "Recovery"),
    INTRADAY_FADED("intraday_fall_from_open", "Faded"),
    GAP_UP("gap_up_holding", "Gap-up holding"),
    GAP_DOWN("gap_down_holding", "Gap-down holding"),
    CANDLESTICK("candlestick_patterns", "Candlesticks"),
    BIG_UP("big_mover_up", "Up 5%+"),
    BIG_DOWN("big_mover_down", "Down 5%+"),
}

private enum class SwingSetupFilter(val key: String, val title: String) {
    ALL("all", "All"),
    PULLBACK("pullback", "Pullback"),
    BREAKOUT("breakout", "Breakout"),
}

@Composable
fun ScannerScreen(
    viewModel: TradingViewModel,
    onBack: () -> Unit,
    onOpenSymbol: (ScannerRow) -> Unit,
    onOpenPaperGym: () -> Unit,
    onOpenOptionsGym: () -> Unit = onOpenPaperGym,
    onOpenFuturesGym: () -> Unit = onOpenPaperGym,
    onPracticeOptions: (String) -> Unit = { onOpenOptionsGym() },
    onPracticeFutures: (String) -> Unit = { onOpenFuturesGym() },
    onAskAi: (String) -> Unit = {},
    onPracticeBuy: ((ScannerRow) -> Unit)? = null,
) {
    val theme = LocalAppTheme.current
    val scannerByMode by viewModel.scannerByMode.collectAsStateWithLifecycle()
    val loading by viewModel.scannerLoading.collectAsStateWithLifecycle()
    val error by viewModel.scannerError.collectAsStateWithLifecycle()
    val watchlist by viewModel.watchlist.collectAsStateWithLifecycle()
    val customFilters by viewModel.customScannerFilters.collectAsStateWithLifecycle()
    val scannerBoards by viewModel.scannerBoards.collectAsStateWithLifecycle()
    val sectorFocus by viewModel.scannerSectorFocus.collectAsStateWithLifecycle()
    var selectedKey by rememberSaveable { mutableStateOf(ScannerModeChip.LONG_TERM.name) }
    var setupFilterKey by rememberSaveable { mutableStateOf(SwingSetupFilter.ALL.name) }
    var showSaveBoardDialog by rememberSaveable { mutableStateOf(false) }
    var newBoardName by rememberSaveable { mutableStateOf("") }
    var pendingDeleteBoardId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = runCatching { ScannerModeChip.valueOf(selectedKey) }
        .getOrDefault(ScannerModeChip.LONG_TERM)
    val setupFilter = runCatching { SwingSetupFilter.valueOf(setupFilterKey) }
        .getOrDefault(SwingSetupFilter.ALL)
    var liveScanKey by rememberSaveable { mutableStateOf(LiveScanChip.UNUSUAL_VOLUME.name) }
    val liveScanChip = runCatching { LiveScanChip.valueOf(liveScanKey) }
        .getOrDefault(LiveScanChip.UNUSUAL_VOLUME)
    val liveScans by viewModel.liveScanByMode.collectAsStateWithLifecycle()
    val liveScanLoading by viewModel.liveScanLoading.collectAsStateWithLifecycle()
    val liveScanError by viewModel.liveScanError.collectAsStateWithLifecycle()
    val foScanPack by viewModel.foScanPack.collectAsStateWithLifecycle()
    val foScanLoading by viewModel.foScanLoading.collectAsStateWithLifecycle()
    val foPerformance by viewModel.foPerformance.collectAsStateWithLifecycle()
    val foPerformanceLoading by viewModel.foPerformanceLoading.collectAsStateWithLifecycle()
    val fiiDii by viewModel.fiiDii.collectAsStateWithLifecycle()
    val deals by viewModel.deals.collectAsStateWithLifecycle()
    val valuation by viewModel.valuation.collectAsStateWithLifecycle()
    val delivery by viewModel.delivery.collectAsStateWithLifecycle()
    val flowsLoading by viewModel.flowsLoading.collectAsStateWithLifecycle()
    val payload = scannerByMode[selected.apiMode]
    val activeBoard = scannerBoards.active
    val canSaveBoard = selected != ScannerModeChip.FNO &&
        selected != ScannerModeChip.LIVE &&
        selected != ScannerModeChip.SCREENS &&
        selected != ScannerModeChip.FLOWS &&
        scannerBoards.boards.size < ScannerBoards.MAX_BOARDS

    LaunchedEffect(Unit) {
        viewModel.ensureCustomScannerFiltersLoaded()
        viewModel.ensureScannerBoardsLoaded()
    }

    var appliedSavedBoard by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(scannerBoards.activeId) {
        if (appliedSavedBoard) return@LaunchedEffect
        val board = scannerBoards.active ?: return@LaunchedEffect
        selectedKey = board.mode
        setupFilterKey = board.setupFilter
        appliedSavedBoard = true
    }

    LaunchedEffect(selected) {
        when (selected) {
            ScannerModeChip.FNO -> {
                viewModel.loadFoScans()
                viewModel.loadFoPerformance()
            }
            ScannerModeChip.LIVE -> viewModel.loadLiveScans(liveScanChip.apiMode)
            ScannerModeChip.SCREENS -> {
                viewModel.loadScreensMeta()
                viewModel.loadSavedScreens()
            }
            ScannerModeChip.FLOWS -> viewModel.loadFlows()
            else -> viewModel.loadMarketScanner(selected.apiMode)
        }
    }
    LaunchedEffect(selected, liveScanChip) {
        if (selected == ScannerModeChip.LIVE) {
            viewModel.loadLiveScans(liveScanChip.apiMode)
        }
    }

    val hideOnScroll = rememberHideOnScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.surface)
            .nestedScroll(hideOnScroll.connection)
            .animateContentSize(),
    ) {
        AnimatedVisibility(
            visible = hideOnScroll.expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = theme.text)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("Scanner", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = theme.text)
                    Text(
                        "BYSEL Score · paper practice, not a broker",
                        fontSize = 12.sp,
                        color = theme.textSecondary,
                    )
                }
                IconButton(
                    onClick = {
                        when (selected) {
                            ScannerModeChip.FNO -> viewModel.loadFoScans(force = true)
                            ScannerModeChip.LIVE -> viewModel.loadLiveScans(liveScanChip.apiMode, force = true)
                            else -> viewModel.loadMarketScanner(selected.apiMode, force = true)
                        }
                    },
                    enabled = when (selected) {
                        ScannerModeChip.FNO -> !foScanLoading
                        ScannerModeChip.LIVE -> !liveScanLoading
                        else -> !loading
                    },
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh", tint = theme.primary)
                }
            }
        }

        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .exclusiveHorizontalScroll()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!hideOnScroll.expanded) {
                item(key = "back") {
                    IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = theme.text)
                    }
                }
            }
            items(ScannerModeChip.entries.toList(), key = { it.name }) { chip ->
                CompactFilterChip(
                    selected = selected == chip && activeBoard == null,
                    onClick = {
                        selectedKey = chip.name
                        appliedSavedBoard = true
                        viewModel.clearActiveScannerBoard()
                    },
                    label = chip.title,
                )
            }
        }

        if (selected != ScannerModeChip.LIVE &&
            selected != ScannerModeChip.SCREENS &&
            selected != ScannerModeChip.FLOWS &&
            (selected != ScannerModeChip.FNO || scannerBoards.boards.isNotEmpty())
        ) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .exclusiveHorizontalScroll()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(scannerBoards.boards, key = { it.id }) { board ->
                    FilterChip(
                        selected = board.id == activeBoard?.id,
                        onClick = {
                            selectedKey = board.mode
                            setupFilterKey = board.setupFilter
                            appliedSavedBoard = true
                            viewModel.applyScannerBoard(board.id)
                        },
                        label = {
                            Text(
                                board.chipLabel(),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = theme.primary.copy(alpha = 0.18f),
                            selectedLabelColor = theme.text,
                        ),
                    )
                }
                item(key = "save_board") {
                    FilterChip(
                        selected = false,
                        enabled = canSaveBoard,
                        onClick = {
                            newBoardName = ScannerBoards.defaultName(selected.name, scannerBoards.boards.size)
                            showSaveBoardDialog = true
                        },
                        label = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Filled.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Save board", fontSize = 11.sp)
                            }
                        },
                    )
                }
            }
            if (!canSaveBoard) {
                Text(
                    text = if (selected == ScannerModeChip.FNO) {
                        "Boards save equity scans; the F&O hub has its own practice picks."
                    } else {
                        "Board limit reached (${ScannerBoards.MAX_BOARDS}). Delete one to save another."
                    },
                    fontSize = 11.sp,
                    color = theme.textSecondary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                )
            }
            if (activeBoard != null && selected != ScannerModeChip.FNO) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = {
                            viewModel.updateActiveScannerBoard(selected.name, setupFilter.name)
                        },
                    ) {
                        Text("Update board", fontSize = 12.sp)
                    }
                    TextButton(onClick = { pendingDeleteBoardId = activeBoard.id }) {
                        Text("Delete", fontSize = 12.sp, color = theme.negative)
                    }
                }
            }
        }

        when {
            selected == ScannerModeChip.FNO -> {
                FoScanBoard(
                    pack = foScanPack,
                    loading = foScanLoading,
                    performance = foPerformance,
                    performanceLoading = foPerformanceLoading,
                    onRefresh = { viewModel.loadFoScans(force = true); viewModel.loadFoPerformance(force = true) },
                    onOpenOptionsGym = onOpenOptionsGym,
                    onOpenFuturesGym = onOpenFuturesGym,
                    onAskAi = onAskAi,
                    onOpenSymbol = { symbol -> onOpenSymbol(ScannerRow(symbol = symbol)) },
                    onPracticeFutures = onPracticeFutures,
                )
            }
            selected == ScannerModeChip.SCREENS -> {
                CustomScreensBoard(
                    viewModel = viewModel,
                    onOpenSymbol = onOpenSymbol,
                )
            }
            selected == ScannerModeChip.FLOWS -> {
                FlowsBoard(
                    fiiDii = fiiDii,
                    deals = deals,
                    valuation = valuation,
                    delivery = delivery,
                    loading = flowsLoading,
                    onRefresh = { viewModel.loadFlows(force = true) },
                    onOpenSymbol = { symbol -> onOpenSymbol(ScannerRow(symbol = symbol)) },
                    onAskAi = onAskAi,
                )
            }
            selected == ScannerModeChip.LIVE -> {
                LiveScanBoard(
                    chips = LiveScanChip.entries.toList(),
                    selectedChip = liveScanChip,
                    payload = liveScans[liveScanChip.apiMode],
                    loading = liveScanLoading && liveScans[liveScanChip.apiMode] == null,
                    error = liveScanError,
                    onSelectChip = { liveScanKey = it.name },
                    onRetry = { viewModel.loadLiveScans(liveScanChip.apiMode, force = true) },
                    onOpenSymbol = { row ->
                        onOpenSymbol(
                            ScannerRow(
                                symbol = row.symbol,
                                name = row.name,
                                last = row.last,
                                pctChange = row.pctChange,
                            )
                        )
                    },
                    onPracticeOptions = onPracticeOptions,
                    onAskAi = onAskAi,
                )
            }
            loading && payload == null -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = theme.primary)
                }
            }
            error != null && payload == null -> {
                Column(modifier = Modifier.padding(24.dp)) {
                    Text(error ?: "Scanner unavailable", color = theme.text)
                    Spacer(modifier = Modifier.height(12.dp))
                    FilledTonalButton(onClick = { viewModel.loadMarketScanner(selected.apiMode, force = true) }) {
                        Text("Retry")
                    }
                }
            }
            else -> {
                val rawRows = payload?.rows.orEmpty()
                val focusSymbols = sectorFocus?.symbols.orEmpty().toSet()
                val focusedRaw = if (focusSymbols.isEmpty()) {
                    rawRows
                } else {
                    rawRows.filter { it.symbol.trim().uppercase() in focusSymbols }
                }
                val rows = when (selected) {
                    ScannerModeChip.SWING -> {
                        val typed = when (setupFilter) {
                            SwingSetupFilter.ALL -> focusedRaw
                            else -> focusedRaw.filter {
                                it.setup?.displayType.equals(setupFilter.key, ignoreCase = true)
                            }
                        }
                        typed.take(15)
                    }
                    ScannerModeChip.CUSTOM -> focusedRaw
                        .filter { it.matchesCustom(customFilters) }
                        .sortedByDescending { it.displayScore }
                    else -> focusedRaw
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        Text(
                            "Strong / Good / Mixed / Weak / Poor — paper practice, never Buy/Sell.",
                            fontSize = 12.sp,
                            color = theme.textSecondary,
                        )
                    }
                    if (selected == ScannerModeChip.MOMENTUM) {
                        item {
                            val regime = when (payload?.qmRegime) {
                                "on" -> "Regime On — Nifty 12-month return is positive in this snapshot."
                                "off" -> "Regime Off — late-cycle tape. Not a buy label."
                                else -> "Regime — until a full Nifty 12-month series is cached."
                            }
                            Text(
                                "Quality names only. Speculative runners stay off this list. $regime",
                                fontSize = 12.sp,
                                color = theme.textSecondary,
                            )
                        }
                    }
                    if (sectorFocus != null) {
                        item {
                            FilterChip(
                                selected = true,
                                onClick = { viewModel.clearScannerSectorFocus() },
                                label = {
                                    Text(
                                        "${sectorFocus?.sector} · ${focusSymbols.size} heatmap names  ·  tap to clear"
                                    )
                                },
                            )
                        }
                    }
                    if (selected == ScannerModeChip.CUSTOM) {
                        item {
                            CustomFilterChips(
                                filters = customFilters,
                                onMinScore = viewModel::toggleCustomScannerMinScore,
                                onRsi = viewModel::toggleCustomScannerRsi,
                                onDma = viewModel::toggleCustomScannerDma,
                                onVolume = viewModel::toggleCustomScannerVolume,
                                onMaxPe = viewModel::toggleCustomScannerMaxPe,
                                onMinChange = viewModel::toggleCustomScannerMinChange,
                                onClear = viewModel::clearCustomScannerFilters,
                            )
                        }
                    }

                    if (selected == ScannerModeChip.SWING) {
                        item {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(SwingSetupFilter.entries.toList(), key = { it.name }) { chip ->
                                    FilterChip(
                                        selected = setupFilter == chip,
                                        onClick = { setupFilterKey = chip.name },
                                        label = { Text(chip.title) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = theme.primary.copy(alpha = 0.2f),
                                            selectedLabelColor = theme.text,
                                        ),
                                    )
                                }
                            }
                        }
                    }

                    if (selected == ScannerModeChip.QUALITY_SCREEN &&
                        rows.isNotEmpty() &&
                        rows.none { it.qualityScreen?.matches == true }
                    ) {
                        item {
                            Text(
                                "Closest fits — no name passed every available check. Educational only.",
                                fontSize = 13.sp,
                                color = theme.textSecondary,
                            )
                        }
                    }

                    if (rows.isEmpty() && !loading) {
                        item {
                            Text(
                                when (selected) {
                                    ScannerModeChip.CUSTOM ->
                                        "No names match these chips. Clear a chip or refresh."
                                    ScannerModeChip.QUALITY_SCREEN ->
                                        "No Quality-screen names yet. Refresh to score this list again."
                                    ScannerModeChip.MOMENTUM ->
                                        "No quality survivors in this universe yet. Speculative runners stay off this list."
                                    else ->
                                        "No names in this list yet. Refresh to try again."
                                },
                                color = theme.textSecondary,
                            )
                        }
                    }

                    if (rows.isEmpty() && focusSymbols.isNotEmpty()) {
                        item {
                            Text(
                                "Those heatmap names are not in this scanner bucket yet. Open a name for live quote + score when available.",
                                fontSize = 12.sp,
                                color = theme.textSecondary,
                            )
                        }
                        items(focusSymbols.toList(), key = { it }) { symbol ->
                            FilterChip(
                                selected = false,
                                onClick = { onOpenSymbol(ScannerRow(symbol = symbol)) },
                                label = { Text(symbol) },
                            )
                        }
                    }

                    items(rows, key = { it.symbol }) { row ->
                        val watched = watchlist.any { WatchlistSymbols.matches(it, row.symbol) }
                        ScannerStockRow(
                            row = row,
                            mode = selected,
                            watched = watched,
                            onClick = { onOpenSymbol(row) },
                            onWatchlist = {
                                if (watched) {
                                    viewModel.removeFromWatchlist(row.symbol)
                                } else {
                                    viewModel.addToWatchlist(row.symbol)
                                }
                            },
                            onPracticeBuy = if (selected != ScannerModeChip.FNO) {
                                onPracticeBuy?.let { buy -> { buy(row) } }
                            } else {
                                null
                            },
                        )
                    }
                }
            }
        }
    }

    if (showSaveBoardDialog) {
        AlertDialog(
            onDismissRequest = { showSaveBoardDialog = false },
            title = { Text("Save this scan") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Stores the open tab and Custom chips on this device. Same paper list — not a buy list.",
                        fontSize = 13.sp,
                        color = theme.textSecondary,
                    )
                    OutlinedTextField(
                        value = newBoardName,
                        onValueChange = { newBoardName = it.take(ScannerBoards.MAX_NAME) },
                        label = { Text("Board name") },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.saveScannerBoard(newBoardName, selected.name, setupFilter.name)
                        showSaveBoardDialog = false
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showSaveBoardDialog = false }) { Text("Cancel") }
            },
        )
    }

    pendingDeleteBoardId?.let { boardId ->
        val name = scannerBoards.boards.firstOrNull { it.id == boardId }?.name ?: "this board"
        AlertDialog(
            onDismissRequest = { pendingDeleteBoardId = null },
            title = { Text("Delete $name?") },
            text = { Text("The live scan stays. Only this saved view is removed.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteScannerBoard(boardId)
                        pendingDeleteBoardId = null
                    }
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteBoardId = null }) { Text("Keep") }
            },
        )
    }
}

private fun ScannerBoard.chipLabel(): String {
    val extra = when (mode) {
        "CUSTOM" -> if (filters.activeCount > 0) " · ${filters.activeCount}" else ""
        "SWING" -> when (setupFilter) {
            "PULLBACK" -> " · Pullback"
            "BREAKOUT" -> " · Breakout"
            else -> ""
        }
        else -> ""
    }
    return name + extra
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FoScanBoard(
    pack: FoScanResponse?,
    loading: Boolean,
    performance: FoPerformanceResponse?,
    performanceLoading: Boolean,
    onRefresh: () -> Unit,
    onOpenOptionsGym: () -> Unit,
    onOpenFuturesGym: () -> Unit,
    onAskAi: (String) -> Unit,
    onOpenSymbol: (String) -> Unit,
    onPracticeFutures: (String) -> Unit,
) {
    val theme = LocalAppTheme.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = byselCardColors(),
                elevation = byselCardElevation(),
                border = byselCardBorder(),
                shape = RoundedCornerShape(14.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Paper F&O practice", fontWeight = FontWeight.SemiBold, color = theme.text)
                    Text(
                        "Educational only — not a live F&O ticket. Open Options or Futures to practise.",
                        fontSize = 13.sp,
                        color = theme.textSecondary,
                        lineHeight = 18.sp,
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(onClick = onOpenOptionsGym) {
                            Text("Open Options", maxLines = 1)
                        }
                        OutlinedButton(onClick = onOpenFuturesGym) {
                            Text("Open Futures", maxLines = 1)
                        }
                    }
                    HabitLiteracyCatalog.fnoScannerLinks.forEach { link ->
                        TextButton(
                            onClick = { onAskAi(link.learnQuery) },
                            contentPadding = PaddingValues(0.dp),
                        ) {
                            Text(
                                text = "Learn: ${link.title}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = theme.primary,
                            )
                        }
                    }
                }
            }
        }

        item {
            FoParticipationCard(
                pack = pack,
                loading = loading,
                onRefresh = onRefresh,
                onOpenSymbol = onOpenSymbol,
                onPracticeFutures = onPracticeFutures,
                onAskAi = onAskAi,
            )
        }

        item {
            FoTrackRecordCard(performance = performance, loading = performanceLoading, onRefresh = onRefresh)
        }

        pack?.education?.takeIf { it.isNotEmpty() }?.let { lines ->
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = byselCardColors(),
                    elevation = byselCardElevation(),
                    border = byselCardBorder(),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("How to read OI", fontWeight = FontWeight.SemiBold, color = theme.text)
                        lines.forEach { line ->
                            Text("• $line", fontSize = 12.sp, color = theme.textSecondary, lineHeight = 17.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FoParticipationCard(
    pack: FoScanResponse?,
    loading: Boolean,
    onRefresh: () -> Unit,
    onOpenSymbol: (String) -> Unit,
    onPracticeFutures: (String) -> Unit,
    onAskAi: (String) -> Unit,
) {
    val theme = LocalAppTheme.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = byselCardColors(),
        elevation = byselCardElevation(),
        border = byselCardBorder(),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("OI participation", fontWeight = FontWeight.SemiBold, color = theme.text)
                    Text(
                        "Futures build-up and index PCR from the exchange snapshot.",
                        fontSize = 12.sp,
                        color = theme.textSecondary,
                    )
                }
                IconButton(onClick = onRefresh, enabled = !loading) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh OI", tint = theme.primary)
                }
            }
            when {
                loading && pack == null -> {
                    CircularProgressIndicator(
                        color = theme.primary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(22.dp),
                    )
                }
                pack == null || (pack.indices.isEmpty() && pack.stocks.isEmpty()) -> {
                    Text(
                        pack?.notes?.lastOrNull()
                            ?: "The exchange OI snapshot did not load. Nothing is filled in — retry when the feed answers.",
                        fontSize = 12.sp,
                        color = theme.textSecondary,
                    )
                }
                else -> {
                    pack.indices.forEach { row -> FoScanRowLine(row, onOpenSymbol, onPracticeFutures, onAskAi) }
                    if (pack.stocks.isNotEmpty()) {
                        Text(
                            "Top stock futures by OI change",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = theme.text,
                        )
                        pack.stocks.take(8).forEach { row -> FoScanRowLine(row, onOpenSymbol, onPracticeFutures, onAskAi) }
                    }
                    pack.pcr.filter { it.pcr != null }.forEach { p ->
                        Text(
                            "${p.symbol} PCR ${p.pcr} — ${p.label}",
                            fontSize = 12.sp,
                            color = theme.textSecondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FoScanRowLine(
    row: FoScanRow,
    onOpenSymbol: (String) -> Unit,
    onPracticeFutures: (String) -> Unit,
    onAskAi: (String) -> Unit,
) {
    val theme = LocalAppTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpenSymbol(row.symbol) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(row.symbol, fontWeight = FontWeight.SemiBold, color = theme.text, fontSize = 14.sp)
            if (row.buildUpLabel.isNotBlank()) {
                Text(
                    row.buildUpLabel,
                    fontSize = 11.sp,
                    color = theme.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(formatLast(row.last), fontSize = 13.sp, color = theme.text)
            Text(
                formatSignedPct(row.pctChange),
                fontSize = 12.sp,
                color = if (row.pctChange >= 0) theme.positive else theme.negative,
            )
        }
        TextButton(onClick = { onPracticeFutures(row.symbol) }, contentPadding = PaddingValues(0.dp)) {
            Text("Practice", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = theme.primary)
        }
        TextButton(
            onClick = {
                val why = row.buildUpLabel.ifBlank { "this OI reading" }
                onAskAi("Explain for a beginner: $why on ${row.symbol} futures. What does it mean and what should I check next?")
            },
            contentPadding = PaddingValues(0.dp),
        ) {
            Text("Ask AI", fontSize = 12.sp, color = theme.primary)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FoTrackRecordCard(
    performance: FoPerformanceResponse?,
    loading: Boolean,
    onRefresh: () -> Unit,
) {
    val theme = LocalAppTheme.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = byselCardColors(),
        elevation = byselCardElevation(),
        border = byselCardBorder(),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Your paper track record", fontWeight = FontWeight.SemiBold, color = theme.text)
                    Text(
                        "Realized P&L from closed paper option and future round trips.",
                        fontSize = 12.sp,
                        color = theme.textSecondary,
                    )
                }
                IconButton(onClick = onRefresh, enabled = !loading) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh track record", tint = theme.primary)
                }
            }
            when {
                loading && performance == null -> {
                    CircularProgressIndicator(
                        color = theme.primary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(22.dp),
                    )
                }
                performance == null || performance.trades == 0 -> {
                    Text(
                        performance?.notes?.joinToString(" ")
                            ?: "No closed paper F&O round trips yet.",
                        fontSize = 12.sp,
                        color = theme.textSecondary,
                    )
                }
                else -> {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        TrackStat("Trades", "${performance.trades}")
                        TrackStat("Win rate", "${performance.winRatePct}%")
                        TrackStat("Realized", formatInr0(performance.realized))
                        TrackStat("Avg win", formatInr0(performance.avgWin))
                        TrackStat("Avg loss", formatInr0(performance.avgLoss))
                        TrackStat("Max DD", formatInr0(performance.maxDrawdown))
                        performance.winDaysPct?.let { TrackStat("Win days", "$it%") }
                    }
                    if (performance.curve.size >= 2) {
                        FoEquityCurve(
                            points = performance.curve.map { it.cumulative },
                            positive = performance.realized >= 0,
                        )
                    }
                    if (performance.recentTrades.isNotEmpty()) {
                        Text(
                            "Latest round trips",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = theme.text,
                        )
                        performance.recentTrades.take(5).forEach { trade ->
                            Text(
                                "${trade.symbol} · ${trade.direction} ${trade.qty} · ${formatInr2(trade.pnl)}",
                                fontSize = 12.sp,
                                color = if (trade.pnl >= 0) theme.positive else theme.negative,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    performance.notes.forEach { note ->
                        Text(note, fontSize = 11.sp, color = theme.textSecondary, lineHeight = 15.sp)
                    }
                }
            }
        }
    }
}

private fun formatInr0(value: Double): String = "₹${String.format(Locale.US, "%,.0f", value)}"
private fun formatInr2(value: Double): String = "₹${String.format(Locale.US, "%,.2f", value)}"
private fun formatCr(value: Double?): String =
    if (value == null) "—" else "₹${String.format(Locale.US, "%,.0f", value)} Cr"

@Composable
private fun FlowsBoard(
    fiiDii: FiiDiiResponse?,
    deals: DealsResponse?,
    valuation: ValuationResponse?,
    delivery: DeliveryResponse?,
    loading: Boolean,
    onRefresh: () -> Unit,
    onOpenSymbol: (String) -> Unit,
    onAskAi: (String) -> Unit,
) {
    val theme = LocalAppTheme.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Market flows & valuation", fontWeight = FontWeight.SemiBold, color = theme.text)
                    Text(
                        "What big money did — and what the index costs.",
                        fontSize = 12.sp,
                        color = theme.textSecondary,
                    )
                }
                IconButton(onClick = onRefresh, enabled = !loading) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh flows", tint = theme.primary)
                }
            }
        }

        // --- Index valuation ---
        item {
            Card(colors = byselCardColors(), elevation = byselCardElevation(), border = byselCardBorder(), shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Index valuation", fontWeight = FontWeight.SemiBold, color = theme.text)
                    val rows = valuation?.indexes.orEmpty()
                    if (rows.isEmpty()) {
                        Text(
                            valuation?.notes?.joinToString(" ") ?: "Valuation feed did not load.",
                            fontSize = 12.sp, color = theme.textSecondary,
                        )
                    } else {
                        rows.forEach { row ->
                            val peBand = row.peBand
                            val bandText = peBand?.percentile?.let {
                                " · PE in its ${(it).toInt()}% band"
                            } ?: (if (peBand != null) " · band building" else "")
                            Text(
                                "${row.index}: PE ${row.pe ?: "—"} · PB ${row.pb ?: "—"} · yield ${row.divYield ?: "—"}%$bandText",
                                fontSize = 13.sp,
                                color = theme.text,
                            )
                        }
                    }
                    valuation?.education?.forEach { line ->
                        Text("• $line", fontSize = 11.sp, color = theme.textSecondary, lineHeight = 15.sp)
                    }
                }
            }
        }

        // --- FII / DII ---
        item {
            Card(colors = byselCardColors(), elevation = byselCardElevation(), border = byselCardBorder(), shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("FII / DII activity", fontWeight = FontWeight.SemiBold, color = theme.text)
                    val rows = fiiDii?.rows.orEmpty()
                    if (rows.isEmpty()) {
                        Text(
                            fiiDii?.notes?.joinToString(" ") ?: "Flows feed did not load.",
                            fontSize = 12.sp, color = theme.textSecondary,
                        )
                    } else {
                        rows.forEach { row ->
                            val net = row.netCr
                            Text(
                                "${row.category} · net ${formatCr(net)}",
                                fontSize = 13.sp,
                                color = when {
                                    net == null -> theme.text
                                    net >= 0 -> theme.positive
                                    else -> theme.negative
                                },
                            )
                        }
                    }
                    fiiDii?.education?.forEach { line ->
                        Text("• $line", fontSize = 11.sp, color = theme.textSecondary, lineHeight = 15.sp)
                    }
                }
            }
        }

        // --- Bulk / block deals ---
        item {
            Card(colors = byselCardColors(), elevation = byselCardElevation(), border = byselCardBorder(), shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Bulk & block deals", fontWeight = FontWeight.SemiBold, color = theme.text)
                    val bulk = deals?.bulk.orEmpty()
                    val block = deals?.block.orEmpty()
                    if (bulk.isEmpty() && block.isEmpty()) {
                        Text(
                            deals?.notes?.joinToString(" ") ?: "Deals feed did not load.",
                            fontSize = 12.sp, color = theme.textSecondary,
                        )
                    } else {
                        if (bulk.isNotEmpty()) {
                            Text("Bulk deals (≥0.5% of shares)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = theme.text)
                            bulk.take(6).forEach { d ->
                                DealLine(d, onOpenSymbol)
                            }
                        }
                        if (block.isNotEmpty()) {
                            Text("Block deals (₹5cr+ negotiated)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = theme.text)
                            block.take(6).forEach { d ->
                                DealLine(d, onOpenSymbol)
                            }
                        }
                    }
                    deals?.education?.forEach { line ->
                        Text("• $line", fontSize = 11.sp, color = theme.textSecondary, lineHeight = 15.sp)
                    }
                }
            }
        }
        // --- Deliverable % (yesterday's truth) ---
        item {
            Card(colors = byselCardColors(), elevation = byselCardElevation(), border = byselCardBorder(), shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Deliverable % (yesterday)", fontWeight = FontWeight.SemiBold, color = theme.text)
                    val high = delivery?.highDelivery.orEmpty()
                    val low = delivery?.lowDelivery.orEmpty()
                    if (high.isEmpty() && low.isEmpty()) {
                        Text(
                            delivery?.notes?.joinToString(" ") ?: "Delivery data did not load.",
                            fontSize = 12.sp, color = theme.textSecondary,
                        )
                    } else {
                        if (high.isNotEmpty()) {
                            Text("Heavy delivery — investors kept what they bought", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = theme.positive)
                            high.take(5).forEach { d ->
                                Text(
                                    "${d.symbol} · ${d.deliveryPct}% delivered · close ₹${usFmt("%.2f", d.close)}",
                                    fontSize = 12.sp,
                                    color = theme.text,
                                    modifier = Modifier.clickable { onOpenSymbol(d.symbol) },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (low.isNotEmpty()) {
                            Text("Thin delivery — mostly intraday flipping", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = theme.negative)
                            low.take(5).forEach { d ->
                                Text(
                                    "${d.symbol} · ${d.deliveryPct}% delivered · close ₹${usFmt("%.2f", d.close)}",
                                    fontSize = 12.sp,
                                    color = theme.text,
                                    modifier = Modifier.clickable { onOpenSymbol(d.symbol) },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    delivery?.education?.forEach { line ->
                        Text("• $line", fontSize = 11.sp, color = theme.textSecondary, lineHeight = 15.sp)
                    }
                    TextButton(
                        onClick = {
                            val top = delivery?.highDelivery?.firstOrNull()?.symbol
                            onAskAi(
                                if (top != null) "What does high delivery percentage mean for $top and how should a beginner read yesterday's delivery data?"
                                else "How should a beginner read deliverable percentage data in Indian stocks?"
                            )
                        },
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text("Ask ISM about delivery data", fontSize = 12.sp, color = theme.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun DealLine(deal: DealRowModel, onOpenSymbol: (String) -> Unit) {
    val theme = LocalAppTheme.current
    val side = when {
        (deal.buyQty ?: 0L) > 0L -> "BOUGHT"
        (deal.sellQty ?: 0L) > 0L -> "SOLD"
        else -> "TRADED"
    }
    val qty = deal.buyQty ?: deal.sellQty ?: 0L
    val price = deal.buyPrice ?: deal.sellPrice
    Text(
        buildString {
            append("${deal.symbol} · $side ${String.format(Locale.US, "%,d", qty)}")
            if (price != null) append(" @ ₹${String.format(Locale.US, "%,.2f", price)}")
        },
        fontSize = 12.sp,
        color = theme.textSecondary,
        modifier = Modifier.clickable { onOpenSymbol(deal.symbol) },
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun TrackStat(label: String, value: String) {
    val theme = LocalAppTheme.current
    Column {
        Text(label, fontSize = 10.sp, color = theme.textSecondary)
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = theme.text)
    }
}

/** Minimal cumulative P&L line — no chart library, matches the in-app chart language. */
@Composable
private fun FoEquityCurve(points: List<Double>, positive: Boolean) {
    val theme = LocalAppTheme.current
    val color = if (positive) theme.positive else theme.negative
    val line = remember(points) {
        val lo = points.min()
        val hi = points.max()
        val span = (hi - lo).takeIf { it > 0.0 } ?: 1.0
        points.map { ((it - lo) / span).toFloat().coerceIn(0f, 1f) }
    }
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp),
    ) {
        if (line.size < 2) return@Canvas
        val step = size.width / (line.size - 1)
        var prev: Offset? = null
        line.forEachIndexed { index, norm ->
            val point = Offset(index * step, size.height * (1f - norm))
            prev?.let { drawLine(color, it, point, strokeWidth = 4f) }
            prev = point
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveScanBoard(
    chips: List<LiveScanChip>,
    selectedChip: LiveScanChip,
    payload: LiveScanResponse?,
    loading: Boolean,
    error: String?,
    onSelectChip: (LiveScanChip) -> Unit,
    onRetry: () -> Unit,
    onOpenSymbol: (LiveScanRow) -> Unit,
    onPracticeOptions: (String) -> Unit,
    onAskAi: (String) -> Unit,
) {
    val theme = LocalAppTheme.current
    Column(modifier = Modifier.fillMaxSize()) {
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .exclusiveHorizontalScroll()
                .padding(horizontal = 12.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(chips, key = { it.name }) { chip ->
                CompactFilterChip(
                    selected = chip == selectedChip,
                    onClick = { onSelectChip(chip) },
                    label = chip.title,
                )
            }
        }
        when {
            loading && payload == null -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = theme.primary)
                }
            }
            error != null && payload == null -> {
                Column(modifier = Modifier.padding(24.dp)) {
                    Text(error, color = theme.text)
                    Spacer(modifier = Modifier.height(12.dp))
                    FilledTonalButton(onClick = onRetry) {
                        Text("Retry")
                    }
                }
            }
            payload == null -> {}
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item {
                        Text(payload.label, fontWeight = FontWeight.SemiBold, color = theme.text)
                    }
                    payload.education.forEach { line ->
                        item(key = "edu_$line") {
                            Text(
                                line,
                                fontSize = 12.sp,
                                color = theme.textSecondary,
                                lineHeight = 17.sp,
                            )
                        }
                    }
                    if (payload.rows.isEmpty()) {
                        item(key = "empty") {
                            Text(
                                "No names matched this scan in the current snapshot.",
                                fontSize = 12.sp,
                                color = theme.textSecondary,
                            )
                        }
                    }
                    items(payload.rows, key = { "${it.symbol}:${it.detail}" }) { row ->
                        LiveScanRowCard(
                            row = row,
                            onClick = { onOpenSymbol(row) },
                            onPractice = { onPracticeOptions(row.symbol) },
                            onAskAi = onAskAi,
                        )
                    }
                    payload.notes.forEachIndexed { index, note ->
                        item(key = "note_$index") {
                            Text(note, fontSize = 11.sp, color = theme.textSecondary, lineHeight = 15.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveScanRowCard(row: LiveScanRow, onClick: () -> Unit, onPractice: () -> Unit, onAskAi: (String) -> Unit) {
    val theme = LocalAppTheme.current
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = byselCardColors(),
        elevation = byselCardElevation(),
        border = byselCardBorder(),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(row.symbol, fontWeight = FontWeight.SemiBold, color = theme.text)
                    if (row.name.isNotBlank()) {
                        Text(
                            row.name,
                            fontSize = 12.sp,
                            color = theme.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(formatLast(row.last), fontSize = 13.sp, color = theme.text)
                    Text(
                        formatSignedPct(row.pctChange),
                        fontSize = 13.sp,
                        color = if (row.pctChange >= 0) theme.positive else theme.negative,
                    )
                }
                TextButton(onClick = onPractice, contentPadding = PaddingValues(0.dp)) {
                    Text("Practice", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = theme.primary)
                }
                TextButton(
                    onClick = {
                        val cue = row.detail.ifBlank { "this reading" }
                        onAskAi("Explain for a beginner: ${row.symbol} — $cue. What does it mean and what should I check next?")
                    },
                    contentPadding = PaddingValues(0.dp),
                ) {
                    Text("Ask AI", fontSize = 12.sp, color = theme.primary)
                }
            }
            if (row.detail.isNotBlank()) {
                Text(row.detail, fontSize = 12.sp, color = theme.textSecondary, maxLines = 2)
            }
            val pattern = row.pattern
            if (!pattern.isNullOrBlank()) {
                Text(
                    pattern.replace('_', ' ').replaceFirstChar { c ->
                        if (c.isLowerCase()) c.titlecase(Locale.US) else c.toString()
                    },
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = when (row.side) {
                        "bullish" -> theme.positive
                        "bearish" -> theme.negative
                        else -> theme.text
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            (if (row.side == "bearish") theme.negative else theme.positive).copy(alpha = 0.12f)
                        )
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
}

private val SCREEN_FIELD_ORDER = listOf(
    "byselScore", "pctChange", "volumeRatio", "pe", "peg", "roe", "roce",
    "debtToEquity", "dividendYield", "marketCap", "priceToSales", "evEbitda",
    "revenueGrowth", "earningsGrowth", "marginPct", "pledge", "rsi", "last",
)

private val SCREEN_OPS = listOf(
    "gte" to "≥", "lte" to "≤", "gt" to ">", "lt" to "<", "between" to "between",
)

@Composable
private fun CustomScreensBoard(
    viewModel: TradingViewModel,
    onOpenSymbol: (ScannerRow) -> Unit,
) {
    val theme = LocalAppTheme.current
    val meta by viewModel.screensMeta.collectAsStateWithLifecycle()
    val savedScreens by viewModel.savedScreens.collectAsStateWithLifecycle()
    val run by viewModel.screenRun.collectAsStateWithLifecycle()
    val runLoading by viewModel.screenRunLoading.collectAsStateWithLifecycle()
    val message by viewModel.screenMessage.collectAsStateWithLifecycle()

    var selectedSavedId by rememberSaveable { mutableStateOf<Int?>(null) }
    var selectedStarter by rememberSaveable { mutableStateOf<String?>(null) }
    var showBuilder by rememberSaveable { mutableStateOf(false) }
    // Draft filters built in the dialog; running a draft needs no sign-in.
    var draftFilters by rememberSaveable(stateSaver = filtersSaver()) {
        mutableStateOf(emptyList<ScreenFilterModel>())
    }

    val activeDefinition: ScreenDefinitionModel? = when {
        selectedSavedId != null -> savedScreens.firstOrNull { it.id == selectedSavedId }?.definition
        selectedStarter != null -> meta?.starters?.firstOrNull { it.name == selectedStarter }?.definition
        draftFilters.isNotEmpty() -> ScreenDefinitionModel(name = "My draft screen", filters = draftFilters)
        else -> null
    }

    LaunchedEffect(activeDefinition) {
        val def = activeDefinition ?: return@LaunchedEffect
        viewModel.runCustomScreen(def.copy(limit = 20))
    }

    val context = LocalContext.current
    val alertsManager = remember { AlertsManager(context) }
    var scanAlertsOn by remember {
        mutableStateOf(alertsManager.areScanAlertNotificationsEnabled())
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (message != null) {
            Text(
                message!!,
                fontSize = 12.sp,
                color = theme.textSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (savedScreens.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Alert after market close",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = theme.text,
                    )
                    Text(
                        "Re-runs saved screens ~4:05 pm IST",
                        fontSize = 11.sp,
                        color = theme.textSecondary,
                    )
                }
                Switch(
                    checked = scanAlertsOn,
                    onCheckedChange = { on ->
                        scanAlertsOn = on
                        alertsManager.setScanAlertNotificationsEnabled(on)
                    },
                )
            }
        }
        ScreenPickerRow(
            meta = meta,
            savedScreens = savedScreens,
            selectedSavedId = selectedSavedId,
            selectedStarter = selectedStarter,
            hasDraft = draftFilters.isNotEmpty(),
            onSelectSaved = { selectedSavedId = it; selectedStarter = null },
            onSelectStarter = { selectedStarter = it; selectedSavedId = null },
            onSelectDraft = { selectedSavedId = null; selectedStarter = null },
            onDeleteSaved = { viewModel.deleteSavedScreen(it) },
            onOpenBuilder = { showBuilder = true },
        )
        when {
            runLoading && run == null -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = theme.primary)
                }
            }
            activeDefinition == null -> {
                Column(modifier = Modifier.padding(24.dp)) {
                    Text("Build your own screen", fontWeight = FontWeight.SemiBold, color = theme.text)
                    Text(
                        "Pick conditions like \"ROE ≥ 15\" or \"P/E < 25\", run them over the same snapshot the scanner uses, and save the ones that earn a place on your desk.",
                        fontSize = 12.sp,
                        color = theme.textSecondary,
                        lineHeight = 17.sp,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    FilledTonalButton(onClick = { showBuilder = true }) {
                        Text("Build a screen")
                    }
                }
            }
            else -> {
                val rows = run?.rows.orEmpty()
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        Text(
                            "${run?.matched ?: 0} of ${run?.scanned ?: 0} scanned names matched" +
                                (if ((run?.excludedMissingData ?: 0) > 0) " · ${run?.excludedMissingData} skipped (no data)" else ""),
                            fontSize = 12.sp,
                            color = theme.textSecondary,
                        )
                    }
                    run?.education?.forEach { line ->
                        item(key = "edu_$line") {
                            Text(line, fontSize = 12.sp, color = theme.textSecondary, lineHeight = 17.sp)
                        }
                    }
                    if (rows.isEmpty()) {
                        item(key = "empty") {
                            Text(
                                "No names matched every condition in the current snapshot. Loosen a filter or try again after the next refresh.",
                                fontSize = 12.sp,
                                color = theme.textSecondary,
                            )
                        }
                    }
                    items(rows, key = { it.symbol }) { row ->
                        val watched = false
                        ScannerStockRow(
                            row = row,
                            mode = ScannerModeChip.CUSTOM,
                            watched = watched,
                            onClick = { onOpenSymbol(row) },
                            onWatchlist = {},
                            onPracticeBuy = null,
                        )
                    }
                    run?.notes?.forEachIndexed { i, note ->
                        item(key = "note_$i") {
                            Text(note, fontSize = 11.sp, color = theme.textSecondary, lineHeight = 15.sp)
                        }
                    }
                }
            }
        }
    }

    if (showBuilder) {
        ScreenBuilderDialog(
            meta = meta,
            initialFilters = draftFilters,
            onDismiss = { showBuilder = false },
            onApply = { filters ->
                draftFilters = filters
                selectedSavedId = null
                selectedStarter = null
                showBuilder = false
            },
            onSave = { name, filters ->
                viewModel.saveCustomScreen(
                    ScreenDefinitionModel(name = name, filters = filters),
                ) { saved ->
                    if (saved) {
                        draftFilters = filters
                        selectedSavedId = null
                        selectedStarter = null
                        showBuilder = false
                    }
                }
            },
        )
    }
}

private fun filtersSaver(): Saver<List<ScreenFilterModel>, Any> = listSaver(
    save = { list -> list.flatMap { listOf(it.field, it.op, it.value?.toString() ?: "", it.value2?.toString() ?: "") } },
    restore = { raw ->
        val flat = raw.map { it as String }
        flat.chunked(4).mapNotNull { chunk ->
            if (chunk.size < 4) return@mapNotNull null
            ScreenFilterModel(
                field = chunk[0],
                op = chunk[1],
                value = chunk[2].toDoubleOrNull(),
                value2 = chunk[3].toDoubleOrNull(),
            )
        }
    },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScreenPickerRow(
    meta: ScreensMetaResponse?,
    savedScreens: List<SavedScreenModel>,
    selectedSavedId: Int?,
    selectedStarter: String?,
    hasDraft: Boolean,
    onSelectSaved: (Int?) -> Unit,
    onSelectStarter: (String?) -> Unit,
    onSelectDraft: () -> Unit,
    onDeleteSaved: (Int) -> Unit,
    onOpenBuilder: () -> Unit,
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .exclusiveHorizontalScroll()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(key = "build") {
            FilterChip(
                selected = hasDraft && selectedSavedId == null && selectedStarter == null,
                onClick = onOpenBuilder,
                label = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (hasDraft) "Edit draft" else "Build screen", fontSize = 11.sp, maxLines = 1)
                    }
                },
            )
        }
        if (hasDraft) {
            item(key = "draft") {
                FilterChip(
                    selected = selectedSavedId == null && selectedStarter == null,
                    onClick = onSelectDraft,
                    label = { Text("My draft", fontSize = 11.sp, maxLines = 1) },
                )
            }
        }
        items(savedScreens, key = { "saved_${it.id}" }) { screen ->
            FilterChip(
                selected = selectedSavedId == screen.id,
                onClick = { onSelectSaved(screen.id) },
                label = { Text(screen.name, fontSize = 11.sp, maxLines = 1) },
            )
        }
        items(meta?.starters.orEmpty(), key = { "starter_${it.name}" }) { screen ->
            FilterChip(
                selected = selectedStarter == screen.name,
                onClick = { onSelectStarter(screen.name) },
                label = { Text(screen.name, fontSize = 11.sp, maxLines = 1) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScreenBuilderDialog(
    meta: ScreensMetaResponse?,
    initialFilters: List<ScreenFilterModel>,
    onDismiss: () -> Unit,
    onApply: (List<ScreenFilterModel>) -> Unit,
    onSave: (String, List<ScreenFilterModel>) -> Unit,
) {
    val theme = LocalAppTheme.current
    val fields = SCREEN_FIELD_ORDER.mapNotNull { f -> meta?.fields?.get(f)?.let { f to it } }
    var filters by remember { mutableStateOf(initialFilters) }
    var pickField by remember { mutableStateOf(fields.firstOrNull()?.first ?: "byselScore") }
    var pickOp by remember { mutableStateOf("gte") }
    var valueText by remember { mutableStateOf("") }
    var value2Text by remember { mutableStateOf("") }
    var nameText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Build a screen") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Each row must satisfy EVERY condition. Data the snapshot does not carry cannot match.",
                    fontSize = 12.sp,
                    color = theme.textSecondary,
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(fields, key = { it.first }) { (field, info) ->
                        FilterChip(
                            selected = pickField == field,
                            onClick = { pickField = field },
                            label = { Text(info.label, fontSize = 11.sp, maxLines = 1) },
                        )
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(SCREEN_OPS, key = { it.first }) { (op, label) ->
                        FilterChip(
                            selected = pickOp == op,
                            onClick = { pickOp = op },
                            label = { Text(label, fontSize = 11.sp) },
                        )
                    }
                }
                OutlinedTextField(
                    value = valueText,
                    onValueChange = { valueText = it },
                    label = { Text("Value") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (pickOp == "between") {
                    OutlinedTextField(
                        value = value2Text,
                        onValueChange = { value2Text = it },
                        label = { Text("Upper value") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    filters.forEachIndexed { index, f ->
                        FilterChip(
                            selected = false,
                            onClick = { filters = filters.filterIndexed { i, _ -> i != index } },
                            label = {
                                Text(
                                    "${meta?.fields?.get(f.field)?.label ?: f.field} ${SCREEN_OPS.firstOrNull { it.first == f.op }?.second ?: f.op} ${f.value}" +
                                        (if (f.op == "between" && f.value2 != null) "–${f.value2}" else "") + "  ✕",
                                    fontSize = 11.sp,
                                )
                            },
                        )
                    }
                }
                OutlinedTextField(
                    value = nameText,
                    onValueChange = { nameText = it },
                    label = { Text("Screen name (to save)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val v = valueText.toDoubleOrNull()
                    val v2 = value2Text.toDoubleOrNull()
                    if (v == null || (pickOp == "between" && v2 == null)) return@TextButton
                    filters = filters + ScreenFilterModel(field = pickField, op = pickOp, value = v, value2 = v2)
                    valueText = ""
                    value2Text = ""
                },
            ) { Text("Add condition") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                TextButton(
                    onClick = { if (filters.isNotEmpty()) onApply(filters) },
                    enabled = filters.isNotEmpty(),
                ) { Text("Run") }
                TextButton(
                    onClick = {
                        if (filters.isNotEmpty()) onSave(nameText.ifBlank { "My screen" }, filters)
                    },
                    enabled = filters.isNotEmpty(),
                ) { Text("Save") }
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScannerStockRow(
    row: ScannerRow,
    mode: ScannerModeChip,
    watched: Boolean,
    onClick: () -> Unit,
    onWatchlist: () -> Unit,
    onPracticeBuy: (() -> Unit)? = null,
) {
    val theme = LocalAppTheme.current
    val setup = row.setup
    val nameLine = row.displayNameLine()
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = byselCardColors(),
        elevation = byselCardElevation(),
        border = byselCardBorder(),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(row.symbol, fontWeight = FontWeight.SemiBold, color = theme.text)
                    if (nameLine.isNotBlank()) {
                        Text(
                            nameLine,
                            fontSize = 12.sp,
                            color = theme.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(formatLast(row.last), fontSize = 13.sp, color = theme.text)
                        Text(
                            formatSignedPct(row.pctChange),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (row.pctChange >= 0) theme.positive else theme.negative,
                        )
                    }
                }
                if (mode == ScannerModeChip.SWING && setup != null) {
                    Text(
                        setup.displayType.replaceFirstChar { ch ->
                            if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString()
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = theme.text,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(theme.primary.copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Text(
                    "${row.displayScore}",
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 22.sp,
                    modifier = Modifier.padding(start = 8.dp),
                    color = scoreBandColor(row.byselScore ?: row.overall, theme),
                )
                IconButton(onClick = onWatchlist) {
                    Icon(
                        imageVector = if (watched) Icons.Filled.Star else Icons.Filled.StarBorder,
                        contentDescription = if (watched) "On watchlist" else "Add to watchlist",
                        tint = if (watched) theme.caution else theme.textSecondary,
                    )
                }
            }
            ByselScoreStrip(row = row, compact = true)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val badge = row.qmBadge.ifBlank {
                    if (row.qualityMomentum) "Quality Momentum" else ""
                }
                if (badge.isNotBlank()) {
                    Text(
                        badge,
                        fontSize = 11.sp,
                        color = theme.text,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                when (badge) {
                                    "Speculative momentum" -> theme.negative.copy(alpha = 0.12f)
                                    "Weak" -> theme.textSecondary.copy(alpha = 0.12f)
                                    else -> theme.primary.copy(alpha = 0.10f)
                                }
                            )
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                if (onPracticeBuy != null) {
                    Button(
                        onClick = onPracticeBuy,
                        modifier = Modifier.height(34.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = theme.positive),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("Practice BUY", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
                row.tabFacts(mode).forEach { fact ->
                    Text(
                        fact,
                        fontSize = 11.sp,
                        color = theme.text,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(theme.primary.copy(alpha = 0.10f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun SwingSetupCard(
    row: ScannerRow,
    watched: Boolean,
    onClick: () -> Unit,
    onWatchlist: () -> Unit,
) {
    ScannerStockRow(
        row = row,
        mode = ScannerModeChip.SWING,
        watched = watched,
        onClick = onClick,
        onWatchlist = onWatchlist,
    )
}

@Composable
fun ByselScoreStrip(row: ScannerRow, compact: Boolean = false) {
    val theme = LocalAppTheme.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!compact) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${row.displayScore}",
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 28.sp,
                    color = scoreBandColor(row.byselScore ?: row.overall, theme),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    row.convictionLabel.ifBlank { row.stance.firstOrNull().orEmpty() },
                    fontSize = 12.sp,
                    color = theme.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ScorePill("Q", row.quality, theme)
            ScorePill("V", row.displayValuation, theme)
            ScorePill("T", row.trend, theme)
            ScorePill("M", row.momentum, theme)
        }
        if (!compact) {
            Text(
                row.displaySummary.ifBlank { row.riskLabel },
                fontSize = 12.sp,
                color = theme.textSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun ByselExplainabilityCard(
    row: ScannerRow,
    history: ScoreHistoryResponse? = null,
) {
    val theme = LocalAppTheme.current
    var expanded by rememberSaveable(row.symbol) { mutableStateOf(true) }
    Card(
        colors = byselCardColors(),
        elevation = byselCardElevation(),
        border = byselCardBorder(),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Why this score?", fontWeight = FontWeight.SemiBold, color = theme.text)
            Text(
                "Quality, Valuation, Trend, and Momentum from available fields. Analysis, not a call.",
                fontSize = 11.sp,
                color = theme.textSecondary,
            )
            AnomalyBadgeRow(row.detectedAnomalies())
            ByselScoreStrip(row = row, compact = false)
            Text(
                row.displaySummary.ifBlank {
                    "Educational readout from available fields only. Not investment advice."
                },
                fontSize = 13.sp,
                color = theme.text,
            )
            Text(
                "Not investment advice. Labels are educational — never Strong Buy / Buy / Hold / Avoid.",
                fontSize = 11.sp,
                color = theme.textSecondary,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Pillar breakdown",
                    fontWeight = FontWeight.Medium,
                    color = theme.text,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = theme.textSecondary,
                )
            }
            if (expanded) {
                PillarBreakdown(title = "Quality", pillar = row.pillars?.quality, fallbackScore = row.quality)
                PillarBreakdown(title = "Valuation", pillar = row.pillars?.valuation, fallbackScore = row.displayValuation)
                PillarBreakdown(title = "Trend", pillar = row.pillars?.trend, fallbackScore = row.trend)
                PillarBreakdown(title = "Momentum", pillar = row.pillars?.momentum, fallbackScore = row.momentum)
            }
            ScoreHistoryStrip(history = history, symbol = row.symbol)
        }
    }
}

@Composable
private fun PillarBreakdown(
    title: String,
    pillar: ScannerPillar?,
    fallbackScore: Int?,
) {
    val theme = LocalAppTheme.current
    val score = pillar?.score ?: fallbackScore
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (pillar?.incomplete == true) "$title · Incomplete" else title,
                fontWeight = FontWeight.Medium,
                color = theme.text,
                modifier = Modifier.weight(1f),
            )
            Text(
                score?.toString() ?: "—",
                fontWeight = FontWeight.Bold,
                color = scoreBandColor(score, theme),
            )
        }
        LinearProgressIndicator(
            progress = { ((score ?: 0) / 100f).coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = scoreBandColor(score, theme),
            trackColor = theme.textSecondary.copy(alpha = 0.16f),
        )
        val top = pillar?.topMetrics.orEmpty().take(3)
        if (top.isEmpty()) {
            Text("No contributing metrics in this snapshot.", fontSize = 11.sp, color = theme.textSecondary)
        } else {
            top.forEach { metric ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        metric.label.ifBlank { metric.id },
                        fontSize = 12.sp,
                        color = theme.text,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        metric.score?.toString() ?: "—",
                        fontSize = 12.sp,
                        color = scoreBandColor(metric.score, theme),
                    )
                }
                LinearProgressIndicator(
                    progress = { ((metric.score ?: 0) / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = scoreBandColor(metric.score, theme),
                    trackColor = theme.textSecondary.copy(alpha = 0.12f),
                )
            }
        }
    }
}

@Composable
private fun ScoreHistoryStrip(history: ScoreHistoryResponse?, symbol: String) {
    val theme = LocalAppTheme.current
    val points = history?.takeIf { it.symbol.equals(symbol, ignoreCase = true) }?.points.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Score history", fontWeight = FontWeight.Medium, color = theme.text)
        if (points.size < 2) {
            Text(
                history?.note?.ifBlank { null }
                    ?: "Score history starts after the first daily snapshot. 30/90-day trend is pending.",
                fontSize = 12.sp,
                color = theme.textSecondary,
            )
        } else {
            val latest = points.last()
            val previous = points[points.lastIndex - 1]
            val latestScore = latest.byselScore
            val previousScore = previous.byselScore
            if (latestScore != null && previousScore != null) {
                val delta = latestScore - previousScore
                val deltaLabel = if (delta > 0) "+$delta" else "$delta"
                Text(
                    "Changed $deltaLabel since ${previous.date} (education only — not a forecast).",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (delta >= 0) theme.positive else theme.negative,
                )
            }
            val window = history?.days ?: 90
            Text("$window-day snapshots (education only)", fontSize = 11.sp, color = theme.textSecondary)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(points.takeLast(14), key = { it.date }) { point ->
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(theme.primary.copy(alpha = 0.1f))
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Text(point.date.takeLast(5), fontSize = 10.sp, color = theme.textSecondary)
                        Text(
                            point.byselScore?.toString() ?: "—",
                            fontWeight = FontWeight.Bold,
                            color = scoreBandColor(point.byselScore, theme),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScorePill(label: String, value: Int?, theme: AppTheme) {
    val text = value?.toString() ?: "—"
    Text(
        "$label $text",
        modifier = Modifier
            .background(
                color = scoreBandColor(value, theme).copy(alpha = 0.16f),
                shape = RoundedCornerShape(20.dp),
            )
            .padding(horizontal = 8.dp, vertical = 4.dp),
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        color = if (value == null) theme.textSecondary else theme.text,
        style = MaterialTheme.typography.labelSmall,
    )
}

fun scoreBandColor(score: Int?, theme: AppTheme): Color {
    if (score == null) return theme.textSecondary
    return when {
        score >= 80 -> theme.positive
        score >= 65 -> theme.primary
        score >= 50 -> theme.textSecondary
        score >= 35 -> theme.caution
        else -> theme.negative
    }
}

private fun formatLast(value: Double): String = "₹${String.format(Locale.US, "%,.2f", value)}"

private fun formatFact(value: Double?, decimals: Int = 1): String {
    if (value == null) return "—"
    return String.format(Locale.US, "%.${decimals}f", value)
}

private fun formatPctFact(value: Double?): String {
    if (value == null) return "—"
    return String.format(Locale.US, "%.0f%%", value)
}

private fun formatVolFact(value: Double?): String {
    if (value == null) return "—"
    return String.format(Locale.US, "%.1f×", value)
}

private fun ScannerRow.displayNameLine(): String {
    val cleanName = name.trim().takeIf { it.isNotBlank() && !it.equals(symbol, ignoreCase = true) }
    val sector = metrics.sector?.trim().orEmpty()
    return listOfNotNull(cleanName, sector.takeIf { it.isNotBlank() }).joinToString(" · ")
}

private fun ScannerRow.tabFacts(mode: ScannerModeChip): List<String> {
    val metrics = metrics
    return when (mode) {
        ScannerModeChip.LONG_TERM -> listOf(
            "PE ${formatFact(metrics.pe)}",
            "ROE ${formatPctFact(metrics.roe)}",
        )
        ScannerModeChip.SWING -> listOf(
            "RSI ${formatFact(metrics.rsi, 0)}",
            "Vol ${formatVolFact(metrics.volumeRatio)}",
        )
        ScannerModeChip.HIGH_QUALITY -> listOf(
            "ROE ${formatPctFact(metrics.roe)}",
            "ROCE ${formatPctFact(metrics.roce)}",
        )
        ScannerModeChip.MOMENTUM -> listOf(
            "Q ${quality?.toString() ?: "—"}",
            qmRank?.let { "M rank $it" } ?: "M rank —",
            qmBadge.ifBlank { "Badge —" },
        )
        ScannerModeChip.VALUE -> listOf(
            "PE ${formatFact(metrics.pe)}",
            "PEG ${formatFact(metrics.peg)}",
        )
        ScannerModeChip.QUALITY_SCREEN -> listOf(
            qualityScreen?.let { "${it.passed} passed · ${it.failed} failed" } ?: "— passed",
            "ROE ${formatPctFact(metrics.roe)}",
        )
        ScannerModeChip.CUSTOM -> listOf(
            "RSI ${formatFact(metrics.rsi, 0)}",
            "PE ${formatFact(metrics.pe)}",
        )
        ScannerModeChip.LIVE, ScannerModeChip.SCREENS, ScannerModeChip.FLOWS, ScannerModeChip.FNO -> emptyList()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomFilterChips(
    filters: CustomScannerFilters,
    onMinScore: (Int) -> Unit,
    onRsi: (String) -> Unit,
    onDma: (String) -> Unit,
    onVolume: (Double) -> Unit,
    onMaxPe: (Double) -> Unit,
    onMinChange: (Double) -> Unit,
    onClear: () -> Unit,
) {
    val theme = LocalAppTheme.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (filters.activeCount == 0) {
                "Tap chips we can compute. Saved on this device."
            } else {
                "${filters.activeCount} chip${if (filters.activeCount == 1) "" else "s"} saved on this device."
            },
            fontSize = 12.sp,
            color = theme.textSecondary,
        )
        ChipGroup("Min BYSEL score") {
            FilterChip(selected = filters.minScore == 50, onClick = { onMinScore(50) }, label = { Text("50+") })
            FilterChip(selected = filters.minScore == 65, onClick = { onMinScore(65) }, label = { Text("65+") })
            FilterChip(selected = filters.minScore == 80, onClick = { onMinScore(80) }, label = { Text("80+") })
        }
        ChipGroup("RSI") {
            FilterChip(selected = filters.rsi == "40-65", onClick = { onRsi("40-65") }, label = { Text("40–65") })
            FilterChip(selected = filters.rsi == "30-70", onClick = { onRsi("30-70") }, label = { Text("30–70") })
            FilterChip(selected = filters.rsi == "<30", onClick = { onRsi("<30") }, label = { Text("<30") })
            FilterChip(selected = filters.rsi == ">70", onClick = { onRsi(">70") }, label = { Text(">70") })
        }
        ChipGroup("Price vs DMA") {
            FilterChip(selected = filters.dma == "50", onClick = { onDma("50") }, label = { Text("Above 50") })
            FilterChip(selected = filters.dma == "200", onClick = { onDma("200") }, label = { Text("Above 200") })
            FilterChip(selected = filters.dma == "both", onClick = { onDma("both") }, label = { Text("Above both") })
        }
        ChipGroup("Volume vs avg") {
            FilterChip(selected = filters.minVolume == 1.0, onClick = { onVolume(1.0) }, label = { Text("≥1×") })
            FilterChip(selected = filters.minVolume == 1.5, onClick = { onVolume(1.5) }, label = { Text("≥1.5×") })
            FilterChip(selected = filters.minVolume == 2.0, onClick = { onVolume(2.0) }, label = { Text("≥2×") })
        }
        ChipGroup("PE max") {
            FilterChip(selected = filters.maxPe == 20.0, onClick = { onMaxPe(20.0) }, label = { Text("≤20") })
            FilterChip(selected = filters.maxPe == 25.0, onClick = { onMaxPe(25.0) }, label = { Text("≤25") })
            FilterChip(selected = filters.maxPe == 30.0, onClick = { onMaxPe(30.0) }, label = { Text("≤30") })
        }
        ChipGroup("Day change") {
            FilterChip(selected = filters.minChange == 0.0, onClick = { onMinChange(0.0) }, label = { Text("≥0%") })
            FilterChip(selected = filters.minChange == 1.0, onClick = { onMinChange(1.0) }, label = { Text("≥1%") })
            FilterChip(selected = filters.minChange == 2.0, onClick = { onMinChange(2.0) }, label = { Text("≥2%") })
        }
        if (filters.activeCount > 0) {
            FilterChip(selected = false, onClick = onClear, label = { Text("Clear chips") })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipGroup(title: String, content: @Composable () -> Unit) {
    val theme = LocalAppTheme.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = theme.text)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            content()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnomalyBadgeRow(anomalies: List<ScannerAnomaly>) {
    if (anomalies.isEmpty()) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        anomalies.forEach { anomaly ->
            Text(
                listOf(anomaly.label, anomaly.detail).filter { it.isNotBlank() }.joinToString(" · "),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(LocalAppTheme.current.caution.copy(alpha = 0.16f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = LocalAppTheme.current.caution,
            )
        }
    }
}

private fun ScannerRow.matchesCustom(filters: CustomScannerFilters): Boolean {
    if (filters.minScore != null && displayScore < filters.minScore) return false
    if (filters.rsi != null) {
        val rsi = metrics.rsi ?: return false
        when (filters.rsi) {
            "40-65" -> if (rsi < 40.0 || rsi > 65.0) return false
            "30-70" -> if (rsi < 30.0 || rsi > 70.0) return false
            "<30" -> if (rsi >= 30.0) return false
            ">70" -> if (rsi <= 70.0) return false
        }
    }
    if (filters.dma != null) {
        val dma50 = metrics.fiftyDayAverage
        val dma200 = metrics.twoHundredDayAverage
        when (filters.dma) {
            "50" -> if (dma50 == null || last <= dma50) return false
            "200" -> if (dma200 == null || last <= dma200) return false
            "both" -> if (dma50 == null || dma200 == null || last <= dma50 || last <= dma200) return false
        }
    }
    if (filters.minVolume != null) {
        val vol = metrics.volumeRatio ?: return false
        if (vol < filters.minVolume!!) return false
    }
    if (filters.maxPe != null) {
        val pe = metrics.pe ?: return false
        if (pe > filters.maxPe!!) return false
    }
    if (filters.minChange != null && pctChange < filters.minChange!!) return false
    return true
}
