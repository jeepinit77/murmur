package app.murmur.text

import app.murmur.web.PositionMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfTextCleanerTest {
    private fun clean(vararg pages: String) = PdfTextCleaner.clean("Book", pages.toList())

    @Test fun eachContentsEntryIsOneSpokenSegmentWithItsOwnNumber() {
        val entries = (1..21).joinToString("\n") { "${it.toString().padStart(2, '0')}   A Journey to Station $it" }
        val doc = clean(
            "Title page\n1",
            "Contents\n$entries\n2",
            *(1..21).map { "C H A P T E R  $it\n\nA Journey to\nStation $it\nThe story begins here.\n${it + 2}" }.toTypedArray(),
        )
        val contents = SentenceSegmenter().segment(doc).filter { it.chapter == 1 }
        assertEquals(23, doc.chapters.size)
        assertEquals(22, contents.size)
        assertEquals("Contents", contents.first().text)
        for (i in 1..21) {
            val label = "Chapter $i: A Journey to Station $i"
            assertEquals("$label.", SpeechText.forVoice(SpeechText.normalize(contents[i].text)))
            assertTrue(contents[i].endsParagraph)
            val chapter = doc.chapters[i + 1]
            assertEquals(label, chapter.title)
            assertEquals(listOf(label, "The story begins here."), chapter.paragraphs)
        }
    }

    @Test fun tableOfContentsContinuesAcrossPagesAndSkipsDottedPageReferences() {
        val doc = clean(
            "TABLE OF CONTENTS\nChapter 01. North ........ 9\nChapter 02: South . . . 13\nii",
            "03   East\n04   West\niii",
            "Chapter 3 — East\nThe sun rose.",
            "Chapter 4\nWest\nWe arrived.",
        )
        assertEquals(
            listOf("TABLE OF CONTENTS", "Chapter 1: North", "Chapter 2: South", "Chapter 3: East", "Chapter 4: West"),
            doc.chapters.first().paragraphs,
        )
    }

    @Test fun sectionNumbersInAReportDoNotInventChaptersOrConsumeYears() {
        val doc = clean("Contents\n1. Costs\n2. Revenue\n1", "Our financial year started in\n2024\nand ended in 2025.\n2")
        assertEquals(listOf("Contents", "1: Costs", "2: Revenue", "Our financial year started in 2024 and ended in 2025."),
            doc.chapters.single().paragraphs)
    }

    @Test fun headingMismatchNeverRemovesBodyText() {
        val doc = clean("Contents\n01   An Old Title", "Chapter 1\nA different opening sentence.")
        assertEquals(listOf("Chapter 1", "A different opening sentence."), doc.chapters.last().paragraphs)
    }

    @Test fun layoutBreaksKeepDialogueSeparateAndJoinWordsAcrossPages() {
        val doc = clean(
            "“Is the long journey finally over?”\n\n“Nearly…”\n\nAn extraor\u00AD\n1",
            "dinary trip with an AI-\nassisted guide.\n2",
        )
        assertEquals(listOf("“Is the long journey finally over?”", "“Nearly…”", "An extraordinary trip with an AI-assisted guide."),
            doc.chapters.single().paragraphs)
    }

    @Test fun onlyMarginOccurrencesOfRunningTextAreRemoved() {
        val doc = clean(*(1..4).map { "Bulletin\nReport section $it.\nBulletin\nDetails for $it.\nPage $it" }.toTypedArray())
        val text = doc.chapters.single().paragraphs.joinToString(" ")
        assertEquals(4, Regex("Bulletin").findAll(text).count())
        for (i in 1..4) assertTrue("Details for $i." in text)
    }

    @Test fun repeatedChapterHeaderDoesNotInterruptASentence() {
        val doc = clean("Chapter 1: North\nWe started our journey\n1", "Chapter 1: North\nin early May.\n2")
        assertEquals(listOf("Chapter 1: North", "We started our journey in early May."), doc.chapters.single().paragraphs)
    }

    @Test fun continuedContentsWithChapterPrefixDoNotStartANewChapter() {
        val doc = clean("Contents\nChapter 1: North ... 3", "Chapter 2: South ... 9",
            "Chapter 1\nNorth\nHere we go.", "Chapter 2\nSouth\nWe made it.")
        assertEquals(3, doc.chapters.size)
        assertEquals(listOf("Contents", "Chapter 1: North", "Chapter 2: South"), doc.chapters.first().paragraphs)
    }

    @Test fun titlePageYearAndNextHeadingStaySeparate() {
        val doc = clean("MY BOOK\n\n2026\n1", "A note to the reader\nThis is a note.\n2")
        assertEquals(listOf("MY BOOK", "2026", "A note to the reader", "This is a note."), doc.chapters.single().paragraphs)
    }

    @Test fun refreshKeepsTheChapterOpeningInsteadOfJumpingBackToContents() {
        val doc = clean("Contents\n01 North\n02 South", "Chapter 1\nNorth\nFirst stop.", "Chapter 2\nSouth\nLast stop.")
        val segments = SentenceSegmenter().segment(doc)
        val opening = segments.first { it.chapter == 2 }
        val anchor = PositionMapper.anchor(doc, segments, opening.index)!!
        assertEquals(opening.index, PositionMapper.map(anchor, doc, segments))
    }

    @Test fun refreshFindsASentenceAfterParagraphsAreSplit() {
        val before = clean("A long paragraph begins here. We stop in May. The next stop is in July.")
        val after = clean("Preface.\n\nAnother line.\n\nA long paragraph begins here.\n\nWe stop in May.\n\nThe next stop is in July.")
        val segmenter = SentenceSegmenter()
        val anchor = PositionMapper.anchor(before, segmenter.segment(before), 1)!!
        val segments = segmenter.segment(after)
        assertEquals("We stop in May.", segments[PositionMapper.map(anchor, after, segments)].text)
    }
}
