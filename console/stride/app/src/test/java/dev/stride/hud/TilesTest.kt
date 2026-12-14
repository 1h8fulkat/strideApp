package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What a cached or fetched tile is served as. The files all keep a `.png` name,
 * so the type has to come from the bytes: Esri's imagery is JPEG and
 * Tracestrack's is WebP, and a JPEG served as image/png does not draw.
 */
class TilesTest {
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
    private fun ascii(s: String) = s.toByteArray(Charsets.US_ASCII)

    @Test fun pngIsPng() {
        assertEquals("image/png", tileMime(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D)))
    }

    @Test fun jpegFromItsMarker() {
        // SOI then an APP0 (JFIF) marker, as Esri's World Imagery sends.
        assertEquals("image/jpeg", tileMime(bytes(0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, 0x4A, 0x46)))
        assertEquals("image/jpeg", tileMime(bytes(0xFF, 0xD8, 0xFF)))
    }

    @Test fun webpFromRiffHeader() {
        val head = ascii("RIFF") + bytes(0x24, 0x10, 0, 0) + ascii("WEBPVP8 ")
        assertEquals("image/webp", tileMime(head))
        assertEquals("image/webp", tileMime(head.copyOf(12)))
    }

    @Test fun otherRiffIsNotWebp() {
        // A WAV is RIFF too; only the WEBP form tag makes it an image.
        assertEquals("image/png", tileMime(ascii("RIFF") + bytes(0x24, 0, 0, 0) + ascii("WAVE")))
    }

    @Test fun truncatedFilesFallBackToPng() {
        assertEquals("image/png", tileMime(ByteArray(0)))
        assertEquals("image/png", tileMime(bytes(0xFF, 0xD8)))
        // A WebP cut off before its form tag cannot be told from anything else.
        assertEquals("image/png", tileMime(ascii("RIFF") + bytes(0x24, 0, 0, 0) + ascii("WE")))
    }
}
