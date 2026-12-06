package tw.dailyledger.notion

import tw.dailyledger.data.Account
import tw.dailyledger.data.Category
import tw.dailyledger.domain.LedgerMatcher
import tw.dailyledger.domain.QuickParse
import java.time.LocalDate
import kotlin.math.roundToLong

/** 收件匣的一列換算成帳目的結果。匯入（NotionSync）和讀回修改（NotionMirror）用同一套規則 */
sealed interface InboxMapping {
    data class Fields(
        val type: Int,
        /** 金額（分） */
        val amount: Long,
        val account: Account,
        val category: Category?,
        val day: LocalDate,
        val note: String,
    ) : InboxMapping

    /** 找不到金額，或金額不合理 */
    data object NoAmount : InboxMapping

    /** App 裡沒有可用的帳戶 */
    data object NoAccount : InboxMapping

    companion object {
        /** 換算規則會改變既有帳目時提高版本，讓下次同步重新換算舊資料。 */
        const val VERSION = 2

        /** 備註最多存這麼多字 */
        const val NOTE_MAX = 100

        /**
         * [defaultAccountId]：這一列沒寫帳戶、文字裡也對不到帳戶時用的帳戶。
         * 匯入時是上次用的帳戶；讀回修改時是這筆帳原本的帳戶。
         */
        fun of(
            row: InboxRow,
            matcher: LedgerMatcher,
            defaultAccountId: Long,
            today: LocalDate,
            requireNamedAccount: Boolean = false,
        ): InboxMapping {
            val created = row.createdDate ?: today
            val parsed = QuickParse.parse(row.title, created)
            val amount = row.amount ?: parsed.amount
            if (amount == null || !(amount > 0) || amount > 1e10) return NoAmount
            val type = matcher.type(row.type, parsed.income, row.text)
            val category = matcher.category(type, row.category, row.text)
            val account = if (requireNamedAccount) row.account?.let(matcher::accountByExactName)
                else matcher.account(row.account, row.text, defaultAccountId)
            if (account == null) return NoAccount
            val note = row.note ?: if (row.amount != null) row.title else matcher.note(parsed.rest, category, account)
            return Fields(
                type = type,
                amount = (amount * 100).roundToLong(),
                account = account,
                category = category,
                day = row.date ?: parsed.date ?: created,
                note = note.take(NOTE_MAX),
            )
        }
    }
}
