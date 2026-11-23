package tw.dailyledger.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeContrastTest {
    @Test
    fun headerTextIsReadableOnEveryTheme() {
        for ((name, a) in Accents) {
            for (dark in listOf(false, true)) {
                val (header, on) = headerColors(if (dark) lerp(a, Color.Black, 0.35f) else a)
                val variant = secondaryOn(header, on)
                val mode = if (dark) "深色" else "淺色"
                assertTrue("$name $mode 主要字 ${contrastRatio(header, on)}", contrastRatio(header, on) >= 4.5f)
                assertTrue("$name $mode 次要字 ${contrastRatio(header, variant)}", contrastRatio(header, variant) >= 4.5f)
            }
        }
    }

    @Test
    fun primaryIsReadableOnBackground() {
        for ((name, a) in Accents) {
            for (tint in listOf(0f, 0.07f)) {
                val s = lightScheme(a, tint)
                assertTrue("$name 淺色 主要色 ${contrastRatio(s.primary, s.background)}", contrastRatio(s.primary, s.background) >= 4.5f)
            }
            for (tint in listOf(0f, 0.10f)) {
                val s = darkScheme(a, tint)
                assertTrue("$name 深色 主要色 ${contrastRatio(s.primary, s.background)}", contrastRatio(s.primary, s.background) >= 4.5f)
            }
            // 提示列：文字與「復原」按鈕在反色底上也要清楚
            for (s in listOf(lightScheme(a, 0f), darkScheme(a, 0f))) {
                assertTrue("$name 提示列動作 ${contrastRatio(s.inversePrimary, s.inverseSurface)}", contrastRatio(s.inversePrimary, s.inverseSurface) >= 4.5f)
                assertTrue("$name 提示列文字", contrastRatio(s.inverseOnSurface, s.inverseSurface) >= 4.5f)
            }
        }
    }

    @Test
    fun noTypeRoleBelow12sp() {
        val t = LedgerTypography
        val roles = mapOf(
            "displayLarge" to t.displayLarge, "displayMedium" to t.displayMedium, "displaySmall" to t.displaySmall,
            "headlineLarge" to t.headlineLarge, "headlineMedium" to t.headlineMedium, "headlineSmall" to t.headlineSmall,
            "titleLarge" to t.titleLarge, "titleMedium" to t.titleMedium, "titleSmall" to t.titleSmall,
            "bodyLarge" to t.bodyLarge, "bodyMedium" to t.bodyMedium, "bodySmall" to t.bodySmall,
            "labelLarge" to t.labelLarge, "labelMedium" to t.labelMedium, "labelSmall" to t.labelSmall,
        )
        for ((name, style) in roles) {
            assertTrue("$name ${style.fontSize}", style.fontSize.value >= 12f)
            assertTrue("$name 要用 sp 才會跟著系統字級放大", style.fontSize.isSp)
        }
    }
}
