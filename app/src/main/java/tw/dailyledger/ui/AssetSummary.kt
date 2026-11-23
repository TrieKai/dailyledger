package tw.dailyledger.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import tw.dailyledger.AccountState
import tw.dailyledger.domain.currencyInfo
import tw.dailyledger.formatMoney
import kotlin.math.abs

/**
 * [R3C] 資產分頁與報表›資產共用的資產負債算法，兩頁的「資產／負債／淨資產」一定一樣。
 *
 * - counted：計入淨資產的帳戶（沒有停用、沒有勾「不計入資產」）
 * - 分法：每個帳戶換算成本位幣後的餘額，正的算資產、負的算負債（不看帳戶類型；
 *   例如現金帳戶透支 -5,000 算負債 5,000，信用卡溢繳 +300 算資產 300）
 * - assets ≥ 0、debts ≤ 0（負數），net = assets + debts，都是本位幣（分）
 * - missingRates：換算時缺匯率、被 Fx.convert 暫用 1:1 的幣別
 */
data class AssetSummary(
    val counted: List<AccountState>,
    val assets: Long,
    val debts: Long,
    val missingRates: Set<String>,
) {
    val net: Long get() = assets + debts
}

/** [R3C] 見 [AssetSummary] */
fun assetSummary(states: List<AccountState>, lk: Lookup): AssetSummary {
    val counted = states.filter { !it.account.archived && !it.account.excludeFromTotal }
    var assets = 0L
    var debts = 0L
    counted.forEach { st ->
        val v = lk.toBase(st.balance, st.account.currency)
        if (v > 0) assets += v else debts += v
    }
    // Fx.convert：TWD 固定是 1，其他幣別要在 rates 裡；缺了就直接回傳原金額（等於 1:1）
    fun hasRate(c: String) = c == "TWD" || c in lk.rates
    val missing = buildSet {
        fun need(from: String, to: String) {
            if (from == to) return
            if (!hasRate(from)) add(from)
            if (!hasRate(to)) add(to)
        }
        counted.forEach { st ->
            need(st.account.currency, lk.base)
            st.holdings.forEach { hv -> need(hv.currency, st.account.currency) }
        }
    }
    return AssetSummary(counted, assets, debts, missing)
}

/** [R3C] 本位幣金額一律帶幣別符號（例如「NT$1,234」「-NT$500」），放在外幣金額下面對照用 */
fun baseMoneyLabel(cents: Long, base: String): String =
    (if (cents < 0) "-" else "") + currencyInfo(base).symbol + formatMoney(abs(cents))

/** [R3C] 缺匯率提示列（資產分頁、報表›資產共用）：點一下到「匯率與股價」更新或自己輸入 */
@Composable
fun MissingRatesNotice(missing: Set<String>, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "更新匯率", onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(
            "缺少${missing.joinToString("、") { currencyInfo(it).name }}匯率，淨資產暫時用 1:1 計算。點這裡更新匯率或自己輸入。",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
    }
}
