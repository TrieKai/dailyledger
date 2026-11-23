package tw.dailyledger.ui

import org.junit.Assert.assertEquals
import org.junit.Test

// [R3B] 記帳頁金額輸入的千分位（只在顯示時加）
class AmountGroupTest {
    @Test
    fun groupsWholeNumbers() {
        assertEquals("0", groupAmountExpr("0"))
        assertEquals("999", groupAmountExpr("999"))
        assertEquals("1,000", groupAmountExpr("1000"))
        assertEquals("250,000", groupAmountExpr("250000"))
        assertEquals("1,234,567,890", groupAmountExpr("1234567890"))
    }

    @Test
    fun keepsDecimalsAndHalfTypedNumbers() {
        assertEquals("1,234.5", groupAmountExpr("1234.5"))
        assertEquals("1,234.", groupAmountExpr("1234."))
        assertEquals("0.05", groupAmountExpr("0.05"))
    }

    @Test
    fun groupsEachPartOfAnExpression() {
        assertEquals("1,200+35", groupAmountExpr("1200+35"))
        assertEquals("12,000-1,500+", groupAmountExpr("12000-1500+"))
        assertEquals("", groupAmountExpr(""))
    }
}
