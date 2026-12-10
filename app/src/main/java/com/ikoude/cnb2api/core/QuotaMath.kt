package com.ikoude.cnb2api.core

import com.ikoude.cnb2api.data.Bucket
import com.ikoude.cnb2api.data.Ledger
import java.util.Locale

/** 额度文案与判定。数字全部由这里算，不让用户或界面自己拼。 */
object QuotaMath {

    fun remainPercent(c: Bucket?): Double? = c?.remainPercent

    fun isExhausted(ledger: Ledger?): Boolean = ledger?.credit?.exhausted == true

    fun noticeVars(account: String, ledger: Ledger?, threshold: Int): Map<String, String>? {
        val credit = ledger?.credit ?: return null
        if (credit.total <= 0) return null
        val consumed = credit.consumed
        // 先定 total/consumed 的显示值，remain 由两者相减得到，保证三数自洽。
        val totalText = num1(credit.total).toDoubleOrNull() ?: return null
        val consumedText = num1(consumed).toDoubleOrNull() ?: return null
        val remainText = num1((totalText - consumedText).coerceAtLeast(0.0))
        val percent = (consumed / credit.total * 100).coerceIn(0.0, 100.0)
        return mapOf(
            "account" to account,
            "unit" to "cr",
            "used" to num1(credit.used),
            "frozen" to num1(credit.frozen),
            "consumed" to num1(consumedText),
            "remain" to remainText,
            "total" to num1(totalText),
            "percent" to String.format(Locale.US, "%.2f", percent),
            "threshold" to num1(threshold.toDouble()),
        )
    }

    fun renderNotice(template: String, vars: Map<String, String>?): String {
        if (template.isBlank()) return ""
        return Regex("""\{(\w+)\}""").replace(template) { m ->
            val key = m.groupValues[1]
            if (vars != null && vars.containsKey(key)) vars[key]!! else m.value
        }
    }

    private fun num1(v: Double?): String {
        if (v == null) return "?"
        val r = kotlin.math.round(v * 10) / 10
        return if (r == r.toLong().toDouble()) r.toLong().toString() else String.format(Locale.US, "%.1f", r)
    }
}

/** 账号排序 / 路由策略。 */
object AccountPicker {
    data class CreditState(
        val usable: Boolean, val known: Boolean, val ratio: Double?,
        val belowFloor: Boolean, val exhausted: Boolean,
    )

    fun creditState(m: Monitor, floorPercent: Int): CreditState {
        val usable = m.url.isNotBlank() && m.reachable && !m.broken
        val credit = m.ledger?.credit
        // 只要拿到额度对象就算「已知」；ratio 在 total 无效时为 null。
        val known = credit != null
        val ratio = credit?.remainPercent
        // 额度明确为 0 也算不能接活：否则保底线设 0 时会把耗尽账号选出来，每轮先吃一次 402。
        val exhausted = credit != null && credit.remain <= 0.0
        return CreditState(usable, known, ratio, ratio != null && floorPercent > 0 && ratio < floorPercent, exhausted)
    }

    fun canServe(m: Monitor, floorPercent: Int): Boolean {
        val s = creditState(m, floorPercent)
        return s.usable && !s.belowFloor && !s.exhausted
    }

    /** 可用性打分：tier 越小越优先，left 越大越优先。 */
    private fun availability(m: Monitor, floorPercent: Int): Pair<Int, Double> {
        val s = creditState(m, floorPercent)
        return when {
            !s.usable -> 2 to -1.0
            s.belowFloor -> 1 to -1.0
            !s.known -> 0 to -1.0
            (m.ledger?.credit?.remain ?: 0.0) <= 0.0 -> 1 to -1.0
            else -> 0 to (m.ledger?.credit?.remain ?: 0.0).coerceAtLeast(0.0)
        }
    }

    /**
     * 按策略从候选里挑一个：credit 额度优先 / order 按顺序 / roundRobin 轮流。
     * roundRobin 返回本次选中的 identity，调用方存回下次用。
     */
    fun pickByRouting(
        list: List<Monitor>,
        floorPercent: Int,
        routing: String,
        rrLast: String,
    ): Pair<Monitor?, String> {
        val pool = list.filter { canServe(it, floorPercent) }
        if (pool.isEmpty()) return null to ""
        return when (routing) {
            "order" -> pool.first() to ""
            "roundRobin" -> {
                val at = if (rrLast.isBlank()) -1 else pool.indexOfFirst { it.identity == rrLast }
                val next = if (at >= 0) (at + 1) % pool.size else 0
                val chosen = pool[next]
                chosen to chosen.identity
            }
            else -> {
                val best = pool.sortedWith(
                    compareBy<Monitor> { availability(it, floorPercent).first }
                        .thenByDescending { availability(it, floorPercent).second },
                ).first()
                best to ""
            }
        }
    }

    /** 兼容旧调用：额度优先策略下的最佳账号。 */
    fun best(list: List<Monitor>, floorPercent: Int): Monitor? =
        pickByRouting(list, floorPercent, "credit", "").first
}
