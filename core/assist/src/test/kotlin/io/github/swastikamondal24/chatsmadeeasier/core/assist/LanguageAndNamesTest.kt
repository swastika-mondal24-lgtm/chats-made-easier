package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import org.junit.Assert.assertEquals
import org.junit.Test

class LanguageAndNamesTest {
    @Test
    fun detectsTheThreeWaysOfWriting() {
        assertEquals(Language.ENGLISH, Language.of("When is the lab report due?"))
        assertEquals(Language.HINGLISH, Language.of("lab report kab submit karna hai?"))
        assertEquals(Language.HINGLISH, Language.of("kab hai?"))
        assertEquals(
            Language.HINDI,
            Language.of(
                "\u0930\u093F\u092A\u094B\u0930\u094D\u091F \u0915\u092C \u091C\u092E\u093E \u0915\u0930\u0928\u0940 \u0939\u0948?"
            )
        )
        // English words that look like Hindi ("to", "me") do not tip it over.
        assertEquals(Language.ENGLISH, Language.of("Send it to me by Friday"))
    }

    @Test
    fun namesBecomeTagsAndComeBack() {
        val q = Names.toTags("What did Ravi and asha verma decide? Ask Meena.", Chats.NAMES)
        assertEquals("What did PERSON_2 and PERSON_1 decide? Ask PERSON_3.", q)
        // A name inside another word is left alone.
        assertEquals("Ravindra", Names.toTags("Ravindra", Chats.NAMES))
        assertEquals(
            "Ravi will do it, PHONE_1 is his",
            Names.restore("PERSON_2 will do it, PHONE_1 is his", Chats.NAMES)
        )
    }

    @Test
    fun sharedFirstNamesAreNotGuessed() {
        val names = mapOf(Chats.P1 to "Asha Verma", Chats.P2 to "Asha Rao")
        assertEquals("Asha said", Names.toTags("Asha said", names))
        assertEquals("PERSON_2 said", Names.toTags("asha rao said", names))
    }

    @Test
    fun devanagariNamesMatchAsWholeWords() {
        val names = mapOf(Chats.P1 to "\u0930\u0935\u093F")
        assertEquals(
            "PERSON_1 \u0928\u0947 \u0915\u094D\u092F\u093E \u0915\u0939\u093E",
            Names.toTags("\u0930\u0935\u093F \u0928\u0947 \u0915\u094D\u092F\u093E \u0915\u0939\u093E", names)
        )
    }

    // ---- step 13c: tags the model did not copy exactly, links -------------

    private val link = Alias("URL_3")
    private val values = Chats.NAMES + (link to "https://example.org/notes?id=PERSON_1")

    @Test
    fun looselyWrittenTagsStillBecomeNames() {
        assertEquals("Ravi said", Names.restore("Person_2 said", values))
        assertEquals("Ravi said", Names.restore("PERSON 2 said", values))
        assertEquals("Ravi said", Names.restore("Person 2 said", values))
        assertEquals("Ravi said", Names.restore("person-2 said", values))
        assertEquals("Ravi said", Names.restore("Person2 said", values))
        assertEquals("Ravi's turn", Names.restore("PERSON_2's turn", values))
        // A different number is a different tag, and a tag inside a word is not a tag.
        assertEquals("PERSON_22 said", Names.restore("PERSON_22 said", values))
        assertEquals("XPERSON_2", Names.restore("XPERSON_2", values))
    }

    @Test
    fun ordinaryWordsThatLookLikeTagsStayAsWritten() {
        assertEquals("every person 2 slices", Names.restore("every person 2 slices", values))
        // A family with no values (PHONE) is never touched.
        assertEquals("Phone 1 is his", Names.restore("Phone 1 is his", values))
    }

    @Test
    fun linksComeBackInOnePass() {
        // The link itself contains "PERSON_1": it must not be replaced a second time.
        assertEquals(
            "Notes: https://example.org/notes?id=PERSON_1 from Ravi",
            Names.restore("Notes: URL_3 from PERSON_2", values)
        )
        assertEquals("https://example.org/notes?id=PERSON_1", Names.restore("url_3", values))
    }

    @Test
    fun foundListsTheValuesAnAnswerMentions() {
        assertEquals(listOf(link, Chats.P2), Names.found("See Url 3, sent by PERSON_2, and URL_3 again", values))
        assertEquals(emptyList<Alias>(), Names.found("nothing here", values))
    }

    @Test
    fun linksAreNeverTurnedIntoTags() {
        // toTags handles people only, even when the map also holds links.
        assertEquals(
            "PERSON_2 sent https://example.org/notes?id=PERSON_1",
            Names.toTags("Ravi sent https://example.org/notes?id=PERSON_1", values)
        )
    }
}
