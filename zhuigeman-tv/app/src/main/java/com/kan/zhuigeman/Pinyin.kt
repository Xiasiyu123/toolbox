package com.kan.zhuigeman

import java.nio.charset.Charset

/** 剧名拼音首字母：GB2312 一级字库按拼音排序，用区位码区间判定首字母，覆盖常用字。 */
object Pinyin {
    private val bounds = intArrayOf(
        1601, 1637, 1833, 2078, 2274, 2302, 2433, 2594, 2787, 3106,
        3212, 3472, 3635, 3722, 3730, 3858, 4027, 4086, 4390, 4558,
        4684, 4925, 5249, 5589)
    private const val letters = "abcdefghjklmnopqrstwxyz"
    private val gb: Charset? = try { Charset.forName("GB2312") } catch (e: Exception) { null }

    fun initialOf(ch: Char): Char {
        if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9') return ch.lowercaseChar()
        val cs = gb ?: return ch
        val b = ch.toString().toByteArray(cs)
        if (b.size != 2) return ch
        val code = ((b[0].toInt() and 0xFF) - 160) * 100 + ((b[1].toInt() and 0xFF) - 160)
        if (code < bounds[0] || code >= bounds.last()) return ch
        for (i in letters.indices) if (code >= bounds[i] && code < bounds[i + 1]) return letters[i]
        return ch
    }

    /** 如「斗破苍穹」-> "dpcq"；非汉字保留小写原字符。 */
    fun initials(name: String): String = buildString {
        for (ch in name) {
            val i = initialOf(ch)
            if (i in 'a'..'z' || i in '0'..'9') append(i) // 去标点/空格，只留首字母串
        }
    }

    /** 精确匹配分：只认剧名首字母串以查询为前缀（全串相等最高），不对上返回 0 过滤掉；
     *  不做包含/模糊匹配，避免搜出无关剧。排序：全串相等 > 首字母串越短越靠前。 */
    fun score(name: String, query: String): Int {
        val q = query.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }
        if (q.isEmpty()) return 0
        val ini = initials(name)
        return when {
            ini == q -> 1000
            ini.startsWith(q) -> 500 - ini.length
            else -> 0
        }
    }
}
