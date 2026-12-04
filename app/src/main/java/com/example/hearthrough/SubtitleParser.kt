package com.example.hearthrough

data class SubtitleParagraph(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

object SubtitleParser {

    const val SEGMENT_MARKER = "---分段标记---"

    private val TIME_LINE = Regex(
        "(\\d{1,2}):(\\d{2}):(\\d{2})[,.]?(\\d{1,3})\\s*-->\\s*" +
            "(\\d{1,2}):(\\d{2}):(\\d{2})[,.]?(\\d{1,3})"
    )

    private const val AUTO_GAP_MS = 1_200L
    private const val AUTO_MAX_MS = 12_000L
    private const val AUTO_MAX_CHARS = 160

    private data class Cue(val startMs: Long, val endMs: Long, val text: String)

    fun parse(raw: String): List<SubtitleParagraph> {
        if (raw.isBlank()) return emptyList()

        val groups = mutableListOf<MutableList<Cue>>()
        var currentGroup = mutableListOf<Cue>()
        var markerSeen = false
        var start = 0L
        var end = 0L
        var buffer: StringBuilder? = null

        fun flushCue() {
            val text = buffer?.toString()?.trim().orEmpty()
            buffer = null
            if (text.isNotEmpty()) {
                currentGroup.add(Cue(start, end.coerceAtLeast(start + 200L), text))
            }
        }

        val lines = raw.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed == SEGMENT_MARKER) {
                flushCue()
                markerSeen = true
                if (currentGroup.isNotEmpty()) {
                    groups.add(currentGroup)
                    currentGroup = mutableListOf()
                }
                continue
            }
            val match = TIME_LINE.find(trimmed)
            if (match != null) {
                flushCue()
                start = toMillis(match.groupValues, 1)
                end = toMillis(match.groupValues, 5)
                buffer = StringBuilder()
                continue
            }
            if (trimmed.isEmpty()) {
                flushCue()
                continue
            }
            val active = buffer
            if (active != null) {
                if (active.isNotEmpty()) active.append('\n')
                active.append(trimmed)
            }
        }
        flushCue()
        if (currentGroup.isNotEmpty()) {
            groups.add(currentGroup)
        }

        val paragraphs = if (markerSeen) {
            groups.mapNotNull { group -> toParagraph(group) }
        } else {
            autoGroup(groups.flatten())
        }
        return paragraphs
    }

    private fun autoGroup(cues: List<Cue>): List<SubtitleParagraph> {
        if (cues.isEmpty()) return emptyList()
        val result = mutableListOf<SubtitleParagraph>()
        var group = mutableListOf<Cue>()

        fun flush() {
            if (group.isNotEmpty()) {
                toParagraph(group)?.let { result.add(it) }
                group = mutableListOf()
            }
        }

        for (cue in cues) {
            if (group.isNotEmpty()) {
                val first = group.first()
                val last = group.last()
                val chars = group.sumOf { it.text.length }
                val tooFar = cue.startMs - last.endMs > AUTO_GAP_MS
                val tooLong = cue.endMs - first.startMs > AUTO_MAX_MS
                val tooWide = chars + cue.text.length > AUTO_MAX_CHARS
                if (tooFar || tooLong || tooWide) {
                    flush()
                }
            }
            group.add(cue)
        }
        flush()
        return result
    }

    private fun toParagraph(cues: List<Cue>): SubtitleParagraph? {
        if (cues.isEmpty()) return null
        val text = cues.joinToString(" ") { it.text }.trim()
        if (text.isEmpty()) return null
        val start = cues.first().startMs
        val end = cues.maxOf { it.endMs }.coerceAtLeast(start + 200L)
        return SubtitleParagraph(start, end, text)
    }

    private fun toMillis(values: List<String>, offset: Int): Long {
        val hours = values[offset].toLongOrNull() ?: 0L
        val minutes = values[offset + 1].toLongOrNull() ?: 0L
        val seconds = values[offset + 2].toLongOrNull() ?: 0L
        val millis = (values[offset + 3] + "000").substring(0, 3).toLongOrNull() ?: 0L
        return hours * 3_600_000L + minutes * 60_000L + seconds * 1_000L + millis
    }
}
