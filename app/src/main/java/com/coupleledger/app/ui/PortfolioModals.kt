package com.coupleledger.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.coupleledger.app.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import kotlin.math.roundToLong

@Composable
fun HoldingEditDialog(
    initial: PortfolioHolding?,
    defaultAccountId: String = "",
    accounts: List<SavingsAccount>,
    activeRole: String,
    usdKrwRate: Double,
    onLookupQuote: suspend (ticker: String, market: String) -> QuoteFetchItem?,
    onSearchTicker: suspend (query: String, market: String) -> List<TickerSearchHit> = { _, _ -> emptyList() },
    onDismiss: () -> Unit,
    onSave: (PortfolioHolding, Boolean) -> Unit,
    onDelete: (String) -> Unit
) {
    val isEdit = initial != null
    val otherRole = LedgerConstants.otherRole(activeRole)
    val editableAccounts = accounts.filter { it.owner != otherRole && LedgerConstants.isInvestAccount(it.accountType) }
    val accChoices = if (isEdit && accounts.firstOrNull { it.id == initial!!.accountId }?.owner == otherRole) {
        accounts.filter { it.id == initial!!.accountId }
    } else editableAccounts
    val locked = isEdit && accounts.firstOrNull { it.id == initial!!.accountId }?.owner == otherRole

    fun inferDefaultMarket(accId: String): String {
        val acc = accChoices.firstOrNull { it.id == accId } ?: return "KR"
        return when {
            acc.accountType == "가상화폐" -> "CRYPTO"
            Regex("(해외|미국|미장|달러|vr)", RegexOption.IGNORE_CASE).containsMatchIn(acc.name) -> "US"
            else -> "KR"
        }
    }

    val scope = rememberCoroutineScope()
    val initAccountId = initial?.accountId ?: defaultAccountId.ifBlank { accChoices.firstOrNull()?.id.orEmpty() }
    var accountId by remember(initial?.id) { mutableStateOf(initAccountId) }
    var market by remember(initial?.id) { mutableStateOf(initial?.market ?: inferDefaultMarket(initAccountId)) }
    var cryptoCurrency by remember(initial?.id) { mutableStateOf(initial?.currency ?: "KRW") }
    var searchQuery by remember(initial?.id) { mutableStateOf("") }
    var searching by remember(initial?.id) { mutableStateOf(false) }
    var searchHits by remember(initial?.id) { mutableStateOf<List<TickerSearchHit>>(emptyList()) }
    var ticker by remember(initial?.id) { mutableStateOf(initial?.ticker ?: "") }
    var name by remember(initial?.id) { mutableStateOf(initial?.name ?: "") }
    var qtyStr by remember(initial?.id) { mutableStateOf(if (isEdit) stripTrailingZeros(initial!!.quantity) else "") }
    var avgStr by remember(initial?.id) { mutableStateOf(if (isEdit) stripTrailingZeros(initial!!.avgPrice) else "") }
    var targetWeightStr by remember(initial?.id) { mutableStateOf(if (isEdit && initial!!.targetWeight > 0.0) stripTrailingZeros(initial!!.targetWeight) else "") }
    var aliases by remember(initial?.id) { mutableStateOf(initial?.aliases ?: "") }
    var lastPrice by remember(initial?.id) { mutableDoubleStateOf(initial?.lastPrice ?: 0.0) }
    var prevClose by remember(initial?.id) { mutableDoubleStateOf(initial?.prevClose ?: 0.0) }
    var lookingUp by remember(initial?.id) { mutableStateOf(false) }
    var lookupMsg by remember(initial?.id) { mutableStateOf("") }
    var showDeleteConfirm by remember(initial?.id) { mutableStateOf(false) }

    val accLabels = accChoices.map { "${it.name} (${LedgerConstants.displayOwner(it.owner)})" }
    val curAccLabel = accChoices.firstOrNull { it.id == accountId }?.let { "${it.name} (${LedgerConstants.displayOwner(it.owner)})" } ?: accLabels.firstOrNull().orEmpty()
    val qty = qtyStr.replace(",", "").toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    val avg = avgStr.replace(",", "").toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    val currency = if (market == "US") "USD" else if (market == "CRYPTO") cryptoCurrency else "KRW"
    val evalNativeRaw = qty * (if (lastPrice > 0.0 && lastPrice.isFinite()) lastPrice else avg)
    val evalKrwRaw = evalNativeRaw * (if (currency == "USD") usdKrwRate else 1.0)
    val evalKrw = if (evalKrwRaw.isFinite()) evalKrwRaw.roundToLong() else 0L
    val normalizedTicker = LedgerConstants.normalizeTicker(ticker)
    val krTickerInvalid = market == "KR" && normalizedTicker.isNotEmpty() && !LedgerConstants.isValidKrTicker(normalizedTicker)

    SafeModalDialog(onDismissRequest = onDismiss) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(if (locked) "보유 종목 (조회 전용)" else if (isEdit) "보유 종목 수정" else "보유 종목 추가", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onDismiss) { Text("✕", fontSize = 18.sp, color = AppColors.Sub) }
                }
                Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {

                if (accChoices.isEmpty()) {
                    Text("먼저 투자 계좌(ISA·연금·일반주식)를 하나 추가해 주세요.", fontSize = 13.sp, color = AppColors.Red)
                } else {
                    DropdownField("계좌 선택", curAccLabel, accLabels, enabled = !locked) { lbl ->
                        val idx = accLabels.indexOf(lbl)
                        if (idx >= 0) {
                            accountId = accChoices[idx].id
                            if (!isEdit) market = inferDefaultMarket(accountId)
                        }
                    }
                }

                if (!isEdit && !locked) {
                    Surface(color = Color(0xFFF5F8FF), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    placeholder = { Text(if (market == "US") "한글/티커 검색 (예: 팔란티어, TSLA)" else if (market == "CRYPTO") "코인 검색 (예: 비트코인, BTC)" else "종목명 검색 (예: 삼성전자, TIGER S&P)", fontSize = 12.sp) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = {
                                        if (searchQuery.isBlank()) return@Button
                                        searching = true
                                        lookupMsg = ""
                                        scope.launch {
                                            val q = searchQuery.trim()
                                            var hits = runCatching { onSearchTicker(q, market) }.getOrDefault(emptyList())
                                            if (hits.isEmpty() && market != "ALL") {
                                                hits = runCatching { onSearchTicker(q, "ALL") }.getOrDefault(emptyList())
                                            }
                                            searchHits = hits
                                            searching = false
                                            if (searchHits.isEmpty()) lookupMsg = "검색 결과가 없습니다"
                                        }
                                    },
                                    enabled = !searching && searchQuery.isNotBlank(),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue)
                                ) { Text(if (searching) "…" else "검색", fontSize = 12.5.sp, fontWeight = FontWeight.Bold) }
                            }
                            if (searchHits.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    searchHits.take(6).forEach { hit ->
                                        val badgeBg = when (hit.market) {
                                            "US" -> AppColors.GreenSoft
                                            "CRYPTO" -> Color(0xFFF3E8FF)
                                            else -> AppColors.BlueSoft
                                        }
                                        val badgeFg = when (hit.market) {
                                            "US" -> AppColors.Green
                                            "CRYPTO" -> Color(0xFF7C3AED)
                                            else -> AppColors.Blue
                                        }
                                        Surface(
                                            color = Color.White,
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.fillMaxWidth().clickable {
                                                market = hit.market
                                                ticker = hit.ticker
                                                name = hit.name
                                                searchHits = emptyList()
                                                lookingUp = true
                                                scope.launch {
                                                    val q = runCatching { onLookupQuote(hit.ticker, hit.market) }.getOrNull()
                                                    lookingUp = false
                                                    if (q != null && q.ok) {
                                                        val qCur = if (q.currency == "USD" || q.currency == "KRW") q.currency else cryptoCurrency
                                                        if (hit.market == "CRYPTO" && avgStr.isNotBlank() && qCur != cryptoCurrency && usdKrwRate > 500.0) {
                                                            val factor = if (cryptoCurrency == "KRW" && qCur == "USD") usdKrwRate else 1.0 / usdKrwRate
                                                            lastPrice = q.price * factor; prevClose = q.prevClose * factor
                                                            lookupMsg = "조회 성공: ${q.name} ($cryptoCurrency 환산)"
                                                        } else {
                                                            lastPrice = q.price; prevClose = q.prevClose
                                                            if (hit.market == "CRYPTO") cryptoCurrency = qCur
                                                            if (avgStr.isBlank()) avgStr = stripTrailingZeros(q.price)
                                                            val unit = if (q.currency == "USD") "$${"%,.2f".format(q.price)} · 약 ${Fmt.won((q.price * usdKrwRate).roundToLong())}" else Fmt.won(q.price.roundToLong())
                                                            lookupMsg = "조회 성공: ${q.name} ($unit)"
                                                        }
                                                    }
                                                }
                                            }
                                        ) {
                                            Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                                    Surface(color = badgeBg, shape = RoundedCornerShape(4.dp)) {
                                                        Text(if (hit.market == "CRYPTO") "코인" else hit.market, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = badgeFg, modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
                                                    }
                                                    Text(hit.name, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                                }
                                                Text(
                                                    if (hit.exchange.isNotBlank()) "${hit.exchange} · ${hit.ticker}" else hit.ticker,
                                                    fontSize = 11.sp,
                                                    color = AppColors.Muted
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("KR" to "국내", "US" to "미국", "CRYPTO" to "가상화폐").forEach { (mk, lbl) ->
                        val sel = market == mk
                        Surface(
                            color = if (sel) (if (mk == "CRYPTO") Color(0xFFF3E8FF) else AppColors.BlueSoft) else AppColors.Bg,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable(enabled = !locked) {
                                if (market != mk) {
                                    market = mk
                                    lastPrice = 0.0
                                    prevClose = 0.0
                                    lookupMsg = ""
                                }
                            }
                        ) {
                            Box(modifier = Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                                Text(lbl, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = if (sel) (if (mk == "CRYPTO") Color(0xFF7C3AED) else AppColors.Blue) else AppColors.Sub)
                            }
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = ticker,
                        onValueChange = { ticker = it.uppercase() },
                        enabled = !locked,
                        label = { Text(if (market == "US") "티커 (예: TLT)" else if (market == "CRYPTO") "심볼 (예: BTC, ETH)" else "종목코드 (예: 360750)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            if (ticker.isBlank()) return@Button
                            lookingUp = true; lookupMsg = ""
                            scope.launch {
                                val res = runCatching { onLookupQuote(ticker.trim(), market) }.getOrNull()
                                lookingUp = false
                                if (res != null && res.ok) {
                                    name = res.name
                                    val qCur = if (res.currency == "USD" || res.currency == "KRW") res.currency else cryptoCurrency
                                    if (market == "CRYPTO" && avgStr.isNotBlank() && qCur != cryptoCurrency && usdKrwRate > 500.0) {
                                        val factor = if (cryptoCurrency == "KRW" && qCur == "USD") usdKrwRate else 1.0 / usdKrwRate
                                        lastPrice = res.price * factor; prevClose = res.prevClose * factor
                                        val unit = if (cryptoCurrency == "USD") "$${"%,.2f".format(lastPrice)}" else Fmt.won(lastPrice.roundToLong())
                                        lookupMsg = "조회 성공: ${res.name} ($unit, $cryptoCurrency 환산)"
                                    } else {
                                        lastPrice = res.price; prevClose = res.prevClose
                                        if (market == "CRYPTO") cryptoCurrency = qCur
                                        if (avgStr.isBlank()) avgStr = stripTrailingZeros(res.price)
                                        val unit = if (res.currency == "USD") "$${"%,.2f".format(res.price)} · 약 ${Fmt.won((res.price * usdKrwRate).roundToLong())}" else Fmt.won(res.price.roundToLong())
                                        lookupMsg = "조회 성공: ${res.name} ($unit)"
                                    }
                                } else lookupMsg = "종목을 찾지 못했습니다"
                            }
                        },
                        enabled = !locked && !lookingUp && ticker.isNotBlank(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.BlueSoft, contentColor = AppColors.Blue)
                    ) { Text(if (lookingUp) "조회중" else "시세 조회", fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp) }
                }

                if (lookupMsg.isNotEmpty()) {
                    Text(lookupMsg, fontSize = 12.sp, color = if (lookupMsg.startsWith("조회 성공")) AppColors.Green else AppColors.Red)
                }

                OutlinedTextField(value = name, onValueChange = { name = it }, enabled = !locked, label = { Text("종목명") }, singleLine = true, modifier = Modifier.fillMaxWidth())

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = qtyStr, onValueChange = { qtyStr = it }, enabled = !locked, label = { Text("보유 수량 (주)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = avgStr, onValueChange = { avgStr = it }, enabled = !locked, label = { Text("평단 ($currency)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                }

                if (evalKrw > 0L) {
                    Surface(color = AppColors.Bg, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Text("원화 환산 평가액 약 ${Fmt.won(evalKrw)}" + (if (currency == "USD") " (환율 ${"%,.1f".format(usdKrwRate)}원)" else ""), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = AppColors.Sub, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = targetWeightStr, onValueChange = { targetWeightStr = it }, enabled = !locked, label = { Text("목표 비중 % (선택)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = aliases, onValueChange = { aliases = it }, enabled = !locked, label = { Text("알림 별칭 (쉼표)") }, singleLine = true, modifier = Modifier.weight(1f))
                }

                if (krTickerInvalid) {
                    Text("국내 종목코드는 6자리 KRX 코드여야 합니다 (예: 005930, 0091C0).", fontSize = 11.5.sp, color = AppColors.Red)
                }
                Spacer(Modifier.height(4.dp))
                } // end scrollable holding body
                if (!locked) {
                    HorizontalDivider(color = Color(0xFFF2F4F6))
                    Spacer(Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isEdit) {
                            OutlinedButton(onClick = { showDeleteConfirm = true }, colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.Red), shape = RoundedCornerShape(12.dp)) { Text("삭제", fontWeight = FontWeight.Bold) }
                        }
                        Button(
                            onClick = {
                                if (accountId.isBlank() || normalizedTicker.isBlank() || krTickerInvalid) return@Button
                                onSave(
                                    PortfolioHolding(
                                        id = initial?.id ?: "", accountId = accountId, ticker = normalizedTicker,
                                        market = market, name = name.trim().ifBlank { normalizedTicker },
                                        currency = currency, quantity = qty, avgPrice = avg,
                                        targetWeight = targetWeightStr.replace(",", "").toDoubleOrNull()?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0) ?: 0.0,
                                        lastPrice = lastPrice, prevClose = prevClose, aliases = aliases.trim()
                                    ),
                                    !isEdit
                                )
                            },
                            enabled = accountId.isNotBlank() && normalizedTicker.isNotBlank() && !krTickerInvalid,
                            modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue)
                        ) { Text(if (isEdit) "수정 저장" else "종목 등록", fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }

    if (showDeleteConfirm && initial != null) {
        ConfirmDeleteDialog("보유 종목 삭제", "'${initial.name}' 종목을 삭제할까요?", { showDeleteConfirm = false }) { showDeleteConfirm = false; onDelete(initial.id) }
    }
}

@Composable
fun ScreenshotImportDialog(
    account: SavingsAccount,
    onAnalyze: suspend (base64: String, mimeType: String) -> ScreenshotParseResult,
    onCommit: (drafts: List<ExtractedHoldingDraft>, cashBalance: Long?, cashBalanceUsd: Double?, brokerage: String, mask: String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var analyzing by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf("") }
    var resultMeta by remember { mutableStateOf<ScreenshotParseResult?>(null) }
    var drafts by remember { mutableStateOf<List<ExtractedHoldingDraft>>(emptyList()) }
    var applyCash by remember { mutableStateOf(true) }
    var applyCashUsd by remember { mutableStateOf(true) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        analyzing = true; errorMsg = ""
        scope.launch {
            val b64 = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        val bmp = BitmapFactory.decodeStream(stream) ?: return@use null
                        val maxDim = 1600f
                        val scale = minOf(1f, maxDim / maxOf(bmp.width, bmp.height).toFloat())
                        val scaled = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
                        val out = ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
                        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                    }
                }.getOrNull()
            }
            if (b64.isNullOrBlank()) {
                analyzing = false; errorMsg = "이미지를 읽지 못했습니다."
                return@launch
            }
            val parsed = runCatching { onAnalyze(b64, "image/jpeg") }.getOrElse { ScreenshotParseResult(ok = false, error = it.message ?: "분석 실패") }
            analyzing = false
            if (!parsed.ok) errorMsg = parsed.error
            else {
                resultMeta = parsed
                drafts = parsed.holdings
            }
        }
    }

    SafeModalDialog(onDismissRequest = onDismiss, horizontalPadding = 14.dp, verticalPadding = 14.dp, maxHeightDp = 650.dp) {
            Column(modifier = Modifier.padding(18.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("잔고 캡처 일괄 등록", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onDismiss) { Text("닫기", color = AppColors.Sub) }
                }
                Text("대상 계좌: ${account.name} (${LedgerConstants.displayAccountType(account.accountType)})", fontSize = 12.5.sp, color = AppColors.Sub)

                Button(
                    onClick = { picker.launch("image/*") },
                    enabled = !analyzing,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEEF2FF), contentColor = Color(0xFF4F46E5)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (analyzing) "이미지 분석 중…" else "📸 갤러리에서 잔고 캡처 선택", fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 4.dp))
                }

                if (errorMsg.isNotEmpty()) {
                    Surface(color = AppColors.RedSoft, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(errorMsg, fontSize = 12.5.sp, color = AppColors.Red, modifier = Modifier.padding(12.dp))
                    }
                }

                val meta = resultMeta
                if (meta != null) {
                    if (meta.cashBalanceKrw > 0L) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().background(AppColors.Bg, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 6.dp)) {
                            Checkbox(checked = applyCash, onCheckedChange = { applyCash = it })
                            Text("원화 예수금 ${Fmt.won(meta.cashBalanceKrw)} 반영", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (meta.cashBalanceUsd > 0.0) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().background(AppColors.Bg, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 6.dp)) {
                            Checkbox(checked = applyCashUsd, onCheckedChange = { applyCashUsd = it })
                            Text("달러 예수금 $${"%,.2f".format(meta.cashBalanceUsd)} 반영", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    drafts.forEachIndexed { idx, d ->
                        val unresolvedKr = d.market == "KR" && !LedgerConstants.isValidKrTicker(d.ticker)
                        Surface(
                            color = if (unresolvedKr && d.checked) AppColors.RedSoft else AppColors.Bg,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = d.checked, onCheckedChange = { chk -> drafts = drafts.toMutableList().also { it[idx] = d.copy(checked = chk) } })
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${d.name} (${d.market})", fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                                        Text(
                                            if (unresolvedKr) "⚠ 6자리 KRX 코드 미확인 — 체크 해제 후 검색 등록 권장"
                                            else "${d.ticker.ifBlank { "코드 확인" }} · ${stripTrailingZeros(d.quantity)}주 · 평단 ${stripTrailingZeros(d.avgPrice)}",
                                            fontSize = 12.sp,
                                            color = if (unresolvedKr) AppColors.Red else AppColors.Sub
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (drafts.isNotEmpty()) {
                        val hasBadCheckedKr = drafts.any { it.checked && it.market == "KR" && !LedgerConstants.isValidKrTicker(it.ticker) }
                        if (hasBadCheckedKr) {
                            Text("코드 미확인 국내 종목이 체크되어 있습니다. 체크를 해제하거나 PC 웹/종목 검색에서 코드를 지정해 주세요.", fontSize = 11.5.sp, color = AppColors.Red)
                        }
                        Button(
                            onClick = { onCommit(drafts, if (applyCash) meta.cashBalanceKrw else null, if (applyCashUsd) meta.cashBalanceUsd else null, meta.brokerage, meta.accountMask) },
                            enabled = !hasBadCheckedKr && drafts.any { it.checked },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue)
                        ) { Text("선택 항목 일괄 반영 (${drafts.count { it.checked }}건)", fontWeight = FontWeight.Bold) }
                    } else {
                        Text("추출된 종목이 없습니다. 다른 캡처로 시도해 주세요.", fontSize = 12.5.sp, color = AppColors.Muted)
                    }
                }
            }
        }
}

@Composable
fun DividendEditDialog(
    defaultAccountId: String = "",
    accounts: List<SavingsAccount>,
    holdings: List<PortfolioHolding>,
    activeRole: String,
    usdKrwRate: Double,
    onDismiss: () -> Unit,
    onSave: (DividendLog) -> Unit
) {
    val otherRole = LedgerConstants.otherRole(activeRole)
    val editableAccounts = accounts.filter { it.owner != otherRole && LedgerConstants.isInvestAccount(it.accountType) }
    var accountId by remember { mutableStateOf(defaultAccountId.ifBlank { editableAccounts.firstOrNull()?.id.orEmpty() }) }
    val accHoldings = holdings.filter { it.accountId == accountId }
    var holdingId by remember { mutableStateOf("") }
    var paidDate by remember { mutableStateOf(LocalDate.now().toString()) }
    var currency by remember { mutableStateOf("KRW") }
    var name by remember { mutableStateOf("") }
    var amountStr by remember { mutableStateOf("") }
    var memo by remember { mutableStateOf("") }

    val accLabels = editableAccounts.map { "${it.name} (${LedgerConstants.displayOwner(it.owner)})" }
    val curAccLabel = editableAccounts.firstOrNull { it.id == accountId }?.let { "${it.name} (${LedgerConstants.displayOwner(it.owner)})" }.orEmpty()
    val holdLabels = listOf("직접 입력") + accHoldings.map { "${it.name} (${it.ticker})" }
    val curHoldLabel = accHoldings.firstOrNull { it.id == holdingId }?.let { "${it.name} (${it.ticker})" } ?: "직접 입력"
    val amtNative = amountStr.replace(",", "").toDoubleOrNull() ?: 0.0
    val krwAmt = (amtNative * (if (currency == "USD") usdKrwRate else 1.0)).roundToLong()

    SafeModalDialog(onDismissRequest = onDismiss) {
            Column(modifier = Modifier.padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("배당 · 분배금 기록", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onDismiss) { Text("✕", fontSize = 18.sp, color = AppColors.Sub) }
                }
                if (editableAccounts.isNotEmpty()) {
                    DropdownField("계좌 선택", curAccLabel, accLabels) { lbl ->
                        val idx = accLabels.indexOf(lbl)
                        if (idx >= 0) { accountId = editableAccounts[idx].id; holdingId = "" }
                    }
                }
                DropdownField("종목 선택", curHoldLabel, holdLabels) { lbl ->
                    val idx = holdLabels.indexOf(lbl) - 1
                    if (idx >= 0 && idx < accHoldings.size) {
                        val h = accHoldings[idx]
                        holdingId = h.id; name = h.name; currency = h.currency
                    } else holdingId = ""
                }
                DatePickerField("입금일", paidDate, enabled = true, allowClear = false) { paidDate = it }
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("종목명 / 배당 항목") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("KRW" to "원화 (KRW)", "USD" to "달러 (USD)").forEach { (c, l) ->
                        val sel = currency == c
                        Surface(color = if (sel) AppColors.BlueSoft else AppColors.Bg, shape = RoundedCornerShape(10.dp), modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { currency = c }) {
                            Box(modifier = Modifier.padding(vertical = 9.dp), contentAlignment = Alignment.Center) {
                                Text(l, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = if (sel) AppColors.Blue else AppColors.Sub)
                            }
                        }
                    }
                }
                OutlinedTextField(value = amountStr, onValueChange = { amountStr = it }, label = { Text("세후 수령액 ($currency)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                if (currency == "USD" && amtNative > 0.0) Text("원화 환산 약 ${Fmt.won(krwAmt)} (환율 ${"%,.1f".format(usdKrwRate)}원)", fontSize = 12.sp, color = AppColors.Sub)
                OutlinedTextField(value = memo, onValueChange = { memo = it }, label = { Text("메모 (선택)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(
                    onClick = {
                        if (accountId.isBlank() || amtNative <= 0.0) return@Button
                        val selH = accHoldings.firstOrNull { it.id == holdingId }
                        onSave(
                            DividendLog(
                                id = "", accountId = accountId, holdingId = holdingId, paidDate = paidDate,
                                month = paidDate.take(7), ticker = selH?.ticker.orEmpty(), name = name.trim().ifBlank { selH?.name ?: "배당금" },
                                currency = currency, amountNative = amtNative, amountKrw = krwAmt,
                                fxRate = if (currency == "USD") usdKrwRate else 1.0, memo = memo.trim(), source = "수동"
                            )
                        )
                    },
                    enabled = accountId.isNotBlank() && amtNative > 0.0,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue)
                ) { Text("배당 기록 저장", fontWeight = FontWeight.Bold) }
            }
        }
}

@Composable
fun InvNotifReviewDialog(
    items: List<InvestmentNotification>,
    accounts: List<SavingsAccount>,
    holdings: List<PortfolioHolding>,
    activeRole: String,
    usdKrwRate: Double,
    onDismiss: () -> Unit,
    onApply: (InvestmentNotification, String, String?, Double, Double, Double, String?, Boolean) -> Unit,
    onIgnore: (String) -> Unit
) {
    val otherRole = LedgerConstants.otherRole(activeRole)
    val editableAccounts = accounts.filter { it.owner != otherRole && LedgerConstants.isInvestAccount(it.accountType) }
    var busyIds by remember(items.map { it.id }) { mutableStateOf(setOf<String>()) }
    androidx.compose.runtime.LaunchedEffect(busyIds) {
        if (busyIds.isNotEmpty()) {
            kotlinx.coroutines.delay(4500L)
            busyIds = emptySet()
        }
    }
    SafeModalDialog(onDismissRequest = onDismiss, horizontalPadding = 14.dp, verticalPadding = 14.dp, maxHeightDp = 640.dp) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("투자 알림 확인 대기 (${items.size}건)", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onDismiss) { Text("닫기", color = AppColors.Sub) }
                }
                if (items.isEmpty()) {
                    Text("확인 대기 중인 증권사 알림이 없습니다.", fontSize = 13.sp, color = AppColors.Sub, modifier = Modifier.padding(vertical = 20.dp))
                } else {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        items.forEach { n ->
                            var accId by remember(n.id) { mutableStateOf(n.matchedAccountId.ifBlank { editableAccounts.firstOrNull()?.id.orEmpty() }) }
                            val accH = holdings.filter { it.accountId == accId }
                            var holdId by remember(n.id) {
                                val initHold = n.matchedHoldingId.takeIf { hid -> hid.isNotBlank() && holdings.any { it.id == hid && it.accountId == accId } }
                                    ?: LedgerConstants.findMatchingHolding(accId, n.tickerOrName, holdings)?.id.orEmpty()
                                mutableStateOf(initHold)
                            }
                            var customTicker by remember(n.id) { mutableStateOf(LedgerConstants.normalizeTicker(n.tickerOrName)) }
                            var qtyStr by remember(n.id) { mutableStateOf(stripTrailingZeros(n.quantity)) }
                            var priceStr by remember(n.id) { mutableStateOf(stripTrailingZeros(n.unitPrice)) }
                            var amtStr by remember(n.id) { mutableStateOf(stripTrailingZeros(n.amountNative)) }
                            var syncCash by remember(n.id) { mutableStateOf(true) }
                            val needsNewKrTicker = n.eventType == "매수" && holdId.isBlank() && n.currency != "USD"
                            val normCustomTk = LedgerConstants.normalizeTicker(customTicker)
                            val newKrTickerInvalid = needsNewKrTicker && !LedgerConstants.isValidKrTicker(normCustomTk)

                            val accLabels = editableAccounts.map { it.name }
                            val curAccLabel = editableAccounts.firstOrNull { it.id == accId }?.name.orEmpty()
                            val holdLabels = listOf(if (n.eventType == "매수") "신규 종목으로 추가" else "연결 안 함") + accH.map { "${it.name} (${it.ticker})" }
                            val curHoldLabel = accH.firstOrNull { it.id == holdId }?.let { "${it.name} (${it.ticker})" } ?: holdLabels.first()

                            Surface(color = AppColors.Bg, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Surface(
                                                color = when (n.eventType) { "분배금" -> AppColors.GreenSoft; "매수" -> AppColors.BlueSoft; else -> AppColors.RedSoft },
                                                shape = RoundedCornerShape(6.dp)
                                            ) {
                                                Text(n.eventType, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = when (n.eventType) { "분배금" -> AppColors.Green; "매수" -> AppColors.Blue; else -> AppColors.Red }, modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp))
                                            }
                                            Text(n.tickerOrName, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                        }
                                        Text(n.receivedAtLabel, fontSize = 11.sp, color = AppColors.Muted)
                                    }
                                    if (n.brokerage.isNotEmpty() || n.accountHint.isNotEmpty()) Text("${n.brokerage} ${n.accountHint}".trim(), fontSize = 11.5.sp, color = AppColors.Sub)
                                    if (editableAccounts.isNotEmpty()) {
                                        DropdownField("반영할 계좌", curAccLabel, accLabels) { lbl ->
                                            val idx = accLabels.indexOf(lbl)
                                            if (idx >= 0) {
                                                val nextAccId = editableAccounts[idx].id
                                                accId = nextAccId
                                                holdId = LedgerConstants.findMatchingHolding(nextAccId, n.tickerOrName, holdings)?.id.orEmpty()
                                            }
                                        }
                                    }
                                    DropdownField("종목 매칭", curHoldLabel, holdLabels) { lbl ->
                                        val idx = holdLabels.indexOf(lbl) - 1
                                        holdId = if (idx >= 0 && idx < accH.size) accH[idx].id else ""
                                    }
                                    if (n.eventType == "매수" && holdId.isBlank()) {
                                        OutlinedTextField(
                                            value = customTicker,
                                            onValueChange = { customTicker = it.uppercase() },
                                            label = { Text(if (n.currency == "USD") "신규 미국 티커 (예: TLT)" else "신규 국내 KRX 6자리 코드 (예: 0091C0)") },
                                            isError = newKrTickerInvalid,
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        if (newKrTickerInvalid) {
                                            Text("신규 국내 종목은 6자리 KRX 코드가 필요합니다.", fontSize = 11.sp, color = AppColors.Red)
                                        }
                                    }
                                    if (n.eventType == "분배금") {
                                        OutlinedTextField(value = amtStr, onValueChange = { amtStr = it }, label = { Text("세후 수령액 (${n.currency})") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                                    } else {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedTextField(value = qtyStr, onValueChange = { qtyStr = it }, label = { Text("체결 수량") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                                            OutlinedTextField(value = priceStr, onValueChange = { priceStr = it }, label = { Text("단가 (${n.currency})") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                                        }
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth().clickable { syncCash = !syncCash }
                                    ) {
                                        Checkbox(checked = syncCash, onCheckedChange = { syncCash = it }, modifier = Modifier.size(32.dp))
                                        Text("계좌 예수금 자동 반영 (${n.currency})", fontSize = 12.sp, color = AppColors.Sub)
                                    }
                                    val isBusy = busyIds.contains(n.id)
                                    val parsedQty = qtyStr.replace(",", "").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
                                    val parsedPrice = priceStr.replace(",", "").toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
                                    val parsedAmt = amtStr.replace(",", "").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
                                    val inputValid = if (n.eventType == "분배금") parsedAmt != null else (parsedQty != null && parsedPrice != null)
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = {
                                                if (isBusy) return@OutlinedButton
                                                busyIds = busyIds + n.id
                                                onIgnore(n.id)
                                            },
                                            enabled = !isBusy,
                                            shape = RoundedCornerShape(10.dp), modifier = Modifier.weight(1f)
                                        ) { Text("무시", color = AppColors.Sub) }
                                        Button(
                                            onClick = {
                                                if (isBusy || accId.isBlank() || newKrTickerInvalid || !inputValid) return@Button
                                                busyIds = busyIds + n.id
                                                onApply(
                                                    n,
                                                    accId,
                                                    holdId.ifBlank { null },
                                                    parsedQty ?: n.quantity,
                                                    parsedPrice ?: n.unitPrice,
                                                    parsedAmt ?: n.amountNative,
                                                    if (n.eventType == "매수" && holdId.isBlank()) normCustomTk else null,
                                                    syncCash
                                                )
                                            },
                                            enabled = !isBusy && accId.isNotBlank() && !newKrTickerInvalid && inputValid, shape = RoundedCornerShape(10.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue), modifier = Modifier.weight(1f)
                                        ) { Text(if (isBusy) "처리중" else "반영", fontWeight = FontWeight.Bold) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
}

private fun stripTrailingZeros(v: Double): String {
    if (!v.isFinite() || v == 0.0) return "0"
    return java.math.BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()
}
