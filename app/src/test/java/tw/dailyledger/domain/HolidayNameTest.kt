package tw.dailyledger.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HolidayNameTest {
    @Test
    fun shortNamesFitCalendarCells() {
        assertEquals("光復節", Holidays.shortName("臺灣光復暨金門古寧頭大捷紀念日"))
        assertEquals("教師節", Holidays.shortName("孔子誕辰紀念日/教師節"))
        assertEquals("清明", Holidays.shortName("兒童節及民族掃墓節"))
        assertEquals("元旦", Holidays.shortName("開國紀念日"))
        assertEquals("二二八", Holidays.shortName("和平紀念日"))
        assertEquals("補班", Holidays.shortName("補行上班"))
        assertEquals("國慶日", Holidays.shortName("國慶日"))
        // 內建資料裡的每個名稱，簡稱都不超過 3 個字（1.3 倍字級的日曆格子放得下）
        val names = listOf(
            "臺灣光復暨金門古寧頭大捷紀念日", "孔子誕辰紀念日/教師節", "兒童節及民族掃墓節", "孔子誕辰紀念日", "開國紀念日",
            "和平紀念日", "行憲紀念日", "農曆除夕", "補行上班", "小年夜", "端午節", "中秋節", "國慶日", "兒童節", "清明節", "勞動節", "春節", "補假",
        )
        names.forEach { assertTrue(it, Holidays.shortName(it).length <= 3) }
    }
}
