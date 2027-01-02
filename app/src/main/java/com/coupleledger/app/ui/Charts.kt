package com.coupleledger.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.coupleledger.app.model.MonthlyTrend

data class DonutSlice(val label: String, val value: Long, val color: Color)

@Composable
fun DonutChart(
    slices: List<DonutSlice>,
    totalSpent: Long,
    modifier: Modifier = Modifier,
    centerLabel: String = "공동 실제 지출"
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(165.dp)) {
            val strokePx = 24.dp.toPx()
            val pad = strokePx / 2f
            val arcSize = Size(size.width - strokePx, size.height - strokePx)
            val total = slices.sumOf { it.value.coerceAtLeast(0L) }
            if (total <= 0L) {
                drawArc(
                    color = Color(0xFFE5E8EB),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(width = strokePx)
                )
            } else {
                var startAngle = -90f
                for (s in slices) {
                    if (s.value <= 0L) continue
                    val sweep = (s.value.toFloat() / total.toFloat()) * 360f
                    drawArc(
                        color = s.color,
                        startAngle = startAngle,
                        sweepAngle = (sweep - 1.5f).coerceAtLeast(1f),
                        useCenter = false,
                        topLeft = Offset(pad, pad),
                        size = arcSize,
                        style = Stroke(width = strokePx)
                    )
                    startAngle += sweep
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(centerLabel, fontSize = 11.sp, color = AppColors.Sub, fontWeight = FontWeight.Medium)
            Text(Fmt.won(totalSpent), fontSize = 15.sp, color = AppColors.Text, fontWeight = FontWeight.ExtraBold)
        }
    }
}

@Composable
fun MonthlyTrendChart(trend: List<MonthlyTrend>, modifier: Modifier = Modifier) {
    val maxVal = trend.maxOfOrNull { maxOf(it.income, it.expense) }?.coerceAtLeast(10_000L) ?: 10_000L
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(8.dp).background(AppColors.Green, RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(4.dp))
            Text("수입", fontSize = 11.sp, color = AppColors.Sub)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.size(8.dp).background(AppColors.Blue, RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(4.dp))
            Text("지출", fontSize = 11.sp, color = AppColors.Sub)
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().height(130.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            for (t in trend) {
                val incFrac = (t.income.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f)
                val expFrac = (t.expense.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f)
                val mLabel = "${t.month.substringAfter("-").toIntOrNull() ?: 1}월"
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.height(104.dp),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(10.dp)
                                .fillMaxHeight(incFrac.coerceAtLeast(0.03f))
                                .background(AppColors.Green, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                        )
                        Box(
                            modifier = Modifier
                                .width(10.dp)
                                .fillMaxHeight(expFrac.coerceAtLeast(0.03f))
                                .background(AppColors.Blue, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(mLabel, fontSize = 11.sp, color = AppColors.Muted, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
fun SimulatorLineChart(
    baseTotals: List<Long>,
    simTotals: List<Long>,
    modifier: Modifier = Modifier,
    baseLabel: String = "현재 비중 유지",
    simLabel: String = "추천 비중 전환"
) {
    val maxVal = (baseTotals + simTotals).maxOrNull()?.coerceAtLeast(100_000L) ?: 100_000L
    val labels = listOf("현재", "3년 후", "5년 후", "10년 후")
    Column(modifier = modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Box(Modifier.size(10.dp, 3.dp).align(Alignment.CenterVertically).background(Color(0xFF94A3B8)))
            Spacer(Modifier.width(4.dp))
            Text(baseLabel, fontSize = 11.sp, color = AppColors.Sub)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.size(10.dp, 3.dp).align(Alignment.CenterVertically).background(AppColors.Blue))
            Spacer(Modifier.width(4.dp))
            Text(simLabel, fontSize = 11.sp, color = AppColors.Blue, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(6.dp))
        Canvas(modifier = Modifier.fillMaxWidth().height(130.dp).padding(horizontal = 14.dp, vertical = 10.dp)) {
            val w = size.width
            val h = size.height
            fun pts(vals: List<Long>): List<Offset> = vals.mapIndexed { idx, v ->
                val x = if (vals.size <= 1) 0f else (idx.toFloat() / (vals.size - 1)) * w
                val y = h - (v.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f) * h
                Offset(x, y)
            }

            // Grid lines
            for (g in 0..2) {
                val y = (g / 2f) * h
                drawLine(Color(0xFFF2F4F6), Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx())
            }

            val bPts = pts(baseTotals)
            val sPts = pts(simTotals)
            if (bPts.isEmpty() || sPts.isEmpty()) return@Canvas

            val fillPath = Path().apply {
                moveTo(sPts.first().x, h)
                sPts.forEach { lineTo(it.x, it.y) }
                lineTo(sPts.last().x, h)
                close()
            }
            drawPath(fillPath, color = AppColors.Blue.copy(alpha = 0.12f))

            for (i in 0 until bPts.lastIndex) {
                drawLine(Color(0xFF94A3B8), bPts[i], bPts[i + 1], strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                drawLine(AppColors.Blue, sPts[i], sPts[i + 1], strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
            }
            bPts.forEach { drawCircle(Color(0xFF94A3B8), 3.5.dp.toPx(), it) }
            sPts.forEach { drawCircle(AppColors.Blue, 5.dp.toPx(), it) }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            labels.forEach { Text(it, fontSize = 11.sp, color = AppColors.Muted, fontWeight = FontWeight.Medium) }
        }
    }
}

@Composable
fun AllocationDonutChart(
    slices: List<DonutSlice>,
    centerLabel: String,
    centerValue: String,
    modifier: Modifier = Modifier
) {
    val total = slices.sumOf { it.value.coerceAtLeast(0L) }
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(132.dp)) {
            Canvas(modifier = Modifier.size(132.dp)) {
                val strokePx = 20.dp.toPx()
                val pad = strokePx / 2f
                val arcSize = Size(size.width - strokePx, size.height - strokePx)
                if (total <= 0L) {
                    drawArc(Color(0xFFE5E8EB), 0f, 360f, false, Offset(pad, pad), arcSize, style = Stroke(width = strokePx))
                } else {
                    var startAngle = -90f
                    slices.filter { it.value > 0L }.forEach { s ->
                        val sweep = (s.value.toFloat() / total.toFloat()) * 360f
                        drawArc(s.color, startAngle, (sweep - 1.5f).coerceAtLeast(1f), false, Offset(pad, pad), arcSize, style = Stroke(width = strokePx))
                        startAngle += sweep
                    }
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(centerLabel, fontSize = 10.sp, color = AppColors.Sub)
                Text(centerValue, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppColors.Text)
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            slices.filter { it.value > 0L }.forEach { s ->
                val pct = if (total > 0L) (s.value * 100.0 / total) else 0.0
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(8.dp).background(s.color, RoundedCornerShape(3.dp)))
                        Text(s.label, fontSize = 12.sp, color = AppColors.Text, fontWeight = FontWeight.Medium)
                    }
                    Text("${"%.1f".format(pct)}%", fontSize = 12.sp, color = AppColors.Sub, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
fun PortfolioTrendChart(
    items: List<Triple<String, Long, Long>>, // month(YYYY-MM), principal, eval
    modifier: Modifier = Modifier
) {
    if (items.isEmpty()) return
    val maxVal = items.maxOfOrNull { maxOf(it.second, it.third) }?.coerceAtLeast(10_000L) ?: 10_000L
    Column(modifier = modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(Color(0xFFCBD5E1), RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(4.dp))
            Text("원금", fontSize = 11.sp, color = AppColors.Sub)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.size(8.dp).background(AppColors.Blue, RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(4.dp))
            Text("평가액", fontSize = 11.sp, color = AppColors.Blue, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth().height(120.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            items.forEach { (ym, prin, eval) ->
                val pFrac = (prin.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f)
                val eFrac = (eval.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f)
                val lbl = "${ym.substringAfter("-").toIntOrNull() ?: 1}월"
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(modifier = Modifier.height(96.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Box(Modifier.width(9.dp).fillMaxHeight(pFrac.coerceAtLeast(0.03f)).background(Color(0xFFCBD5E1), RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)))
                        Box(Modifier.width(9.dp).fillMaxHeight(eFrac.coerceAtLeast(0.03f)).background(if (eval >= prin) AppColors.Green else AppColors.Blue, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)))
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(lbl, fontSize = 10.5.sp, color = AppColors.Muted, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
fun DividendBarChart(
    items: List<Pair<String, Long>>, // month(YYYY-MM), krwSum
    modifier: Modifier = Modifier
) {
    if (items.isEmpty()) return
    val maxVal = items.maxOfOrNull { it.second }?.coerceAtLeast(1_000L) ?: 1_000L
    Row(modifier = modifier.fillMaxWidth().height(110.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
        items.forEach { (ym, amt) ->
            val frac = (amt.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f)
            val lbl = "${ym.substringAfter("-").toIntOrNull() ?: 1}월"
            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                if (amt > 0L) Text(Fmt.compact(amt), fontSize = 9.sp, color = AppColors.Green, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Spacer(Modifier.height(2.dp))
                Box(modifier = Modifier.height(74.dp), contentAlignment = Alignment.BottomCenter) {
                    Box(Modifier.width(16.dp).fillMaxHeight(frac.coerceAtLeast(0.04f)).background(if (amt > 0L) AppColors.Green else Color(0xFFE5E8EB), RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)))
                }
                Spacer(Modifier.height(4.dp))
                Text(lbl, fontSize = 10.5.sp, color = AppColors.Muted)
            }
        }
    }
}
