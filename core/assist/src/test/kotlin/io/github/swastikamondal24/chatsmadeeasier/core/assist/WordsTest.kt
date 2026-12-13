package io.github.swastikamondal24.chatsmadeeasier.core.assist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WordsTest {
    private fun same(a: String, b: String) = Words.same(Words.key(a), Words.key(b))

    @Test
    fun hinglishSpellingVariantsMatch() {
        assertTrue(same("accha", "acha"))
        assertTrue(same("accha", "achha"))
        assertTrue(same("theek", "thik"))
        assertTrue(same("pakka", "paka"))
    }

    @Test
    fun englishEndingsMatch() {
        assertTrue(same("meeting", "meetings"))
        assertTrue(same("submit", "submitted"))
        assertTrue(same("plans", "plan"))
    }

    @Test
    fun devanagariMatchesEnglishLetters() {
        // "\u0915\u0932" is kal; "\u092A\u0930\u0940\u0915\u094D\u0937\u093E" is pariksha; "\u092C\u0939\u0941\u0924" is bahut.
        // Consonants keep their inherent "a": kala, whose skeleton "kl" is the same as kal's.
        assertEquals("kala", Words.transliterate("\u0915\u0932"))
        assertTrue(same("\u0915\u0932", "kal"))
        assertTrue(same("\u092A\u0930\u0940\u0915\u094D\u0937\u093E", "pariksha"))
        assertTrue(same("\u092C\u0939\u0941\u0924", "bahut"))
    }

    @Test
    fun shortWordsDoNotMatchEverything() {
        assertFalse(same("kal", "kalam"))
        assertFalse(same("kal", "kaala"))
        assertFalse(same("exam", "example"))
        assertFalse(same("trip", "tropical"))
    }

    @Test
    fun tagsAreRecognised() {
        assertTrue(Words.isTag("PERSON_2"))
        assertTrue(Words.isTag("URL_13"))
        assertFalse(Words.isTag("person_2"))
        assertFalse(Words.isTag("PERSON_0"))
    }
}
