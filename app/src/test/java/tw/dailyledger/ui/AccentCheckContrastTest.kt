package tw.dailyledger.ui

import org.junit.Assert.assertTrue
import org.junit.Test

/** [G2] 外觀頁主題色色票上的勾選記號，是「目前選了哪個顏色」唯一的視覺提示，對比至少 3:1 */
class AccentCheckContrastTest {
    @Test
    fun checkMarkIsVisibleOnEveryAccent() {
        for ((name, c) in Accents) {
            val ratio = contrastRatio(onColor(c), c)
            assertTrue("$name 勾選記號對比 $ratio", ratio >= 3f)
        }
    }
}
