package net.ryuya_dev.galaxycamera

import java.util.ArrayList
import kotlin.jvm.JvmRecord
import kotlin.jvm.JvmStatic
import kotlin.math.max
import kotlin.math.min

/** フレームを飛ばしても純正カーブの緩急、始点、終点、所要時間を保つ。 */
object ZoomCurve {
    private fun Point.isValid(): Boolean = zoom.isFinite() && zoom > 0f && delayMillis in 0..1000

    internal class TimingCurve(
        val points: List<Point>,
        val durationMillis: Int,
        private val nativeIndices: List<Int>,
    ) {
        // 途中で純正タイマーに戻すときは、統合前の配列の添字を渡す。
        fun nextNativeIndex(elapsedMillis: Int): Int = nativeIndices[nextIndex(points, elapsedMillis)]
    }

    /** 純正タイマーの配列は変更せず、画面同期用の区間に待ち時間を割り当てる。 */
    internal fun normalizeForTiming(points: List<Point?>): TimingCurve? {
        if (points.size !in 2..1000 || points.any { it == null || !it.isValid() }) return null
        val first = points.first()!!
        val last = points.last()!!
        val reversed = first.delayMillis == 0 && last.delayMillis > 0
        val normalized = ArrayList<Point>(points.size)
        val indices = ArrayList<Int>(points.size)
        for (index in 0 until points.lastIndex) {
            // 反転時だけ次の点が区間の待ち時間を持つ。時間のない点は両端を残して統合する。
            val delay = points[if (reversed) index + 1 else index]!!.delayMillis
            if (delay == 0) continue
            val source = if (normalized.isEmpty()) 0 else index
            normalized.add(Point(points[source]!!.zoom, delay))
            indices.add(source)
        }
        normalized.add(Point(last.zoom, 0))
        indices.add(points.lastIndex)
        val total = duration(normalized)
        if (total !in 1..3000) return null
        return TimingCurve(normalized, total, indices)
    }

    @JvmStatic
    fun duration(points: List<Point?>): Int {
        if (points.size !in 2..1000 || points.last()?.delayMillis != 0) return -1
        var total = 0
        for ((index, point) in points.withIndex()) {
            if (point == null || !point.isValid() || (index < points.lastIndex && point.delayMillis == 0)) {
                return -1
            }
            total += point.delayMillis
        }
        return total
    }

    @JvmStatic
    fun valueAt(points: List<Point?>, elapsedMillis: Int): Float {
        var elapsed = max(0, elapsedMillis)
        for (index in 0 until points.size - 1) {
            val point = points.get(index)
            if (elapsed < point!!.delayMillis) {
                return (point!!.zoom +
                    (points.get(index + 1)!!.zoom - point!!.zoom) * elapsed / point!!.delayMillis)
            }
            elapsed -= point!!.delayMillis
        }
        return points.get(points.size - 1)!!.zoom
    }

    @JvmStatic
    fun transition(
        curves: MutableList<MutableList<ZoomCurve.Point?>?>,
        from: Float,
        to: Float,
    ): MutableList<ZoomCurve.Point?>? {
        // 純正と同じく、部分区間の切り出しより始点と終点が一致するカーブを優先する。
        for (curve in curves) {
            if (
                !curve!!.isEmpty() &&
                    curve!!.get(0)!!.zoom == from &&
                    curve!!.get(curve!!.size - 1)!!.zoom == to &&
                    ZoomCurve.between(curve!!, from, to) != null
            )
                return java.util.List.copyOf<ZoomCurve.Point?>(curve)
        }
        for (curve in curves) {
            val section = ZoomCurve.between(curve!!, from, to)
            if (section != null) return section
        }
        return null
    }

    @JvmStatic
    fun between(
        source: MutableList<ZoomCurve.Point?>,
        from: Float,
        to: Float,
    ): MutableList<ZoomCurve.Point?>? {
        if (ZoomCurve.duration(source) <= 0 || from == to) return null
        val first = source.get(0)!!.zoom
        val last = source.get(source.size - 1)!!.zoom
        val increasing: Boolean = last > first
        if (
            (to > from) != increasing ||
                from < min(first, last) ||
                from > max(first, last) ||
                to < min(first, last) ||
                to > max(first, last)
        )
            return null
        for (i in 1 until source.size) {
            if ((source.get(i)!!.zoom - source.get(i - 1)!!.zoom) * (if (increasing) 1 else -1) < 0)
                return null
        }
        val start = ZoomCurve.timeAt(source, from)
        val end = ZoomCurve.timeAt(source, to)
        if (end <= start) return null
        val points = ArrayList<ZoomCurve.Point?>()
        var absolute: Int = 0
        var previousTime: Int = start
        var previousZoom: Float = from
        for (point in source) {
            if (absolute > start && absolute < end) {
                points.add(ZoomCurve.Point(previousZoom, absolute - previousTime))
                previousZoom = point!!.zoom
                previousTime = absolute
            }
            absolute += point!!.delayMillis
        }
        points.add(ZoomCurve.Point(previousZoom, end - previousTime))
        points.add(ZoomCurve.Point(to, 0))
        return points
    }

    @JvmStatic
    private fun timeAt(source: MutableList<ZoomCurve.Point?>, zoom: Float): Int {
        var time: Int = 0
        for (i in 0 until source.size - 1) {
            val point = source.get(i)
            val next = source.get(i + 1)
            if (
                zoom >= Math.min(point!!.zoom, next!!.zoom) &&
                    zoom <= Math.max(point!!.zoom, next!!.zoom)
            ) {
                if (point!!.zoom == next!!.zoom) return time
                return (time +
                    Math.round(
                        point!!.delayMillis * (zoom - point!!.zoom) / (next!!.zoom - point!!.zoom)
                    ))
            }
            time += point!!.delayMillis
        }
        return time
    }

    @JvmStatic
    fun nextIndex(points: List<Point?>, elapsedMillis: Int): Int {
        var time: Int = 0
        for (index in 0 until points.size - 1) {
            time += points.get(index)!!.delayMillis
            if (time >= elapsedMillis) return index + 1
        }
        return points.size - 1
    }

    @JvmRecord
    data class Point(val zoom: Float, val delayMillis: Int) {
        override fun toString(): String = "Point[zoom=$zoom, delayMillis=$delayMillis]"
    }
}
