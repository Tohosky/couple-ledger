package com.coupleledger.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Gravity
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.coupleledger.app.BuildConfig
import com.coupleledger.app.model.*
import com.coupleledger.app.parser.NotificationParser
import com.coupleledger.app.update.UpdateInfo
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
internal fun SafeModalDialog(
    onDismissRequest: () -> Unit,
    dismissOnClickOutside: Boolean = false,
    horizontalPadding: Dp = 16.dp,
    verticalPadding: Dp = 16.dp,
    maxHeightFraction: Float? = null,
    maxHeightDp: Dp? = null,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val activity = remember(context) { context.findActivity() }

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnClickOutside = dismissOnClickOutside
        )
    ) {
        val dialogView = LocalView.current
        var listenerTopPx by remember { mutableIntStateOf(0) }
        var listenerBottomPx by remember { mutableIntStateOf(0) }
        var listenerLeftPx by remember { mutableIntStateOf(0) }
        var listenerRightPx by remember { mutableIntStateOf(0) }

        val readMetrics: () -> IntArray = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && activity != null) {
                val wi = activity.windowManager.currentWindowMetrics.windowInsets
                val bars = wi.getInsets(android.view.WindowInsets.Type.systemBars())
                val cutout = wi.getInsets(android.view.WindowInsets.Type.displayCutout())
                val tap = wi.getInsets(android.view.WindowInsets.Type.tappableElement())
                val gest = wi.getInsets(android.view.WindowInsets.Type.mandatorySystemGestures())
                val ime = wi.getInsets(android.view.WindowInsets.Type.ime())
                intArrayOf(
                    maxOf(bars.top, cutout.top),
                    maxOf(bars.bottom, tap.bottom, gest.bottom, ime.bottom),
                    maxOf(bars.left, cutout.left),
                    maxOf(bars.right, cutout.right)
                )
            } else {
                intArrayOf(0, 0, 0, 0)
            }
        }
        var metricsTopPx by remember { mutableIntStateOf(readMetrics()[0]) }
        var metricsBottomPx by remember { mutableIntStateOf(readMetrics()[1]) }
        var metricsLeftPx by remember { mutableIntStateOf(readMetrics()[2]) }
        var metricsRightPx by remember { mutableIntStateOf(readMetrics()[3]) }

        DisposableEffect(dialogView, activity) {
            val syncMetrics = {
                val m = readMetrics()
                if (m[0] != metricsTopPx) metricsTopPx = m[0]
                if (m[1] != metricsBottomPx) metricsBottomPx = m[1]
                if (m[2] != metricsLeftPx) metricsLeftPx = m[2]
                if (m[3] != metricsRightPx) metricsRightPx = m[3]
            }
            val insetListener = androidx.core.view.OnApplyWindowInsetsListener { v, wi ->
                val bars = wi.getInsets(WindowInsetsCompat.Type.systemBars())
                val cutout = wi.getInsets(WindowInsetsCompat.Type.displayCutout())
                val tap = wi.getInsets(WindowInsetsCompat.Type.tappableElement())
                val gest = wi.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures())
                val ime = wi.getInsets(WindowInsetsCompat.Type.ime())
                val t = maxOf(bars.top, cutout.top)
                val b = maxOf(bars.bottom, tap.bottom, gest.bottom, ime.bottom)
                val l = maxOf(bars.left, cutout.left)
                val r = maxOf(bars.right, cutout.right)
                if (t != listenerTopPx) listenerTopPx = t
                if (b != listenerBottomPx) listenerBottomPx = b
                if (l != listenerLeftPx) listenerLeftPx = l
                if (r != listenerRightPx) listenerRightPx = r
                syncMetrics()
                ViewCompat.onApplyWindowInsets(v, wi)
            }
            ViewCompat.setOnApplyWindowInsetsListener(dialogView, insetListener)
            val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { syncMetrics() }
            dialogView.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
            ViewCompat.requestApplyInsets(dialogView)
            onDispose {
                ViewCompat.setOnApplyWindowInsetsListener(dialogView, null)
                if (dialogView.viewTreeObserver.isAlive) {
                    dialogView.viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
                }
            }
        }

        SideEffect {
            val win = (dialogView.parent as? DialogWindowProvider)?.window
            if (win != null) {
                WindowCompat.setDecorFitsSystemWindows(win, false)
                win.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                @Suppress("DEPRECATION")
                win.clearFlags(
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                        WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS or
                        WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION
                )
                win.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                @Suppress("DEPRECATION")
                run {
                    win.statusBarColor = android.graphics.Color.TRANSPARENT
                    win.navigationBarColor = android.graphics.Color.TRANSPARENT
                }
                win.setGravity(Gravity.CENTER)
                win.attributes = win.attributes.apply {
                    width = WindowManager.LayoutParams.MATCH_PARENT
                    height = WindowManager.LayoutParams.MATCH_PARENT
                    x = 0
                    y = 0
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                win.decorView.setPadding(0, 0, 0, 0)
                win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
                win.setDimAmount(0.45f)
            }
        }

        val actRoot = activity?.window?.decorView?.let { ViewCompat.getRootWindowInsets(it) }
        val actBars = actRoot?.getInsets(WindowInsetsCompat.Type.systemBars())
        val actCutout = actRoot?.getInsets(WindowInsetsCompat.Type.displayCutout())
        val actTap = actRoot?.getInsets(WindowInsetsCompat.Type.tappableElement())
        val actGest = actRoot?.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures())
        val actIme = actRoot?.getInsets(WindowInsetsCompat.Type.ime())

        val dialogTopPx = maxOf(
            WindowInsets.statusBars.getTop(density),
            WindowInsets.displayCutout.getTop(density)
        )
        val dialogBottomPx = maxOf(
            WindowInsets.navigationBars.getBottom(density),
            WindowInsets.tappableElement.getBottom(density),
            WindowInsets.mandatorySystemGestures.getBottom(density),
            WindowInsets.ime.getBottom(density)
        )
        val dialogLeftPx = WindowInsets.systemBars.getLeft(density, layoutDirection)
        val dialogRightPx = WindowInsets.systemBars.getRight(density, layoutDirection)

        val topInsetDp = with(density) {
            maxOf(dialogTopPx, listenerTopPx, metricsTopPx, actBars?.top ?: 0, actCutout?.top ?: 0).toDp()
        }
        val bottomInsetDp = with(density) {
            maxOf(
                dialogBottomPx,
                listenerBottomPx,
                metricsBottomPx,
                actBars?.bottom ?: 0,
                actTap?.bottom ?: 0,
                actGest?.bottom ?: 0,
                actIme?.bottom ?: 0
            ).toDp()
        }
        val leftInsetDp = with(density) {
            maxOf(dialogLeftPx, listenerLeftPx, metricsLeftPx, actBars?.left ?: 0).toDp()
        }
        val rightInsetDp = with(density) {
            maxOf(dialogRightPx, listenerRightPx, metricsRightPx, actBars?.right ?: 0).toDp()
        }

        val finalTopDp = maxOf(topInsetDp, 12.dp) + verticalPadding
        val finalBottomDp = maxOf(bottomInsetDp, 24.dp) + maxOf(verticalPadding, 28.dp)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = leftInsetDp + horizontalPadding,
                    end = rightInsetDp + horizontalPadding,
                    top = finalTopDp,
                    bottom = finalBottomDp
                )
                .let { mod ->
                    if (dismissOnClickOutside) {
                        mod.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismissRequest
                        )
                    } else mod
                },
            contentAlignment = Alignment.Center
        ) {
            var cardMod: Modifier = Modifier.fillMaxWidth()
            if (maxHeightFraction != null) cardMod = cardMod.fillMaxHeight(maxHeightFraction)
            if (maxHeightDp != null) cardMod = cardMod.heightIn(max = maxHeightDp)
            Surface(
                modifier = cardMod.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                ),
                shape = RoundedCornerShape(24.dp),
                color = AppColors.Card
            ) {
                content()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DatePickerField(
    label: String,
    value: String,
    enabled: Boolean = true,
    allowClear: Boolean = false,
    placeholder: String = "날짜 선택",
    modifier: Modifier = Modifier,
    onSelect: (String) -> Unit
) {
    var showPicker by remember { mutableStateOf(false) }

    Column(modifier = modifier) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Sub)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(
                onClick = { if (enabled) showPicker = true },
                enabled = enabled,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
            ) {
                Text(
                    if (value.isNotBlank()) "📅  $value" else "📅  $placeholder",
                    modifier = Modifier.weight(1f),
                    color = if (value.isNotBlank()) AppColors.Text else AppColors.Muted,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Text("선택 ›", fontSize = 12.sp, color = AppColors.Blue, fontWeight = FontWeight.SemiBold)
            }
            if (allowClear && value.isNotBlank() && enabled) {
                TextButton(onClick = { onSelect("") }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("초기화", fontSize = 12.sp, color = AppColors.Sub)
                }
            }
        }
    }

    if (showPicker) {
        val initDate = runCatching { LocalDate.parse(value.trim()) }.getOrElse { LocalDate.now() }
        val initMillis = initDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val state = rememberDatePickerState(initialSelectedDateMillis = initMillis)
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            properties = DialogProperties(dismissOnClickOutside = false),
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        val picked = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                        onSelect(picked.toString())
                    }
                    showPicker = false
                }) {
                    Text("확인", fontWeight = FontWeight.Bold, color = AppColors.Blue)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }) {
                    Text("취소", color = AppColors.Sub)
                }
            }
        ) {
            DatePicker(state = state)
        }
    }
}

private fun parseWonInput(raw: String): Long? {
    val cleaned = raw.replace(",", "").replace("원", "").replace(" ", "").trim()
    return if (cleaned.isEmpty()) null else cleaned.toLongOrNull()
}

private fun parseDoubleInput(raw: String): Double? {
    val cleaned = raw.replace(",", "").replace("%", "").replace(" ", "").trim()
    return if (cleaned.isEmpty()) null else cleaned.toDoubleOrNull()
}

@Composable
private fun AmountPreviewHint(raw: String) {
    val v = parseWonInput(raw) ?: return
    if (v == 0L) return
    Text(
        "${Fmt.won(v)}  (${Fmt.short(v)})",
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = AppColors.Blue
    )
}

@Composable
internal fun ConfirmDeleteDialog(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = false),
        containerColor = AppColors.Card,
        title = { Text(title, fontSize = 16.5.sp, fontWeight = FontWeight.Bold) },
        text = { Text(message, fontSize = 13.5.sp, color = AppColors.Sub) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("삭제", fontWeight = FontWeight.Bold, color = AppColors.Red)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("취소", color = AppColors.Sub)
            }
        }
    )
}

@Composable
fun DropdownField(
    label: String,
    value: String,
    options: List<String>,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    optionIcon: ((String) -> String)? = null,
    onAddNew: (() -> Unit)? = null,
    addNewLabel: String = "+ 직접 추가",
    onSelect: (String) -> Unit
) {
    var showSheet by remember { mutableStateOf(false) }
    Column(modifier = modifier) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Sub)
        Spacer(Modifier.height(4.dp))
        OutlinedButton(
            onClick = { if (enabled) showSheet = true },
            enabled = enabled,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 11.dp)
        ) {
            val prefix = optionIcon?.invoke(value)?.takeIf { it.isNotBlank() }?.let { "$it " }.orEmpty()
            Text(
                "$prefix$value",
                modifier = Modifier.weight(1f),
                color = AppColors.Text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text("▾", color = AppColors.Sub)
        }
    }

    if (showSheet) {
        SafeModalDialog(onDismissRequest = { showSheet = false }, horizontalPadding = 24.dp, verticalPadding = 40.dp) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("$label 선택", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        TextButton(onClick = { showSheet = false }) {
                            Text("✕", fontSize = 17.sp, color = AppColors.Sub)
                        }
                    }
                    HorizontalDivider(color = Color(0xFFF2F4F6))
                    Spacer(Modifier.height(6.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        options.forEach { opt ->
                            val selected = opt == value
                            val ic = optionIcon?.invoke(opt).orEmpty()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) AppColors.BlueSoft else Color.Transparent)
                                    .clickable {
                                        showSheet = false
                                        onSelect(opt)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    if (ic.isNotBlank()) "$ic  $opt" else opt,
                                    fontSize = 14.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) AppColors.Blue else AppColors.Text
                                )
                                if (selected) Text("✓", color = AppColors.Blue, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    if (onAddNew != null) {
                        Spacer(Modifier.height(8.dp))
                        HorizontalDivider(color = Color(0xFFF2F4F6))
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = {
                                showSheet = false
                                onAddNew()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(addNewLabel, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue)
                        }
                    }
                }
            }
    }
}

@Composable
fun AddCustomCategoryDialog(
    initialType: String = "지출",
    onDismiss: () -> Unit,
    onAdd: (String, String, String) -> Unit
) {
    var txType by remember { mutableStateOf(if (initialType == "수입") "수입" else "지출") }
    var name by remember { mutableStateOf("") }
    val iconChoices = listOf("🏷️", "🍜", "🎮", "📚", "🐶", "👶", "💄", "🏋️", "👕", "🏡", "💼", "🎁", "💰", "✨")
    var icon by remember { mutableStateOf(if (txType == "수입") "💰" else "🏷️") }
    var errorMsg by remember { mutableStateOf("") }

    SafeModalDialog(onDismissRequest = onDismiss, horizontalPadding = 24.dp, verticalPadding = 24.dp) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("새 카테고리 추가", fontSize = 16.5.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onDismiss) { Text("✕", fontSize = 17.sp, color = AppColors.Sub) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("지출", "수입").forEach { t ->
                        FilterChip(
                            selected = txType == t,
                            onClick = { txType = t },
                            label = { Text(t, fontWeight = FontWeight.Medium) }
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; errorMsg = "" },
                    label = { Text("카테고리 이름 (예: 반려동물, 육아)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("아이콘 선택", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Sub)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(iconChoices) { em ->
                        Surface(
                            color = if (icon == em) AppColors.BlueSoft else AppColors.Bg,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.size(38.dp).clickable { icon = em }
                        ) {
                            Box(contentAlignment = Alignment.Center) { Text(em, fontSize = 18.sp) }
                        }
                    }
                }
                if (errorMsg.isNotEmpty()) {
                    Text(errorMsg, fontSize = 12.sp, color = AppColors.Red, fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = {
                        if (name.trim().isEmpty()) {
                            errorMsg = "카테고리 이름을 입력해 주세요."
                            return@Button
                        }
                        onAdd(txType, name.trim(), icon)
                    },
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("추가하기", fontWeight = FontWeight.SemiBold) }
            }
        }
}

@Composable
fun TxEditDialog(
    initial: TxItem?,
    activeRole: String,
    fixedExpenses: List<FixedExpense> = emptyList(),
    paymentMethods: List<PaymentMethod> = emptyList(),
    savingsAccounts: List<SavingsAccount> = emptyList(),
    customCategories: List<CustomCategory> = emptyList(),
    onAddCustomCategory: (String, String, String) -> Unit = { _, _, _ -> },
    onAddSavingsAccount: () -> Unit = {},
    onDismiss: () -> Unit,
    onSave: (Boolean, Map<String, Any?>, Long) -> Unit,
    onDelete: (String) -> Unit,
    onRegisterRecurring: (String, String, String, Long, String, String, String, String, String) -> Unit,
    onExcludeTx: (TxItem) -> Unit = {},
    onExcludeKeyword: (TxItem, String) -> Unit = { tx, _ -> onExcludeTx(tx) }
) {
    val isEdit = initial != null
    val otherAllow = LedgerConstants.otherAllowance(activeRole)
    val locked = isEdit && initial!!.budgetType == otherAllow
    val myAllow = "${activeRole}용돈"

    val bankNames = remember(paymentMethods) { paymentMethods.filter { it.type == "계좌" }.map { it.name }.distinct() }
    val spendNames = remember(paymentMethods) { paymentMethods.map { it.name }.distinct() }
    val defaultBank = bankNames.firstOrNull() ?: "신한은행"
    val defaultSpend = spendNames.firstOrNull() ?: "현금"

    var txType by remember(initial?.id) { mutableStateOf(initial?.txType ?: "지출") }
    var budgetType by remember(initial?.id) { mutableStateOf(initial?.budgetType ?: "공동") }
    var dateStr by remember(initial?.id) { mutableStateOf(initial?.dateStr ?: java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul")).toString()) }
    var merchant by remember(initial?.id) { mutableStateOf(initial?.merchant ?: "") }
    var amountStr by remember(initial?.id) { mutableStateOf(initial?.amount?.takeIf { it != 0L }?.toString() ?: "") }
    var method by remember(initial?.id) { mutableStateOf(initial?.paymentMethod?.takeIf { it.isNotBlank() } ?: defaultSpend) }
    var category by remember(initial?.id) {
        mutableStateOf(
            when {
                initial == null -> "장보기·생필품"
                initial.txType == "지출" && (initial.category == "남편용돈" || initial.category == "아내용돈") -> "여행·취미·기타"
                else -> initial.category
            }
        )
    }
    var confirmStatus by remember(initial?.id) { mutableStateOf("완료") }
    var memo by remember(initial?.id) { mutableStateOf(initial?.memo ?: "") }
    var linkedFixedId by remember(initial?.id) { mutableStateOf(initial?.linkedFixedId ?: "") }
    var linkedSavingsId by remember(initial?.id) { mutableStateOf(initial?.linkedSavingsId ?: "") }
    var rememberAlias by remember(initial?.id) { mutableStateOf(false) }
    var errorMsg by remember(initial?.id) { mutableStateOf("") }
    var showAddCat by remember(initial?.id) { mutableStateOf(false) }
    var showDeleteConfirm by remember(initial?.id) { mutableStateOf(false) }
    var showExcludeDialog by remember(initial?.id) { mutableStateOf(false) }
    var excludeKwInput by remember(initial?.id) { mutableStateOf(initial?.merchant?.trim().orEmpty().ifEmpty { initial?.paymentMethod.orEmpty() }) }

    val incomeCats = remember(customCategories) { LedgerConstants.incomeCategoriesWithCustom(customCategories) }
    val spendCats = remember(customCategories) {
        (LedgerConstants.jointCategoriesWithCustom(customCategories) + listOf("고정지출")).distinct()
    }
    val allCats = spendCats
    val changedRuleField = initial != null && !locked &&
        (merchant.trim() != initial.merchant.trim() || category != initial.category || txType != initial.txType || budgetType != initial.budgetType) &&
        initial.merchant.trim().length >= 2

    SafeModalDialog(onDismissRequest = onDismiss) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (locked) "거래 내역 (조회 전용)" else if (isEdit) "거래 내역 수정" else "수동 거래 입력",
                        fontSize = 17.sp, fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = onDismiss) { Text("✕", fontSize = 18.sp, color = AppColors.Sub) }
                }
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {

                if (locked) {
                    Box(
                        modifier = Modifier.fillMaxWidth().background(AppColors.AmberSoft, RoundedCornerShape(12.dp)).padding(10.dp)
                    ) {
                        Text("🔒 상대방 개인 용돈 내역은 조회만 가능합니다", color = Color(0xFF92400E), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                val onTypeChange: (String) -> Unit = { next ->
                    txType = next
                    when (next) {
                        "지출" -> {
                            if (category in incomeCats || category in listOf("저축·투자", "이체")) {
                                category = "장보기·생필품"
                            }
                            linkedSavingsId = ""
                            if (!isEdit && method == defaultBank && defaultSpend != defaultBank) method = defaultSpend
                        }
                        "수입" -> {
                            budgetType = "공동"
                            if (category !in incomeCats) category = "급여"
                            linkedFixedId = ""
                            linkedSavingsId = ""
                            if (!isEdit && method == "현금") method = defaultBank
                        }
                        "저축" -> {
                            budgetType = "공동"
                            category = "저축·투자"
                            linkedFixedId = ""
                            if (!isEdit && method == "현금") method = defaultBank
                        }
                        "이체" -> {
                            budgetType = "공동"
                            category = "이체"
                            linkedFixedId = ""
                            linkedSavingsId = ""
                            if (!isEdit && method == "현금") method = defaultBank
                        }
                    }
                }

                if (txType == "지출") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DropdownField("거래구분", txType, LedgerConstants.TX_TYPES, enabled = !locked, modifier = Modifier.weight(1f), onSelect = onTypeChange)
                        DropdownField(
                            "예산구분",
                            LedgerConstants.displayBudget(budgetType),
                            if (locked) listOf(LedgerConstants.displayBudget(budgetType)) else listOf("공동", LedgerConstants.displayBudget(myAllow)),
                            enabled = !locked, modifier = Modifier.weight(1f)
                        ) {
                            budgetType = LedgerConstants.rawBudgetFromDisplay(it)
                        }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DropdownField("거래구분", txType, LedgerConstants.TX_TYPES, enabled = !locked, modifier = Modifier.weight(1f), onSelect = onTypeChange)
                        if (txType == "수입") {
                            DropdownField(
                                "수입 항목",
                                if (category in incomeCats) category else "급여",
                                incomeCats,
                                enabled = !locked,
                                modifier = Modifier.weight(1f),
                                optionIcon = { LedgerConstants.categoryIcon(it, customCategories) },
                                onAddNew = { showAddCat = true },
                                addNewLabel = "+ 수입 항목 직접 추가"
                            ) { category = it }
                        }
                    }
                }

                DatePickerField(label = "날짜", value = dateStr, enabled = !locked) {
                    dateStr = it
                    errorMsg = ""
                }

                // Type-specific quick presets
                if (!locked) {
                    when (txType) {
                        "수입" -> LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(listOf("희찬 급여", "지혜 급여", "상여금")) { preset ->
                                FilterChip(
                                    selected = merchant == preset,
                                    onClick = {
                                        merchant = preset
                                        category = if (preset == "상여금") "상여·보너스" else "급여"
                                    },
                                    label = { Text(preset, fontSize = 12.sp) }
                                )
                            }
                        }
                        "저축" -> if (savingsAccounts.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(savingsAccounts) { sa ->
                                    FilterChip(
                                        selected = linkedSavingsId == sa.id || merchant == sa.name,
                                        onClick = {
                                            merchant = sa.name
                                            linkedSavingsId = sa.id
                                        },
                                        label = { Text(sa.name, fontSize = 12.sp) }
                                    )
                                }
                            }
                        }
                        "이체" -> LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(listOf("내 계좌 이동", "카드대금 납부", "생활비 이체")) { preset ->
                                FilterChip(
                                    selected = merchant == preset,
                                    onClick = { merchant = preset },
                                    label = { Text(preset, fontSize = 12.sp) }
                                )
                            }
                        }
                    }
                }

                val merchantLabel = when (txType) {
                    "수입" -> "수입 내용 (예: 희찬 급여)"
                    "저축" -> "저축 내용 (예: 중개형 ISA)"
                    "이체" -> "이체 내용"
                    else -> "가맹점 / 내용"
                }
                val methodLabel = when (txType) {
                    "수입" -> "입금 계좌"
                    "저축", "이체" -> "출금 계좌"
                    else -> "결제수단"
                }

                OutlinedTextField(
                    value = merchant, onValueChange = { merchant = it },
                    enabled = !locked,
                    label = { Text(merchantLabel) },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = amountStr, onValueChange = { amountStr = it; errorMsg = "" },
                        enabled = !locked,
                        label = { Text("금액 (원)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true, modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = method, onValueChange = { method = it },
                        enabled = !locked,
                        label = { Text(methodLabel) },
                        singleLine = true, modifier = Modifier.weight(1f)
                    )
                }
                if (!locked) AmountPreviewHint(amountStr)

                // Quick payment method / bank chips filtered by txType
                val methodChips = if (txType == "지출") spendNames else bankNames.ifEmpty { spendNames }
                if (!locked && methodChips.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(methodChips.take(10)) { mName ->
                            FilterChip(
                                selected = method == mName,
                                onClick = { method = mName },
                                label = { Text(mName, fontSize = 11.5.sp) }
                            )
                        }
                    }
                }

                if (txType == "지출") {
                    DropdownField(
                        "카테고리",
                        category,
                        if (isEdit) allCats else spendCats,
                        enabled = !locked,
                        optionIcon = { LedgerConstants.categoryIcon(it, customCategories) },
                        onAddNew = { showAddCat = true },
                        addNewLabel = "+ 새 카테고리 추가"
                    ) { category = it }
                }

                // Show 확인여부 only when editing an existing transaction (manual new entries are always 완료)
                if (isEdit && !locked) {
                    DropdownField("확인여부", confirmStatus, listOf("완료", "미확인"), enabled = !locked) {
                        confirmStatus = it
                    }
                }

                if (txType == "저축" && !locked) {
                    val savLabel = savingsAccounts.firstOrNull { it.id == linkedSavingsId }?.let { "${it.name} (${it.owner})" } ?: "연결 안 함 (단순 저축 기록)"
                    val savOptions = listOf("연결 안 함 (단순 저축 기록)") + savingsAccounts.map { "${it.name} (${it.owner})" }
                    DropdownField(
                        label = "저축 계좌 연결 (평가액·절세한도 자동 반영)",
                        value = savLabel,
                        options = savOptions,
                        enabled = !locked,
                        onAddNew = onAddSavingsAccount,
                        addNewLabel = "+ 새 저축 상품 바로 등록"
                    ) { chosen ->
                        if (chosen == "연결 안 함 (단순 저축 기록)") {
                            linkedSavingsId = ""
                        } else {
                            val match = savingsAccounts.firstOrNull { "${it.name} (${it.owner})" == chosen }
                            linkedSavingsId = match?.id ?: ""
                            if (match != null && merchant.isBlank()) merchant = match.name
                        }
                    }
                }

                val selectableFixed = remember(fixedExpenses) {
                    fixedExpenses.filter { !Regex("^\\[(수입|이체)\\]").containsMatchIn(it.name) }
                }
                if (txType == "지출" && selectableFixed.isNotEmpty() && !locked) {
                    val labelCounts = selectableFixed.groupingBy { "${it.name} (${Fmt.short(it.amount)})" }.eachCount()
                    val labelPairs = selectableFixed.map { f ->
                        val base = "${f.name} (${Fmt.short(f.amount)})"
                        val lbl = if ((labelCounts[base] ?: 0) > 1) "$base · ${LedgerConstants.displayRole(f.owner)}" else base
                        lbl to f
                    }
                    val linkedLabel = labelPairs.firstOrNull { it.second.id == linkedFixedId }?.first ?: "연결 안 함 (일반 생활비)"
                    val options = listOf("연결 안 함 (일반 생활비)") + labelPairs.map { it.first }
                    DropdownField("고정지출 연결 (중복 차감 방지)", linkedLabel, options, enabled = !locked) { chosen ->
                        if (chosen == "연결 안 함 (일반 생활비)") {
                            linkedFixedId = ""
                        } else {
                            val match = labelPairs.firstOrNull { it.first == chosen }?.second
                            linkedFixedId = match?.id ?: ""
                            if (match != null) {
                                category = LedgerConstants.inferFixedCategory(match.name, match.matchKeywords)
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = memo, onValueChange = { memo = it },
                    enabled = !locked,
                    label = { Text("메모") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )

                if (changedRuleField && initial != null) {
                    val learnLabel = when (txType) {
                        "이체" -> "앞으로 '${initial.merchant}' → 자동 이체로 분류"
                        "저축" -> "앞으로 '${initial.merchant}' → 자동 저축으로 분류"
                        "수입" -> "앞으로 '${initial.merchant}' → 수입($category) 자동 분류"
                        else -> "앞으로 '${initial.merchant}' → '${merchant.trim().ifBlank { initial.merchant }}' ($category) 자동 정리"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(AppColors.BlueSoft)
                            .clickable { rememberAlias = !rememberAlias }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = rememberAlias,
                            onCheckedChange = { rememberAlias = it },
                            colors = CheckboxDefaults.colors(checkedColor = AppColors.Blue)
                        )
                        Text(
                            learnLabel,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppColors.Blue,
                            maxLines = 2
                        )
                    }
                }

                if (errorMsg.isNotEmpty()) {
                    Text(errorMsg, color = AppColors.Red, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(4.dp))
                } // end scrollable form body

                if (!locked) {
                    HorizontalDivider(color = Color(0xFFF2F4F6))
                    Spacer(Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isEdit) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = {
                                    excludeKwInput = initial?.merchant?.trim().orEmpty().ifEmpty { initial?.paymentMethod.orEmpty() }
                                    showExcludeDialog = true
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                            ) { Text("🚫 이 알림 제외", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                            OutlinedButton(
                                onClick = {
                                    if (linkedFixedId.isNotBlank()) return@OutlinedButton
                                    val amt = parseWonInput(amountStr) ?: 0L
                                    if (amt == 0L) {
                                        errorMsg = "금액을 먼저 입력해 주세요."
                                        return@OutlinedButton
                                    }
                                    onRegisterRecurring(
                                        merchant.ifBlank { "정기 거래" },
                                        txType,
                                        budgetType,
                                        kotlin.math.abs(amt),
                                        method.ifBlank { "계좌" },
                                        category,
                                        dateStr.trim(),
                                        memo,
                                        initial?.merchant.orEmpty()
                                    )
                                },
                                enabled = linkedFixedId.isBlank(),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                            ) { Text(if (linkedFixedId.isNotBlank()) "✅ 정기 연결됨" else "🔄 정기 거래", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isEdit) {
                            OutlinedButton(
                                onClick = { showDeleteConfirm = true },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.Red),
                                shape = RoundedCornerShape(12.dp)
                            ) { Text("삭제", fontWeight = FontWeight.Bold) }
                        }
                        Button(
                            onClick = {
                                val cleanDate = dateStr.trim()
                                if (!Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(cleanDate)) {
                                    errorMsg = "날짜는 YYYY-MM-DD 형식으로 입력해 주세요."
                                    return@Button
                                }
                                val amt = parseWonInput(amountStr)
                                if (amt == null || amt == 0L) {
                                    errorMsg = "금액을 숫자로 입력해 주세요 (0원 제외)."
                                    return@Button
                                }
                                val map = mutableMapOf<String, Any?>(
                                    "tx_type" to txType,
                                    "budget_type" to budgetType,
                                    "merchant" to merchant.ifBlank { "수기입력" },
                                    "amount" to amt,
                                    "payment_method" to method.ifBlank { "현금" },
                                    "category" to category,
                                    "confirm_status" to confirmStatus,
                                    "memo" to memo,
                                    "date_str" to cleanDate,
                                    "linked_fixed_id" to if (linkedFixedId.isBlank()) null else linkedFixedId,
                                    "linked_savings_id" to if (linkedSavingsId.isBlank()) null else linkedSavingsId,
                                    "learn_alias" to (changedRuleField && rememberAlias),
                                    "orig_merchant" to (initial?.merchant ?: "")
                                )
                                onSave(isEdit, map, amt)
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue),
                            shape = RoundedCornerShape(12.dp)
                        ) { Text("저장하기", fontWeight = FontWeight.Bold) }
                    }
                    } // end sticky footer column
                }
            }
        }

    if (showAddCat) {
        AddCustomCategoryDialog(
            initialType = if (txType == "수입") "수입" else "지출",
            onDismiss = { showAddCat = false },
            onAdd = { ct, cn, ci ->
                showAddCat = false
                onAddCustomCategory(ct, cn, ci)
                category = cn
            }
        )
    }

    if (showDeleteConfirm && initial != null) {
        ConfirmDeleteDialog(
            title = "거래 내역을 삭제할까요?",
            message = "'${initial.merchant}' (${Fmt.won(kotlin.math.abs(initial.amount))}) 내역이 삭제됩니다.",
            onDismiss = { showDeleteConfirm = false },
            onConfirm = {
                showDeleteConfirm = false
                onDelete(initial.id)
            }
        )
    }

    if (showExcludeDialog && initial != null) {
        AlertDialog(
            onDismissRequest = { showExcludeDialog = false },
            title = { Text("제외 키워드 등록 + 내역 삭제", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "부모님 카드처럼 앞으로 받지 않을 단어만 남겨주세요. '옥션' 같은 일반 가맹점을 그대로 넣으면 본인 결제까지 차단됩니다.",
                        fontSize = 12.sp, lineHeight = 16.5.sp, color = AppColors.Sub
                    )
                    OutlinedTextField(
                        value = excludeKwInput,
                        onValueChange = { excludeKwInput = it },
                        label = { Text("제외 키워드 (예: 모임통장, KB국민카드1234)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val kw = excludeKwInput.trim()
                        if (kw.isNotEmpty()) {
                            showExcludeDialog = false
                            onExcludeKeyword(initial, kw)
                        }
                    },
                    enabled = excludeKwInput.trim().isNotEmpty()
                ) { Text("등록 후 삭제", color = if (excludeKwInput.trim().isNotEmpty()) AppColors.Red else AppColors.Muted, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showExcludeDialog = false }) { Text("취소") }
            }
        )
    }
}

@Composable
fun SavingsEditDialog(
    initial: SavingsAccount?,
    activeRole: String,
    hasHoldings: Boolean = false,
    computedTotalValue: Long = 0L,
    onAnalyzeScreenshot: (suspend (base64: String, mimeType: String) -> ScreenshotParseResult)? = null,
    onDismiss: () -> Unit,
    onSave: (SavingsAccount, Boolean) -> Unit,
    onSaveWithHoldings: ((SavingsAccount, List<ExtractedHoldingDraft>) -> Unit)? = null,
    onSaveAndAddHolding: ((SavingsAccount) -> Unit)? = null,
    onDelete: (String) -> Unit
) {
    val isEdit = initial != null
    val otherRole = LedgerConstants.otherRole(activeRole)
    val locked = isEdit && initial!!.owner == otherRole
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()

    val initType = initial?.accountType ?: "중개형ISA"
    val initCat = LedgerConstants.accountCategory(initType)
    val initDefaults = LedgerConstants.defaultReturnAndTax(initType)

    val curYrKst = remember { java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul")).year }
    var cat by remember { mutableStateOf(initCat) }
    var accountType by remember { mutableStateOf(initType) }
    var owner by remember { mutableStateOf(initial?.owner ?: activeRole) }
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var curVal by remember { mutableStateOf(if (hasHoldings) computedTotalValue.toString() else if (isEdit) initial!!.currentValue.toString() else "") }
    var priorDeposit by remember {
        mutableStateOf(
            if (isEdit && initial!!.priorDepositYear == curYrKst && initial.priorYearDeposit > 0L) initial.priorYearDeposit.toString() else ""
        )
    }
    var openYearStr by remember { mutableStateOf(if (isEdit && (initial!!.openYear ?: 0) > 2000) initial.openYear.toString() else "") }
    var priorTotalStr by remember {
        mutableStateOf(
            if (isEdit && initial!!.accountType == "중개형ISA") {
                val rolled = initial.priorTotalDeposit + if (initial.priorDepositYear < curYrKst) initial.priorYearDeposit else 0L
                rolled.takeIf { it > 0L }?.toString() ?: ""
            } else if (isEdit && initial!!.priorTotalDeposit > 0L) {
                initial.priorTotalDeposit.toString()
            } else ""
        )
    }
    var cashBal by remember { mutableStateOf(if (isEdit && initial!!.cashBalance > 0L) initial.cashBalance.toString() else "") }
    var cashBalUsd by remember { mutableStateOf(if (isEdit && initial!!.cashBalanceUsd > 0.0) initial.cashBalanceUsd.toString() else "") }
    var brokerage by remember { mutableStateOf(initial?.brokerage ?: "") }
    var accountMask by remember { mutableStateOf(initial?.accountMask ?: "") }
    var monthly by remember { mutableStateOf(initial?.monthlyDeposit?.takeIf { it > 0L }?.toString() ?: "") }
    var rate by remember { mutableStateOf((initial?.expectedReturn ?: initDefaults.first).toString()) }
    var tax by remember { mutableStateOf((initial?.taxRate ?: initDefaults.second).toString()) }
    var matDate by remember { mutableStateOf(initial?.maturityDate ?: "") }
    var showAdvanced by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var ssLoading by remember { mutableStateOf(false) }
    var ssStatusMsg by remember { mutableStateOf("") }
    var ssError by remember { mutableStateOf(false) }
    var ssDrafts by remember { mutableStateOf<List<ExtractedHoldingDraft>>(emptyList()) }

    val ssPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null || onAnalyzeScreenshot == null) return@rememberLauncherForActivityResult
        ssLoading = true; ssStatusMsg = "캡처 분석 중…"; ssError = false
        scope.launch {
            val b64 = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { st ->
                        val bmp = android.graphics.BitmapFactory.decodeStream(st) ?: return@use null
                        val maxDim = 1600f
                        val sc = minOf(1f, maxDim / maxOf(bmp.width, bmp.height).toFloat())
                        val scaled = if (sc < 1f) android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * sc).toInt(), (bmp.height * sc).toInt(), true) else bmp
                        val out = java.io.ByteArrayOutputStream()
                        scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
                        android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
                    }
                }.getOrNull()
            }
            if (b64.isNullOrBlank()) {
                ssLoading = false; ssError = true; ssStatusMsg = "이미지를 읽지 못했습니다."
                return@launch
            }
            val res = runCatching { onAnalyzeScreenshot(b64, "image/jpeg") }
                .getOrElse { ScreenshotParseResult(ok = false, error = it.message ?: "분석 실패") }
            ssLoading = false
            if (!res.ok) {
                ssError = true; ssStatusMsg = res.error
            } else {
                ssError = false
                val detType = res.accountType
                cat = LedgerConstants.accountCategory(detType)
                accountType = detType
                val (r, t) = LedgerConstants.defaultReturnAndTax(detType)
                rate = r.toString(); tax = t.toString()
                if (res.brokerage.isNotBlank()) brokerage = res.brokerage
                if (res.accountMask.isNotBlank()) accountMask = res.accountMask
                if (res.cashBalanceKrw > 0L) cashBal = res.cashBalanceKrw.toString()
                if (res.cashBalanceUsd > 0.0) cashBalUsd = res.cashBalanceUsd.toString()
                if (res.totalValueKrw > 0L) curVal = res.totalValueKrw.toString()
                val roleDisp = LedgerConstants.displayRole(owner)
                if (name.isBlank()) {
                    name = res.accountName.ifBlank {
                        if (res.brokerage.isNotBlank()) "$roleDisp ${res.brokerage.replace("증권", "")} ${LedgerConstants.displayAccountType(detType).replace("일반주식·ETF", "주식")}".trim()
                        else ""
                    }
                }
                ssDrafts = res.holdings
                ssStatusMsg = "자동 입력 완료! (${LedgerConstants.displayAccountType(detType)} · 종목 ${res.holdings.size}건)"
            }
        }
    }

    val isInvest = cat != "savings"
    val isTax = cat == "tax"
    val typeChoices = when (cat) {
        "savings" -> LedgerConstants.SAVINGS_ONLY_TYPES
        "tax" -> LedgerConstants.TAX_ADV_TYPES
        else -> LedgerConstants.INVEST_ONLY_TYPES
    }
    val parsedCur = if (hasHoldings && isEdit) initial!!.currentValue else (parseWonInput(curVal) ?: 0L)
    val diffVal = if (isEdit && !hasHoldings) parsedCur - initial!!.currentValue else 0L

    fun buildAccount(): SavingsAccount {
        val (defR, defT) = LedgerConstants.defaultReturnAndTax(accountType)
        return SavingsAccount(
            id = initial?.id ?: "",
            accountType = accountType,
            owner = owner,
            name = name.trim().ifBlank { "${LedgerConstants.displayAccountType(accountType)} 계좌" },
            monthlyDeposit = parseWonInput(monthly) ?: 0L,
            expectedReturn = parseDoubleInput(rate) ?: defR,
            taxRate = parseDoubleInput(tax) ?: defT,
            maturityDate = if (!isInvest || accountType == "중개형ISA") matDate.trim() else "",
            currentValue = parsedCur,
            priorYearDeposit = if (isTax) (parseWonInput(priorDeposit) ?: 0L) else 0L,
            priorDepositYear = curYrKst,
            cashBalance = if (isInvest) (parseWonInput(cashBal) ?: 0L) else 0L,
            cashBalanceUsd = if (isInvest) (cashBalUsd.replace(",", "").toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0) else 0.0,
            brokerage = if (isInvest) brokerage.trim() else "",
            accountMask = if (isInvest) accountMask.trim() else "",
            openYear = if (accountType == "중개형ISA") openYearStr.toIntOrNull()?.takeIf { it in 2016..2035 } else null,
            priorTotalDeposit = if (accountType == "중개형ISA") (parseWonInput(priorTotalStr) ?: 0L) else 0L
        )
    }

    SafeModalDialog(onDismissRequest = onDismiss) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(if (locked) "계좌 (조회 전용)" else if (isEdit) "계좌 수정" else "새 계좌 추가", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onDismiss) { Text("✕", fontSize = 18.sp, color = AppColors.Sub) }
                }
                Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (locked) {
                    Box(modifier = Modifier.fillMaxWidth().background(AppColors.AmberSoft, RoundedCornerShape(12.dp)).padding(10.dp)) {
                        Text("🔒 상대방 명의 계좌는 조회만 가능합니다", color = Color(0xFF92400E), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (!isEdit && !locked && onAnalyzeScreenshot != null) {
                    Button(
                        onClick = { ssPicker.launch("image/*") },
                        enabled = !ssLoading,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEEF2FF), contentColor = Color(0xFF4338CA)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (ssLoading) "캡처 분석 중…" else "📸 캡처 올려서 계좌 + 종목 한 번에 채우기", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    }
                    if (ssStatusMsg.isNotEmpty()) {
                        Surface(
                            color = if (ssError) AppColors.RedSoft else AppColors.GreenSoft,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(ssStatusMsg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (ssError) AppColors.Red else Color(0xFF065F46))
                                ssDrafts.take(6).forEachIndexed { idx, d ->
                                    val badKr = d.market == "KR" && !LedgerConstants.isValidKrTicker(d.ticker)
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = d.checked, onCheckedChange = { c -> ssDrafts = ssDrafts.toMutableList().also { it[idx] = d.copy(checked = c) } })
                                        Text(
                                            if (badKr) "⚠ ${d.name} (6자리 KRX 코드 미확인)"
                                            else "${d.name} (${d.quantity}주)",
                                            fontSize = 11.5.sp,
                                            color = if (badKr && d.checked) AppColors.Red else AppColors.Text
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Surface(color = AppColors.Bg, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.padding(4.dp)) {
                        listOf("savings" to "저축", "tax" to "연금·절세", "invest" to "일반 투자").forEach { (k, lbl) ->
                            val sel = cat == k
                            Box(
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(if (sel) Color.White else Color.Transparent)
                                    .clickable(enabled = !locked) {
                                        cat = k
                                        val nextChoices = when (k) {
                                            "savings" -> LedgerConstants.SAVINGS_ONLY_TYPES
                                            "tax" -> LedgerConstants.TAX_ADV_TYPES
                                            else -> LedgerConstants.INVEST_ONLY_TYPES
                                        }
                                        if (accountType !in nextChoices) {
                                            accountType = nextChoices.first()
                                            if (!isEdit) { val (r, t) = LedgerConstants.defaultReturnAndTax(accountType); rate = r.toString(); tax = t.toString() }
                                        }
                                    }.padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(lbl, fontSize = 12.5.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium, color = if (sel) AppColors.Blue else AppColors.Sub)
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DropdownField(
                        "세부 유형", LedgerConstants.displayAccountType(accountType),
                        typeChoices.map { LedgerConstants.displayAccountType(it) },
                        enabled = !locked, modifier = Modifier.weight(1f)
                    ) { chosenDisp ->
                        val raw = typeChoices.firstOrNull { LedgerConstants.displayAccountType(it) == chosenDisp } ?: typeChoices.first()
                        accountType = raw
                        if (!isEdit) { val (r, t) = LedgerConstants.defaultReturnAndTax(raw); rate = r.toString(); tax = t.toString() }
                    }
                    DropdownField(
                        "소유자", LedgerConstants.displayOwner(owner),
                        if (locked) listOf(LedgerConstants.displayOwner(owner)) else listOf(LedgerConstants.displayRole(activeRole), "공용"),
                        enabled = !locked, modifier = Modifier.weight(1f)
                    ) { owner = LedgerConstants.rawRoleFromDisplay(it) }
                }
                OutlinedTextField(value = name, onValueChange = { name = it }, enabled = !locked, label = { Text(if (isInvest) "계좌명 (예: 희찬 ISA, 메리츠 해외주식)" else "계좌 · 상품명 (예: 비상금 파킹)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = if (hasHoldings) computedTotalValue.toString() else curVal,
                    onValueChange = { curVal = it },
                    enabled = !locked && !hasHoldings,
                    label = { Text(if (hasHoldings) "총 평가액 (종목 + 예수금 자동 합산)" else "현재 잔액 · 평가액 (원)") },
                    placeholder = { Text("0") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                if (!locked && !hasHoldings) AmountPreviewHint(curVal)
                if (isInvest) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DropdownField("증권사", brokerage.ifBlank { "선택 안 함" }, listOf("선택 안 함") + LedgerConstants.BROKERAGE_LIST, enabled = !locked, modifier = Modifier.weight(1f)) { brokerage = if (it == "선택 안 함") "" else it }
                        OutlinedTextField(value = accountMask, onValueChange = { accountMask = it }, enabled = !locked, label = { Text("계좌 일부(예:3027)") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = cashBal, onValueChange = { cashBal = it }, enabled = !locked, label = { Text("원화 예수금 (KRW)") }, placeholder = { Text("0") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = cashBalUsd, onValueChange = { cashBalUsd = it }, enabled = !locked, label = { Text("달러 예수금 (USD $)") }, placeholder = { Text("0.00") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                    }
                    if (!locked && cashBal.isNotBlank()) AmountPreviewHint(cashBal)
                }
                if (isTax) {
                    OutlinedTextField(value = priorDeposit, onValueChange = { priorDeposit = it }, enabled = !locked, label = { Text("${curYrKst}년 기납입액 (앱 도입 전, 선택)") }, placeholder = { Text("올해 이미 넣은 금액") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (!locked && priorDeposit.isNotBlank()) AmountPreviewHint(priorDeposit)
                    if (accountType == "중개형ISA") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = openYearStr, onValueChange = { openYearStr = it }, enabled = !locked, label = { Text("ISA 개설 연도") }, placeholder = { Text("예: 2024") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                            OutlinedTextField(value = priorTotalStr, onValueChange = { priorTotalStr = it }, enabled = !locked, label = { Text("전년도 누적 납입") }, placeholder = { Text("올해 전 원금") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                        }
                    }
                }
                if (!isInvest) {
                    val isTaxFree = (parseDoubleInput(tax) ?: 15.4) == 0.0
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = rate, onValueChange = { rate = it }, enabled = !locked, label = { Text("적용 금리 (%)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                        Surface(
                            color = if (isTaxFree) AppColors.GreenSoft else AppColors.Bg,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = !locked) { tax = if (isTaxFree) "15.4" else "0.0" }
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)) {
                                Text(if (isTaxFree) "✓ 비과세" else "비과세 (0%)", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = if (isTaxFree) AppColors.Green else AppColors.Sub)
                            }
                        }
                    }
                }
                if (isEdit && !locked && diffVal != 0L) {
                    Surface(color = if (diffVal > 0L) AppColors.GreenSoft else AppColors.RedSoft, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Text("이전 잔액 대비 ${if (diffVal > 0L) "+" else ""}${Fmt.won(diffVal)}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (diffVal > 0L) AppColors.Green else AppColors.Red, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(AppColors.Bg).clickable { showAdvanced = !showAdvanced }.padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("선택 설정 (월납입액 · 만기일 · 수익률)", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = AppColors.Sub)
                    Text(if (showAdvanced) "접기 ▲" else "펼치기 ▼", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue)
                }
                if (showAdvanced) {
                    OutlinedTextField(value = monthly, onValueChange = { monthly = it }, enabled = !locked, label = { Text("월 고정 납입액 (비우면 자유납입)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (isInvest) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = rate, onValueChange = { rate = it }, enabled = !locked, label = { Text("기대수익률 (%)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                            OutlinedTextField(value = tax, onValueChange = { tax = it }, enabled = !locked, label = { Text("세율 (%)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                        }
                    }
                    if (!isInvest || accountType == "중개형ISA") {
                        DatePickerField("만기일 (선택)", matDate, enabled = !locked, allowClear = true, placeholder = "만기일 선택") { matDate = it }
                    }
                }
                Spacer(Modifier.height(4.dp))
                } // end scrollable savings body
                if (!locked) {
                    HorizontalDivider(color = Color(0xFFF2F4F6))
                    Spacer(Modifier.height(10.dp))
                    val checkedDrafts = ssDrafts.filter { it.checked }
                    val hasBadCheckedKr = checkedDrafts.any { it.market == "KR" && !LedgerConstants.isValidKrTicker(it.ticker) }
                    if (!isEdit && checkedDrafts.isNotEmpty() && onSaveWithHoldings != null) {
                        if (hasBadCheckedKr) {
                            Text(
                                "코드 미확인 국내 종목이 체크되어 있습니다. 체크를 해제하고 계좌 저장 후 종목 검색으로 추가해 주세요.",
                                fontSize = 11.5.sp,
                                color = AppColors.Red
                            )
                        }
                        Button(
                            onClick = { onSaveWithHoldings(buildAccount(), checkedDrafts) },
                            enabled = !hasBadCheckedKr,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue),
                            shape = RoundedCornerShape(12.dp)
                        ) { Text("계좌 + 종목 ${checkedDrafts.size}건 저장", fontWeight = FontWeight.Bold) }
                    } else if (!isEdit && isInvest && onSaveAndAddHolding != null) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onSaveAndAddHolding(buildAccount()) }, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                                Text("저장 후 종목 추가", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppColors.Blue)
                            }
                            Button(onClick = { onSave(buildAccount(), true) }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue), shape = RoundedCornerShape(12.dp)) {
                                Text("저장", fontWeight = FontWeight.Bold)
                            }
                        }
                    } else {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (isEdit) {
                                OutlinedButton(onClick = { showDeleteConfirm = true }, colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.Red), shape = RoundedCornerShape(12.dp)) { Text("삭제", fontWeight = FontWeight.Bold) }
                            }
                            Button(onClick = { onSave(buildAccount(), !isEdit) }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue), shape = RoundedCornerShape(12.dp)) {
                                Text(if (isEdit) "수정 저장" else "계좌 추가하기", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

    if (showDeleteConfirm && initial != null) {
        ConfirmDeleteDialog(
            title = "저축 계좌를 삭제할까요?",
            message = "'${initial.name}' 계좌 정보가 삭제됩니다.",
            onDismiss = { showDeleteConfirm = false },
            onConfirm = { showDeleteConfirm = false; onDelete(initial.id) }
        )
    }
}

@Composable
fun MonthlySavingGoalDialog(
    month: String,
    currentGoal: Long,
    onDismiss: () -> Unit,
    onSave: (Long) -> Unit
) {
    var input by remember { mutableStateOf(if (currentGoal > 0L) currentGoal.toString() else "") }
    val mm = month.substringAfter("-").toIntOrNull() ?: 12

    SafeModalDialog(onDismissRequest = onDismiss, horizontalPadding = 24.dp, verticalPadding = 24.dp) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${mm}월 저축 목표 설정", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onDismiss) { Text("✕", fontSize = 17.sp, color = AppColors.Sub) }
                }
                Text(
                    "계좌별 월납입액 대신 이번 달 부부 전체로 모으고 싶은 금액 하나만 적어두시면 진행률 바가 표시됩니다. (비우면 저축률만 표시)",
                    fontSize = 12.5.sp,
                    color = AppColors.Sub,
                    lineHeight = 18.sp
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("이번 달 총 저축 목표액 (원)") },
                    placeholder = { Text("예: 1500000 (0 또는 비움 = 해제)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (currentGoal > 0L) {
                        OutlinedButton(
                            onClick = { onSave(0L) },
                            shape = RoundedCornerShape(12.dp)
                        ) { Text("목표 해제", fontWeight = FontWeight.Medium) }
                    }
                    Button(
                        onClick = { onSave((parseWonInput(input) ?: 0L).coerceAtLeast(0L)) },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue),
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("저장하기", fontWeight = FontWeight.Bold) }
                }
            }
        }
}

@Composable
fun ExcludedKeywordsDialog(
    keywords: List<ExcludedKeyword>,
    onDismiss: () -> Unit,
    onAdd: (String, String) -> Unit,
    onDelete: (String) -> Unit
) {
    var kwInput by remember { mutableStateOf("") }
    var noteInput by remember { mutableStateOf("") }

    SafeModalDialog(onDismissRequest = onDismiss) {
            Column(
                modifier = Modifier.padding(20.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("🚫 알림 수집 제외 규칙", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                    TextButton(onClick = onDismiss) { Text("✕", fontSize = 18.sp, color = AppColors.Sub) }
                }
                Text(
                    "여기에 등록된 단어나 계좌 뒷자리(예: 모임통장, 3163, 세이프박스)가 포함된 알림은 가계부에 자동 수집되지 않습니다.",
                    fontSize = 12.sp, color = AppColors.Sub
                )
                OutlinedTextField(
                    value = kwInput, onValueChange = { kwInput = it },
                    label = { Text("제외 키워드 / 계좌 뒷자리") },
                    placeholder = { Text("예: 모임통장 또는 3163") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = noteInput, onValueChange = { noteInput = it },
                        label = { Text("메모 (선택)") },
                        singleLine = true, modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            if (kwInput.isNotBlank()) {
                                onAdd(kwInput.trim(), noteInput.trim())
                                kwInput = ""
                                noteInput = ""
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(52.dp)
                    ) { Text("추가", fontWeight = FontWeight.Bold) }
                }
                HorizontalDivider(color = AppColors.Border)
                if (keywords.isEmpty()) {
                    Text("등록된 제외 규칙이 없습니다.", fontSize = 12.5.sp, color = AppColors.Muted)
                } else {
                    keywords.forEach { ek ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(ek.keyword, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                if (ek.note.isNotEmpty()) Text(ek.note, fontSize = 11.5.sp, color = AppColors.Muted)
                            }
                            TextButton(onClick = { onDelete(ek.keyword) }) {
                                Text("삭제", color = AppColors.Red, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
}

@Composable
fun MonthlyBudgetDialog(
    month: String,
    currentBudgets: List<MonthlyBudget>,
    customCategories: List<CustomCategory> = emptyList(),
    onDismiss: () -> Unit,
    onCopyPrevMonth: ((Map<String, Long>) -> Unit) -> Unit = {},
    onSave: (List<Triple<String, String, Long>>) -> Unit
) {
    val jointCats = remember(customCategories) { LedgerConstants.jointCategoriesWithCustom(customCategories) }
    val rows = remember(month, jointCats) {
        jointCats.map { "공동" to it } +
            listOf("남편용돈" to "남편용돈", "아내용돈" to "아내용돈")
    }
    val inputs = remember(month) {
        mutableStateMapOf<String, String>().apply {
            rows.forEach { (bt, cat) ->
                val cur = currentBudgets.firstOrNull { it.budgetType == bt && it.category == cat }?.target ?: 0L
                put("$bt|$cat", cur.toString())
            }
        }
    }
    val jointTotal = jointCats.sumOf { cat ->
        parseWonInput(inputs["공동|$cat"].orEmpty()) ?: 0L
    }
    val mm = month.substringAfter("-").toIntOrNull() ?: 12
    val yyyy = month.substringBefore("-")
    var errorMsg by remember { mutableStateOf("") }

    SafeModalDialog(onDismissRequest = onDismiss, maxHeightFraction = 0.88f) {
            Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("${yyyy}년 ${mm}월 목표 예산", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onDismiss) { Text("✕", fontSize = 18.sp, color = AppColors.Sub) }
                }
                Box(
                    modifier = Modifier.fillMaxWidth().background(AppColors.BlueSoft, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("공동 생활비 목표 합계", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue)
                        Text(Fmt.won(jointTotal), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = AppColors.Blue)
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        onCopyPrevMonth { prevMap ->
                            prevMap.forEach { (k, v) -> inputs[k] = v.toString() }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("📋 전월 목표 예산 한 번에 복사", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue)
                }
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("🏠 공동 생활비 카테고리", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppColors.Sub)
                    jointCats.forEach { cat ->
                        val key = "공동|$cat"
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "${LedgerConstants.categoryIcon(cat, customCategories)} $cat",
                                fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            OutlinedTextField(
                                value = inputs[key].orEmpty(),
                                onValueChange = { inputs[key] = it; errorMsg = "" },
                                singleLine = true,
                                suffix = { Text("원", fontSize = 12.sp, color = AppColors.Sub) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.width(155.dp)
                            )
                        }
                    }
                    HorizontalDivider(color = AppColors.Border, modifier = Modifier.padding(vertical = 6.dp))
                    Text("💳 부부 개인 용돈", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppColors.Sub)
                    listOf("남편용돈" to "희찬 용돈", "아내용돈" to "지혜 용돈").forEach { (cat, label) ->
                        val key = "$cat|$cat"
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(label, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            OutlinedTextField(
                                value = inputs[key].orEmpty(),
                                onValueChange = { inputs[key] = it; errorMsg = "" },
                                singleLine = true,
                                suffix = { Text("원", fontSize = 12.sp, color = AppColors.Sub) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.width(155.dp)
                            )
                        }
                    }
                }
                if (errorMsg.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(errorMsg, color = AppColors.Red, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        val entries = mutableListOf<Triple<String, String, Long>>()
                        for ((bt, cat) in rows) {
                            val v = parseWonInput(inputs["$bt|$cat"].orEmpty())
                            if (v == null || v < 0L) {
                                errorMsg = "'$cat' 목표 금액을 0 이상 숫자로 입력해 주세요."
                                return@Button
                            }
                            entries.add(Triple(bt, cat, v))
                        }
                        onSave(entries)
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("목표 예산 저장하기", fontWeight = FontWeight.Bold) }
            }
        }
}

@Composable
fun FixedExpenseEditDialog(
    initial: FixedExpense?,
    paymentMethods: List<PaymentMethod> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (FixedExpense, Boolean) -> Unit,
    onDelete: (String) -> Unit
) {
    val isEdit = initial != null
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var budgetType by remember { mutableStateOf(initial?.budgetType ?: "공동") }
    var payDayStr by remember { mutableStateOf(if (isEdit) initial!!.payDay.toString() else "0") }
    var amountStr by remember { mutableStateOf(if (isEdit) initial!!.amount.toString() else "") }
    var method by remember { mutableStateOf(initial?.paymentMethod ?: (paymentMethods.firstOrNull()?.name ?: "국민은행")) }
    var matchKeywords by remember { mutableStateOf(initial?.matchKeywords ?: "") }
    var errorMsg by remember { mutableStateOf("") }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    SafeModalDialog(onDismissRequest = onDismiss) {
            Column(
                modifier = Modifier.padding(20.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (isEdit) "고정지출 수정" else "고정지출 추가",
                        fontSize = 17.sp, fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = onDismiss) { Text("✕", fontSize = 18.sp, color = AppColors.Sub) }
                }

                OutlinedTextField(
                    value = name, onValueChange = { name = it; errorMsg = "" },
                    label = { Text("항목명 (예: 아파트 관리비)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )

                DropdownField(
                    "예산구분",
                    LedgerConstants.displayBudget(budgetType),
                    listOf("공동", "희찬 용돈", "지혜 용돈")
                ) { budgetType = LedgerConstants.rawBudgetFromDisplay(it) }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = payDayStr, onValueChange = { payDayStr = it; errorMsg = "" },
                        label = { Text("납부일 (0=변동)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true, modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = amountStr, onValueChange = { amountStr = it; errorMsg = "" },
                        label = { Text("예상 금액 (평균/여유분)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true, modifier = Modifier.weight(1f)
                    )
                }
                AmountPreviewHint(amountStr)

                OutlinedTextField(
                    value = method, onValueChange = { method = it },
                    label = { Text("결제수단") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                if (paymentMethods.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(paymentMethods.map { it.name }.distinct().take(10)) { mName ->
                            FilterChip(
                                selected = method == mName,
                                onClick = { method = mName },
                                label = { Text(mName, fontSize = 11.5.sp) }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = matchKeywords, onValueChange = { matchKeywords = it },
                    label = { Text("자동매칭 키워드 (쉼표 구분)") },
                    placeholder = { Text("예: 관리비, 비바리퍼블리카@5900") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Text("@금액 붙이면 같은 금액만 매칭 (예: @5900)", fontSize = 11.5.sp, color = AppColors.Muted)

                if (errorMsg.isNotEmpty()) {
                    Text(errorMsg, color = AppColors.Red, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isEdit) {
                        OutlinedButton(
                            onClick = { showDeleteConfirm = true },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.Red),
                            shape = RoundedCornerShape(12.dp)
                        ) { Text("삭제", fontWeight = FontWeight.Bold) }
                    }
                    Button(
                        onClick = {
                            val cleanName = name.trim()
                            if (cleanName.isEmpty()) {
                                errorMsg = "항목명을 입력해 주세요."
                                return@Button
                            }
                            val day = if (payDayStr.trim().isEmpty()) 0 else payDayStr.trim().toIntOrNull()
                            if (day == null || day !in 0..31) {
                                errorMsg = "납부일은 0(변동)~31 사이 숫자로 입력해 주세요."
                                return@Button
                            }
                            val amt = parseWonInput(amountStr)
                            if (amt == null || amt < 0L) {
                                errorMsg = "예상 금액을 0 이상 숫자로 입력해 주세요."
                                return@Button
                            }
                            onSave(
                                FixedExpense(
                                    id = initial?.id ?: "",
                                    name = cleanName,
                                    budgetType = budgetType,
                                    payDay = day,
                                    amount = amt,
                                    paymentMethod = method.trim(),
                                    status = initial?.status ?: "미납",
                                    matchKeywords = matchKeywords.trim(),
                                    owner = initial?.owner ?: "남편"
                                ),
                                !isEdit
                            )
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue),
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("저장하기", fontWeight = FontWeight.Bold) }
                }
            }
        }

    if (showDeleteConfirm && initial != null) {
        ConfirmDeleteDialog(
            title = "고정지출을 삭제할까요?",
            message = "'${initial.name}' 항목이 삭제됩니다.",
            onDismiss = { showDeleteConfirm = false },
            onConfirm = {
                showDeleteConfirm = false
                onDelete(initial.id)
            }
        )
    }
}

@Composable
fun SettingsManageDialog(
    paymentMethods: List<PaymentMethod>,
    categoryRules: List<CategoryRule>,
    excludedKeywords: List<ExcludedKeyword>,
    rawNotifLogs: List<RawNotifLog>,
    customCategories: List<CustomCategory> = emptyList(),
    activeRole: String,
    initialTab: String = "cats",
    onDismiss: () -> Unit,
    onAddPaymentMethod: () -> Unit,
    onEditPaymentMethod: (PaymentMethod) -> Unit,
    onAddCategoryRule: () -> Unit,
    onEditCategoryRule: (CategoryRule) -> Unit,
    onAddExcluded: (String, String) -> Unit,
    onDeleteExcluded: (String) -> Unit,
    onAddCustomCategory: (String, String, String) -> Unit = { _, _, _ -> },
    onDeleteCustomCategory: (String) -> Unit = {},
    onCreateTxFromLog: (RawNotifLog) -> Unit = {},
    onCheckUpdate: () -> Unit = {},
    onShowWhatsNew: () -> Unit = {},
    onLogout: () -> Unit
) {
    var tab by remember { mutableStateOf(initialTab) }
    var ruleSearch by remember { mutableStateOf("") }
    var kwInput by remember { mutableStateOf("") }
    var noteInput by remember { mutableStateOf("") }
    var showAddCat by remember { mutableStateOf(false) }

    SafeModalDialog(onDismissRequest = onDismiss, maxHeightFraction = 0.88f) {
            Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("가계부 설정 · 알림 로그", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onDismiss) { Text("✕", fontSize = 18.sp, color = AppColors.Sub) }
                }
                Spacer(Modifier.height(6.dp))
                LazyRow(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFFE9ECEF)).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(listOf("cats" to "카테고리", "pm" to "결제수단", "rules" to "분류규칙", "exclude" to "제외알림", "logs" to "알림로그")) { (id, lbl) ->
                        val active = tab == id
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (active) Color.White else Color.Transparent)
                                .clickable { tab = id }
                                .padding(horizontal = 13.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(lbl, fontSize = 12.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium, color = if (active) AppColors.Text else AppColors.Sub)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))

                Column(
                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when (tab) {
                        "cats" -> {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("내가 추가한 카테고리 (${customCategories.size}개)", fontSize = 12.sp, color = AppColors.Sub, fontWeight = FontWeight.SemiBold)
                                Surface(color = AppColors.BlueSoft, shape = RoundedCornerShape(8.dp), modifier = Modifier.clickable { showAddCat = true }) {
                                    Text("+ 추가", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                                }
                            }
                            if (customCategories.isEmpty()) {
                                Text("추가된 사용자 카테고리가 없습니다. '+ 추가'를 눌러 원하는 지출·수입 항목을 만들어 보세요.", fontSize = 12.5.sp, color = AppColors.Muted, modifier = Modifier.padding(vertical = 8.dp))
                            } else {
                                customCategories.forEachIndexed { idx, cc ->
                                    if (idx > 0) HorizontalDivider(color = Color(0xFFF2F4F6))
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(cc.icon, fontSize = 18.sp)
                                            Column {
                                                Text(cc.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                                Text(cc.txType, fontSize = 11.5.sp, color = AppColors.Muted)
                                            }
                                        }
                                        TextButton(onClick = { onDeleteCustomCategory(cc.id) }) {
                                            Text("삭제", color = AppColors.Red, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(color = AppColors.Border, modifier = Modifier.padding(vertical = 4.dp))
                            Text("기본 지출 카테고리", fontSize = 12.sp, color = AppColors.Sub, fontWeight = FontWeight.SemiBold)
                            Text(LedgerConstants.JOINT_CATEGORIES.joinToString(" · "), fontSize = 12.sp, color = AppColors.Muted)
                            Spacer(Modifier.height(4.dp))
                            Text("기본 수입 카테고리", fontSize = 12.sp, color = AppColors.Sub, fontWeight = FontWeight.SemiBold)
                            Text(LedgerConstants.INCOME_CATEGORIES.joinToString(" · "), fontSize = 12.sp, color = AppColors.Muted)
                        }
                        "pm" -> {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("등록된 결제수단 (${paymentMethods.size}개) · 눌러서 수정", fontSize = 12.sp, color = AppColors.Sub, fontWeight = FontWeight.SemiBold)
                                Surface(color = AppColors.BlueSoft, shape = RoundedCornerShape(8.dp), modifier = Modifier.clickable(onClick = onAddPaymentMethod)) {
                                    Text("+ 추가", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppColors.Blue, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                                }
                            }
                            paymentMethods.forEachIndexed { idx, pm ->
                                if (idx > 0) HorizontalDivider(color = Color(0xFFF2F4F6))
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable { onEditPaymentMethod(pm) }.padding(vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(pm.name, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                        Text("${pm.owner} · 기본 ${pm.defaultBudget} · ${pm.type}", fontSize = 11.5.sp, color = AppColors.Muted)
                                    }
                                    Text("수정 ›", fontSize = 12.sp, color = AppColors.Blue, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        "rules" -> {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("자동분류 규칙 (${categoryRules.size}개)", fontSize = 12.sp, color = AppColors.Sub, fontWeight = FontWeight.SemiBold)
                                Surface(color = AppColors.BlueSoft, shape = RoundedCornerShape(8.dp), modifier = Modifier.clickable(onClick = onAddCategoryRule)) {
                                    Text("+ 추가", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppColors.Blue, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                                }
                            }
                            OutlinedTextField(
                                value = ruleSearch,
                                onValueChange = { ruleSearch = it },
                                placeholder = { Text("키워드·카테고리 검색...", fontSize = 13.sp) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            val kw = ruleSearch.trim().lowercase()
                            val filteredRules = if (kw.isEmpty()) categoryRules else categoryRules.filter {
                                "${it.keyword} ${it.category} ${it.txType} ${it.budgetOverride}".lowercase().contains(kw)
                            }
                            filteredRules.forEachIndexed { idx, cr ->
                                if (idx > 0) HorizontalDivider(color = Color(0xFFF2F4F6))
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable { onEditCategoryRule(cr) }.padding(vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        val titleText = if (cr.displayName.isNotBlank()) "${cr.keyword} → ${cr.displayName}" else cr.keyword
                                        Text(titleText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                        val meta = listOfNotNull(
                                            cr.txType.takeIf { it.isNotBlank() },
                                            cr.category.takeIf { it.isNotBlank() },
                                            cr.budgetOverride.takeIf { it.isNotBlank() }?.let { "예산:$it" }
                                        ).joinToString(" · ")
                                        Text(meta.ifEmpty { "미지정" }, fontSize = 11.5.sp, color = AppColors.Muted)
                                    }
                                    Text("수정 ›", fontSize = 12.sp, color = AppColors.Blue, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        "exclude" -> {
                            Text(
                                "등록된 단어나 계좌 뒷자리(예: 모임통장, 3163, 세이프박스)가 포함된 알림은 가계부에 자동 수집되지 않습니다.",
                                fontSize = 12.sp, color = AppColors.Sub
                            )
                            OutlinedTextField(
                                value = kwInput, onValueChange = { kwInput = it },
                                label = { Text("제외 키워드 / 계좌 뒷자리") },
                                placeholder = { Text("예: 모임통장 또는 3163") },
                                singleLine = true, modifier = Modifier.fillMaxWidth()
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = noteInput, onValueChange = { noteInput = it },
                                    label = { Text("메모 (선택)") },
                                    singleLine = true, modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = {
                                        if (kwInput.isNotBlank()) {
                                            onAddExcluded(kwInput.trim(), noteInput.trim())
                                            kwInput = ""
                                            noteInput = ""
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.height(52.dp)
                                ) { Text("추가", fontWeight = FontWeight.Bold) }
                            }
                            HorizontalDivider(color = AppColors.Border)
                            if (excludedKeywords.isEmpty()) {
                                Text("등록된 제외 규칙이 없습니다.", fontSize = 12.5.sp, color = AppColors.Muted)
                            } else {
                                excludedKeywords.forEach { ek ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(ek.keyword, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                            if (ek.note.isNotEmpty()) Text(ek.note, fontSize = 11.5.sp, color = AppColors.Muted)
                                        }
                                        TextButton(onClick = { onDeleteExcluded(ek.keyword) }) {
                                            Text("삭제", color = AppColors.Red, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                        "logs" -> {
                            Text(
                                "최근 자동 수집된 알림 원문(최대 60건)입니다. 누락된 알림은 '수동 등록'으로 바로 추가할 수 있습니다.",
                                fontSize = 12.sp, color = AppColors.Sub
                            )
                            if (rawNotifLogs.isEmpty()) {
                                Text("아직 수신된 알림 로그가 없습니다.", fontSize = 12.5.sp, color = AppColors.Muted, modifier = Modifier.padding(vertical = 12.dp))
                            } else {
                                rawNotifLogs.forEach { log ->
                                    val badgeBg = when (log.result) {
                                        "고정매칭", "성공" -> AppColors.GreenSoft
                                        "중복" -> AppColors.AmberSoft
                                        else -> AppColors.Bg
                                    }
                                    val badgeFg = when (log.result) {
                                        "고정매칭", "성공" -> AppColors.Green
                                        "중복" -> AppColors.Amber
                                        else -> AppColors.Sub
                                    }
                                    Surface(color = AppColors.Bg, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                                Text("${log.receivedAtLabel} · ${log.role}", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = AppColors.Sub)
                                                Surface(color = badgeBg, shape = RoundedCornerShape(6.dp)) {
                                                    Text(log.result, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = badgeFg, modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp))
                                                }
                                            }
                                            if (log.title.isNotBlank()) Text(log.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            if (log.body.isNotBlank()) Text(log.body, fontSize = 12.sp, color = AppColors.Sub, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            val candidates = remember(log.id) { NotificationParser.extractExcludeCandidates(log.title, log.body) }
                                            if (candidates.isNotEmpty()) {
                                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 2.dp)) {
                                                    items(candidates) { chip ->
                                                        val alreadyAdded = excludedKeywords.any { it.keyword.equals(chip, ignoreCase = true) }
                                                        Surface(
                                                            color = if (alreadyAdded) AppColors.RedSoft else Color.White,
                                                            shape = RoundedCornerShape(8.dp),
                                                            modifier = Modifier.clickable(enabled = !alreadyAdded) {
                                                                onAddExcluded(chip, "알림로그에서 원탭 제외")
                                                            }
                                                        ) {
                                                            Text(
                                                                if (alreadyAdded) "제외됨 $chip" else "🚫 $chip",
                                                                fontSize = 11.sp,
                                                                fontWeight = FontWeight.Medium,
                                                                color = if (alreadyAdded) AppColors.Red else AppColors.Sub,
                                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                                if (log.result != "성공" && log.result != "고정매칭") {
                                                    Text(
                                                        "수동으로 거래 등록 ›",
                                                        fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue,
                                                        modifier = Modifier.padding(top = 2.dp).clickable { onCreateTxFromLog(log) }
                                                    )
                                                }
                                                Text(
                                                    "직접 입력 ›",
                                                    fontSize = 12.sp, fontWeight = FontWeight.Medium, color = AppColors.Sub,
                                                    modifier = Modifier.padding(top = 2.dp).clickable {
                                                        kwInput = candidates.firstOrNull() ?: NotificationParser.stripInvisibleChars(log.title).trim()
                                                        noteInput = "알림로그에서 제외 등록"
                                                        tab = "exclude"
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = AppColors.Border)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("v${BuildConfig.VERSION_NAME} · ${LedgerConstants.displayRole(activeRole)}", fontSize = 12.sp, color = AppColors.Sub, fontWeight = FontWeight.Medium)
                    Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                        TextButton(onClick = onShowWhatsNew, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text("변경 내역", color = AppColors.Sub, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                        TextButton(onClick = onCheckUpdate, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text("업데이트 확인", color = AppColors.Blue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(onClick = onLogout, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text("로그아웃", color = AppColors.Red, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

    if (showAddCat) {
        AddCustomCategoryDialog(
            onDismiss = { showAddCat = false },
            onAdd = { ct, cn, ci ->
                showAddCat = false
                onAddCustomCategory(ct, cn, ci)
            }
        )
    }
}

@Composable
fun PaymentMethodEditDialog(
    initial: PaymentMethod?,
    onDismiss: () -> Unit,
    onSave: (PaymentMethod, Boolean) -> Unit,
    onDelete: (String) -> Unit
) {
    val isEdit = initial != null
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var owner by remember { mutableStateOf(initial?.owner ?: "공용") }
    var defaultBudget by remember { mutableStateOf(initial?.defaultBudget ?: "공동") }
    var methodType by remember { mutableStateOf(initial?.type ?: "신용") }
    var errorMsg by remember { mutableStateOf("") }

    SafeModalDialog(onDismissRequest = onDismiss) {
            Column(
                modifier = Modifier.padding(20.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (isEdit) "결제수단 수정" else "결제수단 추가", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                    TextButton(onClick = onDismiss) { Text("✕", fontSize = 18.sp, color = AppColors.Sub) }
                }
                OutlinedTextField(
                    value = name, onValueChange = { name = it; errorMsg = "" },
                    label = { Text("결제수단 이름 (알림 매칭 키워드)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DropdownField("소유자", LedgerConstants.displayOwner(owner), listOf("공용", "희찬", "지혜"), modifier = Modifier.weight(1f)) { owner = LedgerConstants.rawRoleFromDisplay(it) }
                    DropdownField("유형", methodType, listOf("신용", "체크", "계좌", "페이"), modifier = Modifier.weight(1f)) { methodType = it }
                }
                DropdownField("기본 예산구분", LedgerConstants.displayBudget(defaultBudget), listOf("공동", "희찬 용돈", "지혜 용돈")) { defaultBudget = LedgerConstants.rawBudgetFromDisplay(it) }
                if (errorMsg.isNotEmpty()) {
                    Text(errorMsg, color = AppColors.Red, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isEdit) {
                        OutlinedButton(
                            onClick = { onDelete(initial!!.id) },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.Red),
                            shape = RoundedCornerShape(12.dp)
                        ) { Text("삭제", fontWeight = FontWeight.Bold) }
                    }
                    Button(
                        onClick = {
                            if (name.trim().isEmpty()) {
                                errorMsg = "결제수단 이름을 입력해 주세요."
                                return@Button
                            }
                            onSave(
                                PaymentMethod(initial?.id ?: "", name.trim(), owner, defaultBudget, methodType),
                                !isEdit
                            )
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue),
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("저장하기", fontWeight = FontWeight.Bold) }
                }
            }
        }
}

@Composable
fun CategoryRuleEditDialog(
    initial: CategoryRule?,
    customCategories: List<CustomCategory> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (CategoryRule, Boolean) -> Unit,
    onDelete: (String) -> Unit
) {
    val isEdit = initial != null
    var keyword by remember { mutableStateOf(initial?.keyword ?: "") }
    var txType by remember { mutableStateOf(initial?.txType ?: "지출") }
    var category by remember { mutableStateOf(initial?.category ?: "장보기·생필품") }
    var budgetOverride by remember { mutableStateOf(initial?.budgetOverride ?: "") }
    var displayName by remember { mutableStateOf(initial?.displayName ?: "") }
    var errorMsg by remember { mutableStateOf("") }

    SafeModalDialog(onDismissRequest = onDismiss) {
            Column(
                modifier = Modifier.padding(20.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (isEdit) "자동분류 규칙 수정" else "자동분류 규칙 추가", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                    TextButton(onClick = onDismiss) { Text("✕", fontSize = 18.sp, color = AppColors.Sub) }
                }
                OutlinedTextField(
                    value = keyword, onValueChange = { keyword = it; errorMsg = "" },
                    label = { Text("포함 키워드 (예: 비케이알, 쿠팡)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = displayName, onValueChange = { displayName = it },
                    label = { Text("표시할 이름 · 별칭 (선택, 예: 버거킹)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DropdownField("거래구분", txType.ifBlank { "자동" }, listOf("자동") + LedgerConstants.TX_TYPES, modifier = Modifier.weight(1f)) {
                        txType = if (it == "자동") "" else it
                    }
                    DropdownField(
                        "예산 덮어쓰기",
                        if (budgetOverride.isBlank()) "기본 유지" else LedgerConstants.displayBudget(budgetOverride),
                        listOf("기본 유지", "공동", "희찬 용돈", "지혜 용돈"),
                        modifier = Modifier.weight(1f)
                    ) {
                        budgetOverride = if (it == "기본 유지") "" else LedgerConstants.rawBudgetFromDisplay(it)
                    }
                }
                DropdownField(
                    "카테고리", category,
                    LedgerConstants.allCategoriesWithCustom(customCategories),
                    optionIcon = { LedgerConstants.categoryIcon(it, customCategories) }
                ) { category = it }
                if (errorMsg.isNotEmpty()) {
                    Text(errorMsg, color = AppColors.Red, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isEdit) {
                        OutlinedButton(
                            onClick = { onDelete(initial!!.id) },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.Red),
                            shape = RoundedCornerShape(12.dp)
                        ) { Text("삭제", fontWeight = FontWeight.Bold) }
                    }
                    Button(
                        onClick = {
                            if (keyword.trim().isEmpty()) {
                                errorMsg = "키워드를 입력해 주세요."
                                return@Button
                            }
                            onSave(
                                CategoryRule(initial?.id ?: "", keyword.trim(), txType, category, budgetOverride, displayName.trim()),
                                !isEdit
                            )
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue),
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("저장하기", fontWeight = FontWeight.Bold) }
                }
            }
        }
}

@Composable
fun AppUpdateDialog(
    info: UpdateInfo,
    isDownloading: Boolean,
    downloadedBytes: Long,
    totalBytes: Long,
    needsPermission: Boolean,
    errorMsg: String,
    onDismiss: () -> Unit,
    onStartUpdate: () -> Unit,
    onOpenPermission: () -> Unit
) {
    val progress = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
    val dlMb = String.format("%.1f", downloadedBytes / (1024f * 1024f))
    val totMb = if (totalBytes > 0L) String.format("%.1f", totalBytes / (1024f * 1024f)) else "?"
    val pct = (progress * 100f).toInt()

    SafeModalDialog(onDismissRequest = { if (!isDownloading && !info.forceUpdate) onDismiss() }, horizontalPadding = 22.dp, verticalPadding = 22.dp) {
            Column(modifier = Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(color = AppColors.BlueSoft, shape = RoundedCornerShape(999.dp)) {
                        Text(
                            "새 버전 업데이트",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppColors.Blue,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    if (!isDownloading && !info.forceUpdate) {
                        TextButton(onClick = onDismiss) { Text("✕", fontSize = 17.sp, color = AppColors.Sub) }
                    }
                }

                Text("v${info.versionName} 업데이트가 준비됐어요", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    "현재 버전 v${BuildConfig.VERSION_NAME}  →  최신 v${info.versionName}",
                    fontSize = 12.5.sp,
                    color = AppColors.Sub
                )

                if (info.releaseNotes.isNotBlank()) {
                    Surface(color = AppColors.Bg, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(
                            info.releaseNotes.trim(),
                            fontSize = 13.sp,
                            color = AppColors.Text,
                            lineHeight = 19.sp,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }

                if (needsPermission) {
                    Surface(color = AppColors.AmberSoft, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "처음 한 번만 '이 출처의 앱 설치 허용' 권한을 켜주시면 이후부터 팝업에서 바로 업데이트할 수 있습니다.",
                            fontSize = 12.sp,
                            color = Color(0xFF92400E),
                            lineHeight = 17.sp,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                if (isDownloading) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinearProgressIndicator(
                            progress = { if (totalBytes > 0L) progress else 0.15f },
                            color = AppColors.Blue,
                            trackColor = AppColors.BlueSoft,
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(999.dp))
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("다운로드 중...", fontSize = 12.sp, color = AppColors.Sub)
                            Text(
                                if (totalBytes > 0L) "$dlMb / $totMb MB ($pct%)" else "$dlMb MB",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppColors.Blue
                            )
                        }
                    }
                }

                if (errorMsg.isNotBlank()) {
                    Text(errorMsg, fontSize = 12.sp, color = AppColors.Red, fontWeight = FontWeight.SemiBold)
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!isDownloading && !info.forceUpdate) {
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f).height(46.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) { Text("나중에", fontWeight = FontWeight.SemiBold) }
                    }
                    Button(
                        onClick = if (needsPermission) onOpenPermission else onStartUpdate,
                        enabled = !isDownloading,
                        modifier = Modifier.weight(if (info.forceUpdate || isDownloading) 2f else 1.4f).height(46.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            when {
                                isDownloading -> "받는 중..."
                                needsPermission -> "설치 권한 허용"
                                else -> "지금 업데이트"
                            },
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
}

@Composable
fun TxQuickActionDialog(
    tx: TxItem,
    activeRole: String,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onRegisterRecurring: () -> Unit,
    onExclude: () -> Unit,
    onDelete: () -> Unit
) {
    val locked = tx.budgetType == LedgerConstants.otherAllowance(activeRole)
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val sign = when {
        tx.txType == "수입" -> "+"
        tx.txType == "이체" -> ""
        tx.amount < 0L -> ""
        else -> "-"
    }

    SafeModalDialog(onDismissRequest = onDismiss, horizontalPadding = 24.dp, verticalPadding = 24.dp) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tx.merchant, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${tx.dateStr} · ${tx.paymentMethod} · $sign${Fmt.won(kotlin.math.abs(tx.amount))}", fontSize = 12.5.sp, color = AppColors.Sub)
                    }
                    TextButton(onClick = onDismiss) { Text("✕", fontSize = 17.sp, color = AppColors.Sub) }
                }
                HorizontalDivider(color = Color(0xFFF2F4F6))
                if (locked) {
                    QuickActionRow("상세 보기 (조회 전용)", AppColors.Text, onEdit)
                } else {
                    QuickActionRow("수정하기", AppColors.Text, onEdit)
                    QuickActionRow("오늘 날짜로 복제 (재입력)", AppColors.Blue, onDuplicate)
                    if (tx.txType == "지출" && tx.linkedFixedId.isEmpty()) {
                        QuickActionRow("고정지출로 등록", AppColors.Text, onRegisterRecurring)
                    }
                    QuickActionRow("이 알림 제외 (차단 및 삭제)", AppColors.Sub, onExclude)
                    HorizontalDivider(color = Color(0xFFF2F4F6))
                    QuickActionRow("삭제하기", AppColors.Red) { showDeleteConfirm = true }
                }
            }
        }

    if (showDeleteConfirm) {
        ConfirmDeleteDialog(
            title = "거래 내역을 삭제할까요?",
            message = "'${tx.merchant}' (${Fmt.won(kotlin.math.abs(tx.amount))}) 내역이 삭제됩니다.",
            onDismiss = { showDeleteConfirm = false },
            onConfirm = {
                showDeleteConfirm = false
                onDelete()
            }
        )
    }
}

@Composable
private fun QuickActionRow(label: String, color: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 13.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, color = color)
        Text("›", fontSize = 16.sp, color = AppColors.Muted)
    }
}

@Composable
fun UnconfirmedTriageDialog(
    items: List<TxItem>,
    activeRole: String,
    customCategories: List<CustomCategory> = emptyList(),
    savingsAccounts: List<SavingsAccount> = emptyList(),
    onDismiss: () -> Unit,
    onPatch: (String, Map<String, Any?>, String) -> Unit,
    onPatchAndLearn: (TxItem, Map<String, Any?>, String, Boolean) -> Unit = { tx, patch, msg, _ -> onPatch(tx.id, patch, msg) },
    onDelete: (TxItem) -> Unit = {},
    onEditClick: (TxItem) -> Unit
) {
    val myAllow = "${activeRole}용돈"
    val mySavings = savingsAccounts.filter { it.owner != LedgerConstants.otherRole(activeRole) }
    var autoLearn by remember { mutableStateOf(true) }
    var deletingItem by remember { mutableStateOf<TxItem?>(null) }
    var pickingSavingsTxId by remember { mutableStateOf("") }

    SafeModalDialog(onDismissRequest = onDismiss, maxHeightFraction = 0.84f) {
            Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("미확인 알림 빠른 정리 (${items.size}건)", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onDismiss) { Text("✕", fontSize = 18.sp, color = AppColors.Sub) }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (autoLearn) AppColors.BlueSoft else AppColors.Bg)
                        .clickable { autoLearn = !autoLearn }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "선택 시 앞으로 자동 분류 기억",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (autoLearn) AppColors.Blue else AppColors.Sub
                    )
                    Switch(
                        checked = autoLearn,
                        onCheckedChange = { autoLearn = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = AppColors.Blue)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Column(
                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (items.isEmpty()) {
                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp), contentAlignment = Alignment.Center) {
                            Text("🎉 모든 알림을 깔끔하게 정리했습니다!", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Green)
                        }
                    } else {
                        items.forEach { t ->
                            Surface(color = AppColors.Bg, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(t.merchant, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                            Text("${t.dateStr} ${t.timeStr} · ${t.paymentMethod}", fontSize = 12.sp, color = AppColors.Sub)
                                        }
                                        Text(Fmt.won(kotlin.math.abs(t.amount)), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        item {
                                            FilterChip(
                                                selected = t.txType == "이체",
                                                onClick = {
                                                    onPatchAndLearn(
                                                        t,
                                                        mapOf("tx_type" to "이체", "budget_type" to "공동", "category" to "이체", "confirm_status" to "완료"),
                                                        "이체로 정리 완료",
                                                        autoLearn
                                                    )
                                                },
                                                label = { Text("🔄 이체", fontSize = 12.sp) }
                                            )
                                        }
                                        item {
                                            FilterChip(
                                                selected = t.txType == "수입",
                                                onClick = {
                                                    onPatchAndLearn(
                                                        t,
                                                        mapOf("tx_type" to "수입", "budget_type" to "공동", "category" to "부수입·기타", "confirm_status" to "완료"),
                                                        "수입으로 정리 완료",
                                                        autoLearn
                                                    )
                                                },
                                                label = { Text("💰 수입", fontSize = 12.sp) }
                                            )
                                        }
                                        item {
                                            FilterChip(
                                                selected = t.txType == "저축" || pickingSavingsTxId == t.id,
                                                onClick = {
                                                    if (mySavings.isNotEmpty()) {
                                                        pickingSavingsTxId = if (pickingSavingsTxId == t.id) "" else t.id
                                                    } else {
                                                        onPatchAndLearn(
                                                            t,
                                                            mapOf("tx_type" to "저축", "budget_type" to "공동", "category" to "저축·투자", "confirm_status" to "완료"),
                                                            "저축으로 정리 완료",
                                                            autoLearn
                                                        )
                                                    }
                                                },
                                                label = { Text("💎 저축", fontSize = 12.sp) }
                                            )
                                        }
                                        item {
                                            FilterChip(
                                                selected = t.budgetType == myAllow,
                                                onClick = {
                                                    onPatchAndLearn(
                                                        t,
                                                        mapOf("tx_type" to "지출", "budget_type" to myAllow, "category" to "여행·취미·기타", "confirm_status" to "완료"),
                                                        "${LedgerConstants.displayBudget(myAllow)}으로 확정",
                                                        autoLearn
                                                    )
                                                },
                                                label = { Text(LedgerConstants.displayBudget(myAllow), fontSize = 12.sp) }
                                            )
                                        }
                                        items(LedgerConstants.jointCategoriesWithCustom(customCategories)) { cat ->
                                            FilterChip(
                                                selected = t.txType == "지출" && t.category == cat,
                                                onClick = {
                                                    onPatchAndLearn(
                                                        t,
                                                        mapOf("tx_type" to "지출", "budget_type" to "공동", "category" to cat, "confirm_status" to "완료"),
                                                        "'$cat' 확정",
                                                        autoLearn
                                                    )
                                                },
                                                label = { Text("${LedgerConstants.categoryIcon(cat, customCategories)} ${cat.substringBefore("·")}", fontSize = 12.sp) }
                                            )
                                        }
                                    }
                                    if (pickingSavingsTxId == t.id && mySavings.isNotEmpty()) {
                                        Surface(color = AppColors.BlueSoft, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                                            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text("연결할 저축·투자 계좌 선택", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Blue)
                                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    item {
                                                        FilterChip(
                                                            selected = false,
                                                            onClick = {
                                                                pickingSavingsTxId = ""
                                                                onPatchAndLearn(
                                                                    t,
                                                                    mapOf("tx_type" to "저축", "budget_type" to "공동", "category" to "저축·투자", "confirm_status" to "완료"),
                                                                    "저축으로 정리 완료",
                                                                    autoLearn
                                                                )
                                                            },
                                                            label = { Text("계좌 미연결", fontSize = 11.5.sp) }
                                                        )
                                                    }
                                                    items(mySavings) { acc ->
                                                        FilterChip(
                                                            selected = t.linkedSavingsId == acc.id,
                                                            onClick = {
                                                                pickingSavingsTxId = ""
                                                                onPatchAndLearn(
                                                                    t,
                                                                    mapOf("tx_type" to "저축", "budget_type" to "공동", "category" to "저축·투자", "linked_savings_id" to acc.id, "confirm_status" to "완료"),
                                                                    "'${acc.name}' 저축 반영 완료",
                                                                    autoLearn
                                                                )
                                                            },
                                                            label = { Text(acc.name, fontSize = 11.5.sp) }
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        OutlinedButton(onClick = { onEditClick(t) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp)) {
                                            Text("수정", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                        TextButton(
                                            onClick = { deletingItem = t },
                                            colors = ButtonDefaults.textButtonColors(contentColor = AppColors.Red)
                                        ) {
                                            Text("삭제", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                        Button(
                                            onClick = { onPatch(t.id, mapOf("confirm_status" to "완료"), "확인 완료") },
                                            modifier = Modifier.weight(1f),
                                            colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue),
                                            shape = RoundedCornerShape(10.dp)
                                        ) { Text("확인 완료", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

    if (deletingItem != null) {
        val target = deletingItem!!
        ConfirmDeleteDialog(
            title = "거래 내역을 삭제할까요?",
            message = "'${target.merchant}' (${Fmt.won(kotlin.math.abs(target.amount))}) 내역이 삭제됩니다.",
            onDismiss = { deletingItem = null },
            onConfirm = {
                deletingItem = null
                onDelete(target)
            }
        )
    }
}

@Composable
fun WhatsNewDialog(
    versionName: String,
    notes: String,
    onDismiss: () -> Unit
) {
    SafeModalDialog(onDismissRequest = onDismiss, dismissOnClickOutside = true, horizontalPadding = 24.dp, verticalPadding = 24.dp) {
            Column(modifier = Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("🎉 v$versionName 업데이트 완료", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Surface(color = AppColors.Bg, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        notes.ifBlank { "안정성 개선 및 버그 수정이 적용되었습니다." },
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        color = AppColors.Text,
                        modifier = Modifier.padding(14.dp)
                    )
                }
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.Blue),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("확인", fontWeight = FontWeight.Bold) }
            }
        }
}
