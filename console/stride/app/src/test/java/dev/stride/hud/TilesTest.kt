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

    // --- which template, which directory (named basemaps) -------------------

    private val osm = Settings.DEFAULT_TILE_URL
    private val esri = Settings.BASEMAPS.getValue("sat").first
    private val tracestrack = "https://tile.tracestrack.com/topo__/{z}/{x}/{y}.webp?key=abc"

    @Test fun osmStaysTheDefaultAndKeepsItsCache() {
        assertEquals("https://tile.openstreetmap.org/{z}/{x}/{y}.png", osm)
        // The directories the owner's console filled before basemaps had names
        // (`ls files/tiles`, 13 Dec 2026). Tiles cached there must still be
        // found under the named tags, not fetched again.
        assertEquals(Pair(osm, "tile.openstreetmap.org-f65928"), tileRoute("standard", esri))
        assertEquals("tile.opentopomap.org-96db88", tileRoute("topo", osm).second)
        assertEquals("a.tile-cyclosm.openstreetmap.fr-972eb0", tileRoute("cycle", osm).second)
    }

    @Test fun namedTagsPickTheirOwnTemplateWhateverIsConfigured() {
        val (t, dir) = tileRoute("sat", osm)
        assertEquals(esri, t)
        assertEquals(Settings.cacheTagOf(esri), dir)
        assertEquals("server.arcgisonline.com", dir.substringBeforeLast('-'))
        assertEquals(Settings.BASEMAPS.getValue("topo").first, tileRoute("topo", tracestrack).first)
    }

    @Test fun anyOtherTagMeansTheConfiguredTemplate() {
        val configured = Pair(tracestrack, Settings.cacheTagOf(tracestrack))
        assertEquals(configured, tileRoute(Settings.cacheTagOf(tracestrack), tracestrack))
        assertEquals(configured, tileRoute("", tracestrack))
        // A page still asking under the tag of a basemap no longer configured.
        assertEquals(configured, tileRoute("tile.openstreetmap.org-f65928", tracestrack))
    }

    @Test fun thePageTagIsTheNameForNamedBasemapsOnly() {
        assertEquals("sat", Settings.mapTilesTagFor(esri))
        assertEquals("standard", Settings.mapTilesTagFor(osm))
        assertEquals("standard", Settings.mapTilesTagFor("  $osm "))
        val custom = Settings.mapTilesTagFor(tracestrack)
        assertEquals("tile.tracestrack.com", custom.substringBeforeLast('-'))
        assertEquals(custom, Settings.cacheTagOf(tracestrack))
    }
}
