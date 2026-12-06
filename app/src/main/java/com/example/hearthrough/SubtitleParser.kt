package com.example.hearthrough

data class SubtitleParagraph(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

/**
 * LRC（Lyrics）字幕解析器。
 *
 * LRC 格式只记录每句歌词的开始时间，例如 `[01:23.45]某句歌词`，没有结束时间字段。
 * 为了兼容应用内的分段播放与段落切换，解析时会用“下一句的开始时间”推导当前句的结束时间，
 * 最后一句使用传入的音频总时长（若有效）或一个默认时长。
 *
 * 注意：endMs 只是内部派生值，不会被写回 LRC 文件。
 */
object SubtitleParser {

    /** 句子起始时间的最小精度（毫秒）。解析、显示与 AB 定位均以 1ms 为准。 */
    const val TIMESTAMP_PRECISION_MS = 1L

    // 匹配 LRC 时间标签，例如 [01:23.45] / [01:23.456] / [123:45.6] / [01:23]
    private val TIME_TAG = Regex("\\[(\\d{1,4}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]")

    private const val DEFAULT_TAIL_MS = 5_000L
    private const val MIN_DURATION_MS = 200L

    private data class Cue(val startMs: Long, val text: String)

    fun parse(raw: String, totalDurationMs: Long = 0L): List<SubtitleParagraph> {
        if (raw.isBlank()) return emptyList()

        val cues = mutableListOf<Cue>()
        val lines = raw.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val tags = TIME_TAG.findAll(trimmed).toList()
            // 元数据标签（如 [ti:]、[ar:]）或普通文本行不含数字时间标签，直接忽略
            if (tags.isEmpty()) continue
            // 同一行多个连续时间标签时，歌词文本位于最后一个标签之后
            val text = trimmed.substring(tags.last().range.last + 1).trim()
            if (text.isEmpty()) continue
            // 一行多个时间标签时，同一句文本会出现在多个时间点
            for (tag in tags) {
                cues.add(Cue(toMillis(tag.groupValues), text))
            }
        }
        if (cues.isEmpty()) return emptyList()

        cues.sortBy { it.startMs }
        val result = ArrayList<SubtitleParagraph>(cues.size)
        for (index in cues.indices) {
            val start = cues[index].startMs
            val end = when {
                index < cues.lastIndex -> cues[index + 1].startMs
                totalDurationMs > start -> totalDurationMs
                else -> start + DEFAULT_TAIL_MS
            }
            result.add(
                SubtitleParagraph(
                    start,
                    end.coerceAtLeast(start + MIN_DURATION_MS),
                    cues[index].text
                )
            )
        }
        return result
    }

    private fun toMillis(values: List<String>): Long {
        val minutes = values.getOrNull(1)?.toLongOrNull() ?: 0L
        val seconds = values.getOrNull(2)?.toLongOrNull() ?: 0L
        val fraction = values.getOrNull(3).orEmpty()
        // 毫秒片段：缺省为 0；`5` 视为 500ms，`45` 视为 450ms，`456` 视为 456ms。
        val millis = if (fraction.isEmpty()) {
            0L
        } else {
            (fraction + "000").substring(0, 3).toLongOrNull() ?: 0L
        }
        return minutes * 60_000L + seconds * 1_000L + millis
    }
}
