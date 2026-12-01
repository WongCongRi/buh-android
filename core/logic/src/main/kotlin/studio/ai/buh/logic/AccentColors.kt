package studio.ai.buh.logic

import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToInt

/** Port of src/utils/colorUtils.ts. Colours are '#RRGGBB' strings; alpha values are 0..1. */
object AccentColors {
    const val DEFAULT_ACCENT = "#C7DFF1"

    data class Preset(val name: String, val hex: String)

    val PRESETS = listOf(
        Preset("Soft Sky", "#C7DFF1"),
        Preset("Mist Blue", "#93C5E8"),
        Preset("Powder Slate", "#86A8C9"),
        Preset("Periwinkle", "#8FA8E0"),
        Preset("Ice Aqua", "#78BFB8"),
        Preset("Calm Sage", "#78A88E"),
    )

    data class Rgb(val r: Int, val g: Int, val b: Int)

    data class Palette(
        val hex: String,
        val solidBg: String,
        val solidHoverBg: String,
        val solidFg: String,
        val rgb: Rgb,
        /** rgba(rgb, 0.15) */
        val softAlphaLight: Float,
        /** rgba(rgb, 0.18) */
        val softAlphaDark: Float,
        val textLight: String,
        val textDark: String,
        /** rgba(rgb, 0.48) */
        val borderAlpha: Float,
    )

    private val HEX6 = Regex("^[0-9a-fA-F]{6}$")
    private val HEX3 = Regex("^[0-9a-fA-F]{3}$")

    private fun clampByte(n: Double): Int = n.roundToInt().coerceIn(0, 255)

    fun isValidHex(input: String): Boolean {
        val clean = input.trim().removePrefix("#")
        return HEX6.matches(clean) || HEX3.matches(clean)
    }

    fun normalizeHex(input: String): String {
        val clean = input.trim().removePrefix("#")
        if (HEX6.matches(clean)) return "#" + clean.uppercase(Locale.ROOT)
        if (HEX3.matches(clean)) return "#" + clean.map { "$it$it" }.joinToString("").uppercase(Locale.ROOT)
        return DEFAULT_ACCENT
    }

    fun hexToRgb(hex: String): Rgb {
        val n = normalizeHex(hex).substring(1)
        return Rgb(n.substring(0, 2).toInt(16), n.substring(2, 4).toInt(16), n.substring(4, 6).toInt(16))
    }

    fun toHex(r: Int, g: Int, b: Int): String =
        "#%02X%02X%02X".format(Locale.ROOT, r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))

    private fun channelLuminance(c: Int): Double {
        val s = c / 255.0
        return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    fun relativeLuminance(c: Rgb): Double =
        0.2126 * channelLuminance(c.r) + 0.7152 * channelLuminance(c.g) + 0.0722 * channelLuminance(c.b)

    private fun mix(a: Rgb, b: Rgb, weightB: Double): Rgb = Rgb(
        clampByte(a.r * (1 - weightB) + b.r * weightB),
        clampByte(a.g * (1 - weightB) + b.g * weightB),
        clampByte(a.b * (1 - weightB) + b.b * weightB),
    )

    fun buildPalette(rawHex: String): Palette {
        val hex = normalizeHex(rawHex)
        val rgb = hexToRgb(hex)
        val lum = relativeLuminance(rgb)

        val solidFg = if (lum > 0.34) "#0F172A" else "#FFFFFF"
        val hover = mix(rgb, Rgb(15, 23, 42), if (lum > 0.34) 0.1 else 0.16)

        var textLight = rgb
        for (step in 0 until 8) {
            if (relativeLuminance(textLight) <= 0.17) break
            textLight = mix(textLight, Rgb(12, 20, 32), 0.24)
        }
        var textDark = rgb
        for (step in 0 until 8) {
            if (relativeLuminance(textDark) >= 0.45) break
            textDark = mix(textDark, Rgb(238, 246, 255), 0.25)
        }

        return Palette(
            hex = hex,
            solidBg = hex,
            solidHoverBg = toHex(hover.r, hover.g, hover.b),
            solidFg = solidFg,
            rgb = rgb,
            softAlphaLight = 0.15f,
            softAlphaDark = 0.18f,
            textLight = toHex(textLight.r, textLight.g, textLight.b),
            textDark = toHex(textDark.r, textDark.g, textDark.b),
            borderAlpha = 0.48f,
        )
    }
}
