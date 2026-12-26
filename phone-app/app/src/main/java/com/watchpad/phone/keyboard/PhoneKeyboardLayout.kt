package com.watchpad.phone.keyboard

import kotlin.math.hypot

enum class PhoneKeyKind {
    LETTER,
    SHIFT,
    BACKSPACE,
    SPACE,
    ENTER
}

data class PhoneKey(
    val id: String,
    val label: String,
    val kind: PhoneKeyKind,
    val letter: Char?,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val center: KeyPoint get() = KeyPoint((left + right) * 0.5f, (top + bottom) * 0.5f)
}

/**
 * Full-width flat ergonomic QWERTY layout for Moto Edge 40 (6.55" 20:9 pOLED).
 */
object PhoneKeyboardLayout {
    fun buildKeys(widthPx: Float, heightPx: Float, sidePadPx: Float, gapPx: Float): List<PhoneKey> {
        val usableW = (widthPx - sidePadPx * 2f).coerceAtLeast(100f)
        val rowCount = 4
        val usableH = (heightPx - gapPx * (rowCount - 1)).coerceAtLeast(100f)
        val rowH = usableH / rowCount
        val out = mutableListOf<PhoneKey>()

        fun addRow(
            rowIndex: Int,
            labels: List<String>,
            kinds: List<PhoneKeyKind>,
            insetFraction: Float = 0f,
            weights: List<Float>? = null
        ) {
            val top = rowIndex * (rowH + gapPx)
            val bottom = top + rowH
            val rowPad = usableW * insetFraction
            val rowW = usableW - rowPad * 2f
            val wList = weights ?: List(labels.size) { 1f }
            val totalW = wList.sum()
            val availW = rowW - gapPx * (labels.size - 1)
            var x = sidePadPx + rowPad

            for (i in labels.indices) {
                val kw = availW * (wList[i] / totalW)
                val lbl = labels[i]
                val kind = kinds[i]
                out.add(
                    PhoneKey(
                        id = lbl,
                        label = lbl,
                        kind = kind,
                        letter = if (kind == PhoneKeyKind.LETTER && lbl.length == 1) lbl[0] else null,
                        left = x,
                        top = top,
                        right = x + kw,
                        bottom = bottom
                    )
                )
                x += kw + gapPx
            }
        }

        val r1 = listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P")
        addRow(0, r1, List(r1.size) { PhoneKeyKind.LETTER })

        val r2 = listOf("A", "S", "D", "F", "G", "H", "J", "K", "L")
        addRow(1, r2, List(r2.size) { PhoneKeyKind.LETTER }, insetFraction = 0.048f)

        val r3 = listOf("⇧", "Z", "X", "C", "V", "B", "N", "M", "⌫")
        val k3 = listOf(
            PhoneKeyKind.SHIFT,
            PhoneKeyKind.LETTER, PhoneKeyKind.LETTER, PhoneKeyKind.LETTER, PhoneKeyKind.LETTER,
            PhoneKeyKind.LETTER, PhoneKeyKind.LETTER, PhoneKeyKind.LETTER,
            PhoneKeyKind.BACKSPACE
        )
        addRow(2, r3, k3, weights = listOf(1.38f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1.38f))

        addRow(
            3,
            listOf("Space", "↵"),
            listOf(PhoneKeyKind.SPACE, PhoneKeyKind.ENTER),
            insetFraction = 0.02f,
            weights = listOf(3.2f, 1.2f)
        )

        return out
    }

    fun hitTest(keys: List<PhoneKey>, x: Float, y: Float): PhoneKey? {
        for (k in keys) {
            if (x in k.left..k.right && y in k.top..k.bottom) return k
        }
        return keys.minByOrNull { hypot(x - it.center.x, y - it.center.y) }
            ?.takeIf { hypot(x - it.center.x, y - it.center.y) <= maxOf(it.width, it.height) * 0.85f }
    }
}
