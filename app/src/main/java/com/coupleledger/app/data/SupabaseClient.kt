package com.coupleledger.app.data

import com.coupleledger.app.BuildConfig
import com.coupleledger.app.model.*
import com.coupleledger.app.parser.NotificationParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.TimeUnit

class SupabaseClient(private val cache: LocalCache) {

    companion object {
        // Serializes concurrent notification bursts (e.g. Toss + card double pushes at same millisecond)
        private val ingestMutex = Mutex()
        // Serializes token refreshes so parallel API calls don't collide on Refresh Token Rotation
        private val sessionMutex = Mutex()
    }

    private val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
    private val apiKey = BuildConfig.SUPABASE_KEY
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val kstZone = ZoneId.of("Asia/Seoul")
    private val ymFmt = DateTimeFormatter.ofPattern("yyyy-MM").withZone(kstZone)
    private val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(kstZone)
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm").withZone(kstZone)
    private val idFmt = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(kstZone)

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun signInWithToken(tokenInput: String): SessionInfo = withContext(Dispatchers.IO) {
        val clean = tokenInput.trim()
        require(clean.isNotEmpty()) { "접속 토큰을 입력해 주세요." }
        val email = if (clean.startsWith("cbl_w_")) "wife@couple.internal" else "husband@couple.internal"
        val body = JSONObject().apply {
            put("email", email)
            put("password", clean)
        }.toString()

        val req = Request.Builder()
            .url("$baseUrl/auth/v1/token?grant_type=password")
            .addHeader("apikey", apiKey)
            .addHeader("Content-Type", "application/json")
            .post(body.toRequestBody(jsonMedia))
            .build()

        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("로그인 실패: 접속 토큰을 확인해 주세요.")
            }
            val j = JSONObject(raw)
            val userObj = j.getJSONObject("user")
            val role = userObj.optJSONObject("app_metadata")?.optString("couple_role").orEmpty()
                .ifEmpty { if (email.startsWith("wife")) "아내" else "남편" }
            val exp = Instant.now().epochSecond + j.optLong("expires_in", 3600L)
            val session = SessionInfo(
                accessToken = j.getString("access_token"),
                refreshToken = j.getString("refresh_token"),
                role = role,
                email = email,
                expiresAtEpochSec = exp
            )
            cache.saveSession(session)
            session
        }
    }

    suspend fun ensureValidSession(): SessionInfo {
        val fast = cache.getSession() ?: throw IllegalStateException("UNAUTHORIZED")
        val nowFast = Instant.now().epochSecond
        if (fast.expiresAtEpochSec - nowFast > 120L) {
            return fast
        }
        return sessionMutex.withLock {
            withContext(Dispatchers.IO) {
                val cur = cache.getSession() ?: throw IllegalStateException("UNAUTHORIZED")
                val now = Instant.now().epochSecond
                if (cur.expiresAtEpochSec - now > 120L) {
                    return@withContext cur
                }
                val body = JSONObject().apply { put("refresh_token", cur.refreshToken) }.toString()
                val req = Request.Builder()
                    .url("$baseUrl/auth/v1/token?grant_type=refresh_token")
                    .addHeader("apikey", apiKey)
                    .addHeader("Content-Type", "application/json")
                    .post(body.toRequestBody(jsonMedia))
                    .build()

                http.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        if (resp.code == 400 || resp.code == 401 || resp.code == 403) {
                            throw IllegalStateException("UNAUTHORIZED")
                        }
                        throw IllegalStateException("세션 갱신 일시 오류 (${resp.code})")
                    }
                    val j = JSONObject(raw)
                    val role = j.optJSONObject("user")?.optJSONObject("app_metadata")?.optString("couple_role")
                        .takeIf { !it.isNullOrBlank() } ?: cur.role
                    val refreshed = SessionInfo(
                        accessToken = j.getString("access_token"),
                        refreshToken = j.getString("refresh_token"),
                        role = role,
                        email = cur.email,
                        expiresAtEpochSec = Instant.now().epochSecond + j.optLong("expires_in", 3600L)
                    )
                    cache.saveSession(refreshed)
                    refreshed
                }
            }
        }
    }

    private fun getJsonArray(path: String, accessToken: String): JSONArray {
        val req = Request.Builder()
            .url("$baseUrl/rest/v1/$path")
            .addHeader("apikey", apiKey)
            .addHeader("Authorization", "Bearer $accessToken")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (resp.code == 401) throw IllegalStateException("UNAUTHORIZED")
            if (!resp.isSuccessful) throw IllegalStateException("DB 조회 오류 (${resp.code}): $raw")
            return JSONArray(raw)
        }
    }

    private fun postRest(table: String, payload: Any, accessToken: String, prefer: String = "return=minimal") {
        val req = Request.Builder()
            .url("$baseUrl/rest/v1/$table")
            .addHeader("apikey", apiKey)
            .addHeader("Authorization", "Bearer $accessToken")
            .addHeader("Content-Type", "application/json")
            .addHeader("Prefer", prefer)
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (resp.code == 401) throw IllegalStateException("UNAUTHORIZED")
            if (!resp.isSuccessful) throw IllegalStateException(parseFriendlyRlsError(raw, resp.code))
        }
    }

    private fun patchRest(pathWithFilter: String, patch: JSONObject, accessToken: String) {
        val req = Request.Builder()
            .url("$baseUrl/rest/v1/$pathWithFilter")
            .addHeader("apikey", apiKey)
            .addHeader("Authorization", "Bearer $accessToken")
            .addHeader("Content-Type", "application/json")
            .addHeader("Prefer", "return=minimal")
            .patch(patch.toString().toRequestBody(jsonMedia))
            .build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (resp.code == 401) throw IllegalStateException("UNAUTHORIZED")
            if (!resp.isSuccessful) throw IllegalStateException(parseFriendlyRlsError(raw, resp.code))
        }
    }

    private fun deleteRest(pathWithFilter: String, accessToken: String) {
        val req = Request.Builder()
            .url("$baseUrl/rest/v1/$pathWithFilter")
            .addHeader("apikey", apiKey)
            .addHeader("Authorization", "Bearer $accessToken")
            .delete()
            .build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (resp.code == 401) throw IllegalStateException("UNAUTHORIZED")
            if (!resp.isSuccessful) throw IllegalStateException(parseFriendlyRlsError(raw, resp.code))
        }
    }

    private fun parseFriendlyRlsError(raw: String, code: Int): String {
        return if (code == 403 || raw.contains("row-level security")) {
            "상대방 개인 용돈/명의 항목은 수정·삭제할 수 없습니다."
        } else {
            "저장 오류 ($code): $raw"
        }
    }

    suspend fun fetchDashboard(targetMonth: String? = null): DashboardState = coroutineScope {
        val session = ensureValidSession()
        val nowYm = YearMonth.now(kstZone)
        val selYmStr = if (!targetMonth.isNullOrBlank() && Regex("^\\d{4}-\\d{2}$").matches(targetMonth)) {
            targetMonth
        } else {
            nowYm.toString()
        }
        val selYm = YearMonth.parse(selYmStr)
        val prevYmStr = selYm.minusMonths(1).toString()
        val trendStartYm = selYm.minusMonths(5).toString()

        // Parallel queries to Supabase (200~300ms total!)
        val txDeferred = async(Dispatchers.IO) {
            val combined = JSONArray()
            val pageSize = 1000
            for (page in 0 until 5) {
                val offset = page * pageSize
                val chunk = getJsonArray("transactions?select=*&order=occurred_at.desc&limit=$pageSize&offset=$offset", session.accessToken)
                for (i in 0 until chunk.length()) combined.put(chunk.getJSONObject(i))
                if (chunk.length() < pageSize) break
            }
            combined
        }
        val budgetDeferred = async(Dispatchers.IO) {
            getJsonArray("monthly_budgets?select=*&order=id.asc", session.accessToken)
        }
        val fixedDeferred = async(Dispatchers.IO) {
            getJsonArray("fixed_expenses?select=*&order=pay_day.asc", session.accessToken)
        }
        val savDeferred = async(Dispatchers.IO) {
            getJsonArray("savings_accounts?select=*&order=id.asc", session.accessToken)
        }
        val pmDeferred = async(Dispatchers.IO) {
            getJsonArray("payment_methods?select=*&order=id.asc", session.accessToken)
        }
        val igDeferred = async(Dispatchers.IO) {
            getJsonArray("ignored_recurring?select=merchant_key", session.accessToken)
        }
        val ekDeferred = async(Dispatchers.IO) {
            getJsonArray("excluded_keywords?select=keyword,note&order=created_at.desc", session.accessToken)
        }
        val crDeferred = async(Dispatchers.IO) {
            getJsonArray("category_rules?select=*&order=id.asc", session.accessToken)
        }
        val flDeferred = async(Dispatchers.IO) {
            val encSel = URLEncoder.encode(selYmStr, "UTF-8")
            val encPrev = URLEncoder.encode(prevYmStr, "UTF-8")
            getJsonArray("fixed_expense_logs?select=*&month=in.($encSel,$encPrev)", session.accessToken)
        }
        val rlDeferred = async(Dispatchers.IO) {
            val encRole = URLEncoder.encode(session.role, "UTF-8")
            getJsonArray("raw_notification_logs?select=*&member_role=eq.$encRole&order=received_at.desc&limit=60", session.accessToken)
        }
        val ccDeferred = async(Dispatchers.IO) {
            getJsonArray("custom_categories?select=*&order=created_at.asc", session.accessToken)
        }
        val phDeferred = async(Dispatchers.IO) {
            runCatching { getJsonArray("portfolio_holdings?select=*&order=id.asc", session.accessToken) }.getOrDefault(JSONArray())
        }
        val psDeferred = async(Dispatchers.IO) {
            runCatching { getJsonArray("portfolio_snapshots?select=*&order=month.asc", session.accessToken) }.getOrDefault(JSONArray())
        }
        val dlDeferred = async(Dispatchers.IO) {
            runCatching { getJsonArray("dividend_logs?select=*&order=paid_date.desc&limit=300", session.accessToken) }.getOrDefault(JSONArray())
        }
        val dscDeferred = async(Dispatchers.IO) {
            runCatching { getJsonArray("dividend_schedules?select=*", session.accessToken) }.getOrDefault(JSONArray())
        }
        val inDeferred = async(Dispatchers.IO) {
            val encRole = URLEncoder.encode(session.role, "UTF-8")
            runCatching { getJsonArray("investment_notifications?select=*&member_role=eq.$encRole&status=eq.${URLEncoder.encode("대기", "UTF-8")}&order=received_at.desc&limit=50", session.accessToken) }.getOrDefault(JSONArray())
        }
        val fxDeferred = async(Dispatchers.IO) {
            runCatching { getJsonArray("fx_rates?select=*&pair=eq.USDKRW&limit=1", session.accessToken) }.getOrDefault(JSONArray())
        }

        val txArr = txDeferred.await()
        val bArr = budgetDeferred.await()
        val fArr = fixedDeferred.await()
        val sArr = savDeferred.await()
        val pmArr = pmDeferred.await()
        val igArr = igDeferred.await()
        val ekArr = ekDeferred.await()
        val crArr = crDeferred.await()
        val flArr = flDeferred.await()
        val rlArr = rlDeferred.await()
        val ccArr = ccDeferred.await()
        val phArr = phDeferred.await()
        val psArr = psDeferred.await()
        val dlArr = dlDeferred.await()
        val dscArr = dscDeferred.await()
        val inArr = inDeferred.await()
        val fxArr = fxDeferred.await()

        val allTx = mutableListOf<TxItem>()
        for (i in 0 until txArr.length()) {
            val o = txArr.getJSONObject(i)
            val iso = o.getString("occurred_at")
            val inst = Instant.parse(iso)
            allTx.add(
                TxItem(
                    id = o.getString("id"),
                    occurredAtMs = inst.toEpochMilli(),
                    dateStr = dateFmt.format(inst),
                    timeStr = timeFmt.format(inst),
                    month = o.getString("month"),
                    user = o.getString("member_role"),
                    budgetType = o.getString("budget_type"),
                    txType = o.getString("tx_type"),
                    paymentMethod = NotificationParser.normalizeAppDisplayName(o.optString("payment_method", "")),
                    merchant = o.optString("merchant", ""),
                    amount = o.getLong("amount"),
                    category = o.optString("category", "미분류"),
                    memo = o.optString("memo", ""),
                    confirmStatus = o.optString("confirm_status", "완료"),
                    linkedFixedId = if (o.isNull("linked_fixed_id")) "" else o.optString("linked_fixed_id", ""),
                    linkedSavingsId = if (o.isNull("linked_savings_id")) "" else o.optString("linked_savings_id", "")
                )
            )
        }

        val otherAllow = LedgerConstants.otherAllowance(session.role)
        val unconfirmed = allTx.filter { it.confirmStatus == "미확인" && it.user == session.role && it.budgetType != otherAllow }
        val monthTx = allTx.filter { it.month == selYmStr }
        val prevMonthTx = allTx.filter { it.month == prevYmStr }
        val selYearPrefix = selYmStr.take(4) + "-"
        val yearlySavedByAccount = mutableMapOf<String, Long>()
        val cumulativeSavedByAccount = mutableMapOf<String, Long>()
        for (t in allTx) {
            if (t.txType == "저축" && t.linkedSavingsId.isNotEmpty()) {
                val txYear = t.month.take(4).toIntOrNull()
                if (txYear != null && txYear <= selYm.year) {
                    cumulativeSavedByAccount[t.linkedSavingsId] = (cumulativeSavedByAccount[t.linkedSavingsId] ?: 0L) + t.amount
                }
                if (t.month.startsWith(selYearPrefix)) {
                    yearlySavedByAccount[t.linkedSavingsId] = (yearlySavedByAccount[t.linkedSavingsId] ?: 0L) + t.amount
                }
            }
        }
        val fixed = List(fArr.length()) { i ->
            val o = fArr.getJSONObject(i)
            FixedExpense(
                id = o.getString("id"),
                name = o.getString("name"),
                budgetType = o.getString("budget_type"),
                payDay = o.getInt("pay_day"),
                amount = o.getLong("amount"),
                paymentMethod = o.optString("payment_method", ""),
                status = o.optString("status", "미납"),
                matchKeywords = o.optString("match_keywords", ""),
                owner = o.optString("owner", if (o.optString("budget_type") == "아내용돈") "아내" else "남편")
            )
        }
        val mmDdFmt = DateTimeFormatter.ofPattern("MM/dd").withZone(kstZone)
        val mmDdTimeFmt = DateTimeFormatter.ofPattern("MM/dd HH:mm").withZone(kstZone)
        val allFixedLogs = List(flArr.length()) { i ->
            val o = flArr.getJSONObject(i)
            val paidLbl = runCatching { mmDdFmt.format(Instant.parse(o.getString("paid_at"))) }.getOrDefault("")
            FixedExpenseLog(
                fixedId = o.getString("fixed_id"),
                month = o.getString("month"),
                txId = if (o.isNull("tx_id")) "" else o.optString("tx_id", ""),
                source = o.optString("source", "수동"),
                paidAtLabel = paidLbl
            )
        }
        val fixedLogs = allFixedLogs.filter { it.month == selYmStr }
        val prevFixedLogs = allFixedLogs.filter { it.month == prevYmStr }

        val fixedCatById = fixed.associate { it.id to LedgerConstants.inferFixedCategory(it.name, it.matchKeywords) }
        val prevMonthSpentByCat = mutableMapOf<String, Long>()
        val prevLinkedFixedIds = mutableSetOf<String>()
        for (t in prevMonthTx) {
            if (t.budgetType == "공동" && t.txType == "지출") {
                if (t.linkedFixedId.isNotEmpty()) prevLinkedFixedIds.add(t.linkedFixedId)
                val cat = if (t.category == "고정지출" && t.linkedFixedId.isNotEmpty()) {
                    fixedCatById[t.linkedFixedId] ?: t.category
                } else t.category
                prevMonthSpentByCat[cat] = (prevMonthSpentByCat[cat] ?: 0L) + t.amount
            }
        }
        val prevPaidIds = prevFixedLogs.map { it.fixedId }.toSet()
        for (fx in fixed) {
            if (fx.budgetType == "공동" && !Regex("^\\[(수입|이체|저축)\\]").containsMatchIn(fx.name) &&
                !prevLinkedFixedIds.contains(fx.id) && prevPaidIds.contains(fx.id)
            ) {
                val cat = fixedCatById[fx.id] ?: "여행·취미·기타"
                prevMonthSpentByCat[cat] = (prevMonthSpentByCat[cat] ?: 0L) + fx.amount
            }
        }

        val trendMonths = (5 downTo 0).map { selYm.minusMonths(it.toLong()).toString() }
        val trend = trendMonths.map { m ->
            var inc = 0L
            var exp = 0L
            for (t in allTx) {
                if (t.month != m || t.month < trendStartYm) continue
                if (t.txType == "수입") inc += t.amount
                else if (t.txType == "지출") exp += t.amount
            }
            MonthlyTrend(m, inc, exp)
        }

        val allBudgets = List(bArr.length()) { i ->
            val o = bArr.getJSONObject(i)
            MonthlyBudget(o.getString("id"), o.getString("month"), o.getString("budget_type"), o.getString("category"), o.getLong("target_amount"))
        }
        var monthBudgets = allBudgets.filter { it.month == selYmStr }
        if (monthBudgets.isEmpty() && allBudgets.isNotEmpty()) {
            val fallbackMonth = allBudgets.filter { it.month <= selYmStr }.maxOfOrNull { it.month }
                ?: allBudgets.minOf { it.month }
            monthBudgets = allBudgets.filter { it.month == fallbackMonth }.map {
                it.copy(month = selYmStr)
            }
        }

        val savings = List(sArr.length()) { i ->
            val o = sArr.getJSONObject(i)
            SavingsAccount(
                id = o.getString("id"),
                accountType = o.getString("account_type"),
                owner = o.getString("owner"),
                name = o.getString("name"),
                monthlyDeposit = o.getLong("monthly_deposit"),
                expectedReturn = o.getDouble("expected_return"),
                taxRate = o.getDouble("tax_rate"),
                maturityDate = if (o.isNull("maturity_date")) "" else o.optString("maturity_date", ""),
                currentValue = o.getLong("current_value"),
                priorYearDeposit = o.optLong("prior_year_deposit", 0L),
                priorDepositYear = if (o.isNull("prior_deposit_year")) 0 else o.optInt("prior_deposit_year", 0),
                cashBalance = o.optLong("cash_balance", 0L),
                cashBalanceUsd = o.optDouble("cash_balance_usd", 0.0),
                brokerage = o.optString("brokerage", ""),
                accountMask = o.optString("account_mask", ""),
                openYear = if (o.isNull("open_year")) null else o.optInt("open_year"),
                priorTotalDeposit = o.optLong("prior_total_deposit", 0L)
            )
        }

        val pms = List(pmArr.length()) { i ->
            val o = pmArr.getJSONObject(i)
            PaymentMethod(o.getString("id"), o.getString("name"), o.getString("owner"), o.getString("default_budget"), o.getString("method_type"))
        }

        val ignoredKeys = HashSet<String>()
        for (i in 0 until igArr.length()) {
            ignoredKeys.add(igArr.getJSONObject(i).getString("merchant_key"))
        }
        val excludedKws = List(ekArr.length()) { i ->
            val o = ekArr.getJSONObject(i)
            ExcludedKeyword(o.getString("keyword"), o.optString("note", ""))
        }
        val categoryRules = List(crArr.length()) { i ->
            val o = crArr.getJSONObject(i)
            CategoryRule(
                id = o.getString("id"),
                keyword = o.getString("keyword"),
                txType = o.optString("tx_type", ""),
                category = o.optString("category", ""),
                budgetOverride = o.optString("budget_override", ""),
                displayName = o.optString("display_name", "")
            )
        }
        val rawNotifLogs = List(rlArr.length()) { i ->
            val o = rlArr.getJSONObject(i)
            val recLbl = runCatching { mmDdTimeFmt.format(Instant.parse(o.getString("received_at"))) }.getOrDefault("")
            RawNotifLog(
                id = o.getString("id"),
                receivedAtLabel = recLbl,
                role = o.optString("member_role", ""),
                appPkg = o.optString("app_pkg", ""),
                title = o.optString("title", ""),
                body = o.optString("body", ""),
                result = o.optString("result", "")
            )
        }
        val customCategories = List(ccArr.length()) { i ->
            val o = ccArr.getJSONObject(i)
            CustomCategory(
                id = o.getString("id"),
                txType = o.optString("tx_type", "지출"),
                name = o.getString("name"),
                icon = o.optString("icon", "🏷️")
            )
        }

        val holdings = List(phArr.length()) { i ->
            val o = phArr.getJSONObject(i)
            PortfolioHolding(
                id = o.getString("id"),
                accountId = o.getString("account_id"),
                ticker = o.getString("ticker"),
                market = o.optString("market", "KR"),
                name = o.optString("name", o.getString("ticker")),
                currency = o.optString("currency", "KRW"),
                quantity = o.optDouble("quantity", 0.0),
                avgPrice = o.optDouble("avg_price", 0.0),
                targetWeight = o.optDouble("target_weight", 0.0),
                lastPrice = o.optDouble("last_price", 0.0),
                prevClose = o.optDouble("prev_close", 0.0),
                priceUpdatedAt = if (o.isNull("price_updated_at")) "" else runCatching { mmDdTimeFmt.format(Instant.parse(o.optString("price_updated_at"))) }.getOrDefault(""),
                aliases = o.optString("aliases", "")
            )
        }
        val snapshots = List(psArr.length()) { i ->
            val o = psArr.getJSONObject(i)
            PortfolioSnapshot(
                month = o.getString("month"),
                accountId = o.getString("account_id"),
                investedPrincipal = o.optLong("invested_principal", 0L),
                evalValue = o.optLong("eval_value", 0L),
                unrealizedPl = o.optLong("unrealized_pl", 0L),
                dividendSum = o.optLong("dividend_sum", 0L),
                fxRate = o.optDouble("fx_rate", 1400.0)
            )
        }
        val dividends = List(dlArr.length()) { i ->
            val o = dlArr.getJSONObject(i)
            DividendLog(
                id = o.getString("id"),
                accountId = o.getString("account_id"),
                holdingId = if (o.isNull("holding_id")) "" else o.optString("holding_id", ""),
                paidDate = o.optString("paid_date", ""),
                month = o.optString("month", ""),
                ticker = o.optString("ticker", ""),
                name = o.optString("name", ""),
                currency = o.optString("currency", "KRW"),
                amountNative = o.optDouble("amount_native", 0.0),
                amountKrw = o.optLong("amount_krw", 0L),
                fxRate = o.optDouble("fx_rate", 1.0),
                memo = o.optString("memo", ""),
                source = o.optString("source", "수동")
            )
        }
        val divSchedules = List(dscArr.length()) { i ->
            val o = dscArr.getJSONObject(i)
            val evArr = o.optJSONArray("events_json") ?: JSONArray()
            val evList = List(evArr.length()) { j ->
                val eo = evArr.getJSONObject(j)
                DivScheduleEvent(eo.optString("exDate", ""), eo.optString("month", ""), eo.optDouble("amount", 0.0))
            }
            DividendSchedule(
                symbolKey = o.getString("symbol_key"),
                ticker = o.optString("ticker", ""),
                market = o.optString("market", "KR"),
                currency = o.optString("currency", "KRW"),
                cadence = o.optString("cadence", "없음"),
                annualPerShare = o.optDouble("annual_per_share", 0.0),
                lastAmount = o.optDouble("last_amount", 0.0),
                lastExDate = if (o.isNull("last_ex_date")) "" else o.optString("last_ex_date", ""),
                events = evList
            )
        }

        val pendingInvNotifs = List(inArr.length()) { i ->
            val o = inArr.getJSONObject(i)
            val recLbl = runCatching { mmDdTimeFmt.format(Instant.parse(o.getString("received_at"))) }.getOrDefault("")
            InvestmentNotification(
                id = o.getString("id"),
                receivedAtLabel = recLbl,
                memberRole = o.optString("member_role", session.role),
                eventType = o.optString("event_type", "매수"),
                brokerage = o.optString("brokerage", ""),
                accountHint = o.optString("account_hint", ""),
                matchedAccountId = if (o.isNull("matched_account_id")) "" else o.optString("matched_account_id", ""),
                matchedHoldingId = if (o.isNull("matched_holding_id")) "" else o.optString("matched_holding_id", ""),
                tickerOrName = o.optString("ticker_or_name", ""),
                quantity = o.optDouble("quantity", 0.0),
                unitPrice = o.optDouble("unit_price", 0.0),
                currency = o.optString("currency", "KRW"),
                amountNative = o.optDouble("amount_native", 0.0),
                rawTitle = o.optString("raw_title", ""),
                rawBody = o.optString("raw_body", ""),
                status = o.optString("status", "대기")
            )
        }
        val usdKrwRate = if (fxArr.length() > 0) fxArr.getJSONObject(0).optDouble("rate", 1400.0).takeIf { it > 500.0 } ?: 1400.0 else 1400.0
        val usdKrwUpdatedAt = if (fxArr.length() > 0 && !fxArr.getJSONObject(0).isNull("updated_at")) {
            runCatching { mmDdTimeFmt.format(Instant.parse(fxArr.getJSONObject(0).optString("updated_at"))) }.getOrDefault("")
        } else ""

        val recCandidates = detectRecurringCandidates(allTx.filter { it.txType != "이체" && it.txType != "저축" }, fixed, ignoredKeys)

        val state = DashboardState(
            role = session.role,
            selectedMonth = selYmStr,
            currentMonth = nowYm.toString(),
            monthTx = monthTx,
            unconfirmedTx = unconfirmed,
            monthBudgets = monthBudgets,
            fixedExpenses = fixed,
            savings = savings,
            paymentMethods = pms,
            trend = trend,
            recurringCandidates = recCandidates,
            excludedKeywords = excludedKws,
            categoryRules = categoryRules,
            fixedLogs = fixedLogs,
            prevMonthSpentByCat = prevMonthSpentByCat,
            prevMonthTx = prevMonthTx,
            prevFixedLogs = prevFixedLogs,
            rawNotifLogs = rawNotifLogs,
            customCategories = customCategories,
            yearlySavedByAccount = yearlySavedByAccount,
            cumulativeSavedByAccount = cumulativeSavedByAccount,
            holdings = holdings,
            snapshots = snapshots,
            dividends = dividends,
            divSchedules = divSchedules,
            pendingInvNotifs = pendingInvNotifs,
            usdKrwRate = usdKrwRate,
            usdKrwUpdatedAt = usdKrwUpdatedAt
        )
        cache.saveDashboard(session.role, selYmStr, state)
        state
    }

    private fun detectRecurringCandidates(
        allTx: List<TxItem>,
        fixedExpenses: List<FixedExpense>,
        ignoredKeys: Set<String>
    ): List<RecurringCandidate> {
        val fixedKeys = fixedExpenses.flatMap { f ->
            val fromName = listOfNotNull(
                NotificationParser.normalizeMerchantKey(f.name).replace(Regex("^(수입|이체)"), "").takeIf { it.length >= 2 }
            )
            val fromKws = f.keywordList().mapNotNull { kw ->
                NotificationParser.normalizeMerchantKey(kw.substringBefore("@")).takeIf { it.length >= 2 }
            }
            fromName + fromKws
        }.distinct()
        data class Acc(
            val merchantKey: String,
            val merchant: String,
            val txType: String,
            val budgetType: String,
            val paymentMethod: String,
            val category: String,
            var sumAmt: Long = 0L,
            var count: Int = 0,
            var typicalDay: Int = 1,
            var firstDateStr: String = "",
            var lastDateStr: String = "",
            val distinctDates: MutableSet<String> = mutableSetOf(),
            val distinctMonths: MutableSet<String> = mutableSetOf()
        )
        val groups = linkedMapOf<String, Acc>()
        for (t in allTx) {
            if (t.linkedFixedId.isNotEmpty()) continue
            if (t.amount <= 0L) continue
            val mKey = NotificationParser.normalizeMerchantKey(t.merchant)
            if (mKey.length < 2 || mKey in listOf("미확인가맹점", "수기입력", "미분류")) continue
            if (ignoredKeys.contains(mKey)) continue
            if (fixedKeys.any { fk -> fk == mKey || (fk.length >= 3 && mKey.length >= 3 && (fk.contains(mKey) || mKey.contains(fk))) }) continue

            val gKey = "${t.txType}|$mKey"
            val acc = groups.getOrPut(gKey) {
                Acc(mKey, t.merchant.trim(), t.txType, t.budgetType, t.paymentMethod, t.category)
            }
            acc.sumAmt += kotlin.math.abs(t.amount)
            acc.count += 1
            if (t.dateStr.isNotEmpty()) {
                acc.distinctDates.add(t.dateStr)
                acc.distinctMonths.add(t.month)
                if (acc.firstDateStr.isEmpty() || t.dateStr < acc.firstDateStr) acc.firstDateStr = t.dateStr
                if (t.dateStr > acc.lastDateStr) {
                    acc.lastDateStr = t.dateStr
                    acc.typicalDay = t.dateStr.split("-").getOrNull(2)?.toIntOrNull() ?: 1
                }
            }
        }
        return groups.values
            .filter { acc ->
                if (acc.distinctDates.size < 2 || acc.sumAmt <= 0L) return@filter false
                val daySpan = runCatching {
                    java.time.temporal.ChronoUnit.DAYS.between(
                        java.time.LocalDate.parse(acc.firstDateStr),
                        java.time.LocalDate.parse(acc.lastDateStr)
                    )
                }.getOrDefault(0L)
                daySpan >= 7L
            }
            .map {
                RecurringCandidate(
                    merchantKey = it.merchantKey,
                    merchant = it.merchant,
                    txType = it.txType,
                    budgetType = it.budgetType,
                    paymentMethod = it.paymentMethod,
                    category = it.category,
                    avgAmount = it.sumAmt / it.count,
                    typicalDay = it.typicalDay,
                    count = it.count,
                    lastDateStr = it.lastDateStr
                )
            }
            .sortedWith(compareByDescending<RecurringCandidate> { it.count }.thenByDescending { it.lastDateStr })
            .take(5)
    }

    suspend fun addTransaction(
        dateStr: String,
        budgetType: String,
        txType: String,
        paymentMethod: String,
        merchant: String,
        amount: Long,
        category: String,
        memo: String,
        confirmStatus: String,
        linkedFixedId: String = "",
        linkedSavingsId: String = ""
    ) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val now = Instant.now()
        val occurredIso = if (Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(dateStr)) {
            "${dateStr}T${timeFmt.format(now)}:00+09:00"
        } else {
            now.toString()
        }
        val month = if (dateStr.length >= 7) dateStr.substring(0, 7) else ymFmt.format(now)
        val id = "TX_${idFmt.format(now)}_${UUID.randomUUID().toString().take(4)}"

        // Auto-match fixed expense if positive expense (never treat refunds/cancels as paid!) and not manually linked
        var resolvedFixedId = linkedFixedId
        if (resolvedFixedId.isEmpty() && txType == "지출" && amount > 0L) {
            runCatching {
                val encM = URLEncoder.encode(month, "UTF-8")
                val fxArr = getJsonArray("fixed_expenses?select=id,name,match_keywords,budget_type,owner,payment_method,amount", session.accessToken)
                val logArr = getJsonArray("fixed_expense_logs?select=fixed_id&month=eq.$encM", session.accessToken)
                val doneIds = HashSet<String>()
                for (i in 0 until logArr.length()) doneIds.add(logArr.getJSONObject(i).getString("fixed_id"))
                resolvedFixedId = findMatchingFixedId(
                    fxArr = fxArr,
                    rawHay = "$merchant $memo $paymentMethod",
                    txAmount = kotlin.math.abs(amount),
                    alreadyDoneIds = doneIds,
                    txRole = session.role,
                    txPaymentMethod = paymentMethod
                )
            }
        }

        val obj = JSONObject().apply {
            put("id", id)
            put("occurred_at", occurredIso)
            put("month", month)
            put("member_role", session.role)
            put("budget_type", budgetType)
            put("tx_type", txType)
            put("payment_method", paymentMethod)
            put("merchant", merchant)
            put("amount", amount)
            put("category", category)
            put("memo", memo)
            put("confirm_status", confirmStatus)
            if (resolvedFixedId.isNotEmpty()) put("linked_fixed_id", resolvedFixedId)
            if (linkedSavingsId.isNotEmpty()) put("linked_savings_id", linkedSavingsId)
        }
        postRest("transactions", obj, session.accessToken)

        if (resolvedFixedId.isNotEmpty()) {
            runCatching {
                upsertFixedExpenseLog(resolvedFixedId, month, id, "자동매칭", session.accessToken)
            }
        }
        if (txType == "저축" && linkedSavingsId.isNotEmpty()) {
            runCatching { adjustSavingsCurrentValue(linkedSavingsId, amount, session.accessToken) }
        }
    }

    private fun adjustSavingsCurrentValue(savingsId: String, delta: Long, accessToken: String) {
        val enc = URLEncoder.encode(savingsId, "UTF-8")
        val arr = getJsonArray("savings_accounts?select=account_type,current_value,cash_balance&id=eq.$enc&limit=1", accessToken)
        if (arr.length() == 0) return
        val o = arr.getJSONObject(0)
        val accType = o.optString("account_type", "")
        val hasHoldings = LedgerConstants.isInvestAccount(accType) &&
            runCatching { getJsonArray("portfolio_holdings?select=id&account_id=eq.$enc&limit=1", accessToken).length() > 0 }.getOrDefault(false)
        if (hasHoldings) {
            val curCash = o.optLong("cash_balance", 0L)
            val nextCash = (curCash + delta).coerceAtLeast(0L)
            patchRest("savings_accounts?id=eq.$enc", JSONObject().apply { put("cash_balance", nextCash) }, accessToken)
        } else {
            val cur = o.optLong("current_value", 0L)
            val next = (cur + delta).coerceAtLeast(0L)
            patchRest("savings_accounts?id=eq.$enc", JSONObject().apply { put("current_value", next) }, accessToken)
        }
    }

    /**
     * Checks keyword match while preventing short ASCII collisions (e.g., "KT" matching "SKT").
     */
    private fun matchesFixedKeyword(rawHayOriginal: String, compactHayLower: String, kwRawLower: String): Boolean {
        val kwCompact = kwRawLower.replace(Regex("\\s+"), "")
        if (kwCompact.length < 2) return false
        val isShortAscii = kwCompact.length <= 3 && Regex("^[a-z]+$").matches(kwCompact)
        return if (isShortAscii) {
            // Require non-ASCII-letter boundaries so "kt" matches "KT통신", "(KT)", "KT 55000" but NOT "SKT"
            val pattern = Regex("(?<![a-z])${Regex.escape(kwCompact)}(?![a-z])", RegexOption.IGNORE_CASE)
            pattern.containsMatchIn(rawHayOriginal)
        } else {
            compactHayLower.contains(kwCompact)
        }
    }

    /**
     * Supports:
     * - "관리비"               -> matches keyword with ANY amount
     * - "비바리퍼블리카@5900"   -> matches keyword ONLY when abs(txAmount) == 5900
     * - "통신비@80000~5000"    -> matches keyword when abs(txAmount) within 80000 ± 5000
     * Uses longest-keyword-first priority + ASCII word-boundary checks + owner/payment_method/amount tie-breaking.
     * Skips [수입]/[이체] items, spouse personal allowances, and fixed expenses already marked paid in the same month.
     */
    private fun findMatchingFixedId(
        fxArr: JSONArray,
        rawHay: String,
        txAmount: Long,
        alreadyDoneIds: Set<String> = emptySet(),
        txRole: String = "",
        txPaymentMethod: String = ""
    ): String {
        val hay = rawHay.lowercase().replace(Regex("\\s+"), "")
        if (hay.isEmpty()) return ""
        val absAmt = kotlin.math.abs(txAmount)
        val pmCompact = txPaymentMethod.lowercase().replace(Regex("\\s+"), "")
        val spouseAllow = if (txRole.isNotBlank()) LedgerConstants.otherAllowance(txRole) else ""

        data class MatchCandidate(val id: String, val specificity: Int)
        val matches = mutableListOf<MatchCandidate>()

        for (i in 0 until fxArr.length()) {
            val o = fxArr.getJSONObject(i)
            val id = o.getString("id")
            if (alreadyDoneIds.contains(id)) continue

            val fxName = o.optString("name", "")
            if (Regex("^\\[(수입|이체|저축)\\]").containsMatchIn(fxName)) continue
            val fxBudget = o.optString("budget_type", "")
            if (spouseAllow.isNotEmpty() && fxBudget == spouseAllow) continue

            val fxOwner = o.optString("owner", "")
            val fxPmCompact = o.optString("payment_method", "").lowercase().replace(Regex("\\s+"), "")
            val fxAmt = o.optLong("amount", 0L)
            var contextBonus = 0
            if (txRole.isNotBlank() && fxOwner == txRole) contextBonus += 25
            if (pmCompact.isNotEmpty() && fxPmCompact.isNotEmpty() &&
                (pmCompact == fxPmCompact || pmCompact.contains(fxPmCompact) || fxPmCompact.contains(pmCompact))
            ) contextBonus += 20
            if (fxAmt > 0L) {
                val diff = kotlin.math.abs(absAmt - fxAmt)
                if (diff == 0L) contextBonus += 30
                else if (diff <= maxOf(1000L, (fxAmt * 0.05).toLong())) contextBonus += 15
            }

            val kwRaw = o.optString("match_keywords", "")
            val tokens = kwRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            if (tokens.isNotEmpty()) {
                for (rawTok in tokens) {
                    val atIdx = rawTok.indexOf('@')
                    if (atIdx >= 0) {
                        val kwPart = rawTok.substring(0, atIdx).lowercase().replace(Regex("\\s+"), "")
                        val amtSpec = rawTok.substring(atIdx + 1).replace(",", "").replace("원", "").trim()
                        if (!matchesFixedKeyword(rawHay, hay, kwPart)) continue
                        if (amtSpec.contains('~')) {
                            val target = amtSpec.substringBefore('~').toLongOrNull() ?: continue
                            val tol = amtSpec.substringAfter('~').toLongOrNull() ?: 0L
                            if (kotlin.math.abs(absAmt - target) <= tol) {
                                matches.add(MatchCandidate(id, kwPart.length * 10 + 50 + contextBonus))
                            }
                        } else {
                            val target = amtSpec.toLongOrNull() ?: continue
                            if (absAmt == target) {
                                matches.add(MatchCandidate(id, kwPart.length * 10 + 100 + contextBonus))
                            }
                        }
                    } else {
                        val kwPart = rawTok.lowercase().replace(Regex("\\s+"), "")
                        if (matchesFixedKeyword(rawHay, hay, kwPart)) {
                            matches.add(MatchCandidate(id, kwPart.length * 10 + contextBonus))
                        }
                    }
                }
            } else {
                val cleanName = fxName
                    .replace(Regex("^\\[(수입|이체|지출|저축)\\]\\s*"), "")
                    .trim().lowercase().replace(Regex("\\s+"), "")
                if (matchesFixedKeyword(rawHay, hay, cleanName)) {
                    matches.add(MatchCandidate(id, cleanName.length * 10 + contextBonus))
                }
            }
        }
        return matches.maxByOrNull { it.specificity }?.id ?: ""
    }

    /**
     * When a user manually links a transaction to a fixed expense whose match_keywords is empty,
     * auto-register "merchant@amount" so next month only that exact payment auto-matches!
     */
    suspend fun ensureFixedMatchKeywordIfEmpty(
        fixedId: String,
        merchant: String,
        absAmount: Long
    ): String? = withContext(Dispatchers.IO) {
        val cleanMerch = merchant.trim()
        if (fixedId.isBlank() || cleanMerch.length < 2 || absAmount <= 0L) return@withContext null
        val session = ensureValidSession()
        val enc = URLEncoder.encode(fixedId, "UTF-8")
        val arr = getJsonArray("fixed_expenses?select=id,match_keywords&id=eq.$enc&limit=1", session.accessToken)
        if (arr.length() == 0) return@withContext null
        val curKw = arr.getJSONObject(0).optString("match_keywords", "").trim()
        if (curKw.isNotEmpty()) return@withContext null
        val rule = "$cleanMerch@$absAmount"
        patchRest(
            "fixed_expenses?id=eq.$enc",
            JSONObject().apply { put("match_keywords", rule) },
            session.accessToken
        )
        rule
    }

    private fun upsertFixedExpenseLog(
        fixedId: String,
        month: String,
        txId: String?,
        source: String,
        accessToken: String
    ) {
        val obj = JSONObject().apply {
            put("fixed_id", fixedId)
            put("month", month)
            if (!txId.isNullOrBlank()) put("tx_id", txId) else put("tx_id", JSONObject.NULL)
            put("source", source)
            put("paid_at", Instant.now().toString())
        }
        postRest(
            "fixed_expense_logs?on_conflict=fixed_id,month",
            obj,
            accessToken,
            "resolution=merge-duplicates,return=minimal"
        )
    }

    suspend fun toggleFixedExpenseForMonth(fixedId: String, month: String, nextPaid: Boolean) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        if (nextPaid) {
            upsertFixedExpenseLog(fixedId, month, null, "수동", session.accessToken)
        } else {
            val encId = URLEncoder.encode(fixedId, "UTF-8")
            val encM = URLEncoder.encode(month, "UTF-8")
            deleteRest("fixed_expense_logs?fixed_id=eq.$encId&month=eq.$encM", session.accessToken)
        }
    }

    suspend fun fetchMonthBudgets(month: String): List<MonthlyBudget> = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val encM = URLEncoder.encode(month, "UTF-8")
        val arr = getJsonArray("monthly_budgets?select=*&month=eq.$encM", session.accessToken)
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            MonthlyBudget(o.getString("id"), o.getString("month"), o.getString("budget_type"), o.getString("category"), o.getLong("target_amount"))
        }
    }

    suspend fun updateTransaction(id: String, patch: Map<String, Any>) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val encoded = URLEncoder.encode(id, "UTF-8")

        // Snapshot previous tx state to keep fixed_expense_logs & savings_accounts.current_value in sync
        val oldObj = runCatching {
            val arr = getJsonArray(
                "transactions?select=tx_type,amount,month,linked_fixed_id,linked_savings_id&id=eq.$encoded&limit=1",
                session.accessToken
            )
            if (arr.length() > 0) arr.getJSONObject(0) else null
        }.getOrNull()

        val obj = JSONObject()
        patch.forEach { (k, v) ->
            if ((k == "linked_fixed_id" || k == "linked_savings_id") && (v == "" || (v is String && v.isBlank()))) {
                obj.put(k, JSONObject.NULL)
            } else {
                obj.put(k, v)
            }
        }
        if (oldObj != null) {
            val oldTypeCheck = oldObj.optString("tx_type", "")
            val newTypeCheck = if (patch.containsKey("tx_type")) patch["tx_type"]?.toString().orEmpty() else oldTypeCheck
            val oldFixedCheck = if (oldObj.isNull("linked_fixed_id")) "" else oldObj.optString("linked_fixed_id", "")
            if (newTypeCheck != "지출" && oldFixedCheck.isNotEmpty()) {
                obj.put("linked_fixed_id", JSONObject.NULL)
            }
        }
        patchRest("transactions?id=eq.$encoded", obj, session.accessToken)

        if (oldObj != null) {
            val oldType = oldObj.optString("tx_type", "")
            val oldAmt = oldObj.optLong("amount", 0L)
            val oldMonth = oldObj.optString("month", "")
            val oldFixed = if (oldObj.isNull("linked_fixed_id")) "" else oldObj.optString("linked_fixed_id", "")
            val oldSav = if (oldObj.isNull("linked_savings_id")) "" else oldObj.optString("linked_savings_id", "")

            val newType = if (patch.containsKey("tx_type")) patch["tx_type"]?.toString().orEmpty() else oldType
            val newAmt = if (patch.containsKey("amount")) (patch["amount"] as? Number)?.toLong() ?: oldAmt else oldAmt
            val newMonth = if (patch.containsKey("month")) patch["month"]?.toString().orEmpty() else oldMonth
            val newFixed = if (patch.containsKey("linked_fixed_id")) {
                val v = patch["linked_fixed_id"]
                if (v == null || v == JSONObject.NULL) "" else v.toString()
            } else oldFixed
            val newSav = if (patch.containsKey("linked_savings_id")) {
                val v = patch["linked_savings_id"]
                if (v == null || v == JSONObject.NULL) "" else v.toString()
            } else oldSav

            // Sync fixed_expense_logs
            if (oldFixed != newFixed || oldMonth != newMonth || (newType != "지출" && oldFixed.isNotEmpty())) {
                if (oldFixed.isNotEmpty()) {
                    runCatching {
                        deleteRest("fixed_expense_logs?tx_id=eq.$encoded", session.accessToken)
                    }
                }
            }
            if (newType == "지출" && newFixed.isNotEmpty() && newMonth.isNotEmpty()) {
                runCatching {
                    upsertFixedExpenseLog(newFixed, newMonth, id, "수동연결", session.accessToken)
                }
            }

            // Sync savings_accounts.current_value
            val oldEffSav = if (oldType == "저축") oldSav else ""
            val newEffSav = if (newType == "저축") newSav else ""
            if (oldEffSav != newEffSav || (oldEffSav.isNotEmpty() && oldAmt != newAmt)) {
                if (oldEffSav.isNotEmpty() && oldEffSav == newEffSav) {
                    runCatching { adjustSavingsCurrentValue(oldEffSav, newAmt - oldAmt, session.accessToken) }
                } else {
                    if (oldEffSav.isNotEmpty()) {
                        runCatching { adjustSavingsCurrentValue(oldEffSav, -oldAmt, session.accessToken) }
                    }
                    if (newEffSav.isNotEmpty()) {
                        runCatching { adjustSavingsCurrentValue(newEffSav, newAmt, session.accessToken) }
                    }
                }
            }
        } else {
            val newType = patch["tx_type"]?.toString().orEmpty()
            val newFixed = patch["linked_fixed_id"]?.let { if (it == JSONObject.NULL) "" else it.toString() }.orEmpty()
            val newMonth = patch["month"]?.toString().orEmpty()
            if ((newType.isEmpty() || newType == "지출") && newFixed.isNotEmpty() && newMonth.isNotEmpty()) {
                runCatching {
                    upsertFixedExpenseLog(newFixed, newMonth, id, "수동연결", session.accessToken)
                }
            }
        }
    }

    suspend fun deleteTransaction(id: String) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val encoded = URLEncoder.encode(id, "UTF-8")
        // Snapshot savings linkage first, then delete the transaction BEFORE mutating related rows
        // so an RLS/network failure on transactions DELETE never corrupts balances or fixed logs.
        val savingsRevert = runCatching {
            val arr = getJsonArray("transactions?select=tx_type,amount,linked_savings_id&id=eq.$encoded&limit=1", session.accessToken)
            if (arr.length() > 0) {
                val o = arr.getJSONObject(0)
                val ls = if (o.isNull("linked_savings_id")) "" else o.optString("linked_savings_id", "")
                if (o.optString("tx_type") == "저축" && ls.isNotEmpty()) {
                    ls to -o.optLong("amount", 0L)
                } else null
            } else null
        }.getOrNull()
        deleteRest("transactions?id=eq.$encoded", session.accessToken)
        runCatching { deleteRest("fixed_expense_logs?tx_id=eq.$encoded", session.accessToken) }
        if (savingsRevert != null) {
            runCatching { adjustSavingsCurrentValue(savingsRevert.first, savingsRevert.second, session.accessToken) }
        }
    }

    suspend fun toggleFixedExpense(id: String, nextStatus: String) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val encoded = URLEncoder.encode(id, "UTF-8")
        patchRest("fixed_expenses?id=eq.$encoded", JSONObject().apply { put("status", nextStatus) }, session.accessToken)
    }

    suspend fun resetAllFixedExpenses() = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        patchRest("fixed_expenses?status=eq.완료", JSONObject().apply { put("status", "미납") }, session.accessToken)
    }

    suspend fun saveMonthlyBudgets(
        month: String,
        entries: List<Triple<String, String, Long>>
    ) = coroutineScope {
        val session = ensureValidSession()
        val encodedMonth = URLEncoder.encode(month, "UTF-8")
        val existingArr = withContext(Dispatchers.IO) {
            getJsonArray("monthly_budgets?select=id,budget_type,category&month=eq.$encodedMonth", session.accessToken)
        }
        val existingMap = mutableMapOf<String, String>()
        for (i in 0 until existingArr.length()) {
            val o = existingArr.getJSONObject(i)
            existingMap["${o.getString("budget_type")}|${o.getString("category")}"] = o.getString("id")
        }
        val jobs = entries.map { (budgetType, category, targetAmount) ->
            async(Dispatchers.IO) {
                val existingId = existingMap["$budgetType|$category"]
                if (existingId != null) {
                    val encodedId = URLEncoder.encode(existingId, "UTF-8")
                    patchRest(
                        "monthly_budgets?id=eq.$encodedId",
                        JSONObject().apply { put("target_amount", targetAmount.coerceAtLeast(0L)) },
                        session.accessToken
                    )
                } else {
                    val obj = JSONObject().apply {
                        put("id", "BG_${UUID.randomUUID().toString().take(8)}")
                        put("month", month)
                        put("budget_type", budgetType)
                        put("category", category)
                        put("target_amount", targetAmount.coerceAtLeast(0L))
                    }
                    postRest("monthly_budgets", obj, session.accessToken)
                }
            }
        }
        jobs.forEach { it.await() }
    }

    suspend fun saveFixedExpense(item: FixedExpense, isNew: Boolean) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val id = if (isNew || item.id.isBlank()) "FX_${UUID.randomUUID().toString().take(6)}" else item.id
        val obj = JSONObject().apply {
            put("id", id)
            put("name", item.name.trim())
            put("budget_type", item.budgetType)
            put("pay_day", item.payDay.coerceIn(0, 31))
            put("amount", kotlin.math.abs(item.amount))
            put("payment_method", item.paymentMethod.trim())
            put("status", item.status.ifBlank { "미납" })
            put("match_keywords", item.matchKeywords.trim())
            if (isNew) put("owner", session.role)
        }
        if (isNew || item.id.isBlank()) {
            postRest("fixed_expenses", obj, session.accessToken)
        } else {
            val encoded = URLEncoder.encode(id, "UTF-8")
            patchRest("fixed_expenses?id=eq.$encoded", obj, session.accessToken)
        }
    }

    suspend fun deleteFixedExpense(id: String) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val encoded = URLEncoder.encode(id, "UTF-8")
        // Unlink any transactions pointing to this fixed expense so they never vanish from cashflow totals
        runCatching {
            patchRest("transactions?linked_fixed_id=eq.$encoded", JSONObject().apply { put("linked_fixed_id", JSONObject.NULL) }, session.accessToken)
        }
        runCatching { deleteRest("fixed_expense_logs?fixed_id=eq.$encoded", session.accessToken) }
        deleteRest("fixed_expenses?id=eq.$encoded", session.accessToken)
    }

    suspend fun savePaymentMethod(item: PaymentMethod, isNew: Boolean) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val id = if (isNew || item.id.isBlank()) "PM_${UUID.randomUUID().toString().take(6)}" else item.id
        val obj = JSONObject().apply {
            put("id", id)
            put("name", item.name.trim())
            put("owner", item.owner)
            put("default_budget", item.defaultBudget)
            put("method_type", item.type)
        }
        if (isNew || item.id.isBlank()) {
            postRest("payment_methods", obj, session.accessToken)
        } else {
            val encoded = URLEncoder.encode(id, "UTF-8")
            patchRest("payment_methods?id=eq.$encoded", obj, session.accessToken)
        }
    }

    suspend fun deletePaymentMethod(id: String) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val encoded = URLEncoder.encode(id, "UTF-8")
        deleteRest("payment_methods?id=eq.$encoded", session.accessToken)
    }

    suspend fun saveCategoryRule(item: CategoryRule, isNew: Boolean) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val id = if (isNew || item.id.isBlank()) "RL_${UUID.randomUUID().toString().take(6)}" else item.id
        val obj = JSONObject().apply {
            put("id", id)
            put("keyword", item.keyword.trim())
            put("tx_type", item.txType)
            put("category", item.category)
            put("budget_override", item.budgetOverride)
            put("display_name", item.displayName.trim())
        }
        if (isNew || item.id.isBlank()) {
            postRest("category_rules", obj, session.accessToken)
        } else {
            val encoded = URLEncoder.encode(id, "UTF-8")
            patchRest("category_rules?id=eq.$encoded", obj, session.accessToken)
        }
    }

    suspend fun upsertMerchantAliasRule(
        keywordRaw: String,
        displayName: String,
        txType: String,
        category: String,
        budgetOverride: String = ""
    ) = withContext(Dispatchers.IO) {
        val kw = keywordRaw.trim()
        val kwNorm = kw.lowercase().replace(Regex("\\s+"), "")
        val genericSkip = setOf("수기입력", "미확인가맹점", "인터넷상거래", "카드결제", "승인내역", "일시불", "할부")
        if (kw.length < 2 || kwNorm in genericSkip) return@withContext
        val cleanBudget = budgetOverride.trim()
        val session = ensureValidSession()
        val arr = getJsonArray("category_rules?select=id,keyword", session.accessToken)
        var foundId: String? = null
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val existingNorm = o.optString("keyword", "").lowercase().replace(Regex("\\s+"), "")
            if (existingNorm == kwNorm) {
                foundId = o.getString("id")
                break
            }
        }
        if (foundId != null) {
            val enc = URLEncoder.encode(foundId, "UTF-8")
            patchRest(
                "category_rules?id=eq.$enc",
                JSONObject().apply {
                    put("tx_type", txType)
                    put("category", category)
                    put("display_name", displayName.trim())
                    if (cleanBudget.isNotEmpty()) put("budget_override", cleanBudget)
                },
                session.accessToken
            )
        } else {
            postRest(
                "category_rules",
                JSONObject().apply {
                    put("id", "RL_${UUID.randomUUID().toString().take(6)}")
                    put("keyword", kw)
                    put("tx_type", txType)
                    put("category", category)
                    put("budget_override", cleanBudget)
                    put("display_name", displayName.trim())
                },
                session.accessToken
            )
        }
    }

    suspend fun deleteCategoryRule(id: String) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val encoded = URLEncoder.encode(id, "UTF-8")
        deleteRest("category_rules?id=eq.$encoded", session.accessToken)
    }

    suspend fun addCustomCategory(txType: String, name: String, icon: String = "🏷️") = withContext(Dispatchers.IO) {
        val clean = name.trim()
        require(clean.isNotEmpty()) { "카테고리 이름을 입력해 주세요." }
        val session = ensureValidSession()
        val obj = JSONObject().apply {
            put("id", "CC_${UUID.randomUUID().toString().take(8)}")
            put("tx_type", if (txType == "수입") "수입" else "지출")
            put("name", clean)
            put("icon", icon.trim().ifEmpty { "🏷️" })
        }
        postRest(
            "custom_categories?on_conflict=tx_type,name",
            obj,
            session.accessToken,
            "resolution=ignore-duplicates,return=minimal"
        )
    }

    suspend fun deleteCustomCategory(id: String) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val encoded = URLEncoder.encode(id, "UTF-8")
        deleteRest("custom_categories?id=eq.$encoded", session.accessToken)
    }

    suspend fun saveSavingsAccount(item: SavingsAccount, isNew: Boolean) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        // Respect caller-provided item.id even when isNew == true (for FK references like onSaveWithHoldings)
        val id = item.id.ifBlank { "SV_${UUID.randomUUID().toString().take(6)}" }
        val obj = JSONObject().apply {
            put("id", id)
            put("account_type", item.accountType)
            put("owner", item.owner)
            put("name", item.name)
            put("monthly_deposit", item.monthlyDeposit.coerceAtLeast(0L))
            put("expected_return", if (item.expectedReturn.isFinite()) item.expectedReturn else 0.0)
            put("tax_rate", if (item.taxRate.isFinite()) item.taxRate.coerceIn(0.0, 100.0) else 0.0)
            if (item.maturityDate.isBlank()) put("maturity_date", JSONObject.NULL) else put("maturity_date", item.maturityDate)
            put("current_value", item.currentValue.coerceAtLeast(0L))
            put("prior_year_deposit", item.priorYearDeposit.coerceAtLeast(0L))
            put("prior_deposit_year", item.priorDepositYear)
            put("cash_balance", item.cashBalance.coerceAtLeast(0L))
            put("cash_balance_usd", item.cashBalanceUsd.coerceAtLeast(0.0))
            put("brokerage", item.brokerage.trim())
            put("account_mask", item.accountMask.trim())
            if (item.openYear != null && item.openYear > 2000) put("open_year", item.openYear) else put("open_year", JSONObject.NULL)
            put("prior_total_deposit", item.priorTotalDeposit.coerceAtLeast(0L))
        }
        if (isNew || item.id.isBlank()) {
            postRest("savings_accounts", obj, session.accessToken)
        } else {
            val encoded = URLEncoder.encode(id, "UTF-8")
            patchRest("savings_accounts?id=eq.$encoded", obj, session.accessToken)
        }
    }

    suspend fun saveHolding(item: PortfolioHolding, isNew: Boolean) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val id = if (isNew || item.id.isBlank()) "HD_${UUID.randomUUID().toString().take(8)}" else item.id
        val normalizedTicker = LedgerConstants.normalizeTicker(item.ticker)
        require(normalizedTicker.isNotEmpty()) { "종목코드/티커를 입력해 주세요." }
        if (item.market == "KR" && !LedgerConstants.isValidKrTicker(normalizedTicker)) {
            throw IllegalArgumentException("국내 종목코드는 6자리 KRX 코드여야 합니다. (예: 005930, 0091C0)")
        }
        val obj = JSONObject().apply {
            put("id", id)
            put("account_id", item.accountId)
            put("ticker", normalizedTicker)
            put("market", when (item.market) { "US" -> "US"; "CRYPTO" -> "CRYPTO"; else -> "KR" })
            put("name", item.name.trim().ifBlank { normalizedTicker })
            put("currency", if (item.market == "US") "USD" else item.currency.ifBlank { "KRW" })
            put("quantity", item.quantity.coerceAtLeast(0.0))
            put("avg_price", item.avgPrice.coerceAtLeast(0.0))
            put("target_weight", item.targetWeight.coerceIn(0.0, 100.0))
            if (item.lastPrice > 0.0) put("last_price", item.lastPrice)
            if (item.prevClose > 0.0) put("prev_close", item.prevClose)
            put("aliases", item.aliases.trim())
            put("updated_at", Instant.now().toString())
        }
        if (isNew || item.id.isBlank()) {
            postRest("portfolio_holdings", obj, session.accessToken)
        } else {
            val enc = URLEncoder.encode(id, "UTF-8")
            patchRest("portfolio_holdings?id=eq.$enc", obj, session.accessToken)
        }
    }

    suspend fun deleteHolding(id: String) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val enc = URLEncoder.encode(id, "UTF-8")
        deleteRest("portfolio_holdings?id=eq.$enc", session.accessToken)
    }

    suspend fun addDividendLog(item: DividendLog) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val id = item.id.ifBlank { "DV_${UUID.randomUUID().toString().take(8)}" }
        val obj = JSONObject().apply {
            put("id", id)
            put("account_id", item.accountId)
            if (item.holdingId.isNotBlank()) put("holding_id", item.holdingId) else put("holding_id", JSONObject.NULL)
            put("paid_date", item.paidDate)
            put("month", item.paidDate.take(7))
            put("ticker", item.ticker.trim().uppercase())
            put("name", item.name.trim())
            put("currency", if (item.currency == "USD") "USD" else "KRW")
            put("amount_native", item.amountNative.coerceAtLeast(0.0))
            put("amount_krw", item.amountKrw.coerceAtLeast(0L))
            put("fx_rate", item.fxRate)
            put("memo", item.memo.trim())
            put("source", item.source.ifBlank { "수동" })
        }
        postRest("dividend_logs", obj, session.accessToken)
    }

    suspend fun deleteDividendLog(id: String) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val enc = URLEncoder.encode(id, "UTF-8")
        deleteRest("dividend_logs?id=eq.$enc", session.accessToken)
    }

    suspend fun lookupTickerQuote(ticker: String, market: String): QuoteFetchItem? = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val clean = LedgerConstants.normalizeTicker(ticker)
        if (clean.isEmpty()) return@withContext null
        val payload = JSONObject().apply {
            put("tickers", JSONArray().put(JSONObject().apply {
                put("ticker", clean)
                put("market", market)
            }))
            put("includeFx", false)
            put("force", true)
        }
        val req = Request.Builder()
            .url("$baseUrl/functions/v1/stock-quotes")
            .addHeader("apikey", apiKey)
            .addHeader("Authorization", "Bearer ${session.accessToken}")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext null
            val j = JSONObject(resp.body?.string().orEmpty())
            val arr = j.optJSONArray("quotes") ?: return@withContext null
            if (arr.length() == 0) return@withContext null
            val o = arr.getJSONObject(0)
            if (!o.optBoolean("ok", false)) return@withContext null
            QuoteFetchItem(
                ticker = o.optString("ticker", clean),
                market = o.optString("market", market),
                name = o.optString("name", clean),
                price = o.optDouble("price", 0.0),
                prevClose = o.optDouble("prevClose", 0.0),
                currency = o.optString("currency", if (market == "US") "USD" else "KRW"),
                ok = true
            )
        }
    }

    suspend fun searchTicker(query: String, market: String = "ALL"): List<TickerSearchHit> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        val session = ensureValidSession()
        val payload = JSONObject().apply {
            put("action", "search")
            put("query", clean)
            put("market", market)
        }
        val req = Request.Builder()
            .url("$baseUrl/functions/v1/stock-quotes")
            .addHeader("apikey", apiKey)
            .addHeader("Authorization", "Bearer ${session.accessToken}")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext emptyList()
            val j = JSONObject(resp.body?.string().orEmpty())
            val arr = j.optJSONArray("results") ?: return@withContext emptyList()
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                TickerSearchHit(
                    ticker = o.optString("ticker", ""),
                    market = o.optString("market", "KR"),
                    name = o.optString("name", ""),
                    currency = o.optString("currency", "KRW"),
                    exchange = o.optString("exchange", "")
                )
            }
        }
    }

    suspend fun parsePortfolioScreenshot(imageBase64: String, mimeType: String = "image/jpeg"): ScreenshotParseResult = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val payload = JSONObject().apply {
            put("imageBase64", imageBase64)
            put("mimeType", mimeType)
            put("marketHint", "AUTO")
        }
        val req = Request.Builder()
            .url("$baseUrl/functions/v1/parse-portfolio-screenshot")
            .addHeader("apikey", apiKey)
            .addHeader("Authorization", "Bearer ${session.accessToken}")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val j = runCatching { JSONObject(raw) }.getOrNull() ?: return@withContext ScreenshotParseResult(ok = false, error = "응답 해석 실패 (${resp.code})")
            if (!j.optBoolean("ok", false)) {
                return@withContext ScreenshotParseResult(
                    ok = false,
                    code = j.optString("code", ""),
                    error = j.optString("error", "분석 실패 (${resp.code})")
                )
            }
            val arr = j.optJSONArray("holdings") ?: JSONArray()
            val list = List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                val mk = when (o.optString("market", "KR").uppercase()) { "US" -> "US"; "CRYPTO" -> "CRYPTO"; else -> "KR" }
                ExtractedHoldingDraft(
                    name = o.optString("name", ""),
                    ticker = LedgerConstants.normalizeTicker(o.optString("ticker", "")),
                    market = mk,
                    currency = if (mk == "US") "USD" else o.optString("currency", "KRW"),
                    quantity = o.optDouble("quantity", 0.0),
                    avgPrice = o.optDouble("avg_price", 0.0),
                    currentPrice = o.optDouble("current_price", 0.0),
                    checked = true,
                    tickerUnresolved = o.optBoolean("ticker_unresolved", false)
                )
            }
            ScreenshotParseResult(
                ok = true,
                brokerage = j.optString("brokerage", ""),
                accountType = j.optString("account_type", "일반주식").takeIf { it in LedgerConstants.SAVINGS_TYPES } ?: "일반주식",
                accountName = j.optString("account_name", ""),
                accountMask = j.optString("account_mask", ""),
                cashBalanceKrw = j.optLong("cash_balance_krw", 0L),
                cashBalanceUsd = j.optDouble("cash_balance_usd", 0.0),
                totalValueKrw = j.optLong("total_value_krw", 0L),
                holdings = list
            )
        }
    }

    suspend fun bulkImportHoldings(
        accountId: String,
        drafts: List<ExtractedHoldingDraft>,
        existingHoldings: List<PortfolioHolding>,
        account: SavingsAccount?,
        cashBalanceKrw: Long?,
        cashBalanceUsd: Double? = null,
        brokerageHint: String,
        accountMaskHint: String
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val checkedDrafts = drafts.filter { it.checked }
        // Validate ALL checked KR drafts BEFORE inserting any row so a bad later row never leaves partial imports
        for (d in checkedDrafts) {
            val tk = LedgerConstants.normalizeTicker(d.ticker)
            if (d.market == "KR" && !LedgerConstants.isValidKrTicker(tk)) {
                throw IllegalArgumentException("'${d.name}'의 6자리 KRX 종목코드가 확인되지 않았습니다. 검색으로 코드를 지정한 뒤 등록해 주세요.")
            }
        }
        val accH = existingHoldings.filter { it.accountId == accountId }
        var added = 0
        var updated = 0
        for (d in checkedDrafts) {
            val tk = LedgerConstants.normalizeTicker(d.ticker)
            val finalTk = tk.ifBlank { LedgerConstants.normalizeTicker(d.name).take(12) }
            if (finalTk.isEmpty()) continue
            val existing = accH.firstOrNull { it.ticker.equals(finalTk, true) && it.market == d.market }
            val item = PortfolioHolding(
                id = existing?.id.orEmpty(),
                accountId = accountId,
                ticker = finalTk,
                market = d.market,
                name = d.name.ifBlank { finalTk },
                currency = if (d.market == "US") "USD" else d.currency.ifBlank { "KRW" },
                quantity = d.quantity,
                avgPrice = d.avgPrice,
                targetWeight = existing?.targetWeight ?: 0.0,
                lastPrice = if (d.currentPrice > 0.0) d.currentPrice else (existing?.lastPrice ?: 0.0),
                prevClose = existing?.prevClose ?: 0.0,
                aliases = existing?.aliases.orEmpty()
            )
            saveHolding(item, isNew = existing == null)
            if (existing == null) added++ else updated++
        }
        val patch = JSONObject()
        if (cashBalanceKrw != null && cashBalanceKrw > 0L) patch.put("cash_balance", cashBalanceKrw)
        if (cashBalanceUsd != null && cashBalanceUsd > 0.0) patch.put("cash_balance_usd", cashBalanceUsd)
        if (account != null && account.brokerage.isBlank() && brokerageHint.isNotBlank()) patch.put("brokerage", brokerageHint)
        if (account != null && account.accountMask.isBlank() && accountMaskHint.isNotBlank()) patch.put("account_mask", accountMaskHint)
        if (patch.length() > 0) {
            val enc = URLEncoder.encode(accountId, "UTF-8")
            patchRest("savings_accounts?id=eq.$enc", patch, session.accessToken)
        }
        added to updated
    }

    suspend fun refreshPortfolioQuotes(
        holdings: List<PortfolioHolding>,
        accounts: List<SavingsAccount>,
        dividends: List<DividendLog>,
        force: Boolean = false
    ): String = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val tickerArr = JSONArray()
        val uniquePairs = holdings.map { it.ticker.uppercase() to it.market }.distinct()
        uniquePairs.forEach { (tk, mk) ->
            tickerArr.put(JSONObject().apply { put("ticker", tk); put("market", mk) })
        }
        val payload = JSONObject().apply {
            put("tickers", tickerArr)
            put("includeFx", true)
            put("force", force)
        }
        val req = Request.Builder()
            .url("$baseUrl/functions/v1/stock-quotes")
            .addHeader("apikey", apiKey)
            .addHeader("Authorization", "Bearer ${session.accessToken}")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        val respJson = http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("시세 조회 오류 (${resp.code})")
            JSONObject(raw)
        }

        val nowIso = Instant.now().toString()
        val fxObj = respJson.optJSONObject("fx")
        var fxRate = 1400.0
        if (fxObj != null && fxObj.optDouble("rate", 0.0) > 500.0) {
            fxRate = fxObj.optDouble("rate")
            runCatching {
                postRest(
                    "fx_rates?on_conflict=pair",
                    JSONObject().apply { put("pair", "USDKRW"); put("rate", fxRate); put("updated_at", nowIso) },
                    session.accessToken,
                    "resolution=merge-duplicates,return=minimal"
                )
            }
        }

        val qArr = respJson.optJSONArray("quotes") ?: JSONArray()
        val qMap = mutableMapOf<String, QuoteFetchItem>()
        for (i in 0 until qArr.length()) {
            val o = qArr.getJSONObject(i)
            if (o.optBoolean("ok", false)) {
                val item = QuoteFetchItem(
                    ticker = o.getString("ticker").uppercase(),
                    market = o.optString("market", "KR"),
                    name = o.optString("name", ""),
                    price = o.optDouble("price", 0.0),
                    prevClose = o.optDouble("prevClose", 0.0),
                    currency = o.optString("currency", "KRW"),
                    ok = true
                )
                qMap["${item.market}:${item.ticker}"] = item
            }
        }

        val otherRole = LedgerConstants.otherRole(session.role)
        val accMap = accounts.associateBy { it.id }
        var updatedCount = 0
        val updatedHoldings = holdings.map { h ->
            val q = qMap["${h.market}:${h.ticker.uppercase()}"]
            if (q != null) {
                val baseCur = if (h.market == "US") "USD" else h.currency.ifBlank { "KRW" }
                val quoteCur = if (q.currency == "USD" || q.currency == "KRW") q.currency else baseCur
                // Never flip an existing holding's stored currency without converting avg_price (would distort invested/P&L by ~fxRate!).
                // Instead, convert incoming CRYPTO quote price into the holding's existing currency unit.
                val (effPrice, effPrevClose, canUpdate) = if (h.market == "CRYPTO" && quoteCur != baseCur) {
                    if (fxRate <= 500.0) {
                        Triple(h.lastPrice, h.prevClose, false)
                    } else if (baseCur == "KRW" && quoteCur == "USD") {
                        Triple(q.price * fxRate, q.prevClose * fxRate, true)
                    } else if (baseCur == "USD" && quoteCur == "KRW") {
                        Triple(q.price / fxRate, q.prevClose / fxRate, true)
                    } else {
                        Triple(q.price, q.prevClose, true)
                    }
                } else {
                    Triple(q.price, q.prevClose, true)
                }
                if (!canUpdate) {
                    h
                } else {
                    val owner = accMap[h.accountId]?.owner ?: "공용"
                    if (owner != otherRole) {
                        runCatching {
                            val enc = URLEncoder.encode(h.id, "UTF-8")
                            patchRest(
                                "portfolio_holdings?id=eq.$enc",
                                JSONObject().apply {
                                    put("last_price", effPrice)
                                    put("prev_close", effPrevClose)
                                    put("currency", baseCur)
                                    put("price_updated_at", nowIso)
                                    put("updated_at", nowIso)
                                },
                                session.accessToken
                            )
                            updatedCount++
                        }
                    }
                    h.copy(lastPrice = effPrice, prevClose = effPrevClose, currency = baseCur)
                }
            } else h
        }

        // Record/update this month's portfolio snapshots for owned/shared accounts
        val curYm = ymFmt.format(Instant.now())
        for (acc in accounts) {
            if (acc.owner == otherRole) continue
            val accH = updatedHoldings.filter { it.accountId == acc.id }
            val cashTotalKrw = acc.cashBalance + (acc.cashBalanceUsd * fxRate).toLong()
            val principal = accH.sumOf { it.investedKrw(fxRate) } + cashTotalKrw
            val eval = if (accH.isNotEmpty()) accH.sumOf { it.evalKrw(fxRate) } + cashTotalKrw else acc.currentValue
            val pl = if (accH.isNotEmpty()) accH.sumOf { it.unrealizedPlKrw(fxRate) } else 0L
            val divSum = dividends.filter { it.accountId == acc.id && it.month == curYm }.sumOf { it.amountKrw }
            if (eval > 0L || accH.isNotEmpty()) {
                runCatching {
                    postRest(
                        "portfolio_snapshots?on_conflict=month,account_id",
                        JSONObject().apply {
                            put("month", curYm)
                            put("account_id", acc.id)
                            put("invested_principal", principal)
                            put("eval_value", eval)
                            put("unrealized_pl", pl)
                            put("dividend_sum", divSum)
                            put("fx_rate", fxRate)
                            put("recorded_at", nowIso)
                        },
                        session.accessToken,
                        "resolution=merge-duplicates,return=minimal"
                    )
                }
            }
        }
        // Also sync ex-dividend schedules for held tickers (non-blocking best-effort)
        if (tickerArr.length() > 0) runCatching {
            val divPayload = JSONObject().apply {
                put("action", "dividends")
                put("tickers", tickerArr)
                put("force", false)
            }
            val dReq = Request.Builder()
                .url("$baseUrl/functions/v1/stock-quotes")
                .addHeader("apikey", apiKey)
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .addHeader("Content-Type", "application/json")
                .post(divPayload.toString().toRequestBody(jsonMedia))
                .build()
            http.newCall(dReq).execute().use { dResp ->
                if (dResp.isSuccessful) {
                    val dj = JSONObject(dResp.body?.string().orEmpty())
                    val sArr = dj.optJSONArray("schedules") ?: JSONArray()
                    for (i in 0 until sArr.length()) {
                        val ds = sArr.getJSONObject(i)
                        if (!ds.optBoolean("ok", false)) continue
                        postRest(
                            "dividend_schedules?on_conflict=symbol_key",
                            JSONObject().apply {
                                put("symbol_key", ds.getString("symbolKey"))
                                put("ticker", ds.optString("ticker", ""))
                                put("market", ds.optString("market", "KR"))
                                put("currency", ds.optString("currency", "KRW"))
                                put("cadence", ds.optString("cadence", "없음"))
                                put("annual_per_share", ds.optDouble("annualPerShare", 0.0))
                                put("last_amount", ds.optDouble("lastAmount", 0.0))
                                val ld = if (ds.isNull("lastExDate")) JSONObject.NULL else ds.optString("lastExDate")
                                put("last_ex_date", ld)
                                put("events_json", ds.optJSONArray("events") ?: JSONArray())
                                put("updated_at", nowIso)
                            },
                            session.accessToken,
                            "resolution=merge-duplicates,return=minimal"
                        )
                    }
                }
            }
        }
        "시세 ${updatedCount}종목 · 환율 ${"%,.1f".format(fxRate)}원 반영"
    }

    suspend fun fetchBenchmarks(force: Boolean = false): MarketBenchmarks? = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val payload = JSONObject().apply {
            put("action", "benchmarks")
            put("force", force)
        }
        val req = Request.Builder()
            .url("$baseUrl/functions/v1/stock-quotes")
            .addHeader("apikey", apiKey)
            .addHeader("Authorization", "Bearer ${session.accessToken}")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val j = JSONObject(resp.body?.string().orEmpty())
                if (!j.optBoolean("ok", false)) return@use null
                val macro = j.optJSONObject("macro")
                val arr = j.optJSONArray("assets") ?: JSONArray()
                val assets = mutableListOf<MarketBenchmarkAsset>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    assets.add(
                        MarketBenchmarkAsset(
                            key = o.optString("key"),
                            symbol = o.optString("symbol"),
                            label = o.optString("label"),
                            histCagr5y = o.optDouble("histCagr5y", 0.0),
                            histVol5y = o.optDouble("histVol5y", 0.0),
                            planReturn = o.optDouble("planReturn", 3.0),
                            ok = o.optBoolean("ok", false)
                        )
                    )
                }
                if (assets.isEmpty()) return@use null
                MarketBenchmarks(
                    fetchedAt = j.optString("fetchedAt", ""),
                    source = j.optString("source", "yahoo"),
                    us10yYield = if (macro != null && !macro.isNull("us10yYield")) macro.optDouble("us10yYield") else null,
                    vix = if (macro != null && !macro.isNull("vix")) macro.optDouble("vix") else null,
                    usdKrw = if (macro != null && !macro.isNull("usdKrw")) macro.optDouble("usdKrw") else null,
                    assets = assets
                )
            }
        }.getOrNull()
    }

    suspend fun ingestBrokerageNotification(pkg: String, title: String, body: String): String = ingestMutex.withLock {
        withContext(Dispatchers.IO) {
            val validSession = ensureValidSession()
            val now = Instant.now()
            val cPkg = NotificationParser.stripInvisibleChars(pkg)
            val cTitle = NotificationParser.stripInvisibleChars(title)
            val cBody = NotificationParser.stripInvisibleChars(body)
            val ev = NotificationParser.parseBrokerageNotification(cPkg, cTitle, cBody)
            if (!ev.ok) {
                appendRawLog(validSession, cPkg, cTitle, cBody, "제외", now)
                return@withContext "BROKER_SKIP"
            }

            // Best-effort match to user's account and holding (wildcard '*' mask aware)
            var matchedAccId = ""
            var matchedHoldId = ""
            val accArr = runCatching { getJsonArray("savings_accounts?select=id,owner,brokerage,account_mask,name", validSession.accessToken) }.getOrDefault(JSONArray())
            val otherRole = LedgerConstants.otherRole(validSession.role)
            val ownedAccIds = HashSet<String>()
            for (i in 0 until accArr.length()) {
                val o = accArr.getJSONObject(i)
                if (o.optString("owner") == otherRole) continue
                val aid = o.getString("id")
                ownedAccIds.add(aid)
                val brk = o.optString("brokerage", "")
                val msk = o.optString("account_mask", "")
                val nm = o.optString("name", "")
                if (ev.accountHint.isNotBlank() && msk.isNotBlank() && LedgerConstants.matchesAccountMask(ev.accountHint, msk)) {
                    matchedAccId = aid
                    break
                }
                if (matchedAccId.isEmpty() && ev.brokerage.isNotEmpty() && (brk.contains(ev.brokerage.take(3)) || nm.contains(ev.brokerage.take(3)))) {
                    matchedAccId = aid
                }
            }

            val holdArr = runCatching { getJsonArray("portfolio_holdings?select=id,account_id,ticker,market,name,currency,quantity,avg_price,aliases", validSession.accessToken) }.getOrDefault(JSONArray())
            val ownedHoldings = mutableListOf<PortfolioHolding>()
            for (i in 0 until holdArr.length()) {
                val o = holdArr.getJSONObject(i)
                val aid = o.optString("account_id", "")
                if (ownedAccIds.isNotEmpty() && !ownedAccIds.contains(aid)) continue
                ownedHoldings.add(
                    PortfolioHolding(
                        id = o.getString("id"),
                        accountId = aid,
                        ticker = o.optString("ticker", ""),
                        market = o.optString("market", "KR"),
                        name = o.optString("name", ""),
                        currency = o.optString("currency", "KRW"),
                        quantity = o.optDouble("quantity", 0.0),
                        avgPrice = o.optDouble("avg_price", 0.0),
                        aliases = o.optString("aliases", "")
                    )
                )
            }
            if (matchedAccId.isNotEmpty()) {
                LedgerConstants.findMatchingHolding(matchedAccId, ev.tickerOrName, ownedHoldings)?.let {
                    matchedHoldId = it.id
                }
            }
            if (matchedHoldId.isEmpty()) {
                for (aid in ownedAccIds) {
                    val found = LedgerConstants.findMatchingHolding(aid, ev.tickerOrName, ownedHoldings)
                    if (found != null) {
                        matchedHoldId = found.id
                        if (matchedAccId.isEmpty()) matchedAccId = found.accountId
                        break
                    }
                }
            }

            // Dedup identical pending notice within 5 minutes (also merge richer KakaoTalk/SMS info onto earlier app push)
            val sinceIso = Instant.ofEpochMilli(now.toEpochMilli() - 300_000L).toString()
            val dupCheck = runCatching {
                getJsonArray(
                    "investment_notifications?select=id,ticker_or_name,account_hint,matched_account_id,matched_holding_id,quantity,amount_native,brokerage,status&member_role=eq.${URLEncoder.encode(validSession.role, "UTF-8")}&event_type=eq.${URLEncoder.encode(ev.eventType, "UTF-8")}&received_at=gte.${URLEncoder.encode(sinceIso, "UTF-8")}&limit=10",
                    validSession.accessToken
                )
            }.getOrDefault(JSONArray())
            var dupExisting: JSONObject? = null
            for (i in 0 until dupCheck.length()) {
                val o = dupCheck.getJSONObject(i)
                val dq = o.optDouble("quantity", 0.0)
                val da = o.optDouble("amount_native", 0.0)
                if (kotlin.math.abs(dq - ev.quantity) >= 1e-6 || kotlin.math.abs(da - ev.amountNative) >= 1.0) continue
                val dBrk = o.optString("brokerage", "")
                val dTk = o.optString("ticker_or_name", "")
                val sameBroker = ev.brokerage.isEmpty() || dBrk.isEmpty() || dBrk == ev.brokerage
                val sameOrGenericTk = dTk.equals(ev.tickerOrName, ignoreCase = true) ||
                    dTk == "확인 필요 종목" || ev.tickerOrName == "확인 필요 종목" ||
                    (sameBroker && (dTk.contains(ev.tickerOrName, true) || ev.tickerOrName.contains(dTk, true)))
                if (sameBroker && sameOrGenericTk) {
                    dupExisting = o
                    break
                }
            }
            if (dupExisting != null) {
                if (dupExisting.optString("status") == "대기") {
                    val patch = JSONObject()
                    val oldTk = dupExisting.optString("ticker_or_name", "")
                    val oldHint = dupExisting.optString("account_hint", "")
                    val oldHold = if (dupExisting.isNull("matched_holding_id")) "" else dupExisting.optString("matched_holding_id", "")
                    if ((oldTk == "확인 필요 종목" || oldTk.length > ev.tickerOrName.length) && ev.tickerOrName != "확인 필요 종목") {
                        patch.put("ticker_or_name", ev.tickerOrName.take(60))
                    }
                    if (oldHint.isBlank() && ev.accountHint.isNotBlank()) {
                        patch.put("account_hint", ev.accountHint)
                    }
                    if (matchedAccId.isNotEmpty() && (oldHint.isBlank() || dupExisting.isNull("matched_account_id"))) {
                        patch.put("matched_account_id", matchedAccId)
                    }
                    if (matchedHoldId.isNotEmpty() && (oldHold.isBlank() || oldHint.isBlank())) {
                        patch.put("matched_holding_id", matchedHoldId)
                    }
                    if (patch.length() > 0) {
                        runCatching {
                            patchRest(
                                "investment_notifications?id=eq.${URLEncoder.encode(dupExisting.getString("id"), "UTF-8")}",
                                patch,
                                validSession.accessToken
                            )
                        }
                    }
                }
                appendRawLog(validSession, pkg, title, body, "중복", now)
                return@withContext "BROKER_DUP"
            }

            val id = "INV_${idFmt.format(now)}_${UUID.randomUUID().toString().take(4)}"
            val obj = JSONObject().apply {
                put("id", id)
                put("received_at", now.toString())
                put("member_role", validSession.role)
                put("event_type", ev.eventType)
                put("brokerage", ev.brokerage)
                put("account_hint", ev.accountHint)
                if (matchedAccId.isNotEmpty()) put("matched_account_id", matchedAccId)
                if (matchedHoldId.isNotEmpty()) put("matched_holding_id", matchedHoldId)
                put("ticker_or_name", ev.tickerOrName.take(60))
                put("quantity", ev.quantity)
                put("unit_price", ev.unitPrice)
                put("currency", ev.currency)
                put("amount_native", ev.amountNative)
                put("raw_title", title.take(200))
                put("raw_body", body.take(500))
                put("status", "대기")
            }
            postRest("investment_notifications", obj, validSession.accessToken)
            appendRawLog(validSession, pkg, title, body, "투자대기", now)
            "BROKER_QUEUED:$id"
        }
    }

    suspend fun applyInvestmentNotification(
        notif: InvestmentNotification,
        accountId: String,
        holdingId: String?,
        existingHoldings: List<PortfolioHolding>,
        qty: Double,
        unitPrice: Double,
        amountNative: Double,
        fxRate: Double,
        overrideTicker: String? = null,
        syncCash: Boolean = true
    ) = ingestMutex.withLock {
        withContext(Dispatchers.IO) {
            val session = ensureValidSession()
            val nowIso = Instant.now().toString()
            val today = dateFmt.format(Instant.now())

            // Re-check status inside ingestMutex so rapid double-taps can never apply the same notification twice.
            val encNotifId = URLEncoder.encode(notif.id, "UTF-8")
            val curNotifArr = getJsonArray("investment_notifications?select=status&id=eq.$encNotifId&limit=1", session.accessToken)
            if (curNotifArr.length() == 0) {
                throw IllegalStateException("해당 투자 알림을 찾을 수 없습니다.")
            }
            val curStatus = curNotifArr.getJSONObject(0).optString("status", "")
            if (curStatus == "반영" || curStatus == "무시") {
                return@withContext
            }

            // Always read fresh holdings in target account from Supabase so rapid back-to-back applies
            // or stale UI state never miss an existing holding or miscalculate weighted averages.
            val encAcc = URLEncoder.encode(accountId, "UTF-8")
            val freshAccHoldings = runCatching {
                val arr = getJsonArray("portfolio_holdings?select=*&account_id=eq.$encAcc", session.accessToken)
                List(arr.length()) { i ->
                    val o = arr.getJSONObject(i)
                    PortfolioHolding(
                        id = o.getString("id"),
                        accountId = o.getString("account_id"),
                        ticker = o.optString("ticker", ""),
                        market = o.optString("market", "KR"),
                        name = o.optString("name", ""),
                        currency = o.optString("currency", "KRW"),
                        quantity = o.optDouble("quantity", 0.0),
                        avgPrice = o.optDouble("avg_price", 0.0),
                        targetWeight = o.optDouble("target_weight", 0.0),
                        lastPrice = o.optDouble("last_price", 0.0),
                        prevClose = o.optDouble("prev_close", 0.0),
                        aliases = o.optString("aliases", "")
                    )
                }
            }.getOrElse { existingHoldings.filter { it.accountId == accountId } }

            val resolvedHolding = holdingId?.let { hid ->
                freshAccHoldings.firstOrNull { it.id == hid }
            } ?: LedgerConstants.findMatchingHolding(accountId, notif.tickerOrName, freshAccHoldings, overrideTicker)

            var deletedHoldingOnFullSell = false
            if (notif.eventType == "분배금") {
                val krwAmt = kotlin.math.round(amountNative * (if (notif.currency == "USD") fxRate else 1.0)).toLong()
                addDividendLog(
                    DividendLog(
                        id = "",
                        accountId = accountId,
                        holdingId = resolvedHolding?.id.orEmpty(),
                        paidDate = today,
                        month = today.take(7),
                        ticker = resolvedHolding?.ticker ?: notif.tickerOrName,
                        name = resolvedHolding?.name ?: notif.tickerOrName,
                        currency = notif.currency,
                        amountNative = amountNative,
                        amountKrw = krwAmt,
                        fxRate = if (notif.currency == "USD") fxRate else 1.0,
                        memo = notif.brokerage,
                        source = "알림"
                    )
                )
            } else {
                if (resolvedHolding != null) {
                    val enc = URLEncoder.encode(resolvedHolding.id, "UTF-8")
                    if (notif.eventType == "매수") {
                        val safeFx = if (fxRate.isFinite() && fxRate > 0.0) fxRate else 1400.0
                        val unitPriceInHoldingCur = when {
                            notif.currency == resolvedHolding.currency -> unitPrice
                            notif.currency == "USD" && resolvedHolding.currency == "KRW" -> unitPrice * safeFx
                            notif.currency == "KRW" && resolvedHolding.currency == "USD" -> unitPrice / safeFx
                            else -> unitPrice
                        }
                        val newQty = resolvedHolding.quantity + qty
                        val newAvg = if (newQty > 0.0 && unitPriceInHoldingCur.isFinite()) {
                            ((resolvedHolding.quantity * resolvedHolding.avgPrice) + (qty * unitPriceInHoldingCur)) / newQty
                        } else unitPriceInHoldingCur
                        patchRest(
                            "portfolio_holdings?id=eq.$enc",
                            JSONObject().apply {
                                put("quantity", if (newQty.isFinite()) newQty else resolvedHolding.quantity)
                                put("avg_price", if (newAvg.isFinite()) newAvg else resolvedHolding.avgPrice)
                                put("updated_at", nowIso)
                            },
                            session.accessToken
                        )
                    } else {
                        val newQty = (resolvedHolding.quantity - qty).coerceAtLeast(0.0)
                        if (newQty <= 1e-8) {
                            deleteRest("portfolio_holdings?id=eq.$enc", session.accessToken)
                            deletedHoldingOnFullSell = true
                        } else {
                            patchRest(
                                "portfolio_holdings?id=eq.$enc",
                                JSONObject().apply {
                                    put("quantity", newQty)
                                    put("updated_at", nowIso)
                                },
                                session.accessToken
                            )
                        }
                    }
                } else if (notif.eventType == "매도") {
                    throw IllegalStateException("매도할 보유 종목을 먼저 선택해 주세요.")
                } else if (notif.eventType == "매수") {
                    val isUs = notif.currency == "USD"
                    val rawTk = overrideTicker?.takeIf { it.isNotBlank() } ?: notif.tickerOrName
                    val normTk = LedgerConstants.normalizeTicker(rawTk)
                    saveHolding(
                        PortfolioHolding(
                            id = "",
                            accountId = accountId,
                            ticker = if (isUs) normTk.take(12) else normTk,
                            market = if (isUs) "US" else "KR",
                            name = notif.tickerOrName,
                            currency = notif.currency,
                            quantity = qty,
                            avgPrice = unitPrice
                        ),
                        isNew = true
                    )
                }
            }

            if (syncCash) {
                val cashDeltaNative = when (notif.eventType) {
                    "분배금" -> amountNative
                    "매수" -> -(qty * unitPrice)
                    "매도" -> (qty * unitPrice)
                    else -> 0.0
                }
                if (cashDeltaNative.isFinite() && kotlin.math.abs(cashDeltaNative) > 1e-8) {
                    runCatching {
                        val cashArr = getJsonArray("savings_accounts?select=cash_balance,cash_balance_usd&id=eq.$encAcc&limit=1", session.accessToken)
                        if (cashArr.length() > 0) {
                            val co = cashArr.getJSONObject(0)
                            if (notif.currency == "USD") {
                                val nextUsd = (co.optDouble("cash_balance_usd", 0.0) + cashDeltaNative).coerceAtLeast(0.0)
                                patchRest("savings_accounts?id=eq.$encAcc", JSONObject().apply { put("cash_balance_usd", nextUsd) }, session.accessToken)
                            } else {
                                val nextKrw = (co.optLong("cash_balance", 0L) + kotlin.math.round(cashDeltaNative).toLong()).coerceAtLeast(0L)
                                patchRest("savings_accounts?id=eq.$encAcc", JSONObject().apply { put("cash_balance", nextKrw) }, session.accessToken)
                            }
                        }
                    }
                }
            }

            val encN = URLEncoder.encode(notif.id, "UTF-8")
            patchRest(
                "investment_notifications?id=eq.$encN",
                JSONObject().apply {
                    put("status", "반영")
                    put("matched_account_id", accountId)
                    if (resolvedHolding != null && !deletedHoldingOnFullSell) put("matched_holding_id", resolvedHolding.id)
                },
                session.accessToken
            )
        }
    }

    suspend fun ignoreInvestmentNotification(id: String) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val enc = URLEncoder.encode(id, "UTF-8")
        patchRest("investment_notifications?id=eq.$enc", JSONObject().apply { put("status", "무시") }, session.accessToken)
    }

    suspend fun deleteSavingsAccount(id: String) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val encoded = URLEncoder.encode(id, "UTF-8")
        deleteRest("savings_accounts?id=eq.$encoded", session.accessToken)
    }

    suspend fun registerRecurringTransaction(
        name: String,
        txType: String,
        budgetType: String,
        payDay: Int,
        amount: Long,
        paymentMethod: String,
        category: String,
        matchKeyword: String = "",
        sourceTxId: String? = null,
        sourceMonth: String = "",
        sourceMerchantKey: String = ""
    ): Triple<String, Boolean, String> = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val rawName = name.trim().take(34)
        val absAmt = kotlin.math.abs(amount)
        val kwKey = NotificationParser.normalizeMerchantKey(rawName)
        val matchKwBase = matchKeyword.trim().ifEmpty { rawName }
        val matchKwNorm = NotificationParser.normalizeMerchantKey(matchKwBase)
        val sheetName = if (txType == "수입" || txType == "이체") "[$txType] $rawName" else rawName

        // Deduplicate against existing fixed_expenses respecting owner/budget and amount proximity
        val existingArr = runCatching {
            getJsonArray("fixed_expenses?select=id,name,match_keywords,owner,amount,budget_type", session.accessToken)
        }.getOrDefault(JSONArray())
        var matchedId: String? = null
        var matchedHasKeywords = false
        var keywordCollidesWithOther = false
        for (i in 0 until existingArr.length()) {
            val row = existingArr.getJSONObject(i)
            val id = row.optString("id", "")
            val rowName = row.optString("name", "").replace(Regex("^\\[(수입|이체)\\]\\s*"), "").trim()
            val rowKey = NotificationParser.normalizeMerchantKey(rowName)
            val rowOwner = row.optString("owner", "")
            val rowBudget = row.optString("budget_type", "")
            val rowAmt = row.optLong("amount", 0L)
            val rawKws = if (row.isNull("match_keywords")) "" else row.optString("match_keywords", "").trim()
            val kwHit = rawKws.split(",").map { it.substringBefore("@").trim() }.filter { it.isNotEmpty() }.any { k ->
                val kn = NotificationParser.normalizeMerchantKey(k)
                (kwKey.isNotEmpty() && kn == kwKey) || (matchKwNorm.isNotEmpty() && kn == matchKwNorm)
            }
            if (kwHit) keywordCollidesWithOther = true
            val sameOwnerOrBudget = rowOwner == session.role || rowBudget == budgetType
            val amtClose = rowAmt == 0L || absAmt == 0L || kotlin.math.abs(rowAmt - absAmt) <= maxOf(5000L, (rowAmt * 0.25).toLong())
            if (sameOwnerOrBudget && ((kwKey.isNotEmpty() && rowKey == kwKey) || (kwHit && amtClose))) {
                matchedId = id
                matchedHasKeywords = rawKws.isNotEmpty()
                break
            }
        }

        val resolvedMatchKw = if (matchedId == null && keywordCollidesWithOther && matchKwBase.isNotEmpty() && absAmt > 0L && !matchKwBase.contains("@")) {
            "$matchKwBase@$absAmt"
        } else {
            matchKwBase
        }

        val fixedId: String
        val alreadyExists: Boolean
        if (!matchedId.isNullOrBlank()) {
            fixedId = matchedId
            alreadyExists = true
            if (!matchedHasKeywords && resolvedMatchKw.isNotEmpty()) {
                runCatching {
                    patchRest(
                        "fixed_expenses?id=eq.${URLEncoder.encode(fixedId, "UTF-8")}",
                        JSONObject().apply { put("match_keywords", resolvedMatchKw) },
                        session.accessToken
                    )
                }
            }
        } else {
            fixedId = "FX_${UUID.randomUUID().toString().take(6)}"
            alreadyExists = false
            val fxObj = JSONObject().apply {
                put("id", fixedId)
                put("name", sheetName)
                put("budget_type", budgetType)
                put("pay_day", payDay.coerceIn(1, 31))
                put("amount", absAmt)
                put("payment_method", paymentMethod)
                put("status", "미납")
                put("owner", session.role)
                if (resolvedMatchKw.isNotEmpty()) put("match_keywords", resolvedMatchKw)
            }
            postRest("fixed_expenses", fxObj, session.accessToken)
        }

        val resolvedCat = if (txType == "지출" && (category.isBlank() || category == "미분류" || category == "고정지출")) {
            LedgerConstants.inferFixedCategory(rawName, resolvedMatchKw)
        } else {
            category
        }

        var linkedTxId = ""
        if (txType == "지출") {
            val effMonth = sourceMonth.ifBlank { ymFmt.format(Instant.now()) }
            if (!sourceTxId.isNullOrBlank()) {
                runCatching {
                    patchRest(
                        "transactions?id=eq.${URLEncoder.encode(sourceTxId, "UTF-8")}",
                        JSONObject().apply {
                            put("linked_fixed_id", fixedId)
                            put("confirm_status", "완료")
                            if (resolvedCat.isNotBlank()) put("category", resolvedCat)
                        },
                        session.accessToken
                    )
                    upsertFixedExpenseLog(fixedId, effMonth, sourceTxId, "정기등록", session.accessToken)
                    linkedTxId = sourceTxId
                }
            } else if (sourceMonth.isNotBlank()) {
                runCatching {
                    val encM = URLEncoder.encode(sourceMonth, "UTF-8")
                    val encType = URLEncoder.encode("지출", "UTF-8")
                    val otherAllow = LedgerConstants.otherAllowance(session.role)
                    val candKey = sourceMerchantKey.ifBlank { kwKey }
                    val txArr = getJsonArray(
                        "transactions?select=id,merchant,category,month,linked_fixed_id,budget_type,amount&month=eq.$encM&tx_type=eq.$encType&order=occurred_at.desc&limit=200",
                        session.accessToken
                    )
                    for (i in 0 until txArr.length()) {
                        val to = txArr.getJSONObject(i)
                        if (to.optLong("amount", 0L) <= 0L) continue
                        val existingLink = if (to.isNull("linked_fixed_id")) "" else to.optString("linked_fixed_id", "")
                        if (existingLink.isNotEmpty()) continue
                        if (to.optString("budget_type", "") == otherAllow) continue
                        val tKey = NotificationParser.normalizeMerchantKey(to.optString("merchant", ""))
                        if (candKey.isNotEmpty() && (tKey == candKey || tKey.contains(candKey) || candKey.contains(tKey))) {
                            val tid = to.getString("id")
                            val tCat = to.optString("category", "미분류")
                            val txPatch = JSONObject().apply {
                                put("linked_fixed_id", fixedId)
                                put("confirm_status", "완료")
                                if ((tCat == "미분류" || tCat == "고정지출") && resolvedCat.isNotBlank()) {
                                    put("category", resolvedCat)
                                }
                            }
                            patchRest("transactions?id=eq.${URLEncoder.encode(tid, "UTF-8")}", txPatch, session.accessToken)
                            upsertFixedExpenseLog(fixedId, sourceMonth, tid, "정기등록", session.accessToken)
                            linkedTxId = tid
                            break
                        }
                    }
                }
            }
        }

        if (kwKey.isNotEmpty() && resolvedCat.isNotBlank() && resolvedCat != "미분류") {
            val rulesArr = getJsonArray("category_rules?select=keyword", session.accessToken)
            var exists = false
            for (i in 0 until rulesArr.length()) {
                if (NotificationParser.normalizeMerchantKey(rulesArr.getJSONObject(i).getString("keyword")) == kwKey) {
                    exists = true
                    break
                }
            }
            if (!exists) {
                val rObj = JSONObject().apply {
                    put("id", "RL_${UUID.randomUUID().toString().take(6)}")
                    put("keyword", rawName)
                    put("tx_type", txType)
                    put("category", resolvedCat)
                    // Never write personal allowance into global category_rules (no owner column)
                    if (budgetType == "공동") put("budget_override", budgetType)
                }
                postRest("category_rules", rObj, session.accessToken)
            }
        }
        Triple(fixedId, alreadyExists, linkedTxId)
    }

    suspend fun ignoreRecurringCandidate(merchantKey: String) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val key = NotificationParser.normalizeMerchantKey(merchantKey).ifEmpty { merchantKey.lowercase().trim() }
        if (key.isEmpty()) return@withContext
        postRest(
            "ignored_recurring?on_conflict=merchant_key",
            JSONObject().apply { put("merchant_key", key) },
            session.accessToken,
            "resolution=ignore-duplicates,return=minimal"
        )
    }

    suspend fun addExcludedKeyword(keyword: String, note: String = "") = withContext(Dispatchers.IO) {
        val clean = keyword.trim()
        require(clean.isNotEmpty()) { "제외할 키워드나 계좌번호를 입력해 주세요." }
        val session = ensureValidSession()
        postRest(
            "excluded_keywords?on_conflict=keyword",
            JSONObject().apply {
                put("keyword", clean)
                put("note", note.trim())
            },
            session.accessToken,
            "resolution=ignore-duplicates,return=minimal"
        )
    }

    suspend fun removeExcludedKeyword(keyword: String) = withContext(Dispatchers.IO) {
        val session = ensureValidSession()
        val encoded = URLEncoder.encode(keyword, "UTF-8")
        deleteRest("excluded_keywords?keyword=eq.$encoded", session.accessToken)
    }

    /**
     * Used directly by Android NotificationListenerService (replaces Automate + Apps Script)
     */
    /**
     * Replays any bank/card/brokerage notifications queued locally while offline.
     * Returns count of successfully replayed items.
     */
    suspend fun flushPendingNotifQueue(): Int = withContext(Dispatchers.IO) {
        val queued = cache.getPendingNotifs()
        if (queued.isEmpty()) return@withContext 0
        if (cache.getSession() == null) return@withContext 0
        val nowMs = System.currentTimeMillis()
        val remaining = mutableListOf<PendingRawNotif>()
        var flushed = 0
        var networkBroken = false
        for (item in queued) {
            if (nowMs - item.tsMs > 72L * 3_600_000L) continue
            if (networkBroken) {
                remaining.add(item)
                continue
            }
            try {
                if (item.isBrokerage) {
                    ingestBrokerageNotification(item.pkg, item.title, item.body)
                } else {
                    ingestPushNotification(item.pkg, item.title, item.body)
                }
                flushed++
            } catch (e: Exception) {
                remaining.add(item)
                if (e.message?.contains("UNAUTHORIZED") == true) {
                    networkBroken = true
                } else {
                    networkBroken = true
                }
            }
        }
        cache.savePendingNotifs(remaining)
        flushed
    }

    suspend fun ingestPushNotification(pkg: String, title: String, body: String): String = ingestMutex.withLock {
        withContext(Dispatchers.IO) {
            ingestPushNotificationLocked(pkg, title, body)
        }
    }

    private suspend fun ingestPushNotificationLocked(rawPkg: String, rawTitle: String, rawBody: String): String = withContext(Dispatchers.IO) {
        val session = cache.getSession() ?: return@withContext "NO_SESSION"
        val validSession = ensureValidSession()
        val now = Instant.now()
        val nowMs = now.toEpochMilli()
        val pkg = NotificationParser.stripInvisibleChars(rawPkg)
        val title = NotificationParser.stripInvisibleChars(rawTitle)
        val body = NotificationParser.stripInvisibleChars(rawBody)

        if (NotificationParser.isNoiseNotification(pkg, title, body)) {
            appendRawLog(validSession, pkg, title, body, "제외", now)
            return@withContext "NOISE"
        }

        // Check user-defined excluded keywords (e.g. 모임통장, 가족카드)
        val ekArr = getJsonArray("excluded_keywords?select=keyword", validSession.accessToken)
        val combinedNoSpace = NotificationParser.stripInvisibleChars("$pkg $title $body").lowercase().replace(Regex("\\s+"), "")
        for (i in 0 until ekArr.length()) {
            val kw = NotificationParser.stripInvisibleChars(ekArr.getJSONObject(i).getString("keyword")).trim().lowercase().replace(Regex("\\s+"), "")
            if (kw.isNotEmpty() && combinedNoSpace.contains(kw)) {
                appendRawLog(validSession, pkg, title, body, "제외", now)
                return@withContext "EXCLUDED_KEYWORD:$kw"
            }
        }

        val parsed = NotificationParser.parseNotification(pkg, title, body)
        if (!parsed.ok) {
            appendRawLog(validSession, pkg, title, body, "제외", now)
            return@withContext "NO_AMOUNT"
        }

        // Smart dedup:
        // 1) Delayed duplicate SMS with exact same approval timestamp (24h window via local cache + raw_notification_logs)
        // 2) Same merchant within 90s OR cross-app pay/proxy relay (NaverPay/KakaoPay/Toss) within 90s
        // Never drop two distinct non-proxy stores simply because they share the same amount!
        val isProxy = NotificationParser.isProxyNotificationApp(pkg)
        val isRelayOnlyApp = pkg.lowercase().let {
            it.contains("naverfin") || it.contains("nhn.android.search") || it.contains("kakaopay") || it.contains("toss")
        }
        val approvalStamp = NotificationParser.extractApprovalStamp(title, body)
        val parsedMerchantKey = NotificationParser.normalizeMerchantKey(parsed.merchant)
        if (cache.isRecentLocalDuplicate(validSession.role, parsed.amount, parsed.txType, parsedMerchantKey, approvalStamp, isRelayOnlyApp, nowMs)) {
            appendRawLog(validSession, pkg, title, body, "중복", now)
            return@withContext "DUPLICATE_LOCAL"
        }
        if (approvalStamp.isNotEmpty()) {
            val since24h = Instant.ofEpochMilli(nowMs - 86_400_000L).toString()
            val rawCheck = runCatching {
                getJsonArray(
                    "raw_notification_logs?select=app_pkg,title,body,result&member_role=eq.${URLEncoder.encode(validSession.role, "UTF-8")}&received_at=gte.${URLEncoder.encode(since24h, "UTF-8")}&result=in.(${URLEncoder.encode("성공", "UTF-8")},${URLEncoder.encode("고정매칭", "UTF-8")})&order=received_at.desc&limit=60",
                    validSession.accessToken
                )
            }.getOrDefault(JSONArray())
            for (i in 0 until rawCheck.length()) {
                val ro = rawCheck.getJSONObject(i)
                val rRes = ro.optString("result", "")
                if (rRes != "성공" && rRes != "고정매칭") continue
                val rPkg = ro.optString("app_pkg", pkg)
                val rt = ro.optString("title", "")
                val rb = ro.optString("body", "")
                val rStamp = NotificationParser.extractApprovalStamp(rt, rb)
                if (rStamp.isNotEmpty() && rStamp == approvalStamp) {
                    val rp = NotificationParser.parseNotification(rPkg, rt, rb)
                    if (rp.ok && rp.amount == parsed.amount && rp.txType == parsed.txType) {
                        appendRawLog(validSession, pkg, title, body, "중복", now)
                        return@withContext "DUPLICATE_STAMP"
                    }
                }
            }
        }

        // Resolve payment method FIRST so bidirectional pay<->card merge knows the real card name!
        val displayApp = NotificationParser.normalizeAppDisplayName(pkg)
        val alias = NotificationParser.DISPLAY_SHEET_ALIASES[displayApp].orEmpty()
        val pmArr = getJsonArray("payment_methods?select=*", validSession.accessToken)
        val pmHay = if (isProxy) {
            "$title $body".lowercase().replace(Regex("\\s+"), "")
        } else {
            "$displayApp $alias $pkg $title $body".lowercase().replace(Regex("\\s+"), "")
        }
        var bestMethod = displayApp.ifEmpty { "기타수단" }
        var bestBudget = "공동"
        var bestScore = -1
        for (i in 0 until pmArr.length()) {
            val o = pmArr.getJSONObject(i)
            val mName = o.getString("name").trim()
            val owner = o.getString("owner").trim()
            val defBudget = o.getString("default_budget").trim().ifEmpty { "공동" }
            val needle = mName.lowercase().replace(Regex("\\s+"), "")
            if (needle.isNotEmpty() && pmHay.contains(needle)) {
                var score = needle.length * 10
                if (owner == validSession.role) score += 1000
                else if (owner == "공용") score += 500
                if (score > bestScore) {
                    bestScore = score
                    bestMethod = if (!isProxy && displayApp.isNotEmpty() && displayApp != pkg.trim() && !Regex("카드|페이").containsMatchIn(title)) displayApp else mName
                    // Never auto-charge the spouse's allowance when this user pays with a spouse-registered card!
                    bestBudget = if (owner != validSession.role && owner != "공용") "공동" else defBudget
                }
            }
        }

        val isMsgOrRelay = isRelayOnlyApp || pkg.lowercase().let {
            it.contains("kakao.talk") || it.contains("messaging")
        }
        val isDelayedCardMsg = pkg.lowercase().let { it.contains("kakao.talk") || it.contains("messaging") } &&
            Regex("(?:하나|신한|국민|우리|삼성|현대|롯데|농협|KB|BC)\\s*카드").containsMatchIn("$title $body")
        val dupLookbackMs = if (isDelayedCardMsg) 21_600_000L else 600_000L
        val sinceIso = Instant.ofEpochMilli(nowMs - dupLookbackMs).toString()
        val dupCheck = getJsonArray(
            "transactions?select=id,merchant,payment_method,category,confirm_status,occurred_at&member_role=eq.${URLEncoder.encode(validSession.role, "UTF-8")}&tx_type=eq.${URLEncoder.encode(parsed.txType, "UTF-8")}&amount=eq.${parsed.amount}&occurred_at=gte.${URLEncoder.encode(sinceIso, "UTF-8")}&limit=20",
            validSession.accessToken
        )
        var matchedDupObj: JSONObject? = null
        var matchedPrevIsPay = false
        for (i in 0 until dupCheck.length()) {
            val dObj = dupCheck.getJSONObject(i)
            val prevMerc = dObj.optString("merchant", "")
            val prevPm = dObj.optString("payment_method", "")
            val ageMs = nowMs - runCatching { Instant.parse(dObj.optString("occurred_at")).toEpochMilli() }.getOrDefault(nowMs)
            val prevIsPay = Regex("(네이버페이|카카오페이|토스페이|페이코|카카오톡|문자메시지)").containsMatchIn(prevPm)
            val sameNonProxySource = !isMsgOrRelay && !prevIsPay && prevPm.equals(bestMethod, ignoreCase = true)
            val withinWindow = when {
                sameNonProxySource -> ageMs in 0..90_000L
                isDelayedCardMsg && !prevIsPay -> ageMs in 0..21_600_000L
                else -> ageMs in 0..600_000L
            }
            if (!withinWindow) continue
            val similar = NotificationParser.isMerchantSimilar(prevMerc, parsed.merchant, strictExact = sameNonProxySource)
            val oneSideMissing = NotificationParser.normalizeMerchantKey(prevMerc).isEmpty() || parsedMerchantKey.isEmpty()
            val prevOpaque = NotificationParser.isOpaquePgMerchant(prevMerc)
            if (similar || (!isDelayedCardMsg && (isMsgOrRelay != prevIsPay) && (oneSideMissing || prevOpaque || NotificationParser.isOpaquePgMerchant(parsed.merchant)))) {
                matchedDupObj = dObj
                matchedPrevIsPay = prevIsPay
                break
            }
        }
        if (matchedDupObj != null) {
            val prevMerc = matchedDupObj.optString("merchant", "")
            val prevCat = matchedDupObj.optString("category", "미분류")
            val prevId = matchedDupObj.optString("id", "")
            val patch = JSONObject()
            // Direction A: Pay/KakaoTalk arrived first (real merchant, pay/msg method), Card arrives second (real card)
            val incomingIsRealCard = !isMsgOrRelay && bestMethod.isNotBlank() &&
                !Regex("(네이버페이|카카오페이|토스페이|페이코|카카오톡|문자메시지)").containsMatchIn(bestMethod)
            if (matchedPrevIsPay && incomingIsRealCard) {
                patch.put("payment_method", bestMethod)
            }
            // Direction B: Card arrived first (opaque PG), Pay arrives second (real merchant)
            if (NotificationParser.isOpaquePgMerchant(prevMerc) &&
                !NotificationParser.isOpaquePgMerchant(parsed.merchant) && parsed.merchant.length >= 2
            ) {
                patch.put("merchant", parsed.merchant)
                if (prevCat == "미분류") {
                    runCatching {
                        val rulesForMerge = getJsonArray("category_rules?select=*&order=id.asc", validSession.accessToken)
                        val rRaw = "${parsed.merchant} $title $body"
                        val rLow = rRaw.lowercase().replace(Regex("\\s+"), "")
                        val sorted = (0 until rulesForMerge.length())
                            .map { rulesForMerge.getJSONObject(it) }
                            .sortedByDescending { it.optString("keyword", "").trim().replace(Regex("\\s+"), "").length }
                        for (ro in sorted) {
                            val kw = ro.getString("keyword").trim().lowercase()
                            if (kw.isNotEmpty() && matchesFixedKeyword(rRaw, rLow, kw)) {
                                val rCat = ro.optString("category", "").trim()
                                val rAlias = ro.optString("display_name", "").trim()
                                if (rAlias.isNotEmpty()) patch.put("merchant", rAlias)
                                if (rCat.isNotEmpty()) {
                                    patch.put("category", rCat)
                                    patch.put("confirm_status", "완료")
                                }
                                break
                            }
                        }
                    }
                }
            }
            if (prevId.isNotEmpty() && patch.length() > 0) {
                runCatching {
                    patchRest("transactions?id=eq.${URLEncoder.encode(prevId, "UTF-8")}", patch, validSession.accessToken)
                }
            }
            appendRawLog(validSession, pkg, title, body, "중복", now)
            return@withContext "DUPLICATE_REMOTE"
        }

        val curMonth = ymFmt.format(now)
        var finalTxType = parsed.txType
        var finalCategory = "미분류"
        var finalBudget = bestBudget
        var finalMerchant = parsed.merchant
        var classified = false
        var matchedFixedId = ""

        // Tier 1: Auto-match fixed expense FIRST (including bank withdrawals like 대출이자!)
        if (!parsed.isCancel && parsed.amount > 0L && (parsed.txType == "지출" || parsed.isBankWithdrawal)) {
            runCatching {
                val encM = URLEncoder.encode(curMonth, "UTF-8")
                val fxArr = getJsonArray("fixed_expenses?select=id,name,match_keywords,budget_type,owner,payment_method,amount", validSession.accessToken)
                val logArr = getJsonArray("fixed_expense_logs?select=fixed_id&month=eq.$encM", validSession.accessToken)
                val doneIds = HashSet<String>()
                for (i in 0 until logArr.length()) doneIds.add(logArr.getJSONObject(i).getString("fixed_id"))
                matchedFixedId = findMatchingFixedId(
                    fxArr = fxArr,
                    rawHay = "$finalMerchant ${parsed.merchant} $title $body",
                    txAmount = kotlin.math.abs(parsed.amount),
                    alreadyDoneIds = doneIds,
                    txRole = validSession.role,
                    txPaymentMethod = bestMethod
                )
                if (matchedFixedId.isNotEmpty()) {
                    var fxName = ""
                    var fxKw = ""
                    var fxBudget = ""
                    for (i in 0 until fxArr.length()) {
                        val fo = fxArr.getJSONObject(i)
                        if (fo.getString("id") == matchedFixedId) {
                            fxName = fo.optString("name", "")
                            fxKw = fo.optString("match_keywords", "")
                            fxBudget = fo.optString("budget_type", "").trim()
                            break
                        }
                    }
                    finalTxType = "지출"
                    finalCategory = LedgerConstants.inferFixedCategory(fxName, fxKw)
                    if (fxBudget in setOf("공동", "남편용돈", "아내용돈")) {
                        finalBudget = fxBudget
                    }
                    classified = true
                }
            }
        }

        // Tier 2: Category rules & merchant alias resolution (longest keyword first + ASCII word boundaries)
        val rulesArr = getJsonArray("category_rules?select=*&order=id.asc", validSession.accessToken)
        val rawRuleHay = "${parsed.merchant} $title $body"
        val ruleHay = rawRuleHay.lowercase().replace(Regex("\\s+"), "")
        val sortedRules = (0 until rulesArr.length())
            .map { rulesArr.getJSONObject(it) }
            .sortedByDescending { it.optString("keyword", "").trim().replace(Regex("\\s+"), "").length }
        for (o in sortedRules) {
            val kw = o.getString("keyword").trim().lowercase()
            if (kw.isNotEmpty() && matchesFixedKeyword(rawRuleHay, ruleHay, kw)) {
                val rTx = o.optString("tx_type", "").trim()
                val rCat = o.optString("category", "").trim()
                val rBud = o.optString("budget_override", "").trim()
                val rAlias = o.optString("display_name", "").trim()
                if (rAlias.isNotEmpty()) finalMerchant = rAlias
                if (matchedFixedId.isEmpty()) {
                    if (rTx.isNotEmpty()) finalTxType = rTx
                    if (rCat.isNotEmpty()) {
                        finalCategory = rCat
                        classified = true
                    }
                    if (rBud.isNotEmpty() && rBud != LedgerConstants.otherAllowance(validSession.role)) finalBudget = rBud
                }
                if (matchedFixedId.isNotEmpty() || rCat.isNotEmpty() || rTx.isNotEmpty()) break
            }
        }

        var finalAmount = parsed.amount
        if (parsed.isCancel && finalTxType == "지출") {
            finalAmount = -kotlin.math.abs(finalAmount)
        } else if (finalTxType == "지출" && !parsed.isCancel) {
            finalAmount = kotlin.math.abs(finalAmount)
        }

        // Tier 3: Internal/couple transfers always stay in 공동 (never pollute personal allowance or income totals)
        if (finalTxType == "이체") {
            finalBudget = "공동"
            finalCategory = "이체"
            classified = true
        }

        // Layer 3: AI 1-time classification for unknown non-opaque merchants
        // Safety guardrails: apply only on high confidence; never rename multi-brand corps;
        // never silently bake AI guesses into category_rules (only user edits create permanent rules).
        if (finalTxType == "지출" && !classified && !parsed.isCancel && !parsed.isBankWithdrawal &&
            !NotificationParser.isOpaquePgMerchant(finalMerchant) && finalMerchant.length >= 2
        ) {
            val customCats = runCatching {
                val arr = getJsonArray("custom_categories?select=tx_type,name", validSession.accessToken)
                (0 until arr.length())
                    .map { arr.getJSONObject(it) }
                    .filter { it.optString("tx_type") == "지출" }
                    .map { it.optString("name").trim() }
                    .filter { it.isNotEmpty() }
            }.getOrDefault(emptyList())
            val allowedCats = (LedgerConstants.JOINT_CATEGORIES + customCats).distinct()
            val aiRes = classifyMerchantWithAi(validSession, finalMerchant, title, body, kotlin.math.abs(finalAmount), allowedCats)
            if (aiRes != null && !aiRes.isOpaquePg && aiRes.category != "미분류" && aiRes.confidence == "high") {
                if (!aiRes.isMultiBrand && aiRes.cleanName.isNotBlank()) {
                    finalMerchant = aiRes.cleanName
                }
                finalCategory = aiRes.category
                classified = true
            }
        }

        // Tier 4: Fallback — external income vs 3rd-party bank withdrawal (sent to triage) vs card purchase
        val isPersonalAllow = finalBudget == "남편용돈" || finalBudget == "아내용돈"
        if (!classified) {
            when {
                finalTxType == "수입" -> {
                    finalCategory = NotificationParser.inferIncomeCategory(title, body, finalMerchant)
                    classified = true
                }
                finalTxType == "저축" -> { finalCategory = "저축·투자"; classified = true }
                finalTxType == "이체" -> { finalCategory = "이체"; classified = true }
                parsed.isBankWithdrawal -> { finalTxType = "지출"; finalCategory = "미분류"; classified = false }
                isPersonalAllow -> { finalCategory = "여행·취미·기타"; classified = true }
                else -> { finalCategory = "미분류"; classified = false }
            }
        }

        val confirmStatus = if (classified || (isPersonalAllow && !parsed.isBankWithdrawal)) "완료" else "미확인"
        val txId = "TX_${idFmt.format(now)}_${UUID.randomUUID().toString().take(4)}"
        val rawOneLine = "$title $body".replace(Regex("\\s+"), " ").trim().take(120)
        val txMemo = if (parsed.isCancel) "[취소/환불] $rawOneLine" else rawOneLine
        val txObj = JSONObject().apply {
            put("id", txId)
            put("occurred_at", now.toString())
            put("month", curMonth)
            put("member_role", validSession.role)
            put("budget_type", finalBudget)
            put("tx_type", finalTxType)
            put("payment_method", bestMethod)
            put("merchant", finalMerchant)
            put("amount", finalAmount)
            put("category", finalCategory)
            put("memo", txMemo)
            put("confirm_status", confirmStatus)
            if (matchedFixedId.isNotEmpty()) put("linked_fixed_id", matchedFixedId)
        }
        postRest("transactions", txObj, validSession.accessToken)
        // Commit local dedup cache ONLY AFTER remote transaction insert succeeds!
        cache.recordLocalIngestSuccess(validSession.role, parsed.amount, parsed.txType, parsedMerchantKey, approvalStamp, isRelayOnlyApp, nowMs)
        appendRawLog(validSession, pkg, title, body, if (matchedFixedId.isNotEmpty()) "고정매칭" else "성공", now)

        if (matchedFixedId.isNotEmpty()) {
            runCatching {
                upsertFixedExpenseLog(matchedFixedId, curMonth, txId, "자동매칭", validSession.accessToken)
            }
        }

        if (confirmStatus == "미확인" && finalTxType == "지출" && NotificationParser.isOpaquePgMerchant(finalMerchant)) {
            "SUCCESS_OPAQUE:$txId|$finalMerchant|${kotlin.math.abs(finalAmount)}"
        } else {
            "SUCCESS:$txId"
        }
    }

    private data class AiMerchantResult(
        val cleanName: String,
        val category: String,
        val isOpaquePg: Boolean,
        val isMultiBrand: Boolean,
        val confidence: String
    )

    private fun classifyMerchantWithAi(
        session: SessionInfo,
        merchant: String,
        title: String,
        body: String,
        amount: Long,
        categories: List<String>
    ): AiMerchantResult? = runCatching {
        val aiClient = http.newBuilder().readTimeout(9, TimeUnit.SECONDS).build()
        val payload = JSONObject().apply {
            put("merchant", merchant)
            put("title", title.take(120))
            put("body", body.take(240))
            put("amount", amount)
            put("categories", JSONArray().apply { categories.forEach { put(it) } })
        }
        val req = Request.Builder()
            .url("$baseUrl/functions/v1/classify-merchant")
            .addHeader("apikey", apiKey)
            .addHeader("Authorization", "Bearer ${session.accessToken}")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        aiClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val j = JSONObject(resp.body?.string().orEmpty())
            if (!j.optBoolean("ok", false)) return@use null
            AiMerchantResult(
                cleanName = j.optString("cleanName", merchant).trim(),
                category = j.optString("category", "미분류").trim(),
                isOpaquePg = j.optBoolean("isOpaquePg", false),
                isMultiBrand = j.optBoolean("isMultiBrand", false),
                confidence = j.optString("confidence", "medium").trim().lowercase()
            )
        }
    }.getOrNull()

    private fun appendRawLog(session: SessionInfo, pkg: String, title: String, body: String, result: String, now: Instant) {
        try {
            val obj = JSONObject().apply {
                put("id", "LOG_${idFmt.format(now)}_${UUID.randomUUID().toString().take(4)}")
                put("received_at", now.toString())
                put("member_role", session.role)
                put("app_pkg", pkg.take(120))
                put("title", title.take(200))
                put("body", body.take(500))
                put("result", result)
            }
            postRest("raw_notification_logs", obj, session.accessToken)
        } catch (_: Exception) {}
    }
}
