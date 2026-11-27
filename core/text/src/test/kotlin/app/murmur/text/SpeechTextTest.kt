package app.murmur.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTextTest {
    @Test fun textWithoutClosingPunctuationEndsWithAFullStop() {
        assertEquals("Introduction.", SpeechText.endSentence("Introduction"))
        assertEquals("It works.", SpeechText.endSentence("It works."))
        assertEquals("Really?", SpeechText.endSentence("Really?"))
        assertEquals("He said \"stop.\"", SpeechText.endSentence("He said \"stop.\""))
        assertEquals("He said \"stop.\"", SpeechText.endSentence("He said \"stop\""))
        assertEquals("Ingredients.", SpeechText.endSentence("Ingredients:"))
        assertEquals("First item.", SpeechText.endSentence("First item,"))
        assertEquals("(see below.)", SpeechText.endSentence("(see below)"))
        assertEquals("", SpeechText.endSentence("  "))
    }

    @Test fun aLinkAtTheEndOfASentenceKeepsTheFullStop() {
        assertEquals("Read it at link to example dot com.", SpeechText.normalize("Read it at https://example.com."))
        assertEquals("See link to a dot org, then go.", SpeechText.normalize("See www.a.org, then go."))
    }

    @Test fun symbolsThatArentMarkdownStay() {
        assertEquals("C# is a language.", SpeechText.normalize("C# is a language."))
        assertEquals("5 * 3 is 15", SpeechText.normalize("5 * 3 is 15"))
        assertEquals("Define __init__ first.", SpeechText.normalize("Define __init__ first."))
        assertEquals("An important point", SpeechText.normalize("An *important* point"))
        assertEquals("Title", SpeechText.normalize("## Title"))
        assertEquals("Run make now", SpeechText.normalize("Run `make` now"))
    }

    @Test fun rangesInCodeAndEllipses() {
        assertEquals("for i in 1..10", SpeechText.normalize("for i in 1..10"))
        assertEquals("Wait! what?", SpeechText.normalize("Wait!!! what??"))
        assertEquals("Well, I think so.", SpeechText.normalize("Well... I think so."))
        assertEquals("And then.", SpeechText.normalize("And then…"))
    }

    @Test fun subtractionIsntARange() {
        assertEquals("10 minus 3 = 7", SpeechText.normalize("10 - 3 = 7"))
        assertEquals("pages 10 to 12", SpeechText.normalize("pages 10 - 12"))
    }

    @Test fun normalizesUrlsAndSymbols() {
        assertEquals(
            "See link to example dot com and 50 percent off",
            SpeechText.normalize("See https://www.example.com/a?b=1 & 50% off"),
        )
        assertEquals("Fact.", SpeechText.normalize("Fact.[12]"))
        assertEquals("Bold text", SpeechText.normalize("**Bold** text"))
    }

    @Test fun dashesBecomePauses() {
        assertEquals(
            "Minnesota, and the people are calling for it, corruption.",
            SpeechText.normalize("Minnesota - and the people are calling for it - corruption."),
        )
        assertEquals("Trump", SpeechText.normalize("-Trump"))
        assertEquals("Mark Twain", SpeechText.normalize("— Mark Twain"))
        assertEquals("It was late, too late.", SpeechText.normalize("It was late—too late."))
        assertEquals("It was late, too late.", SpeechText.normalize("It was late -- too late."))
        assertEquals("It was late, too late.", SpeechText.normalize("It was late--too late."))
        assertEquals("A well-known, 1-5 page memo", SpeechText.normalize("A well-known, 1-5 page memo"))
        assertEquals("-5 degrees", SpeechText.normalize("-5 degrees"))
        assertEquals("Pages 10 to 12", SpeechText.normalize("Pages 10 – 12"))
    }

    @Test fun fastStartSplitsAtFirstClause() {
        val text = "When the morning came, the travellers packed their bags and set off along the old road toward the hills."
        val parts = SpeechText.splitForFastStart(text)
        assertEquals("When the morning came,", parts[0])
        assertEquals(2, parts.size)
    }

    @Test fun fastStartLeavesShortTextAlone() {
        assertEquals(listOf("Short sentence."), SpeechText.splitForFastStart("Short sentence."))
    }

    @Test fun fastStartFallsBackToSpace() {
        val text = "a".repeat(10) + " " + "word ".repeat(40)
        val parts = SpeechText.splitForFastStart(text.trim())
        assertTrue(parts[0].length <= 80)
        assertEquals(2, parts.size)
    }
}
