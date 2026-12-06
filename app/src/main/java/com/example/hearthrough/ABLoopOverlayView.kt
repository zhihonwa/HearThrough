package com.example.hearthrough

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale
import kotlin.math.abs

/**
 * 覆盖在字幕文本框之上的 AB 循环选区图层。
 *
 * 进入 AB 循环时，用绿色水平线标出 A 点（当前段落起始），
 * 用红色水平线标出 B 点（当前段落结束）；两条线均可上下拖拽，
 * 吸附到相邻段落的起始 / 结束位置，从而圈定需要重复播放的区间。
 */
class ABLoopOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var contentView: TextView? = null
    var scrollView: ScrollView? = null

    /** 每个段落在 contentView 文本中的字符区间（闭区间）；空段落给出空区间。 */
    private var ranges: List<IntRange> = emptyList()

    var aIndex: Int = -1
        set(value) {
            field = value
            invalidate()
        }

    var bIndex: Int = -1
        set(value) {
            field = value
            invalidate()
        }

    var active: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    /** A 点对应的时间（毫秒），显示在 A 标签旁。 */
    var aTimeMs: Long = -1L
        set(value) {
            field = value
            invalidate()
        }

    /** B 点对应的时间（毫秒），显示在 B 标签旁。 */
    var bTimeMs: Long = -1L
        set(value) {
            field = value
            invalidate()
        }

    /** 拖拽把 A / B 调整到新段落后回调。 */
    var onRangeAdjusted: ((aIndex: Int, bIndex: Int) -> Unit)? = null

    // 加粗标记线，配合高对比度荧光绿 / 珊瑚红，提升深色背景下的辨识度。
    private val lineWidth = dp(4f)
    private val greenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF00E676.toInt()
        strokeWidth = lineWidth
        strokeCap = Paint.Cap.ROUND
    }
    private val redPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF5252.toInt()
        strokeWidth = lineWidth
        strokeCap = Paint.Cap.ROUND
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(12f)
        isFakeBoldText = true
    }

    private var dragTarget = TARGET_NONE

    private companion object {
        const val TARGET_NONE = 0
        const val TARGET_A = 1
        const val TARGET_B = 2
    }

    fun setBlockRanges(newRanges: List<IntRange>) {
        ranges = newRanges
        invalidate()
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    private fun lineTopFor(index: Int): Float? {
        val tv = contentView ?: return null
        val layout = tv.layout ?: return null
        val range = ranges.getOrNull(index) ?: return null
        if (range.isEmpty()) return null
        val offset = range.first.coerceIn(0, layout.text.length)
        val line = layout.getLineForOffset(offset)
        return tv.top + layout.getLineTop(line).toFloat()
    }

    private fun lineBottomFor(index: Int): Float? {
        val tv = contentView ?: return null
        val layout = tv.layout ?: return null
        val range = ranges.getOrNull(index) ?: return null
        if (range.isEmpty()) return null
        val offset = range.last.coerceIn(0, layout.text.length)
        val line = layout.getLineForOffset(offset)
        return tv.top + layout.getLineBottom(line).toFloat()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!active) return
        lineTopFor(aIndex)?.let { y ->
            canvas.drawLine(0f, y, width.toFloat(), y, greenPaint)
            drawLabel(canvas, "A " + formatTime(aTimeMs), y, greenPaint)
        }
        lineBottomFor(bIndex)?.let { y ->
            canvas.drawLine(0f, y, width.toFloat(), y, redPaint)
            drawLabel(canvas, "B " + formatTime(bTimeMs), y, redPaint)
        }
    }

    private fun drawLabel(canvas: Canvas, text: String, y: Float, paint: Paint) {
        labelPaint.color = paint.color
        canvas.drawText(text, dp(6f), y - dp(4f), labelPaint)
    }

    /** 以毫秒精度显示 A/B 点时间，便于精确确认循环区间。 */
    private fun formatTime(ms: Long): String {
        if (ms < 0L) return "--:--.---"
        val millis = ms % 1000
        val totalSeconds = ms / 1000
        val seconds = totalSeconds % 60
        val minutes = totalSeconds / 60
        return String.format(Locale.US, "%02d:%02d.%03d", minutes, seconds, millis)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!active) return false
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val threshold = dp(26f)
                val aY = lineTopFor(aIndex)
                val bY = lineBottomFor(bIndex)
                val da = aY?.let { abs(y - it) } ?: Float.MAX_VALUE
                val db = bY?.let { abs(y - it) } ?: Float.MAX_VALUE
                dragTarget = when {
                    da <= threshold && da <= db -> TARGET_A
                    db <= threshold -> TARGET_B
                    else -> TARGET_NONE
                }
                if (dragTarget == TARGET_NONE) return false
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (dragTarget == TARGET_NONE) return false
                adjustFrom(y)
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragTarget == TARGET_NONE) return false
                adjustFrom(y)
                dragTarget = TARGET_NONE
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return false
    }

    private fun adjustFrom(y: Float) {
        if (ranges.isEmpty()) return
        when (dragTarget) {
            TARGET_A -> {
                val upper = bIndex.coerceAtLeast(0)
                var best = aIndex
                var bestDist = Float.MAX_VALUE
                for (i in 0..upper) {
                    val top = lineTopFor(i) ?: continue
                    val dist = abs(y - top)
                    if (dist < bestDist) {
                        bestDist = dist
                        best = i
                    }
                }
                if (best != aIndex) {
                    aIndex = best
                    onRangeAdjusted?.invoke(aIndex, bIndex)
                }
            }

            TARGET_B -> {
                val lower = aIndex.coerceAtLeast(0)
                var best = bIndex
                var bestDist = Float.MAX_VALUE
                for (i in lower until ranges.size) {
                    val bottom = lineBottomFor(i) ?: continue
                    val dist = abs(y - bottom)
                    if (dist < bestDist) {
                        bestDist = dist
                        best = i
                    }
                }
                if (best != bIndex) {
                    bIndex = best
                    onRangeAdjusted?.invoke(aIndex, bIndex)
                }
            }
        }
        invalidate()
    }
}