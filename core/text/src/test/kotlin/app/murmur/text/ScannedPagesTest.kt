package app.murmur.text

import app.murmur.text.ScannedPages.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScannedPagesTest {
    private val stamp = "Scanned with CamScanner"
    private val prose = "The harbor was quiet that morning, and nobody saw the boat leave. ".repeat(20)

    private fun lines(text: String) = listOf(OcrLine(text, 0, 0, 100, 20, 0))

    @Test fun aStampedScanIsRecognized() {
        assertEquals(Kind.MOSTLY_IMAGE, ScannedPages.kind(stamp, imageShare = 1f))
        assertTrue(ScannedPages.prefersRecognized(stamp, lines("$prose $stamp")))
    }

    @Test fun aPageWithoutTextIsRecognizedWhateverItsImages() {
        assertEquals(Kind.BLANK, ScannedPages.kind("12", imageShare = 0f))
        assertTrue(ScannedPages.prefersRecognized("12", emptyList()))
    }

    @Test fun shortPagesWithoutALargeImageKeepTheirText() {
        assertEquals(Kind.TEXT, ScannedPages.kind("For my mother and my father", imageShare = 0.2f))
    }

    @Test fun aScanWithAFullTextLayerKeepsIt() {
        assertEquals(Kind.TEXT, ScannedPages.kind(prose, imageShare = 1f))
    }

    @Test fun aPhotoKeepsItsOwnCaption() {
        val caption = "The old lighthouse at Pigeon Point, photographed in 1925"
        assertEquals(Kind.MOSTLY_IMAGE, ScannedPages.kind(caption, imageShare = 0.8f))
        assertFalse(ScannedPages.prefersRecognized(caption, lines("$caption EXIT")))
        assertFalse(ScannedPages.prefersRecognized(caption, emptyList()))
    }
}
