package tw.dailyledger.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 報表圖表的進場時鐘：每格最多前進 16.7ms、各圖表的開始時間與長度、動畫縮放、移除動畫 */
class ChartEntranceTest {
    private val start = 1_000_000_000L
    private val frame = 16_666_667L // 60Hz 一格

    /** 第 [index] 格（從 0 起算）的畫格時間 */
    private fun at(index: Int) = start + index * frame

    /** 畫第 [from] 到第 [to] 格（不含）；回傳最後一格之後還要不要下一格 */
    private fun ChartEntrance.frames(from: Int, to: Int): Boolean {
        var more = true
        for (i in from until to) more = onFrame(at(i))
        return more
    }

    @Test
    fun withoutMotionEverythingIsComplete() {
        val e = ChartEntrance(animate = false)
        assertEquals(1f, e.donut())
        assertEquals(1f, e.bar(0, 30))
        assertEquals(1f, e.bar(29, 30))
        assertEquals(1f, e.fill())
        assertEquals(1f, e.line())
        assertFalse(e.onFrame(start))
    }

    @Test
    fun startsHiddenAndTheFirstFrameCountsOneFrame() {
        val e = ChartEntrance(animate = true)
        assertEquals(0f, e.donut())
        assertEquals(0f, e.line())
        // 第一格只算 16.7ms：圓環與折線開始動，長條（80ms 起）和比例條（120ms 起）還沒
        assertTrue(e.onFrame(start))
        assertTrue(e.donut() in 0.05f..0.15f)
        assertTrue(e.line() > 0f)
        assertEquals(0f, e.bar(0, 30))
        assertEquals(0f, e.fill())
    }

    @Test
    fun aSlowFrameAdvancesAtMostOneFrame() {
        val slow = ChartEntrance(animate = true)
        slow.onFrame(start)
        slow.onFrame(start + 500_000_000L) // 卡了半秒
        val smooth = ChartEntrance(animate = true)
        smooth.onFrame(start)
        smooth.onFrame(start + 16_700_000L)
        assertEquals(smooth.donut(), slow.donut(), 0f)
    }

    @Test
    fun barsStartLeftToRightAndEverythingEndsBy800ms() {
        val e = ChartEntrance(animate = true)
        e.frames(0, 5) // 約 83ms
        assertTrue(e.bar(0, 30) > 0f)
        assertEquals(0f, e.bar(29, 30)) // 最右邊一根 360ms 才開始
        e.frames(5, 23) // 約 383ms
        assertTrue(e.bar(29, 30) > 0f)
        assertTrue(e.bar(0, 30) > e.bar(15, 30))

        val f = ChartEntrance(animate = true)
        assertTrue(f.frames(0, 46)) // 約 767ms
        assertTrue(f.donut() == 1f && f.fill() == 1f && f.line() == 1f)
        assertTrue(f.bar(29, 30) < 1f) // 最後一根長條 780ms 才長完
        assertTrue(f.onFrame(at(46))) // 約 783ms
        assertEquals(1f, f.bar(29, 30))
        assertFalse(f.onFrame(at(47))) // 800ms：結束
    }

    @Test
    fun followsTheSystemDurationScale() {
        val e = ChartEntrance(animate = true, scale = 2f) // 動畫時間 2 倍：每格只走一半
        assertTrue(e.frames(0, 95))
        assertFalse(e.onFrame(at(95)))
    }

    @Test
    fun donutDrawsClockwiseFromTwelve() {
        // 一塊從 12 點（-90 度）開始掃 270 度，一塊從 6 點（90 度）開始掃 90 度
        assertEquals(0f, donutVisibleSweep(-90f, 270f, 0f), 0f)
        assertEquals(180f, donutVisibleSweep(-90f, 270f, 0.5f), 1e-4f)
        assertEquals(0f, donutVisibleSweep(90f, 90f, 0.5f), 1e-4f)
        assertEquals(270f, donutVisibleSweep(-90f, 270f, 1f), 1e-4f)
        assertEquals(90f, donutVisibleSweep(90f, 90f, 1f), 1e-4f)
    }
}
