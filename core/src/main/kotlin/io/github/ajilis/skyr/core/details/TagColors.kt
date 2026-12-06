package io.github.ajilis.skyr.core.details

import io.github.ajilis.skyr.core.ask.fold

/**
 * One colour per tag, the same in every PDF and in the app (swapped there in a dark theme): the suggested tags each have their own, the person's own get one of the
 * others, always the same for the same name (whatever its case and accents). Made for paper: a pale fill and a dark
 * ink of the same hue, at least 6:1 between them, still readable printed in black and white.
 */
object TagColors {
    /** ARGB colours: [fill] behind the tag, [ink] for its word and its outline */
    data class Swatch(val fill: Int, val ink: Int)

    private fun swatch(fill: Int, ink: Int) = Swatch((0xFF shl 24) or fill, (0xFF shl 24) or ink)

    private val SUGGESTED = mapOf(
        "Projet" to swatch(0xDCE6FA, 0x1D3A8A), // blue
        "Commercial" to swatch(0xFDE3CC, 0x8A3A00), // orange
        "Terrain" to swatch(0xDCF1DE, 0x1B5E20), // green
        "Client" to swatch(0xD3EFEC, 0x00564F), // teal
        "Prospect" to swatch(0xECDDF8, 0x5B2A86), // purple
        "Personnel" to swatch(0xFADBE5, 0x8C1D47), // rose
    )

    /** for the person's own tags */
    val OTHERS = listOf(
        swatch(0xFAEFC2, 0x6B4E00), // amber
        swatch(0xE2E6EC, 0x333C4A), // slate
        swatch(0xF8DAD7, 0x8E1F1A), // red
        swatch(0xD3EDF6, 0x0B5370), // cyan
        swatch(0xEEE2D8, 0x5D4037), // brown
        swatch(0xE6EFCC, 0x4A5A00), // olive
    )

    fun of(tag: String): Swatch {
        val key = fold(tag.trim())
        SUGGESTED.entries.firstOrNull { fold(it.key) == key }?.let { return it.value }
        return OTHERS[Math.floorMod(key.hashCode(), OTHERS.size)]
    }
}
