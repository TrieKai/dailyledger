package tw.dailyledger.notion

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotionMirrorTest {
    private val now = 24 * 3600_000L

    @Test
    fun mappingChangeRequiresFullReadEvenAfterRecentSync() {
        assertTrue(NotionMirror.fullReadDue(InboxMapping.VERSION - 1, now - 60_000L, now))
    }

    @Test
    fun recentFullReadWithCurrentMappingAllowsIncrementalSync() {
        assertFalse(NotionMirror.fullReadDue(InboxMapping.VERSION, now - 60_000L, now))
    }

    @Test
    fun fullReadRemainsDueAfterSixHours() {
        val lastFull = now - 6 * 3600_000L - 1
        assertTrue(NotionMirror.fullReadDue(InboxMapping.VERSION, lastFull, now))
    }
}
