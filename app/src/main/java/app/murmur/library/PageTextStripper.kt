package app.murmur.library

import app.murmur.text.Glyph
import app.murmur.text.PageColumns
import app.murmur.text.PageRegion
import app.murmur.text.PageText
import app.murmur.text.PdfTables
import app.murmur.text.Rule
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition

/**
 * Extracts a page's text, reading columns one after another ([PageColumns]) and keeping tables
 * apart ([PdfTables]), and measures how much of the page its images cover on the way.
 */
class PageTextStripper : PDFTextStripper() {
    /** Share of the last page covered by images, 0 to 1. A scan stored in strips counts them all. */
    var imageShare = 0f
        private set
    private val glyphs = ArrayList<Glyph>()
    private val rules = ArrayList<Rule>()
    private var lineStart: Pair<Float, Float>? = null
    /** The part of the page being read, or null for all of it. */
    private var region: PageRegion? = null

    /** The text of [page], counted from 1. A page without columns or tables is read just as PDFBox does it. */
    fun pageText(pdf: PDDocument, page: Int): PageText {
        startPage = page
        endPage = page
        region = null
        glyphs.clear()
        rules.clear()
        val text = getText(pdf)
        val regions = PageColumns.regions(glyphs).map { r ->
            r to PdfTables.find(glyphs.filter { r.contains((it.left + it.right) / 2, it.baseline) }, rules)
        }
        if (regions.size < 2 && regions.all { it.second.isEmpty() }) return PageText(text)
        val pieces = ArrayList<PageText.Piece>()
        fun read(part: PageRegion) {
            region = part
            pieces += PageText.Piece.Text(getText(pdf))
        }
        try {
            for ((r, tables) in regions) {
                var top = r.top
                for (t in tables) {
                    read(r.copy(top = top, bottom = t.top))
                    pieces += PageText.Piece.Table(t.table)
                    top = t.bottom
                }
                read(r.copy(top = top))
            }
        } finally {
            region = null
        }
        return PageText(text, pieces)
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
        if (region == null) addRule(operator.name, operands)
        super.processOperator(operator, operands)
    }

    /** Notes thin horizontal lines, drawn as a line or as a flat rectangle. */
    private fun addRule(operator: String, operands: List<COSBase>) {
        if (operator != "m" && operator != "l" && operator != "re") return
        val n = operands.mapNotNull { (it as? COSNumber)?.floatValue() }
        if (n.size < 2) return
        val matrix = graphicsState?.currentTransformationMatrix ?: return
        val page = currentPage?.takeIf { it.rotation == 0 }?.cropBox ?: return
        val a = matrix.transformPoint(n[0], n[1]).let { it.x to it.y }
        val from = if (operator == "re") a else lineStart
        val to = if (operator == "re" && n.size >= 4) matrix.transformPoint(n[0] + n[2], n[1] + n[3]).let { it.x to it.y } else a
        lineStart = a
        if (operator == "m" || from == null || kotlin.math.abs(from.second - to.second) > MAX_RULE_HEIGHT) return
        val left = minOf(from.first, to.first) - page.lowerLeftX
        val right = maxOf(from.first, to.first) - page.lowerLeftX
        if (right - left >= MIN_RULE_WIDTH) rules += Rule(left, right, page.upperRightY - (from.second + to.second) / 2)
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

    private companion object {
        const val MAX_RULE_HEIGHT = 3f
        const val MIN_RULE_WIDTH = 20f
    }
}
