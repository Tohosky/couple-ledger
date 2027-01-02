package com.coupleledger.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.coupleledger.app.model.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val kstZoneTabs: ZoneId = ZoneId.of("Asia/Seoul")

private fun tnumStyle(base: TextStyle = TextStyle.Default): TextStyle =
    base.copy(fontFeatureSettings = "tnum")

private data class CashFlowSummary(
    val totalIncome: Long,
    val totalFixedAll: Long,
    val totalFixedPaid: Long,
    val fixedDoneCount: Int,
    val totalSaving: Long,
    val jointVarSpent: Long,
    val husbSpent: Long,
    val wifeSpent: Long,
    val freeBalance: Long,
    val saveRateStr: String
)

private fun computeCashFlow(d: DashboardState): CashFlowSummary {
    val txs = d.monthTx
    val totalInc = txs.filter { it.txType == "수입" }.sumOf { it.amount }
    val paidIds = d.fixedLogs.map { it.fixedId }.toSet()
    val activeFixedIds = d.fixedExpenses
        .filterNot { Regex("^\\[(수입|이체|저축)\\]").containsMatchIn(it.name) }
        .map { it.id }
        .toSet()
    val linkedByFixed = txs.filter { it.txType == "지출" && it.linkedFixedId.isNotEmpty() && activeFixedIds.contains(it.linkedFixedId) }
        .groupBy { it.linkedFixedId }

    var totalFixedEffective = 0L
    var totalFixedPaid = 0L
    var fixedDoneCount = 0
    for (f in d.fixedExpenses) {
        if (Regex("^\\[(수입|이체|저축)\\]").containsMatchIn(f.name)) continue
        val linkedTxs = linkedByFixed[f.id].orEmpty()
        if (linkedTxs.isNotEmpty()) {
            val actualAmt = linkedTxs.sumOf { it.amount }
            totalFixedEffective += actualAmt
            totalFixedPaid += actualAmt
            fixedDoneCount++
        } else if (paidIds.contains(f.id)) {
            totalFixedEffective += f.amount
            totalFixedPaid += f.amount
            fixedDoneCount++
        } else {
            totalFixedEffective += f.amount
        }
    }

    val totalSaving = txs.filter { it.txType == "저축" }.sumOf { it.amount }
    // Active linked transactions are excluded from variable totals to avoid double counting;
    // orphaned linkedFixedId rows (deleted or non-expense fixed items) stay in variable totals so money never vanishes!
    val isVarTx: (TxItem) -> Boolean = { it.txType == "지출" && (it.linkedFixedId.isEmpty() || !activeFixedIds.contains(it.linkedFixedId)) }
    val jointVar = txs.filter { isVarTx(it) && it.budgetType == "공동" }.sumOf { it.amount }
    val husbSpent = txs.filter { isVarTx(it) && it.budgetType == "남편용돈" }.sumOf { it.amount }
    val wifeSpent = txs.filter { isVarTx(it) && it.budgetType == "아내용돈" }.sumOf { it.amount }
    // Deduct only actually paid fixed expenses (linked transactions or completed logs), excluding upcoming unpaid items.
    val free = totalInc - totalFixedPaid - jointVar - husbSpent - wifeSpent - totalSaving
    val rate = if (totalInc > 0L) String.format("%.1f", (totalSaving * 100.0) / totalInc) else "0.0"
    return CashFlowSummary(totalInc, totalFixedEffective, totalFixedPaid, fixedDoneCount, totalSaving, jointVar, husbSpent, wifeSpent, free, rate)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TxRow(
    tx: TxItem,
    activeRole: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit = onClick
) {
    val haptics = LocalHapticFeedback.current
    val isInc = tx.txType == "수입"
    val isSave = tx.txType == "저축"
    val isXfer = tx.txType == "이체"
    val isCancel = tx.txType == "지출" && tx.amount < 0L
    val isLinked = tx.linkedFixedId.isNotEmpty()
    val amtColor = when {
        isInc -> AppColors.Green
        isSave -> AppColors.Blue
        isCancel -> AppColors.Blue
        isXfer -> AppColors.Muted
        else -> AppColors.Text
    }
    val sign = when {
        isInc -> "+"
        isXfer -> ""
        tx.amount < 0L -> ""
        else -> "-"
    }
    val (tagText, tagBg, tagFg) = when {
        isInc -> Triple("수입", AppColors.GreenSoft, AppColors.Green)
        isSave -> Triple("저축", AppColors.BlueSoft, AppColors.Blue)
        isXfer -> Triple("이체", AppColors.Bg, AppColors.Muted)
        isLinked -> Triple("고정", AppColors.AmberSoft, AppColors.Amber)
        tx.confirmStatus == "미확인" -> Triple("확인", AppColors.RedSoft, AppColors.Red)
        else -> Triple("지출", AppColors.Bg, AppColors.Sub)
    }
    val locked = tx.budgetType == LedgerConstants.otherAllowance(activeRole)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                }
            )
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(42.dp)
                    .height(26.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(tagBg),
                contentAlignment = Alignment.Center
            ) {
                Text(tagText, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = tagFg)
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    (if (locked) "🔒 " else "") + tx.merchant,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = AppColors.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val catLabel = if (isLinked) "고정지출 연결" else tx.category
                Text(
                    "${tx.dateStr.takeLast(5).replace("-", "/")} · ${tx.paymentMethod} · $catLabel",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Normal,
                    color = AppColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            "$sign${Fmt.won(abs(tx.amount))}",
            style = tnumStyle(TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = amtColor))
        )
    }
}

@Composable
fun RecurringCandidatesCard(
    candidates: List<RecurringCandidate>,
    onRegister: (RecurringCandidate) -> Unit,
    onIgnore: (String) -> Unit
) {
    if (candidates.isEmpty()) return
    TossCard(containerColor = Color(0xFFF6FAFF), borderColor = Color(0xFFDCEBFF)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("반복 거래 감지 (${candidates.size}건)", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF1D4ED8))
            Text("고정지출로 자동 등록", fontSize = 12.sp, color = AppColors.Sub)
        }
        Spacer(Modifier.height(10.dp))
        candidates.forEachIndexed { idx, c ->
            if (idx > 0) HorizontalDivider(color = Color(0xFFE2EDFF), modifier = Modifier.padding(vertical = 8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(c.merchant, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${Fmt.won(c.avgAmount)} · 매월 ${c.typicalDay}일경 (${c.count}회)", fontSize = 12.sp, color = AppColors.Sub)
                }
                Spacer(Modifier.width(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        color = Color(0xFFE5E7EB), shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { onIgnore(c.merchantKey) }
                    ) {
                        Text("무시", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Color(0xFF4B5563), modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                    Surface(
                        color = AppColors.Blue, shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { onRegister(c) }
                    ) {
                        Text("등록", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun HomeTab(
    d: DashboardState,
    onCategoryClick: (String) -> Unit,
    onViewAllClick: () -> Unit,
    onTxClick: (TxItem) -> Unit,
    onTxLongClick: (TxItem) -> Unit = onTxClick,
    onEditBudgets: () -> Unit,
    onAllowanceClick: (String) -> Unit = {},
    onOpenTriage: () -> Unit,
    onOpenInvNotifs: () -> Unit = {},
    jointIncludePlanned: Boolean = false,
    onToggleJointIncludePlanned: (Boolean) -> Unit = {},
    onRegisterRecurring: (RecurringCandidate) -> Unit,
    onIgnoreRecurring: (String) -> Unit
) {
    val cf = computeCashFlow(d)
    val txs = d.monthTx
    val budgets = d.monthBudgets
    val husbBudget = budgets.filter { it.budgetType == "남편용돈" }.sumOf { it.target }
    val wifeBudget = budgets.filter { it.budgetType == "아내용돈" }.sumOf { it.target }
    val mm = d.selectedMonth.substringAfter("-").toIntOrNull() ?: 1

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 0. Conditional unconfirmed notification banner (replaces dedicated Inbox tab!)
        if (d.unconfirmedTx.isNotEmpty()) {
            item {
                Surface(
                    color = AppColors.AmberSoft,
                    border = BorderStroke(1.dp, AppColors.AmberBorder),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenTriage)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("정리할 미확인 알림 ${d.unconfirmedTx.size}건", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF92400E))
                            Text("확인 후 카테고리 지정", fontSize = 12.sp, color = Color(0xFF8B6A2B))
                        }
                        Text("정리 ›", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Amber)
                    }
                }
            }
        }

        // 0.5 Conditional pending brokerage/investment notification banner on Home
        if (d.pendingInvNotifs.isNotEmpty()) {
            item {
                Surface(
                    color = AppColors.AmberSoft,
                    border = BorderStroke(1.dp, AppColors.AmberBorder),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenInvNotifs)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("증권사 알림 확인 대기 ${d.pendingInvNotifs.size}건", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF92400E))
                            Text("눌러서 수량·평단·분배금·예수금 반영", fontSize = 12.sp, color = Color(0xFF8B6A2B))
                        }
                        Text("확인 ›", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue)
                    }
                }
            }
        }

        // 1. Hero Card: Cash Flow Free Balance
        item {
            TossCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${mm}월 자유 잔액 (수입 기준)", fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = AppColors.Sub)
                    Surface(
                        color = AppColors.Bg, shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.clickable(onClick = onEditBudgets)
                    ) {
                        Text(
                            "예산 수정",
                            fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Color(0xFF4E5968),
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    Fmt.won(cf.freeBalance),
                    style = tnumStyle(
                        TextStyle(
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.8).sp,
                            color = if (cf.freeBalance < 0L) AppColors.Red else AppColors.Text
                        )
                    )
                )
                Spacer(Modifier.height(14.dp))

                // Stacked Cash Flow Bar (clamp positive segments so refunds never overflow bar width)
                val barFixed = cf.totalFixedPaid.coerceAtLeast(0L)
                val barLiving = (cf.jointVarSpent + cf.husbSpent + cf.wifeSpent).coerceAtLeast(0L)
                val barSaving = cf.totalSaving.coerceAtLeast(0L)
                val baseDenom = maxOf(cf.totalIncome, barFixed + barLiving + barSaving, 1L)
                val fWeight = (barFixed.toFloat() / baseDenom).coerceIn(0f, 1f)
                val lWeight = (barLiving.toFloat() / baseDenom).coerceIn(0f, 1f)
                val sWeight = (barSaving.toFloat() / baseDenom).coerceIn(0f, 1f)
                val remWeight = (1f - fWeight - lWeight - sWeight).coerceAtLeast(0f)
                Row(
                    modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(999.dp)).background(Color(0xFFEEF1F5))
                ) {
                    if (fWeight > 0.005f) Box(Modifier.weight(fWeight).fillMaxHeight().background(Color(0xFFF59E0B)))
                    if (lWeight > 0.005f) Box(Modifier.weight(lWeight).fillMaxHeight().background(AppColors.Red))
                    if (sWeight > 0.005f) Box(Modifier.weight(sWeight).fillMaxHeight().background(AppColors.Blue))
                    if (remWeight > 0.005f) Box(Modifier.weight(remWeight).fillMaxHeight())
                }

                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = Color(0xFFF2F4F6))
                Spacer(Modifier.height(12.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    FlowMetric("수입(급여)", "+${Fmt.short(cf.totalIncome)}", AppColors.Green, Modifier.weight(1f))
                    FlowMetric("● 고정지출(완료)", "-${Fmt.short(cf.totalFixedPaid)}", AppColors.Text, Modifier.weight(1f), Color(0xFFF59E0B))
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    FlowMetric("● 생활비·용돈", "-${Fmt.short(cf.jointVarSpent + cf.husbSpent + cf.wifeSpent)}", AppColors.Text, Modifier.weight(1f), AppColors.Red)
                    FlowMetric("● 저축이체", "-${Fmt.short(cf.totalSaving)}", AppColors.Blue, Modifier.weight(1f), AppColors.Blue)
                }

                val unpaidFixedAll = (cf.totalFixedAll - cf.totalFixedPaid).coerceAtLeast(0L)
                if (unpaidFixedAll > 0L) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "미납 고정지출 예정 ${Fmt.won(unpaidFixedAll)} 별도 (완료분만 차감됨)",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppColors.Muted
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(AppColors.BlueSoft)
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("이번 달 총 저축 완료", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Text)
                    Text(
                        "${Fmt.won(cf.totalSaving)} (${cf.saveRateStr}%)",
                        style = tnumStyle(TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue))
                    )
                }
            }
        }

        // 2. Husband & Wife Allowances (include linked AND manually-checked fixed subscriptions so totals match freeBalance & MoM)
        item {
            val allowPaidIds = d.fixedLogs.map { it.fixedId }.toSet()
            val allowLinkedIds = txs.filter { it.txType == "지출" && it.linkedFixedId.isNotEmpty() }.map { it.linkedFixedId }.toSet()
            val hcManualFixed = d.fixedExpenses.filter {
                it.budgetType == "남편용돈" && !Regex("^\\[(수입|이체|저축)\\]").containsMatchIn(it.name) &&
                    allowPaidIds.contains(it.id) && !allowLinkedIds.contains(it.id)
            }.sumOf { it.amount }
            val jhManualFixed = d.fixedExpenses.filter {
                it.budgetType == "아내용돈" && !Regex("^\\[(수입|이체|저축)\\]").containsMatchIn(it.name) &&
                    allowPaidIds.contains(it.id) && !allowLinkedIds.contains(it.id)
            }.sumOf { it.amount }
            val hcAll = txs.filter { it.txType == "지출" && it.budgetType == "남편용돈" }.sumOf { it.amount } + hcManualFixed
            val jhAll = txs.filter { it.txType == "지출" && it.budgetType == "아내용돈" }.sumOf { it.amount } + jhManualFixed
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AllowanceCard("희찬 용돈", husbBudget, hcAll, AppColors.Purple, Modifier.weight(1f)) { onAllowanceClick("남편용돈") }
                AllowanceCard("지혜 용돈", wifeBudget, jhAll, AppColors.Pink, Modifier.weight(1f)) { onAllowanceClick("아내용돈") }
            }
        }

        // 3. Joint Category Breakdown (DEFAULT: actual spending only; toggle to include unpaid planned fixed!)
        item {
            val fixedById = d.fixedExpenses.associateBy { it.id }
            val paidIds = d.fixedLogs.map { it.fixedId }.toSet()
            val linkedFixedIds = txs.filter { it.txType == "지출" && it.linkedFixedId.isNotEmpty() }.map { it.linkedFixedId }.toSet()

            val actualByCat = mutableMapOf<String, Long>()
            txs.filter { it.budgetType == "공동" && it.txType == "지출" }.forEach { t ->
                val resolvedCat = if (t.category == "고정지출" && t.linkedFixedId.isNotEmpty()) {
                    val fx = fixedById[t.linkedFixedId]
                    if (fx != null) LedgerConstants.inferFixedCategory(fx.name, fx.matchKeywords) else t.category
                } else t.category
                actualByCat[resolvedCat] = (actualByCat[resolvedCat] ?: 0L) + t.amount
            }
            val plannedByCat = mutableMapOf<String, Long>()
            d.fixedExpenses.filter { it.budgetType == "공동" && !Regex("^\\[(수입|이체|저축)\\]").containsMatchIn(it.name) }.forEach { fx ->
                if (!linkedFixedIds.contains(fx.id)) {
                    val resolvedCat = LedgerConstants.inferFixedCategory(fx.name, fx.matchKeywords)
                    if (paidIds.contains(fx.id)) {
                        actualByCat[resolvedCat] = (actualByCat[resolvedCat] ?: 0L) + fx.amount
                    } else {
                        plannedByCat[resolvedCat] = (plannedByCat[resolvedCat] ?: 0L) + fx.amount
                    }
                }
            }
            val unpaidJointTotal = plannedByCat.values.sum()

            val jointCats = LedgerConstants.jointCategoriesWithCustom(d.customCategories)
            val extraCats = (actualByCat.keys + (if (jointIncludePlanned) plannedByCat.keys else emptySet()))
                .filter { it !in jointCats && ((actualByCat[it] ?: 0L) != 0L || (jointIncludePlanned && (plannedByCat[it] ?: 0L) != 0L)) }
                .distinct()
            val allDisplayCats = jointCats + extraCats

            data class CatRowStat(
                val cat: String,
                val displayed: Long,
                val tgt: Long,
                val prev: Long,
                val pct: Int,
                val color: Color,
                val plan: Long
            )
            val catStats = allDisplayCats.mapIndexed { idx, cat ->
                val tgt = budgets.firstOrNull { it.budgetType == "공동" && it.category == cat }?.target ?: 0L
                val act = actualByCat[cat] ?: 0L
                val plan = if (jointIncludePlanned) (plannedByCat[cat] ?: 0L) else 0L
                val prev = d.prevMonthSpentByCat[cat] ?: 0L
                val displayed = act + plan
                val pct = if (tgt > 0) ((displayed * 100.0) / tgt).roundToInt() else 0
                val clr = if (cat == "미분류") Color(0xFF94A3B8) else AppColors.DonutPalette[idx % AppColors.DonutPalette.size]
                CatRowStat(cat, displayed, tgt, prev, pct, clr, plan)
            }
            val totalJointForChart = catStats.sumOf { it.displayed }

            TossCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("공동 생활비", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                    Surface(color = AppColors.Bg, shape = RoundedCornerShape(999.dp)) {
                        Row(modifier = Modifier.padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            listOf(false to "실제 지출", true to "예정 포함").forEach { (incPlan, lbl) ->
                                val active = jointIncludePlanned == incPlan
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(if (active) Color.White else Color.Transparent)
                                        .clickable { onToggleJointIncludePlanned(incPlan) }
                                        .padding(horizontal = 9.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        lbl,
                                        fontSize = 11.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                        color = if (active) AppColors.Blue else AppColors.Sub
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    DonutChart(
                        slices = catStats.filter { it.displayed > 0L }.map { DonutSlice(it.cat, it.displayed, it.color) },
                        totalSpent = totalJointForChart,
                        centerLabel = if (jointIncludePlanned) "예정 포함 합계" else "공동 실제 지출"
                    )
                }
                if (!jointIncludePlanned && unpaidJointTotal > 0L) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        color = AppColors.Bg,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().clickable { onToggleJointIncludePlanned(true) }
                    ) {
                        Text(
                            "미납 고정지출 예정 ${Fmt.won(unpaidJointTotal)} 별도 · 눌러서 합산 보기",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppColors.Sub,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                val visibleCats = catStats.filter { it.displayed > 0L || it.tgt > 0L }.sortedByDescending { it.displayed }
                if (visibleCats.isEmpty()) {
                    Text(
                        if (jointIncludePlanned) "지출 또는 목표 예산이 등록되면 표시됩니다." else "이번 달 실제 공동 지출이 아직 없습니다.",
                        fontSize = 12.5.sp,
                        color = AppColors.Muted,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
                visibleCats.forEach { stat ->
                    val diff = if (stat.tgt > 0L) stat.displayed - stat.tgt else 0L
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onCategoryClick(stat.cat) }
                            .padding(vertical = 7.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(LedgerConstants.categoryIcon(stat.cat, d.customCategories), fontSize = 15.sp)
                                Text(stat.cat, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                if (jointIncludePlanned && stat.plan > 0L) {
                                    Surface(color = AppColors.AmberSoft, shape = RoundedCornerShape(5.dp)) {
                                        Text("예정 +${Fmt.short(stat.plan)}", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = AppColors.Amber, modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
                                    }
                                } else if (stat.prev > 0L && stat.displayed > 0L) {
                                    val deltaText = when {
                                        stat.displayed == stat.prev -> "동일"
                                        stat.displayed > stat.prev -> "▲ ${(((stat.displayed - stat.prev) * 100.0) / stat.prev).roundToInt()}%"
                                        else -> "▼ ${(((stat.prev - stat.displayed) * 100.0) / stat.prev).roundToInt()}%"
                                    }
                                    val deltaColor = if (stat.displayed > stat.prev) AppColors.Red else if (stat.displayed < stat.prev) AppColors.Green else AppColors.Muted
                                    Text(deltaText, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = deltaColor)
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(Fmt.short(stat.displayed), style = tnumStyle(TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Text)))
                                if (stat.tgt > 0L) {
                                    Text("/ ${Fmt.short(stat.tgt)}", style = tnumStyle(TextStyle(fontSize = 12.sp, color = AppColors.Muted)))
                                }
                            }
                        }
                        if (stat.tgt > 0L) {
                            Spacer(Modifier.height(6.dp))
                            val barColor = if (stat.pct > 100) AppColors.Red else if (stat.pct >= 80) AppColors.Amber else AppColors.Blue
                            ProgressTrack(stat.displayed.toFloat() / stat.tgt.toFloat(), color = barColor, height = 6.dp)
                            Spacer(Modifier.height(3.dp))
                            Text(
                                if (diff > 0L) "목표 대비 +${Fmt.won(diff)} 초과" else "목표 대비 ${Fmt.won(-diff)} 여유",
                                style = tnumStyle(TextStyle(fontSize = 11.sp, color = if (diff > 0L) AppColors.Red else AppColors.Green, fontWeight = FontWeight.Medium))
                            )
                        }
                    }
                }
            }
        }

        // 3.5. Month-over-Month Spending Comparison Analysis
        item {
            val todayKst = LocalDate.now(kstZoneTabs)
            val selYmObj = runCatching { YearMonth.parse(d.selectedMonth) }.getOrElse { YearMonth.now(kstZoneTabs) }
            val prevYmObj = selYmObj.minusMonths(1)
            val isCurPartial = d.selectedMonth == d.currentMonth && todayKst.dayOfMonth < selYmObj.lengthOfMonth()
            val cutoffDay = if (isCurPartial) todayKst.dayOfMonth else selYmObj.lengthOfMonth()
            var samePeriod by remember(d.selectedMonth) { mutableStateOf(isCurPartial) }
            var showAllMom by remember(d.selectedMonth) { mutableStateOf(false) }

            val fixedById = d.fixedExpenses.associateBy { it.id }
            fun bucketOf(tx: TxItem): String = when (tx.budgetType) {
                "남편용돈" -> "희찬 용돈"
                "아내용돈" -> "지혜 용돈"
                else -> if (tx.category == "고정지출" && tx.linkedFixedId.isNotEmpty()) {
                    val fx = fixedById[tx.linkedFixedId]
                    if (fx != null) LedgerConstants.inferFixedCategory(fx.name, fx.matchKeywords) else tx.category
                } else tx.category
            }
            fun dayOfTx(tx: TxItem): Int = tx.dateStr.split("-").getOrNull(2)?.toIntOrNull() ?: 1
            fun sumBuckets(txList: List<TxItem>, logs: List<FixedExpenseLog>, expectedMonthVal: Int, maxDay: Int): Map<String, Long> {
                val map = mutableMapOf<String, Long>()
                val linkedFids = mutableSetOf<String>()
                for (t in txList) {
                    if (t.txType != "지출") continue
                    if (dayOfTx(t) > maxDay) continue
                    if (t.linkedFixedId.isNotEmpty()) linkedFids.add(t.linkedFixedId)
                    val b = bucketOf(t)
                    map[b] = (map[b] ?: 0L) + t.amount
                }
                val paidIds = logs.map { it.fixedId }.toSet()
                val logMap = logs.associateBy { it.fixedId }
                for (fx in d.fixedExpenses) {
                    if (Regex("^\\[(수입|이체|저축)\\]").containsMatchIn(fx.name)) continue
                    if (!paidIds.contains(fx.id) || linkedFids.contains(fx.id)) continue
                    val rawLabel = logMap[fx.id]?.paidAtLabel.orEmpty()
                    val logMonthVal = rawLabel.substringBefore("/").toIntOrNull()
                    val logDay = if (logMonthVal == null || logMonthVal == expectedMonthVal) {
                        rawLabel.substringAfter("/").toIntOrNull() ?: 31
                    } else 31
                    val effDay = if (fx.payDay in 1..31) fx.payDay else logDay
                    if (effDay > maxDay) continue
                    val b = when (fx.budgetType) {
                        "남편용돈" -> "희찬 용돈"
                        "아내용돈" -> "지혜 용돈"
                        else -> LedgerConstants.inferFixedCategory(fx.name, fx.matchKeywords)
                    }
                    map[b] = (map[b] ?: 0L) + fx.amount
                }
                return map
            }

            val effCutoff = if (samePeriod) cutoffDay else 31
            val curMap = sumBuckets(txs, d.fixedLogs, selYmObj.monthValue, effCutoff)
            val prevMap = sumBuckets(d.prevMonthTx, d.prevFixedLogs, prevYmObj.monthValue, effCutoff)
            val curTotal = curMap.values.sum()
            val prevTotal = prevMap.values.sum()
            val totalDiff = curTotal - prevTotal
            val totalPctStr = when {
                prevTotal <= 0L && curTotal > 0L -> "신규"
                prevTotal <= 0L -> "0%"
                totalDiff == 0L -> "0%"
                else -> "${if (totalDiff > 0L) "▲" else "▼"} ${((abs(totalDiff) * 100.0) / prevTotal).roundToInt()}%"
            }

            data class MomRow(val key: String, val prev: Long, val cur: Long, val diff: Long)
            val allMomRows = (curMap.keys + prevMap.keys).distinct()
                .map { k -> val p = prevMap[k] ?: 0L; val c = curMap[k] ?: 0L; MomRow(k, p, c, c - p) }
                .filter { it.prev > 0L || it.cur > 0L }
                .sortedByDescending { abs(it.diff) }
            val maxAbsDiff = allMomRows.maxOfOrNull { abs(it.diff) }?.coerceAtLeast(1L) ?: 1L
            val topInc = allMomRows.filter { it.diff > 0L }.maxByOrNull { it.diff }
            val topDec = allMomRows.filter { it.diff < 0L }.minByOrNull { it.diff }
            val visibleMomRows = if (showAllMom) allMomRows else allMomRows.take(6)

            TossCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("전월 대비 소비 분석", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                        val momRangeLbl = if (prevYmObj.year != selYmObj.year) {
                            "${prevYmObj.year}년 ${prevYmObj.monthValue}월 vs ${selYmObj.year}년 ${selYmObj.monthValue}월"
                        } else {
                            "${prevYmObj.monthValue}월 vs ${selYmObj.monthValue}월"
                        }
                        Text("$momRangeLbl · 실제 지출 기준", fontSize = 11.5.sp, color = AppColors.Muted)
                    }
                    Surface(color = AppColors.Bg, shape = RoundedCornerShape(999.dp)) {
                        Row(modifier = Modifier.padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            listOf(true to "1~${cutoffDay}일", false to "월 전체").forEach { (isSame, lbl) ->
                                val active = samePeriod == isSame
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(if (active) Color.White else Color.Transparent)
                                        .clickable { samePeriod = isSame }
                                        .padding(horizontal = 9.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        lbl,
                                        fontSize = 11.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                        color = if (active) AppColors.Blue else AppColors.Sub
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Surface(
                    color = when {
                        totalDiff > 0L -> AppColors.RedSoft
                        totalDiff < 0L -> AppColors.GreenSoft
                        else -> AppColors.Bg
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (samePeriod) "동기간 총지출 (${Fmt.short(prevTotal)} → ${Fmt.short(curTotal)})"
                                else "월 총지출 (${Fmt.short(prevTotal)} → ${Fmt.short(curTotal)})",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppColors.Sub
                            )
                            Text(
                                "${if (totalDiff > 0L) "+" else ""}${Fmt.won(totalDiff)} ($totalPctStr)",
                                style = tnumStyle(
                                    TextStyle(
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (totalDiff > 0L) AppColors.Red else if (totalDiff < 0L) AppColors.Green else AppColors.Sub
                                    )
                                )
                            )
                        }
                        if (topInc != null || topDec != null) {
                            val parts = buildList {
                                if (topInc != null) add("▲ 증가 ${topInc.key} +${Fmt.short(topInc.diff)}")
                                if (topDec != null) add("▼ 절약 ${topDec.key} ${Fmt.short(topDec.diff)}")
                            }
                            Text(parts.joinToString(" · "), fontSize = 11.sp, color = AppColors.Text, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (allMomRows.isEmpty()) {
                    Text("비교할 전월·이번 달 실제 지출 내역이 없습니다.", fontSize = 12.5.sp, color = AppColors.Muted, modifier = Modifier.padding(vertical = 8.dp))
                } else {
                    visibleMomRows.forEach { row ->
                        val isAllow = row.key == "희찬 용돈" || row.key == "지혜 용돈"
                        val icon = when (row.key) {
                            "희찬 용돈" -> "👨"
                            "지혜 용돈" -> "👩"
                            else -> LedgerConstants.categoryIcon(row.key, d.customCategories)
                        }
                        val deltaColor = when {
                            row.prev == 0L && row.cur > 0L -> AppColors.Amber
                            row.diff > 0L -> AppColors.Red
                            row.diff < 0L -> AppColors.Green
                            else -> AppColors.Muted
                        }
                        val badgeStr = when {
                            row.prev == 0L && row.cur > 0L -> "신규"
                            row.prev == 0L -> "0%"
                            row.diff == 0L -> "동일"
                            else -> "${if (row.diff > 0L) "▲" else "▼"} ${((abs(row.diff) * 100.0) / row.prev).roundToInt()}%"
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    when (row.key) {
                                        "희찬 용돈" -> onAllowanceClick("남편용돈")
                                        "지혜 용돈" -> onAllowanceClick("아내용돈")
                                        else -> onCategoryClick(row.key)
                                    }
                                }
                                .padding(vertical = 6.dp)
                        ) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.weight(1f)) {
                                    Text(icon, fontSize = 14.sp)
                                    Text(row.key, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(badgeStr, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = deltaColor)
                                }
                                Text(
                                    "${if (row.diff > 0L) "+" else ""}${Fmt.short(row.diff)}",
                                    style = tnumStyle(TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = deltaColor))
                                )
                            }
                            Spacer(Modifier.height(3.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${prevYmObj.monthValue}월 ${Fmt.short(row.prev)} → ${selYmObj.monthValue}월 ${Fmt.short(row.cur)}" + (if (isAllow) "" else ""),
                                    style = tnumStyle(TextStyle(fontSize = 11.sp, color = AppColors.Muted))
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            ProgressTrack((abs(row.diff).toFloat() / maxAbsDiff.toFloat()).coerceIn(0f, 1f), color = deltaColor, height = 5.dp)
                        }
                    }
                    if (allMomRows.size > 6) {
                        TextButton(
                            onClick = { showAllMom = !showAllMom },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (showAllMom) "접기" else "전체 보기 (${allMomRows.size}개)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue)
                        }
                    }
                }
            }
        }

        // 4. 6-month Trend
        item {
            TossCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("최근 6개월 수입 · 지출", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                    Text("최근 추이", fontSize = 12.sp, color = AppColors.Muted)
                }
                Spacer(Modifier.height(10.dp))
                MonthlyTrendChart(d.trend)
            }
        }

        // 5. Recurring Candidates
        if (d.recurringCandidates.isNotEmpty()) {
            item {
                RecurringCandidatesCard(d.recurringCandidates, onRegisterRecurring, onIgnoreRecurring)
            }
        }

        // 6. Recent 5 (current user only)
        item {
            TossCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("최근 거래 내역", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                        Surface(color = AppColors.BlueSoft, shape = RoundedCornerShape(6.dp)) {
                            Text(
                                LedgerConstants.displayRole(d.role),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppColors.Blue,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text("전체 보기 ›", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue, modifier = Modifier.clickable(onClick = onViewAllClick))
                }
                Spacer(Modifier.height(6.dp))
                val otherAllow = LedgerConstants.otherAllowance(d.role)
                val recent = txs.filter { it.txType != "이체" && it.user == d.role && it.budgetType != otherAllow }.take(5)
                if (recent.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                        Text("이번 달 ${LedgerConstants.displayRole(d.role)} 거래 내역이 없습니다", color = AppColors.Sub, fontSize = 13.sp)
                    }
                } else {
                    recent.forEachIndexed { idx, t ->
                        if (idx > 0) HorizontalDivider(color = Color(0xFFF2F4F6))
                        TxRow(t, d.role, onClick = { onTxClick(t) }, onLongClick = { onTxLongClick(t) })
                    }
                }
            }
        }
        item { Spacer(Modifier.height(74.dp)) }
    }

}

@Composable
private fun FlowMetric(label: String, value: String, valueColor: Color, modifier: Modifier = Modifier, dotColor: Color? = null) {
    val cleanLabel = label.removePrefix("● ").trim()
    Row(modifier = modifier, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (dotColor != null) Box(Modifier.size(7.dp).clip(RoundedCornerShape(999.dp)).background(dotColor))
            Text(cleanLabel, fontSize = 12.sp, color = AppColors.Sub)
        }
        Text(value, style = tnumStyle(TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = valueColor)))
    }
}

@Composable
private fun AllowanceCard(title: String, budget: Long, spent: Long, color: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val rem = budget - spent
    val pct = if (budget > 0) ((spent * 100.0) / budget).roundToInt() else 0
    TossCard(modifier = modifier.clickable(onClick = onClick), contentPadding = PaddingValues(16.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, fontSize = 12.5.sp, color = AppColors.Sub, fontWeight = FontWeight.Medium)
            Text("${pct}%", style = tnumStyle(TextStyle(fontSize = 12.sp, color = color, fontWeight = FontWeight.SemiBold)))
        }
        Spacer(Modifier.height(6.dp))
        Text(Fmt.won(rem), style = tnumStyle(TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold, color = if (rem < 0) AppColors.Red else AppColors.Text)))
        Spacer(Modifier.height(10.dp))
        ProgressTrack(if (budget > 0) spent.toFloat() / budget.toFloat() else 0f, color = color, height = 6.dp)
        Spacer(Modifier.height(8.dp))
        Text("${Fmt.short(spent)} / ${Fmt.short(budget)}", style = tnumStyle(TextStyle(fontSize = 12.sp, color = AppColors.Muted)))
    }
}

@Composable
fun FixedTab(
    d: DashboardState,
    ownerFilter: String = d.role,
    onOwnerFilterChange: (String) -> Unit = {},
    onToggleFixed: (FixedExpense, Boolean) -> Unit,
    onAddFixed: () -> Unit,
    onEditFixed: (FixedExpense) -> Unit,
    onRegisterRecurring: (RecurringCandidate) -> Unit,
    onIgnoreRecurring: (String) -> Unit
) {
    val logMap = d.fixedLogs.associateBy { it.fixedId }
    val linkedByFixed = d.monthTx.filter { it.txType == "지출" && it.linkedFixedId.isNotEmpty() }.groupBy { it.linkedFixedId }
    val sorted = d.fixedExpenses
        .filter { !Regex("^\\[(수입|이체|저축)\\]").containsMatchIn(it.name) && (ownerFilter == "ALL" || it.owner == ownerFilter) }
        .sortedBy { if (it.payDay == 0) 99 else it.payDay }
    var totalAll = 0L
    var totalPaid = 0L
    var doneCount = 0
    for (f in sorted) {
        val linkedTxs = linkedByFixed[f.id].orEmpty()
        if (linkedTxs.isNotEmpty()) {
            val actualAmt = linkedTxs.sumOf { it.amount }
            totalAll += actualAmt
            totalPaid += actualAmt
            doneCount++
        } else if (logMap.containsKey(f.id)) {
            totalAll += f.amount
            totalPaid += f.amount
            doneCount++
        } else {
            totalAll += f.amount
        }
    }
    val mm = d.selectedMonth.substringAfter("-").toIntOrNull() ?: 1

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            TossCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${mm}월 고정지출 진행률", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                        Surface(color = AppColors.BlueSoft, shape = RoundedCornerShape(6.dp)) {
                            Text(
                                if (ownerFilter == "ALL") "부부 전체" else "${LedgerConstants.displayRole(ownerFilter)} 등록",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppColors.Blue,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Surface(color = AppColors.GreenSoft, shape = RoundedCornerShape(999.dp)) {
                        Text("$doneCount / ${sorted.size}건 완료", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Green, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                    Text(Fmt.won(totalPaid), style = tnumStyle(TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, color = AppColors.Text)))
                    Text("전체 반영 ${Fmt.won(totalAll)}", style = tnumStyle(TextStyle(fontSize = 12.5.sp, color = AppColors.Muted)))
                }
                Spacer(Modifier.height(10.dp))
                ProgressTrack(if (totalAll > 0L) totalPaid.toFloat() / totalAll.toFloat() else 0f, color = AppColors.Green, height = 8.dp)
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("ALL" to "전체", "남편" to LedgerConstants.displayRole("남편"), "아내" to LedgerConstants.displayRole("아내")).forEach { (key, label) ->
                    FilterChip(
                        selected = ownerFilter == key,
                        onClick = { onOwnerFilterChange(key) },
                        label = { Text(label, fontSize = 12.5.sp, fontWeight = if (ownerFilter == key) FontWeight.SemiBold else FontWeight.Medium) }
                    )
                }
            }
        }

        if (d.recurringCandidates.isNotEmpty()) {
            item {
                RecurringCandidatesCard(d.recurringCandidates, onRegisterRecurring, onIgnoreRecurring)
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("예정일 순", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = AppColors.Sub)
                Surface(color = AppColors.BlueSoft, shape = RoundedCornerShape(9.dp), modifier = Modifier.clickable(onClick = onAddFixed)) {
                    Text("+ 추가", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue, modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp))
                }
            }
        }

        if (sorted.isEmpty()) {
            item {
                TossCard {
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("등록된 고정지출이 없습니다", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                        Text("보험료·통신비·관리비와 자동매칭 키워드를 등록해 보세요.", fontSize = 12.5.sp, color = AppColors.Sub)
                    }
                }
            }
        } else {
            items(sorted, key = { it.id }) { f ->
                val log = logMap[f.id]
                val linkedTxs = linkedByFixed[f.id].orEmpty()
                val hasActual = linkedTxs.isNotEmpty()
                val actualAmt = if (hasActual) linkedTxs.sumOf { it.amount } else f.amount
                val diffAmt = actualAmt - f.amount
                val done = log != null || hasActual
                val kws = f.keywordList()
                TossCard(contentPadding = PaddingValues(16.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onToggleFixed(f, !done) },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (done) AppColors.Green else Color.Transparent)
                                    .border(2.dp, if (done) AppColors.Green else Color(0xFFD1D6DB), RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (done) Text("✓", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Row(
                            modifier = Modifier.weight(1f).clickable { onEditFixed(f) },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        f.name,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (done) AppColors.Muted else AppColors.Text,
                                        textDecoration = if (done) TextDecoration.LineThrough else TextDecoration.None,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (hasActual || log?.source == "자동매칭") {
                                        Surface(color = AppColors.GreenSoft, shape = RoundedCornerShape(6.dp)) {
                                            Text("실결제 반영", fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = AppColors.Green, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                        }
                                    }
                                }
                                val paidNote = when {
                                    hasActual -> " · 실제 ${Fmt.short(actualAmt)}"
                                    done && log?.paidAtLabel?.isNotEmpty() == true -> " · ${log.paidAtLabel} ${log.source}"
                                    else -> ""
                                }
                                val dayLabel = if (f.payDay == 0) "매월 변동" else "매월 ${f.payDay}일"
                                val budgetLabel = LedgerConstants.displayBudget(f.budgetType)
                                val ownerPrefix = if (ownerFilter == "ALL") "${LedgerConstants.displayRole(f.owner)} · " else ""
                                Text("$ownerPrefix$budgetLabel · $dayLabel · ${f.paymentMethod}$paidNote", fontSize = 12.sp, color = AppColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (kws.isNotEmpty()) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        kws.take(3).forEach { kw ->
                                            Surface(color = AppColors.Bg, shape = RoundedCornerShape(6.dp)) {
                                                Text("#$kw", fontSize = 11.sp, color = AppColors.Sub, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                            }
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(horizontalAlignment = Alignment.End) {
                                Text(Fmt.won(actualAmt), style = tnumStyle(TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Text)))
                                if (hasActual && diffAmt != 0L) {
                                    Text(
                                        "예상대비 ${if (diffAmt > 0) "+" else ""}${Fmt.short(diffAmt)}",
                                        style = tnumStyle(TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, color = if (diffAmt > 0) AppColors.Red else AppColors.Green))
                                    )
                                } else {
                                    Text(if (done) "완료" else "예정", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = if (done) AppColors.Green else AppColors.Amber)
                                }
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(74.dp)) }
    }

}

@Composable
fun CalendarTab(
    d: DashboardState,
    calFilter: String,
    calTypeFilter: String,
    hideTransfers: Boolean,
    searchKw: String,
    selectedDay: String,
    onFilterChange: (String) -> Unit,
    onTypeFilterChange: (String) -> Unit,
    onToggleHideTransfers: () -> Unit,
    onSearchChange: (String) -> Unit,
    onDaySelect: (String) -> Unit,
    onTxClick: (TxItem) -> Unit,
    onTxLongClick: (TxItem) -> Unit = onTxClick
) {
    val kw = searchKw.trim().lowercase()
    val fixedById = d.fixedExpenses.associateBy { it.id }
    val filtered = d.monthTx.filter { t ->
        if (hideTransfers && t.txType == "이체" && calTypeFilter != "이체") return@filter false
        if (calFilter != "전체" && t.budgetType != calFilter) return@filter false
        if (calTypeFilter != "전체" && t.txType != calTypeFilter) return@filter false
        if (kw.isNotEmpty()) {
            val resolvedCat = if (t.category == "고정지출" && t.linkedFixedId.isNotEmpty()) {
                val fx = fixedById[t.linkedFixedId]
                if (fx != null) LedgerConstants.inferFixedCategory(fx.name, fx.matchKeywords) else ""
            } else ""
            val hay = "${t.merchant} ${t.category} $resolvedCat ${t.paymentMethod} ${t.memo}".lowercase()
            if (!hay.contains(kw)) return@filter false
        }
        true
    }

    var sumInc = 0L
    var sumExp = 0L
    var sumSave = 0L
    val dayStats = mutableMapOf<String, Triple<Long, Long, Long>>() // inc, exp, sav
    for (t in filtered) {
        val cur = dayStats[t.dateStr] ?: Triple(0L, 0L, 0L)
        when (t.txType) {
            "수입" -> {
                sumInc += t.amount
                dayStats[t.dateStr] = Triple(cur.first + t.amount, cur.second, cur.third)
            }
            "지출" -> {
                sumExp += t.amount
                dayStats[t.dateStr] = Triple(cur.first, cur.second + t.amount, cur.third)
            }
            "저축" -> {
                sumSave += t.amount
                dayStats[t.dateStr] = Triple(cur.first, cur.second, cur.third + t.amount)
            }
        }
    }

    val ymObj = runCatching { YearMonth.parse(d.selectedMonth) }.getOrElse { YearMonth.now(kstZoneTabs) }
    val firstDow = ymObj.atDay(1).dayOfWeek.value % 7
    val lastDate = ymObj.lengthOfMonth()
    val todayStr = LocalDate.now(kstZoneTabs).toString()
    val listTx = if (selectedDay.isNotEmpty()) filtered.filter { it.dateStr == selectedDay } else filtered
    val grouped = listTx.groupBy { it.dateStr }.toSortedMap(compareByDescending { it })

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(color = Color(0xFFE9ECEF), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(4.dp)) {
                    listOf("전체" to "전체", "공동" to "공동", "남편용돈" to "희찬", "아내용돈" to "지혜").forEach { (key, label) ->
                        val active = calFilter == key
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) Color.White else Color.Transparent)
                                .clickable { onFilterChange(key) }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(label, fontSize = 12.5.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium, color = if (active) AppColors.Text else AppColors.Sub)
                        }
                    }
                }
            }
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                items(listOf("전체", "수입", "지출", "저축", "이체")) { t ->
                    FilterChip(
                        selected = calTypeFilter == t,
                        onClick = { onTypeFilterChange(t) },
                        label = { Text(t, fontSize = 12.sp, fontWeight = FontWeight.Medium) }
                    )
                }
                item {
                    FilterChip(
                        selected = hideTransfers,
                        onClick = onToggleHideTransfers,
                        label = { Text(if (hideTransfers) "이체 숨김" else "이체 포함", fontSize = 12.sp, fontWeight = FontWeight.Medium) }
                    )
                }
            }
        }

        item {
            OutlinedTextField(
                value = searchKw,
                onValueChange = onSearchChange,
                placeholder = { Text("가맹점, 카테고리, 메모 검색...", fontSize = 13.sp) },
                trailingIcon = {
                    if (searchKw.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Text("✕", fontSize = 13.sp, color = AppColors.Sub)
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (calFilter == "남편용돈" || calFilter == "아내용돈") {
            val catSummary = filtered
                .filter { it.txType == "지출" }
                .groupBy { it.category }
                .mapValues { (_, list) -> list.sumOf { it.amount } }
                .entries
                .sortedByDescending { it.value }
            if (catSummary.isNotEmpty()) {
                item {
                    TossCard(contentPadding = PaddingValues(14.dp)) {
                        Text(
                            "${LedgerConstants.displayBudget(calFilter)} 사용처 요약",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppColors.Sub
                        )
                        Spacer(Modifier.height(8.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(catSummary) { (cat, amt) ->
                                Surface(color = AppColors.Bg, shape = RoundedCornerShape(12.dp)) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(LedgerConstants.categoryIcon(cat, d.customCategories), fontSize = 13.sp)
                                        Text(cat.substringBefore("·"), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                        Text(Fmt.short(amt), style = tnumStyle(TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue)))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            TossCard(contentPadding = PaddingValues(14.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                    Text("수입 +${Fmt.short(sumInc)}", style = tnumStyle(TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Green)))
                    Text(
                        if (sumExp < 0L) "지출환불 +${Fmt.short(-sumExp)}" else "지출 -${Fmt.short(sumExp)}",
                        style = tnumStyle(TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (sumExp < 0L) AppColors.Blue else AppColors.Red))
                    )
                    Text("저축 ${Fmt.short(sumSave)}", style = tnumStyle(TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue)))
                }
                HorizontalDivider(color = Color(0xFFF2F4F6), modifier = Modifier.padding(vertical = 10.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    listOf("일", "월", "화", "수", "목", "금", "토").forEach { w ->
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            Text(w, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = AppColors.Muted)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                val totalSlots = firstDow + lastDate
                val rowsCount = (totalSlots + 6) / 7
                for (r in 0 until rowsCount) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        for (c in 0 until 7) {
                            val idx = r * 7 + c
                            val dayNum = idx - firstDow + 1
                            if (dayNum < 1 || dayNum > lastDate) {
                                Spacer(Modifier.weight(1f).height(48.dp))
                            } else {
                                val ds = "${ymObj}-${dayNum.toString().padStart(2, '0')}"
                                val (inc, exp, sav) = dayStats[ds] ?: Triple(0L, 0L, 0L)
                                val isSel = selectedDay == ds
                                val isToday = ds == todayStr
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(54.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (isSel) AppColors.BlueSoft else Color.Transparent)
                                        .then(
                                            if (isSel) Modifier.border(1.5.dp, AppColors.Blue, RoundedCornerShape(10.dp))
                                            else if (isToday) Modifier.border(1.dp, Color(0xFFD1D6DB), RoundedCornerShape(10.dp))
                                            else Modifier
                                        )
                                        .clickable { onDaySelect(if (isSel) "" else ds) }
                                        .padding(2.dp),
                                    contentAlignment = Alignment.TopCenter
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("$dayNum", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = if (isSel) AppColors.Blue else AppColors.Text)
                                        if (inc > 0L) Text("+${Fmt.compact(inc)}", fontSize = 9.sp, color = AppColors.Green, fontWeight = FontWeight.Medium, maxLines = 1)
                                        if (exp != 0L) Text(
                                            if (exp < 0L) "+${Fmt.compact(abs(exp))}" else "-${Fmt.compact(abs(exp))}",
                                            fontSize = 9.sp,
                                            color = if (exp < 0L) AppColors.Blue else AppColors.Red,
                                            fontWeight = FontWeight.Medium, maxLines = 1
                                        )
                                        if (sav > 0L) Text(Fmt.compact(sav), fontSize = 8.5.sp, color = AppColors.Blue, fontWeight = FontWeight.Medium, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (selectedDay.isNotEmpty()) "$selectedDay (${listTx.size}건)" else if (kw.isNotEmpty() || calTypeFilter != "전체") "검색 결과 ${listTx.size}건" else "${ymObj.monthValue}월 내역 (${listTx.size}건)",
                    fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Sub
                )
                if (selectedDay.isNotEmpty()) {
                    Surface(color = AppColors.BlueSoft, shape = RoundedCornerShape(999.dp), modifier = Modifier.clickable { onDaySelect("") }) {
                        Text("전체 날짜", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
            }
        }

        if (grouped.isEmpty()) {
            item {
                TossCard {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                        Text("조건에 맞는 거래 내역이 없습니다.", fontSize = 13.sp, color = AppColors.Sub)
                    }
                }
            }
        } else {
            grouped.forEach { (ds, items) ->
                item(key = "grp_$ds") {
                    val dayExp = items.filter { it.txType == "지출" }.sumOf { it.amount }
                    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(ds, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = AppColors.Sub)
                        if (dayExp != 0L) Text("지출 ${Fmt.won(dayExp)}", style = tnumStyle(TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = AppColors.Sub)))
                    }
                    TossCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                        items.forEachIndexed { i, t ->
                            if (i > 0) HorizontalDivider(color = Color(0xFFF2F4F6))
                            TxRow(t, d.role, onClick = { onTxClick(t) }, onLongClick = { onTxLongClick(t) })
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(74.dp)) }
    }

}

private data class StrategyPlan(
    val id: String,
    val title: String,
    val tag: String,
    val desc: String,
    val mix: Map<String, Double>, // exposure key -> target weight (0..1)
    val expReturnPct: Double,
    val expVolPct: Double
)

private fun calcCompoundFv(currentBase: Long, monthlyWon: Long, years: Int, annualRatePct: Double, taxRatePct: Double): Long {
    return SavingsAccount("", "중개형ISA", "공용", "", monthlyWon, annualRatePct, taxRatePct, "", currentBase).calcAfterTaxFv(years)
}

@Composable
fun InvestTab(
    d: DashboardState,
    onAddSavings: () -> Unit,
    onSavingsClick: (SavingsAccount) -> Unit,
    onEditSavingGoal: () -> Unit = {},
    onAddHolding: (defaultAccountId: String) -> Unit = {},
    onHoldingClick: (PortfolioHolding) -> Unit = {},
    onOpenScreenshot: (SavingsAccount) -> Unit = {},
    onAddDividend: (defaultAccountId: String) -> Unit = {},
    onDeleteDividend: (DividendLog) -> Unit = {},
    onRefreshQuotes: () -> Unit = {},
    quotesRefreshing: Boolean = false,
    onRefreshBenchmarks: () -> Unit = {},
    onOpenInvNotifs: () -> Unit = {}
) {
    val cf = computeCashFlow(d)
    val selYear = d.selectedMonth.take(4).toIntOrNull() ?: LocalDate.now(kstZoneTabs).year
    val explicitGoal = d.monthBudgets
        .firstOrNull { it.budgetType == "공동" && it.category == LedgerConstants.MONTHLY_SAVING_GOAL_CAT }
        ?.target ?: 0L
    val goalPct = if (explicitGoal > 0L) ((cf.totalSaving * 100.0) / explicitGoal).roundToInt() else 0

    // Real annual deposits: prior_year_deposit (mid-year start) + linked savings transactions
    fun annualOf(s: SavingsAccount): Long =
        LedgerConstants.effectiveAnnualDeposit(s, d.yearlySavedByAccount[s.id] ?: 0L, selYear)
    val isaHAccs = d.savings.filter { it.accountType == "중개형ISA" && it.owner == "남편" }
    val isaWAccs = d.savings.filter { it.accountType == "중개형ISA" && it.owner == "아내" }
    val isaHActual = isaHAccs.sumOf {
        LedgerConstants.isaTotalUsed(it, d.cumulativeSavedByAccount[it.id] ?: d.yearlySavedByAccount[it.id] ?: 0L, selYear)
    }
    val isaWActual = isaWAccs.sumOf {
        LedgerConstants.isaTotalUsed(it, d.cumulativeSavedByAccount[it.id] ?: d.yearlySavedByAccount[it.id] ?: 0L, selYear)
    }
    val isaHCap = isaHAccs.maxOfOrNull { LedgerConstants.isaTotalCap(it, selYear) } ?: 20_000_000L
    val isaWCap = isaWAccs.maxOfOrNull { LedgerConstants.isaTotalCap(it, selYear) } ?: 20_000_000L
    val penHActual = d.savings.filter { (it.accountType == "연금저축" || it.accountType == "IRP") && it.owner == "남편" }.sumOf { annualOf(it) }
    val penWActual = d.savings.filter { (it.accountType == "연금저축" || it.accountType == "IRP") && it.owner == "아내" }.sumOf { annualOf(it) }
    val totalPenRem = ((9_000_000L - penHActual).coerceAtLeast(0L)) + ((9_000_000L - penWActual).coerceAtLeast(0L))
    val totalIsaRem = ((isaHCap - isaHActual).coerceAtLeast(0L)) + ((isaWCap - isaWActual).coerceAtLeast(0L))

    // Use full-month surplus (deducting unpaid planned fixed expenses too) for long-term investment planning
    val plannedFree = cf.totalIncome - cf.totalFixedAll - cf.jointVarSpent - cf.husbSpent - cf.wifeSpent - cf.totalSaving
    val hasFree = plannedFree > 0L
    val monthlyBudgetForPlan = if (hasFree) plannedFree else 1_000_000L
    val currentTotalVal = d.savings.sumOf { LedgerConstants.effectiveAccountValue(it, d.holdings, d.usdKrwRate) }
    val taxCreditBase = minOf(monthlyBudgetForPlan * 12, totalPenRem)

    var showDivDetailMonth by remember { mutableStateOf("") }
    var subTab by remember { mutableStateOf("portfolio") } // "portfolio" or "strategy"
    var selectedAccFilter by remember { mutableStateOf("ALL") } // "ALL" or account id
    var allocMode by remember { mutableStateOf("market") } // "market", "currency", "type"

    val filteredAccounts = when (selectedAccFilter) {
        "ALL" -> d.savings
        "OWN_H" -> d.savings.filter { it.owner == "남편" }
        "OWN_W" -> d.savings.filter { it.owner == "아내" }
        "OWN_S" -> d.savings.filter { it.owner == "공용" }
        "CAT_TAX" -> d.savings.filter { LedgerConstants.isTaxAdvAccount(it.accountType) }
        "CAT_INVEST" -> d.savings.filter { it.accountType in listOf("일반주식", "일반ETF", "가상화폐") }
        "CAT_SAVINGS" -> d.savings.filter { !LedgerConstants.isInvestAccount(it.accountType) }
        else -> d.savings.filter { it.id == selectedAccFilter }
    }
    val filteredAccIds = filteredAccounts.map { it.id }.toSet()
    val filteredHoldings = d.holdings.filter { it.accountId in filteredAccIds }
    val filteredDividends = d.dividends.filter { it.accountId in filteredAccIds }
    val filteredEvalTotal = filteredAccounts.sumOf { LedgerConstants.effectiveAccountValue(it, d.holdings, d.usdKrwRate) }
    val filteredInvestedHold = filteredHoldings.sumOf { it.investedKrw(d.usdKrwRate) }
    val filteredEvalHold = filteredHoldings.sumOf { it.evalKrw(d.usdKrwRate) }
    val filteredPl = filteredEvalHold - filteredInvestedHold
    val filteredPlPct = if (filteredInvestedHold > 0L) (filteredPl * 100.0) / filteredInvestedHold else 0.0
    val filteredTotalDiv = filteredDividends.filter { it.month.startsWith("${selYear}-") }.sumOf { it.amountKrw }
    val totalCashKrw = filteredAccounts.sumOf { it.cashBalance }
    val totalCashUsdKrw = filteredAccounts.sumOf { (it.cashBalanceUsd * d.usdKrwRate).roundToLong() }
    val totalCash = totalCashKrw + totalCashUsdKrw

    // Allocation donut slices (include savings-only accounts in market/currency modes!)
    val savingsOnlySum = filteredAccounts.filter { !LedgerConstants.isInvestAccount(it.accountType) }.sumOf { it.currentValue }
    val allocSlices = when (allocMode) {
        "currency" -> {
            val krwSum = filteredHoldings.filter { it.currency != "USD" }.sumOf { it.evalKrw(d.usdKrwRate) } + totalCashKrw + savingsOnlySum
            val usdSum = filteredHoldings.filter { it.currency == "USD" }.sumOf { it.evalKrw(d.usdKrwRate) } + totalCashUsdKrw
            listOf(DonutSlice("원화 (KRW)", krwSum, AppColors.Blue), DonutSlice("달러 (USD)", usdSum, AppColors.Green))
        }
        "type" -> {
            val palette = listOf(AppColors.Blue, AppColors.Green, AppColors.Amber, AppColors.Purple, AppColors.Red, Color(0xFF06B6D4))
            filteredAccounts.groupBy { LedgerConstants.displayAccountType(it.accountType) }
                .entries.mapIndexed { idx, (type, list) ->
                    DonutSlice(type, list.sumOf { LedgerConstants.effectiveAccountValue(it, d.holdings, d.usdKrwRate) }, palette[idx % palette.size])
                }
        }
        else -> {
            val krSum = filteredHoldings.filter { it.market == "KR" }.sumOf { it.evalKrw(d.usdKrwRate) }
            val usSum = filteredHoldings.filter { it.market == "US" }.sumOf { it.evalKrw(d.usdKrwRate) }
            val crSum = filteredHoldings.filter { it.market == "CRYPTO" }.sumOf { it.evalKrw(d.usdKrwRate) }
            listOf(
                DonutSlice("국내 (KR)", krSum, AppColors.Blue),
                DonutSlice("미국 (US)", usSum, AppColors.Green),
                DonutSlice("가상화폐", crSum, AppColors.Purple),
                DonutSlice("예수금·저축", totalCash + savingsOnlySum, AppColors.Amber)
            )
        }
    }

    // Monthly snapshots trend (last 6 months aggregated across filtered accounts)
    val ymNow = runCatching { YearMonth.parse(d.selectedMonth) }.getOrElse { YearMonth.now() }
    val last6Months = (5 downTo 0).map { ymNow.minusMonths(it.toLong()).toString() }
    val snapItems = last6Months.map { ym ->
        val list = d.snapshots.filter { it.month == ym && it.accountId in filteredAccIds }
        Triple(ym, list.sumOf { it.investedPrincipal }, list.sumOf { it.evalValue })
    }.filter { it.second > 0L || it.third > 0L }

    // Monthly dividends (auto-computed from Yahoo ex-dividend schedules, after tax!)
    val divSchedMap = d.divSchedules.associateBy { it.symbolKey }
    val accById = d.savings.associateBy { it.id }
    val estMonthDiv = mutableMapOf<String, Long>()
    var estAnnualDivTotal = 0L
    for (h in filteredHoldings) {
        val ds = divSchedMap["${h.market}:${h.ticker.uppercase()}"] ?: continue
        val accType = accById[h.accountId]?.accountType.orEmpty()
        val afterTax = if (LedgerConstants.isTaxAdvAccount(accType)) 1.0 else if (h.market == "US") 0.85 else 0.846
        val fx = if (h.currency == "USD") d.usdKrwRate else 1.0
        for (ev in ds.events) {
            val mm = ev.month.substringAfter("-", "")
            if (mm.length != 2) continue
            val krw = (h.quantity * ev.amount * fx * afterTax).roundToLong()
            estMonthDiv[mm] = (estMonthDiv[mm] ?: 0L) + krw
            estAnnualDivTotal += krw
        }
    }
    val hasAutoDivSched = estAnnualDivTotal > 0L
    val divDisplayTotal = if (hasAutoDivSched) estAnnualDivTotal else filteredTotalDiv
    val divItems = last6Months.map { ym ->
        val amt = if (hasAutoDivSched) (estMonthDiv[ym.substringAfter("-", "")] ?: 0L) else filteredDividends.filter { it.month == ym }.sumOf { it.amountKrw }
        ym to amt
    }

    val bm = d.benchmarks
    val expSummary = LedgerConstants.computeExposureSummary(d.savings, d.holdings, d.usdKrwRate)
    val expDenom = expSummary.totalEval.coerceAtLeast(1L).toDouble()
    val curWeights = mapOf(
        "KR_EQ" to expSummary.krEq / expDenom,
        "US_EQ" to expSummary.usEq / expDenom,
        "BOND_DIV" to expSummary.bondDiv / expDenom,
        "CRYPTO" to expSummary.crypto / expDenom,
        "CASH" to expSummary.cashSav / expDenom
    )
    val rKr = bm.byKey("KR_EQ").planReturn
    val rUs = bm.byKey("US_EQ").planReturn
    val rBond = bm.byKey("BOND").planReturn
    val rDiv = bm.byKey("DIV").planReturn
    val rBondDiv = (rBond * 0.55 + rDiv * 0.45)
    val rCrypto = bm.byKey("CRYPTO").planReturn
    val rCash = bm.byKey("CASH").planReturn

    val vKr = bm.byKey("KR_EQ").histVol5y
    val vUs = bm.byKey("US_EQ").histVol5y
    val vBondDiv = (bm.byKey("BOND").histVol5y * 0.55 + bm.byKey("DIV").histVol5y * 0.45)
    val vCrypto = bm.byKey("CRYPTO").histVol5y
    val vCash = bm.byKey("CASH").histVol5y

    val rateOf = mapOf("KR_EQ" to rKr, "US_EQ" to rUs, "BOND_DIV" to rBondDiv, "CRYPTO" to rCrypto, "CASH" to rCash)
    val volOf = mapOf("KR_EQ" to vKr, "US_EQ" to vUs, "BOND_DIV" to vBondDiv, "CRYPTO" to vCrypto, "CASH" to vCash)

    // Current live portfolio expected planning return & rough blended volatility
    val curPlanReturn = curWeights.entries.sumOf { (k, w) -> w * (rateOf[k] ?: 3.0) }
    val curPlanVol = curWeights.entries.sumOf { (k, w) -> w * (volOf[k] ?: 10.0) }

    fun buildStrategy(id: String, titlePrefix: String, tag: String, desc: String, mix: Map<String, Double>): StrategyPlan {
        val ret = mix.entries.sumOf { (k, w) -> w * (rateOf[k] ?: 3.0) }
        val vol = mix.entries.sumOf { (k, w) -> w * (volOf[k] ?: 10.0) }
        return StrategyPlan(
            id = id,
            title = "$titlePrefix · 연 ${String.format("%.1f", ret)}% 가정",
            tag = tag,
            desc = desc,
            mix = mix,
            expReturnPct = ret,
            expVolPct = vol
        )
    }

    val strategies = listOf(
        buildStrategy(
            "safe", "안정형", "원금 방어",
            "채권·배당 35% + 현금·예적금 50% + 글로벌 주식 15%",
            mapOf("US_EQ" to 0.10, "KR_EQ" to 0.05, "BOND_DIV" to 0.35, "CRYPTO" to 0.0, "CASH" to 0.50)
        ),
        buildStrategy(
            "balanced", "균형형", "분산 적립",
            "해외 지수 40% + 국내 10% + 채권·배당 30% + 현금 20%",
            mapOf("US_EQ" to 0.40, "KR_EQ" to 0.10, "BOND_DIV" to 0.30, "CRYPTO" to 0.0, "CASH" to 0.20)
        ),
        buildStrategy(
            "growth", "성장형", "장기 복리",
            "해외 지수 60% + 국내 15% + 채권·배당 15% + 현금 10%",
            mapOf("US_EQ" to 0.60, "KR_EQ" to 0.15, "BOND_DIV" to 0.15, "CRYPTO" to 0.0, "CASH" to 0.10)
        )
    )
    var selectedStratId by remember { mutableStateOf("balanced") }
    var horizonMode by remember { mutableStateOf("mid") } // "short" | "mid" | "long"
    var compViewMode by remember { mutableStateOf("exposure") } // "exposure" | "wrapper"
    var actionMenuAccount by remember { mutableStateOf<SavingsAccount?>(null) }
    val selectedStrat = strategies.firstOrNull { it.id == selectedStratId } ?: strategies[1]
    // Compare CURRENT LIVE MIX vs SELECTED TARGET MIX (effective blended tax assumed ~8.5% for current, ~7.5% for tax-wrapped target)
    val baseTotals = listOf(0, 3, 5, 10).map { yr -> if (yr == 0) currentTotalVal else calcCompoundFv(currentTotalVal, monthlyBudgetForPlan, yr, curPlanReturn, 8.5) }
    val simTotals = listOf(0, 3, 5, 10).map { yr -> if (yr == 0) currentTotalVal else calcCompoundFv(currentTotalVal, monthlyBudgetForPlan, yr, selectedStrat.expReturnPct, 7.5) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Sub-tab segmented switch
        item {
            Surface(color = Color(0xFFE9ECEF), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(4.dp)) {
                    listOf("portfolio" to "자산 · 포트폴리오", "strategy" to "전략 · 절세 한도").forEach { (key, lbl) ->
                        val active = subTab == key
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) Color.White else Color.Transparent)
                                .clickable { subTab = key }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(lbl, fontSize = 13.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, color = if (active) AppColors.Text else AppColors.Sub)
                        }
                    }
                }
            }
        }

        // Pending brokerage notification banner (conditional)
        if (d.pendingInvNotifs.isNotEmpty()) {
            item {
                Surface(
                    color = AppColors.AmberSoft,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenInvNotifs)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("증권사 알림 확인 대기 ${d.pendingInvNotifs.size}건", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF92400E))
                            Text("눌러서 수량·평단·분배금 반영", fontSize = 12.sp, color = Color(0xFFB45309))
                        }
                        Text("확인 ›", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppColors.Blue)
                    }
                }
            }
        }

        if (subTab == "portfolio") {
            // 1. Portfolio Summary Hero
            item {
                TossCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        val heroTitle = when (selectedAccFilter) {
                            "ALL" -> "부부 총 저축 · 투자 자산"
                            "OWN_H" -> "희찬 저축 · 투자 자산"
                            "OWN_W" -> "지혜 저축 · 투자 자산"
                            "OWN_S" -> "공용 저축 · 투자 자산"
                            "CAT_TAX" -> "연금 · 절세 자산"
                            "CAT_INVEST" -> "일반 투자 자산"
                            "CAT_SAVINGS" -> "저축 자산"
                            else -> filteredAccounts.firstOrNull()?.name.orEmpty()
                        }
                        Column {
                            Text(heroTitle, fontSize = 13.sp, color = AppColors.Sub, fontWeight = FontWeight.Medium)
                            Text(Fmt.won(filteredEvalTotal), style = tnumStyle(TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, color = AppColors.Text)))
                        }
                        Surface(
                            color = AppColors.BlueSoft,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.clickable(enabled = !quotesRefreshing, onClick = onRefreshQuotes)
                        ) {
                            Text(
                                if (quotesRefreshing) "갱신중…" else "↻ 시세 갱신",
                                fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Surface(color = AppColors.Bg, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            if (filteredHoldings.isNotEmpty()) {
                                SettleLine("종목 평가손익", "${if (filteredPl >= 0) "+" else ""}${Fmt.won(filteredPl)} (${if (filteredPl >= 0) "+" else ""}${"%.2f".format(filteredPlPct)}%)", if (filteredPl >= 0) AppColors.Green else AppColors.Red)
                                SettleLine("종목 매수원금", Fmt.won(filteredInvestedHold), AppColors.Text)
                            }
                            if (hasAutoDivSched) {
                                SettleLine("예상 연배당 (세후 추정)", "+${Fmt.won(divDisplayTotal)}", AppColors.Green)
                            }
                            SettleLine("${selYear}년 누적 배당·분배금", "+${Fmt.won(filteredTotalDiv)}", AppColors.Green)
                            SettleLine("USD/KRW 기준환율", "${"%,.1f".format(d.usdKrwRate)}원" + (if (d.usdKrwUpdatedAt.isNotEmpty()) " (${d.usdKrwUpdatedAt})" else ""), AppColors.Sub)
                        }
                    }
                    if (d.savings.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            item {
                                FilterChip(selected = selectedAccFilter == "ALL", onClick = { selectedAccFilter = "ALL" }, label = { Text("부부 전체", fontSize = 12.sp) })
                            }
                            item {
                                FilterChip(selected = selectedAccFilter == "OWN_H", onClick = { selectedAccFilter = "OWN_H" }, label = { Text("희찬", fontSize = 12.sp) })
                            }
                            item {
                                FilterChip(selected = selectedAccFilter == "OWN_W", onClick = { selectedAccFilter = "OWN_W" }, label = { Text("지혜", fontSize = 12.sp) })
                            }
                            item {
                                FilterChip(selected = selectedAccFilter == "OWN_S", onClick = { selectedAccFilter = "OWN_S" }, label = { Text("공용", fontSize = 12.sp) })
                            }
                            item {
                                FilterChip(selected = selectedAccFilter == "CAT_TAX", onClick = { selectedAccFilter = "CAT_TAX" }, label = { Text("연금·절세", fontSize = 12.sp) })
                            }
                            item {
                                FilterChip(selected = selectedAccFilter == "CAT_INVEST", onClick = { selectedAccFilter = "CAT_INVEST" }, label = { Text("일반 투자", fontSize = 12.sp) })
                            }
                            item {
                                FilterChip(selected = selectedAccFilter == "CAT_SAVINGS", onClick = { selectedAccFilter = "CAT_SAVINGS" }, label = { Text("저축", fontSize = 12.sp) })
                            }
                            items(d.savings) { acc ->
                                FilterChip(selected = selectedAccFilter == acc.id, onClick = { selectedAccFilter = acc.id }, label = { Text(acc.name, fontSize = 12.sp) })
                            }
                        }
                    }
                }
            }

            // 2. 1-Depth Account Cards (Holdings nested directly inside each investment account!)
            item {
                Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("내 계좌 (${filteredAccounts.size})", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Sub)
                    Surface(color = AppColors.BlueSoft, shape = RoundedCornerShape(9.dp), modifier = Modifier.clickable(onClick = onAddSavings)) {
                        Text("+ 계좌 추가", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue, modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp))
                    }
                }
            }
            if (filteredAccounts.isEmpty()) {
                item {
                    TossCard {
                        Text("등록된 계좌가 없습니다. '+ 계좌 추가'로 저축·투자 계좌를 먼저 등록해 보세요.", fontSize = 12.5.sp, color = AppColors.Muted, modifier = Modifier.padding(vertical = 10.dp))
                    }
                }
            } else {
                items(filteredAccounts, key = { "acc_${it.id}" }) { acc ->
                    val lock = acc.owner == LedgerConstants.otherRole(d.role)
                    val isInv = LedgerConstants.isInvestAccount(acc.accountType)
                    val isTax = LedgerConstants.isTaxAdvAccount(acc.accountType)
                    val effVal = LedgerConstants.effectiveAccountValue(acc, d.holdings, d.usdKrwRate)
                    val accH = d.holdings.filter { it.accountId == acc.id && it.quantity > 1e-8 }.sortedByDescending { it.evalKrw(d.usdKrwRate) }
                    val accHEval = accH.sumOf { it.evalKrw(d.usdKrwRate) }
                    val accHInv = accH.sumOf { it.investedKrw(d.usdKrwRate) }
                    val accPl = accHEval - accHInv
                    val accPlPct = if (accHInv > 0L) (accPl * 100.0) / accHInv else 0.0
                    val isIsa = acc.accountType == "중개형ISA"
                    val hasIsaCarry = isIsa && (acc.openYear ?: 0) in 2001 until selYear
                    val annDep = if (isIsa) LedgerConstants.isaTotalUsed(acc, d.cumulativeSavedByAccount[acc.id] ?: d.yearlySavedByAccount[acc.id] ?: 0L, selYear) else annualOf(acc)
                    val limitMax = if (isIsa) LedgerConstants.isaTotalCap(acc, selYear) else 9_000_000L

                    TossCard(contentPadding = PaddingValues(16.dp)) {
                        Row(modifier = Modifier.fillMaxWidth().clickable { onSavingsClick(acc) }, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Surface(
                                        color = if (!isInv) AppColors.AmberSoft else if (isTax) AppColors.GreenSoft else AppColors.BlueSoft,
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            LedgerConstants.displayAccountType(acc.accountType),
                                            fontSize = 10.5.sp, fontWeight = FontWeight.Bold,
                                            color = if (!isInv) Color(0xFFD97706) else if (isTax) AppColors.Green else AppColors.Blue,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    if (!isInv && acc.taxRate == 0.0) {
                                        Surface(color = AppColors.GreenSoft, shape = RoundedCornerShape(6.dp)) {
                                            Text("비과세", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = AppColors.Green, modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                                        }
                                    }
                                    Text("${acc.name}${if (lock) " 🔒" else ""}", fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(
                                    buildString {
                                        append(LedgerConstants.displayOwner(acc.owner))
                                        if (isInv && acc.brokerage.isNotBlank()) append(" · ${acc.brokerage}")
                                        if (isInv && acc.cashBalance > 0L) append(" · 예수금 ${Fmt.short(acc.cashBalance)}")
                                        if (isInv && acc.cashBalanceUsd > 0.0) append(" + $${"%,.2f".format(acc.cashBalanceUsd)}")
                                        if (isTax) append(" · ${if (hasIsaCarry) "이월 " else "납입 "}${Fmt.short(annDep)}/${Fmt.short(limitMax)}")
                                        if (!isInv) append(" · 연 ${acc.expectedReturn}%")
                                        if (!isInv && acc.maturityDate.isNotBlank()) append(" · 만기 ${acc.maturityDate}")
                                    },
                                    fontSize = 11.5.sp, color = AppColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(Fmt.won(effVal), style = tnumStyle(TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = AppColors.Text)))
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (isInv && accH.isNotEmpty()) {
                                        Text(
                                            "${if (accPl >= 0) "+" else ""}${Fmt.short(accPl)} (${if (accPl >= 0) "+" else ""}${"%.1f".format(accPlPct)}%)",
                                            style = tnumStyle(TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = if (accPl >= 0) AppColors.Green else AppColors.Red))
                                        )
                                    }
                                    if (isInv && !lock) {
                                        Surface(
                                            color = AppColors.Bg,
                                            shape = RoundedCornerShape(7.dp),
                                            modifier = Modifier.clickable { actionMenuAccount = acc }
                                        ) {
                                            Text(
                                                "+ 추가",
                                                fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (isInv && accH.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            HorizontalDivider(color = Color(0xFFF2F4F6))
                            val denom = accHEval.coerceAtLeast(1L)
                            accH.forEachIndexed { idx, h ->
                                if (idx > 0) HorizontalDivider(color = Color(0xFFF6F7F9))
                                val evalKrw = h.evalKrw(d.usdKrwRate)
                                val plKrw = h.unrealizedPlKrw(d.usdKrwRate)
                                val retPct = h.returnPct()
                                val curW = (evalKrw * 100.0) / denom
                                val targetDiffKrw = if (h.targetWeight > 0.0) ((h.targetWeight / 100.0) * denom).roundToLong() - evalKrw else 0L
                                val unitDisp = if (h.currency == "USD") "$${"%,.2f".format(h.displayPrice())}" else Fmt.won(h.displayPrice().roundToLong())
                                Column(modifier = Modifier.fillMaxWidth().clickable { onHoldingClick(h) }.padding(vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                            val mktBg = when (h.market) { "US" -> AppColors.GreenSoft; "CRYPTO" -> Color(0xFFF3E8FF); else -> AppColors.BlueSoft }
                                            val mktFg = when (h.market) { "US" -> AppColors.Green; "CRYPTO" -> Color(0xFF7C3AED); else -> AppColors.Blue }
                                            val mktLbl = if (h.market == "CRYPTO") "코인" else h.market
                                            val hSched = divSchedMap["${h.market}:${h.ticker.uppercase()}"]
                                            Surface(color = mktBg, shape = RoundedCornerShape(4.dp)) {
                                                Text(mktLbl, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = mktFg, modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
                                            }
                                            Text(h.name, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            if (hSched != null && hSched.cadence != "없음") {
                                                Surface(color = AppColors.GreenSoft, shape = RoundedCornerShape(4.dp)) {
                                                    Text(hSched.cadence, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = AppColors.Green, modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
                                                }
                                            }
                                        }
                                        Text(Fmt.won(evalKrw), style = tnumStyle(TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)))
                                    }
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("${if (h.quantity % 1.0 == 0.0) h.quantity.toInt() else "%.2f".format(h.quantity)}주 · $unitDisp", fontSize = 11.5.sp, color = AppColors.Muted)
                                        Text(
                                            "${if (plKrw >= 0) "+" else ""}${Fmt.short(plKrw)} (${if (retPct >= 0) "+" else ""}${"%.1f".format(retPct)}%)",
                                            style = tnumStyle(TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = if (plKrw >= 0) AppColors.Green else AppColors.Red))
                                        )
                                    }
                                    if (h.targetWeight > 0.0) {
                                        val guide = if (kotlin.math.abs(targetDiffKrw) < 10_000L) "적정" else if (targetDiffKrw > 0L) "+${Fmt.short(targetDiffKrw)} 매수" else "${Fmt.short(targetDiffKrw)} 축소"
                                        Text("비중 ${"%.1f".format(curW)}% / 목표 ${"%.1f".format(h.targetWeight)}% · $guide", fontSize = 11.sp, color = if (targetDiffKrw > 10_000L) AppColors.Blue else if (targetDiffKrw < -10_000L) AppColors.Amber else AppColors.Green)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Allocation Donut Chart
            item {
                TossCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("자산 비중", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf("market" to "국가", "currency" to "통화", "type" to "계좌").forEach { (k, l) ->
                                val active = allocMode == k
                                Surface(
                                    color = if (active) AppColors.BlueSoft else AppColors.Bg,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.clickable { allocMode = k }
                                ) {
                                    Text(l, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = if (active) AppColors.Blue else AppColors.Sub, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    AllocationDonutChart(allocSlices, "합계", Fmt.short(allocSlices.sumOf { it.value }))
                }
            }

            // 4. Monthly Portfolio P&L Trend
            if (snapItems.isNotEmpty()) {
                item {
                    TossCard {
                        Text("월별 원금 · 평가액 추이", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        PortfolioTrendChart(snapItems)
                    }
                }
            }

            // 5. Monthly Dividends Bar Chart + Recent Logs
            item {
                TossCard {
                    Row(modifier = Modifier.fillMaxWidth().clickable { showDivDetailMonth = d.selectedMonth.substringAfter("-", "01") }, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (hasAutoDivSched) "예상 배당 · 분배금 (상세 ›)" else "배당 · 분배금 (${selYear}년 ${Fmt.short(divDisplayTotal)})",
                            fontSize = 15.sp, fontWeight = FontWeight.SemiBold
                        )
                        Surface(color = AppColors.GreenSoft, shape = RoundedCornerShape(9.dp), modifier = Modifier.clickable { onAddDividend("") }) {
                            Text("+ 배당 기록", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Green, modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp))
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Box(modifier = Modifier.fillMaxWidth().clickable { showDivDetailMonth = d.selectedMonth.substringAfter("-", "01") }) {
                        DividendBarChart(divItems)
                    }
                    if (filteredDividends.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(color = Color(0xFFF2F4F6))
                        filteredDividends.take(5).forEach { dv ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${dv.name} (${dv.source})", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Text("${dv.paidDate}" + (if (dv.currency == "USD") " · $${"%,.2f".format(dv.amountNative)}" else ""), fontSize = 11.5.sp, color = AppColors.Muted)
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("+${Fmt.won(dv.amountKrw)}", style = tnumStyle(TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Green)))
                                    Text("삭제", fontSize = 11.sp, color = AppColors.Muted, modifier = Modifier.clickable { onDeleteDividend(dv) })
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // Strategy & Tax Limits sub-tab
            // 1. Monthly Savings Progress
            item {
                TossCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("이번 달 실제 저축액", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Surface(color = AppColors.BlueSoft, shape = RoundedCornerShape(999.dp)) {
                                Text("저축률 ${cf.saveRateStr}%", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                            }
                            Surface(color = AppColors.Bg, shape = RoundedCornerShape(999.dp), modifier = Modifier.clickable(onClick = onEditSavingGoal)) {
                                Text(if (explicitGoal > 0L) "목표 수정" else "목표 설정", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = AppColors.Sub, modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp))
                            }
                        }
                    }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(Fmt.won(cf.totalSaving), style = tnumStyle(TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, color = AppColors.Text)))
                    if (explicitGoal > 0L) {
                        Text("/ 목표 ${Fmt.won(explicitGoal)} ($goalPct%)", style = tnumStyle(TextStyle(fontSize = 12.5.sp, color = AppColors.Muted)))
                    }
                }
                if (explicitGoal > 0L) {
                    Spacer(Modifier.height(10.dp))
                    ProgressTrack(cf.totalSaving.toFloat() / explicitGoal.toFloat(), color = AppColors.Blue, height = 8.dp)
                }
                Spacer(Modifier.height(12.dp))
                Surface(color = AppColors.Bg, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SettleLine("이번 달 추가 저축 여력 (자유 잔액)", Fmt.won(cf.freeBalance), if (cf.freeBalance < 0L) AppColors.Red else AppColors.Green)
                        SettleLine("현재 보유 계좌 합계", Fmt.won(currentTotalVal), AppColors.Text)
                    }
                }
            }
        }

        // 2. Real Portfolio Composition (Exposure vs Wrapper/Pension) + Live Diagnostics
        item {
            val monthlyOutflow = (cf.totalFixedAll + cf.jointVarSpent + cf.husbSpent + cf.wifeSpent).coerceAtLeast(2_000_000L)
            val emergencyTarget = monthlyOutflow * 3L
            val emergencyShort = (emergencyTarget - expSummary.liquidCash).coerceAtLeast(0L)
            val topPct = if (expSummary.totalEval > 0L) (expSummary.topHoldingAmt * 100.0 / expSummary.totalEval) else 0.0
            val levPct = if (expSummary.totalEval > 0L) (expSummary.leveragedAmt * 100.0 / expSummary.totalEval) else 0.0
            val cryptoPct = if (expSummary.totalEval > 0L) (expSummary.crypto * 100.0 / expSummary.totalEval) else 0.0

            TossCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("실제 우리집 자산 구성", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("exposure" to "담긴 자산군", "wrapper" to "계좌·연금").forEach { (k, l) ->
                            val act = compViewMode == k
                            Surface(
                                color = if (act) AppColors.BlueSoft else AppColors.Bg,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.clickable { compViewMode = k }
                            ) {
                                Text(l, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = if (act) AppColors.Blue else AppColors.Sub, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    if (compViewMode == "exposure")
                        "거래소가 아니라 실제 투자 대상을 기준으로 분류합니다. 연금·ISA 안에 담긴 미국 ETF는 '해외·미국', 국채는 '채권·배당', USDT는 '현금·저축'에 포함됩니다."
                    else
                        "돈이 언제까지 묶이는지(계좌 그릇) 기준입니다. 연금저축·IRP에 든 ETF가 전부 여기에 합산됩니다.",
                    fontSize = 11.5.sp, lineHeight = 16.sp, color = AppColors.Sub
                )
                Spacer(Modifier.height(10.dp))

                val compRows = if (compViewMode == "exposure") {
                    listOf(
                        Triple("해외·미국", expSummary.usEq, AppColors.Green),
                        Triple("국내 주식", expSummary.krEq, AppColors.Blue),
                        Triple("채권·배당", expSummary.bondDiv, Color(0xFF06B6D4)),
                        Triple("코인", expSummary.crypto, AppColors.Purple),
                        Triple("현금·저축", expSummary.cashSav, AppColors.Amber)
                    )
                } else {
                    listOf(
                        Triple("자유 인출\n(일반·저축·코인)", expSummary.liqFree, AppColors.Blue),
                        Triple("중기 절세\n(ISA·청약)", expSummary.liqMidTax, AppColors.Green),
                        Triple("노후 묶임\n(연금·IRP)", expSummary.liqPension, AppColors.Amber)
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    compRows.forEach { (lbl, amt, clr) ->
                        val ratio = if (expSummary.totalEval > 0L) (amt.toFloat() / expSummary.totalEval.toFloat()) else 0f
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(lbl.replace("\n", " "), fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                                Text("${Fmt.short(amt)} (${(ratio * 100f).roundToInt()}%)", style = tnumStyle(TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = clr)))
                            }
                            ProgressTrack(ratio, color = clr, height = 6.dp)
                        }
                    }
                }

                // Live portfolio alerts
                val alerts = mutableListOf<String>()
                if (emergencyShort > 0L) {
                    alerts.add("즉시 현금 ${Fmt.short(expSummary.liquidCash)} (권장 비상금 3개월 ${Fmt.short(emergencyTarget)} 대비 ${Fmt.short(emergencyShort)} 부족)")
                }
                if (topPct >= 20.0 && expSummary.topHoldingName.isNotEmpty()) {
                    alerts.add("단일 종목 집중도 높음: ${expSummary.topHoldingName} ${topPct.roundToInt()}% (${Fmt.short(expSummary.topHoldingAmt)})")
                }
                if (levPct >= 3.0) {
                    alerts.add("레버리지 비중 ${levPct.roundToInt()}% (${expSummary.leveragedNames.joinToString(", ")}) — 하락장 변동성 유의")
                }
                if (cryptoPct >= 15.0) {
                    alerts.add("가상화폐 비중 ${cryptoPct.roundToInt()}% — 변동성 자산 비중 관리 권장")
                }
                if (alerts.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Surface(color = AppColors.AmberSoft, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("실시간 포트폴리오 체크", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF92400E))
                            alerts.forEach { msg ->
                                Text("• $msg", fontSize = 11.5.sp, lineHeight = 16.sp, color = Color(0xFF92400E))
                            }
                        }
                    }
                }
            }
        }

        // 3. Conditional Tax-Wrapper Priority (Depends on liquidity need — IRP is NOT blindly #1!)
        item {
            val monthlyOutflow = (cf.totalFixedAll + cf.jointVarSpent + cf.husbSpent + cf.wifeSpent).coerceAtLeast(2_000_000L)
            val hasEmergency = expSummary.liquidCash >= monthlyOutflow * 3L
            val hasHousing = d.savings.any { it.accountType == "주택청약" }
            val priorityRows: List<Triple<String, String, String>> = when (horizonMode) {
                "short" -> listOf(
                    Triple(if (hasEmergency) "유지 · 비상금 (파킹·CMA)" else "0순위 · 비상금 먼저 확보", "현재 ${Fmt.short(expSummary.liquidCash)}", "1~3년 내 쓸 돈이나 급전은 묶이지 않는 파킹·CMA가 무조건 우선입니다."),
                    Triple("1순위 · ${if (hasHousing) "청년주택청약 + " else ""}중개형 ISA (잔여 ${Fmt.short(totalIsaRem)})", "중도 유연성 우수", "IRP와 달리 3년 만기 후 자유롭게 꺼낼 수 있고, 비과세·손익통산 혜택이 있습니다."),
                    Triple("2순위 · 연금저축펀드 (남는 돈만)", "55세까지 묶임 주의", "세액공제는 좋지만 단기 자금이 필요할 때 빼면 16.5% 기타소득세 불이익이 있습니다."),
                    Triple("3순위 · IRP", "중도인출 원칙 불가", "단기 자금 목적이라면 납입을 미루고 유동성을 지키는 게 안전합니다.")
                )
                "long" -> listOf(
                    Triple(if (hasEmergency) "유지 · 비상금 (파킹·CMA)" else "0순위 · 비상금 먼저 확보", "현재 ${Fmt.short(expSummary.liquidCash)}", "노후 계좌에 묶은 돈을 급히 깨지 않으려면 3~6개월 생활비는 따로 두세요."),
                    Triple("1순위 · 연금저축펀드 (연 600만/인)", "세액공제 13.2~16.5%", "IRP보다 우선! 위험자산 100% 투자 가능 + 공제 안 받은 원금은 중도인출 가능."),
                    Triple("2순위 · IRP (추가 300만/인)", "총합 900만 한도", "원칙상 중도인출 불가 + 위험자산 70% 제한 때문에 연금저축 600만 채운 뒤 납입."),
                    Triple("3순위 · 중개형 ISA (잔여 ${Fmt.short(totalIsaRem)})", "이월 한도 활용", "만기 자금을 연금으로 전환하면 추가 세액공제(최대 300만)도 노릴 수 있습니다.")
                )
                else -> listOf(
                    Triple(if (hasEmergency) "유지 · 비상금 (파킹·CMA)" else "0순위 · 비상금 먼저 확보", "현재 ${Fmt.short(expSummary.liquidCash)}", "생활비 3개월치 확보 전에는 절세 계좌부터 무리하게 묶지 않는 것이 안전합니다."),
                    Triple("1순위 · 중개형 ISA (잔여 ${Fmt.short(totalIsaRem)})", "3년+ 유연한 절세", "결혼·주택·육아 등 중기 자금은 55세까지 묶이는 연금·IRP보다 ISA가 먼저입니다."),
                    Triple("2순위 · 연금저축펀드 (연 600만/인)", "IRP보다 먼저", "세액공제(13.2~16.5%)는 같지만 미공제 원금 인출 유연성과 주식 100% 허용이 장점."),
                    Triple("3순위 · IRP (추가 300만/인)", "노후 전용 여유분만", "은퇴 전까지 사실상 묶이고 위험자산 70% 제한이 있어 남는 장기 자금만 배정.")
                )
            }

            TossCard {
                Text("자금 성격별 절세 납입 우선순위", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("IRP는 은퇴까지 돈이 묶이므로 무조건 1순위가 아닙니다. 돈이 필요한 시점에 맞춰 순서를 바꿔보세요.", fontSize = 12.sp, lineHeight = 16.5.sp, color = AppColors.Sub)
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("short" to "유동성 (1~3년)", "mid" to "균형 (3~7년)", "long" to "노후 (10년+)").forEach { (k, l) ->
                        val act = horizonMode == k
                        Surface(
                            color = if (act) AppColors.Blue else AppColors.Bg,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f).clickable { horizonMode = k }
                        ) {
                            Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                Text(l, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = if (act) Color.White else AppColors.Sub)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    priorityRows.forEachIndexed { idx, (head, badge, desc) ->
                        Surface(color = if (idx == 0 && !hasEmergency) AppColors.RedSoft else AppColors.BlueSoft.copy(alpha = 0.65f), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(head, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = if (idx == 0 && !hasEmergency) AppColors.Red else Color(0xFF1D4ED8))
                                    Text(badge, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = if (idx == 0 && !hasEmergency) AppColors.Red else AppColors.Sub)
                                }
                                Text(desc, fontSize = 11.5.sp, lineHeight = 16.sp, color = Color(0xFF1E3A8A))
                            }
                        }
                    }
                }
            }
        }

        // 4. Current Live Mix vs Target Strategy 10-Year Comparison (with live Yahoo Benchmarks)
        item {
            val cur10 = baseTotals[3]
            val sim10 = simTotals[3]
            val diff10 = sim10 - cur10
            val labelMap = mapOf("US_EQ" to "해외·미국", "KR_EQ" to "국내 주식", "BOND_DIV" to "채권·배당", "CASH" to "현금·예금")
            val underweight = selectedStrat.mix.entries
                .filter { it.key != "CRYPTO" }
                .map { (k, targetW) -> Triple(k, labelMap[k] ?: k, (targetW - (curWeights[k] ?: 0.0)).coerceAtLeast(0.0)) }
                .filter { it.third > 0.01 }
                .sortedByDescending { it.third }
            val gapSum = underweight.sumOf { it.third }.coerceAtLeast(0.01)

            TossCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("현재 비중 유지 vs 추천 비중 (10년)", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Surface(color = AppColors.Bg, shape = RoundedCornerShape(8.dp), modifier = Modifier.clickable(onClick = onRefreshBenchmarks)) {
                        Text(
                            if (bm.source.startsWith("yahoo")) "↻ 시장 갱신" else "↻ 실시간 연결",
                            fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "기준: ${if (hasFree) "여유자금 ${Fmt.short(monthlyBudgetForPlan)}/월 (미납 고정반영)" else "예시 월 100만"} · 현재 자산 ${Fmt.short(currentTotalVal)}",
                    fontSize = 11.5.sp, color = AppColors.Sub
                )
                Spacer(Modifier.height(10.dp))

                // Current vs Target headline comparison
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(color = AppColors.Bg, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                        Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("현재 비중 유지 시", fontSize = 11.sp, color = AppColors.Sub)
                            Text(Fmt.eok(cur10), style = tnumStyle(TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = AppColors.Text)))
                            Text("연 ${String.format("%.1f", curPlanReturn)}% · 변동성 ±${curPlanVol.roundToInt()}%", fontSize = 10.5.sp, color = AppColors.Muted)
                        }
                    }
                    Surface(color = AppColors.BlueSoft, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                        Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${selectedStrat.title.substringBefore(" ·")} 전환 시", fontSize = 11.sp, color = AppColors.Blue)
                            Text(Fmt.eok(sim10), style = tnumStyle(TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = AppColors.Blue)))
                            Text("연 ${String.format("%.1f", selectedStrat.expReturnPct)}% · 변동성 ±${selectedStrat.expVolPct.roundToInt()}%", fontSize = 10.5.sp, color = Color(0xFF1E40AF))
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "10년 세후 차이: ${if (diff10 >= 0) "+" else ""}${Fmt.eok(diff10)} (${if (selectedStrat.expVolPct < curPlanVol) "변동성 약 ${(curPlanVol - selectedStrat.expVolPct).roundToInt()}%p 낮춤" else "변동성 약 ${(selectedStrat.expVolPct - curPlanVol).roundToInt()}%p 증가"})",
                    fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                    color = if (selectedStrat.expVolPct < curPlanVol) AppColors.Green else AppColors.Sub
                )
                Spacer(Modifier.height(10.dp))

                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    strategies.forEach { st ->
                        val active = st.id == selectedStratId
                        val fv10 = calcCompoundFv(currentTotalVal, monthlyBudgetForPlan, 10, st.expReturnPct, 7.5)
                        Surface(
                            color = if (active) Color(0xFFF5F9FF) else AppColors.Bg,
                            border = BorderStroke(if (active) 1.5.dp else 1.dp, if (active) AppColors.Blue else AppColors.CardBorder),
                            shape = RoundedCornerShape(13.dp),
                            modifier = Modifier.fillMaxWidth().clickable { selectedStratId = st.id }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(st.title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (active) AppColors.Blue else AppColors.Text)
                                        Text(st.tag, fontSize = 10.sp, color = if (active) AppColors.Blue else AppColors.Muted)
                                    }
                                    Text(st.desc, fontSize = 11.sp, lineHeight = 15.sp, color = AppColors.Sub)
                                }
                                Text(Fmt.eok(fv10), style = tnumStyle(TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = if (active) AppColors.Blue else AppColors.Text)))
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                SimulatorLineChart(baseTotals, simTotals, baseLabel = "현재 비중 유지", simLabel = "${selectedStrat.title.substringBefore(" ·")} 전환")

                if (underweight.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Surface(color = AppColors.GreenSoft, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("신규 월 ${Fmt.short(monthlyBudgetForPlan)} 적립 배분 제안 (부족 자산 우선)", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppColors.Green)
                            underweight.forEach { (_, lbl, gap) ->
                                val share = gap / gapSum
                                val amt = ((monthlyBudgetForPlan * share) / 10_000.0).roundToLong() * 10_000L
                                Text("• $lbl: 약 ${Fmt.short(amt)} (${(share * 100).roundToInt()}%)", style = tnumStyle(TextStyle(fontSize = 11.5.sp, color = Color(0xFF065F46))))
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Surface(color = AppColors.Bg, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        val macroText = buildString {
                            append(if (bm.source.startsWith("yahoo")) "Yahoo 실시간 기준" else "기본 기준치")
                            bm.us10yYield?.let { append(" · 미10년물 ${String.format("%.2f", it)}%") }
                            bm.vix?.let { append(" · VIX ${String.format("%.1f", it)}") }
                            append(" · USD/KRW ${String.format("%.0f", bm.usdKrw ?: d.usdKrwRate)}")
                        }
                        Text(macroText, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Sub)
                        Text(
                            "5년 실측 연평균: 국내 ${String.format("%.1f", bm.byKey("KR_EQ").histCagr5y)}% · 미국 ${String.format("%.1f", bm.byKey("US_EQ").histCagr5y)}% · 채권 ${String.format("%.1f", bm.byKey("BOND").histCagr5y)}% · 배당 ${String.format("%.1f", bm.byKey("DIV").histCagr5y)}% · BTC ${String.format("%.1f", bm.byKey("CRYPTO").histCagr5y)}%",
                            fontSize = 10.5.sp, color = AppColors.Muted
                        )
                        Text(
                            "* 과도한 과거 수익률 외삽을 막기 위해 10년 가정 수익률은 보수적 상한(코인 10% 등)을 적용했습니다. 실제 결과는 시장 변동에 따라 크게 달라질 수 있습니다.",
                            fontSize = 10.sp, lineHeight = 14.sp, color = AppColors.Muted
                        )
                    }
                }
            }
        }

        // 3. Real-Deposit Annual Tax Limits
        item {
            val isaHCarry = isaHAccs.any { (it.openYear ?: 0) in 2001 until selYear }
            val isaWCarry = isaWAccs.any { (it.openYear ?: 0) in 2001 until selYear }
            val limits = listOf(
                Triple("희찬 중개형 ISA${if (isaHCarry) " (이월)" else ""}", isaHActual, isaHCap),
                Triple("지혜 중개형 ISA${if (isaWCarry) " (이월)" else ""}", isaWActual, isaWCap),
                Triple("희찬 연금저축+IRP", penHActual, 9_000_000L),
                Triple("지혜 연금저축+IRP", penWActual, 9_000_000L)
            )
            TossCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("부부 연간 절세 한도", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                    Text("올해 실제 입금 기준", fontSize = 12.sp, color = AppColors.Muted)
                }
                Spacer(Modifier.height(12.dp))
                limits.forEach { (label, cur, max) ->
                    val pct = ((cur * 100.0) / max).roundToInt()
                    val rem = (max - cur).coerceAtLeast(0L)
                    Column(modifier = Modifier.padding(bottom = 12.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text("${Fmt.short(cur)} / ${Fmt.short(max)} ($pct%)", style = tnumStyle(TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold)))
                        }
                        Spacer(Modifier.height(5.dp))
                        ProgressTrack(cur.toFloat() / max.toFloat(), color = AppColors.Green, height = 6.dp)
                        Spacer(Modifier.height(3.dp))
                        Text("잔여 한도 ${Fmt.won(rem)}", style = tnumStyle(TextStyle(fontSize = 11.5.sp, color = AppColors.Muted)))
                    }
                }
            }
        }

        // 4. Holdings List (Accounts)
        item {
            TossCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("보유 계좌 · 상품 목록", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                    Surface(color = AppColors.BlueSoft, shape = RoundedCornerShape(9.dp), modifier = Modifier.clickable(onClick = onAddSavings)) {
                        Text("+ 계좌 추가", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue, modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (d.savings.isEmpty()) {
                    Text("등록된 계좌가 없습니다. '+ 계좌 추가'로 계좌명과 현재 잔액만 간편히 등록해 보세요.", fontSize = 13.sp, color = AppColors.Muted, modifier = Modifier.padding(vertical = 12.dp))
                }
                d.savings.forEachIndexed { idx, s ->
                    if (idx > 0) HorizontalDivider(color = Color(0xFFF2F4F6))
                    val lock = if (s.owner == LedgerConstants.otherRole(d.role)) " 🔒" else ""
                    val yrSaved = annualOf(s)
                    val effVal = LedgerConstants.effectiveAccountValue(s, d.holdings, d.usdKrwRate)
                    val modeLbl = if (s.monthlyDeposit > 0L) "월 ${Fmt.short(s.monthlyDeposit)}" else "자유납입"
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { onSavingsClick(s) }.padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${s.name} (${LedgerConstants.displayOwner(s.owner)}$lock)", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text("${LedgerConstants.displayAccountType(s.accountType)} · $modeLbl · 올해 납입 ${Fmt.short(yrSaved)}", fontSize = 12.sp, color = AppColors.Muted)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(Fmt.short(effVal), style = tnumStyle(TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold)))
                            Text("계좌 수정 ›", fontSize = 11.5.sp, color = AppColors.Blue, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
        } // end else (strategy sub-tab)
        item { Spacer(Modifier.height(74.dp)) }
    }

    if (actionMenuAccount != null) {
        val acc = actionMenuAccount!!
        AlertDialog(
            onDismissRequest = { actionMenuAccount = null },
            title = { Text(acc.name, fontWeight = FontWeight.Bold, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "📸 잔고 캡처로 일괄 등록" to { actionMenuAccount = null; onOpenScreenshot(acc) },
                        "📈 종목 직접 추가" to { actionMenuAccount = null; onAddHolding(acc.id) },
                        "💰 배당 · 분배금 기록" to { actionMenuAccount = null; onAddDividend(acc.id) }
                    ).forEach { (label, act) ->
                        Surface(
                            color = AppColors.Bg,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().clickable { act() }
                        ) {
                            Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { actionMenuAccount = null }) { Text("닫기") } }
        )
    }

    if (showDivDetailMonth.isNotEmpty()) {
        val mm = showDivDetailMonth.padStart(2, '0')
        data class DivRow(val exDate: String, val name: String, val accName: String, val detail: String, val krw: Long)
        val rows = mutableListOf<DivRow>()
        for (h in filteredHoldings) {
            val ds = divSchedMap["${h.market}:${h.ticker.uppercase()}"] ?: continue
            val acc = accById[h.accountId]
            val isTax = acc != null && LedgerConstants.isTaxAdvAccount(acc.accountType)
            val afterTax = if (isTax) 1.0 else if (h.market == "US") 0.85 else 0.846
            val taxLbl = if (isTax) "비과세/이연" else if (h.market == "US") "세후(15%)" else "세후(15.4%)"
            val fx = if (h.currency == "USD") d.usdKrwRate else 1.0
            for (ev in ds.events) {
                if (ev.month.substringAfter("-", "") != mm) continue
                val krw = (h.quantity * ev.amount * fx * afterTax).roundToLong()
                if (krw <= 0L) continue
                rows.add(DivRow(ev.exDate, h.name, acc?.name.orEmpty(), "배당락 ${ev.exDate} · ${if (h.quantity % 1.0 == 0.0) h.quantity.toInt() else "%.2f".format(h.quantity)}주 × ${if (h.currency == "USD") "$" else ""}${ev.amount} · $taxLbl", krw))
            }
        }
        val sortedRows = rows.sortedBy { it.exDate }
        val totalMm = sortedRows.sumOf { it.krw }
        AlertDialog(
            onDismissRequest = { showDivDetailMonth = "" },
            properties = DialogProperties(dismissOnClickOutside = false),
            title = { Text("${mm.toIntOrNull() ?: 1}월 배당 · 분배금 상세", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        items((1..12).map { it.toString().padStart(2, '0') }) { mKey ->
                            FilterChip(
                                selected = mKey == mm,
                                onClick = { showDivDetailMonth = mKey },
                                label = { Text("${mKey.toInt()}월", fontSize = 11.5.sp) }
                            )
                        }
                    }
                    Surface(color = AppColors.GreenSoft, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("세후 예상 합계", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF065F46))
                            Text("+${Fmt.won(totalMm)}", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = AppColors.Green)
                        }
                    }
                    if (sortedRows.isEmpty()) {
                        Text("${mm.toIntOrNull() ?: 1}월에 예정된 배당락 종목이 없습니다.", fontSize = 12.5.sp, color = AppColors.Muted, modifier = Modifier.padding(vertical = 8.dp))
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 320.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            sortedRows.forEach { r ->
                                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${r.name} (${r.accName})", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(r.detail, fontSize = 10.5.sp, color = AppColors.Muted)
                                    }
                                    Text("+${Fmt.short(r.krw)}", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppColors.Green)
                                }
                            }
                        }
                    }
                    Text(
                        "* 실제 입금은 배당락일 이후 보통 2~7영업일(국내 ETF는 익월 초) 뒤에 이뤄지며, 최근 1년 이력을 바탕으로 한 추정치입니다.",
                        fontSize = 10.5.sp, lineHeight = 14.5.sp, color = AppColors.Muted
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showDivDetailMonth = "" }) { Text("닫기") } }
        )
    }
}

@Composable
private fun SettleLine(label: String, value: String, valueColor: Color) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 13.sp, color = AppColors.Sub)
        Text(value, style = tnumStyle(TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = valueColor)))
    }
}
