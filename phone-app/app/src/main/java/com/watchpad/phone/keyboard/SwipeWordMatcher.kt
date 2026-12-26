package com.watchpad.phone.keyboard

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max

data class KeyPoint(val x: Float, val y: Float)

class SwipeWordMatcher(words: List<String>) {
    private data class DictEntry(
        val word: String,
        val collapsed: String,
        val firstChar: Char,
        val lastChar: Char,
        val freqCost: Float
    )

    private val entries: List<DictEntry> = words.mapIndexedNotNull { idx, raw ->
        val w = raw.trim().lowercase()
        if (w.length < 2 || !w.all { it in 'a'..'z' }) {
            null
        } else {
            val sb = StringBuilder(w.length)
            for (ch in w) {
                if (sb.isEmpty() || sb[sb.length - 1] != ch) {
                    sb.append(ch)
                }
            }
            DictEntry(
                word = w,
                collapsed = sb.toString(),
                firstChar = w.first(),
                lastChar = w.last(),
                // Gentle log-frequency prior favoring everyday English words
                freqCost = ln((idx + 12).toFloat()) * 0.16f
            )
        }
    }

    fun decode(
        stroke: List<KeyPoint>,
        letterCenters: Map<Char, KeyPoint>,
        keyRadiusPx: Float
    ): String? {
        if (stroke.size < 2 || entries.isEmpty()) return null
        val pathLen = totalLength(stroke)
        if (pathLen < keyRadiusPx * 0.75f) return null

        val startPt = stroke.first()
        val endPt = stroke.last()

        val sortedStart = letterCenters.entries
            .map { (ch, pt) -> ch to hypot(startPt.x - pt.x, startPt.y - pt.y) }
            .sortedBy { it.second }
        val sortedEnd = letterCenters.entries
            .map { (ch, pt) -> ch to hypot(endPt.x - pt.x, endPt.y - pt.y) }
            .sortedBy { it.second }

        val maxAnchorDist = keyRadiusPx * 2.9f
        val startMap = sortedStart
            .filterIndexed { i, pair -> i < 4 || pair.second <= maxAnchorDist }
            .take(7)
            .toMap()
        val endMap = sortedEnd
            .filterIndexed { i, pair -> i < 4 || pair.second <= maxAnchorDist }
            .take(7)
            .toMap()

        if (startMap.isEmpty() || endMap.isEmpty()) return null

        val resampledStroke = resample(stroke, SAMPLE_COUNT)
        val normScale = max(1f, keyRadiusPx)

        var bestWord: String? = null
        var bestScore = Float.MAX_VALUE

        for (entry in entries) {
            val sDist = startMap[entry.firstChar] ?: continue
            val eDist = endMap[entry.lastChar] ?: continue

            val templatePts = ArrayList<KeyPoint>(entry.collapsed.length)
            var valid = true
            for (ch in entry.collapsed) {
                val kp = letterCenters[ch]
                if (kp == null) {
                    valid = false
                    break
                }
                templatePts.add(kp)
            }
            if (!valid || templatePts.isEmpty()) continue

            // 1. Equidistant geometric shape distance
            val resampledTemplate = if (templatePts.size == 1) {
                List(SAMPLE_COUNT) { templatePts[0] }
            } else {
                resample(templatePts, SAMPLE_COUNT)
            }
            var shapeDistSum = 0f
            for (i in 0 until SAMPLE_COUNT) {
                shapeDistSum += hypot(
                    resampledStroke[i].x - resampledTemplate[i].x,
                    resampledStroke[i].y - resampledTemplate[i].y
                )
            }
            val meanShapeDist = (shapeDistSum / SAMPLE_COUNT) / normScale

            // 2. Monotonic ordered-waypoint alignment (handles fast/slow swipe speed changes!)
            var waypointSum = 0f
            var cursor = 0
            for (tPt in templatePts) {
                var bestIdx = cursor
                var bestD = Float.MAX_VALUE
                for (j in cursor until SAMPLE_COUNT) {
                    val d = hypot(resampledStroke[j].x - tPt.x, resampledStroke[j].y - tPt.y)
                    if (d < bestD) {
                        bestD = d
                        bestIdx = j
                    }
                }
                cursor = bestIdx
                waypointSum += bestD
            }
            val meanWaypointDist = (waypointSum / templatePts.size) / normScale

            // 3. Anchor distance + path-length consistency + frequency prior
            val anchorPenalty = ((sDist + eDist) * 0.60f) / normScale
            val templateLen = totalLength(templatePts)
            val lenDiffPenalty = abs(pathLen - templateLen) / max(normScale * 4f, pathLen + templateLen)

            val score =
                meanShapeDist * 0.65f +
                    meanWaypointDist * 0.75f +
                    anchorPenalty +
                    lenDiffPenalty * 0.55f +
                    entry.freqCost

            if (score < bestScore) {
                bestScore = score
                bestWord = entry.word
            }
        }

        return bestWord
    }

    private fun totalLength(pts: List<KeyPoint>): Float {
        var sum = 0f
        for (i in 1 until pts.size) {
            sum += hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
        }
        return sum
    }

    private fun resample(pts: List<KeyPoint>, targetCount: Int): List<KeyPoint> {
        if (pts.size == 1) return List(targetCount) { pts[0] }
        val total = totalLength(pts)
        if (total <= 0.001f) return List(targetCount) { pts[0] }

        val step = total / (targetCount - 1)
        val out = ArrayList<KeyPoint>(targetCount)
        out.add(pts[0])

        var prev = pts[0]
        var accum = 0f
        var i = 1
        while (i < pts.size && out.size < targetCount - 1) {
            val cur = pts[i]
            val d = hypot(cur.x - prev.x, cur.y - prev.y)
            if (accum + d >= step) {
                val t = (step - accum) / d
                val nx = prev.x + t * (cur.x - prev.x)
                val ny = prev.y + t * (cur.y - prev.y)
                val np = KeyPoint(nx, ny)
                out.add(np)
                prev = np
                accum = 0f
            } else {
                accum += d
                prev = cur
                i++
            }
        }
        while (out.size < targetCount) {
            out.add(pts.last())
        }
        return out
    }

    companion object {
        private const val SAMPLE_COUNT = 20
    }
}
