package io.github.swastikamondal24.chatsmadeeasier.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportReportTest {
    @Test
    fun attentionCountAddsAmbiguousAndFailed() {
        val report = TestData.report(ambiguousRecords = 3, failedRecords = 2)
        assertEquals(5, report.recordsNeedingAttention)
        assertFalse(report.isClean)
    }

    @Test
    fun cleanReportHasNothingNeedingAttention() {
        assertTrue(TestData.report().isClean)
        assertFalse(TestData.report(orphanLines = 1).isClean)
    }

    @Test
    fun emptyTranscriptIsValid() {
        val report = TestData.report(physicalLines = 0, recognisedRecords = 0, first = null, last = null)
        assertTrue(report.isClean)
    }

    @Test
    fun countsCannotBeNegative() {
        assertThrows(IllegalArgumentException::class.java) { TestData.report(failedRecords = -1) }
        assertThrows(IllegalArgumentException::class.java) { TestData.report(orphanLines = -1) }
    }

    @Test
    fun ambiguousIsASubsetOfRecognised() {
        assertThrows(IllegalArgumentException::class.java) {
            TestData.report(recognisedRecords = 5, ambiguousRecords = 6)
        }
    }

    @Test
    fun recordsCannotExceedLines() {
        assertThrows(IllegalArgumentException::class.java) {
            TestData.report(physicalLines = 10, recognisedRecords = 8, failedRecords = 2, orphanLines = 1)
        }
    }

    @Test
    fun dateRangeNeedsBothEndsInOrder() {
        assertThrows(IllegalArgumentException::class.java) { TestData.report(first = null) }
        assertThrows(IllegalArgumentException::class.java) {
            TestData.report(first = TestData.time.plusDays(1), last = TestData.time)
        }
        // A single-message chat starts and ends at the same time.
        TestData.report(first = TestData.time, last = TestData.time)
    }
}
