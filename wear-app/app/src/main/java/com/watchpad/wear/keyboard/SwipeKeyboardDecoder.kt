package com.watchpad.wear.keyboard

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class KeyPoint(val x: Float, val y: Float)

enum class DomeKeyKind {
    LETTER,
    SHIFT,
    BACKSPACE,
    SPACE,
    ENTER,
    MIC,
    BACK
}

data class DomeKey(
    val id: String,
    val label: String,
    val kind: DomeKeyKind,
    val letter: Char?,
    val corners: List<KeyPoint>, // TL, TR, BR, BL
    val topMid: KeyPoint,
    val rightMid: KeyPoint,
    val botMid: KeyPoint,
    val leftMid: KeyPoint,
    val center: KeyPoint,
    val inscribedWidth: Float,
    val inscribedHeight: Float
)

object ConvexDomeLayout {
    fun warp(u: Float, v: Float, cx: Float, cy: Float, radius: Float): KeyPoint {
        val kx = 0.50f
        val ky = 0.50f
        val x = cx + radius * u * sqrt(max(0.20f, 1f - ky * v * v))
        val y = cy + radius * v * sqrt(max(0.20f, 1f - kx * u * u))
        return KeyPoint(x, y)
    }

    fun buildKeys(widthPx: Float, heightPx: Float): List<DomeKey> {
        val cx = widthPx * 0.5f
        val cy = heightPx * 0.5f
        // Fill ~99% of the circular AMOLED face using elliptical disk mapping
        val radius = min(widthPx, heightPx) * 0.492f
        val out = mutableListOf<DomeKey>()

        fun addRow(
            labels: List<String>,
            kinds: List<DomeKeyKind>,
            v0: Float,
            v1: Float,
            uMin: Float,
            uMax: Float,
            weights: List<Float>? = null
        ) {
            val gapU = 0.018f
            val wList = weights ?: List(labels.size) { 1f }
            val totalW = wList.sum()
            val usableU = (uMax - uMin) - gapU * (labels.size - 1)
            var curU = uMin

            for (i in labels.indices) {
                val spanU = usableU * (wList[i] / totalW)
                val u0 = curU
                val u1 = curU + spanU
                val lbl = labels[i]
                val kind = kinds[i]
                val ch = if (kind == DomeKeyKind.LETTER && lbl.length == 1) lbl[0] else null

                val c0 = warp(u0, v0, cx, cy, radius)
                val c1 = warp(u1, v0, cx, cy, radius)
                val c2 = warp(u1, v1, cx, cy, radius)
                val c3 = warp(u0, v1, cx, cy, radius)

                val topMid = warp((u0 + u1) * 0.5f, v0, cx, cy, radius)
                val rightMid = warp(u1, (v0 + v1) * 0.5f, cx, cy, radius)
                val botMid = warp((u0 + u1) * 0.5f, v1, cx, cy, radius)
                val leftMid = warp(u0, (v0 + v1) * 0.5f, cx, cy, radius)

                val center = KeyPoint(
                    x = (c0.x + c1.x + c2.x + c3.x) * 0.25f,
                    y = (c0.y + c1.y + c2.y + c3.y) * 0.25f
                )

                val topW = hypot(c1.x - c0.x, c1.y - c0.y)
                val botW = hypot(c2.x - c3.x, c2.y - c3.y)
                val midW = hypot(rightMid.x - leftMid.x, rightMid.y - leftMid.y)
                val leftH = hypot(c3.x - c0.x, c3.y - c0.y)
                val rightH = hypot(c2.x - c1.x, c2.y - c1.y)
                val midH = hypot(botMid.x - topMid.x, botMid.y - topMid.y)

                out.add(
                    DomeKey(
                        id = lbl,
                        label = lbl,
                        kind = kind,
                        letter = ch,
                        corners = listOf(c0, c1, c2, c3),
                        topMid = topMid,
                        rightMid = rightMid,
                        botMid = botMid,
                        leftMid = leftMid,
                        center = center,
                        inscribedWidth = min(midW, min(topW, botW)),
                        inscribedHeight = min(midH, min(leftH, rightH))
                    )
                )
                curU += spanU + gapU
            }
        }

        // Row 1: Q..P (pushed right up into upper arc for max key height)
        val r1 = listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P")
        addRow(r1, List(r1.size) { DomeKeyKind.LETTER }, -0.92f, -0.45f, -0.94f, 0.94f)

        // Row 2: A..L (spans full horizontal equator)
        val r2 = listOf("A", "S", "D", "F", "G", "H", "J", "K", "L")
        addRow(r2, List(r2.size) { DomeKeyKind.LETTER }, -0.41f, 0.06f, -0.98f, 0.98f)

        // Row 3: Shift, Z..M, Backspace (bulges downward symmetrically)
        val r3 = listOf("⇧", "Z", "X", "C", "V", "B", "N", "M", "⌫")
        val k3 = listOf(
            DomeKeyKind.SHIFT,
            DomeKeyKind.LETTER, DomeKeyKind.LETTER, DomeKeyKind.LETTER, DomeKeyKind.LETTER,
            DomeKeyKind.LETTER, DomeKeyKind.LETTER, DomeKeyKind.LETTER,
            DomeKeyKind.BACKSPACE
        )
        addRow(r3, k3, 0.10f, 0.56f, -0.94f, 0.94f, listOf(1.15f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1.15f))

        // Row 4: Space + Enter (bulges downward)
        addRow(
            labels = listOf("␣", "↵"),
            kinds = listOf(DomeKeyKind.SPACE, DomeKeyKind.ENTER),
            v0 = 0.59f,
            v1 = 0.80f,
            uMin = -0.76f,
            uMax = 0.76f,
            weights = listOf(1.65f, 1.0f)
        )

        // Slim curved bottom rim: Mic on bottom-left half, curved Back arrow on bottom-right half
        addRow(
            labels = listOf("MIC"),
            kinds = listOf(DomeKeyKind.MIC),
            v0 = 0.84f,
            v1 = 0.99f,
            uMin = -0.56f,
            uMax = -0.08f
        )
        addRow(
            labels = listOf("BACK"),
            kinds = listOf(DomeKeyKind.BACK),
            v0 = 0.84f,
            v1 = 0.99f,
            uMin = 0.08f,
            uMax = 0.56f
        )

        return out
    }

    fun hitTest(keys: List<DomeKey>, x: Float, y: Float): DomeKey? {
        for (key in keys) {
            if (pointInConvexQuad(x, y, key.corners)) {
                return key
            }
        }
        var best: DomeKey? = null
        var bestDist = Float.MAX_VALUE
        for (key in keys) {
            val d = hypot(x - key.center.x, y - key.center.y)
            val maxReach = max(key.inscribedWidth, key.inscribedHeight) * 0.75f
            if (d <= maxReach && d < bestDist) {
                bestDist = d
                best = key
            }
        }
        return best
    }

    private fun pointInConvexQuad(px: Float, py: Float, corners: List<KeyPoint>): Boolean {
        var pos = 0
        var neg = 0
        for (i in corners.indices) {
            val a = corners[i]
            val b = corners[(i + 1) % corners.size]
            val cross = (b.x - a.x) * (py - a.y) - (b.y - a.y) * (px - a.x)
            if (cross > 0f) pos++
            else if (cross < 0f) neg++
            if (pos > 0 && neg > 0) return false
        }
        return true
    }
}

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
