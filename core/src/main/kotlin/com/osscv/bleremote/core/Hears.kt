package com.osscv.bleremote.core

import java.util.Locale

/**
 * Lets the parsers of the app, which know English words, understand Chinese as well: it puts
 * what was said or typed into those words ("从模式3开始，慢慢变强，最多20分钟" becomes
 * "start at mode 3, build up gradually stronger, at most 20 min"). This works whatever
 * language the app is in. Text without Chinese stays as it is.
 */
object Hears {

    fun isChinese(text: String): Boolean = text.any(::isChinese)

    private fun isChinese(c: Char) = c in '\u4e00'..'\u9fff'

    /** [text] in the words the parsers know. Characters that mean nothing here stay, each as a word of its own. */
    fun english(text: String): String {
        if (!isChinese(text)) return text
        var s = plain(text)
        whole[s.trim { !it.isLetterOrDigit() }]?.let { return it }
        for ((pattern, change) in patterns) s = pattern.replace(s, change)
        return words(s).replace(Regex(" +([,.!?:;])"), "$1").replace(Regex("\\s+"), " ").trim()
    }

    /** [text] with spaces around [names] and between Chinese and other writing. */
    fun apart(text: String, names: List<String> = emptyList()): String {
        if (!isChinese(text)) return text
        var s = text
        for (name in names.filter { it.length >= 2 && isChinese(it) }.sortedByDescending { it.length }) s = s.replace(name, " $name ")
        return s.replace(Regex("(?<=[\\u4e00-\\u9fff，。！？、：；])(?=[A-Za-z])|(?<=[A-Za-z])(?=[\\u4e00-\\u9fff，。！？、：；])"), " ")
    }

    /** For showing: between Chinese and Latin letters or digits belongs a space. */
    fun spaced(text: String): String = NEIGHBOURS.replace(text, " ")

    private val NEIGHBOURS = Regex("(?<=[\\u4e00-\\u9fff])(?=[A-Za-z0-9])|(?<=[A-Za-z0-9%])(?=[\\u4e00-\\u9fff])")

    // --- Before the word list ---

    private const val TRADITIONAL = "強點輕鐘開關結繼續暫讓個時間變換聲別壓無隨機難過動嗎這樣還設場幫給節後長紅燈夠適數級檔擋為從對舊雙單緊張煩啟頻傳錄歷戶貓實際視樂遊戲選擇誰護應該會沒們來兩幾週絕決論計畫鬧鈴醫熱溫緩漸穩勻恆見覺體裝備"
    private const val SIMPLIFIED = "强点轻钟开关结继续暂让个时间变换声别压无随机难过动吗这样还设场帮给节后长红灯够适数级档挡为从对旧双单紧张烦启频传录历户猫实际视乐游戏选择谁护应该会没们来两几周绝决论计划闹铃医热温缓渐稳匀恒见觉体装备"

    /** Simplified characters and plain marks. */
    private fun plain(text: String): String = buildString {
        for (c in text) {
            val at = TRADITIONAL.indexOf(c)
            append(
                when {
                    at >= 0 -> SIMPLIFIED[at]
                    c in '０'..'９' -> '0' + (c - '０')
                    c == '，' || c == '、' -> ','
                    c == '。' -> '.'
                    c == '；' || c == '\n' -> ';'
                    c == '：' -> ':'
                    c == '？' -> '?'
                    c == '！' -> '!'
                    c == '～' || c == '—' || c == '–' -> '-'
                    else -> c
                },
            )
        }
    }

    /** A single word can mean more than the same word in a sentence. "听" is how "停" is often misheard: better to stop once too often. */
    private val whole = mapOf(
        "听" to "stop", "挺" to "stop", "婷" to "stop", "亭" to "stop", "庭" to "stop", "廷" to "stop",
        "对" to "yes", "成" to "yes", "强" to "stronger", "轻" to "softer", "弱" to "softer", "快" to "faster", "慢" to "slower",
        "上" to "up", "下" to "down", "大" to "stronger", "小" to "softer", "红" to "red",
    )

    private const val DIGITS = "零一二三四五六七八九"
    /** A number in digits or in Chinese. */
    private const val N = "(\\d+(?:\\.\\d+)?|[零一二两三四五六七八九十百]+)"
    /** A single level. */
    private const val L = "([1-9]|[一二三四五六七八九])(?![\\d零一二两三四五六七八九十百.])"

    /** "二十五" = 25; null when it is no number. */
    internal fun number(text: String): Double? {
        text.toDoubleOrNull()?.let { return it }
        if (text.isEmpty()) return null
        if (text.none { it == '十' || it == '百' }) {
            // "三零" is read out digit by digit.
            return text.map { digit(it) ?: return null }.joinToString("").toDoubleOrNull()
        }
        var total = 0
        var part = -1
        for (c in text) when (c) {
            '百' -> { total += (if (part < 0) 1 else part) * 100; part = -1 }
            '十' -> { total += (if (part < 0) 1 else part) * 10; part = -1 }
            else -> part = digit(c) ?: return null
        }
        return (total + part.coerceAtLeast(0)).toDouble()
    }

    private fun digit(c: Char): Int? = if (c == '两') 2 else DIGITS.indexOf(c).takeIf { it >= 0 }

    private fun n(text: String): String = number(text)?.let { if (it == it.toInt().toDouble()) it.toInt().toString() else it.toString() } ?: text

    private fun minutes(value: Double) = if (value == value.toInt().toDouble()) " ${value.toInt()} min " else " ${(value * 60).toInt()} s "

    private fun rule(pattern: String, change: (List<String>) -> String): Pair<Regex, (MatchResult) -> CharSequence> =
        Regex(pattern, RegexOption.IGNORE_CASE) to { m -> change(m.groupValues) }

    /** The things a word list cannot do: numbers with units, ranges, and what Chinese puts in another order. */
    private val patterns: List<Pair<Regex, (MatchResult) -> CharSequence>> = listOf(
        rule("(?:轮流|交替|轮换)(?:进行|播放|着来|来|变化)?") { " alternating " },
        rule("(上|下)一(?:步|个|首|条|次|项)") { g -> if (g[1] == "下") " next " else " previous " },
        rule("(?<!开)关(?:了|吧|啊|呀)?\\s*[.!]*\\s*$") { " stop " },
        // Times of day before lengths: "晚上十点半", "7点", "下午3点20分", "晚上10:30".
        rule("(凌晨|清晨|早上|早晨|上午|中午|下午|傍晚|晚上|今晚|明早|明晚|夜里|半夜|深夜)?\\s*(?:$N\\s*[点點](?!心|子|儿|点|击|燃)\\s*(?:(半)|(?:(?:过|零)?$N\\s*(分|刻))|$N(?!\\s*(?:分钟|秒|次|级|档))|(?:钟|整)?)(?:钟|整)?|(\\d{1,2}):(\\d{2}))", ::clock),
        // Lengths.
        rule("(?:$N\\s*个?)半\\s*(?:小时|钟头)|半\\s*个?\\s*(?:小时|钟头)") { g -> minutes(((number(g[1]) ?: 0.0) + 0.5) * 60) },
        rule("$N\\s*个?\\s*(?:小时|钟头)\\s*半") { g -> minutes(((number(g[1]) ?: 0.0) + 0.5) * 60) },
        rule("$N?\\s*刻钟") { g -> minutes((number(g[1]) ?: 1.0) * 15) },
        rule("$N\\s*(?:分钟|分)\\s*半(?:钟)?|半\\s*分钟") { g -> " ${(((number(g[1]) ?: 0.0) + 0.5) * 60).toInt()} s " },
        rule("$N\\s*个?\\s*(?:小时|钟头)") { g -> " ${n(g[1])} hours " },
        rule("$N\\s*(?:分钟|分(?!之|别|开|成|段))") { g -> " ${n(g[1])} min " },
        rule("$N\\s*秒钟?") { g -> " ${n(g[1])} s " },
        rule("几\\s*秒钟?") { " 5 s " },
        rule("(?:每|每隔)一?(分钟|秒钟?|个?小时)") { g -> if (g[1].startsWith("分")) " every 1 min " else if (g[1].startsWith("秒")) " every 1 s " else " every 1 hours " },
        rule("(?:用时|耗时|历时|用|花)\\s*(?=\\d+(?:\\.\\d+)? (?:s|min|hours))") { " over " },
        // "10到30 s" is a range of times.
        rule("$N\\s*(?:到|至|-)\\s*(\\d+(?:\\.\\d+)? (?:s|min|hours)\\b)") { g -> " ${n(g[1])} to ${g[2]} " },
        rule("(\\d+(?:\\.\\d+)? (?:s|min|hours))\\s*(?:以内|之内|以下|内)") { g -> " at most ${g[1]} " },
        rule("(?:不超过|(?:不要|别|不能|不许|不准|绝不|决不|绝不能|不可以|永远不要)超过)\\s*(?=\\d+(?:\\.\\d+)? (?:s|min|hours))") { " at most " },
        rule("(?:每|各)\\s*一?\\s*(?:次|个模式|个强度|个步骤|档|挡|级|步|段|个)\\s*(?:持续|停留|保持|播放|玩|用|,)*\\s*(\\d+(?:\\.\\d+)? (?:s|min|hours)\\b)|各\\s*(\\d+(?:\\.\\d+)? (?:s|min|hours)\\b)") { g -> " ${g[1]}${g[2]} each " },
        // "强30 s弱30 s": two steps.
        rule("(强|弱|轻|重|高|低|停|暂停|休息)\\s*(\\d+(?:\\.\\d+)? (?:s|min)) +(?=[强弱轻重高低停暂休模])") { g -> " ${g[1]} ${g[2]}, " },
        // "20 min后停" and "20 min后自动停止" are about when to end.
        rule("(\\d+(?:\\.\\d+)? (?:s|min|hours))\\s*(?:之后|以后|后)\\s*(?:自动)?(?:停止|停掉|停下来|停下|停|关掉|关闭|结束)") { g -> " auto stop ${g[1]} " },
        rule("(?:再|(?<![最至])多|加|延长)(?:玩|来|加|多|继续|播放|给我|延长)*\\s*(\\d+(?:\\.\\d+)? (?:min|hours)) ") { g -> " ${g[1]} more " },
        rule("(别|不要|不能|不许|不用|不必)再([强快])?") { g -> if (g[2].isEmpty()) g[1] else "${g[1]}更${g[2]}" },
        // Levels. "从3开始，每1 min 加一档，加到8":
        rule("(?:(?:从|由)?\\s*(?:模式|强度|等级|第)?\\s*$L\\s*(?:档|挡|级)?\\s*(?:开始|起)?\\s*,?)?\\s*(?:每|每隔|every)\\s*(\\d+(?:\\.\\d+)? (?:s|min|hours))\\s*(?:就)?(?:加|升|增加|提高|上升|调高)\\s*一?\\s*(?:个)?(?:模式|档|挡|级)?\\s*,?\\s*(?:一直|直到|直)?\\s*(?:加到|升到|调到|到)\\s*(?:模式|强度|第)?\\s*$L\\s*(?:档|挡|级)?") { g ->
            " ramp from ${if (g[1].isEmpty()) "1" else n(g[1])} to ${n(g[3])}, ${g[2]} each "
        },
        rule("(加|升|提高|增加|调高|增强|减|降低|调低|降|减少|减弱)\\s*(?:了)?\\s*([1-9]|[一二两三四五六七八九])\\s*(?:个)?(?:档|挡|级|个强度|个模式)") { g ->
            (if (n(g[2]) == "1") " " else " much ") + (if (g[1][0] in "加升提增" || g[1] == "调高") "more " else "less ")
        },
        rule("(?:在)?\\s*$L\\s*(?:档|挡|级)?\\s*(?:和|跟|与|到|至|-)\\s*$L\\s*(?:档|挡|级)?\\s*之间") { g -> " from ${n(g[1])} to ${n(g[2])} " },
        rule("(从|由)?\\s*(?:模式|强度|等级|第)?\\s*$L\\s*(?:档|挡|级)?\\s*(?:慢慢|渐渐|逐渐|逐步|一路|再)*\\s*(?:升到|降到|调到|爬到|加到|减到|增强到|增加到|减弱到|变到|推到|到|至|-)\\s*(?:模式|强度|等级|第)?\\s*$L\\s*(?:档|挡|级)?") { g -> (if (g[1].isEmpty()) " from " else " ramp from ") + "${n(g[2])} to ${n(g[3])} " },
        // "模式2、4、6"
        rule("(?:模式|强度|等级)\\s*$L(?:\\s*[,和跟与]\\s*$L)+(?! ?(?:s|min|hours))") { g -> Regex("[1-9一二三四五六七八九]").findAll(g[0]).joinToString(" ", " modes ", " ") { n(it.value) } },
        rule("(?:最高|最多|最大|最强|上限|封顶)\\s*(?:是|为|不超过|不要超过|只能到|只到|只能|到)?\\s*(?:模式|强度|等级|第)?\\s*$L\\s*(?:档|挡|级)?(?! ?(?:s|min|hours|次|遍|个))") { g -> " at most ${n(g[1])} " },
        rule("(?:模式|强度|等级|第)?\\s*$L\\s*(?:档|挡|级)?\\s*(?:以下|以内|之内|之下|封顶)") { g -> " at most ${n(g[1])} " },
        rule("(?:从|由)\\s*(?:模式|强度|等级|第)?\\s*$L\\s*(?:档|挡|级)?\\s*(?:开始|起步|启动|起)") { g -> " start at level ${n(g[1])} " },
        rule("(?:从|由)\\s*([^,.;:!?]{1,5}?)(?:的|地)?(?:强度|模式|力度)?\\s*(?:开始|起步)") { g -> " start ${g[1]} " },
        rule("(?:模式|强度|等级|级别|力度|档位)\\s*(?:是|为|到|:)?\\s*$L\\s*(?:档|挡|级)?") { g -> " mode ${n(g[1])} " },
        rule("第?\\s*$L\\s*(?:档|挡|级|号模式)") { g -> " mode ${n(g[1])} " },
        rule("(?:调到|调成|设为|设成|设到|换到|切到|开到|升到|降到|加到|减到|改成|改到|来到|跳到|去到)\\s*$L(?! ?(?:s|min|hours|次|遍|个))") { g -> " set to mode ${n(g[1])} " },
        rule("(?:每周|这周|本周|上周|今天|昨天|这个月|上个月)(?:过得|练得|用得|做得|的情况|的训练)?\\s*(?:怎么样|如何|怎样)") { " how was my week " },
        // Counting.
        rule("先\\s*([^,.;:!?先再问]{1,8}?)\\s*(?:后|再|然后)(?!来)\\s*") { g -> " ${g[1]} 然后 " },
        rule("(?:变化|变换|切换|变|换)\\s*一次") { " changes " },
        rule("(?:只要|就要|只想要|只玩|只)\\s*(?=\\d)") { " only " },
        rule("(?:重复|循环|来|播放|玩|做)?\\s*$N\\s*(?:次|遍|轮|回)") { g -> " repeat ${n(g[1])} times " },
        rule("(?:倒数第一|最后(?:一)?)\\s*(?:个|项|种|条)") { " the last one " },
        rule("第\\s*([1-6一二三四五六])\\s*(?:个|项|种|条)?") { g -> " the ${ORDINALS[(number(g[1]) ?: 1.0).toInt() - 1]} " },
        rule("(?:选项|选|答案)\\s*([1-6一二三四五六])(?!\\d)") { g -> " option ${n(g[1])} " },
        // Days: "周一", "周一到周三", "周一三五".
        rule("(?:周|星期|礼拜)([一二三四五六日天])\\s*(?:到|至|-)\\s*(?:周|星期|礼拜)?([一二三四五六日天])", ::daysBetween),
        rule("(?:周|星期|礼拜)([一二三四五六日天](?:[、,和跟]?[一二三四五六日天])*)(?!\\s*(?:次|遍|个))") { g -> g[1].mapNotNull { day(it) }.joinToString(" ", " ", " ") { DAYS[it] } },
        // Who may control.
        rule("让\\s*(?:别人|朋友|对方|他|她|ta|伴侣|对象|老公|老婆|男朋友|女朋友|男友|女友|我的?伴侣|我的?朋友|我的?对象|我的?老公|我的?老婆|我的?男朋友|我的?女朋友)\\s*(?:来|能|可以)?\\s*(?:控制|操控|遥控|加入)") { " let others control " },
    )

    private val ORDINALS = listOf("first", "second", "third", "fourth", "fifth", "sixth")
    private val DAYS = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
    private fun day(c: Char): Int? = if (c == '天') 6 else "一二三四五六日".indexOf(c).takeIf { it >= 0 }

    private fun daysBetween(g: List<String>): String {
        val a = day(g[1][0]) ?: return g[0]
        val b = day(g[2][0]) ?: return g[0]
        return generateSequence(a) { (it + 1) % 7 }.take((b - a + 7) % 7 + 1).joinToString(" ", " ", " ") { DAYS[it] }
    }

    private fun clock(g: List<String>): String {
        val part = g[1]
        val digits = g[7].isNotEmpty()
        val hour = if (digits) g[7].toInt() else (number(g[2]) ?: return g[0]).toInt()
        // "一点" alone is "a bit"; it is a time only with a part of the day, minutes or 钟.
        val exact = digits || g[3].isNotEmpty() || g[4].isNotEmpty() || g[6].isNotEmpty() || g[0].endsWith("钟") || g[0].endsWith("整")
        if (g[2] == "一" && part.isEmpty() && !exact) return g[0]
        val minute = when {
            digits -> g[8].toInt()
            g[3].isNotEmpty() -> 30
            g[4].isNotEmpty() -> (number(g[4]) ?: 0.0).toInt() * if (g[5] == "刻") 15 else 1
            g[6].isNotEmpty() -> (number(g[6]) ?: 0.0).toInt()
            else -> 0
        }
        if (hour > 24 || minute > 59) return g[0]
        val h = when (part) {
            "下午", "傍晚" -> if (hour in 1..11) hour + 12 else hour
            "晚上", "今晚", "明晚", "夜里", "半夜", "深夜" -> if (hour in 6..11) hour + 12 else if (hour == 12) 0 else hour
            "中午" -> if (hour in 1..3) hour + 12 else hour
            "凌晨" -> if (hour == 12) 0 else hour
            else -> hour
        } % 24
        val day = if (part == "明早" || part == "明晚") "tomorrow " else ""
        return " ${day}at $h:${minute.toString().padStart(2, '0')} "
    }

    // --- The word list ---

    private val list: Map<String, String> by lazy {
        val out = HashMap<String, String>()
        checkNotNull(Hears::class.java.getResourceAsStream("/lang/hear-zh.txt")).use { it.readBytes() }.decodeToString().lineSequence().forEach { line ->
            if (line.startsWith("#") || " = " !in line) return@forEach
            val english = line.substringBefore(" = ").let { if (it == "-") "" else it }
            // Entries are parted by spaces; "AI 模型" is written with and without one.
            for (word in line.substringAfter(" = ").split(' ')) if (isChinese(word)) out.putIfAbsent(word, english)
        }
        out
    }
    private val longest by lazy { list.keys.maxOf { it.length } }

    /** Takes the longest known word at each place; numbers become digits. */
    private fun words(s: String): String = buildString {
        var i = 0
        while (i < s.length) {
            if (!isChinese(s[i]) && !startsMixed(s, i)) {
                // Keep "10min" and names as they are, but apart from what is Chinese.
                if (i > 0 && isChinese(s[i - 1])) append(' ')
                append(s[i])
                if (i + 1 < s.length && isChinese(s[i + 1])) append(' ')
                i++
                continue
            }
            val length = (minOf(longest, s.length - i) downTo 1).firstOrNull { s.substring(i, i + it) in list }
            if (length != null) {
                append(' ').append(list.getValue(s.substring(i, i + length))).append(' ')
                i += length
                continue
            }
            var end = i
            while (end < s.length && (s[end] == '十' || s[end] == '百' || digit(s[end]) != null)) end++
            if (end > i) {
                append(' ').append(n(s.substring(i, end))).append(' ')
                i = end
            } else {
                append(' ').append(s[i]).append(' ')
                i++
            }
        }
    }

    /** "AI模型": a word that starts with Latin letters. */
    private fun startsMixed(s: String, i: Int): Boolean =
        s[i].isLetter() && (i == 0 || !s[i - 1].isLetter()) && (minOf(longest, s.length - i) downTo 2).any { s.substring(i, i + it) in list }

    /** Pairs of neighbouring characters, to compare Chinese texts, which have no spaces. */
    fun pairs(text: String): Set<String> =
        Regex("[\\u4e00-\\u9fff]{2,}").findAll(text.lowercase(Locale.ROOT)).flatMap { it.value.windowed(2) }.toSet()
}
