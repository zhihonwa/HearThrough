package com.example.hearthrough

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackControlsTest {

    @Test
    fun speedCyclesThroughAllEightSteps() {
        var speed = MIN_PLAYBACK_SPEED
        val expected = listOf(0.25, 0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0)
        for (expectedValue in expected) {
            assertEquals(expectedValue.toDouble(), speed, 0.0)
            speed = nextSpeedValue(speed)
        }
        // 连续切换到最大值后保持 2.0×，不越界
        assertEquals(2.0, nextSpeedValue(2.0), 0.0)
        assertEquals(2.0, nextSpeedValue(2.0), 0.0)
    }

    @Test
    fun speedBelowMinimumClampsUpToMinimum() {
        assertEquals(0.25, nextSpeedValue(0.0), 0.0)
        assertEquals(0.25, nextSpeedValue(-1.0), 0.0)
    }

    @Test
    fun speedDecreasesThroughAllEightStepsAndClampsAtMinimum() {
        var speed = MAX_PLAYBACK_SPEED
        val expected = listOf(2.0, 1.75, 1.5, 1.25, 1.0, 0.75, 0.5, 0.25)
        for (expectedValue in expected) {
            assertEquals(expectedValue.toDouble(), speed, 0.0)
            speed = prevSpeedValue(speed)
        }
        // 连续点 - 到最小值后保持 0.25×，不越界；可回到 1.0× 原速
        assertEquals(0.25, prevSpeedValue(0.25), 0.0)
        assertEquals(0.5, nextSpeedValue(0.25), 0.0)
        assertEquals(0.75, nextSpeedValue(0.5), 0.0)
        assertEquals(1.0, nextSpeedValue(0.75), 0.0)
    }

    @Test
    fun speedDisplayLabelsArePlainNumbers() {
        assertEquals("0.25", formatSpeedDisplay(0.25))
        assertEquals("0.5", formatSpeedDisplay(0.5))
        assertEquals("0.75", formatSpeedDisplay(0.75))
        assertEquals("1.0", formatSpeedDisplay(1.0))
        assertEquals("1.25", formatSpeedDisplay(1.25))
        assertEquals("1.5", formatSpeedDisplay(1.5))
        assertEquals("1.75", formatSpeedDisplay(1.75))
        assertEquals("2.0", formatSpeedDisplay(2.0))
    }

    @Test
    fun speedLabelsKeepNecessaryDecimals() {
        assertEquals("0.25×", formatSpeedLabel(0.25))
        assertEquals("0.5×", formatSpeedLabel(0.5))
        assertEquals("0.75×", formatSpeedLabel(0.75))
        assertEquals("1.0×", formatSpeedLabel(1.0))
        assertEquals("1.25×", formatSpeedLabel(1.25))
        assertEquals("1.5×", formatSpeedLabel(1.5))
        assertEquals("1.75×", formatSpeedLabel(1.75))
        assertEquals("2.0×", formatSpeedLabel(2.0))
    }

    @Test
    fun audioNamesSortCaseInsensitivelyAndStably() {
        val input = listOf("B.mp3", "a.MP3", "c.mp3", "A.mp3", "D.wav")
        val sorted = sortedAudioNames(input)
        assertEquals(listOf("a.MP3", "A.mp3", "B.mp3", "c.mp3", "D.wav"), sorted)
    }

    @Test
    fun indexOfAudioMatchesCaseInsensitively() {
        val names = listOf("lesson.en.mp3", "Lesson.MP3", "next.mp3")
        assertEquals(1, indexOfAudio(names, "lesson.mp3"))
        assertEquals(1, indexOfAudio(names, "LESSON.MP3"))
        assertEquals(-1, indexOfAudio(names, "missing.mp3"))
    }

    @Test
    fun supportedAudioFilterAcceptsOnlySupportedFormats() {
        assertTrue(isSupportedAudioName("lesson.mp3"))
        assertTrue(isSupportedAudioName("LESSON.MP3"))
        assertFalse(isSupportedAudioName("lesson.lrc"))
        assertFalse(isSupportedAudioName("lesson.txt"))
        assertFalse(isSupportedAudioName("lesson"))
    }

    @Test
    fun navBoundaryIndexesAreDisabledAtEdges() {
        // updateNavButtons：prev 仅当 index > 0 可用，next 仅当 index < size - 1 可用
        fun prevEnabled(names: List<String>, current: String): Boolean {
            return indexOfAudio(names, current) > 0
        }

        fun nextEnabled(names: List<String>, current: String): Boolean {
            val index = indexOfAudio(names, current)
            return index in names.indices && index < names.lastIndex
        }

        // 只有一个文件：前后都不可导航
        val single = listOf("only.mp3")
        assertFalse(prevEnabled(single, "only.mp3"))
        assertFalse(nextEnabled(single, "only.mp3"))

        // 三个文件：首个禁用 prev，末个禁用 next，中间两者均可用
        val three = listOf("a.mp3", "b.mp3", "c.mp3")
        assertFalse(prevEnabled(three, "a.mp3"))
        assertTrue(nextEnabled(three, "a.mp3"))
        assertTrue(prevEnabled(three, "b.mp3"))
        assertTrue(nextEnabled(three, "b.mp3"))
        assertTrue(prevEnabled(three, "c.mp3"))
        assertFalse(nextEnabled(three, "c.mp3"))
    }
}