package tw.dailyledger.notion

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class NotionRowsTest {
    private val taipei = ZoneId.of("Asia/Taipei")

    @Test
    fun parsesFilledRow() {
        val page = JSONObject(
            """
            {"object":"page","id":"abc-123","created_time":"2026-11-16T17:30:00.000Z",
             "properties":{
               "名稱":{"id":"title","type":"title","title":[{"type":"text","text":{"content":"午餐"},"plain_text":"午餐"}]},
               "金額":{"id":"a","type":"number","number":120},
               "類型":{"id":"b","type":"select","select":{"name":"支出","color":"red"}},
               "分類":{"id":"c","type":"rich_text","rich_text":[{"plain_text":"餐飲/午餐"}]},
               "帳戶":{"id":"d","type":"rich_text","rich_text":[]},
               "日期":{"id":"e","type":"date","date":{"start":"2026-11-17","end":null,"time_zone":null}},
               "備註":{"id":"f","type":"rich_text","rich_text":[]},
               "已匯入":{"id":"g","type":"checkbox","checkbox":false}
             }}
            """.trimIndent(),
        )
        val r = NotionRows.parse(page, taipei)
        assertEquals("abc-123", r.pageId)
        assertEquals("午餐", r.title)
        assertEquals(120.0, r.amount)
        assertEquals("支出", r.type)
        assertEquals("餐飲/午餐", r.category)
        assertNull(r.account)
        assertEquals(LocalDate.of(2026, 11, 17), r.date)
        assertNull(r.note)
        // 17:30Z = 台灣隔天 01:30
        assertEquals(LocalDate.of(2026, 11, 17), r.createdDate)
    }

    @Test
    fun titleOnlyRowAndOtherTitleName() {
        val page = JSONObject(
            """
            {"object":"page","id":"p2","created_time":"2026-11-17T03:00:00.000Z",
             "properties":{
               "Name":{"id":"title","type":"title","title":[{"plain_text":"昨天加油 1500 刷卡"}]},
               "金額":{"id":"a","type":"number","number":null},
               "日期":{"id":"e","type":"date","date":{"start":"2026-11-16T21:00:00.000+08:00"}}
             }}
            """.trimIndent(),
        )
        val r = NotionRows.parse(page, taipei)
        assertEquals("昨天加油 1500 刷卡", r.title)
        assertNull(r.amount)
        assertEquals(LocalDate.of(2026, 11, 16), r.date)
    }

    @Test
    fun amountWrittenAsText() {
        val page = JSONObject("""{"id":"p3","properties":{"金額":{"type":"rich_text","rich_text":[{"plain_text":"NT$1,280"}]}}}""")
        assertEquals(1280.0, NotionRows.parse(page, taipei).amount)
    }
}
