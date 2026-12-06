package tw.dailyledger.notion

import tw.dailyledger.data.Freq
import tw.dailyledger.data.Template
import tw.dailyledger.domain.LedgerMatcher
import java.time.LocalDate

internal sealed interface NotionSchedule {
    data class Valid(val template: Template) : NotionSchedule
    data class Invalid(val message: String) : NotionSchedule

    companion object {
        fun from(row: InboxRow, matcher: LedgerMatcher, today: LocalDate, bookId: Long, tagId: Long): NotionSchedule {
            if (row.operation != InboxSchema.SCHEDULE) return Invalid("「操作」請選「固定收支」")
            val freq = Freq.labels.indexOf(row.frequency)
            if (freq < 0) return Invalid("請選擇有效的「頻率」")
            val start = row.date ?: return Invalid("請在「日期」填首次記帳日")
            if (row.title.isBlank()) return Invalid("請填「名稱」")
            if (row.type != "支出" && row.type != "收入") return Invalid("「類型」請選「支出」或「收入」")
            if (row.amount == null) return Invalid("請在「金額」填每期金額")
            return when (val fields = InboxMapping.of(row, matcher, 0, today, requireNamedAccount = true)) {
                InboxMapping.NoAmount -> Invalid("請在「金額」填有效的每期金額")
                InboxMapping.NoAccount -> Invalid("「帳戶」請填 App 裡唯一且可使用的帳戶全名")
                is InboxMapping.Fields -> {
                    if (fields.amount <= 0L) return Invalid("每期金額至少為 0.01")
                    Valid(
                        Template(
                            bookId = bookId, name = row.title, type = fields.type, amount = fields.amount,
                            accountId = fields.account.id, categoryId = fields.category?.id,
                            note = row.note?.let { fields.note }.orEmpty(), tagIds = tagId.toString(),
                            freq = freq, startDay = start.toEpochDay(),
                        ),
                    )
                }
            }
        }
    }
}
