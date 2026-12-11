package com.example.hearthrough

import java.util.Locale
import kotlin.math.round

const val KEY_PLAYBACK_SPEED = "playback_speed"
const val MIN_PLAYBACK_SPEED = 0.25
const val MAX_PLAYBACK_SPEED = 2.0
const val SPEED_STEP = 0.25
val SUPPORTED_AUDIO_EXTENSIONS = listOf(".mp3")

/** 倍速标签（带 ×，用于 Toast 等提示）：保留必要小数位（0.25× / 0.5× / 1.0× / 2.0×）。 */
fun formatSpeedLabel(speed: Double): String {
    val trimmed = String.format(Locale.US, "%.2f", speed).trimEnd('0')
    return if (trimmed.endsWith('.')) "${trimmed}0×" else "$trimmed×"
}

/** 倍速显示（纯数字，如 1.0、0.5、1.75）：用于 + / - 按钮之间的速度文本。 */
fun formatSpeedDisplay(speed: Double): String {
    val trimmed = String.format(Locale.US, "%.2f", speed).trimEnd('0')
    return if (trimmed.endsWith('.')) "${trimmed}0" else trimmed
}

/** 倍速递增（+）：0.25× 步进，越界值先钳制回范围。 */
fun nextSpeedValue(speed: Double): Double {
    val stepped = (speed + SPEED_STEP).coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED)
    return round(stepped / SPEED_STEP) * SPEED_STEP
}

/** 倍速递减（-）：0.25× 步进，越界值先钳制回范围。 */
fun prevSpeedValue(speed: Double): Double {
    val stepped = (speed - SPEED_STEP).coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED)
    return round(stepped / SPEED_STEP) * SPEED_STEP
}

/** 同目录音频排序：名称不区分大小写，稳定排序。 */
fun sortedAudioNames(names: List<String>): List<String> {
    return names.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it })
}

/** 在同目录音频列表中定位当前音频（名称不区分大小写）。 */
fun indexOfAudio(names: List<String>, current: String): Int {
    return names.indexOfFirst { it.equals(current, ignoreCase = true) }
}

/** 应用支持的音频格式（与关于页说明一致，当前仅 MP3）。 */
fun isSupportedAudioName(name: String): Boolean {
    val lower = name.lowercase(Locale.US)
    return SUPPORTED_AUDIO_EXTENSIONS.any { lower.endsWith(it) }
}