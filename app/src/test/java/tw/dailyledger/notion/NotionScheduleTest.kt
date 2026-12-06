package tw.dailyledger.notion

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.dailyledger.data.Account
import tw.dailyledger.data.AccountType
import tw.dailyledger.data.Category
import tw.dailyledger.data.EntryType
import tw.dailyledger.data.Freq
import tw.dailyledger.domain.LedgerMatcher
import tw.dailyledger.domain.Recurrence
import tw.dailyledger.templateWithActiveState
import java.time.LocalDate
import java.time.ZoneId

class NotionScheduleTest {
    private val today = LocalDate.of(2026, 12, 6)
    private val taipei = ZoneId.of("Asia/Taipei")
    private val card = Account(id = 11, name = "信用卡", type = AccountType.CREDIT)
    private val wallet = Account(id = 12, name = "現金", type = AccountType.CASH)
    private val parking = Category(id = 7, name = "停車", emoji = "", color = 0, type = EntryType.EXPENSE)
    private val matcher = LedgerMatcher(listOf(parking), listOf(card, wallet))

    private val page = JSONObject(
        """
        {"id":"schedule-1","properties":{
          "名稱":{"type":"title","title":[{"plain_text":"停車月費"}]},
          "金額":{"type":"number","number":1500},
          "類型":{"type":"select","select":{"name":"支出"}},
          "帳戶":{"type":"rich_text","rich_text":[{"plain_text":"信用卡"}]},
          "操作":{"type":"select","select":{"name":"固定收支"}},
          "頻率":{"type":"select","select":{"name":"每月"}},
          "日期":{"type":"date","date":{"start":"2027-01-05"}}
        }}
        """.trimIndent(),
    )
    private val monthly get() = NotionRows.parse(page, taipei)

    private fun map(row: InboxRow, accounts: LedgerMatcher = matcher) =
        NotionSchedule.from(row, accounts, today, bookId = 3, tagId = 9)

    @Test
    fun monthlyScheduleUsesExplicitFirstPaymentDateAndExistingRecurrence() {
        val row = monthly
        val template = (map(row) as NotionSchedule.Valid).template
        assertFalse(row.isSingleEntry)
        assertEquals(3L, template.bookId)
        assertEquals("停車月費", template.name)
        assertEquals(150000L, template.amount)
        assertEquals(card.id, template.accountId)
        assertEquals(parking.id, template.categoryId)
        assertEquals("9", template.tagIds)
        assertEquals(Freq.MONTHLY, template.freq)
        val start = LocalDate.ofEpochDay(template.startDay)
        assertEquals(LocalDate.of(2027, 1, 5), start)
        assertEquals(LocalDate.of(2027, 2, 5), Recurrence.occurrence(start, template.freq, 1))
    }

    @Test
    fun weeklyScheduleRepeatsOnTheWeekdayOfItsFirstDate() {
        val firstMonday = LocalDate.of(2026, 12, 7)
        val row = monthly.copy(frequency = "每週", date = firstMonday, amount = 500.25, account = "現金", type = "收入")
        val template = (map(row) as NotionSchedule.Valid).template
        assertEquals(Freq.WEEKLY, template.freq)
        assertEquals(50025L, template.amount)
        assertEquals(wallet.id, template.accountId)
        assertEquals(EntryType.INCOME, template.type)
        assertEquals(firstMonday.toEpochDay(), template.startDay)
        assertEquals(firstMonday.plusWeeks(1), Recurrence.occurrence(firstMonday, template.freq, 1))
    }

    @Test
    fun legacyRowsRemainSingleEntriesAndIncompleteSchedulesDoNotFallBack() {
        val props = page.getJSONObject("properties")
        props.remove(InboxSchema.OPERATION)
        props.remove(InboxSchema.FREQUENCY)
        val legacy = NotionRows.parse(page, taipei)
        assertTrue(legacy.isSingleEntry)
        assertTrue(InboxMapping.of(legacy, matcher, wallet.id, today) is InboxMapping.Fields)

        val incomplete = legacy.copy(frequency = "每月")
        assertFalse(incomplete.isSingleEntry)
        assertTrue(map(incomplete) is NotionSchedule.Invalid)
        assertTrue(map(legacy.copy(operation = "固定收支")) is NotionSchedule.Invalid)
    }

    @Test
    fun incompleteDatesInvalidAmountsAndUnclearAccountsAreRejected() {
        for (row in listOf(
            monthly.copy(date = null),
            monthly.copy(amount = null),
            monthly.copy(amount = 0.001),
            monthly.copy(account = "卡"),
            monthly.copy(account = null),
            monthly.copy(frequency = "每三週"),
        )) {
            assertTrue(row.toString(), map(row) is NotionSchedule.Invalid)
        }
        val ambiguous = LedgerMatcher(listOf(parking), listOf(card, card.copy(id = 13)))
        assertTrue(map(monthly, ambiguous) is NotionSchedule.Invalid)
    }

    @Test
    fun scheduleColumnsOfferTheAppFrequencies() {
        val columns = InboxSchema.allColumns()
        val operation = columns.getJSONObject(InboxSchema.OPERATION).getJSONObject("select").getJSONArray("options")
        val frequency = columns.getJSONObject(InboxSchema.FREQUENCY).getJSONObject("select").getJSONArray("options")
        assertEquals(
            listOf(InboxSchema.SCHEDULE, InboxSchema.PAUSE_SCHEDULE, InboxSchema.RESUME_SCHEDULE),
            (0 until operation.length()).map { operation.getJSONObject(it).getString("name") },
        )
        assertEquals(Freq.labels, (0 until frequency.length()).map { frequency.getJSONObject(it).getString("name") })
    }

    @Test
    fun pauseAndResumeNeedTheNameAndAcceptOptionalDisambiguation() {
        val pause = monthly.copy(operation = InboxSchema.PAUSE_SCHEDULE, amount = null, date = null)
        assertFalse(pause.isSingleEntry)
        assertEquals(
            NotionSchedule.SetActive("停車月費", false, EntryType.EXPENSE, "信用卡", Freq.MONTHLY),
            map(pause),
        )
        val resume = pause.copy(operation = InboxSchema.RESUME_SCHEDULE, frequency = null, type = null, account = null)
        assertEquals(NotionSchedule.SetActive("停車月費", true, null, null, null), map(resume))
        assertTrue(map(pause.copy(title = "")) is NotionSchedule.Invalid)
        assertTrue(map(pause.copy(frequency = "每三週")) is NotionSchedule.Invalid)
        assertTrue(map(pause.copy(type = "其他")) is NotionSchedule.Invalid)
    }

    @Test
    fun pausingPreservesProgressAndResumingSkipsPastMissedPeriods() {
        val first = today.minusWeeks(4)
        val template = (map(monthly.copy(date = first, frequency = "每週")) as NotionSchedule.Valid).template
            .copy(generatedCount = 1, lastDay = first.toEpochDay())
        val paused = templateWithActiveState(template, active = false, backfill = false, today = today)
        assertEquals(template.copy(active = false), paused)
        val resumed = templateWithActiveState(paused, active = true, backfill = false, today = today)
        assertEquals(template.copy(generatedCount = 4), resumed)
        assertEquals(today, Recurrence.occurrence(first, resumed.freq, resumed.generatedCount))
        assertEquals(template, templateWithActiveState(paused, active = true, backfill = true, today = today))
    }

    @Test
    fun upgradingAnInboxPreservesExistingSelectOptionsAndOnlyPatchesChangedColumns() {
        val properties = InboxSchema.scheduleColumns()
        properties.getJSONObject(InboxSchema.FREQUENCY).put("type", "select")
        val existing = JSONObject(
            """
            {"type":"select","select":{"options":[
              {"id":"create-id","name":"固定收支","color":"blue"},
              {"id":"custom-id","name":"自訂"}
            ]}}
            """.trimIndent(),
        )
        properties.put(InboxSchema.OPERATION, existing)
        val changes = InboxSchema.scheduleColumnUpdates(properties)
        assertEquals(listOf(InboxSchema.OPERATION), changes.keys().asSequence().toList())
        val updated = changes.getJSONObject(InboxSchema.OPERATION).getJSONObject("select").getJSONArray("options")
        assertEquals("create-id", updated.getJSONObject(0).getString("id"))
        assertEquals("custom-id", updated.getJSONObject(1).getString("id"))
        assertEquals(InboxSchema.PAUSE_SCHEDULE, updated.getJSONObject(2).getString("name"))
        assertEquals(InboxSchema.RESUME_SCHEDULE, updated.getJSONObject(3).getString("name"))
    }
}
