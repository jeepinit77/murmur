package app.murmur.library

import app.murmur.text.Glyph
import app.murmur.text.PageColumns
import app.murmur.text.PageRegion
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition

/**
 * Extracts a page's text, reading columns one after another ([PageColumns]), and measures how much
 * of the page its images cover on the way.
 */
class PageTextStripper : PDFTextStripper() {
    /** Share of the last page covered by images, 0 to 1. A scan stored in strips counts them all. */
    var imageShare = 0f
        private set
    private val glyphs = ArrayList<Glyph>()
    /** The part of the page being read, or null for all of it. */
    private var region: PageRegion? = null

    /** The text of [page], counted from 1. A page without columns is read just as PDFBox does it. */
    fun pageText(pdf: PDDocument, page: Int): String {
        startPage = page
        endPage = page
        region = null
        glyphs.clear()
        val text = getText(pdf)
        val regions = PageColumns.regions(glyphs)
        if (regions.size < 2) return text
        return try {
            regions.joinToString("\n") {
                region = it
                getText(pdf)
            }
        } finally {
            region = null
        }
    }

    override fun processTextPosition(text: TextPosition) {
        val left = text.xDirAdj
        val right = left + text.widthDirAdj
        val part = region
        if (part == null) {
            // Sideways text, such as a stamp in the margin, says nothing about the columns.
            if (text.dir == 0f) glyphs += Glyph(text.unicode.orEmpty(), left, right, text.yDirAdj, text.fontSizeInPt)
        } else if (!part.contains((left + right) / 2, text.yDirAdj)) {
            return
        }
        super.processTextPosition(text)
    }

    override fun startPage(page: PDPage) {
        imageShare = 0f
        super.startPage(page)
    }

    override fun processOperator(operator: Operator, operands: MutableList<COSBase>) {
        val image = when (operator.name) {
            "Do" -> (operands.firstOrNull() as? COSName)?.let { resources?.isImageXObject(it) } == true
            "BI" -> true // An image stored inside the page's drawing commands.
            else -> false
        }
        if (image) addImage()
        super.processOperator(operator, operands)
    }

    /** Images are drawn in a unit square, placed on the page by the current matrix. */
    private fun addImage() {
        val matrix = graphicsState?.currentTransformationMatrix ?: return
        val page = currentPage?.cropBox ?: return
        val corners = listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f).map { (x, y) -> matrix.transformPoint(x, y) }
        val width = minOf(corners.maxOf { it.x }, page.upperRightX) - maxOf(corners.minOf { it.x }, page.lowerLeftX)
        val height = minOf(corners.maxOf { it.y }, page.upperRightY) - maxOf(corners.minOf { it.y }, page.lowerLeftY)
        val area = page.width * page.height
        if (width <= 0 || height <= 0 || area <= 0) return
        imageShare = (imageShare + width * height / area).coerceAtMost(1f)
    }
}
