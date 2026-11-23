package tw.dailyledger.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.max
import kotlin.math.min

/**
 * header：標題列底色；onHeader／onHeaderVariant：標題列上的主要／次要字色（依底色亮度自動選，至少 4.5:1）。
 * amountStyle：0 文字上色、1 淡色底、2 實心色塊
 */
data class Palette(
    val header: Color,
    val expense: Color,
    val income: Color,
    val dark: Boolean,
    val amountStyle: Int = 0,
    val onHeader: Color = Color.White,
    val onHeaderVariant: Color = Color.White,
)

val LocalPalette = staticCompositionLocalOf {
    Palette(Color(0xFF1E8C7E), Color(0xFFD9534F), Color(0xFF2E9E5B), false)
}

val Accents = listOf(
    "青綠" to Color(0xFF1E8C7E),
    "海藍" to Color(0xFF2F6FB2),
    "暖橘" to Color(0xFFD9822B),
    "葡萄紫" to Color(0xFF7656C2),
    "櫻花粉" to Color(0xFFD35D8A),
    "石墨灰" to Color(0xFF4E5D66),
    "抹茶" to Color(0xFF6E8B3D),
    "奶茶" to Color(0xFF9C7656),
    "酒紅" to Color(0xFF9E2F4D),
    "天空藍" to Color(0xFF2E93C9),
    "午夜藍" to Color(0xFF34407A),
    "芥末黃" to Color(0xFFC0941A),
    "薄荷" to Color(0xFF2AA889),
    "珊瑚" to Color(0xFFE0675A),
)

// ---------------- 對比計算 ----------------

/** 一般文字的最低對比（WCAG AA） */
private const val TEXT_CONTRAST = 4.5f

/** 深色字（跟淺色模式的內文同色） */
private val Ink = Color(0xFF191C1B)
private val LightBg = Color(0xFFF5F7F6)
private val DarkBg = Color(0xFF111413)
private val InverseDark = Color(0xFF2E3130)
private val InverseLight = Color(0xFFE1E3E2)

/** WCAG 對比值 */
fun contrastRatio(a: Color, b: Color): Float {
    val la = a.luminance()
    val lb = b.luminance()
    return (max(la, lb) + 0.05f) / (min(la, lb) + 0.05f)
}

/** 把 c 往 toward 調，直到跟 against 的對比 ≥ target（本來就夠就不動） */
private fun ensureContrast(c: Color, against: Color, toward: Color, target: Float = TEXT_CONTRAST): Color {
    var t = 0f
    var out = c
    while (contrastRatio(out, against) < target && t < 1f) {
        t += 0.02f
        out = lerp(c, toward, t)
    }
    return out
}

/**
 * 標題列底色與字色：白字夠清楚就用白字；亮的主題色改用深色字；
 * 兩種都不到 4.5:1（中間亮度的顏色）就把底色稍微加深，維持白字。
 */
internal fun headerColors(base: Color): Pair<Color, Color> = when {
    contrastRatio(base, Color.White) >= TEXT_CONTRAST -> base to Color.White
    contrastRatio(base, Ink) >= TEXT_CONTRAST -> base to Ink
    else -> ensureContrast(base, Color.White, Color.Black) to Color.White
}

/** 彩色底上的次要字：從字色往底色調一點做出層次，但仍維持 4.5:1，不用半透明或灰色 */
internal fun secondaryOn(bg: Color, fg: Color): Color {
    var best = fg
    var t = 0.04f
    while (t <= 0.32f) {
        val c = lerp(fg, bg, t)
        if (contrastRatio(c, bg) < TEXT_CONTRAST) break
        best = c
        t += 0.04f
    }
    return best
}

/** 實心底上的字色：白字或深色字，取對比高的（[G2] internal：外觀頁的主題色勾選記號也用） */
internal fun onColor(bg: Color): Color =
    if (contrastRatio(bg, Color.White) >= contrastRatio(bg, Ink)) Color.White else Ink

// ---------------- 字級 ----------------

/**
 * 字要大、好讀：中文在 12sp 以下很吃力，所以把 Material 最小的三級往上調一點。
 * bodySmall（每筆的帳戶·備註、說明文字）12 → 13sp，labelMedium 12 → 13sp，labelSmall 11 → 12sp；
 * 其餘維持 Material 預設。全部用 sp，會跟著系統字級放大。
 */
internal val LedgerTypography: Typography = Typography().let { base ->
    base.copy(
        bodySmall = base.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp),
        labelMedium = base.labelMedium.copy(fontSize = 13.sp, lineHeight = 18.sp),
        labelSmall = base.labelSmall.copy(fontSize = 12.sp, lineHeight = 16.sp),
    )
}

// ---------------- 色彩配置 ----------------

internal fun lightScheme(a: Color, tint: Float): ColorScheme {
    val bg = lerp(LightBg, a, tint)
    // 主要色會拿來當文字按鈕、勾選、選取狀態，所以在淺色底上也要 4.5:1
    val primary = ensureContrast(a, bg, Color.Black)
    return lightColorScheme(
        primary = primary,
        onPrimary = onColor(primary),
        primaryContainer = lerp(a, Color.White, 0.8f),
        onPrimaryContainer = lerp(a, Color.Black, 0.6f),
        secondary = lerp(primary, Color.Gray, 0.4f),
        secondaryContainer = lerp(a, Color.White, 0.8f),
        onSecondaryContainer = lerp(a, Color.Black, 0.6f),
        tertiary = primary,
        background = bg,
        onBackground = Ink,
        surface = bg,
        onSurface = Ink,
        surfaceVariant = lerp(Color(0xFFE6EBE9), a, tint),
        onSurfaceVariant = Color(0xFF5B6461),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = lerp(Color(0xFFF0F3F2), a, tint),
        surfaceContainer = lerp(Color(0xFFEAEEED), a, tint),
        surfaceContainerHigh = lerp(Color(0xFFE4E9E7), a, tint),
        surfaceContainerHighest = lerp(Color(0xFFDEE4E2), a, tint),
        outline = Color(0xFF8A9390),
        outlineVariant = Color(0xFFCDD3D1),
        // 提示列（Snackbar）用的反色；不設會用 Material 預設的紫色
        inverseSurface = InverseDark,
        inverseOnSurface = Color(0xFFEFF1F0),
        inversePrimary = ensureContrast(lerp(a, Color.White, 0.45f), InverseDark, Color.White),
    )
}

internal fun darkScheme(a: Color, tint: Float): ColorScheme {
    val bg = lerp(DarkBg, a, tint)
    val primary = ensureContrast(lerp(a, Color.White, 0.35f), bg, Color.White)
    return darkColorScheme(
        primary = primary,
        onPrimary = lerp(a, Color.Black, 0.7f),
        primaryContainer = lerp(a, Color.Black, 0.55f),
        onPrimaryContainer = lerp(a, Color.White, 0.8f),
        secondary = lerp(a, Color.White, 0.5f),
        secondaryContainer = lerp(a, Color.Black, 0.55f),
        onSecondaryContainer = lerp(a, Color.White, 0.8f),
        tertiary = primary,
        background = bg,
        onBackground = Color(0xFFE1E3E2),
        surface = bg,
        onSurface = Color(0xFFE1E3E2),
        surfaceVariant = lerp(Color(0xFF2A302E), a, tint),
        onSurfaceVariant = Color(0xFFBEC6C3),
        surfaceContainerLowest = Color(0xFF0C0F0E),
        surfaceContainerLow = lerp(Color(0xFF191C1B), a, tint),
        surfaceContainer = lerp(Color(0xFF1D2120), a, tint),
        surfaceContainerHigh = lerp(Color(0xFF272B2A), a, tint),
        surfaceContainerHighest = lerp(Color(0xFF323635), a, tint),
        outline = Color(0xFF889290),
        outlineVariant = Color(0xFF3F4846),
        inverseSurface = InverseLight,
        inverseOnSurface = Color(0xFF2E3130),
        inversePrimary = ensureContrast(a, InverseLight, Color.Black),
    )
}

@Composable
fun LedgerTheme(accent: Int, darkMode: Int, amountColorMode: Int, tint: Boolean = false, amountStyle: Int = 0, content: @Composable () -> Unit) {
    val dark = when (darkMode) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    val a = Accents.getOrElse(accent) { Accents[0] }.second
    val scheme = if (dark) darkScheme(a, if (tint) 0.10f else 0f) else lightScheme(a, if (tint) 0.07f else 0f)
    // 收支顏色在背景上也要 4.5:1（淺色模式原本的紅綠太淡）
    val red = if (dark) Color(0xFFFF8A80) else ensureContrast(Color(0xFFD9534F), scheme.background, Color.Black)
    val green = if (dark) Color(0xFF7BD89A) else ensureContrast(Color(0xFF2E9E5B), scheme.background, Color.Black)
    val (expense, income) = when (amountColorMode) {
        1 -> green to red
        2 -> scheme.onSurface to scheme.onSurface
        else -> red to green
    }
    val (header, onHeader) = headerColors(if (dark) lerp(a, Color.Black, 0.35f) else a)
    val palette = Palette(
        header = header,
        expense = expense,
        income = income,
        dark = dark,
        amountStyle = amountStyle,
        onHeader = onHeader,
        onHeaderVariant = secondaryOn(header, onHeader),
    )
    // 每個畫面頂端都是標題列：狀態列圖示跟著標題列字色（亮色主題用深色圖示）
    val view = LocalView.current
    if (!view.isInEditMode) {
        val darkIcons = onHeader.luminance() < 0.5f
        SideEffect {
            view.context.findActivity()?.window?.let { window ->
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = darkIcons
            }
        }
    }
    CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme(colorScheme = scheme, typography = LedgerTypography, content = content)
    }
}

/** 標題列底色 */
@Composable
fun headerColor(): Color = LocalPalette.current.header

/** 標題列上的主要字色與圖示色 */
@Composable
fun onHeaderColor(): Color = LocalPalette.current.onHeader

/** 標題列上的次要字色（標籤、日期範圍） */
@Composable
fun onHeaderVariantColor(): Color = LocalPalette.current.onHeaderVariant

@Composable
fun expenseColor(): Color = LocalPalette.current.expense

@Composable
fun incomeColor(): Color = LocalPalette.current.income

/**
 * [G6] 股票漲跌顏色（損益、報酬）：v > 0 漲、v < 0 跌、0 用一般字色。
 * 預設紅漲綠跌（台股習慣）；外觀設定可改成跟隨收支顏色（收入色＝漲）。
 */
@Composable
fun gainColor(v: Long): Color {
    val mode = LocalRepo.current.settings.stockColorMode.flow.collectAsStateWithLifecycle().value
    val p = LocalPalette.current
    val bg = MaterialTheme.colorScheme.background
    return when {
        v == 0L -> MaterialTheme.colorScheme.onSurface
        mode == 1 -> if (v > 0) p.income else p.expense
        else -> {
            val red = if (p.dark) Color(0xFFFF8A80) else ensureContrast(Color(0xFFD9534F), bg, Color.Black)
            val green = if (p.dark) Color(0xFF7BD89A) else ensureContrast(Color(0xFF2E9E5B), bg, Color.Black)
            if (v > 0) red else green
        }
    }
}
