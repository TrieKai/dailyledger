package tw.dailyledger.ui

import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.addPathNodes
import org.junit.Assert.assertTrue
import org.junit.Test

class IconPathTest {
    private fun check(path: String) {
        val nodes = addPathNodes(path)
        assertTrue(nodes.size > 3)
        // 絕對座標都要在 24×24 的畫布內
        nodes.forEach { n ->
            val xy = when (n) {
                is PathNode.MoveTo -> listOf(n.x, n.y)
                is PathNode.LineTo -> listOf(n.x, n.y)
                is PathNode.HorizontalTo -> listOf(n.x)
                is PathNode.VerticalTo -> listOf(n.y)
                is PathNode.CurveTo -> listOf(n.x1, n.y1, n.x2, n.y2, n.x3, n.y3)
                is PathNode.ReflectiveCurveTo -> listOf(n.x1, n.y1, n.x2, n.y2)
                else -> emptyList()
            }
            xy.forEach { assertTrue("$n", it in 0f..24f) }
        }
    }

    @Test
    fun attachIconPathParsesInsideViewport() = check(ATTACH_PATH)

    @Test
    fun allAppIconPathsParseInsideViewport() = IconPaths.all.forEach { check(it) }
}
