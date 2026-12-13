package io.github.swastikamondal24.chatsmadeeasier.core.privacy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Google's newer "AQ." Auth keys are masked like the older "AIza" keys. Synthetic keys only. */
class GoogleKeyTest {
    @Test fun aqAuthKeysAreMaskedAndOrdinaryAqTextIsNot() {
        val key = "AQ." + "Ab" + "8RN6Lx" + "q".repeat(40) // built at runtime: not a real key
        val masked = session("Asha").mask("here is the gemini key $key use it")
        assertFalse(masked.contains(key))
        assertTrue(masked.contains("TOKEN_"))
        val plain = "AQ. Above all, the AQI was bad"
        assertTrue(session("Asha").mask(plain) == plain)
    }
}
