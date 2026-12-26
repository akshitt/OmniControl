package com.watchpad.phone.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Draws the user's ultra-minimal sweeping shallow curve from upper-right to lower-left
 * with a tangent-aligned arrowhead (no hook, no box).
 */
fun DrawScope.drawMinimalSweepBackArrow(
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    color: Color,
    strokeWidthPx: Float
) {
    val start = Offset(left + width * 0.88f, top + height * 0.20f)
    val ctrl = Offset(left + width * 0.56f, top + height * 0.72f)
    val tip = Offset(left + width * 0.14f, top + height * 0.76f)

    val curve = Path().apply {
        moveTo(start.x, start.y)
        quadraticTo(ctrl.x, ctrl.y, tip.x, tip.y)
    }
    drawPath(
        path = curve,
        color = color,
        style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)
    )

    // Unit vector pointing backward along the curve tangent at the tip (from tip toward ctrl)
    val vx = ctrl.x - tip.x
    val vy = ctrl.y - tip.y
    val len = hypot(vx, vy).coerceAtLeast(1f)
    val ux = vx / len
    val uy = vy / len

    val headLen = min(width * 0.24f, height * 0.44f).coerceAtLeast(4.5f)
    val angle = 0.52f // ~30 deg
    val c = cos(angle)
    val s = sin(angle)

    val wing1 = Offset(tip.x + headLen * (ux * c - uy * s), tip.y + headLen * (ux * s + uy * c))
    val wing2 = Offset(tip.x + headLen * (ux * c + uy * s), tip.y + headLen * (-ux * s + uy * c))

    val head = Path().apply {
        moveTo(wing1.x, wing1.y)
        lineTo(tip.x, tip.y)
        lineTo(wing2.x, wing2.y)
    }
    drawPath(
        path = head,
        color = color,
        style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
}
