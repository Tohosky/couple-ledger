package com.coupleledger.app.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.coupleledger.app.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class PendingRawNotif(
    val pkg: String,
    val title: String,
    val body: String,
    val isBrokerage: Boolean,
    val tsMs: Long
)

class LocalCache(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("couple_ledger_prefs", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_ALIAS = "couple_ledger_session_aes"
        private const val GCM_IV_LEN = 12
        private const val GCM_TAG_BITS = 128
    }

    private fun getOrCreateAesKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encryptSecret(plain: String): String? = runCatching {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateAesKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val out = ByteArray(iv.size + ct.size)
        System.arraycopy(iv, 0, out, 0, iv.size)
        System.arraycopy(ct, 0, out, iv.size, ct.size)
        Base64.encodeToString(out, Base64.NO_WRAP)
    }.getOrNull()

    private fun decryptSecret(encoded: String): String? = runCatching {
        val raw = Base64.decode(encoded, Base64.NO_WRAP)
        if (raw.size <= GCM_IV_LEN) return@runCatching null
        val iv = raw.copyOfRange(0, GCM_IV_LEN)
        val ct = raw.copyOfRange(GCM_IV_LEN, raw.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateAesKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        String(cipher.doFinal(ct), Charsets.UTF_8)
    }.getOrNull()

    fun getSession(): SessionInfo? {
        val role = prefs.getString("role", null) ?: return null
        val email = prefs.getString("email", "") ?: ""
        val exp = prefs.getLong("expires_at", 0L)

        val encAccess = prefs.getString("enc_access_token", null)
        val encRefresh = prefs.getString("enc_refresh_token", null)
        if (!encAccess.isNullOrBlank() && !encRefresh.isNullOrBlank()) {
            val access = decryptSecret(encAccess)
            val refresh = decryptSecret(encRefresh)
            if (!access.isNullOrBlank() && !refresh.isNullOrBlank()) {
                return SessionInfo(access, refresh, role, email, exp)
            }
        }

        // Seamless migration from legacy plaintext tokens (erases plaintext immediately after encrypting)
        val legacyAccess = prefs.getString("access_token", null) ?: return null
        val legacyRefresh = prefs.getString("refresh_token", null) ?: return null
        val migrated = SessionInfo(legacyAccess, legacyRefresh, role, email, exp)
        saveSession(migrated)
        return migrated
    }

    fun saveSession(s: SessionInfo) {
        val encAccess = encryptSecret(s.accessToken)
        val encRefresh = encryptSecret(s.refreshToken)
        val ed = prefs.edit()
            .putString("role", s.role)
            .putString("email", s.email)
            .putLong("expires_at", s.expiresAtEpochSec)
        if (encAccess != null && encRefresh != null) {
            ed.putString("enc_access_token", encAccess)
                .putString("enc_refresh_token", encRefresh)
                .remove("access_token")
                .remove("refresh_token")
        } else {
            // Safe fallback only if OEM Keystore fails; remove any stale encrypted tokens
            ed.putString("access_token", s.accessToken)
                .putString("refresh_token", s.refreshToken)
                .remove("enc_access_token")
                .remove("enc_refresh_token")
        }
        ed.commit()
    }

    fun getLastSeenVersionCode(): Int = prefs.getInt("last_seen_version_code", 0)

    fun setLastSeenVersionCode(code: Int) {
        prefs.edit().putInt("last_seen_version_code", code).apply()
    }

    fun clearAll() {
        val keepVer = getLastSeenVersionCode()
        prefs.edit().clear().apply()
        if (keepVer > 0) setLastSeenVersionCode(keepVer)
    }

    fun getPendingNotifs(): List<PendingRawNotif> {
        return try {
            val raw = prefs.getString("pending_notif_queue", null) ?: return emptyList()
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                PendingRawNotif(
                    pkg = o.optString("pkg", ""),
                    title = o.optString("title", ""),
                    body = o.optString("body", ""),
                    isBrokerage = o.optBoolean("isBrokerage", false),
                    tsMs = o.optLong("tsMs", 0L)
                )
            }.filter { it.pkg.isNotEmpty() && (it.title.isNotEmpty() || it.body.isNotEmpty()) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun savePendingNotifs(list: List<PendingRawNotif>) {
        val arr = JSONArray()
        list.takeLast(50).forEach { item ->
            arr.put(JSONObject().apply {
                put("pkg", item.pkg)
                put("title", item.title)
                put("body", item.body)
                put("isBrokerage", item.isBrokerage)
                put("tsMs", item.tsMs)
            })
        }
        prefs.edit().putString("pending_notif_queue", arr.toString()).commit()
    }

    fun enqueuePendingNotif(pkg: String, title: String, body: String, isBrokerage: Boolean, nowMs: Long = System.currentTimeMillis()) {
        val cur = getPendingNotifs().toMutableList()
        val isDup = cur.any {
            it.pkg == pkg && it.title == title && it.body == body && (nowMs - it.tsMs) in 0..60_000L
        }
        if (isDup) return
        cur.add(PendingRawNotif(pkg, title, body, isBrokerage, nowMs))
        savePendingNotifs(cur.takeLast(50))
    }

    private val kstZone = java.time.ZoneId.of("Asia/Seoul")

    fun saveDashboard(role: String, month: String, state: DashboardState) {
        try {
            val json = serializeDashboard(state)
            val ed = prefs.edit().putString("dash_${role}_$month", json)
            if (month == state.currentMonth) {
                ed.putString("dash_${role}_latest", json)
            }
            ed.apply()
        } catch (_: Exception) {}
    }

    fun loadDashboard(role: String, month: String?, allowLatestFallback: Boolean = false): DashboardState? {
        return try {
            val raw = if (month.isNullOrBlank()) {
                prefs.getString("dash_${role}_latest", null)
            } else {
                prefs.getString("dash_${role}_$month", null)
                    ?: if (allowLatestFallback) prefs.getString("dash_${role}_latest", null) else null
            } ?: return null
            val d = deserializeDashboard(raw)
            if (!month.isNullOrBlank() && !allowLatestFallback && d.selectedMonth != month) {
                null
            } else {
                d
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Read-only local dedup check (NEVER writes to SharedPreferences so a failed network insert
     * can NEVER poison the cache and drop a real payment like Costco 122,650 KRW as a false duplicate!).
     * Call recordLocalIngestSuccess() ONLY after the transaction row is confirmed saved remotely.
     */
    fun isRecentLocalDuplicate(
        user: String,
        amount: Long,
        txType: String,
        merchantKey: String,
        approvalStamp: String,
        isProxy: Boolean,
        nowMs: Long
    ): Boolean {
        // For cross-app pay<->card pairs (isProxy != prevWasProxy), do NOT short-circuit locally:
        // let SupabaseClient's remote dedup perform bidirectional merge (real merchant + real card)!
        val amtKey = "dedup_ok_amt_${user}_${amount}_${txType}"
        val prevAmtTs = prefs.getLong(amtKey, 0L)
        val prevWasProxy = if (prevAmtTs > 0L) prefs.getBoolean("${amtKey}_proxy", isProxy) else isProxy
        val prevRecentAmt = prevAmtTs > 0L && (nowMs - prevAmtTs) in 0..600_000L
        if (prevRecentAmt && isProxy != prevWasProxy) {
            return false
        }
        if (approvalStamp.isNotBlank()) {
            val stampKey = "dedup_ok_stamp_${user}_${amount}_${txType}_${approvalStamp}"
            val prevStamp = prefs.getLong(stampKey, 0L)
            if (prevStamp > 0L && (nowMs - prevStamp) in 0..86_400_000L) {
                return true
            }
        }
        if (merchantKey.isBlank()) return false
        val exactKey = "dedup_ok_ex_${user}_${amount}_${txType}_$merchantKey"
        val prevExact = prefs.getLong(exactKey, 0L)
        if (prevExact > 0L && (nowMs - prevExact) in 0..90_000L) {
            return true
        }
        return false
    }

    fun recordLocalIngestSuccess(
        user: String,
        amount: Long,
        txType: String,
        merchantKey: String,
        approvalStamp: String,
        isProxy: Boolean,
        nowMs: Long
    ) {
        val mPart = merchantKey.ifBlank { "_empty_" }
        val amtKey = "dedup_ok_amt_${user}_${amount}_${txType}"
        val editor = prefs.edit()
        if (approvalStamp.isNotBlank()) {
            editor.putLong("dedup_ok_stamp_${user}_${amount}_${txType}_${approvalStamp}", nowMs)
        }
        editor.putLong("dedup_ok_ex_${user}_${amount}_${txType}_$mPart", nowMs)
        editor.putLong(amtKey, nowMs)
        editor.putBoolean("${amtKey}_proxy", isProxy)
        editor.putString("${amtKey}_m", mPart)
        editor.apply()
    }

    private fun serializeDashboard(d: DashboardState): String {
        val root = JSONObject()
        root.put("role", d.role)
        root.put("selectedMonth", d.selectedMonth)
        root.put("currentMonth", d.currentMonth)

        root.put("monthTx", JSONArray().apply {
            d.monthTx.forEach { t ->
                put(JSONObject().apply {
                    put("id", t.id); put("ms", t.occurredAtMs); put("ds", t.dateStr); put("ts", t.timeStr)
                    put("m", t.month); put("u", t.user); put("bt", t.budgetType); put("tt", t.txType)
                    put("pm", t.paymentMethod); put("mc", t.merchant); put("amt", t.amount)
                    put("cat", t.category); put("memo", t.memo); put("cs", t.confirmStatus)
                    put("lf", t.linkedFixedId)
                    put("ls", t.linkedSavingsId)
                })
            }
        })
        root.put("unconfirmedTx", JSONArray().apply {
            d.unconfirmedTx.forEach { t ->
                put(JSONObject().apply {
                    put("id", t.id); put("ms", t.occurredAtMs); put("ds", t.dateStr); put("ts", t.timeStr)
                    put("m", t.month); put("u", t.user); put("bt", t.budgetType); put("tt", t.txType)
                    put("pm", t.paymentMethod); put("mc", t.merchant); put("amt", t.amount)
                    put("cat", t.category); put("memo", t.memo); put("cs", t.confirmStatus)
                    put("lf", t.linkedFixedId)
                    put("ls", t.linkedSavingsId)
                })
            }
        })
        root.put("monthBudgets", JSONArray().apply {
            d.monthBudgets.forEach { b ->
                put(JSONObject().apply {
                    put("id", b.id); put("m", b.month); put("bt", b.budgetType); put("cat", b.category); put("tgt", b.target)
                })
            }
        })
        root.put("fixedExpenses", JSONArray().apply {
            d.fixedExpenses.forEach { f ->
                put(JSONObject().apply {
                    put("id", f.id); put("n", f.name); put("bt", f.budgetType); put("pd", f.payDay)
                    put("amt", f.amount); put("pm", f.paymentMethod); put("st", f.status)
                    put("mk", f.matchKeywords); put("ow", f.owner)
                })
            }
        })
        root.put("savings", JSONArray().apply {
            d.savings.forEach { s ->
                put(JSONObject().apply {
                    put("id", s.id); put("at", s.accountType); put("ow", s.owner); put("n", s.name)
                    put("md", s.monthlyDeposit); put("er", s.expectedReturn); put("tr", s.taxRate)
                    put("mat", s.maturityDate); put("cv", s.currentValue)
                    put("pyd", s.priorYearDeposit); put("pydy", s.priorDepositYear)
                    put("cb", s.cashBalance); put("cbu", s.cashBalanceUsd)
                    put("brk", s.brokerage); put("am", s.accountMask)
                    if (s.openYear != null) put("oy", s.openYear)
                    put("ptd", s.priorTotalDeposit)
                })
            }
        })
        root.put("paymentMethods", JSONArray().apply {
            d.paymentMethods.forEach { p ->
                put(JSONObject().apply {
                    put("id", p.id); put("n", p.name); put("ow", p.owner); put("db", p.defaultBudget); put("tp", p.type)
                })
            }
        })
        root.put("trend", JSONArray().apply {
            d.trend.forEach { tr ->
                put(JSONObject().apply {
                    put("m", tr.month); put("inc", tr.income); put("exp", tr.expense)
                })
            }
        })
        root.put("recurringCandidates", JSONArray().apply {
            d.recurringCandidates.forEach { c ->
                put(JSONObject().apply {
                    put("mk", c.merchantKey); put("mc", c.merchant); put("tt", c.txType); put("bt", c.budgetType)
                    put("pm", c.paymentMethod); put("cat", c.category); put("aa", c.avgAmount)
                    put("td", c.typicalDay); put("cnt", c.count); put("lds", c.lastDateStr)
                })
            }
        })
        root.put("excludedKeywords", JSONArray().apply {
            d.excludedKeywords.forEach { ek ->
                put(JSONObject().apply {
                    put("kw", ek.keyword); put("nt", ek.note)
                })
            }
        })
        root.put("categoryRules", JSONArray().apply {
            d.categoryRules.forEach { cr ->
                put(JSONObject().apply {
                    put("id", cr.id); put("kw", cr.keyword); put("tt", cr.txType)
                    put("cat", cr.category); put("bo", cr.budgetOverride); put("dn", cr.displayName)
                })
            }
        })
        root.put("fixedLogs", JSONArray().apply {
            d.fixedLogs.forEach { fl ->
                put(JSONObject().apply {
                    put("fid", fl.fixedId); put("m", fl.month); put("tid", fl.txId)
                    put("src", fl.source); put("lbl", fl.paidAtLabel)
                })
            }
        })
        root.put("prevMonthSpentByCat", JSONObject().apply {
            d.prevMonthSpentByCat.forEach { (k, v) -> put(k, v) }
        })
        root.put("prevMonthTx", JSONArray().apply {
            d.prevMonthTx.forEach { t ->
                put(JSONObject().apply {
                    put("id", t.id); put("ms", t.occurredAtMs); put("ds", t.dateStr); put("ts", t.timeStr)
                    put("m", t.month); put("u", t.user); put("bt", t.budgetType); put("tt", t.txType)
                    put("pm", t.paymentMethod); put("mc", t.merchant); put("amt", t.amount)
                    put("cat", t.category); put("memo", t.memo); put("cs", t.confirmStatus)
                    put("lf", t.linkedFixedId)
                    put("ls", t.linkedSavingsId)
                })
            }
        })
        root.put("prevFixedLogs", JSONArray().apply {
            d.prevFixedLogs.forEach { fl ->
                put(JSONObject().apply {
                    put("fid", fl.fixedId); put("m", fl.month); put("tid", fl.txId)
                    put("src", fl.source); put("lbl", fl.paidAtLabel)
                })
            }
        })
        root.put("customCategories", JSONArray().apply {
            d.customCategories.forEach { cc ->
                put(JSONObject().apply {
                    put("id", cc.id); put("tt", cc.txType); put("n", cc.name); put("ic", cc.icon)
                })
            }
        })
        root.put("yearlySavedByAccount", JSONObject().apply {
            d.yearlySavedByAccount.forEach { (k, v) -> put(k, v) }
        })
        root.put("cumulativeSavedByAccount", JSONObject().apply {
            d.cumulativeSavedByAccount.forEach { (k, v) -> put(k, v) }
        })
        root.put("holdings", JSONArray().apply {
            d.holdings.forEach { h ->
                put(JSONObject().apply {
                    put("id", h.id); put("aid", h.accountId); put("tk", h.ticker); put("mk", h.market)
                    put("n", h.name); put("cur", h.currency); put("q", h.quantity); put("ap", h.avgPrice)
                    put("tw", h.targetWeight); put("lp", h.lastPrice); put("pc", h.prevClose)
                    put("pu", h.priceUpdatedAt); put("al", h.aliases)
                })
            }
        })
        root.put("usdKrwRate", d.usdKrwRate)
        root.put("usdKrwUpdatedAt", d.usdKrwUpdatedAt)
        root.put("snapshots", JSONArray().apply {
            d.snapshots.forEach { s ->
                put(JSONObject().apply {
                    put("m", s.month); put("aid", s.accountId); put("ip", s.investedPrincipal)
                    put("ev", s.evalValue); put("up", s.unrealizedPl); put("ds", s.dividendSum); put("fx", s.fxRate)
                })
            }
        })
        root.put("dividends", JSONArray().apply {
            d.dividends.forEach { dv ->
                put(JSONObject().apply {
                    put("id", dv.id); put("aid", dv.accountId); put("hid", dv.holdingId)
                    put("pd", dv.paidDate); put("m", dv.month); put("tk", dv.ticker)
                    put("n", dv.name); put("cur", dv.currency); put("an", dv.amountNative)
                    put("ak", dv.amountKrw); put("fx", dv.fxRate); put("memo", dv.memo); put("src", dv.source)
                })
            }
        })
        root.put("divSchedules", JSONArray().apply {
            d.divSchedules.forEach { ds ->
                put(JSONObject().apply {
                    put("sk", ds.symbolKey); put("tk", ds.ticker); put("mk", ds.market); put("cur", ds.currency)
                    put("cad", ds.cadence); put("aps", ds.annualPerShare); put("la", ds.lastAmount)
                    put("le", ds.lastExDate)
                    put("evs", JSONArray().apply {
                        ds.events.forEach { e ->
                            put(JSONObject().apply { put("ed", e.exDate); put("m", e.month); put("a", e.amount) })
                        }
                    })
                })
            }
        })
        root.put("pendingInvNotifs", JSONArray().apply {
            d.pendingInvNotifs.forEach { n ->
                put(JSONObject().apply {
                    put("id", n.id); put("ral", n.receivedAtLabel); put("mr", n.memberRole)
                    put("et", n.eventType); put("brk", n.brokerage); put("ah", n.accountHint)
                    put("ma", n.matchedAccountId); put("mh", n.matchedHoldingId); put("tk", n.tickerOrName)
                    put("q", n.quantity); put("up", n.unitPrice); put("cur", n.currency)
                    put("an", n.amountNative); put("rt", n.rawTitle); put("rb", n.rawBody); put("st", n.status)
                })
            }
        })
        root.put("rawNotifLogs", JSONArray().apply {
            d.rawNotifLogs.forEach { rl ->
                put(JSONObject().apply {
                    put("id", rl.id); put("ral", rl.receivedAtLabel); put("rl", rl.role)
                    put("pkg", rl.appPkg); put("tl", rl.title); put("bd", rl.body); put("res", rl.result)
                })
            }
        })
        return root.toString()
    }

    private fun deserializeDashboard(raw: String): DashboardState {
        val root = JSONObject(raw)
        fun parseTxList(arr: JSONArray): List<TxItem> = List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            TxItem(
                o.getString("id"), o.getLong("ms"), o.getString("ds"), o.getString("ts"),
                o.getString("m"), o.getString("u"), o.getString("bt"), o.getString("tt"),
                o.getString("pm"), o.getString("mc"), o.getLong("amt"), o.getString("cat"),
                o.optString("memo", ""), o.getString("cs"),
                o.optString("lf", ""), o.optString("ls", "")
            )
        }
        val budgets = root.getJSONArray("monthBudgets").let { a ->
            List(a.length()) { i ->
                val o = a.getJSONObject(i)
                MonthlyBudget(o.getString("id"), o.getString("m"), o.getString("bt"), o.getString("cat"), o.getLong("tgt"))
            }
        }
        val fixed = root.getJSONArray("fixedExpenses").let { a ->
            List(a.length()) { i ->
                val o = a.getJSONObject(i)
                FixedExpense(
                    o.getString("id"), o.getString("n"), o.getString("bt"),
                    o.getInt("pd"), o.getLong("amt"), o.getString("pm"), o.getString("st"),
                    o.optString("mk", ""),
                    o.optString("ow", if (o.getString("bt") == "아내용돈") "아내" else "남편")
                )
            }
        }
        val sav = root.getJSONArray("savings").let { a ->
            List(a.length()) { i ->
                val o = a.getJSONObject(i)
                SavingsAccount(
                    id = o.getString("id"),
                    accountType = o.getString("at"),
                    owner = o.getString("ow"),
                    name = o.getString("n"),
                    monthlyDeposit = o.getLong("md"),
                    expectedReturn = o.getDouble("er"),
                    taxRate = o.getDouble("tr"),
                    maturityDate = o.optString("mat", ""),
                    currentValue = o.getLong("cv"),
                    priorYearDeposit = o.optLong("pyd", 0L),
                    priorDepositYear = if (o.has("pydy") && !o.isNull("pydy")) o.optInt("pydy", 0) else 0,
                    cashBalance = o.optLong("cb", 0L),
                    cashBalanceUsd = o.optDouble("cbu", 0.0),
                    brokerage = o.optString("brk", ""),
                    accountMask = o.optString("am", ""),
                    openYear = if (o.has("oy") && !o.isNull("oy")) o.optInt("oy") else null,
                    priorTotalDeposit = o.optLong("ptd", 0L)
                )
            }
        }
        val pms = root.getJSONArray("paymentMethods").let { a ->
            List(a.length()) { i ->
                val o = a.getJSONObject(i)
                PaymentMethod(o.getString("id"), o.getString("n"), o.getString("ow"), o.getString("db"), o.getString("tp"))
            }
        }
        val tr = root.getJSONArray("trend").let { a ->
            List(a.length()) { i ->
                val o = a.getJSONObject(i)
                MonthlyTrend(o.getString("m"), o.getLong("inc"), o.getLong("exp"))
            }
        }
        val rec = root.optJSONArray("recurringCandidates")?.let { a ->
            List(a.length()) { i ->
                val o = a.getJSONObject(i)
                RecurringCandidate(o.getString("mk"), o.getString("mc"), o.getString("tt"), o.getString("bt"), o.getString("pm"), o.getString("cat"), o.getLong("aa"), o.getInt("td"), o.getInt("cnt"), o.getString("lds"))
            }
        } ?: emptyList()
        val eks = root.optJSONArray("excludedKeywords")?.let { a ->
            List(a.length()) { i ->
                val o = a.getJSONObject(i)
                ExcludedKeyword(o.getString("kw"), o.optString("nt", ""))
            }
        } ?: emptyList()
        val crs = root.optJSONArray("categoryRules")?.let { a ->
            List(a.length()) { i ->
                val o = a.getJSONObject(i)
                CategoryRule(
                    o.getString("id"), o.getString("kw"),
                    o.optString("tt", ""), o.optString("cat", ""), o.optString("bo", ""), o.optString("dn", "")
                )
            }
        } ?: emptyList()
        val fls = root.optJSONArray("fixedLogs")?.let { a ->
            List(a.length()) { i ->
                val o = a.getJSONObject(i)
                FixedExpenseLog(
                    o.getString("fid"), o.getString("m"),
                    o.optString("tid", ""), o.optString("src", "수동"), o.optString("lbl", "")
                )
            }
        } ?: emptyList()
        val prevFls = root.optJSONArray("prevFixedLogs")?.let { a ->
            List(a.length()) { i ->
                val o = a.getJSONObject(i)
                FixedExpenseLog(
                    o.getString("fid"), o.getString("m"),
                    o.optString("tid", ""), o.optString("src", "수동"), o.optString("lbl", "")
                )
            }
        } ?: emptyList()
        val prevTx = root.optJSONArray("prevMonthTx")?.let { parseTxList(it) } ?: emptyList()
        val prevCat = mutableMapOf<String, Long>()
        root.optJSONObject("prevMonthSpentByCat")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                prevCat[k] = obj.optLong(k, 0L)
            }
        }
        val ccs = root.optJSONArray("customCategories")?.let { a ->
            List(a.length()) { i ->
                val o = a.getJSONObject(i)
                CustomCategory(o.getString("id"), o.optString("tt", "지출"), o.getString("n"), o.optString("ic", "🏷️"))
            }
        } ?: emptyList()
        val ysMap = mutableMapOf<String, Long>()
        root.optJSONObject("yearlySavedByAccount")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                ysMap[k] = obj.optLong(k, 0L)
            }
        }
        val csMap = mutableMapOf<String, Long>()
        root.optJSONObject("cumulativeSavedByAccount")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                csMap[k] = obj.optLong(k, 0L)
            }
        }
        val holdings = root.optJSONArray("holdings")?.let { a ->
            List(a.length()) { i ->
                val o = a.getJSONObject(i)
                PortfolioHolding(
                    id = o.getString("id"), accountId = o.getString("aid"), ticker = o.getString("tk"),
                    market = o.optString("mk", "KR"), name = o.optString("n", o.getString("tk")),
                    currency = o.optString("cur", "KRW"), quantity = o.optDouble("q", 0.0),
                    avgPrice = o.optDouble("ap", 0.0), targetWeight = o.optDouble("tw", 0.0),
                    lastPrice = o.optDouble("lp", 0.0), prevClose = o.optDouble("pc", 0.0),
                    priceUpdatedAt = o.optString("pu", ""), aliases = o.optString("al", "")
                )
            }
        } ?: emptyList()

        val snaps = root.optJSONArray("snapshots")?.let { a ->
            List(a.length()) { i ->
                val o = a.getJSONObject(i)
                PortfolioSnapshot(
                    o.optString("m"), o.optString("aid"), o.optLong("ip", 0L),
                    o.optLong("ev", 0L), o.optLong("up", 0L), o.optLong("ds", 0L), o.optDouble("fx", 1400.0)
                )
            }
        } ?: emptyList()
        val divs = root.optJSONArray("dividends")?.let { a ->
            List(a.length()) { i ->
                val o = a.getJSONObject(i)
                DividendLog(
                    o.optString("id"), o.optString("aid"), o.optString("hid"),
                    o.optString("pd"), o.optString("m"), o.optString("tk"),
                    o.optString("n"), o.optString("cur", "KRW"), o.optDouble("an", 0.0),
                    o.optLong("ak", 0L), o.optDouble("fx", 1.0), o.optString("memo"), o.optString("src")
                )
            }
        } ?: emptyList()
        val divScheds = root.optJSONArray("divSchedules")?.let { a ->
            List(a.length()) { i ->
                val o = a.getJSONObject(i)
                val evs = o.optJSONArray("evs")?.let { ea ->
                    List(ea.length()) { j ->
                        val eo = ea.getJSONObject(j)
                        DivScheduleEvent(eo.optString("ed"), eo.optString("m"), eo.optDouble("a", 0.0))
                    }
                } ?: emptyList()
                DividendSchedule(
                    o.optString("sk"), o.optString("tk"), o.optString("mk", "KR"), o.optString("cur", "KRW"),
                    o.optString("cad", "없음"), o.optDouble("aps", 0.0), o.optDouble("la", 0.0), o.optString("le"), evs
                )
            }
        } ?: emptyList()
        val invNotifs = root.optJSONArray("pendingInvNotifs")?.let { a ->
            List(a.length()) { i ->
                val o = a.getJSONObject(i)
                InvestmentNotification(
                    o.optString("id"), o.optString("ral"), o.optString("mr"), o.optString("et"),
                    o.optString("brk"), o.optString("ah"), o.optString("ma"), o.optString("mh"),
                    o.optString("tk"), o.optDouble("q", 0.0), o.optDouble("up", 0.0), o.optString("cur", "KRW"),
                    o.optDouble("an", 0.0), o.optString("rt"), o.optString("rb"), o.optString("st", "대기")
                )
            }
        } ?: emptyList()
        val rawLogs = root.optJSONArray("rawNotifLogs")?.let { a ->
            List(a.length()) { i ->
                val o = a.getJSONObject(i)
                RawNotifLog(o.optString("id"), o.optString("ral"), o.optString("rl"), o.optString("pkg"), o.optString("tl"), o.optString("bd"), o.optString("res"))
            }
        } ?: emptyList()

        return DashboardState(
            role = root.getString("role"),
            selectedMonth = root.getString("selectedMonth"),
            currentMonth = root.getString("currentMonth"),
            monthTx = parseTxList(root.getJSONArray("monthTx")),
            unconfirmedTx = parseTxList(root.getJSONArray("unconfirmedTx")),
            monthBudgets = budgets,
            fixedExpenses = fixed,
            savings = sav,
            paymentMethods = pms,
            trend = tr,
            recurringCandidates = rec,
            excludedKeywords = eks,
            categoryRules = crs,
            fixedLogs = fls,
            prevMonthSpentByCat = prevCat,
            prevMonthTx = prevTx,
            prevFixedLogs = prevFls,
            rawNotifLogs = rawLogs,
            customCategories = ccs,
            yearlySavedByAccount = ysMap,
            cumulativeSavedByAccount = csMap,
            holdings = holdings,
            snapshots = snaps,
            dividends = divs,
            divSchedules = divScheds,
            pendingInvNotifs = invNotifs,
            usdKrwRate = root.optDouble("usdKrwRate", 1400.0).takeIf { it > 500.0 } ?: 1400.0,
            usdKrwUpdatedAt = root.optString("usdKrwUpdatedAt", "")
        )
    }
}
