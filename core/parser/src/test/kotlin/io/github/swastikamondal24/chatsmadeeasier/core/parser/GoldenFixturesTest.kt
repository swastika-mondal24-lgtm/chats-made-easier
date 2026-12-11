package io.github.swastikamondal24.chatsmadeeasier.core.parser

import io.github.swastikamondal24.chatsmadeeasier.core.model.ClockFormat
import io.github.swastikamondal24.chatsmadeeasier.core.model.DateOrder
import io.github.swastikamondal24.chatsmadeeasier.core.model.DateOrderSource
import io.github.swastikamondal24.chatsmadeeasier.core.model.ExportFormat
import io.github.swastikamondal24.chatsmadeeasier.core.model.ImportReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Compares the parser's output for each synthetic fixture with the expected
 * output written by hand in the matching `.expected.tsv` file.
 */
class GoldenFixturesTest {
    private fun report(name: String): ImportReport {
        val outcome = ParserTestSupport.parseFixture(name).outcome
        assertTrue("expected Success for $name but got $outcome", outcome is ParseOutcome.Success)
        return (outcome as ParseOutcome.Success).report
    }

    @Test
    fun everyFixtureMatchesItsExpectedOutput() {
        val expectedFiles = ParserTestSupport.chatsDir.listFiles { f -> f.name.endsWith(".expected.tsv") }.orEmpty()
        assertTrue("no expected files found", expectedFiles.size >= 7)
        for (expectedFile in expectedFiles.sortedBy { it.name }) {
            val fixture = expectedFile.name.removeSuffix(".expected.tsv") + ".txt"
            val actual = ParserTestSupport.parseFixture(fixture).messages.map(ParserTestSupport::toRow)
            val expected = ParserTestSupport.readExpected(expectedFile)
            assertEquals("row count for $fixture", expected.size, actual.size)
            expected.zip(actual).forEachIndexed { i, (e, a) -> assertEquals("$fixture row $i", e, a) }
        }
    }

    @Test
    fun androidDayFirstReport() {
        val r = report("synthetic_android_24h_day_first.txt")
        assertEquals(ExportFormat.ANDROID, r.exportFormat)
        assertEquals(ClockFormat.H24, r.clockFormat)
        assertEquals(DateOrder.DAY_FIRST, r.dateOrder)
        assertEquals(DateOrderSource.INFERRED_FROM_FILE, r.dateOrderSource)
        assertEquals(13, r.physicalLines)
        assertEquals(11, r.recognisedRecords)
        assertTrue(r.isClean)
    }

    @Test
    fun twelveHourMonthFirstReport() {
        val r = report("synthetic_android_12h_month_first.txt")
        assertEquals(ClockFormat.H12, r.clockFormat)
        assertEquals(DateOrder.MONTH_FIRST, r.dateOrder)
    }

    @Test
    fun iosReport() {
        val r = report("synthetic_ios_seconds.txt")
        assertEquals(ExportFormat.IOS, r.exportFormat)
        assertEquals(7, r.recognisedRecords)
    }

    @Test
    fun headerLikeContinuationReport() {
        val r = report("synthetic_header_like_continuation.txt")
        assertEquals(4, r.recognisedRecords)
        assertEquals(1, r.ambiguousRecords)
        assertEquals(0, r.failedRecords)
    }

    @Test
    fun invalidDateReport() {
        val r = report("synthetic_invalid_date.txt")
        assertEquals(5, r.physicalLines)
        assertEquals(2, r.recognisedRecords)
        assertEquals(1, r.ambiguousRecords)
        assertEquals(1, r.failedRecords)
        assertEquals(1, r.orphanLines)
        assertEquals(2, r.recordsNeedingAttention)
    }
}
