package com.pulsarnav.app.maintenance

import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class PennyWiseSyncHelpersTest {

    private fun streamOf(text: String): BufferedInputStream =
        BufferedInputStream(ByteArrayInputStream(text.toByteArray(StandardCharsets.UTF_8)), 16 * 1024)

    @Test
    fun detectIsCsvFormat_handlesExtensionsMimeBomAndResetsStream() {
        assertTrue(PennyWiseBackupParser.detectIsCsvFormat("backup.CSV", "application/json", streamOf("{}")))
        assertFalse(PennyWiseBackupParser.detectIsCsvFormat("daily.pennywisebackup", "text/csv", streamOf("a,b")))
        assertFalse(PennyWiseBackupParser.detectIsCsvFormat("daily.json", "text/plain", streamOf("a,b")))
        assertTrue(PennyWiseBackupParser.detectIsCsvFormat("export.bin", "text/csv; charset=utf-8", streamOf("{}")))

        val bomJson = streamOf("\uFEFF   \n\t {\"database\":{\"transactions\":[]}}")
        assertFalse(PennyWiseBackupParser.detectIsCsvFormat("export.txt", "text/plain", bomJson))
        assertEquals(0xEF, bomJson.read())

        val csvStream = streamOf("\uFEFFid,amount,category\n1,500,Petrol\n")
        assertTrue(PennyWiseBackupParser.detectIsCsvFormat("export.txt", null, csvStream))
        assertEquals(0xEF, csvStream.read())

        val emptyStream = streamOf("   \n ")
        assertFalse(PennyWiseBackupParser.detectIsCsvFormat("empty.bin", null, emptyStream))
        assertEquals(' '.code, emptyStream.read())
    }

    @Test
    fun scanDirectoryTree_skipsUnreadableSubdirsCyclesAndZeroByteFiles() {
        val tree = mapOf(
            "root" to listOf(
                PennyWiseFuelSyncManager.FolderEntry("restricted", "Android", 0L, 0L, isDirectory = true),
                PennyWiseFuelSyncManager.FolderEntry("pw", "PennyWise", 0L, 0L, isDirectory = true),
                PennyWiseFuelSyncManager.FolderEntry("root", "self-loop", 0L, 0L, isDirectory = true),
                PennyWiseFuelSyncManager.FolderEntry("empty", "latest.pennywisebackup", 9_000L, 0L, isDirectory = false)
            ),
            "pw" to listOf(
                PennyWiseFuelSyncManager.FolderEntry("csv1", "backup.csv", 5_000L, 120L, isDirectory = false),
                PennyWiseFuelSyncManager.FolderEntry("json1", "backup.pennywisebackup", 5_000L, 200L, isDirectory = false),
                PennyWiseFuelSyncManager.FolderEntry("deep1", "2026", 0L, 0L, isDirectory = true)
            ),
            "deep1" to listOf(
                PennyWiseFuelSyncManager.FolderEntry("deep2", "12", 0L, 0L, isDirectory = true)
            ),
            "deep2" to listOf(
                PennyWiseFuelSyncManager.FolderEntry("too_deep", "newer.pennywisebackup", 99_999L, 300L, isDirectory = false)
            )
        )

        val res = PennyWiseFuelSyncManager.scanDirectoryTree("root") { dirId ->
            if (dirId == "restricted") throw SecurityException("denied")
            tree[dirId].orEmpty()
        }

        assertNotNull(res.latest)
        // Equal timestamp prefers native .pennywisebackup over .csv; depth 3 is ignored; 0-byte file skipped
        assertEquals("json1", res.latest!!.documentId)
        assertEquals(1, res.unreadableDirs)
        assertEquals(1, res.zeroByteSkipped)
        assertEquals(2, res.candidatesFound)
        assertFalse(res.capped)
    }

    @Test
    fun scanDirectoryTree_flagsCappedForMaxDirsAndMaxEntries() {
        val manyDirs = (1..5).map { idx ->
            PennyWiseFuelSyncManager.FolderEntry("d$idx", "sub$idx", 0L, 0L, isDirectory = true)
        }
        val dirCapRes = PennyWiseFuelSyncManager.scanDirectoryTree("root", maxDirs = 3) { dirId ->
            if (dirId == "root") manyDirs else emptyList()
        }
        assertTrue(dirCapRes.capped)
        assertNull(dirCapRes.latest)

        val manyFiles = (1..6).map { idx ->
            PennyWiseFuelSyncManager.FolderEntry("f$idx", "note$idx.txt", 100L, 10L, isDirectory = false)
        }
        val fileCapRes = PennyWiseFuelSyncManager.scanDirectoryTree("root", maxEntries = 4) { manyFiles }
        assertTrue(fileCapRes.capped)
        assertEquals(4, fileCapRes.filesSeen)
    }

    @Test(expected = SecurityException::class)
    fun scanDirectoryTree_rethrowsRootSecurityException() {
        PennyWiseFuelSyncManager.scanDirectoryTree("root") {
            throw SecurityException("folder grant expired")
        }
    }

    @Test
    fun detectIsCsvFormat_handlesLeadingWhitespaceBeyondMarkLimitWithoutBreakingReset() {
        val paddedJson = " ".repeat(17_000) + """{"database":{"transactions":[]}}"""
        val stream = streamOf(paddedJson)
        assertFalse(PennyWiseBackupParser.detectIsCsvFormat("export.txt", "text/plain", stream))
        // Stream must still be positioned at offset 0 so downstream JSON parser succeeds
        val parsed = PennyWiseBackupParser.parseJsonBackup(
            InputStreamReader(stream, StandardCharsets.UTF_8),
            ZoneOffset.UTC,
            "INR"
        )
        assertTrue("Expected Success after reset, got $parsed", parsed is PennyWiseParseResult.Success)
    }

    @Test
    fun scanDirectoryTree_findsPennyWiseSubdirEvenWhenDownloadExceedsDirAndFileCaps() {
        val unrelatedDirs = (1..5).map { idx ->
            PennyWiseFuelSyncManager.FolderEntry("u$idx", "unrelated_$idx", 0L, 0L, isDirectory = true)
        }
        val unrelatedFiles = (1..6).map { idx ->
            PennyWiseFuelSyncManager.FolderEntry("f$idx", "download_$idx.pdf", 100L, 10L, isDirectory = false)
        }
        val tree = mapOf(
            "root" to (unrelatedFiles + unrelatedDirs + listOf(
                PennyWiseFuelSyncManager.FolderEntry("pw", "PennyWise", 0L, 0L, isDirectory = true)
            )),
            "pw" to listOf(
                PennyWiseFuelSyncManager.FolderEntry("pw_2026", "2026", 0L, 0L, isDirectory = true)
            ),
            "pw_2026" to listOf(
                PennyWiseFuelSyncManager.FolderEntry("pw_backup", "backup.pennywisebackup", 5_000L, 512L, isDirectory = false)
            )
        )
        val res = PennyWiseFuelSyncManager.scanDirectoryTree("root", maxDepth = 2, maxDirs = 4, maxEntries = 3) { dirId ->
            tree[dirId].orEmpty()
        }
        assertNotNull(res.latest)
        assertEquals("pw_backup", res.latest!!.documentId)
        assertTrue(res.capped)
        assertTrue(res.dirsScanned <= 4)
    }

    @Test
    fun runExclusiveWithPendingResync_drainsQueuedAndPreUnlockForceResync() {
        val mutex = Mutex()
        val pending = AtomicBoolean(false)
        val drainRuns = AtomicInteger(0)
        val injectedPreUnlockRace = AtomicBoolean(false)
        val manualOutcome = PennyWiseSyncOutcome.Imported(count = 2, baselined = 0, scanned = 10, fileName = "manual.csv")
        val drainedOutcome = PennyWiseSyncOutcome.Imported(count = 5, baselined = 0, scanned = 20, fileName = "folder.pennywisebackup")

        // Manual pull returns its own primary outcome and drains a force resync queued right before unlock()
        val returnedManual = PennyWiseFuelSyncManager.runExclusiveWithPendingResync(
            mutex = mutex,
            pendingForceResync = pending,
            queueOnBusy = false,
            primaryControlsReturn = true,
            onBusy = {},
            onRunPrimary = { manualOutcome },
            onDrainForceResync = {
                drainRuns.incrementAndGet()
                drainedOutcome
            },
            onFinishUnlock = {
                if (injectedPreUnlockRace.compareAndSet(false, true)) {
                    // Simulate another thread setting pendingForceResync between getAndSet(false) and unlock()
                    pending.set(true)
                }
            }
        )
        assertEquals(manualOutcome, returnedManual)
        assertEquals(1, drainRuns.get())
        assertFalse(pending.get())
        assertFalse(mutex.isLocked)

        // Non-forced sync must NOT clear an already-pending forced resync before its primary run
        pending.set(true)
        drainRuns.set(0)
        val returnedSync = PennyWiseFuelSyncManager.runExclusiveWithPendingResync(
            mutex = mutex,
            pendingForceResync = pending,
            queueOnBusy = false,
            primaryControlsReturn = false,
            onBusy = {},
            onRunPrimary = { PennyWiseSyncOutcome.SkippedUnchanged },
            onDrainForceResync = {
                drainRuns.incrementAndGet()
                drainedOutcome
            },
            onFinishUnlock = {}
        )
        assertEquals(drainedOutcome, returnedSync)
        assertEquals(1, drainRuns.get())
        assertFalse(pending.get())
    }
}
