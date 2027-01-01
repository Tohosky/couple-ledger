package com.coupleledger.app.model

import kotlin.math.pow
import kotlin.math.roundToLong

data class SessionInfo(
    val accessToken: String,
    val refreshToken: String,
    val role: String, // "남편" or "아내"
    val email: String,
    val expiresAtEpochSec: Long
)

data class TxItem(
    val id: String,
    val occurredAtMs: Long,
    val dateStr: String,
    val timeStr: String,
    val month: String,
    val user: String,
    val budgetType: String,
    val txType: String,
    val paymentMethod: String,
    val merchant: String,
    val amount: Long,
    val category: String,
    val memo: String,
    val confirmStatus: String,
    val linkedFixedId: String = "",
    val linkedSavingsId: String = ""
)

data class MonthlyBudget(
    val id: String,
    val month: String,
    val budgetType: String,
    val category: String,
    val target: Long
)

data class FixedExpense(
    val id: String,
    val name: String,
    val budgetType: String,
    val payDay: Int,
    val amount: Long,
    val paymentMethod: String,
    val status: String,
    val matchKeywords: String = "",
    val owner: String = "남편"
) {
    fun keywordList(): List<String> = matchKeywords
        .split(",")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
}

data class FixedExpenseLog(
    val fixedId: String,
    val month: String,
    val txId: String = "",
    val source: String = "수동",
    val paidAtLabel: String = ""
)

data class RawNotifLog(
    val id: String,
    val receivedAtLabel: String,
    val role: String,
    val appPkg: String,
    val title: String,
    val body: String,
    val result: String
)

data class SavingsAccount(
    val id: String,
    val accountType: String,
    val owner: String,
    val name: String,
    val monthlyDeposit: Long,
    val expectedReturn: Double,
    val taxRate: Double,
    val maturityDate: String,
    val currentValue: Long,
    val priorYearDeposit: Long = 0L,
    val priorDepositYear: Int = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul")).year,
    val cashBalance: Long = 0L,
    val cashBalanceUsd: Double = 0.0,
    val brokerage: String = "",
    val accountMask: String = "",
    val openYear: Int? = null,
    val priorTotalDeposit: Long = 0L
) {
    fun effectivePriorDeposit(year: Int): Long = if (priorDepositYear == year) priorYearDeposit else 0L

    fun calcAfterTaxFv(years: Int, extraMonthly: Long = 0L, rateDelta: Double = 0.0): Long {
        val adjRate = (expectedReturn + rateDelta).coerceAtLeast(0.0)
        val r = (adjRate / 100.0) / 12.0
        val n = years * 12
        val pmt = monthlyDeposit + extraMonthly
        val fvPre = if (kotlin.math.abs(r) < 1e-9) {
            currentValue + pmt * n.toDouble()
        } else {
            val factor = (1.0 + r).pow(n)
            currentValue * factor + pmt * ((factor - 1.0) / r)
        }
        val principal = currentValue + pmt * n.toDouble()
        val gain = (fvPre - principal).coerceAtLeast(0.0)
        return (fvPre - gain * (taxRate / 100.0)).roundToLong()
    }
}

data class PortfolioHolding(
    val id: String,
    val accountId: String,
    val ticker: String,
    val market: String, // "KR" or "US"
    val name: String,
    val currency: String, // "KRW" or "USD"
    val quantity: Double,
    val avgPrice: Double,
    val targetWeight: Double = 0.0,
    val lastPrice: Double = 0.0,
    val prevClose: Double = 0.0,
    val priceUpdatedAt: String = "",
    val aliases: String = ""
) {
    fun displayPrice(): Double = if (lastPrice > 0.0) lastPrice else avgPrice
    fun investedNative(): Double = quantity * avgPrice
    fun evalNative(): Double = quantity * displayPrice()
    fun returnPct(): Double = if (avgPrice > 0.0) ((displayPrice() - avgPrice) / avgPrice) * 100.0 else 0.0
    fun dayChangePct(): Double = if (prevClose > 0.0 && lastPrice > 0.0) ((lastPrice - prevClose) / prevClose) * 100.0 else 0.0
    fun investedKrw(fxRate: Double): Long = (investedNative() * (if (currency == "USD") fxRate else 1.0)).roundToLong()
    fun evalKrw(fxRate: Double): Long = (evalNative() * (if (currency == "USD") fxRate else 1.0)).roundToLong()
    fun unrealizedPlKrw(fxRate: Double): Long = evalKrw(fxRate) - investedKrw(fxRate)
    fun aliasList(): List<String> = aliases.split(",").map { it.trim() }.filter { it.isNotEmpty() }
}

data class PortfolioSnapshot(
    val month: String,
    val accountId: String,
    val investedPrincipal: Long,
    val evalValue: Long,
    val unrealizedPl: Long,
    val dividendSum: Long,
    val fxRate: Double
)

data class DivScheduleEvent(
    val exDate: String,
    val month: String,
    val amount: Double
)

data class DividendSchedule(
    val symbolKey: String,
    val ticker: String,
    val market: String,
    val currency: String,
    val cadence: String = "없음",
    val annualPerShare: Double = 0.0,
    val lastAmount: Double = 0.0,
    val lastExDate: String = "",
    val events: List<DivScheduleEvent> = emptyList()
)

data class DividendLog(
    val id: String,
    val accountId: String,
    val holdingId: String = "",
    val paidDate: String,
    val month: String,
    val ticker: String = "",
    val name: String,
    val currency: String = "KRW",
    val amountNative: Double,
    val amountKrw: Long,
    val fxRate: Double = 1.0,
    val memo: String = "",
    val source: String = "수동"
)

data class InvestmentNotification(
    val id: String,
    val receivedAtLabel: String,
    val memberRole: String,
    val eventType: String, // "매수", "매도", "분배금"
    val brokerage: String,
    val accountHint: String,
    val matchedAccountId: String = "",
    val matchedHoldingId: String = "",
    val tickerOrName: String,
    val quantity: Double,
    val unitPrice: Double,
    val currency: String,
    val amountNative: Double,
    val rawTitle: String,
    val rawBody: String,
    val status: String = "대기"
)

data class QuoteFetchItem(
    val ticker: String,
    val market: String,
    val name: String,
    val price: Double,
    val prevClose: Double,
    val currency: String,
    val ok: Boolean
)

data class TickerSearchHit(
    val ticker: String,
    val market: String,
    val name: String,
    val currency: String,
    val exchange: String = ""
)

data class ExtractedHoldingDraft(
    val name: String,
    val ticker: String,
    val market: String,
    val currency: String,
    val quantity: Double,
    val avgPrice: Double,
    val currentPrice: Double,
    val checked: Boolean = true,
    val tickerUnresolved: Boolean = false
)

data class ScreenshotParseResult(
    val ok: Boolean,
    val error: String = "",
    val code: String = "",
    val brokerage: String = "",
    val accountType: String = "일반주식",
    val accountName: String = "",
    val accountMask: String = "",
    val cashBalanceKrw: Long = 0L,
    val cashBalanceUsd: Double = 0.0,
    val totalValueKrw: Long = 0L,
    val holdings: List<ExtractedHoldingDraft> = emptyList()
)

data class PaymentMethod(
    val id: String,
    val name: String,
    val owner: String,
    val defaultBudget: String,
    val type: String
)

data class CategoryRule(
    val id: String,
    val keyword: String,
    val txType: String,
    val category: String,
    val budgetOverride: String,
    val displayName: String = ""
)

data class MonthlyTrend(
    val month: String,
    val income: Long,
    val expense: Long
)

data class RecurringCandidate(
    val merchantKey: String,
    val merchant: String,
    val txType: String,
    val budgetType: String,
    val paymentMethod: String,
    val category: String,
    val avgAmount: Long,
    val typicalDay: Int,
    val count: Int,
    val lastDateStr: String
)

data class ExcludedKeyword(
    val keyword: String,
    val note: String
)

data class CustomCategory(
    val id: String,
    val txType: String, // "지출" or "수입"
    val name: String,
    val icon: String = "🏷️"
)

data class MarketBenchmarkAsset(
    val key: String, // "KR_EQ", "US_EQ", "BOND", "DIV", "CRYPTO", "CASH"
    val symbol: String,
    val label: String,
    val histCagr5y: Double,
    val histVol5y: Double,
    val planReturn: Double,
    val ok: Boolean = true
)

data class MarketBenchmarks(
    val fetchedAt: String = "",
    val source: String = "default",
    val us10yYield: Double? = null,
    val vix: Double? = null,
    val usdKrw: Double? = null,
    val assets: List<MarketBenchmarkAsset> = defaultAssets()
) {
    fun byKey(key: String): MarketBenchmarkAsset =
        assets.firstOrNull { it.key == key } ?: defaultAssets().first { it.key == key }

    companion object {
        fun defaultAssets(): List<MarketBenchmarkAsset> = listOf(
            MarketBenchmarkAsset("KR_EQ", "069500.KS", "국내 주식 (KODEX 200)", 5.5, 18.0, 6.2, false),
            MarketBenchmarkAsset("US_EQ", "SPY", "해외·미국 주식 (S&P500)", 10.5, 16.5, 7.5, false),
            MarketBenchmarkAsset("BOND", "IEF", "채권 (미국 중기국채)", 0.5, 8.5, 3.8, false),
            MarketBenchmarkAsset("DIV", "SCHD", "배당·인컴 (SCHD)", 7.0, 14.5, 6.0, false),
            MarketBenchmarkAsset("CRYPTO", "BTC-USD", "가상화폐 (BTC)", 20.0, 58.0, 10.0, false),
            MarketBenchmarkAsset("CASH", "DEPOSIT", "현금·예적금·파킹", 3.0, 0.5, 3.0, false)
        )
        fun default(): MarketBenchmarks = MarketBenchmarks()
    }
}

data class ExposureSummary(
    val totalEval: Long,
    val krEq: Long,
    val usEq: Long,
    val bondDiv: Long,
    val crypto: Long,
    val cashSav: Long,
    val liquidCash: Long, // Safebox / parking / deposit / brokerage cash / stablecoins (excluding 주택청약)
    val liqFree: Long,    // 일반주식·예적금·코인 (즉시/단기 매도·인출 가능)
    val liqMidTax: Long,  // ISA·주택청약 (2~3년+ 중기 절세/주택)
    val liqPension: Long, // 연금저축·IRP (55세 노후 묶임)
    val leveragedAmt: Long,
    val leveragedNames: List<String>,
    val topHoldingName: String,
    val topHoldingAmt: Long
)

data class DashboardState(
    val role: String,
    val selectedMonth: String,
    val currentMonth: String,
    val monthTx: List<TxItem>,
    val unconfirmedTx: List<TxItem>,
    val monthBudgets: List<MonthlyBudget>,
    val fixedExpenses: List<FixedExpense>,
    val savings: List<SavingsAccount>,
    val paymentMethods: List<PaymentMethod>,
    val trend: List<MonthlyTrend>,
    val recurringCandidates: List<RecurringCandidate>,
    val excludedKeywords: List<ExcludedKeyword> = emptyList(),
    val categoryRules: List<CategoryRule> = emptyList(),
    val fixedLogs: List<FixedExpenseLog> = emptyList(),
    val prevMonthSpentByCat: Map<String, Long> = emptyMap(),
    val prevMonthTx: List<TxItem> = emptyList(),
    val prevFixedLogs: List<FixedExpenseLog> = emptyList(),
    val rawNotifLogs: List<RawNotifLog> = emptyList(),
    val customCategories: List<CustomCategory> = emptyList(),
    val yearlySavedByAccount: Map<String, Long> = emptyMap(),
    val cumulativeSavedByAccount: Map<String, Long> = emptyMap(),
    val holdings: List<PortfolioHolding> = emptyList(),
    val snapshots: List<PortfolioSnapshot> = emptyList(),
    val dividends: List<DividendLog> = emptyList(),
    val divSchedules: List<DividendSchedule> = emptyList(),
    val pendingInvNotifs: List<InvestmentNotification> = emptyList(),
    val usdKrwRate: Double = 1400.0,
    val usdKrwUpdatedAt: String = "",
    val benchmarks: MarketBenchmarks = MarketBenchmarks.default()
)

object LedgerConstants {
    val TX_TYPES = listOf("지출", "수입", "저축", "이체")
    val INCOME_CATEGORIES = listOf("급여", "상여·보너스", "배당·이자", "부수입·기타", "수입")
    val JOINT_CATEGORIES = listOf(
        "주거·공과금", "통신·구독", "보험·세금", "장보기·생필품",
        "외식·배달·카페", "교통·차량", "의료·건강", "경조사·가족", "여행·취미·기타"
    )
    val ALL_CATEGORIES = JOINT_CATEGORIES + INCOME_CATEGORIES + listOf("고정지출", "저축·투자", "남편용돈", "아내용돈", "이체", "미분류")
    val SAVINGS_ONLY_TYPES = listOf("파킹CMA", "예적금", "주택청약")
    val TAX_ADV_TYPES = listOf("중개형ISA", "연금저축", "IRP")
    val INVEST_ONLY_TYPES = listOf("일반주식", "가상화폐")
    val SAVINGS_TYPES = SAVINGS_ONLY_TYPES + TAX_ADV_TYPES + INVEST_ONLY_TYPES + listOf("일반ETF")
    val BROKERAGE_LIST = listOf("메리츠증권", "한국투자증권", "KB증권", "NH투자증권", "미래에셋증권", "신한투자증권", "삼성증권", "키움증권", "토스증권", "업비트", "빗썸", "바이낸스", "기타")
    const val MONTHLY_SAVING_GOAL_CAT = "월저축목표"

    fun isInvestAccount(accountType: String): Boolean = accountType !in SAVINGS_ONLY_TYPES
    fun isTaxAdvAccount(accountType: String): Boolean = accountType in TAX_ADV_TYPES
    fun accountCategory(accountType: String): String = when {
        accountType in SAVINGS_ONLY_TYPES -> "savings"
        accountType in TAX_ADV_TYPES -> "tax"
        else -> "invest"
    }
    fun displayAccountType(accountType: String): String =
        if (accountType == "일반ETF" || accountType == "일반주식") "일반주식·ETF" else accountType

    private val KRX_CODE_REGEX = Regex("^[0-9][0-9A-Z]{5}$")

    fun normalizeTicker(raw: String): String =
        raw.trim().uppercase()
            .replace(Regex("\\.(KS|KQ)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^(KRW|USDT)-", RegexOption.IGNORE_CASE), "")

    fun isValidKrTicker(ticker: String): Boolean =
        KRX_CODE_REGEX.matches(normalizeTicker(ticker))

    fun matchesAccountMask(accountHint: String, savedMask: String): Boolean {
        val hClean = accountHint.replace(Regex("[^0-9*]"), "")
        val mClean = savedMask.replace(Regex("[^0-9*]"), "")
        val hDigits = hClean.replace("*", "")
        val mDigits = mClean.replace("*", "")
        if (hDigits.length < 3 || mDigits.length < 3) return false
        if (hClean == mClean) return true
        if (!hClean.contains("*") && !mClean.contains("*")) {
            return hDigits.contains(mDigits) || mDigits.contains(hDigits)
        }
        if (hClean.contains("*") && !mClean.contains("*")) {
            val pattern = Regex("^" + hClean.replace(Regex("\\*+"), ".*") + "$")
            if (pattern.matches(mDigits)) return true
        }
        if (mClean.contains("*") && !hClean.contains("*")) {
            val pattern = Regex("^" + mClean.replace(Regex("\\*+"), ".*") + "$")
            if (pattern.matches(hDigits)) return true
        }
        val hPrefix = hClean.substringBefore("*")
        val hSuffix = hClean.substringAfterLast("*")
        return hPrefix.length >= 3 && hSuffix.length >= 2 &&
            mDigits.startsWith(hPrefix) && mDigits.endsWith(hSuffix)
    }

    fun findMatchingHolding(
        accountId: String,
        tickerOrName: String,
        holdings: List<PortfolioHolding>,
        overrideTicker: String? = null
    ): PortfolioHolding? {
        if (accountId.isBlank()) return null
        val accHoldings = holdings.filter { it.accountId == accountId }
        if (accHoldings.isEmpty()) return null

        val rawCandidates = buildList {
            overrideTicker?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
            val trimmed = tickerOrName.trim()
            if (trimmed.isNotEmpty()) {
                add(trimmed)
                Regex("\\(([A-Z]{1,6}(?:\\.[A-Z]{1,2})?|[0-9][0-9A-Z]{5})\\)")
                    .findAll(trimmed)
                    .forEach { add(it.groupValues[1]) }
            }
        }
        val normTickers = rawCandidates.map { normalizeTicker(it) }.filter { it.isNotEmpty() }.distinct()
        val compactKeys = rawCandidates.map {
            it.lowercase().replace(Regex("\\s+"), "")
        }.filter { it.length >= 2 }.distinct()

        // 1. Exact ticker match
        for (cand in normTickers) {
            accHoldings.firstOrNull { normalizeTicker(it.ticker) == cand }?.let { return it }
        }
        // 2. Exact normalized name or alias match
        for (key in compactKeys) {
            accHoldings.firstOrNull { h ->
                val hName = h.name.lowercase().replace(Regex("\\s+"), "")
                val hAliases = h.aliasList().map { it.lowercase().replace(Regex("\\s+"), "") }
                hName == key || hAliases.any { it == key }
            }?.let { return it }
        }
        // 3. Substring name / alias match (when not generic fallback)
        for (key in compactKeys) {
            if (key == "확인필요종목") continue
            accHoldings.firstOrNull { h ->
                val hName = h.name.lowercase().replace(Regex("\\s+"), "")
                val hAliases = h.aliasList().map { it.lowercase().replace(Regex("\\s+"), "") }
                (hName.length >= 2 && (hName.contains(key) || key.contains(hName))) ||
                    hAliases.any { it.length >= 2 && (it.contains(key) || key.contains(it)) }
            }?.let { return it }
        }
        return null
    }

    fun effectiveAccountValue(
        s: SavingsAccount,
        holdings: List<PortfolioHolding>,
        fxRate: Double
    ): Long {
        val accHoldings = holdings.filter { it.accountId == s.id }
        val cashTotalKrw = s.cashBalance + (s.cashBalanceUsd * fxRate).roundToLong()
        return if (accHoldings.isNotEmpty()) {
            accHoldings.sumOf { it.evalKrw(fxRate) } + cashTotalKrw
        } else {
            s.currentValue
        }
    }

    fun effectiveAnnualDeposit(
        s: SavingsAccount,
        linkedYearlySaved: Long,
        selectedYear: Int
    ): Long = s.effectivePriorDeposit(selectedYear) + linkedYearlySaved

    fun isaTotalCap(s: SavingsAccount, selectedYear: Int): Long {
        val oy = s.openYear ?: return 20_000_000L
        if (oy <= 2000) return 20_000_000L
        val years = (selectedYear - oy + 1).coerceAtLeast(1)
        return minOf(100_000_000L, 20_000_000L * years)
    }

    fun isaTotalUsed(s: SavingsAccount, cumulativeLinkedSaved: Long, selectedYear: Int): Long {
        val carriedPriorYear = if (s.priorDepositYear <= selectedYear) s.priorYearDeposit else 0L
        return s.priorTotalDeposit + carriedPriorYear + cumulativeLinkedSaved
    }

    fun defaultReturnAndTax(accountType: String): Pair<Double, Double> = when (accountType) {
        "파킹CMA" -> 2.8 to 15.4
        "예적금" -> 3.3 to 15.4
        "주택청약" -> 3.1 to 15.4
        "중개형ISA" -> 6.5 to 5.0
        "연금저축", "IRP" -> 6.5 to 0.0
        "일반주식", "일반ETF" -> 7.5 to 15.4
        "가상화폐" -> 10.0 to 0.0
        else -> 3.3 to 15.4
    }

    fun jointCategoriesWithCustom(customs: List<CustomCategory>): List<String> =
        (JOINT_CATEGORIES + customs.filter { it.txType == "지출" }.map { it.name }).distinct()

    fun incomeCategoriesWithCustom(customs: List<CustomCategory>): List<String> =
        (INCOME_CATEGORIES + customs.filter { it.txType == "수입" }.map { it.name }).distinct()

    fun allCategoriesWithCustom(customs: List<CustomCategory>): List<String> =
        (jointCategoriesWithCustom(customs) + incomeCategoriesWithCustom(customs) +
            listOf("고정지출", "저축·투자", "남편용돈", "아내용돈", "이체", "미분류")).distinct()

    fun categoryIcon(cat: String, customs: List<CustomCategory> = emptyList()): String {
        customs.firstOrNull { it.name == cat }?.let { return it.icon.ifBlank { "🏷️" } }
        return when (cat) {
            "주거·공과금" -> "🏠"
            "통신·구독" -> "📱"
            "보험·세금" -> "🛡️"
            "장보기·생필품" -> "🛒"
            "외식·배달·카페" -> "☕"
            "교통·차량" -> "🚗"
            "의료·건강" -> "🏥"
            "경조사·가족" -> "🎁"
            "여행·취미·기타" -> "✈️"
            "고정지출" -> "📌"
            "저축·투자" -> "💎"
            "급여" -> "💼"
            "상여·보너스" -> "🎉"
            "배당·이자" -> "📊"
            "부수입·기타" -> "💵"
            "남편용돈" -> "👨"
            "아내용돈" -> "👩"
            "수입" -> "💰"
            "이체" -> "🔄"
            "미분류" -> "❓"
            else -> "🏷️"
        }
    }

    fun otherRole(role: String): String = if (role == "남편") "아내" else "남편"
    fun otherAllowance(role: String): String = if (role == "남편") "아내용돈" else "남편용돈"

    // Display-name helpers (keep DB enum keys '남편'/'아내'/'남편용돈'/'아내용돈' untouched for RLS safety)
    fun displayRole(role: String): String = when (role) {
        "남편" -> "희찬"
        "아내" -> "지혜"
        else -> role
    }

    fun displayBudget(budgetType: String): String = when (budgetType) {
        "남편용돈" -> "희찬 용돈"
        "아내용돈" -> "지혜 용돈"
        else -> budgetType
    }

    fun displayBudgetShort(budgetType: String): String = when (budgetType) {
        "남편용돈" -> "희찬"
        "아내용돈" -> "지혜"
        else -> budgetType
    }

    fun displayOwner(owner: String): String = when (owner) {
        "남편" -> "희찬"
        "아내" -> "지혜"
        else -> owner
    }

    fun rawRoleFromDisplay(display: String): String = when (display) {
        "희찬" -> "남편"
        "지혜" -> "아내"
        else -> display
    }

    fun rawBudgetFromDisplay(display: String): String = when (display) {
        "희찬 용돈", "희찬" -> "남편용돈"
        "지혜 용돈", "지혜" -> "아내용돈"
        else -> display
    }

    private val STABLE_COINS = setOf("USDT", "USDC", "DAI", "TUSD", "BUSD")
    private val BOND_DIV_TICKERS = setOf("TLT", "IEF", "SHV", "SGOV", "BND", "AGG", "BIL", "EDV", "TMF", "SCHD", "JEPI", "JEPQ", "SPYD", "VYM", "HDV", "DIVO", "DGRO")
    private val LEV_TICKERS = setOf("TQQQ", "SQQQ", "SOXL", "SOXS", "UPRO", "SPXL", "TMF", "FNGU", "TECL", "BULZ", "BITX", "BOIL", "KOLD", "UVXY")

    /**
     * Classifies a holding by its true underlying asset exposure instead of listing exchange.
     * Returns one of: "US_EQ", "KR_EQ", "BOND_DIV", "CRYPTO", "CASH".
     */
    fun classifyHoldingExposure(h: PortfolioHolding): String {
        val tk = normalizeTicker(h.ticker)
        val nm = h.name.lowercase()
        if (h.market == "CRYPTO") {
            return if (tk in STABLE_COINS || nm.contains("테더") || nm.contains("usdc")) "CASH" else "CRYPTO"
        }
        if (tk in BOND_DIV_TICKERS || Regex("국채|채권|단기채|회사채|종합채|cd금리|kofr|머니마켓|파킹형|배당|인컴|리츠|reit|월배당").containsMatchIn(nm)) {
            if (Regex("cd금리|kofr|머니마켓|파킹형|초단기채").containsMatchIn(nm)) return "CASH"
            return "BOND_DIV"
        }
        if (h.market == "US") return "US_EQ"
        if (Regex("미국|s&p|나스닥|nasdaq|글로벌|선진국|월드|다우|필라델피아|인도|중국|일본|유럽|베트남|tdf|빅테크|해외|schd|qqq|voo|spy").containsMatchIn(nm)) {
            return "US_EQ"
        }
        return "KR_EQ"
    }

    fun isLeveragedHolding(h: PortfolioHolding): Boolean {
        val tk = normalizeTicker(h.ticker)
        val nm = h.name.lowercase()
        return tk in LEV_TICKERS || Regex("레버리지|인버스|곱버스|2x|3x|ultrapro|ultra ").containsMatchIn(nm)
    }

    fun computeExposureSummary(
        savings: List<SavingsAccount>,
        holdings: List<PortfolioHolding>,
        fxRate: Double
    ): ExposureSummary {
        var krEq = 0L
        var usEq = 0L
        var bondDiv = 0L
        var crypto = 0L
        var cashSav = 0L
        var liquidCash = 0L
        var liqFree = 0L
        var liqMidTax = 0L
        var liqPension = 0L
        var levAmt = 0L
        val levNames = linkedSetOf<String>()
        val byName = mutableMapOf<String, Long>()
        val accMap = savings.associateBy { it.id }

        for (s in savings) {
            val eff = effectiveAccountValue(s, holdings, fxRate)
            when (s.accountType) {
                "연금저축", "IRP" -> liqPension += eff
                "중개형ISA", "주택청약" -> liqMidTax += eff
                else -> liqFree += eff
            }
            if (!isInvestAccount(s.accountType)) {
                cashSav += s.currentValue
                if (s.accountType != "주택청약") liquidCash += s.currentValue
            } else {
                val cKrw = s.cashBalance + (s.cashBalanceUsd * fxRate).roundToLong()
                cashSav += cKrw
                if (s.accountType !in listOf("연금저축", "IRP")) liquidCash += cKrw
                if (holdings.none { it.accountId == s.id } && s.currentValue > cKrw) {
                    val rem = s.currentValue - cKrw
                    when (s.accountType) {
                        "가상화폐" -> crypto += rem
                        else -> usEq += rem
                    }
                }
            }
        }

        for (h in holdings) {
            val ev = h.evalKrw(fxRate)
            val exp = classifyHoldingExposure(h)
            when (exp) {
                "KR_EQ" -> krEq += ev
                "US_EQ" -> usEq += ev
                "BOND_DIV" -> bondDiv += ev
                "CRYPTO" -> crypto += ev
                else -> {
                    cashSav += ev
                    val accType = accMap[h.accountId]?.accountType.orEmpty()
                    if (accType !in listOf("연금저축", "IRP")) liquidCash += ev
                }
            }
            if (isLeveragedHolding(h) && ev > 0L) {
                levAmt += ev
                levNames.add(normalizeTicker(h.ticker))
            }
            val cleanName = if (h.market == "US") normalizeTicker(h.ticker) else h.name.trim()
            if (ev > 0L) byName[cleanName] = (byName[cleanName] ?: 0L) + ev
        }

        val total = (krEq + usEq + bondDiv + crypto + cashSav).coerceAtLeast(0L)
        val top = byName.maxByOrNull { it.value }
        return ExposureSummary(
            totalEval = total,
            krEq = krEq,
            usEq = usEq,
            bondDiv = bondDiv,
            crypto = crypto,
            cashSav = cashSav,
            liquidCash = liquidCash,
            liqFree = liqFree,
            liqMidTax = liqMidTax,
            liqPension = liqPension,
            leveragedAmt = levAmt,
            leveragedNames = levNames.toList(),
            topHoldingName = top?.key.orEmpty(),
            topHoldingAmt = top?.value ?: 0L
        )
    }

    /**
     * Infers the real spending category for a fixed expense (so fixed costs show up accurately
     * under 주거·공과금 / 통신·구독 / 보험·세금 in budget-vs-actual comparisons).
     */
    fun inferFixedCategory(name: String, keywords: String = ""): String {
        val hay = "$name $keywords".lowercase()
        return when {
            Regex("보험|화재|해상|손해|생명|라이프|실손|세금|국세|지방세|자동차세|재산세").containsMatchIn(hay) -> "보험·세금"
            Regex("관리비|월세|전세|대출|이자|전기|가스|수도|한전|주거|공과금|난방").containsMatchIn(hay) -> "주거·공과금"
            Regex("통신|skt|(?<![a-z])kt(?![a-z])|lg유플러스|넷플릭스|유튜브|티빙|디즈니|배민클럽|토스프라임|구독|ott|팬딩|멤버십|인터넷|휴대폰").containsMatchIn(hay) -> "통신·구독"
            Regex("헬스|병원|의원|치과|약국|필라테스|pt").containsMatchIn(hay) -> "의료·건강"
            Regex("주유|하이패스|자동차|주차|교통|버스|지하철").containsMatchIn(hay) -> "교통·차량"
            else -> "여행·취미·기타"
        }
    }
}
