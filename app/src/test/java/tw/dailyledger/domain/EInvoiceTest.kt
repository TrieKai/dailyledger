package tw.dailyledger.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** [G7] 左側 QR 的品目筆數判斷（決定要不要等右側 QR） */
class EInvoiceTest {
    // 發票字軌(10) 民國日期(7) 隨機碼(4) 銷售額(8) 總計額(8) 買方統編(8) 賣方統編(8) 加密驗證(24) = 77 字
    private val head = "AB12345678" + "1131118" + "1234" + "00000064" + "00000069" + "00000000" + "12345678" + "A".repeat(24)

    @Test
    fun headIs77Chars() {
        assertEquals(77, head.length)
    }

    @Test
    fun parsesLeftOnly() {
        val left = "$head:**********:2:2:1:牛奶:1:35:麵包:2:20"
        val p = EInvoice.parse(left, null)!!
        assertEquals("AB12345678", p.number)
        assertEquals(LocalDate.of(2024, 11, 18), p.date)
        assertEquals(0x69L * 100, p.totalCents)
        assertEquals(2, p.items.size)
        assertEquals(2, EInvoice.expectedItemCount(left))
        assertFalse(EInvoice.needsRight(left))
    }

    @Test
    fun waitsForRightWhenLeftIsIncomplete() {
        val left = "$head:**********:3:3:1:牛奶:1:35:麵包:2:20"
        assertEquals(3, EInvoice.expectedItemCount(left))
        assertTrue(EInvoice.needsRight(left))
        val p = EInvoice.parse(left, "**蛋:1:50")!!
        assertEquals(3, p.items.size)
    }

    @Test
    fun unknownCountWaits() {
        assertNull(EInvoice.expectedItemCount(head))
        assertTrue(EInvoice.needsRight(head))
    }
}
