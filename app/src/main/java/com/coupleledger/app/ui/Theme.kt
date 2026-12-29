package com.coupleledger.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.coupleledger.app.R
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

val PretendardFamily = FontFamily(
    Font(R.font.pretendard_regular, FontWeight.Normal),
    Font(R.font.pretendard_medium, FontWeight.Medium),
    Font(R.font.pretendard_semibold, FontWeight.SemiBold),
    Font(R.font.pretendard_bold, FontWeight.Bold),
    Font(R.font.pretendard_bold, FontWeight.ExtraBold)
)

val CoupleLedgerTypography = Typography(
    displayLarge = TextStyle(fontFamily = PretendardFamily, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-0.8).sp),
    headlineSmall = TextStyle(fontFamily = PretendardFamily, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 25.sp, letterSpacing = (-0.3).sp),
    titleMedium = TextStyle(fontFamily = PretendardFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.5.sp, lineHeight = 22.sp, letterSpacing = (-0.25).sp),
    titleSmall = TextStyle(fontFamily = PretendardFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = (-0.2).sp),
    bodyLarge = TextStyle(fontFamily = PretendardFamily, fontWeight = FontWeight.Medium, fontSize = 14.5.sp, lineHeight = 21.sp, letterSpacing = (-0.15).sp),
    bodyMedium = TextStyle(fontFamily = PretendardFamily, fontWeight = FontWeight.Normal, fontSize = 13.5.sp, lineHeight = 19.sp, letterSpacing = (-0.1).sp),
    bodySmall = TextStyle(fontFamily = PretendardFamily, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 17.sp, letterSpacing = (-0.05).sp),
    labelLarge = TextStyle(fontFamily = PretendardFamily, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, lineHeight = 18.sp, letterSpacing = (-0.1).sp),
    labelMedium = TextStyle(fontFamily = PretendardFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = PretendardFamily, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp)
)

object AppColors {
    val Bg = Color(0xFFF3F5F7)
    val Card = Color(0xFFFFFFFF)
    val CardBorder = Color(0xFFECEFF2)
    val Text = Color(0xFF191F28)
    val Sub = Color(0xFF6B7684)
    val Muted = Color(0xFF8B95A1)
    val Border = Color(0xFFE5E8EB)
    val Blue = Color(0xFF3182F6)
    val BlueSoft = Color(0xFFEBF4FF)
    val Green = Color(0xFF00B87C)
    val GreenSoft = Color(0xFFE6F8F2)
    val Red = Color(0xFFF04452)
    val RedSoft = Color(0xFFFFEBEE)
    val Amber = Color(0xFFD97706)
    val AmberSoft = Color(0xFFFFF8E6)
    val AmberBorder = Color(0xFFF6DFA3)
    val Purple = Color(0xFF7C3AED)
    val Pink = Color(0xFFEC4899)

    val DonutPalette = listOf(
        Color(0xFF3182F6), Color(0xFF00B87C), Color(0xFFF59E0B),
        Color(0xFFF04452), Color(0xFF7C3AED), Color(0xFFEC4899),
        Color(0xFF06B6D4), Color(0xFF6366F1), Color(0xFF8B95A1)
    )
}

object Fmt {
    private val nf = NumberFormat.getNumberInstance(Locale.KOREA)

    fun won(n: Long): String = "${nf.format(n)}원"

    fun short(n: Long): String {
        val a = abs(n)
        val s = if (n < 0) "-" else ""
        return when {
            a >= 100_000_000L -> String.format(Locale.KOREA, "%s%.2f억", s, a / 100_000_000.0)
            a >= 10_000L -> "$s${nf.format((a / 10_000.0).roundToLong())}만"
            else -> "$s${nf.format(a)}원"
        }
    }

    fun eok(n: Long): String {
        val a = abs(n)
        val s = if (n < 0) "-" else ""
        return if (a >= 100_000_000L) {
            String.format(Locale.KOREA, "%s%.2f억", s, a / 100_000_000.0)
        } else {
            "$s${nf.format((a / 10_000.0).roundToLong())}만원"
        }
    }

    fun compact(n: Long): String {
        val a = abs(n)
        return when {
            a >= 10_000L -> {
                val man = a / 10_000.0
                if (man >= 10) "${man.roundToLong()}만"
                else String.format(Locale.US, "%.1f", man).removeSuffix(".0") + "만"
            }
            a >= 1_000L -> String.format(Locale.US, "%.1f", a / 1_000.0).removeSuffix(".0") + "천"
            else -> a.toString()
        }
    }
}

@Composable
fun TossCard(
    modifier: Modifier = Modifier,
    containerColor: Color = AppColors.Card,
    borderColor: Color = AppColors.CardBorder,
    contentPadding: PaddingValues = PaddingValues(20.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 0.dp
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

@Composable
fun ProgressTrack(
    progress: Float,
    color: Color = AppColors.Blue,
    height: Dp = 10.dp
) {
    val clamped = progress.coerceIn(0f, 1f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xFFEEF1F5))
    ) {
        if (clamped > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(clamped)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(999.dp))
                    .background(color)
            )
        }
    }
}
