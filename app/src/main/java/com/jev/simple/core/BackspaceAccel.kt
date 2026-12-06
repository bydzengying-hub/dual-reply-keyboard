package com.jev.simple.core

/**
 * 顶栏 `⌫` 删除键长按加速策略：
 *   - 轻点/长按前段（tick < 14）：每次删除 1 个逻辑字符（遇到 emoji 等 UTF-16 代理对按 2 char 删完整）；
 *   - 长按超 ~1.2 秒（tick >= 14）：重复间隔提速至 45ms：
 *     - 跳过末尾连续空白后向前扫描到最近空白/标点词界（最多 8 个 char）；
 *     - 若未遇到词界（如长串无空格字母、或连续中文句子），固定每次删除 3 个 char；
 *     - 所有切分均校验 UTF-16 代理对边界，绝不截断半个 emoji。
 */
object BackspaceAccel {
    const val INITIAL_DELAY_MS = 350L
    const val NORMAL_INTERVAL_MS = 60L
    const val FAST_INTERVAL_MS = 45L
    const val FAST_THRESHOLD_TICKS = 14
    private const val MAX_WORD_DELETE = 8
    private const val FALLBACK_CHUNK_DELETE = 3

    private val PUNCTUATION = charArrayOf(
        ',', '.', '!', '?', ';', ':', '(', ')', '[', ']', '{', '}', '"', '\'', '-', '/',
        '，', '。', '！', '？', '；', '：', '、', '（', '）', '【', '】', '《', '》', '“', '”',
    )

    fun intervalMs(tick: Int): Long =
        if (tick >= FAST_THRESHOLD_TICKS) FAST_INTERVAL_MS else NORMAL_INTERVAL_MS

    fun computeDeleteCount(textBeforeCursor: String, tick: Int): Int {
        if (textBeforeCursor.isEmpty()) return 0

        if (tick < FAST_THRESHOLD_TICKS) {
            return singleCharStep(textBeforeCursor, textBeforeCursor.length)
        }

        val len = textBeforeCursor.length
        var idx = len

        // 1) 先越过末尾连续空白
        while (idx > 0 && textBeforeCursor[idx - 1].isWhitespace()) {
            idx -= 1
        }
        val skippedWhitespace = len - idx
        if (skippedWhitespace > 0) {
            if (idx == 0) return minOf(len, MAX_WORD_DELETE)
            val (wordStart, hitBoundary) = scanWordBoundary(textBeforeCursor, idx)
            val total = len - wordStart
            val rawCount = if (hitBoundary && total in 1..MAX_WORD_DELETE) {
                total
            } else {
                minOf(len, FALLBACK_CHUNK_DELETE + skippedWhitespace).coerceAtMost(MAX_WORD_DELETE)
            }
            return adjustSurrogateBoundary(textBeforeCursor, rawCount)
        }

        // 2) 末尾是标点：删连续标点块（最多 3 个），不误吞前面文字
        if (isPunctuation(textBeforeCursor[len - 1])) {
            var pIdx = len - 1
            while (pIdx > 0 && isPunctuation(textBeforeCursor[pIdx - 1]) && (len - pIdx) < FALLBACK_CHUNK_DELETE) {
                pIdx -= 1
            }
            return adjustSurrogateBoundary(textBeforeCursor, (len - pIdx).coerceAtLeast(1))
        }

        // 3) 扫描到最近空白或标点作为词界；无词界（如中文长句或超长词）按 FALLBACK_CHUNK_DELETE=3 快删
        val (boundaryIdx, hitBoundary) = scanWordBoundary(textBeforeCursor, len)
        val wordLen = len - boundaryIdx
        val rawCount = if (hitBoundary && wordLen in 1..MAX_WORD_DELETE) {
            wordLen
        } else {
            FALLBACK_CHUNK_DELETE.coerceAtMost(len)
        }
        return adjustSurrogateBoundary(textBeforeCursor, rawCount)
    }

    /**
     * 向前最多扫描 MAX_WORD_DELETE 个 char，返回 Pair(词起点索引, 是否命中了空白/标点词界)。
     */
    private fun scanWordBoundary(text: String, endIdx: Int): Pair<Int, Boolean> {
        var idx = endIdx
        while (idx > 0 && (endIdx - idx) < MAX_WORD_DELETE) {
            val c = text[idx - 1]
            if (c.isWhitespace() || isPunctuation(c)) {
                return idx to true
            }
            idx -= 1
        }
        if (idx > 0 && (endIdx - idx) == MAX_WORD_DELETE) {
            val prev = text[idx - 1]
            if (prev.isWhitespace() || isPunctuation(prev)) {
                return idx to true
            }
        }
        return idx to false
    }

    private fun isPunctuation(c: Char): Boolean = PUNCTUATION.contains(c)

    private fun singleCharStep(text: String, endExclusive: Int): Int {
        if (endExclusive >= 2) {
            val low = text[endExclusive - 1]
            val high = text[endExclusive - 2]
            if (Character.isLowSurrogate(low) && Character.isHighSurrogate(high)) {
                return 2
            }
        }
        return 1
    }

    private fun adjustSurrogateBoundary(text: String, deleteCount: Int): Int {
        val len = text.length
        var start = (len - deleteCount).coerceAtLeast(0)
        // 若切点刚好落在高代理 + 低代理中间（start 指向低代理），往前扩展 1 位完整删掉整个代理对
        if (start > 0 && start < len &&
            Character.isLowSurrogate(text[start]) &&
            Character.isHighSurrogate(text[start - 1])
        ) {
            start -= 1
        }
        return (len - start).coerceAtLeast(1)
    }
}
