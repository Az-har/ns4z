package com.pulsarnav.app.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DiagnosticTestSuiteTest {

    @Before
    fun setup() {
        DebugLogRepository.clear()
    }

    @Test
    fun runCoreSelfTests_allBuiltInChecksPass() {
        val results = DiagnosticTestSuite.runCoreSelfTests()
        assertEquals(9, results.size)
        val failures = results.filterNot { it.passed }
        assertTrue("Self-test failures: $failures", failures.isEmpty())

        val report = DiagnosticTestSuite.formatReport(results, listOf("UnitTest=OK"))
        assertTrue(report.contains("9/9 PASSED"))
        assertTrue(report.contains("PW-JSON-01"))
        assertTrue(report.contains("PW-FMT-01"))
        assertTrue(report.contains("BLE-01"))
        assertTrue(report.contains("csum=ok"))
        assertTrue(report.contains("UnitTest=OK"))
    }

    @Test
    fun debugFilterSync_returnsOnlySyncEntries() {
        DebugLogRepository.sync("PennyWise", "Scanned 4265 tx, matched 42")
        DebugLogRepository.bleEvent("Connected")
        DebugLogRepository.error("PennyWise", "Folder access expired")

        val syncOnly = DebugLogRepository.filterEntries(DebugLogRepository.entries.value, DebugFilter.SYNC)
        assertEquals(1, syncOnly.size)
        assertEquals(DebugCategory.SYNC, syncOnly.first().category)
        assertTrue(DebugLogRepository.formatEntryLine(syncOnly.first()).contains("[SYNC]"))
    }
}
