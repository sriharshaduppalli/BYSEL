package com.bysel.trader
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.bysel.trader.security.BiometricAuthManager

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.StrictMode
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.FragmentActivity
import com.bysel.trader.BuildConfig
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import com.bysel.trader.ui.components.MarketDataStatusBanner
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material3.*
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.bysel.trader.alerts.FcmTokenRegistrar
import com.bysel.trader.data.WatchlistSymbols
import com.bysel.trader.data.auth.AuthSessionManager
import com.bysel.trader.data.api.RetrofitClient
import com.bysel.trader.data.local.BYSELDatabase
import com.bysel.trader.data.repository.AuthRepository
import com.bysel.trader.data.repository.Result
import com.bysel.trader.data.repository.TradingRepository
import com.bysel.trader.navigation.ShortcutActions
import com.bysel.trader.ui.components.PaperTradeQtyDialog
import com.bysel.trader.ui.screens.*
import com.bysel.trader.ui.theme.ByselShapes
import com.bysel.trader.ui.theme.ByselTypography
import com.bysel.trader.ui.theme.DEFAULT_THEME_ID
import com.bysel.trader.ui.theme.LocalAppTheme
import com.bysel.trader.ui.theme.getTheme
import com.bysel.trader.ui.theme.getMaterialColorScheme
import com.bysel.trader.ui.theme.isDynamicThemeId
import com.bysel.trader.ui.theme.isLightThemeId
import com.bysel.trader.ui.theme.normalizeThemeId
import com.bysel.trader.ui.theme.toAppTheme
import com.bysel.trader.ui.theme.toMaterialColorScheme
import com.bysel.trader.ui.theme.overlayScreenTransition
import androidx.compose.animation.AnimatedContent
import com.bysel.trader.util.rememberWindowLayoutInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.UpdateAvailability
import com.google.android.play.core.review.ReviewManager
import com.google.android.play.core.review.ReviewManagerFactory
import com.bysel.trader.utils.MarketSession
import com.bysel.trader.viewmodel.TradingViewModel
import com.bysel.trader.viewmodel.TradingViewModelFactory
import com.bysel.trader.viewmodel.isDerivativesFormMessage
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
class MainActivity : FragmentActivity() {
    private lateinit var biometricAuthManager: BiometricAuthManager
    private var tradingViewModel: TradingViewModel? = null
    private var isAuthenticated = false

    /** Launcher shortcut / notification deep-link; updated from [onNewIntent] when already running. */
    private val pendingShortcutAction = mutableStateOf<String?>(null)

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.bysel.trader.utils.AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Install modern splash screen (Material You)
        val splashScreen = installSplashScreen()
        // Backward-compatible edge-to-edge. Do not call Window.setStatusBarColor /
        // setNavigationBarColor — Android 15 treats those as deprecated.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Catch accidental main-thread I/O during startup in debug builds only.
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .detectNetwork()
                    .penaltyLog()
                    .build()
            )
        }
        
        // Initialize biometric auth manager
        biometricAuthManager = BiometricAuthManager(this)
        
        // Keep splash screen visible while checking biometric auth
        var keepSplashScreen = true
        splashScreen.setKeepOnScreenCondition { keepSplashScreen }

        AuthSessionManager.init(applicationContext)

        pendingShortcutAction.value = intent.getStringExtra(ShortcutActions.EXTRA_ACTION)

        setContent {
            // activity-compose + lifecycle-runtime-compose can leave LocalLifecycleOwner
            // unset on FragmentActivity; provide it explicitly so collectAsStateWithLifecycle
            // does not crash at cold start.
            CompositionLocalProvider(LocalLifecycleOwner provides this@MainActivity) {
            val authRepository = remember { AuthRepository() }
            val scope = rememberCoroutineScope()
            val lifecycleOwner = LocalLifecycleOwner.current
            val isLoggedIn by AuthSessionManager.sessionState.collectAsStateWithLifecycle()
            var wasLoggedIn by remember { mutableStateOf(isLoggedIn) }
            var manualLogoutInProgress by remember { mutableStateOf(false) }
            var activeTradingViewModel by remember { mutableStateOf(tradingViewModel) }
            val shortcutAction by pendingShortcutAction
            val initialTab = remember(shortcutAction) {
                ShortcutActions.tabForAction(shortcutAction)
            }

            // Fire /warmup as soon as splash is up. Do not keep the splash waiting on it.
            LaunchedEffect(Unit) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { RetrofitClient.warmApiService.warmup() }
                        .onFailure { runCatching { RetrofitClient.warmApiService.healthCheck() } }
                }
            }

            // Biometric unlock gate — cleared on background so returning requires unlock again.
            var biometricUnlocked by remember {
                mutableStateOf(!biometricAuthManager.isBiometricEnabled())
            }
            val showLockScreen =
                isLoggedIn && biometricAuthManager.isBiometricEnabled() && !biometricUnlocked

            DisposableEffect(lifecycleOwner, isLoggedIn) {
                val observer = LifecycleEventObserver { _, event ->
                    if (
                        event == Lifecycle.Event.ON_STOP &&
                        AuthSessionManager.hasSession() &&
                        biometricAuthManager.isBiometricEnabled() &&
                        !biometricAuthManager.isPromptInFlight()
                    ) {
                        biometricUnlocked = false
                        isAuthenticated = false
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }
            
            var restoreAttempted by remember { mutableStateOf(AuthSessionManager.hasSession()) }
            LaunchedEffect(Unit) {
                if (!AuthSessionManager.hasSession()) {
                    runCatching {
                        kotlinx.coroutines.withTimeoutOrNull(4_000L) {
                            authRepository.tryDeviceRestore(this@MainActivity)
                        }
                    }
                }
                restoreAttempted = true
            }

            LaunchedEffect(isLoggedIn, restoreAttempted) {
                if (!restoreAttempted) return@LaunchedEffect
                keepSplashScreen = false // Dismiss splash screen

                if (wasLoggedIn && !isLoggedIn && !manualLogoutInProgress) {
                    isAuthenticated = false
                    biometricUnlocked = false
                    Toast.makeText(this@MainActivity, "Session expired. Please sign in again.", Toast.LENGTH_SHORT).show()
                }

                if (!isLoggedIn) {
                    manualLogoutInProgress = false
                    runCatching { tradingViewModel?.persistWatchlistBeforeSessionEnd() }
                    tradingViewModel = null
                    activeTradingViewModel = null
                    viewModelStore.clear()
                    isAuthenticated = false
                    biometricUnlocked = !biometricAuthManager.isBiometricEnabled()
                }
                wasLoggedIn = isLoggedIn
                if (isLoggedIn) {
                    FcmTokenRegistrar.registerCurrentToken()
                }
            }

            LaunchedEffect(showLockScreen) {
                if (showLockScreen) {
                    biometricAuthManager.authenticateForAppUnlock(
                        activity = this@MainActivity,
                        onSuccess = {
                            isAuthenticated = true
                            biometricUnlocked = true
                        },
                        // Stay on lock screen — cancel must not sign the user out or kill the process.
                        onCancel = { }
                    )
                }
            }

            LaunchedEffect(isLoggedIn, showLockScreen) {
                if (isLoggedIn && !showLockScreen && activeTradingViewModel == null) {
                    val database = BYSELDatabase.getInstance(applicationContext)
                    val repository = TradingRepository(database)
                    val factory = TradingViewModelFactory(repository)
                    factory.initApplication(application)
                    val createdViewModel = ViewModelProvider(
                        this@MainActivity,
                        factory
                    ).get(TradingViewModel::class.java)
                    tradingViewModel = createdViewModel
                    activeTradingViewModel = createdViewModel
                }
            }

            if (!isLoggedIn) {
                AuthScreen(
                    onAuthenticated = {
                        // Successful login/register unlocks this session; biometric re-locks on background.
                        isAuthenticated = true
                        biometricUnlocked = true
                    }
                )
            } else if (showLockScreen) {
                ProvideSavedAppTheme {
                    BiometricLockScreen(
                        onRetry = {
                            biometricAuthManager.authenticateForAppUnlock(
                                activity = this@MainActivity,
                                onSuccess = {
                                    isAuthenticated = true
                                    biometricUnlocked = true
                                },
                                onCancel = { }
                            )
                        }
                    )
                }
            } else if (activeTradingViewModel == null) {
                ProvideSavedAppTheme {
                    val bootTheme = LocalAppTheme.current
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeDrawingPadding()
                            .background(bootTheme.surface),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = bootTheme.primary)
                    }
                }
            } else {
                val currentTradingViewModel = activeTradingViewModel
                if (currentTradingViewModel != null) {
                BYSELApp(
                    viewModel = currentTradingViewModel,
                    biometricAuthManager = biometricAuthManager,
                    initialTab = initialTab,
                    pendingShortcutAction = shortcutAction,
                    onShortcutConsumed = { pendingShortcutAction.value = null },
                    onLogout = {
                        manualLogoutInProgress = true
                        scope.launch {
                            val result = authRepository.logout()
                            tradingViewModel = null
                            activeTradingViewModel = null
                            viewModelStore.clear()
                            isAuthenticated = false
                            biometricUnlocked = false
                            val message = if (result is Result.Error) {
                                "Signed out on this device, but the server could not be reached"
                            } else {
                                "Logged out successfully"
                            }
                            Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onLogoutAllDevices = {
                        manualLogoutInProgress = true
                        scope.launch {
                            val result = authRepository.logoutAllDevices()
                            tradingViewModel = null
                            activeTradingViewModel = null
                            viewModelStore.clear()
                            isAuthenticated = false
                            biometricUnlocked = false
                            val message = if (result is Result.Error) {
                                "Signed out here, but other devices may still be signed in"
                            } else {
                                "Logged out from all devices"
                            }
                            Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
                        }
                    }
                )
                }
            }
            } // CompositionLocalProvider LocalLifecycleOwner
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingShortcutAction.value = intent.getStringExtra(ShortcutActions.EXTRA_ACTION)
    }

    override fun onStart() {
        super.onStart()
        // Single resume entry — avoid onStart+onResume double warmup stampede.
        tradingViewModel?.takeIf { AuthSessionManager.hasSession() }?.onAppForegroundResume()
    }

    override fun onStop() {
        tradingViewModel?.onAppBackgroundPause()
        super.onStop()
    }

}

@Composable
private fun ProvideSavedAppTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val themeName = normalizeThemeId(
        context.getSharedPreferences("bysel_settings", Context.MODE_PRIVATE)
            .getString("theme", DEFAULT_THEME_ID)
    )
    val scheme = remember(themeName, configuration.uiMode) {
        getMaterialColorScheme(themeName, context)
    }
    val theme = remember(themeName, scheme) {
        if (isDynamicThemeId(themeName)) scheme.toAppTheme("Dynamic") else getTheme(themeName)
    }
    CompositionLocalProvider(LocalAppTheme provides theme) {
        content()
    }
}

@Composable
fun BiometricLockScreen(onRetry: () -> Unit) {
    val theme = LocalAppTheme.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.surface)
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = "Locked",
                modifier = Modifier.size(80.dp),
                tint = theme.primary
            )
            
            Text(
                text = "BYSEL is Locked",
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                color = theme.text
            )
            
            Text(
                text = "Authenticate to access your portfolio",
                fontSize = 14.sp,
                color = theme.textSecondary,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp)
            )
            
            Spacer(modifier = Modifier.height(16.dp))
            
            Button(
                onClick = onRetry,
                colors = ButtonDefaults.buttonColors(
                    containerColor = theme.primary,
                    contentColor = theme.onPrimary,
                ),
                modifier = Modifier.height(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Fingerprint,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Unlock with Biometric", fontSize = 16.sp)
            }
        }
    }
}

/** A trade the AI assistant proposed, held until the user confirms it. */
private data class AiTradeRequest(
    val symbol: String,
    val side: String,
    val quantity: Int
)

@Composable
fun BYSELApp(
    viewModel: TradingViewModel, 
    biometricAuthManager: BiometricAuthManager,
    onLogout: () -> Unit = {},
    onLogoutAllDevices: () -> Unit = {},
    initialTab: Int = 0,
    pendingShortcutAction: String? = null,
    onShortcutConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val view = LocalView.current
    val prefs = remember { context.getSharedPreferences("bysel_settings", Context.MODE_PRIVATE) }
    var currentThemeName by remember {
        val normalized = normalizeThemeId(prefs.getString("theme", DEFAULT_THEME_ID))
        if (prefs.getString("theme", null) != normalized) {
            prefs.edit().putString("theme", normalized).apply()
        }
        mutableStateOf(normalized)
    }
    // Recompute when system light/dark flips so Material You Dynamic stays in sync.
    val configuration = LocalConfiguration.current
    val systemScheme = remember(currentThemeName, configuration.uiMode) {
        getMaterialColorScheme(currentThemeName, context)
    }
    val targetTheme = remember(currentThemeName, systemScheme) {
        if (isDynamicThemeId(currentThemeName)) systemScheme.toAppTheme("Dynamic")
        else getTheme(currentThemeName)
    }
    // Palette glides between skins; Material tokens follow the same in-flight colors.
    val appTheme = com.bysel.trader.ui.theme.rememberAnimatedAppTheme(targetTheme)
    val materialScheme = if (isDynamicThemeId(currentThemeName) && appTheme === targetTheme) {
        systemScheme
    } else {
        appTheme.toMaterialColorScheme()
    }

    // Light themes need dark status-bar icons; dark themes need light icons.
    SideEffect {
        val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
        val lightBars = appTheme.surface.luminance() > 0.5f || isLightThemeId(currentThemeName)
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = lightBars
        WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = lightBars
    }

    // Play Core managers for modern app lifecycle
    val appUpdateManager = remember { AppUpdateManagerFactory.create(context) }
    val reviewManager = remember { ReviewManagerFactory.create(context) }

    // Onboarding state
    var showOnboarding by remember { mutableStateOf(prefs.getBoolean("onboarding_complete", false).not()) }

    var selectedTab by rememberSaveable { mutableIntStateOf(initialTab) }
    var homeScrollToTopTick by remember { mutableIntStateOf(0) }
    var previousTab by rememberSaveable { mutableIntStateOf(0) }
    // Deep-link history (e.g. Stock Detail → AI Full Analysis) for swipe/back return.
    var tabBackStack by rememberSaveable(
        stateSaver = listSaver(
            save = { it },
            restore = { it.filterIsInstance<Int>() },
        )
    ) { mutableStateOf<List<Int>>(emptyList()) }
    // More-section screens sit outside the 0–5 pager. Opening AI from SGB/MF
    // must not let a stale settledPage (often Home) overwrite the target tab.
    var suppressPagerTabSync by remember { mutableStateOf(false) }

    fun pushTab(tab: Int) {
        if (tabBackStack.lastOrNull() == tab) return
        tabBackStack = (tabBackStack + tab).takeLast(16)
    }

    fun popTabBack(): Boolean {
        val prev = tabBackStack.lastOrNull() ?: return false
        tabBackStack = tabBackStack.dropLast(1)
        selectedTab = prev
        return true
    }

    fun isRootTab(tab: Int) = tab == 0 || tab == 1 || tab == 2 || tab == 3 || tab == 5

    fun rootTabToPagerPage(tab: Int) = if (tab == 5) 4 else tab

    fun pagerPageToRootTab(page: Int) = if (page >= 4) 5 else page

    fun navigatePushingCurrent(toTab: Int) {
        if (isRootTab(selectedTab) && !isRootTab(toTab)) {
            // Home/AI/… pager may still be settling a sloppy tap. Do not
            // let that swipe overwrite Smart Money / Scanner / Signal Lab.
            suppressPagerTabSync = true
        }
        if (!isRootTab(selectedTab) && isRootTab(toTab)) {
            suppressPagerTabSync = true
        }
        if (selectedTab != toTab) {
            pushTab(selectedTab)
            if (toTab == 9) previousTab = selectedTab
        }
        selectedTab = toTab
    }

    fun openStockDetailTab() {
        if (selectedTab != 9) {
            previousTab = selectedTab
            pushTab(selectedTab)
        }
        selectedTab = 9
    }

    fun selectRootTab(tab: Int) {
        if (tab == selectedTab) {
            if (tab == 0) homeScrollToTopTick += 1
            return
        }
        pushTab(selectedTab)
        selectedTab = tab
    }

    // Warm start / notification tap: apply deep-link after composition is ready.
    LaunchedEffect(pendingShortcutAction) {
        val action = pendingShortcutAction ?: return@LaunchedEffect
        tabBackStack = emptyList()
        selectedTab = ShortcutActions.tabForAction(action)
        onShortcutConsumed()
    }

    // Trades suggested by the AI assistant are confirmed here before they reach the broker.
    var pendingAiTrade by remember { mutableStateOf<AiTradeRequest?>(null) }
    var pendingOpenAddFunds by remember { mutableStateOf(false) }
    var showHomeAddFundsDialog by remember { mutableStateOf(false) }
    var lastBackPressAt by remember { mutableLongStateOf(0L) }
    // Default 5s heatmap poll — 2s is the live floor; 1s caused overlapping Yahoo storms.
    var heatmapInterval by remember {
        val saved = prefs.getInt("heatmapInterval", 5_000)
        val migrated = when {
            saved < 2_000 -> 2_000
            saved in 2_000..10_000 -> saved
            else -> 5_000
        }
        if (migrated != saved) {
            prefs.edit().putInt("heatmapInterval", migrated).apply()
        }
        mutableStateOf(migrated)
    }
    LaunchedEffect(heatmapInterval) {
        viewModel.setRefreshIntervalMs(heatmapInterval.toLong())
    }
    LaunchedEffect(selectedTab) {
        viewModel.syncAssistantScreen(selectedTab)
        com.bysel.trader.utils.CrashReporting.screen("tab:$selectedTab")
        if (selectedTab == 3) {
            viewModel.loadEtfs()
            viewModel.loadSipPlans()
        }
    }
    val density = LocalDensity.current
    val windowLayout = rememberWindowLayoutInfo()
    val contentHorizontalPadding = if (windowLayout.isWide) {
        ((windowLayout.widthDp - 840).coerceAtLeast(48) / 2).dp
    } else {
        0.dp
    }
    val edgeThresholdPx = with(density) { 28.dp.toPx() }
    val swipeTriggerPx = with(density) { 110.dp.toPx() }
    val pagerState = rememberPagerState(
        initialPage = rootTabToPagerPage(if (isRootTab(selectedTab)) selectedTab else 5).coerceIn(0, 4),
        pageCount = { 5 }
    )
    
    val quotes by viewModel.quotes.collectAsStateWithLifecycle()
    val watchlistSymbols by viewModel.watchlist.collectAsStateWithLifecycle()
    val watchlistBoard by viewModel.watchlistBoard.collectAsStateWithLifecycle()
    val featuredWatchlist = watchlistBoard.featured
    val featuredWatchlistSymbols = featuredWatchlist?.symbols ?: watchlistSymbols
    val featuredWatchlistTitle = featuredWatchlist?.name ?: "My Watchlist"
    val activeWatchlistSymbols = watchlistBoard.active?.symbols ?: watchlistSymbols
    val holdings by viewModel.holdings.collectAsStateWithLifecycle()
    val tradeHistory by viewModel.tradeHistory.collectAsStateWithLifecycle()
    val etfInstruments by viewModel.etfInstruments.collectAsStateWithLifecycle()
    val sipPlans by viewModel.sipPlans.collectAsStateWithLifecycle()
    val alerts by viewModel.alerts.collectAsStateWithLifecycle()
    val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val quotesRefreshing by viewModel.quotesRefreshing.collectAsStateWithLifecycle()
    val holdingsRefreshing by viewModel.holdingsRefreshing.collectAsStateWithLifecycle()
    val isSearching by viewModel.isSearching.collectAsStateWithLifecycle()
    val marketError by viewModel.marketError.collectAsStateWithLifecycle()
    val portfolioError by viewModel.portfolioError.collectAsStateWithLifecycle()
    val tradeError by viewModel.tradeError.collectAsStateWithLifecycle()
    val productActionMessage by viewModel.productActionMessage.collectAsStateWithLifecycle()
    val lastExecutedOrder by viewModel.lastExecutedOrder.collectAsStateWithLifecycle()
    val activeAlertCount = remember(alerts) { alerts.count { it.isActive } }
    val snackbarHostState = remember { SnackbarHostState() }
    // AI & Analytics state
    val chatHistory by viewModel.chatHistory.collectAsStateWithLifecycle()
    val aiLoading by viewModel.aiLoading.collectAsStateWithLifecycle()
    val aiLikelyColdStart by viewModel.aiLikelyColdStart.collectAsStateWithLifecycle()
    val portfolioHealth by viewModel.portfolioHealth.collectAsStateWithLifecycle()
    val healthLoading by viewModel.healthLoading.collectAsStateWithLifecycle()
    val paperPortfolioRisk by viewModel.paperPortfolioRisk.collectAsStateWithLifecycle()
    val importedBook by viewModel.importedBook.collectAsStateWithLifecycle()
    val importMessage by viewModel.importMessage.collectAsStateWithLifecycle()
    val marketScanner by viewModel.marketScanner.collectAsStateWithLifecycle()
    val marketHeatmap by viewModel.marketHeatmap.collectAsStateWithLifecycle()
    val heatmapLoading by viewModel.heatmapLoading.collectAsStateWithLifecycle()
    val signalLabBuckets by viewModel.signalLabBuckets.collectAsStateWithLifecycle()
    val signalLabBucketsLoading by viewModel.signalLabBucketsLoading.collectAsStateWithLifecycle()
    val selectedQuote by viewModel.selectedQuote.collectAsStateWithLifecycle()
    val aiScreenContext by viewModel.aiScreenContext.collectAsStateWithLifecycle()
    val detailLoading by viewModel.detailLoading.collectAsStateWithLifecycle()
    val quoteHistory by viewModel.quoteHistory.collectAsStateWithLifecycle()
    val quoteHistoryLoading by viewModel.quoteHistoryLoading.collectAsStateWithLifecycle()
    val walletBalance by viewModel.walletBalance.collectAsStateWithLifecycle()
    val marketStatus by viewModel.marketStatus.collectAsStateWithLifecycle()
    val lastQuoteUpdateAt by viewModel.lastQuoteUpdateAt.collectAsStateWithLifecycle()
    val serverWakingHint by viewModel.serverWakingHint.collectAsStateWithLifecycle()
    val liveQuotesEnabled by viewModel.fastRefreshEnabled.collectAsStateWithLifecycle()
    val investorPortfolios by viewModel.investorPortfolios.collectAsStateWithLifecycle()
    val investorPortfoliosLoading by viewModel.investorPortfoliosLoading.collectAsStateWithLifecycle()
    val investorPortfolioChanges by viewModel.investorPortfolioChanges.collectAsStateWithLifecycle()
    val smartMoneyIdeas by viewModel.smartMoneyIdeas.collectAsStateWithLifecycle()
    val smartMoneyQuarterLabel by viewModel.smartMoneyQuarterLabel.collectAsStateWithLifecycle()
    val investorInsightsLoading by viewModel.investorInsightsLoading.collectAsStateWithLifecycle()

    LaunchedEffect(productActionMessage) {
        val message = productActionMessage?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        if (isDerivativesFormMessage(message)) {
            viewModel.clearProductActionMessage()
            return@LaunchedEffect
        }
        snackbarHostState.showSnackbar(
            message = message,
            withDismissAction = true,
            duration = SnackbarDuration.Short,
        )
        viewModel.clearProductActionMessage()
    }

    LaunchedEffect(importMessage) {
        val message = importMessage?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(
            message = message,
            withDismissAction = true,
            duration = SnackbarDuration.Short,
        )
        viewModel.clearImportMessage()
    }

    // Tell the system when Home is usable (TTFD) — cached wallet/holdings/quotes count.
    var reportedFullyDrawn by remember { mutableStateOf(false) }
    LaunchedEffect(quotes, holdings, walletBalance, showOnboarding) {
        if (reportedFullyDrawn || showOnboarding) return@LaunchedEffect
        val usable = quotes.isNotEmpty() || holdings.isNotEmpty() || walletBalance > 0.0
        if (!usable) return@LaunchedEffect
        kotlinx.coroutines.delay(32)
        (context as? android.app.Activity)?.reportFullyDrawn()
        reportedFullyDrawn = true
    }
    // Fallback so Play/vitals still get a signal if cache is empty on first install.
    LaunchedEffect(showOnboarding) {
        if (reportedFullyDrawn || showOnboarding) return@LaunchedEffect
        kotlinx.coroutines.delay(2_500)
        if (!reportedFullyDrawn) {
            (context as? android.app.Activity)?.reportFullyDrawn()
            reportedFullyDrawn = true
        }
    }

    // Defer Play update check so it does not compete with first Home paint.
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(3_000)
        val appUpdateInfoTask = appUpdateManager.appUpdateInfo
        appUpdateInfoTask.addOnSuccessListener { appUpdateInfo ->
            if (appUpdateInfo.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE
                && appUpdateInfo.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE)) {
                appUpdateManager.startUpdateFlowForResult(
                    appUpdateInfo,
                    AppUpdateType.FLEXIBLE,
                    context as androidx.activity.ComponentActivity,
                    1001
                )
            }
        }
    }

    // Request review after positive user interactions
    val requestReview: () -> Unit = {
        val request = reviewManager.requestReviewFlow()
        request.addOnCompleteListener { task ->
            if (task.isSuccessful) {
                val reviewInfo = task.result
                val flow = reviewManager.launchReviewFlow(context as androidx.activity.ComponentActivity, reviewInfo)
                flow.addOnCompleteListener {
                    // Review flow completed
                }
            }
        }
    }

    LaunchedEffect(selectedTab) {
        val pagerPage = rootTabToPagerPage(selectedTab)
        if (isRootTab(selectedTab) && pagerState.currentPage != pagerPage) {
            pagerState.scrollToPage(pagerPage)
        }
        // Soft resync when jumping Home ↔ Trade; skip if we just topped up (avoids stale overwrite).
        if (selectedTab == 0 || selectedTab == 2) {
            viewModel.refreshWallet(force = false)
        }
        if (selectedTab == 20) {
            viewModel.loadSignalLabBuckets()
        }
        if (selectedTab == 4 || selectedTab == 20) {
            if (marketHeatmap == null) {
                viewModel.loadMarketHeatmap()
            }
        }
        if (selectedTab == 21) {
            if (investorPortfolios.isEmpty()) {
                viewModel.loadInvestorPortfolios()
            }
            if (investorPortfolioChanges.isEmpty() || smartMoneyIdeas.isEmpty()) {
                viewModel.loadInvestorPortfolioInsights()
            }
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .collect { settledPage ->
                if (suppressPagerTabSync) {
                    if (settledPage == selectedTab) suppressPagerTabSync = false
                    return@collect
                }
                val settledTab = pagerPageToRootTab(settledPage)
                if (isRootTab(selectedTab) && selectedTab != settledTab) {
                    selectedTab = settledTab
                }
            }
    }

    fun handleSystemBack() {
        if (popTabBack()) return
        when {
            selectedTab == 9 -> selectedTab = previousTab
            !isRootTab(selectedTab) -> selectedTab = 5
            selectedTab != 0 -> selectedTab = 0
            else -> {
                val now = System.currentTimeMillis()
                if (now - lastBackPressAt < 1500L) {
                    (context as? androidx.activity.ComponentActivity)?.finish()
                } else {
                    lastBackPressAt = now
                    Toast.makeText(context, "Swipe back again to exit", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    BackHandler(enabled = !showOnboarding) {
        handleSystemBack()
    }
    CompositionLocalProvider(LocalAppTheme provides appTheme) {
        MaterialTheme(
            colorScheme = materialScheme,
            typography = ByselTypography,
            shapes = ByselShapes,
        ) {
            pendingAiTrade?.let { trade ->
                val livePrice = quotes.firstOrNull { it.symbol.equals(trade.symbol, ignoreCase = true) }?.last
                val heldQty = holdings.firstOrNull { it.symbol.equals(trade.symbol, ignoreCase = true) }?.qty
                PaperTradeQtyDialog(
                    symbol = trade.symbol,
                    side = trade.side,
                    lastPrice = livePrice,
                    initialQty = trade.quantity.coerceAtLeast(1),
                    maxSellQty = heldQty,
                    walletBalance = walletBalance,
                    onDismiss = { pendingAiTrade = null },
                    onConfirm = { qty ->
                        viewModel.placeOrder(trade.symbol, qty, trade.side)
                        pendingAiTrade = null
                        selectRootTab(2)
                    },
                )
            }
            if (showHomeAddFundsDialog) {
                AddFundsDialog(
                    onDismiss = { showHomeAddFundsDialog = false },
                    onAddPracticeCredit = { amount ->
                        viewModel.addFunds(amount)
                        showHomeAddFundsDialog = false
                    },
                )
            }
            if (showOnboarding) {
                com.bysel.trader.ui.screens.OnboardingScreen(
                    onFinish = { result ->
                        showOnboarding = false
                        prefs.edit().putBoolean("onboarding_complete", true).apply()
                        if (result.practiceCredit > 0.0) {
                            viewModel.addFunds(result.practiceCredit)
                        }
                        result.symbols.forEach { viewModel.addToWatchlist(it) }
                        if (result.openTrade) {
                            selectRootTab(2)
                        }
                    }
                )
            } else {
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = contentHorizontalPadding),
                    color = appTheme.surface
                ) {
                    Scaffold(
                    contentWindowInsets = WindowInsets.safeDrawing,
                    snackbarHost = {
                        SnackbarHost(hostState = snackbarHostState) { data ->
                            Snackbar(
                                snackbarData = data,
                                containerColor = appTheme.card,
                                contentColor = appTheme.text,
                                actionColor = appTheme.primary,
                                dismissActionContentColor = appTheme.textSecondary,
                            )
                        }
                    },
                    bottomBar = {
                        // Stock detail (tab 9) is opened on top of another tab, so keep the
                        // originating tab highlighted instead of falling through to "More".
                        val navHighlightTab = when {
                            selectedTab == 9 && isRootTab(previousTab) -> previousTab
                            isRootTab(selectedTab) -> selectedTab
                            else -> 5
                        }
                        val navColors = NavigationBarItemDefaults.colors(
                            selectedIconColor = appTheme.primary,
                            selectedTextColor = appTheme.primary,
                            unselectedIconColor = appTheme.textSecondary,
                            unselectedTextColor = appTheme.textSecondary,
                            indicatorColor = Color.Transparent,
                        )
                        NavigationBar(
                            modifier = Modifier.background(appTheme.card),
                            containerColor = appTheme.card
                        ) {
                    // Tab 0: Dashboard
                    NavigationBarItem(
                        icon = { Icon(Icons.Filled.Home, contentDescription = stringResource(R.string.nav_home), modifier = Modifier.size(22.dp)) },
                        label = { Text(stringResource(R.string.nav_home), fontSize = 10.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        selected = navHighlightTab == 0,
                        onClick = { selectRootTab(0) },
                        colors = navColors
                    )
                    // Tab 1: AI Assistant
                    NavigationBarItem(
                        icon = { Icon(Icons.Filled.Psychology, contentDescription = stringResource(R.string.nav_ai), modifier = Modifier.size(22.dp)) },
                        label = { Text(stringResource(R.string.nav_ai), fontSize = 10.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        selected = navHighlightTab == 1,
                        onClick = { selectRootTab(1) },
                        colors = navColors
                    )
                    // Tab 2: Trading
                    NavigationBarItem(
                        icon = { Icon(Icons.Filled.School, contentDescription = stringResource(R.string.nav_trade), modifier = Modifier.size(22.dp)) },
                        label = { Text(stringResource(R.string.nav_trade), fontSize = 10.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        selected = navHighlightTab == 2,
                        onClick = { selectRootTab(2) },
                        colors = navColors
                    )
                    // Tab 3: Portfolio
                    NavigationBarItem(
                        icon = { Icon(Icons.AutoMirrored.Filled.ShowChart, contentDescription = stringResource(R.string.nav_portfolio), modifier = Modifier.size(22.dp)) },
                        label = { Text(stringResource(R.string.nav_portfolio), fontSize = 10.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        selected = navHighlightTab == 3,
                        onClick = { selectRootTab(3) },
                        colors = navColors
                    )
                    // More — badge when price alerts are armed. Heatmap lives in this menu.
                    NavigationBarItem(
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (activeAlertCount > 0) {
                                        Badge(
                                            containerColor = appTheme.primary,
                                            contentColor = appTheme.onPrimary,
                                        ) {
                                            Text(
                                                text = if (activeAlertCount > 99) "99+" else activeAlertCount.toString(),
                                                fontSize = 10.sp,
                                            )
                                        }
                                    }
                                },
                            ) {
                                Icon(
                                    Icons.Filled.MoreHoriz,
                                    contentDescription = if (activeAlertCount > 0) {
                                        "${stringResource(R.string.nav_more)}, $activeAlertCount active alerts"
                                    } else {
                                        stringResource(R.string.nav_more)
                                    },
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        },
                        label = { Text(stringResource(R.string.nav_more), fontSize = 10.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        selected = navHighlightTab == 5,
                        onClick = { selectRootTab(5) },
                        colors = navColors
                    )
                        }
                    }
                ) { paddingValues ->
                    val edgeGestureModifier = if (!isRootTab(selectedTab)) {
                        Modifier.pointerInput(selectedTab, previousTab, tabBackStack.size) {
                            var dragStartX = 0f
                            var totalDragX = 0f
                            var handled = false

                            detectHorizontalDragGestures(
                                onDragStart = { offset ->
                                    dragStartX = offset.x
                                    totalDragX = 0f
                                    handled = false
                                },
                                onDragEnd = {
                                    totalDragX = 0f
                                    handled = false
                                },
                                onDragCancel = {
                                    totalDragX = 0f
                                    handled = false
                                },
                                onHorizontalDrag = { change, dragAmount ->
                                    if (handled) {
                                        return@detectHorizontalDragGestures
                                    }

                                    val canSwipeBack =
                                        tabBackStack.isNotEmpty() ||
                                            selectedTab == 4 ||
                                            selectedTab == 9 ||
                                            selectedTab in 6..8 ||
                                            selectedTab in 10..29
                                    val startedFromLeftEdge = dragStartX <= edgeThresholdPx
                                    val startedFromRightEdge = dragStartX >= size.width - edgeThresholdPx
                                    val triggerDistance = kotlin.math.max(swipeTriggerPx, size.width * 0.14f)

                                    totalDragX += dragAmount

                                    // Android gesture nav fires back from either edge.
                                    val swipedBackFromLeft = startedFromLeftEdge && totalDragX > triggerDistance
                                    val swipedBackFromRight = startedFromRightEdge && totalDragX < -triggerDistance
                                    if (canSwipeBack && (swipedBackFromLeft || swipedBackFromRight)) {
                                        handled = true
                                        change.consume()
                                        handleSystemBack()
                                    }
                                },
                            )
                        }
                    } else {
                        Modifier
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(paddingValues)
                            .background(appTheme.surface)
                    ) {
                        // Shown on every tab so a stale price is never mistaken for a live one.
                        MarketDataStatusBanner(
                            lastQuoteUpdateAt = lastQuoteUpdateAt,
                            isMarketOpen = marketStatus?.isOpen ?: MarketSession.isOpen(),
                            serverWaking = serverWakingHint,
                            liveRefreshInFlight = isLoading || quotesRefreshing || holdingsRefreshing,
                            onRetryWake = { viewModel.retryWakeServer() },
                        )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(edgeGestureModifier)
                    ) {
                        // Root tabs live in one pager (key -1); overlays push over it with motion.
                        val screenKey = if (isRootTab(selectedTab)) -1 else selectedTab
                        AnimatedContent(
                            targetState = screenKey,
                            transitionSpec = { overlayScreenTransition(push = targetState != -1) },
                            label = "screenStack",
                        ) { shownKey ->
                        // Root tabs change from the bottom bar. Charts and lists keep sideways drag.
                        if (shownKey == -1) {
                            HorizontalPager(
                                state = pagerState,
                                modifier = Modifier.fillMaxSize(),
                                beyondBoundsPageCount = 1,
                                userScrollEnabled = false,
                            ) { page ->
                                when (page) {
                                    0 -> DashboardScreen(
                                        holdings = holdings,
                                        quotes = quotes,
                                        isLoading = isLoading,
                                        isRefreshing = quotesRefreshing,
                                        scrollToTopTick = homeScrollToTopTick,
                                        error = marketError,
                                        walletBalance = walletBalance,
                                        watchlistSymbols = watchlistSymbols,
                                        featuredWatchlistSymbols = featuredWatchlistSymbols,
                                        featuredWatchlistTitle = featuredWatchlistTitle,
                                        onPortfolioClick = { selectRootTab(3) },
                                        onRefresh = { viewModel.refreshQuotes(force = true, showSpinner = true) },
                                        onTradeClick = { symbol ->
                                            viewModel.fetchAndSelectQuote(symbol)
                                            openStockDetailTab()
                                        },
                                        onErrorDismiss = { viewModel.clearMarketError() },
                                        onAiClick = { selectRootTab(1) },
                                        onAiQuery = { query ->
                                            viewModel.askAi(query)
                                            navigatePushingCurrent(1)
                                        },
                                        marketStatus = marketStatus,
                                        onQuickTradeClick = { symbol ->
                                            viewModel.fetchAndSelectQuote(symbol)
                                            selectRootTab(2)
                                        },
                                        onSignalLabClick = { navigatePushingCurrent(20) },
                                        onScannerClick = { navigatePushingCurrent(28) },
                                        onSmartMoneyClick = {
                                            navigatePushingCurrent(21)
                                        },
                                        onSearchClick = {
                                            navigatePushingCurrent(6)
                                        },
                                        onAddPracticeFunds = {
                                            showHomeAddFundsDialog = true
                                        },
                                        onPaperBuy = { symbol, qty ->
                                            if (walletBalance <= 0.0) {
                                                showHomeAddFundsDialog = true
                                                Toast.makeText(
                                                    context,
                                                    "Add practice credit before Practice BUY",
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            } else {
                                                viewModel.fetchAndSelectQuote(symbol)
                                                pendingAiTrade = AiTradeRequest(symbol, "BUY", qty.coerceAtLeast(1))
                                            }
                                        },
                                        onPracticeAlert = { symbol, price, alertType ->
                                            viewModel.createAlert(symbol, price, alertType)
                                        },
                                        lastExecutedOrder = lastExecutedOrder,
                                        onPracticeReviewSubmit = { symbol, qty, price, note, setSl, followedPlan ->
                                            viewModel.logPracticeReview(
                                                symbol = symbol,
                                                qty = qty,
                                                price = price,
                                                userNote = note,
                                                setSl = setSl,
                                                followedPlan = followedPlan,
                                            )
                                        },
                                        onOpenJournal = { navigatePushingCurrent(24) },
                                    )
                                    1 -> AiAssistantScreen(
                                        chatHistory = chatHistory,
                                        isLoading = aiLoading,
                                        onSendQuery = { query ->
                                            if (query.lowercase().contains("optimize my portfolio")) viewModel.optimizePortfolio()
                                            else viewModel.askAi(query)
                                        },
                                        onSuggestionClick = { suggestion ->
                                            if (suggestion.lowercase().contains("optimize my portfolio")) viewModel.optimizePortfolio()
                                            else viewModel.askAi(suggestion)
                                        },
                                        onClearChat = { viewModel.clearChatHistory() },
                                        selectedSymbol = aiScreenContext.symbol?.takeIf {
                                            aiScreenContext.allowsStockInherit
                                        },
                                        onTradeAction = { symbol, side, qty ->
                                            viewModel.fetchAndSelectQuote(symbol)
                                            pendingAiTrade = AiTradeRequest(symbol, side, qty ?: 1)
                                        },
                                        onAlertAction = { symbol, price, alertType ->
                                            viewModel.createAlert(symbol, price, alertType)
                                        },
                                        onNavigateToStock = { symbol ->
                                            viewModel.openStockDetail(
                                                symbol,
                                                period = "1mo",
                                                interval = "1d",
                                                focusChart = true,
                                            )
                                            openStockDetailTab()
                                        },
                                        onNavigateBack = if (tabBackStack.isNotEmpty()) {
                                            { handleSystemBack() }
                                        } else {
                                            null
                                        },
                                        backLabel = when (tabBackStack.lastOrNull()) {
                                            9 -> selectedQuote?.symbol?.let { "Back to $it" } ?: "Back to stock"
                                            else -> if (tabBackStack.isNotEmpty()) "Back to previous" else null
                                        },
                                        onAiFeedback = { query, answer, helpful ->
                                            viewModel.submitAiFeedback(query, answer, helpful)
                                        },
                                        likelyColdStart = aiLikelyColdStart,
                                        onWarmAi = { viewModel.warmAiBackend() },
                                        isActive = pagerState.currentPage == 1,
                                        onSendOrderSnapshot = { base64Image, caption ->
                                            viewModel.askAi(
                                                query = caption,
                                                orderSnapshotBase64 = base64Image,
                                                includePaperOrders = false,
                                            )
                                        },
                                        onReviewPaperOrders = {
                                            viewModel.reviewMyPaperOrders()
                                        },
                                    )
                                    2 -> TradingScreen(
                                        isLoading = quotesRefreshing,
                                        error = tradeError ?: marketError,
                                        walletBalance = walletBalance,
                                        marketStatus = marketStatus,
                                        openAddFundsRequest = pendingOpenAddFunds,
                                        onOpenAddFundsConsumed = { pendingOpenAddFunds = false },
                                        onBuy = { symbol, qty -> viewModel.placeOrder(symbol, qty, "BUY") },
                                        onSell = { symbol, qty -> viewModel.placeOrder(symbol, qty, "SELL") },
                                        onRefresh = {
                                            viewModel.refreshQuotes(force = true, showSpinner = true)
                                            viewModel.refreshWallet()
                                            viewModel.refreshMarketStatus()
                                        },
                                        onAddPracticeCredit = { amount -> viewModel.addFunds(amount) },
                                        onErrorDismiss = {
                                            viewModel.clearTradeError()
                                            viewModel.clearMarketError()
                                        },
                                        onTraceSupportLookup = { traceId ->
                                            viewModel.seedTraceLookup(traceId)
                                            viewModel.lookupOrderByTrace(traceId)
                                            navigatePushingCurrent(19)
                                        },
                                        isActive = pagerState.currentPage == 2,
                                        onAskAi = { query ->
                                            viewModel.askAi(query)
                                            navigatePushingCurrent(1)
                                        },
                                        onOpenSearch = { navigatePushingCurrent(6) },
                                        onOpenWatchlists = { navigatePushingCurrent(25) },
                                        onOpenAdvancedOrders = { navigatePushingCurrent(16) },
                                        onOpenJournal = { navigatePushingCurrent(24) },
                                        viewModel = viewModel
                                    )
                                    3 -> PortfolioScreen(
                                        holdings = holdings,
                                        quotes = quotes,
                                        isLoading = holdingsRefreshing,
                                        error = portfolioError,
                                        portfolioHealth = portfolioHealth,
                                        healthLoading = healthLoading,
                                        paperRisk = paperPortfolioRisk,
                                        importedBook = importedBook,
                                        etfSymbols = etfInstruments.map { it.symbol }.toSet(),
                                        sipPlans = sipPlans,
                                        walletBalance = walletBalance,
                                        trades = tradeHistory,
                                        onRefreshTrades = { viewModel.refreshTradeHistory() },
                                        onBrowseEtfs = { navigatePushingCurrent(13) },
                                        onBrowseMutualFunds = { navigatePushingCurrent(11) },
                                        onImportCsv = { text, name -> viewModel.importHoldingsCsv(text, name) },
                                        onClearImport = { viewModel.clearImportedBook() },
                                        onOpenImportedSymbol = { symbol ->
                                            viewModel.fetchAndSelectQuote(symbol)
                                            openStockDetailTab()
                                        },
                                        onOpenSymbol = { symbol ->
                                            viewModel.fetchAndSelectQuote(symbol)
                                            openStockDetailTab()
                                        },
                                        scannerScores = remember(marketScanner) {
                                            marketScanner?.rows.orEmpty()
                                                .mapNotNull { row ->
                                                    val score = row.byselScore ?: row.overall.takeIf { it > 0 }
                                                    val symbol = row.symbol.trim().uppercase()
                                                    if (symbol.isEmpty() || score == null) null
                                                    else symbol to score
                                                }
                                                .toMap()
                                        },
                                        onRefresh = { viewModel.refreshPortfolio() },
                                        onRefreshHealth = {
                                            viewModel.loadPortfolioHealth()
                                            viewModel.loadPaperPortfolioRisk()
                                        },
                                        onBuy = { symbol, qty -> viewModel.placeOrder(symbol, qty, "BUY") },
                                        onSell = { symbol, qty -> viewModel.placeOrder(symbol, qty, "SELL") },
                                        onErrorDismiss = { viewModel.clearPortfolioError() },
                                        onNavigateToTrade = { selectRootTab(2) },
                                        onOpenRiskLab = { navigatePushingCurrent(22) },
                                    )
                                    4 -> MoreScreen(
                                        activeAlertCount = activeAlertCount,
                                        onSearchClick = { navigatePushingCurrent(6) },
                                        onAlertsClick = { navigatePushingCurrent(7) },
                                        onSettingsClick = { navigatePushingCurrent(8) },
                                        onAchievementsClick = { navigatePushingCurrent(10) },
                                        onEquityClick = {
                                            viewModel.requestTradeWorkspace(0)
                                            selectRootTab(2)
                                        },
                                        onFnoOptionsClick = {
                                            viewModel.requestTradeWorkspace(1)
                                            selectRootTab(2)
                                        },
                                        onFnoFuturesClick = {
                                            viewModel.requestTradeWorkspace(2)
                                            selectRootTab(2)
                                        },
                                        onHeatmapClick = { navigatePushingCurrent(4) },
                                        onMutualFundsClick = { navigatePushingCurrent(11) },
                                        onIpoClick = { navigatePushingCurrent(12) },
                                        onEtfClick = { navigatePushingCurrent(13) },
                                        onSgbClick = { navigatePushingCurrent(27) },
                                        onSipClick = { navigatePushingCurrent(14) },
                                        onMyIpoApplicationsClick = { navigatePushingCurrent(15) },
                                        onAdvancedOrdersClick = { navigatePushingCurrent(16) },
                                        onWealthOsClick = { navigatePushingCurrent(18) },
                                        onCopilotCenterClick = { navigatePushingCurrent(19) },
                                        onSignalLabClick = { navigatePushingCurrent(20) },
                                        onScannerClick = { navigatePushingCurrent(28) },
                                        onInvestorPortfoliosClick = { navigatePushingCurrent(21) },
                                        onRiskLabClick = { navigatePushingCurrent(22) },
                                        onEarningsCalendarClick = { navigatePushingCurrent(23) },
                                        onTradeJournalClick = { navigatePushingCurrent(24) },
                                        onOrderHistoryClick = { navigatePushingCurrent(29) },
                                        onWatchlistClick = { navigatePushingCurrent(25) },
                                        onMarketCalendarClick = { navigatePushingCurrent(26) },
                                    )
                                }
                            }
                        } else {
                            // Non-swipeable screens (Search, Alerts, Settings, Detail, Achievements)
                            when (shownKey) {
                                4 -> HeatmapScreen(
                                    heatmap = marketHeatmap,
                                    isLoading = heatmapLoading,
                                    heatmapInterval = heatmapInterval,
                                    isActive = true,
                                    onRefresh = { viewModel.loadMarketHeatmap(force = false) },
                                    onForceRefresh = { viewModel.loadMarketHeatmap(force = true) },
                                    onStockClick = { symbol ->
                                        viewModel.fetchAndSelectQuote(symbol)
                                        openStockDetailTab()
                                    },
                                    onSectorClick = { sectorName, symbols ->
                                        viewModel.setScannerSectorFocus(sectorName, symbols)
                                        navigatePushingCurrent(28)
                                    },
                                    onBack = { handleSystemBack() },
                                )
                                10 -> com.bysel.trader.ui.screens.AchievementsScreen(
                                    viewModel,
                                    onBack = { handleSystemBack() },
                                )
                                11 -> MutualFundsScreen(
                                    viewModel = viewModel,
                                    onAskAi = { query ->
                                        viewModel.askAi(query)
                                        navigatePushingCurrent(1)
                                    },
                                    onBack = { handleSystemBack() },
                                )
                                12 -> IpoListingsScreen(
                                    viewModel = viewModel,
                                    onAskAi = { query ->
                                        viewModel.askAi(query)
                                        navigatePushingCurrent(1)
                                    },
                                    onBack = { handleSystemBack() },
                                )
                                13 -> EtfScreen(viewModel, onBack = { handleSystemBack() })
                                14 -> SipPlansScreen(viewModel, onBack = { handleSystemBack() })
                                15 -> MyIpoApplicationsScreen(viewModel, onBack = { handleSystemBack() })
                                27 -> SgbScreen(
                                    viewModel = viewModel,
                                    onAskAi = { query ->
                                        viewModel.askAi(query)
                                        navigatePushingCurrent(1)
                                    },
                                    onBack = { handleSystemBack() },
                                )
                                16 -> AdvancedOrdersScreen(viewModel, onBack = { handleSystemBack() })
                                17 -> DerivativesIntelligenceScreen(
                                    viewModel = viewModel,
                                    onAskAi = { query ->
                                        viewModel.askAi(query)
                                        navigatePushingCurrent(1)
                                    },
                                    onBack = { handleSystemBack() },
                                )
                                18 -> WealthOsScreen(viewModel, onBack = { handleSystemBack() })
                                19 -> CopilotCenterScreen(viewModel, onBack = { handleSystemBack() })
                                28 -> ScannerScreen(
                                    viewModel = viewModel,
                                    onBack = { handleSystemBack() },
                                    onOpenSymbol = { row ->
                                        viewModel.selectScannerRow(row)
                                        viewModel.fetchAndSelectQuote(row.symbol)
                                        openStockDetailTab()
                                    },
                                    onPracticeBuy = { row ->
                                        if (walletBalance <= 0.0) {
                                            showHomeAddFundsDialog = true
                                            Toast.makeText(
                                                context,
                                                "Add practice credit before Practice BUY",
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        } else {
                                            viewModel.fetchAndSelectQuote(row.symbol)
                                            val qty = row.last.takeIf { it > 0 }?.let {
                                                (5_000.0 / it).toInt().coerceIn(1, 25)
                                            } ?: 1
                                            pendingAiTrade = AiTradeRequest(row.symbol, "BUY", qty)
                                        }
                                    },
                                    onOpenPaperGym = {
                                        viewModel.requestTradeWorkspace(1)
                                        selectRootTab(2)
                                    },
                                    onOpenOptionsGym = {
                                        viewModel.requestTradeWorkspace(1)
                                        selectRootTab(2)
                                    },
                                    onOpenFuturesGym = {
                                        viewModel.requestTradeWorkspace(2)
                                        selectRootTab(2)
                                    },
                                    onPracticeOptions = { symbol ->
                                        viewModel.requestPracticeOn(symbol, 1)
                                        selectRootTab(2)
                                    },
                                    onPracticeFutures = { symbol ->
                                        viewModel.requestPracticeOn(symbol, 2)
                                        selectRootTab(2)
                                    },
                                    onAskAi = { query ->
                                        viewModel.askAi(query)
                                        navigatePushingCurrent(1)
                                    },
                                )
                                20 -> SignalLabScreen(
                                    onBack = { handleSystemBack() },
                                    quotes = quotes,
                                    heatmap = marketHeatmap,
                                    backendBuckets = signalLabBuckets,
                                    isLoading = quotesRefreshing || heatmapLoading || signalLabBucketsLoading,
                                    onRefresh = {
                                        viewModel.refreshQuotes(force = true, showSpinner = true)
                                        viewModel.loadMarketHeatmap()
                                        viewModel.loadSignalLabBuckets(force = true)
                                    },
                                    onOpenSymbol = { symbol ->
                                        viewModel.fetchAndSelectQuote(symbol)
                                        openStockDetailTab()
                                    },
                                )
                                21 -> InvestorPortfoliosScreen(
                                    onBack = { handleSystemBack() },
                                    portfolios = investorPortfolios,
                                    portfolioChanges = investorPortfolioChanges,
                                    ideas = smartMoneyIdeas,
                                    quarterLabel = smartMoneyQuarterLabel,
                                    isLoading = investorPortfoliosLoading || investorInsightsLoading,
                                    onRefresh = {
                                        viewModel.loadInvestorPortfolios()
                                        viewModel.loadInvestorPortfolioInsights()
                                    },
                                    onOpenSymbol = { symbol ->
                                        viewModel.fetchAndSelectQuote(symbol)
                                        openStockDetailTab()
                                    },
                                )
                                22 -> com.bysel.trader.ui.screens.RiskLabScreen(
                                    viewModel = viewModel,
                                    onBack = { handleSystemBack() }
                                )
                                23 -> com.bysel.trader.ui.screens.EarningsCalendarScreen(
                                    viewModel = viewModel,
                                    onBack = { handleSystemBack() }
                                )
                                24 -> com.bysel.trader.ui.screens.TradeJournalScreen(
                                    viewModel = viewModel,
                                    onBack = { handleSystemBack() }
                                )
                                29 -> com.bysel.trader.ui.screens.OrderHistoryScreen(
                                    viewModel = viewModel,
                                    onBack = { handleSystemBack() }
                                )
                                25 -> WatchlistScreen(
                                    onBack = { handleSystemBack() },
                                    quotes = quotes.filter { quote ->
                                        activeWatchlistSymbols.any { WatchlistSymbols.matches(it, quote.symbol) }
                                    },
                                    watchlistSymbols = activeWatchlistSymbols,
                                    lists = watchlistBoard.lists,
                                    activeListId = watchlistBoard.active?.id.orEmpty(),
                                    isLoading = quotesRefreshing,
                                    error = marketError,
                                    onRefresh = { viewModel.refreshQuotes(force = true, showSpinner = true) },
                                    onQuoteClick = { quote ->
                                        viewModel.setSelectedQuote(quote)
                                        openStockDetailTab()
                                    },
                                    onErrorDismiss = { viewModel.clearMarketError() },
                                    onRemove = { viewModel.removeFromActiveWatchlist(it) },
                                    onSelectList = { viewModel.setActiveWatchlist(it) },
                                    onCreateList = { viewModel.createWatchlist(it) },
                                    onPinList = { viewModel.pinWatchlist(it) },
                                    onDeleteList = { viewModel.deleteWatchlist(it) },
                                )
                                26 -> MarketCalendarScreen(onBack = { handleSystemBack() })
                                6 -> SearchScreen(
                                    onBack = { handleSystemBack() },
                                    quotes = quotes,
                                    watchlistSymbols = watchlistSymbols,
                                    backendBuckets = signalLabBuckets,
                                    searchResults = searchResults,
                                    isSearching = isSearching,
                                    onSearchQuery = { query -> viewModel.searchStocks(query) },
                                    onClearSearch = { viewModel.clearSearchResults() },
                                    onQuoteClick = { quote ->
                                        viewModel.setSelectedQuote(quote)
                                        openStockDetailTab()
                                    },
                                    onSymbolClick = { symbol ->
                                        viewModel.fetchAndSelectQuote(symbol)
                                        openStockDetailTab()
                                    },
                                    onAddToWatchlist = { symbol -> viewModel.addToWatchlist(symbol) },
                                    onRouteClick = { targetTab -> navigatePushingCurrent(targetTab) }
                                )
                                7 -> AlertsScreen(
                                    onBack = { handleSystemBack() },
                                    alerts = alerts,
                                    isLoading = false,
                                    onCreateAlert = { symbol, price, type ->
                                        viewModel.createAlert(symbol, price, type)
                                    },
                                    onDeleteAlert = { alertId ->
                                        viewModel.deleteAlert(alertId)
                                    }
                                )
                                8 -> SettingsScreen(
                                    onBack = { handleSystemBack() },
                                    currentTheme = currentThemeName,
                                    biometricAuthManager = biometricAuthManager,
                                    onThemeChange = { theme ->
                                        val normalized = normalizeThemeId(theme)
                                        if (!isLightThemeId(normalized)) {
                                            prefs.edit().putString("lastDarkTheme", normalized).apply()
                                        }
                                        currentThemeName = normalized
                                        prefs.edit().putString("theme", normalized).apply()
                                    },
                                    heatmapInterval = heatmapInterval,
                                    onHeatmapIntervalChange = { interval ->
                                        val clamped = interval.coerceIn(2_000, 10_000)
                                        heatmapInterval = clamped
                                        prefs.edit().putInt("heatmapInterval", clamped).apply()
                                        viewModel.setRefreshIntervalMs(clamped.toLong())
                                    },
                                    liveQuotesEnabled = liveQuotesEnabled,
                                    onLiveQuotesChange = { enabled ->
                                        viewModel.setFastRefreshEnabled(enabled)
                                    },
                                    onLogout = onLogout,
                                    onLogoutAllDevices = onLogoutAllDevices,
                                    onOpenPriceAlerts = {
                                        navigatePushingCurrent(7)
                                    },
                                )
                                9 -> {
                                    if (detailLoading) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(appTheme.surface),
                                            contentAlignment = androidx.compose.ui.Alignment.Center
                                        ) {
                                            CircularProgressIndicator(color = appTheme.primary)
                                        }
                                    } else {
                                        StockDetailScreen(
                                            quote = selectedQuote,
                                            history = quoteHistory,
                                            historyLoading = quoteHistoryLoading,
                                            onBackPress = { handleSystemBack() },
                                            onBuy = { symbol, qty -> viewModel.placeOrder(symbol, qty, "BUY") },
                                            onSell = { symbol, qty -> viewModel.placeOrder(symbol, qty, "SELL") },
                                            onOpenTrustCenter = { traceId ->
                                                traceId?.takeIf { it.isNotBlank() }?.let {
                                                    viewModel.seedTraceLookup(it)
                                                    viewModel.lookupOrderByTrace(it)
                                                }
                                                navigatePushingCurrent(19)
                                            },
                                            onAiQuery = { query ->
                                                // Keep Stock Detail under AI so swipe/back returns here.
                                                viewModel.askAi(query)
                                                navigatePushingCurrent(1)
                                            },
                                            viewModel = viewModel
                                        )
                                    }
                                }
                            }
                        }
                        }

                        // Left-edge swipe returns through deep-link history even on AI (pager) tab.
                        if (!isRootTab(selectedTab) || tabBackStack.lastOrNull()?.let { !isRootTab(it) } == true) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .fillMaxHeight()
                                    .width(36.dp)
                                    .pointerInput(tabBackStack.size, selectedTab) {
                                        var totalDragX = 0f
                                        var handled = false
                                        detectHorizontalDragGestures(
                                            onDragStart = {
                                                totalDragX = 0f
                                                handled = false
                                            },
                                            onDragEnd = {
                                                totalDragX = 0f
                                                handled = false
                                            },
                                            onDragCancel = {
                                                totalDragX = 0f
                                                handled = false
                                            },
                                            onHorizontalDrag = { change, dragAmount ->
                                                if (handled) return@detectHorizontalDragGestures
                                                totalDragX += dragAmount
                                                if (totalDragX > swipeTriggerPx) {
                                                    handled = true
                                                    change.consume()
                                                    handleSystemBack()
                                                }
                                            },
                                        )
                                    },
                            )
                        }
                        // Right-edge back on overlay screens (Android gesture nav uses both edges).
                        if (!isRootTab(selectedTab)) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .fillMaxHeight()
                                    .width(36.dp)
                                    .pointerInput(tabBackStack.size, selectedTab) {
                                        var totalDragX = 0f
                                        var handled = false
                                        detectHorizontalDragGestures(
                                            onDragStart = {
                                                totalDragX = 0f
                                                handled = false
                                            },
                                            onDragEnd = {
                                                totalDragX = 0f
                                                handled = false
                                            },
                                            onDragCancel = {
                                                totalDragX = 0f
                                                handled = false
                                            },
                                            onHorizontalDrag = { change, dragAmount ->
                                                if (handled) return@detectHorizontalDragGestures
                                                totalDragX += dragAmount
                                                if (totalDragX < -swipeTriggerPx) {
                                                    handled = true
                                                    change.consume()
                                                    handleSystemBack()
                                                }
                                            },
                                        )
                                    },
                            )
                        }

                        // Right-edge on More opens Search. The pager still swipes Portfolio ↔ More.
                        if (selectedTab == 5 && tabBackStack.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .fillMaxHeight()
                                    .width(36.dp)
                                    .pointerInput(selectedTab) {
                                        var totalDragX = 0f
                                        var handled = false
                                        detectHorizontalDragGestures(
                                            onDragStart = {
                                                totalDragX = 0f
                                                handled = false
                                            },
                                            onDragEnd = {
                                                totalDragX = 0f
                                                handled = false
                                            },
                                            onDragCancel = {
                                                totalDragX = 0f
                                                handled = false
                                            },
                                            onHorizontalDrag = { change, dragAmount ->
                                                if (handled) return@detectHorizontalDragGestures
                                                totalDragX += dragAmount
                                                if (totalDragX < -swipeTriggerPx) {
                                                    handled = true
                                                    change.consume()
                                                    navigatePushingCurrent(6)
                                                }
                                            },
                                        )
                                    },
                            )
                        }
                    }
                    }
                }
            }
        }
    }
} // end CompositionLocalProvider
}
