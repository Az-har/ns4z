package com.pulsarnav.app.maintenance

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.pulsarnav.app.R
import com.pulsarnav.app.data.AppSettings
import com.pulsarnav.app.debug.DebugCategory
import com.pulsarnav.app.debug.DebugLogRepository
import com.pulsarnav.app.receiver.PennyWiseFuelActionReceiver
import com.pulsarnav.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.io.BufferedInputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class PennyWiseSyncState(
    val folderUri: String? = null,
    val folderLabel: String = "No folder selected",
    val importPastEntries: Boolean = false,
    val isSyncing: Boolean = false,
    val lastSyncMs: Long = 0L,
    val statusMessage: String = "Pick your PennyWise backup folder to auto-log Petrol/Fuel refills",
    val lastFileName: String = "",
    val lastScannedCount: Int = 0,
    val lastMatchedCount: Int = 0,
    val lastAddedCount: Int = 0
) {
    val isConfigured: Boolean get() = !folderUri.isNullOrBlank()
}

sealed class PennyWiseSyncOutcome {
    data class Imported(
        val count: Int,
        val baselined: Int,
        val scanned: Int,
        val matched: Int = count,
        val skippedSeen: Int = 0,
        val skippedIgnored: Int = 0,
        val skippedExisting: Int = 0,
        val fileName: String = ""
    ) : PennyWiseSyncOutcome()
    data class Baselined(val count: Int, val scanned: Int, val fileName: String = "") : PennyWiseSyncOutcome()
    data object SkippedUnchanged : PennyWiseSyncOutcome()
    data object SkippedUnconfigured : PennyWiseSyncOutcome()
    data object SkippedBusy : PennyWiseSyncOutcome()
    data class Failed(val reason: String) : PennyWiseSyncOutcome()
}

/**
 * Coordinates SAF-based reading of PennyWise AI daily backup folders (`.pennywisebackup` JSON or `.csv`),
 * deduplication, baseline tracking, immediate PARTIAL auto-logging, and actionable confirmation notifications.
 */
class PennyWiseFuelSyncManager private constructor(private val context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private val configGeneration = AtomicInteger(0)
    private val pendingForceResync = AtomicBoolean(false)
    @Volatile
    private var notificationChannelRegistered = false

    private val _syncState = MutableStateFlow(loadState())
    val syncState: StateFlow<PennyWiseSyncState> = _syncState.asStateFlow()

    internal data class FolderEntry(
        val documentId: String,
        val displayName: String,
        val lastModified: Long,
        val sizeBytes: Long,
        val isDirectory: Boolean
    )

    internal data class BackupFileCandidate(
        val documentId: String,
        val displayName: String,
        val lastModified: Long,
        val sizeBytes: Long,
        val isCsv: Boolean
    )

    internal data class FolderScanResult(
        val latest: BackupFileCandidate?,
        val dirsScanned: Int,
        val filesSeen: Int,
        val candidatesFound: Int,
        val zeroByteSkipped: Int,
        val unreadableDirs: Int,
        val capped: Boolean
    )

    companion object {
        private const val TAG = "PennyWiseFuelSync"
        private const val PREFS_NAME = "pulsarnav_pennywise_sync"

        private const val KEY_FOLDER_URI = "folder_uri"
        private const val KEY_FOLDER_LABEL = "folder_label"
        private const val KEY_LAST_SIGNATURE = "last_file_signature"
        private const val KEY_BASELINE_DONE = "baseline_done"
        private const val KEY_SEEN_IDS = "seen_ids"
        private const val KEY_IGNORED_IDS = "ignored_ids"
        private const val KEY_IMPORT_PAST = "import_past_entries"
        private const val KEY_LAST_SYNC_MS = "last_sync_ms"
        private const val KEY_LAST_STATUS = "last_status_message"
        private const val KEY_LAST_FILE_NAME = "last_file_name"
        private const val KEY_LAST_SCANNED = "last_scanned_count"
        private const val KEY_LAST_MATCHED = "last_matched_count"
        private const val KEY_LAST_ADDED = "last_added_count"
        private const val MAX_SCAN_DEPTH = 2
        private const val MAX_SCAN_DIRS = 64
        private const val MAX_SCAN_ENTRIES = 2000

        private data class ScanNode(val dirId: String, val depth: Int, val isPreferred: Boolean)

        internal fun runExclusiveWithPendingResync(
            mutex: Mutex,
            pendingForceResync: AtomicBoolean,
            queueOnBusy: Boolean,
            primaryControlsReturn: Boolean,
            onBusy: () -> Unit,
            onRunPrimary: () -> PennyWiseSyncOutcome,
            onDrainForceResync: () -> PennyWiseSyncOutcome,
            onFinishUnlock: () -> Unit
        ): PennyWiseSyncOutcome {
            if (!mutex.tryLock()) {
                if (queueOnBusy) pendingForceResync.set(true)
                onBusy()
                return PennyWiseSyncOutcome.SkippedBusy
            }
            var hasRunPrimary = false
            var primaryOutcome: PennyWiseSyncOutcome = PennyWiseSyncOutcome.SkippedBusy
            var lastOutcome: PennyWiseSyncOutcome = PennyWiseSyncOutcome.SkippedBusy
            while (true) {
                try {
                    if (!hasRunPrimary) {
                        if (queueOnBusy) pendingForceResync.set(false)
                        primaryOutcome = onRunPrimary()
                        lastOutcome = primaryOutcome
                        hasRunPrimary = true
                    }
                    while (pendingForceResync.getAndSet(false)) {
                        lastOutcome = onDrainForceResync()
                    }
                } finally {
                    try {
                        onFinishUnlock()
                    } finally {
                        mutex.unlock()
                    }
                }
                // Re-check after unlock to close the TOCTOU window between getAndSet(false) and unlock()
                if (!pendingForceResync.get() || !mutex.tryLock()) {
                    break
                }
            }
            return if (primaryControlsReturn) primaryOutcome else lastOutcome
        }

        internal fun scanDirectoryTree(
            rootId: String,
            maxDepth: Int = MAX_SCAN_DEPTH,
            maxDirs: Int = MAX_SCAN_DIRS,
            maxEntries: Int = MAX_SCAN_ENTRIES,
            listChildren: (dirId: String) -> List<FolderEntry>
        ): FolderScanResult {
            val queue = ArrayDeque<ScanNode>()
            val visitedDirs = HashSet<String>()
            queue.add(ScanNode(rootId, 0, isPreferred = false))
            visitedDirs.add(rootId)

            var newest: BackupFileCandidate? = null
            var dirsScanned = 0
            var nonPreferredFilesSeen = 0
            var preferredFilesSeen = 0
            var candidatesFound = 0
            var zeroByteSkipped = 0
            var unreadableDirs = 0
            var capped = false

            while (queue.isNotEmpty()) {
                if (dirsScanned >= maxDirs) {
                    capped = true
                    break
                }
                val node = queue.removeFirst()
                if (!node.isPreferred && nonPreferredFilesSeen >= maxEntries) {
                    capped = true
                    continue
                }
                val children = try {
                    listChildren(node.dirId)
                } catch (e: Exception) {
                    // Fail loudly only on root; skip unreadable nested folders (e.g. Android/data inside Download)
                    if (node.depth == 0) throw e
                    unreadableDirs++
                    continue
                }
                dirsScanned++

                for (entry in children) {
                    if (entry.isDirectory) {
                        if (node.depth < maxDepth && entry.documentId !in visitedDirs) {
                            val isPreferred = node.isPreferred || entry.displayName.contains("pennywise", ignoreCase = true)
                            val childNode = ScanNode(entry.documentId, node.depth + 1, isPreferred)
                            if (visitedDirs.size < maxDirs) {
                                visitedDirs.add(entry.documentId)
                                if (isPreferred) queue.addFirst(childNode) else queue.addLast(childNode)
                            } else if (isPreferred && queue.isNotEmpty() && !queue.last().isPreferred) {
                                // Prevent unrelated folders (e.g. Telegram/WhatsApp) from starving Download/PennyWise
                                visitedDirs.remove(queue.removeLast().dirId)
                                visitedDirs.add(entry.documentId)
                                queue.addFirst(childNode)
                                capped = true
                            } else {
                                capped = true
                            }
                        }
                        continue
                    }

                    if (node.isPreferred) {
                        if (preferredFilesSeen >= maxEntries) {
                            capped = true
                            continue
                        }
                        preferredFilesSeen++
                    } else {
                        if (nonPreferredFilesSeen >= maxEntries) {
                            capped = true
                            continue
                        }
                        nonPreferredFilesSeen++
                    }
                    val lowerName = entry.displayName.lowercase(Locale.US)
                    val isBackup = lowerName.endsWith(".pennywisebackup")
                    val isCsv = !isBackup && lowerName.endsWith(".csv")
                    if (!isBackup && !isCsv) continue

                    // Skip confirmed 0-byte files so an in-progress empty file does not mask the previous valid backup
                    if (entry.sizeBytes == 0L) {
                        zeroByteSkipped++
                        continue
                    }

                    candidatesFound++
                    val candidate = BackupFileCandidate(
                        documentId = entry.documentId,
                        displayName = entry.displayName,
                        lastModified = entry.lastModified,
                        sizeBytes = entry.sizeBytes,
                        isCsv = isCsv
                    )
                    val current = newest
                    if (current == null || isCandidateNewer(candidate, current)) {
                        newest = candidate
                    }
                }
            }
            return FolderScanResult(
                latest = newest,
                dirsScanned = dirsScanned,
                filesSeen = nonPreferredFilesSeen + preferredFilesSeen,
                candidatesFound = candidatesFound,
                zeroByteSkipped = zeroByteSkipped,
                unreadableDirs = unreadableDirs,
                capped = capped
            )
        }

        internal fun isCandidateNewer(candidate: BackupFileCandidate, current: BackupFileCandidate): Boolean {
            if (candidate.lastModified != current.lastModified) {
                return candidate.lastModified > current.lastModified
            }
            // On equal timestamp, prefer native .pennywisebackup over .csv
            if (candidate.isCsv != current.isCsv) {
                return !candidate.isCsv
            }
            return candidate.displayName.lowercase(Locale.US) > current.displayName.lowercase(Locale.US)
        }

        const val CHANNEL_ID = "pulsarnav_pennywise_fuel"
        private const val NOTIF_GROUP_KEY = "pulsarnav_pennywise_fuel_group"
        const val NOTIF_ID_ENTRY_TAGGED = 40_000
        private const val NOTIF_ID_SUMMARY = 49_999
        private const val MAX_INDIVIDUAL_NOTIFS_PER_SYNC = 4

        const val ACTION_EDIT_FUEL_ENTRY = "com.pulsarnav.action.EDIT_FUEL_ENTRY"
        const val ACTION_MARK_OTHER_VEHICLE = "com.pulsarnav.action.PW_MARK_OTHER_VEHICLE"
        const val ACTION_SET_FULL_TANK = "com.pulsarnav.action.PW_SET_FULL_TANK"
        const val ACTION_SET_RESERVE = "com.pulsarnav.action.PW_SET_RESERVE"

        const val EXTRA_FUEL_ENTRY_ID = "extra_fuel_entry_id"

        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: PennyWiseFuelSyncManager? = null

        fun getInstance(context: Context): PennyWiseFuelSyncManager {
            return instance ?: synchronized(this) {
                instance ?: PennyWiseFuelSyncManager(context.applicationContext).also { instance = it }
            }
        }
    }

    fun hasFolderConfigured(): Boolean = !prefs.getString(KEY_FOLDER_URI, null).isNullOrBlank()

    fun setFolderUri(treeUri: Uri) {
        val label = deriveFolderLabel(treeUri)
        configGeneration.incrementAndGet()
        synchronized(this) {
            prefs.edit()
                .putString(KEY_FOLDER_URI, treeUri.toString())
                .putString(KEY_FOLDER_LABEL, label)
                .remove(KEY_LAST_SIGNATURE)
                .remove(KEY_LAST_SYNC_MS)
                .remove(KEY_LAST_FILE_NAME)
                .remove(KEY_LAST_SCANNED)
                .remove(KEY_LAST_MATCHED)
                .remove(KEY_LAST_ADDED)
                .putBoolean(KEY_BASELINE_DONE, false)
                .putString(KEY_LAST_STATUS, "Folder linked — scanning latest backup...")
                .apply()
        }
        _syncState.value = loadState()
        syncNowAsync(force = true)
    }

    fun setImportPastEntries(enabled: Boolean, triggerSync: Boolean = true) {
        configGeneration.incrementAndGet()
        synchronized(this) {
            val editor = prefs.edit().putBoolean(KEY_IMPORT_PAST, enabled)
            if (enabled) editor.remove(KEY_LAST_SIGNATURE)
            editor.apply()
        }
        _syncState.value = loadState()
        if (enabled && triggerSync && hasFolderConfigured()) {
            syncNowAsync(force = true)
        }
    }

    fun markIgnored(entryId: String, commitSync: Boolean = false) {
        if (!PennyWiseBackupParser.isValidPennyWiseEntryId(entryId)) return
        synchronized(this) {
            val ignored = HashSet(prefs.getStringSet(KEY_IGNORED_IDS, emptySet()) ?: emptySet())
            val seen = HashSet(prefs.getStringSet(KEY_SEEN_IDS, emptySet()) ?: emptySet())
            ignored.add(entryId)
            seen.add(entryId)
            val editor = prefs.edit()
                .putStringSet(KEY_IGNORED_IDS, ignored)
                .putStringSet(KEY_SEEN_IDS, seen)
            if (commitSync) editor.commit() else editor.apply()
        }
    }

    fun syncIfDueAsync() {
        scope.launch {
            if (!hasFolderConfigured()) {
                DebugLogRepository.logRateLimited(
                    key = "pw_no_folder",
                    minIntervalMs = 300_000L,
                    category = DebugCategory.SYNC,
                    tag = "PennyWise",
                    summary = "Auto-sync skipped (no folder configured)"
                )
                return@launch
            }
            syncInternal(force = false)
        }
    }

    fun syncNowAsync(force: Boolean = true, onComplete: ((PennyWiseSyncOutcome) -> Unit)? = null) {
        scope.launch {
            val outcome = syncInternal(force = force)
            onComplete?.invoke(outcome)
        }
    }

    fun importFromFileUri(fileUri: Uri, onComplete: ((PennyWiseSyncOutcome) -> Unit)? = null) {
        scope.launch {
            val outcome = runExclusiveWithPendingResync(
                mutex = syncMutex,
                pendingForceResync = pendingForceResync,
                queueOnBusy = false,
                primaryControlsReturn = true,
                onBusy = {
                    DebugLogRepository.sync("PennyWise", "Manual file pull skipped (sync already running)")
                },
                onRunPrimary = { runSingleFileImport(fileUri, configGeneration.get()) },
                onDrainForceResync = { runSingleSync(force = true, generation = configGeneration.get()) },
                onFinishUnlock = {
                    if (_syncState.value.isSyncing) {
                        updateStatus(isSyncing = false, message = _syncState.value.statusMessage)
                    }
                }
            )
            onComplete?.invoke(outcome)
        }
    }

    fun resetSyncCache() {
        configGeneration.incrementAndGet()
        synchronized(this) {
            prefs.edit()
                .remove(KEY_LAST_SIGNATURE)
                .remove(KEY_LAST_SYNC_MS)
                .remove(KEY_LAST_FILE_NAME)
                .remove(KEY_LAST_SCANNED)
                .remove(KEY_LAST_MATCHED)
                .remove(KEY_LAST_ADDED)
                .putBoolean(KEY_BASELINE_DONE, false)
                .remove(KEY_SEEN_IDS)
                .putString(KEY_LAST_STATUS, "Sync cache reset — tap Pull Now or Pull File")
                .apply()
        }
        _syncState.value = loadState()
        DebugLogRepository.sync("PennyWise", "Sync cache reset (baseline/seen/signature cleared; ignored IDs & fuel log kept)")
    }

    fun buildDiagnosticsReport(): String {
        val uriRaw = prefs.getString(KEY_FOLDER_URI, null)?.takeIf { it.isNotBlank() }
        val label = prefs.getString(KEY_FOLDER_LABEL, null) ?: "No folder selected"
        val baselineDone = prefs.getBoolean(KEY_BASELINE_DONE, false)
        val seenCount = prefs.getStringSet(KEY_SEEN_IDS, emptySet())?.size ?: 0
        val ignoredCount = prefs.getStringSet(KEY_IGNORED_IDS, emptySet())?.size ?: 0
        val importPast = prefs.getBoolean(KEY_IMPORT_PAST, false)
        val lastSig = prefs.getString(KEY_LAST_SIGNATURE, null)
        val lastSyncMs = prefs.getLong(KEY_LAST_SYNC_MS, 0L)
        val lastStatus = prefs.getString(KEY_LAST_STATUS, null) ?: "Never synced"
        val lastFile = prefs.getString(KEY_LAST_FILE_NAME, null).orEmpty()
        val lastScanned = prefs.getInt(KEY_LAST_SCANNED, 0)
        val lastMatched = prefs.getInt(KEY_LAST_MATCHED, 0)
        val lastAdded = prefs.getInt(KEY_LAST_ADDED, 0)
        val appSettings = AppSettings.getInstance(context)
        val expectedCurrency = if (appSettings.currentCurrencySymbol == "₹") "INR" else "ALL"
        val hasPersistedRead = if (uriRaw != null) {
            try {
                val parsed = Uri.parse(uriRaw)
                context.contentResolver.persistedUriPermissions.any {
                    it.uri == parsed && it.isReadPermission
                }
            } catch (_: Exception) {
                false
            }
        } else {
            false
        }
        val scanLine = if (uriRaw == null) {
            "not configured"
        } else {
            try {
                val scan = scanBackupFolder(Uri.parse(uriRaw))
                val newestInfo = scan.latest?.let { c ->
                    val ageMin = if (c.lastModified > 0L) ((System.currentTimeMillis() - c.lastModified) / 60_000L).coerceAtLeast(0L) else -1L
                    "newest=${c.displayName} (${c.sizeBytes}B, age=${if (ageMin >= 0) "${ageMin}m" else "unknown"}, csv=${c.isCsv})"
                } ?: "newest=NONE"
                val unreadablePart = if (scan.unreadableDirs > 0) " unreadableDirs=${scan.unreadableDirs}" else ""
                "dirs=${scan.dirsScanned} files=${scan.filesSeen} candidates=${scan.candidatesFound} zeroByte=${scan.zeroByteSkipped}$unreadablePart capped=${scan.capped} $newestInfo"
            } catch (se: SecurityException) {
                "ERROR SecurityException (folder access expired)"
            } catch (e: Exception) {
                "ERROR ${e::class.java.simpleName}"
            }
        }
        val lastSyncText = if (lastSyncMs > 0L) {
            Instant.ofEpochMilli(lastSyncMs).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US))
        } else {
            "never"
        }
        return buildString {
            appendLine("PennyWise Sync Diagnostics")
            appendLine("----------------------------------------")
            appendLine("Folder configured: ${uriRaw != null} ($label)")
            appendLine("SAF persisted read grant: $hasPersistedRead")
            appendLine("Folder scan (depth <= $MAX_SCAN_DEPTH): $scanLine")
            appendLine("baseline_done: $baselineDone")
            appendLine("import_past_entries: $importPast")
            appendLine("seen_ids: $seenCount • ignored_ids: $ignoredCount")
            appendLine("expected_currency: $expectedCurrency • petrol_price: ${appSettings.petrolPricePerLiter}")
            appendLine("POST_NOTIFICATIONS granted: ${canPostNotifications()}")
            appendLine("Last sync: $lastSyncText")
            appendLine("Last file: ${lastFile.ifBlank { "none" }} (scanned=$lastScanned matched=$lastMatched added=$lastAdded)")
            appendLine("Last signature cached: ${!lastSig.isNullOrBlank()}")
            append("Last status: $lastStatus")
        }
    }

    private fun runSingleFileImport(fileUri: Uri, generation: Int): PennyWiseSyncOutcome {
        updateStatus(isSyncing = true, message = "Reading selected backup file...")
        val meta = querySingleFileMeta(fileUri)
        val displayName = meta.first
        val sizeBytes = meta.second
        DebugLogRepository.sync("PennyWise", "Manual file pull started: $displayName (${if (sizeBytes >= 0) "${sizeBytes}B" else "size=?"})")
        if (sizeBytes > PennyWiseBackupParser.MAX_BACKUP_BYTES) {
            return failWith("Selected backup exceeds 32 MB safety limit.", generation, fileName = displayName)
        }
        val appSettings = AppSettings.getInstance(context)
        val expectedCurrency = if (appSettings.currentCurrencySymbol == "₹") "INR" else null
        val importPast = prefs.getBoolean(KEY_IMPORT_PAST, false)

        val parseResult = try {
            val rawStream = context.contentResolver.openInputStream(fileUri)
                ?: return failWith("Could not open selected backup file.", generation, fileName = displayName)
            BufferedInputStream(BoundedInputStream(rawStream, PennyWiseBackupParser.MAX_BACKUP_BYTES), 16 * 1024).use { stream ->
                val isCsv = PennyWiseBackupParser.detectIsCsvFormat(displayName, context.contentResolver.getType(fileUri), stream)
                DebugLogRepository.sync("PennyWise", "Detected format: ${if (isCsv) "CSV" else "JSON"} ($displayName)")
                InputStreamReader(stream, StandardCharsets.UTF_8).use { reader ->
                    if (isCsv) {
                        PennyWiseBackupParser.parseCsvBackup(
                            reader = reader,
                            zoneId = ZoneId.systemDefault(),
                            expectedCurrency = expectedCurrency
                        )
                    } else {
                        PennyWiseBackupParser.parseJsonBackup(
                            reader = reader,
                            zoneId = ZoneId.systemDefault(),
                            expectedCurrency = expectedCurrency
                        )
                    }
                }
            }
        } catch (_: SecurityException) {
            return failWith("Permission denied reading selected file.", generation, fileName = displayName)
        } catch (e: Exception) {
            return failWith("Failed reading selected backup (${e::class.java.simpleName}).", generation, fileName = displayName)
        }

        if (configGeneration.get() != generation) {
            DebugLogRepository.sync("PennyWise", "Manual file pull aborted (settings changed during read)")
            return PennyWiseSyncOutcome.Failed("Settings changed during pull — tap Pull File again.")
        }

        return when (parseResult) {
            is PennyWiseParseResult.Encrypted -> {
                saveResult(
                    signature = null,
                    statusMessage = parseResult.reason,
                    generation = generation,
                    fileName = displayName,
                    scannedCount = 0,
                    matchedCount = 0,
                    addedCount = 0
                )
                DebugLogRepository.error("PennyWise", "Encrypted file rejected: $displayName")
                PennyWiseSyncOutcome.Failed(parseResult.reason)
            }
            is PennyWiseParseResult.Invalid -> {
                saveResult(
                    signature = null,
                    statusMessage = parseResult.reason,
                    generation = generation,
                    fileName = displayName,
                    scannedCount = 0,
                    matchedCount = 0,
                    addedCount = 0
                )
                DebugLogRepository.error("PennyWise", "Invalid file ($displayName): ${parseResult.reason}")
                PennyWiseSyncOutcome.Failed(parseResult.reason)
            }
            is PennyWiseParseResult.Success -> {
                val applied = applySyncSuccess(
                    parseResult = parseResult,
                    signature = null, // Do not overwrite folder auto-sync signature on manual single-file pulls
                    importPast = importPast,
                    appSettings = appSettings,
                    generation = generation,
                    fileName = displayName,
                    sourceLabel = "manual file"
                )
                if (applied === PennyWiseSyncOutcome.SkippedBusy) {
                    DebugLogRepository.sync("PennyWise", "Manual file pull aborted (settings changed before commit)")
                    PennyWiseSyncOutcome.Failed("Settings changed during pull — tap Pull File again.")
                } else {
                    applied
                }
            }
        }
    }

    private fun querySingleFileMeta(uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "backup" } ?: "backup"
        var size = -1L
        try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        name = cursor.getString(nameIdx)?.takeIf { it.isNotBlank() } ?: name
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        } catch (_: Exception) {}
        return name to size
    }

    private fun syncInternal(force: Boolean): PennyWiseSyncOutcome {
        return runExclusiveWithPendingResync(
            mutex = syncMutex,
            pendingForceResync = pendingForceResync,
            queueOnBusy = force,
            primaryControlsReturn = false,
            onBusy = {
                DebugLogRepository.sync("PennyWise", "Folder sync skipped (sync already running, queued=$force)")
            },
            onRunPrimary = { runSingleSync(force = force, generation = configGeneration.get()) },
            onDrainForceResync = { runSingleSync(force = true, generation = configGeneration.get()) },
            onFinishUnlock = {
                if (_syncState.value.isSyncing) {
                    updateStatus(isSyncing = false, message = _syncState.value.statusMessage)
                }
            }
        )
    }

    private fun runSingleSync(force: Boolean, generation: Int): PennyWiseSyncOutcome {
        val uriRaw = prefs.getString(KEY_FOLDER_URI, null)?.takeIf { it.isNotBlank() }
            ?: return PennyWiseSyncOutcome.SkippedUnconfigured
        val autoFailRateKey = if (force) null else "pw_auto_fail"

        if (force) {
            updateStatus(isSyncing = true, message = _syncState.value.statusMessage)
        }
        val folderLabel = prefs.getString(KEY_FOLDER_LABEL, null) ?: "folder"
        if (force) {
            DebugLogRepository.sync("PennyWise", "Sync start (force=true, folder=$folderLabel)")
        } else {
            DebugLogRepository.logRateLimited("pw_auto_start", 60_000L, DebugCategory.SYNC, "PennyWise", "Sync start (force=false, folder=$folderLabel)")
        }
        val treeUri = try {
            Uri.parse(uriRaw)
        } catch (_: Exception) {
            return failWith("Saved backup folder URI is invalid — pick it again.", generation, rateLimitKey = autoFailRateKey)
        }

        val scan = try {
            scanBackupFolder(treeUri)
        } catch (_: SecurityException) {
            return failWith("Folder access expired — tap Pick Folder to re-grant access.", generation, rateLimitKey = autoFailRateKey)
        } catch (e: Exception) {
            return failWith("Unable to read backup folder (${e::class.java.simpleName}).", generation, rateLimitKey = autoFailRateKey)
        }
        val scanSummary = "Folder scan: dirs=${scan.dirsScanned} files=${scan.filesSeen} candidates=${scan.candidatesFound} zeroByte=${scan.zeroByteSkipped} unreadable=${scan.unreadableDirs} capped=${scan.capped}"
        if (force) {
            DebugLogRepository.sync("PennyWise", scanSummary)
        } else {
            DebugLogRepository.logRateLimited("pw_auto_scan", 60_000L, DebugCategory.SYNC, "PennyWise", scanSummary)
        }
        val latestFile = scan.latest ?: run {
            val extra = buildList {
                if (scan.capped) add("scan limit reached")
                if (scan.unreadableDirs > 0) add("${scan.unreadableDirs} unreadable subfolder${if (scan.unreadableDirs == 1) "" else "s"}")
            }.joinToString(", ")
            val suffix = if (extra.isNotEmpty()) "; $extra" else ""
            return failWith(
                "No .pennywisebackup or .csv file found in folder (scanned ${scan.dirsScanned} dirs / ${scan.filesSeen} files$suffix).",
                generation,
                rateLimitKey = autoFailRateKey
            )
        }

        if (latestFile.sizeBytes > PennyWiseBackupParser.MAX_BACKUP_BYTES) {
            return failWith("Latest backup exceeds 32 MB safety limit.", generation, fileName = latestFile.displayName, rateLimitKey = autoFailRateKey)
        }

        val appSettings = AppSettings.getInstance(context)
        val expectedCurrency = if (appSettings.currentCurrencySymbol == "₹") "INR" else null
        val importPast = prefs.getBoolean(KEY_IMPORT_PAST, false)
        val hasTrustworthyMetadata = latestFile.lastModified > 0L || latestFile.sizeBytes > 0L
        val signature = "${latestFile.documentId}:${latestFile.lastModified}:${latestFile.sizeBytes}:$importPast:${expectedCurrency ?: "ALL"}"
        val lastSignature = prefs.getString(KEY_LAST_SIGNATURE, null)
        if (!force && hasTrustworthyMetadata && signature == lastSignature) {
            DebugLogRepository.logRateLimited(
                "pw_unchanged",
                60_000L,
                DebugCategory.SYNC,
                "PennyWise",
                "Skipped unchanged (${latestFile.displayName}, ${latestFile.sizeBytes}B)"
            )
            return PennyWiseSyncOutcome.SkippedUnchanged
        }
        if (!force) {
            updateStatus(isSyncing = true, message = _syncState.value.statusMessage)
        }
        DebugLogRepository.sync("PennyWise", "Parsing ${latestFile.displayName} (${latestFile.sizeBytes}B, csv=${latestFile.isCsv}, cur=${expectedCurrency ?: "ALL"})")

        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, latestFile.documentId)
        val parseResult = try {
            val inputStream = context.contentResolver.openInputStream(docUri)
                ?: return failWith("Could not open backup file.", generation, fileName = latestFile.displayName, rateLimitKey = autoFailRateKey)
            BoundedInputStream(inputStream, PennyWiseBackupParser.MAX_BACKUP_BYTES).use { stream ->
                InputStreamReader(stream, StandardCharsets.UTF_8).use { reader ->
                    if (latestFile.isCsv) {
                        PennyWiseBackupParser.parseCsvBackup(
                            reader = reader,
                            zoneId = ZoneId.systemDefault(),
                            expectedCurrency = expectedCurrency
                        )
                    } else {
                        PennyWiseBackupParser.parseJsonBackup(
                            reader = reader,
                            zoneId = ZoneId.systemDefault(),
                            expectedCurrency = expectedCurrency
                        )
                    }
                }
            }
        } catch (_: SecurityException) {
            return failWith("Folder access expired — tap Pick Folder to re-grant access.", generation, fileName = latestFile.displayName, rateLimitKey = autoFailRateKey)
        } catch (e: Exception) {
            return failWith("Failed reading latest backup file (${e::class.java.simpleName}).", generation, fileName = latestFile.displayName, rateLimitKey = autoFailRateKey)
        }

        if (configGeneration.get() != generation) {
            DebugLogRepository.sync("PennyWise", "Folder sync aborted (settings changed during read)")
            return PennyWiseSyncOutcome.SkippedBusy
        }

        return when (parseResult) {
            is PennyWiseParseResult.Encrypted -> {
                saveResult(
                    signature = if (hasTrustworthyMetadata) signature else null,
                    statusMessage = parseResult.reason,
                    generation = generation,
                    fileName = latestFile.displayName,
                    scannedCount = 0,
                    matchedCount = 0,
                    addedCount = 0
                )
                DebugLogRepository.error("PennyWise", "Encrypted backup skipped: ${latestFile.displayName}")
                PennyWiseSyncOutcome.Failed(parseResult.reason)
            }
            is PennyWiseParseResult.Invalid -> {
                saveResult(
                    signature = null,
                    statusMessage = parseResult.reason,
                    generation = generation,
                    fileName = latestFile.displayName,
                    scannedCount = 0,
                    matchedCount = 0,
                    addedCount = 0
                )
                DebugLogRepository.error("PennyWise", "Invalid backup (${latestFile.displayName}): ${parseResult.reason}")
                PennyWiseSyncOutcome.Failed(parseResult.reason)
            }
            is PennyWiseParseResult.Success -> {
                applySyncSuccess(
                    parseResult = parseResult,
                    signature = if (hasTrustworthyMetadata) signature else null,
                    importPast = importPast,
                    appSettings = appSettings,
                    generation = generation,
                    fileName = latestFile.displayName,
                    sourceLabel = if (force) "manual folder" else "auto folder"
                )
            }
        }
    }

    private fun applySyncSuccess(
        parseResult: PennyWiseParseResult.Success,
        signature: String?,
        importPast: Boolean,
        appSettings: AppSettings,
        generation: Int,
        fileName: String = "",
        sourceLabel: String = "folder"
    ): PennyWiseSyncOutcome {
        val fuelLogManager = FuelLogManager.getInstance(context)
        val maintenanceManager = MaintenanceManager.getInstance(context)

        val hadBaseline: Boolean
        val plan: PennyWiseSyncPlan
        val petrolPrice = appSettings.petrolPricePerLiter.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val currentOdo = maintenanceManager.status.value.totalOdometerKm
        var addedCount = 0
        val preExistingIds: Set<String>
        val skippedSeen: Int
        val skippedIgnored: Int
        val skippedExisting: Int
        val skippedDuplicateCount: Int
        val importedPairs: List<Pair<PennyWiseFuelTransaction, FuelEntry>>

        // Snapshot + filter + persist seen_ids under one lock; importFuelEntries acquires only stateLock after reading latest ignoredIds
        synchronized(this) {
            if (configGeneration.get() != generation) {
                return PennyWiseSyncOutcome.SkippedBusy
            }
            hadBaseline = prefs.getBoolean(KEY_BASELINE_DONE, false)
            val seenIds = HashSet(prefs.getStringSet(KEY_SEEN_IDS, emptySet()) ?: emptySet())
            val ignoredIds = HashSet(prefs.getStringSet(KEY_IGNORED_IDS, emptySet()) ?: emptySet())
            val existingEntriesSnapshot = fuelLogManager.entries.value
            preExistingIds = existingEntriesSnapshot.mapTo(HashSet()) { it.id }

            val uniqueMatches = parseResult.matches.distinctBy { it.stableId }
            skippedIgnored = uniqueMatches.count { it.stableId in ignoredIds }
            skippedExisting = uniqueMatches.count { it.stableId !in ignoredIds && it.stableId in preExistingIds }
            skippedSeen = if (!importPast && hadBaseline) {
                uniqueMatches.count { it.stableId !in ignoredIds && it.stableId !in preExistingIds && it.stableId in seenIds }
            } else {
                0
            }

            plan = PennyWiseBackupParser.planSync(
                matches = parseResult.matches,
                hasCompletedBaseline = hadBaseline,
                seenIds = seenIds,
                ignoredIds = ignoredIds,
                existingEntryIds = preExistingIds,
                importPastEntries = importPast
            )

            var semanticDuplicates = 0
            val acceptedEntries = ArrayList<Pair<PennyWiseFuelTransaction, FuelEntry>>(plan.toImport.size)
            if (plan.toImport.isNotEmpty()) {
                val comparisonPool = existingEntriesSnapshot.toMutableList()
                for (tx in plan.toImport) {
                    val inferred = PennyWiseBackupParser.inferLitersAndPrice(tx.amount, petrolPrice)
                    val entry = FuelEntry(
                        id = tx.stableId,
                        timestampMs = tx.timestampMs,
                        odometerKm = currentOdo,
                        liters = inferred.liters,
                        totalCostInr = tx.amount,
                        calculatedKmpl = null,
                        isFullTank = false,
                        pricePerLiter = inferred.pricePerLiter,
                        fillType = FuelFillType.PARTIAL
                    )
                    if (comparisonPool.any { FuelEconomyCalculator.isLikelyDuplicateFuelEntry(entry, it) }) {
                        semanticDuplicates++
                    } else {
                        comparisonPool.add(entry)
                        acceptedEntries.add(tx to entry)
                    }
                }
                if (acceptedEntries.isNotEmpty()) {
                    addedCount = fuelLogManager.importFuelEntries(acceptedEntries.map { it.second })
                }
            }
            skippedDuplicateCount = semanticDuplicates
            importedPairs = acceptedEntries

            prefs.edit()
                .putBoolean(KEY_BASELINE_DONE, plan.nextHasCompletedBaseline)
                .putStringSet(KEY_SEEN_IDS, HashSet(plan.updatedSeenIds))
                .apply()
        }

        val statusMessage = when {
            !hadBaseline && !importPast -> {
                "Baseline ready (${plan.baselinedCount} past fuel tx skipped)"
            }
            addedCount > 0 && importPast && importedPairs.size > 1 -> {
                "Imported $addedCount past fuel entries — adjust ODO"
            }
            addedCount > 0 -> {
                "Added $addedCount new fuel ${if (addedCount == 1) "entry" else "entries"}"
            }
            skippedDuplicateCount > 0 -> {
                "Up to date ($skippedDuplicateCount duplicate skipped)"
            }
            else -> {
                "Up to date (${parseResult.matches.size} matched)"
            }
        }
        saveResult(
            signature = signature,
            statusMessage = statusMessage,
            generation = generation,
            fileName = fileName,
            scannedCount = parseResult.totalTransactionsScanned,
            matchedCount = parseResult.matches.size,
            addedCount = addedCount
        )
        DebugLogRepository.sync(
            "PennyWise",
            "$sourceLabel +$addedCount (scanned=${parseResult.totalTransactionsScanned}, matched=${parseResult.matches.size}, base=${plan.baselinedCount}, seen=$skippedSeen, ign=$skippedIgnored, exist=$skippedExisting, dup=$skippedDuplicateCount)"
        )
        Log.i(
            TAG,
            "Synced: +$addedCount, dup=$skippedDuplicateCount, baselined=${plan.baselinedCount}, scanned=${parseResult.totalTransactionsScanned}"
        )

        if (addedCount > 0) {
            val isBulkHistorical = importPast && importedPairs.size > 1
            if (isBulkHistorical) {
                postSummaryNotification(addedCount)
            } else {
                val createdSet = importedPairs.filter { it.first.stableId !in preExistingIds }.take(addedCount)
                val toNotify = createdSet.take(MAX_INDIVIDUAL_NOTIFS_PER_SYNC)
                val currSymbol = appSettings.currentCurrencySymbol
                for ((tx, entry) in toNotify) {
                    postFuelMatchNotification(tx, entry.liters, currSymbol)
                }
                if (createdSet.size > MAX_INDIVIDUAL_NOTIFS_PER_SYNC) {
                    postSummaryNotification(createdSet.size - MAX_INDIVIDUAL_NOTIFS_PER_SYNC, more = true)
                }
            }
        }

        return if (!hadBaseline && !importPast) {
            PennyWiseSyncOutcome.Baselined(plan.baselinedCount, parseResult.totalTransactionsScanned, fileName)
        } else {
            PennyWiseSyncOutcome.Imported(
                count = addedCount,
                baselined = plan.baselinedCount,
                scanned = parseResult.totalTransactionsScanned,
                matched = parseResult.matches.size,
                skippedSeen = skippedSeen,
                skippedIgnored = skippedIgnored,
                skippedExisting = skippedExisting + skippedDuplicateCount,
                fileName = fileName
            )
        }
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    private fun ensureNotificationChannel(nm: NotificationManager) {
        if (notificationChannelRegistered) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "PennyWise Fuel Sync",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Confirm auto-logged Petrol/Fuel refills synced from PennyWise backups"
        }
        nm.createNotificationChannel(channel)
        notificationChannelRegistered = true
    }

    private fun postFuelMatchNotification(
        tx: PennyWiseFuelTransaction,
        liters: Double,
        currencySymbol: String
    ) {
        if (!canPostNotifications()) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        ensureNotificationChannel(nm)

        val hasDecimals = kotlin.math.abs(tx.amount - kotlin.math.round(tx.amount)) >= 0.01
        val amountText = if (hasDecimals) {
            String.format(Locale.US, "%s%.2f", currencySymbol, tx.amount)
        } else {
            String.format(Locale.US, "%s%.0f", currencySymbol, tx.amount)
        }
        val litersText = if (liters > 0.0) String.format(Locale.US, " • %.2f L", liters) else ""
        val dateText = formatShortDate(tx.timestampMs)
        val title = "Fuel added: $amountText$litersText"
        val body = "${tx.merchantLabel} • $dateText (Partial). Tap to edit ODO or pick an action."

        val openIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_EDIT_FUEL_ENTRY
            data = Uri.fromParts("pulsarnav-pw", tx.stableId, "open")
            putExtra(EXTRA_FUEL_ENTRY_ID, tx.stableId)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            context,
            (tx.stableId + "_open").hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        fun actionPendingIntent(action: String): PendingIntent {
            val intent = Intent(context, PennyWiseFuelActionReceiver::class.java).apply {
                this.action = action
                data = Uri.fromParts("pulsarnav-pw", tx.stableId, action)
                putExtra(EXTRA_FUEL_ENTRY_ID, tx.stableId)
            }
            return PendingIntent.getBroadcast(
                context,
                (tx.stableId + "_" + action).hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val publicNotif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_fuel)
            .setContentTitle("New fuel entry synced")
            .setContentText("Tap to review in NS4Z")
            .build()

        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_fuel)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicNotif)
            .setGroup(NOTIF_GROUP_KEY)
            .setAutoCancel(true)
            .setContentIntent(contentPi)
            .addAction(0, "Not NS400Z", actionPendingIntent(ACTION_MARK_OTHER_VEHICLE))
            .addAction(0, "Full Tank", actionPendingIntent(ACTION_SET_FULL_TANK))
            .addAction(0, "At Reserve", actionPendingIntent(ACTION_SET_RESERVE))
            .build()

        nm.notify(tx.stableId, NOTIF_ID_ENTRY_TAGGED, notif)
    }

    private fun postSummaryNotification(count: Int, more: Boolean = false) {
        if (!canPostNotifications()) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        ensureNotificationChannel(nm)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            context,
            NOTIF_ID_SUMMARY,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = if (more) {
            "+$count more PennyWise fuel entries added"
        } else {
            "Imported $count PennyWise fuel entries"
        }
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_fuel)
            .setContentTitle(title)
            .setContentText("Added as Partial fills. Open Fuel tab to review or adjust odometer.")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setGroup(NOTIF_GROUP_KEY)
            .setAutoCancel(true)
            .setContentIntent(contentPi)
            .build()

        nm.notify(NOTIF_ID_SUMMARY, notif)
    }

    private fun scanBackupFolder(treeUri: Uri): FolderScanResult {
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        return scanDirectoryTree(rootId = rootId) { dirId ->
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirId)
            val entries = ArrayList<FolderEntry>()
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                if (idIdx < 0 || nameIdx < 0) return@use

                while (cursor.moveToNext()) {
                    val docId = cursor.getString(idIdx) ?: continue
                    val name = cursor.getString(nameIdx) ?: continue
                    val mime = if (mimeIdx >= 0 && !cursor.isNull(mimeIdx)) cursor.getString(mimeIdx) else ""
                    val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else -1L
                    val lastMod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                    entries.add(
                        FolderEntry(
                            documentId = docId,
                            displayName = name,
                            lastModified = lastMod,
                            sizeBytes = size,
                            isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR
                        )
                    )
                }
            }
            entries
        }
    }

    private fun deriveFolderLabel(treeUri: Uri): String {
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val tail = docId.substringAfter(':').trim('/')
            tail.substringAfterLast('/').ifBlank { tail.ifBlank { "Selected folder" } }
        } catch (_: Exception) {
            "Selected folder"
        }
    }

    private fun formatShortDate(timestampMs: Long): String {
        return try {
            Instant.ofEpochMilli(timestampMs)
                .atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("dd MMM", Locale.getDefault()))
        } catch (_: Exception) {
            ""
        }
    }

    private fun failWith(
        message: String,
        generation: Int,
        fileName: String = "",
        rateLimitKey: String? = null
    ): PennyWiseSyncOutcome.Failed {
        if (rateLimitKey != null) {
            DebugLogRepository.logRateLimited(rateLimitKey, 60_000L, DebugCategory.ERROR, "PennyWise", message)
        } else {
            DebugLogRepository.error("PennyWise", message)
        }
        saveResult(
            signature = null,
            statusMessage = message,
            generation = generation,
            fileName = fileName,
            scannedCount = 0,
            matchedCount = 0,
            addedCount = 0
        )
        return PennyWiseSyncOutcome.Failed(message)
    }

    private fun saveResult(
        signature: String?,
        statusMessage: String,
        generation: Int,
        fileName: String? = null,
        scannedCount: Int? = null,
        matchedCount: Int? = null,
        addedCount: Int? = null
    ) {
        if (configGeneration.get() != generation) return
        val now = System.currentTimeMillis()
        synchronized(this) {
            if (configGeneration.get() != generation) return
            val editor = prefs.edit()
                .putLong(KEY_LAST_SYNC_MS, now)
                .putString(KEY_LAST_STATUS, statusMessage)
            if (signature != null) {
                editor.putString(KEY_LAST_SIGNATURE, signature)
            }
            if (fileName != null) editor.putString(KEY_LAST_FILE_NAME, fileName)
            if (scannedCount != null) editor.putInt(KEY_LAST_SCANNED, scannedCount)
            if (matchedCount != null) editor.putInt(KEY_LAST_MATCHED, matchedCount)
            if (addedCount != null) editor.putInt(KEY_LAST_ADDED, addedCount)
            editor.apply()
        }
        _syncState.value = loadState(isSyncing = false)
    }

    private fun updateStatus(isSyncing: Boolean, message: String) {
        _syncState.value = _syncState.value.copy(isSyncing = isSyncing, statusMessage = message)
    }

    private fun loadState(isSyncing: Boolean = false): PennyWiseSyncState {
        val uri = prefs.getString(KEY_FOLDER_URI, null)
        val label = prefs.getString(KEY_FOLDER_LABEL, null) ?: "No folder selected"
        val importPast = prefs.getBoolean(KEY_IMPORT_PAST, false)
        val lastSyncMs = prefs.getLong(KEY_LAST_SYNC_MS, 0L)
        val status = prefs.getString(KEY_LAST_STATUS, null)
            ?: if (uri.isNullOrBlank()) {
                "Pick your PennyWise backup folder to auto-log Petrol/Fuel refills"
            } else {
                "Ready to sync"
            }
        return PennyWiseSyncState(
            folderUri = uri,
            folderLabel = label,
            importPastEntries = importPast,
            isSyncing = isSyncing,
            lastSyncMs = lastSyncMs,
            statusMessage = status,
            lastFileName = prefs.getString(KEY_LAST_FILE_NAME, null).orEmpty(),
            lastScannedCount = prefs.getInt(KEY_LAST_SCANNED, 0),
            lastMatchedCount = prefs.getInt(KEY_LAST_MATCHED, 0),
            lastAddedCount = prefs.getInt(KEY_LAST_ADDED, 0)
        )
    }
}
