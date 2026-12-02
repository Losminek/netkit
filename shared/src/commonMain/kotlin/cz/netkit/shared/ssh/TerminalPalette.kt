package cz.netkit.shared.ssh

import kotlin.math.pow

/** Resolved colours of one run as opaque ARGB integers. */
data class TerminalColors(val foreground: Int, val background: Int)

/**
 * Xterm 256-colour palette for the always-dark terminal surface (docs/design.md §2: the terminal tokens
 * are the same in the dark and light app themes). Indices 1–15 are tuned so that text on the default
 * background keeps at least 4.5:1 (8 = "bright black" at least 3:1); 16–231 are the xterm 6×6×6 cube
 * (levels 0, 95, 135, 175, 215, 255) and 232–255 the grey ramp 8 + 10·n. Default colours (SGR 39/49,
 * index 7 as foreground and 0 as background, and their inverse) follow the theme tokens.
 */
object TerminalPalette {
    private val BASIC = intArrayOf(
        0xFF000000.toInt(), 0xFFE5534B.toInt(), 0xFF57C764.toInt(), 0xFFD5B53B.toInt(),
        0xFF5B9CF0.toInt(), 0xFFC678DD.toInt(), 0xFF3FC1C9.toInt(), 0xFFD0D7DE.toInt(),
        0xFF7D8590.toInt(), 0xFFFF7B72.toInt(), 0xFF7EE787.toInt(), 0xFFF2CC60.toInt(),
        0xFF79C0FF.toInt(), 0xFFE39AF5.toInt(), 0xFF6FE3E3.toInt(), 0xFFFFFFFF.toInt(),
    )
    private val CUBE = intArrayOf(0, 95, 135, 175, 215, 255)

    /** ARGB of a palette index (0–255) or a truecolor value (`0x1000000 or rgb`). */
    fun argb(color: Int): Int = when {
        color >= 0x1000000 -> (0xFF000000.toInt()) or (color and 0xFFFFFF)
        color < 16 -> BASIC[color.coerceAtLeast(0)]
        color < 232 -> { val n = color - 16; opaque(CUBE[n / 36], CUBE[n / 6 % 6], CUBE[n % 6]) }
        else -> { val level = 8 + (color.coerceAtMost(255) - 232) * 10; opaque(level, level, level) }
    }

    /**
     * Colours for a run on the terminal surface. [defaultForeground]/[defaultBackground] are the theme tokens.
     * Dim blends the foreground halfway to the background; hidden draws the text in the background colour.
     */
    fun resolve(run: TerminalRun, defaultForeground: Int, defaultBackground: Int): TerminalColors {
        val background = when (run.background) { 0 -> defaultBackground; 7 -> defaultForeground; else -> argb(run.background) }
        var foreground = when (run.foreground) { 7 -> defaultForeground; 0 -> defaultBackground; else -> argb(run.foreground) }
        if (run.dim) foreground = blend(foreground, background)
        if (run.hidden) foreground = background
        return TerminalColors(foreground, background)
    }

    /** WCAG 2.x contrast ratio of two opaque colours. */
    fun contrast(first: Int, second: Int): Double {
        val a = luminance(first); val b = luminance(second)
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }

    private fun luminance(color: Int): Double {
        fun channel(shift: Int): Double {
            val c = ((color shr shift) and 0xFF) / 255.0
            return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }

    private fun blend(a: Int, b: Int): Int {
        fun mix(shift: Int) = (((a shr shift) and 0xFF) + ((b shr shift) and 0xFF)) / 2
        return opaque(mix(16), mix(8), mix(0))
    }

    private fun opaque(r: Int, g: Int, b: Int): Int = (0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
}
