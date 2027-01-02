package com.coupleledger.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.coupleledger.app.data.LocalCache
import com.coupleledger.app.data.SupabaseClient
import com.coupleledger.app.model.*
import com.coupleledger.app.service.BankNotificationService
import com.coupleledger.app.ui.*
import com.coupleledger.app.update.AppUpdater
import com.coupleledger.app.update.UpdateInfo
import kotlinx.coroutines.launch
import java.io.File
import java.time.YearMonth
import java.time.ZoneId

private val kstZone: ZoneId = ZoneId.of("Asia/Seoul")

class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_OPEN_TX_ID = "open_tx_id"
    }

    private lateinit var cache: LocalCache
    private lateinit var client: SupabaseClient
    private val deepLinkTxId = mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )
        super.onCreate(savedInstanceState)
        cache = LocalCache(applicationContext)
        client = SupabaseClient(cache)
        intent?.getStringExtra(EXTRA_OPEN_TX_ID)?.takeIf { it.isNotBlank() }?.let {
            deepLinkTxId.value = it
        }

        // Synchronous pre-frame hydration: always start on the current KST month!
        val initialSession = cache.getSession()
        val currentYm = YearMonth.now(kstZone).toString()
        val initialDash = initialSession?.let { cache.loadDashboard(it.role, currentYm) }

        setContent {
            MaterialTheme(typography = CoupleLedgerTypography) {
                CoupleLedgerRoot(
                    client = client,
                    cache = cache,
                    initialSession = initialSession,
                    initialDashboard = initialDash,
                    deepLinkTxId = deepLinkTxId.value,
                    onConsumeDeepLink = { deepLinkTxId.value = "" }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_OPEN_TX_ID)?.takeIf { it.isNotBlank() }?.let {
            deepLinkTxId.value = it
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CoupleLedgerRoot(
    client: SupabaseClient,
    cache: LocalCache,
    initialSession: SessionInfo?,
    initialDashboard: DashboardState?,
    deepLinkTxId: String = "",
    onConsumeDeepLink: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHost = remember { SnackbarHostState() }

    var session by remember { mutableStateOf(initialSession) }
    var dash by remember { mutableStateOf(initialDashboard) }
    var selectedMonth by remember { mutableStateOf(YearMonth.now(kstZone).toString()) }
    var currentTab by remember { mutableStateOf("home") }
    var refreshing by remember { mutableStateOf(false) }

    var calFilter by remember { mutableStateOf("전체") }
    var calTypeFilter by remember { mutableStateOf("전체") }
    var hideTransfers by remember { mutableStateOf(true) }
    var calSearch by remember { mutableStateOf("") }
    var selectedDay by remember { mutableStateOf("") }

    var editingTx by remember { mutableStateOf<TxItem?>(null) }
    var quickActionTx by remember { mutableStateOf<TxItem?>(null) }
    var showNewTx by remember { mutableStateOf(false) }
    var prefillTx by remember { mutableStateOf<TxItem?>(null) }
    var editingSavings by remember { mutableStateOf<SavingsAccount?>(null) }
    var showNewSavings by remember { mutableStateOf(false) }
    var editingHolding by remember { mutableStateOf<PortfolioHolding?>(null) }
    var showNewHolding by remember { mutableStateOf(false) }
    var defaultHoldingAccId by remember { mutableStateOf("") }
    var defaultDividendAccId by remember { mutableStateOf("") }
    var screenshotAccount by remember { mutableStateOf<SavingsAccount?>(null) }
    var showNewDividend by remember { mutableStateOf(false) }
    var showInvNotifs by remember { mutableStateOf(false) }
    var jointIncludePlanned by remember { mutableStateOf(false) }
    var fixedOwnerFilter by remember { mutableStateOf("ALL") }
    var quotesRefreshing by remember { mutableStateOf(false) }
    var benchmarks by remember { mutableStateOf(initialDashboard?.benchmarks ?: MarketBenchmarks.default()) }
    var lastBenchSyncMs by remember { mutableLongStateOf(0L) }
    var showBudgetModal by remember { mutableStateOf(false) }
    var showSavingGoalModal by remember { mutableStateOf(false) }
    var showTriageModal by remember { mutableStateOf(false) }
    var editingFixed by remember { mutableStateOf<FixedExpense?>(null) }
    var showNewFixed by remember { mutableStateOf(false) }
    var showSettingsModal by remember { mutableStateOf(false) }
    var settingsInitialTab by remember { mutableStateOf("pm") }
    var editingPm by remember { mutableStateOf<PaymentMethod?>(null) }
    var showNewPm by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<CategoryRule?>(null) }
    var showNewRule by remember { mutableStateOf(false) }

    var pendingUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }
    var updateDownloading by remember { mutableStateOf(false) }
    var updateDlBytes by remember { mutableLongStateOf(0L) }
    var updateTotalBytes by remember { mutableLongStateOf(0L) }
    var updateNeedsPerm by remember { mutableStateOf(false) }
    var updateError by remember { mutableStateOf("") }
    var showWhatsNew by remember { mutableStateOf(false) }
    var whatsNewNotes by remember { mutableStateOf(BuildConfig.RELEASE_NOTES) }

    var notifAccessGranted by remember { mutableStateOf(BankNotificationService.isPermissionGranted(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notifAccessGranted = BankNotificationService.isPermissionGranted(context)
                if (updateNeedsPerm && AppUpdater.canInstallPackages(context)) {
                    updateNeedsPerm = false
                    downloadedApk?.takeIf { it.exists() }?.let { apk ->
                        runCatching { AppUpdater.installApk(context, apk) }
                            .onFailure { updateError = it.message ?: "설치 화면 실행 실패" }
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    fun toast(msg: String) {
        scope.launch {
            snackbarHost.currentSnackbarData?.dismiss()
            snackbarHost.showSnackbar(msg, duration = SnackbarDuration.Short)
        }
    }

    var lastQuoteSyncMs by remember { mutableLongStateOf(0L) }
    var refreshSeq by remember { mutableStateOf(0) }
    var lastQueueFlushMs by remember { mutableLongStateOf(0L) }

    fun refreshData(month: String = selectedMonth) {
        if (session == null) return
        val mySeq = ++refreshSeq
        refreshing = true
        scope.launch {
            try {
                val nowFlush = System.currentTimeMillis()
                if (nowFlush - lastQueueFlushMs > 15_000L) {
                    lastQueueFlushMs = nowFlush
                    runCatching { client.flushPendingNotifQueue() }
                }
                val res = client.fetchDashboard(month).copy(benchmarks = benchmarks)
                if (mySeq != refreshSeq || session == null) return@launch
                dash = res
                selectedMonth = res.selectedMonth
                val nowMs = System.currentTimeMillis()
                if (nowMs - lastBenchSyncMs > 6 * 60 * 60 * 1000L) {
                    lastBenchSyncMs = nowMs
                    scope.launch {
                        val bm = client.fetchBenchmarks(force = false)
                        if (bm != null && session != null) {
                            benchmarks = bm
                            dash = dash?.copy(benchmarks = bm)
                        }
                    }
                }
                if (res.holdings.isNotEmpty() && !quotesRefreshing && (nowMs - lastQuoteSyncMs > 5 * 60 * 1000L)) {
                    lastQuoteSyncMs = nowMs
                    quotesRefreshing = true
                    scope.launch {
                        runCatching {
                            client.refreshPortfolioQuotes(res.holdings, res.savings, res.dividends, force = false)
                            if (mySeq == refreshSeq && session != null) {
                                val updated = client.fetchDashboard(selectedMonth).copy(benchmarks = benchmarks)
                                if (mySeq == refreshSeq && session != null) dash = updated
                            }
                        }
                        quotesRefreshing = false
                    }
                }
            } catch (e: Exception) {
                if (mySeq != refreshSeq) return@launch
                if (e.message?.contains("UNAUTHORIZED") == true) {
                    cache.clearAll()
                    session = null
                    dash = null
                    toast("접속 토큰을 다시 확인해 주세요")
                } else if (dash == null) {
                    toast(e.message ?: "데이터 불러오기 실패")
                }
            } finally {
                if (mySeq == refreshSeq) refreshing = false
            }
        }
    }

    LaunchedEffect(Unit) {
        val lastSeen = cache.getLastSeenVersionCode()
        if (lastSeen == 0) {
            cache.setLastSeenVersionCode(BuildConfig.VERSION_CODE)
        } else if (lastSeen < BuildConfig.VERSION_CODE) {
            whatsNewNotes = BuildConfig.RELEASE_NOTES
            showWhatsNew = true
            cache.setLastSeenVersionCode(BuildConfig.VERSION_CODE)
        }
        val info = AppUpdater.checkForUpdate()
        if (info != null) {
            pendingUpdate = info
            updateNeedsPerm = !AppUpdater.canInstallPackages(context)
            updateError = ""
        }
    }

    var deepLinkTriedId by remember { mutableStateOf("") }
    LaunchedEffect(deepLinkTxId, dash?.monthTx?.size) {
        if (deepLinkTxId.isBlank() || session == null) return@LaunchedEffect
        val cur = dash
        val found = cur?.unconfirmedTx?.firstOrNull { it.id == deepLinkTxId }
            ?: cur?.monthTx?.firstOrNull { it.id == deepLinkTxId }
        if (found != null) {
            editingTx = found
            deepLinkTriedId = ""
            onConsumeDeepLink()
        } else if (deepLinkTriedId != deepLinkTxId && !refreshing) {
            deepLinkTriedId = deepLinkTxId
            refreshData(selectedMonth)
        } else if (deepLinkTriedId == deepLinkTxId && !refreshing) {
            toast("해당 거래를 찾을 수 없습니다")
            deepLinkTriedId = ""
            onConsumeDeepLink()
        }
    }

    LaunchedEffect(session?.role) {
        if (session != null) {
            refreshData(selectedMonth)
        }
    }

    if (session == null) {
        LoginScreen(
            onLogin = { token ->
                scope.launch {
                    try {
                        val s = client.signInWithToken(token)
                        val curYm = YearMonth.now(kstZone).toString()
                        val cached = cache.loadDashboard(s.role, curYm)
                        selectedMonth = curYm
                        dash = cached
                        session = s
                    } catch (e: Exception) {
                        toast(e.message ?: "로그인 실패")
                    }
                }
            },
            snackbarHost = snackbarHost
        )
        return
    }

    val curDash = dash
    val role = session!!.role
    val currentYmNow = YearMonth.now(kstZone).toString()
    val ymParts = selectedMonth.split("-")
    val monthTitle = "${ymParts.getOrNull(0) ?: "2026"}년 ${ymParts.getOrNull(1)?.toIntOrNull() ?: 12}월"

    var lastBackPressMs by remember { mutableLongStateOf(0L) }
    val hasOpenDialog = showNewTx || editingTx != null || quickActionTx != null || prefillTx != null || showNewSavings || editingSavings != null ||
        showNewHolding || editingHolding != null || screenshotAccount != null || showNewDividend || showInvNotifs ||
        showBudgetModal || showSavingGoalModal || showTriageModal || showNewFixed || editingFixed != null || showSettingsModal ||
        showNewPm || editingPm != null || showNewRule || editingRule != null || pendingUpdate != null
    BackHandler(enabled = !hasOpenDialog) {
        val now = System.currentTimeMillis()
        if (now - lastBackPressMs <= 2000L) {
            (context as? Activity)?.finish()
        } else {
            lastBackPressMs = now
            Toast.makeText(context, "한 번 더 누르면 앱이 종료됩니다", Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        containerColor = AppColors.Bg,
        snackbarHost = { SnackbarHost(snackbarHost) },
        topBar = {
            Surface(color = Color.White, shadowElevation = 1.dp) {
                Column(modifier = Modifier.statusBarsPadding()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(
                                color = AppColors.Bg, shape = CircleShape,
                                modifier = Modifier.size(30.dp).clickable {
                                    val prev = runCatching { YearMonth.parse(selectedMonth) }.getOrElse { YearMonth.now(kstZone) }.minusMonths(1).toString()
                                    selectedMonth = prev
                                    selectedDay = ""
                                    cache.loadDashboard(role, prev)?.let { dash = it }
                                    refreshData(prev)
                                }
                            ) { Box(contentAlignment = Alignment.Center) { Text("‹", fontWeight = FontWeight.Bold) } }

                            Text(monthTitle, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)

                            Surface(
                                color = AppColors.Bg, shape = CircleShape,
                                modifier = Modifier.size(30.dp).clickable {
                                    val next = runCatching { YearMonth.parse(selectedMonth) }.getOrElse { YearMonth.now(kstZone) }.plusMonths(1).toString()
                                    selectedMonth = next
                                    selectedDay = ""
                                    cache.loadDashboard(role, next)?.let { dash = it }
                                    refreshData(next)
                                }
                            ) { Box(contentAlignment = Alignment.Center) { Text("›", fontWeight = FontWeight.Bold) } }

                            if (selectedMonth != currentYmNow) {
                                Surface(
                                    color = AppColors.BlueSoft,
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.clickable {
                                        val curYm = YearMonth.now(kstZone).toString()
                                        selectedMonth = curYm
                                        selectedDay = ""
                                        cache.loadDashboard(role, curYm)?.let { dash = it }
                                        refreshData(curYm)
                                    }
                                ) {
                                    Text(
                                        "이번 달",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = AppColors.Blue,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(color = AppColors.Bg, shape = RoundedCornerShape(999.dp)) {
                                Text(
                                    LedgerConstants.displayRole(role),
                                    fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                            Surface(
                                color = if (notifAccessGranted) AppColors.GreenSoft else AppColors.RedSoft,
                                shape = CircleShape,
                                modifier = Modifier.size(32.dp).clickable {
                                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(if (notifAccessGranted) "🔔" else "🔕", fontSize = 14.sp)
                                }
                            }
                            Surface(
                                color = AppColors.Bg, shape = CircleShape,
                                modifier = Modifier.size(32.dp).clickable { refreshData() }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (refreshing) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = AppColors.Blue)
                                    else Text("↻", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            Surface(
                                color = AppColors.Bg, shape = CircleShape,
                                modifier = Modifier.size(32.dp).clickable {
                                    settingsInitialTab = "cats"
                                    showSettingsModal = true
                                }
                            ) {
                                Box(contentAlignment = Alignment.Center) { Text("⚙️", fontSize = 14.sp) }
                            }
                        }
                    }

                    if (!notifAccessGranted) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(AppColors.AmberSoft)
                                .clickable { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("🔔 알림 자동 수집을 켜려면 눌러서 알림 접근을 허용해 주세요", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF92400E))
                            Text("설정 ›", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = AppColors.Blue)
                        }
                    }
                }
            }
        },
        floatingActionButton = {
            if (currentTab == "home" || currentTab == "calendar") {
                FloatingActionButton(
                    onClick = { prefillTx = null; showNewTx = true },
                    containerColor = AppColors.Blue,
                    contentColor = Color.White,
                    shape = CircleShape
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "수동 입력")
                }
            }
        },
        bottomBar = {
            NavigationBar(containerColor = Color.White, tonalElevation = 0.dp) {
                val paidIds = curDash?.fixedLogs?.map { it.fixedId }?.toSet() ?: emptySet()
                val linkedIds = curDash?.monthTx?.filter { it.txType == "지출" && it.linkedFixedId.isNotEmpty() }?.map { it.linkedFixedId }?.toSet() ?: emptySet()
                val unpaidCount = curDash?.fixedExpenses?.count {
                    !Regex("^\\[(수입|이체|저축)\\]").containsMatchIn(it.name) &&
                        (it.owner == role || it.budgetType == "공동") &&
                        !paidIds.contains(it.id) &&
                        !linkedIds.contains(it.id)
                } ?: 0
                listOf(
                    Triple("home", "홈", Icons.Rounded.Home),
                    Triple("fixed", "고정지출", Icons.Rounded.Checklist),
                    Triple("calendar", "달력·내역", Icons.Rounded.CalendarMonth),
                    Triple("invest", "저축·투자", Icons.AutoMirrored.Rounded.TrendingUp)
                ).forEach { (tabId, title, icon) ->
                    NavigationBarItem(
                        selected = currentTab == tabId,
                        onClick = {
                            calSearch = ""
                            currentTab = tabId
                        },
                        icon = {
                            val invPendingCount = curDash?.pendingInvNotifs?.size ?: 0
                            if (tabId == "fixed" && unpaidCount > 0) {
                                BadgedBox(badge = { Badge(containerColor = AppColors.Amber) { Text("$unpaidCount") } }) { Icon(icon, title) }
                            } else if (tabId == "invest" && invPendingCount > 0) {
                                BadgedBox(badge = { Badge(containerColor = AppColors.Amber) { Text("$invPendingCount") } }) { Icon(icon, title) }
                            } else {
                                Icon(icon, title)
                            }
                        },
                        label = { Text(title, fontSize = 11.5.sp, fontWeight = if (currentTab == tabId) FontWeight.SemiBold else FontWeight.Medium) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AppColors.Blue,
                            selectedTextColor = AppColors.Blue,
                            unselectedIconColor = AppColors.Muted,
                            unselectedTextColor = AppColors.Muted,
                            indicatorColor = AppColors.BlueSoft
                        )
                    )
                }
            }
        }
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { refreshData() },
            modifier = Modifier.fillMaxSize().padding(padding)
        ) {
            if (curDash == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = AppColors.Blue)
                }
            } else {
                when (currentTab) {
                    "home" -> HomeTab(
                        d = curDash,
                        onCategoryClick = { cat ->
                            calFilter = "공동"
                            calTypeFilter = "지출"
                            selectedDay = ""
                            calSearch = cat
                            currentTab = "calendar"
                        },
                        onViewAllClick = { currentTab = "calendar" },
                        onTxClick = { editingTx = it },
                        onTxLongClick = { quickActionTx = it },
                        onEditBudgets = { showBudgetModal = true },
                        onAllowanceClick = { allowType ->
                            calFilter = allowType
                            calTypeFilter = "지출"
                            selectedDay = ""
                            calSearch = ""
                            currentTab = "calendar"
                        },
                        onOpenTriage = { showTriageModal = true },
                        onOpenInvNotifs = { showInvNotifs = true },
                        jointIncludePlanned = jointIncludePlanned,
                        onToggleJointIncludePlanned = { jointIncludePlanned = it },
                        onRegisterRecurring = { cand ->
                            dash = curDash.copy(recurringCandidates = curDash.recurringCandidates.filterNot { it.merchantKey == cand.merchantKey })
                            toast("'${cand.merchant}' 고정지출 등록 중...")
                            scope.launch {
                                try {
                                    val (_, alreadyExists, linkedTxId) = client.registerRecurringTransaction(
                                        name = cand.merchant,
                                        txType = cand.txType,
                                        budgetType = cand.budgetType,
                                        payDay = cand.typicalDay,
                                        amount = cand.avgAmount,
                                        paymentMethod = cand.paymentMethod,
                                        category = cand.category,
                                        matchKeyword = cand.merchant,
                                        sourceMonth = curDash.selectedMonth,
                                        sourceMerchantKey = cand.merchantKey
                                    )
                                    val msg = when {
                                        alreadyExists && linkedTxId.isNotEmpty() -> "'${cand.merchant}' 기존 고정지출에 이번 달 내역 연결 완료!"
                                        alreadyExists -> "'${cand.merchant}'은(는) 이미 등록된 고정지출입니다"
                                        linkedTxId.isNotEmpty() -> "'${cand.merchant}' 고정지출 등록 + 이번 달 내역 자동 연결 완료!"
                                        else -> "'${cand.merchant}' 고정지출 등록 완료!"
                                    }
                                    toast(msg)
                                    refreshData()
                                } catch (e: Exception) {
                                    toast(e.message ?: "등록 오류")
                                    refreshData()
                                }
                            }
                        },
                        onIgnoreRecurring = { key ->
                            val latest = dash ?: curDash
                            dash = latest.copy(recurringCandidates = latest.recurringCandidates.filterNot { it.merchantKey == key })
                            scope.launch { runCatching { client.ignoreRecurringCandidate(key) } }
                        }
                    )
                    "fixed" -> FixedTab(
                        d = curDash,
                        ownerFilter = fixedOwnerFilter,
                        onOwnerFilterChange = { fixedOwnerFilter = it },
                        onToggleFixed = { f, nextPaid ->
                            val latest = dash ?: curDash
                            val hasLinkedTx = latest.monthTx.any { it.txType == "지출" && it.linkedFixedId == f.id }
                            if (!nextPaid && hasLinkedTx) {
                                toast("연결된 실결제 거래에서 고정지출 연결을 해제해 주세요")
                            } else {
                                val nextLogs = if (nextPaid) {
                                    latest.fixedLogs.filterNot { it.fixedId == f.id } + FixedExpenseLog(f.id, latest.selectedMonth, "", "수동", "")
                                } else {
                                    latest.fixedLogs.filterNot { it.fixedId == f.id }
                                }
                                dash = latest.copy(fixedLogs = nextLogs)
                                scope.launch {
                                    try {
                                        client.toggleFixedExpenseForMonth(f.id, latest.selectedMonth, nextPaid)
                                        toast(if (nextPaid) "'${f.name}' 완료 체크!" else "'${f.name}' 예정으로 변경")
                                    } catch (e: Exception) {
                                        toast(e.message ?: "고정지출 상태 변경 실패")
                                    }
                                    refreshData()
                                }
                            }
                        },
                        onAddFixed = { showNewFixed = true },
                        onEditFixed = { editingFixed = it },
                        onRegisterRecurring = { cand ->
                            dash = curDash.copy(recurringCandidates = curDash.recurringCandidates.filterNot { it.merchantKey == cand.merchantKey })
                            scope.launch {
                                try {
                                    val (_, alreadyExists, linkedTxId) = client.registerRecurringTransaction(
                                        name = cand.merchant,
                                        txType = cand.txType,
                                        budgetType = cand.budgetType,
                                        payDay = cand.typicalDay,
                                        amount = cand.avgAmount,
                                        paymentMethod = cand.paymentMethod,
                                        category = cand.category,
                                        matchKeyword = cand.merchant,
                                        sourceMonth = curDash.selectedMonth,
                                        sourceMerchantKey = cand.merchantKey
                                    )
                                    val msg = when {
                                        alreadyExists && linkedTxId.isNotEmpty() -> "'${cand.merchant}' 기존 고정지출에 이번 달 내역 연결 완료!"
                                        alreadyExists -> "'${cand.merchant}'은(는) 이미 등록된 고정지출입니다"
                                        linkedTxId.isNotEmpty() -> "'${cand.merchant}' 고정지출 등록 + 이번 달 내역 자동 연결 완료!"
                                        else -> "'${cand.merchant}' 고정지출 등록 완료!"
                                    }
                                    toast(msg)
                                    refreshData()
                                } catch (e: Exception) {
                                    toast(e.message ?: "등록 오류")
                                    refreshData()
                                }
                            }
                        },
                        onIgnoreRecurring = { key ->
                            dash = curDash.copy(recurringCandidates = curDash.recurringCandidates.filterNot { it.merchantKey == key })
                            scope.launch { runCatching { client.ignoreRecurringCandidate(key) } }
                        }
                    )
                    "calendar" -> CalendarTab(
                        d = curDash,
                        calFilter = calFilter,
                        calTypeFilter = calTypeFilter,
                        hideTransfers = hideTransfers,
                        searchKw = calSearch,
                        selectedDay = selectedDay,
                        onFilterChange = { calFilter = it },
                        onTypeFilterChange = { calTypeFilter = it },
                        onToggleHideTransfers = { hideTransfers = !hideTransfers },
                        onSearchChange = { calSearch = it },
                        onDaySelect = { selectedDay = it },
                        onTxClick = { editingTx = it },
                        onTxLongClick = { quickActionTx = it }
                    )
                    "invest" -> InvestTab(
                        d = curDash,
                        onAddSavings = { showNewSavings = true },
                        onSavingsClick = { editingSavings = it },
                        onEditSavingGoal = { showSavingGoalModal = true },
                        onAddHolding = { accId -> defaultHoldingAccId = accId; showNewHolding = true },
                        onHoldingClick = { editingHolding = it },
                        onOpenScreenshot = { acc -> screenshotAccount = acc },
                        onAddDividend = { accId -> defaultDividendAccId = accId; showNewDividend = true },
                        onDeleteDividend = { dv ->
                            scope.launch {
                                try {
                                    client.deleteDividendLog(dv.id)
                                    toast("배당 기록을 삭제했습니다")
                                    refreshData()
                                } catch (e: Exception) {
                                    toast(e.message ?: "삭제 오류")
                                }
                            }
                        },
                        quotesRefreshing = quotesRefreshing,
                        onRefreshQuotes = {
                            quotesRefreshing = true
                            scope.launch {
                                try {
                                    val msg = client.refreshPortfolioQuotes(curDash.holdings, curDash.savings, curDash.dividends, force = true)
                                    val bm = client.fetchBenchmarks(force = true)
                                    if (bm != null) {
                                        benchmarks = bm
                                        lastBenchSyncMs = System.currentTimeMillis()
                                    }
                                    toast(msg)
                                    refreshData()
                                } catch (e: Exception) {
                                    toast(e.message ?: "시세 갱신 오류")
                                } finally {
                                    quotesRefreshing = false
                                }
                            }
                        },
                        onRefreshBenchmarks = {
                            scope.launch {
                                val bm = client.fetchBenchmarks(force = true)
                                if (bm != null) {
                                    benchmarks = bm
                                    lastBenchSyncMs = System.currentTimeMillis()
                                    dash = dash?.copy(benchmarks = bm)
                                    toast("실시간 시장 기준 데이터를 갱신했습니다")
                                } else {
                                    toast("시장 기준 데이터를 불러오지 못했습니다")
                                }
                            }
                        },
                        onOpenInvNotifs = { showInvNotifs = true }
                    )
                }
            }
        }
    }

    if (showNewTx || editingTx != null || prefillTx != null) {
        val target = editingTx
        val initialTx = target ?: prefillTx
        TxEditDialog(
            initial = initialTx,
            activeRole = role,
            fixedExpenses = curDash?.fixedExpenses ?: emptyList(),
            paymentMethods = curDash?.paymentMethods ?: emptyList(),
            savingsAccounts = curDash?.savings ?: emptyList(),
            customCategories = curDash?.customCategories ?: emptyList(),
            onAddCustomCategory = { ct, cn, ci ->
                scope.launch {
                    try {
                        client.addCustomCategory(ct, cn, ci)
                        toast("'$cn' 카테고리를 추가했습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "카테고리 추가 오류")
                    }
                }
            },
            onAddSavingsAccount = { showNewSavings = true },
            onDismiss = { showNewTx = false; editingTx = null; prefillTx = null },
            onSave = { isEdit, map, amt ->
                val actualEdit = isEdit && target != null
                showNewTx = false; editingTx = null; prefillTx = null
                scope.launch {
                    try {
                        if (actualEdit) {
                            val newDate = map["date_str"].toString()
                            val learnAlias = map["learn_alias"] == true
                            val origMerchant = map["orig_merchant"]?.toString().orEmpty()
                            val patch = map
                                .filterKeys { it != "date_str" && it != "learn_alias" && it != "orig_merchant" }
                                .mapValues { (_, v) -> v ?: org.json.JSONObject.NULL }
                                .toMutableMap()
                            if (newDate != target.dateStr && Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(newDate)) {
                                patch["occurred_at"] = "${newDate}T${target.timeStr}:00+09:00"
                                patch["month"] = newDate.substring(0, 7)
                            }
                            client.updateTransaction(target.id, patch)
                            val linkedFid = map["linked_fixed_id"]?.toString().orEmpty()
                            val autoRule = if (linkedFid.isNotBlank() && linkedFid != target.linkedFixedId) {
                                runCatching {
                                    client.ensureFixedMatchKeywordIfEmpty(
                                        linkedFid,
                                        map["merchant"]?.toString().orEmpty(),
                                        kotlin.math.abs(amt)
                                    )
                                }.getOrNull()
                            } else null
                            if (learnAlias && origMerchant.isNotBlank()) {
                                val nextTxType = map["tx_type"]?.toString().orEmpty()
                                runCatching {
                                    client.upsertMerchantAliasRule(
                                        keywordRaw = origMerchant,
                                        displayName = map["merchant"]?.toString().orEmpty(),
                                        txType = nextTxType,
                                        category = map["category"]?.toString().orEmpty(),
                                        budgetOverride = if (nextTxType == "이체") "공동" else map["budget_type"]?.toString().orEmpty()
                                    )
                                }
                                toast("수정 + 앞으로 자동 정리 규칙 저장 완료!")
                            } else if (autoRule != null) {
                                toast("수정 + 다음 달 자동매칭($autoRule) 등록!")
                            } else {
                                toast("수정되었습니다")
                            }
                        } else {
                            client.addTransaction(
                                dateStr = map["date_str"].toString(),
                                budgetType = map["budget_type"].toString(),
                                txType = map["tx_type"].toString(),
                                paymentMethod = map["payment_method"].toString(),
                                merchant = map["merchant"].toString(),
                                amount = amt,
                                category = map["category"].toString(),
                                memo = map["memo"].toString(),
                                confirmStatus = map["confirm_status"].toString(),
                                linkedFixedId = map["linked_fixed_id"]?.toString().orEmpty(),
                                linkedSavingsId = map["linked_savings_id"]?.toString().orEmpty()
                            )
                            toast("추가되었습니다")
                        }
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "저장 오류")
                    }
                }
            },
            onDelete = { id ->
                showNewTx = false; editingTx = null
                scope.launch {
                    try {
                        client.deleteTransaction(id)
                        toast("삭제되었습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "삭제 오류")
                    }
                }
            },
            onRegisterRecurring = { name, tt, bt, amt, pm, cat, dateStr, memo, origMerchant ->
                val targetTx = target
                showNewTx = false; editingTx = null; prefillTx = null
                scope.launch {
                    try {
                        val payDay = dateStr.split("-").getOrNull(2)?.toIntOrNull() ?: java.time.LocalDate.now(kstZone).dayOfMonth
                        val resolvedCat = if (tt == "지출" && (cat.isBlank() || cat == "미분류" || cat == "고정지출")) {
                            LedgerConstants.inferFixedCategory(name, origMerchant)
                        } else cat
                        val (fixedId, alreadyExists, _) = client.registerRecurringTransaction(
                            name = name,
                            txType = tt,
                            budgetType = bt,
                            payDay = payDay,
                            amount = amt,
                            paymentMethod = pm,
                            category = resolvedCat,
                            matchKeyword = origMerchant.ifBlank { name },
                            sourceTxId = targetTx?.id,
                            sourceMonth = dateStr.take(7)
                        )
                        if (targetTx != null) {
                            val nextAmount = if (tt == "지출" && targetTx.amount < 0L) -kotlin.math.abs(amt) else kotlin.math.abs(amt)
                            val patch = mutableMapOf<String, Any>(
                                "merchant" to name,
                                "tx_type" to tt,
                                "budget_type" to bt,
                                "amount" to nextAmount,
                                "payment_method" to pm,
                                "category" to resolvedCat,
                                "memo" to memo,
                                "confirm_status" to "완료",
                                "linked_fixed_id" to if (tt == "지출") fixedId else org.json.JSONObject.NULL
                            )
                            if (dateStr != targetTx.dateStr && Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(dateStr)) {
                                patch["occurred_at"] = "${dateStr}T${targetTx.timeStr}:00+09:00"
                                patch["month"] = dateStr.substring(0, 7)
                            }
                            client.updateTransaction(targetTx.id, patch)
                            toast(if (alreadyExists) "'$name' 기존 고정지출에 이 내역 연결 완료!" else "'$name' 정기 거래 등록 및 이 내역 자동 연결 완료!")
                        } else {
                            toast(if (alreadyExists) "'$name'은(는) 이미 등록된 고정지출입니다" else "'$name' 정기 거래 등록 완료!")
                        }
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "정기 등록 오류")
                    }
                }
            },
            onExcludeKeyword = { tx, kwInput ->
                showNewTx = false; editingTx = null
                val kw = kwInput.trim().ifEmpty { tx.merchant.trim().ifEmpty { tx.paymentMethod } }
                scope.launch {
                    try {
                        client.addExcludedKeyword(kw, "거래창에서 자동 제외 등록")
                        client.deleteTransaction(tx.id)
                        toast("'$kw' 제외 규칙 등록 및 해당 내역 삭제 완료!")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "제외 등록 오류")
                    }
                }
            }
        )
    }

    if (quickActionTx != null) {
        val tx = quickActionTx!!
        TxQuickActionDialog(
            tx = tx,
            activeRole = role,
            onDismiss = { quickActionTx = null },
            onEdit = {
                quickActionTx = null
                editingTx = tx
            },
            onDuplicate = {
                quickActionTx = null
                val today = java.time.LocalDate.now(kstZone).toString()
                prefillTx = tx.copy(
                    id = "",
                    dateStr = today,
                    month = today.substring(0, 7),
                    confirmStatus = "완료"
                )
            },
            onRegisterRecurring = {
                quickActionTx = null
                scope.launch {
                    try {
                        val resolvedCat = if (tx.txType == "지출" && (tx.category.isBlank() || tx.category == "미분류" || tx.category == "고정지출")) {
                            LedgerConstants.inferFixedCategory(tx.merchant, tx.merchant)
                        } else tx.category
                        val (fixedId, alreadyExists, _) = client.registerRecurringTransaction(
                            name = tx.merchant.ifBlank { "정기 거래" },
                            txType = tx.txType,
                            budgetType = tx.budgetType,
                            payDay = tx.dateStr.split("-").getOrNull(2)?.toIntOrNull() ?: java.time.LocalDate.now(kstZone).dayOfMonth,
                            amount = kotlin.math.abs(tx.amount),
                            paymentMethod = tx.paymentMethod.ifBlank { "계좌" },
                            category = resolvedCat,
                            matchKeyword = tx.merchant,
                            sourceTxId = tx.id,
                            sourceMonth = tx.month
                        )
                        val patch = mutableMapOf<String, Any>(
                            "confirm_status" to "완료",
                            "category" to resolvedCat,
                            "linked_fixed_id" to if (tx.txType == "지출") fixedId else org.json.JSONObject.NULL
                        )
                        client.updateTransaction(tx.id, patch)
                        toast(if (alreadyExists) "'${tx.merchant}' 기존 고정지출에 이 내역 연결 완료!" else "'${tx.merchant}' 고정지출 등록 및 이 내역 자동 연결 완료!")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "정기 등록 오류")
                    }
                }
            },
            onExclude = {
                quickActionTx = null
                val kw = tx.merchant.trim().ifEmpty { tx.paymentMethod }
                scope.launch {
                    try {
                        client.addExcludedKeyword(kw, "길게 눌러 제외 등록")
                        client.deleteTransaction(tx.id)
                        toast("'$kw' 제외 규칙 등록 및 삭제 완료!")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "제외 오류")
                    }
                }
            },
            onDelete = {
                quickActionTx = null
                scope.launch {
                    try {
                        client.deleteTransaction(tx.id)
                        toast("삭제되었습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "삭제 오류")
                    }
                }
            }
        )
    }

    if (showTriageModal && curDash != null) {
        UnconfirmedTriageDialog(
            items = curDash.unconfirmedTx,
            activeRole = role,
            customCategories = curDash.customCategories,
            savingsAccounts = curDash.savings,
            onDismiss = { showTriageModal = false },
            onPatch = { id, patch, msg ->
                val cleanPatch = patch.mapValues { (_, v) -> v ?: org.json.JSONObject.NULL }
                toast(msg)
                scope.launch {
                    try {
                        client.updateTransaction(id, cleanPatch)
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "수정 오류")
                    }
                }
            },
            onPatchAndLearn = { tx, patch, msg, learn ->
                val cleanPatch = patch.mapValues { (_, v) -> v ?: org.json.JSONObject.NULL }
                scope.launch {
                    try {
                        client.updateTransaction(tx.id, cleanPatch)
                        val learned = if (learn && tx.merchant.trim().length >= 2 && !com.coupleledger.app.parser.NotificationParser.isOpaquePgMerchant(tx.merchant)) {
                            runCatching {
                                client.upsertMerchantAliasRule(
                                    keywordRaw = tx.merchant,
                                    displayName = "",
                                    txType = patch["tx_type"]?.toString() ?: tx.txType,
                                    category = patch["category"]?.toString() ?: tx.category,
                                    budgetOverride = if (patch["budget_type"]?.toString() == "공동") "공동" else ""
                                )
                                true
                            }.getOrDefault(false)
                        } else false
                        toast(if (learned) "$msg · 다음부터 자동 분류!" else msg)
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "수정 오류")
                    }
                }
            },
            onDelete = { tx ->
                scope.launch {
                    try {
                        client.deleteTransaction(tx.id)
                        toast("삭제했습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "삭제 오류")
                    }
                }
            },
            onEditClick = { tx ->
                showTriageModal = false
                editingTx = tx
            }
        )
    }

    if (showSavingGoalModal && curDash != null) {
        val curGoal = curDash.monthBudgets
            .firstOrNull { it.budgetType == "공동" && it.category == LedgerConstants.MONTHLY_SAVING_GOAL_CAT }
            ?.target ?: 0L
        MonthlySavingGoalDialog(
            month = curDash.selectedMonth,
            currentGoal = curGoal,
            onDismiss = { showSavingGoalModal = false },
            onSave = { nextGoal ->
                showSavingGoalModal = false
                scope.launch {
                    try {
                        client.saveMonthlyBudgets(
                            curDash.selectedMonth,
                            listOf(Triple("공동", LedgerConstants.MONTHLY_SAVING_GOAL_CAT, nextGoal))
                        )
                        toast(if (nextGoal > 0L) "이번 달 저축 목표를 저장했습니다" else "저축 목표를 해제했습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "목표 저장 오류")
                    }
                }
            }
        )
    }

    if (showBudgetModal && curDash != null) {
        MonthlyBudgetDialog(
            month = curDash.selectedMonth,
            currentBudgets = curDash.monthBudgets,
            customCategories = curDash.customCategories,
            onDismiss = { showBudgetModal = false },
            onCopyPrevMonth = { applyMap ->
                scope.launch {
                    try {
                        val prevYm = YearMonth.parse(curDash.selectedMonth).minusMonths(1).toString()
                        val prevList = client.fetchMonthBudgets(prevYm)
                        if (prevList.isEmpty()) {
                            toast("${prevYm}에 저장된 목표 예산이 없습니다")
                        } else {
                            applyMap(prevList.associate { "${it.budgetType}|${it.category}" to it.target })
                            toast("${prevYm} 목표 예산을 불러왔습니다")
                        }
                    } catch (e: Exception) {
                        toast(e.message ?: "전월 예산 불러오기 오류")
                    }
                }
            },
            onSave = { entries ->
                showBudgetModal = false
                scope.launch {
                    try {
                        client.saveMonthlyBudgets(curDash.selectedMonth, entries)
                        toast("목표 예산이 저장되었습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "예산 저장 오류")
                    }
                }
            }
        )
    }

    if ((showNewHolding || editingHolding != null) && curDash != null) {
        HoldingEditDialog(
            initial = editingHolding,
            defaultAccountId = defaultHoldingAccId,
            accounts = curDash.savings,
            activeRole = role,
            usdKrwRate = curDash.usdKrwRate,
            onLookupQuote = { tk, mk -> client.lookupTickerQuote(tk, mk) },
            onSearchTicker = { q, mk -> client.searchTicker(q, mk) },
            onDismiss = { showNewHolding = false; editingHolding = null; defaultHoldingAccId = "" },
            onSave = { item, isNew ->
                showNewHolding = false; editingHolding = null; defaultHoldingAccId = ""
                scope.launch {
                    try {
                        client.saveHolding(item, isNew)
                        toast(if (isNew) "종목을 추가했습니다" else "종목을 수정했습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "종목 저장 오류")
                    }
                }
            },
            onDelete = { id ->
                showNewHolding = false; editingHolding = null
                scope.launch {
                    try {
                        client.deleteHolding(id)
                        toast("종목을 삭제했습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "종목 삭제 오류")
                    }
                }
            }
        )
    }

    if (screenshotAccount != null && curDash != null) {
        val acc = screenshotAccount!!
        ScreenshotImportDialog(
            account = acc,
            onAnalyze = { b64, mime -> client.parsePortfolioScreenshot(b64, mime) },
            onCommit = { drafts, cashBal, cashBalUsd, brk, mask ->
                screenshotAccount = null
                scope.launch {
                    try {
                        val (added, updated) = client.bulkImportHoldings(acc.id, drafts, curDash.holdings, acc, cashBal, cashBalUsd, brk, mask)
                        toast("일괄 반영 완료! (신규 ${added} · 갱신 ${updated})")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "반영 오류")
                    }
                }
            },
            onDismiss = { screenshotAccount = null }
        )
    }

    if (showNewDividend && curDash != null) {
        DividendEditDialog(
            defaultAccountId = defaultDividendAccId,
            accounts = curDash.savings,
            holdings = curDash.holdings,
            activeRole = role,
            usdKrwRate = curDash.usdKrwRate,
            onDismiss = { showNewDividend = false; defaultDividendAccId = "" },
            onSave = { dv ->
                showNewDividend = false; defaultDividendAccId = ""
                scope.launch {
                    try {
                        client.addDividendLog(dv)
                        toast("배당 기록을 저장했습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "배당 저장 오류")
                    }
                }
            }
        )
    }

    if (showInvNotifs && curDash != null) {
        InvNotifReviewDialog(
            items = curDash.pendingInvNotifs,
            accounts = curDash.savings,
            holdings = curDash.holdings,
            activeRole = role,
            usdKrwRate = curDash.usdKrwRate,
            onDismiss = { showInvNotifs = false },
            onApply = { notif, accId, holdId, qty, price, amt, overrideTk, syncCash ->
                scope.launch {
                    try {
                        client.applyInvestmentNotification(
                            notif = notif,
                            accountId = accId,
                            holdingId = holdId,
                            existingHoldings = curDash.holdings,
                            qty = qty,
                            unitPrice = price,
                            amountNative = amt,
                            fxRate = curDash.usdKrwRate,
                            overrideTicker = overrideTk,
                            syncCash = syncCash
                        )
                        toast("'${notif.tickerOrName}' ${notif.eventType} 반영 완료!")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "반영 오류")
                    }
                }
            },
            onIgnore = { id ->
                scope.launch {
                    try {
                        client.ignoreInvestmentNotification(id)
                        toast("알림을 무시 처리했습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "처리 오류")
                    }
                }
            }
        )
    }

    if (showNewFixed || editingFixed != null) {
        val target = editingFixed
        FixedExpenseEditDialog(
            initial = target,
            paymentMethods = curDash?.paymentMethods ?: emptyList(),
            onDismiss = { showNewFixed = false; editingFixed = null },
            onSave = { item, isNew ->
                showNewFixed = false; editingFixed = null
                scope.launch {
                    try {
                        client.saveFixedExpense(item, isNew)
                        toast(if (isNew) "고정지출을 추가했습니다" else "고정지출을 수정했습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "고정지출 저장 오류")
                    }
                }
            },
            onDelete = { id ->
                showNewFixed = false; editingFixed = null
                scope.launch {
                    try {
                        client.deleteFixedExpense(id)
                        toast("고정지출을 삭제했습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "고정지출 삭제 오류")
                    }
                }
            }
        )
    }

    if (showSettingsModal && curDash != null) {
        SettingsManageDialog(
            paymentMethods = curDash.paymentMethods,
            categoryRules = curDash.categoryRules,
            excludedKeywords = curDash.excludedKeywords,
            rawNotifLogs = curDash.rawNotifLogs,
            customCategories = curDash.customCategories,
            activeRole = role,
            initialTab = settingsInitialTab,
            onDismiss = { showSettingsModal = false },
            onAddPaymentMethod = { showNewPm = true },
            onEditPaymentMethod = { editingPm = it },
            onAddCategoryRule = { showNewRule = true },
            onEditCategoryRule = { editingRule = it },
            onAddExcluded = { kw, note ->
                scope.launch {
                    try {
                        client.addExcludedKeyword(kw, note)
                        toast("'$kw' 제외 규칙에 추가했습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "추가 오류")
                    }
                }
            },
            onDeleteExcluded = { kw ->
                scope.launch {
                    try {
                        client.removeExcludedKeyword(kw)
                        toast("'$kw' 제외 규칙을 삭제했습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "삭제 오류")
                    }
                }
            },
            onAddCustomCategory = { ct, cn, ci ->
                scope.launch {
                    try {
                        client.addCustomCategory(ct, cn, ci)
                        toast("'$cn' 카테고리를 추가했습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "카테고리 추가 오류")
                    }
                }
            },
            onDeleteCustomCategory = { id ->
                scope.launch {
                    try {
                        client.deleteCustomCategory(id)
                        toast("카테고리를 삭제했습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "카테고리 삭제 오류")
                    }
                }
            },
            onCreateTxFromLog = { log ->
                showSettingsModal = false
                val today = java.time.LocalDate.now().toString()
                prefillTx = TxItem(
                    id = "",
                    occurredAtMs = 0L,
                    dateStr = today,
                    timeStr = "12:00",
                    month = today.substring(0, 7),
                    user = role,
                    budgetType = "공동",
                    txType = "지출",
                    paymentMethod = com.coupleledger.app.parser.NotificationParser.normalizeAppDisplayName(log.appPkg),
                    merchant = log.title.ifBlank { log.body.take(20) },
                    amount = 0L,
                    category = "장보기·생필품",
                    memo = log.body.take(80),
                    confirmStatus = "완료"
                )
            },
            onCheckUpdate = {
                showSettingsModal = false
                toast("최신 버전 확인 중...")
                scope.launch {
                    val info = AppUpdater.checkForUpdate()
                    if (info != null) {
                        pendingUpdate = info
                        updateNeedsPerm = !AppUpdater.canInstallPackages(context)
                        updateError = ""
                    } else {
                        toast("현재 최신 버전(v${BuildConfig.VERSION_NAME})입니다")
                    }
                }
            },
            onShowWhatsNew = {
                showSettingsModal = false
                whatsNewNotes = BuildConfig.RELEASE_NOTES
                showWhatsNew = true
            },
            onLogout = {
                showSettingsModal = false
                cache.clearAll()
                session = null
                dash = null
            }
        )
    }

    if (showNewPm || editingPm != null) {
        val target = editingPm
        PaymentMethodEditDialog(
            initial = target,
            onDismiss = { showNewPm = false; editingPm = null },
            onSave = { item, isNew ->
                showNewPm = false; editingPm = null
                scope.launch {
                    try {
                        client.savePaymentMethod(item, isNew)
                        toast(if (isNew) "결제수단을 추가했습니다" else "결제수단을 수정했습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "결제수단 저장 오류")
                    }
                }
            },
            onDelete = { id ->
                showNewPm = false; editingPm = null
                scope.launch {
                    try {
                        client.deletePaymentMethod(id)
                        toast("결제수단을 삭제했습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "결제수단 삭제 오류")
                    }
                }
            }
        )
    }

    if (pendingUpdate != null) {
        val info = pendingUpdate!!
        AppUpdateDialog(
            info = info,
            isDownloading = updateDownloading,
            downloadedBytes = updateDlBytes,
            totalBytes = updateTotalBytes,
            needsPermission = updateNeedsPerm,
            errorMsg = updateError,
            onDismiss = {
                pendingUpdate = null
                updateError = ""
            },
            onOpenPermission = {
                AppUpdater.openInstallPermissionSettings(context)
            },
            onStartUpdate = {
                if (!AppUpdater.canInstallPackages(context)) {
                    updateNeedsPerm = true
                    return@AppUpdateDialog
                }
                updateDownloading = true
                updateDlBytes = 0L
                updateTotalBytes = 0L
                updateError = ""
                scope.launch {
                    try {
                        val apk = AppUpdater.downloadApk(context, info.apkUrl, expectedSha256 = info.sha256) { dl, tot ->
                            updateDlBytes = dl
                            updateTotalBytes = tot
                        }
                        downloadedApk = apk
                        updateDownloading = false
                        AppUpdater.installApk(context, apk)
                    } catch (e: Exception) {
                        updateDownloading = false
                        updateError = e.message ?: "업데이트 다운로드 실패"
                    }
                }
            }
        )
    }

    if (showWhatsNew) {
        WhatsNewDialog(
            versionName = BuildConfig.VERSION_NAME,
            notes = whatsNewNotes,
            onDismiss = { showWhatsNew = false }
        )
    }

    if (showNewRule || editingRule != null) {
        val target = editingRule
        CategoryRuleEditDialog(
            initial = target,
            customCategories = curDash?.customCategories ?: emptyList(),
            onDismiss = { showNewRule = false; editingRule = null },
            onSave = { item, isNew ->
                showNewRule = false; editingRule = null
                scope.launch {
                    try {
                        client.saveCategoryRule(item, isNew)
                        toast(if (isNew) "분류규칙을 추가했습니다" else "분류규칙을 수정했습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "분류규칙 저장 오류")
                    }
                }
            },
            onDelete = { id ->
                showNewRule = false; editingRule = null
                scope.launch {
                    try {
                        client.deleteCategoryRule(id)
                        toast("분류규칙을 삭제했습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "분류규칙 삭제 오류")
                    }
                }
            }
        )
    }

    if (showNewSavings || editingSavings != null) {
        val target = editingSavings
        val hasHoldings = target != null && (curDash?.holdings?.any { it.accountId == target.id } == true)
        val computedVal = if (target != null && curDash != null) LedgerConstants.effectiveAccountValue(target, curDash.holdings, curDash.usdKrwRate) else 0L
        SavingsEditDialog(
            initial = target,
            activeRole = role,
            hasHoldings = hasHoldings,
            computedTotalValue = computedVal,
            onAnalyzeScreenshot = { b64, mime -> client.parsePortfolioScreenshot(b64, mime) },
            onDismiss = { showNewSavings = false; editingSavings = null },
            onSave = { item, isNew ->
                showNewSavings = false; editingSavings = null
                scope.launch {
                    try {
                        client.saveSavingsAccount(item, isNew)
                        toast("계좌가 저장되었습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "저장 오류")
                    }
                }
            },
            onSaveWithHoldings = { item, drafts ->
                val badKr = drafts.firstOrNull { it.checked && it.market == "KR" && !LedgerConstants.isValidKrTicker(it.ticker) }
                if (badKr != null) {
                    toast("'${badKr.name}'의 6자리 KRX 코드가 확인되지 않았습니다.")
                    return@SavingsEditDialog
                }
                val newId = "SV_${java.util.UUID.randomUUID().toString().take(6)}"
                val withId = item.copy(id = newId)
                showNewSavings = false; editingSavings = null
                scope.launch {
                    try {
                        client.saveSavingsAccount(withId, isNew = true)
                        val (added, _) = client.bulkImportHoldings(
                            newId, drafts, emptyList(), withId, null, null, "", ""
                        )
                        toast("계좌 + 종목 ${added}건 저장 완료!")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "저장 오류")
                    }
                }
            },
            onSaveAndAddHolding = { item ->
                val newId = "SV_${java.util.UUID.randomUUID().toString().take(6)}"
                val withId = item.copy(id = newId)
                showNewSavings = false; editingSavings = null
                scope.launch {
                    try {
                        client.saveSavingsAccount(withId, isNew = true)
                        toast("계좌가 추가되었습니다. 종목을 등록해 주세요!")
                        refreshData()
                        defaultHoldingAccId = newId
                        showNewHolding = true
                    } catch (e: Exception) {
                        toast(e.message ?: "저장 오류")
                    }
                }
            },
            onDelete = { id ->
                showNewSavings = false; editingSavings = null
                scope.launch {
                    try {
                        client.deleteSavingsAccount(id)
                        toast("삭제되었습니다")
                        refreshData()
                    } catch (e: Exception) {
                        toast(e.message ?: "삭제 오류")
                    }
                }
            }
        )
    }
}

@Composable
private fun LoginScreen(
    onLogin: (String) -> Unit,
    snackbarHost: SnackbarHostState
) {
    var tokenInput by remember { mutableStateOf("") }
    Scaffold(
        containerColor = AppColors.Bg,
        snackbarHost = { SnackbarHost(snackbarHost) }
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(padding).padding(20.dp),
            contentAlignment = Alignment.Center
        ) {
            TossCard(contentPadding = PaddingValues(24.dp)) {
                Text("💰 우리집 자동 가계부", fontSize = 23.sp, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.height(6.dp))
                Text("부부 개인 전용 토큰으로 한 번만 로그인하면 실시간 알림 자동 기록과 고속 대시보드가 시작됩니다.", fontSize = 13.sp, color = AppColors.Sub)
                Spacer(Modifier.height(18.dp))
                OutlinedTextField(
                    value = tokenInput,
                    onValueChange = { tokenInput = it },
                    label = { Text("전용 접속 토큰") },
                    placeholder = { Text("희찬 또는 지혜 전용 토큰 입력") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = { onLogin(tokenInput) },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("가계부 열기", fontSize = 15.5.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
        }
    }
}
