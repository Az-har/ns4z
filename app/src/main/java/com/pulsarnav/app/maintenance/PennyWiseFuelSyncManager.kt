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
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.pulsarnav.app.R
import com.pulsarnav.app.data.AppSettings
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
    val statusMessage: String = "Pick your PennyWise backup folder to auto-log Petrol/Fuel refills"
) {
    val isConfigured: Boolean get() = !folderUri.isNullOrBlank()
}

sealed class PennyWiseSyncOutcome {
    data class Imported(val count: Int, val baselined: Int, val scanned: Int) : PennyWiseSyncOutcome()
    data class Baselined(val count: Int, val scanned: Int) : PennyWiseSyncOutcome()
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
                .putBoolean(KEY_BASELINE_DONE, false)
                .putString(KEY_LAST_STATUS, "Folder linked — scanning latest backup...")
                .apply()
        }
        _syncState.value = loadState()
        syncNowAsync(force = true)
    }

    fun setImportPastEntries(enabled: Boolean) {
        configGeneration.incrementAndGet()
        synchronized(this) {
            val editor = prefs.edit().putBoolean(KEY_IMPORT_PAST, enabled)
            if (enabled) editor.remove(KEY_LAST_SIGNATURE)
            editor.apply()
        }
        _syncState.value = loadState()
        if (enabled && hasFolderConfigured()) {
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
            if (!hasFolderConfigured()) return@launch
            syncInternal(force = false)
        }
    }

    fun syncNowAsync(force: Boolean = true, onComplete: ((PennyWiseSyncOutcome) -> Unit)? = null) {
        scope.launch {
            val outcome = syncInternal(force = force)
            onComplete?.invoke(outcome)
        }
    }

    private fun syncInternal(force: Boolean): PennyWiseSyncOutcome {
        if (!syncMutex.tryLock()) {
            if (force) pendingForceResync.set(true)
            return PennyWiseSyncOutcome.SkippedBusy
        }
        var currentForce = force
        var lastOutcome: PennyWiseSyncOutcome = PennyWiseSyncOutcome.SkippedBusy
        try {
            do {
                pendingForceResync.set(false)
                val gen = configGeneration.get()
                lastOutcome = runSingleSync(force = currentForce, generation = gen)
                currentForce = true
            } while (pendingForceResync.getAndSet(false))
            return lastOutcome
        } finally {
            if (_syncState.value.isSyncing) {
                updateStatus(isSyncing = false, message = _syncState.value.statusMessage)
            }
            syncMutex.unlock()
        }
    }

    private fun runSingleSync(force: Boolean, generation: Int): PennyWiseSyncOutcome {
        val uriRaw = prefs.getString(KEY_FOLDER_URI, null)?.takeIf { it.isNotBlank() }
            ?: return PennyWiseSyncOutcome.SkippedUnconfigured

        updateStatus(isSyncing = true, message = _syncState.value.statusMessage)
        val treeUri = try {
            Uri.parse(uriRaw)
        } catch (_: Exception) {
            return failWith("Saved backup folder URI is invalid — pick it again.", generation)
        }

        val latestFile = try {
            findLatestBackupFile(treeUri)
        } catch (_: SecurityException) {
            return failWith("Folder access expired — tap Pick Folder to re-grant access.", generation)
        } catch (_: Exception) {
            return failWith("Unable to read backup folder.", generation)
        } ?: return failWith("No .pennywisebackup or .csv file found in folder.", generation)

        if (latestFile.sizeBytes > PennyWiseBackupParser.MAX_BACKUP_BYTES) {
            return failWith("Latest backup exceeds 32 MB safety limit.", generation)
        }

        val appSettings = AppSettings.getInstance(context)
        val expectedCurrency = if (appSettings.currentCurrencySymbol == "₹") "INR" else null
        val importPast = prefs.getBoolean(KEY_IMPORT_PAST, false)
        val hasTrustworthyMetadata = latestFile.lastModified > 0L || latestFile.sizeBytes > 0L
        val signature = "${latestFile.documentId}:${latestFile.lastModified}:${latestFile.sizeBytes}:$importPast:${expectedCurrency ?: "ALL"}"
        val lastSignature = prefs.getString(KEY_LAST_SIGNATURE, null)
        if (!force && hasTrustworthyMetadata && signature == lastSignature) {
            updateStatus(isSyncing = false, message = _syncState.value.statusMessage)
            return PennyWiseSyncOutcome.SkippedUnchanged
        }

        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, latestFile.documentId)
        val parseResult = try {
            val inputStream = context.contentResolver.openInputStream(docUri)
                ?: return failWith("Could not open backup file.", generation)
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
            return failWith("Folder access expired — tap Pick Folder to re-grant access.", generation)
        } catch (_: Exception) {
            return failWith("Failed reading latest backup file.", generation)
        }

        if (configGeneration.get() != generation) {
            return PennyWiseSyncOutcome.SkippedBusy
        }

        return when (parseResult) {
            is PennyWiseParseResult.Encrypted -> {
                saveResult(
                    signature = if (hasTrustworthyMetadata) signature else null,
                    statusMessage = parseResult.reason,
                    generation = generation
                )
                PennyWiseSyncOutcome.Failed(parseResult.reason)
            }
            is PennyWiseParseResult.Invalid -> {
                saveResult(signature = null, statusMessage = parseResult.reason, generation = generation)
                PennyWiseSyncOutcome.Failed(parseResult.reason)
            }
            is PennyWiseParseResult.Success -> {
                applySyncSuccess(
                    parseResult = parseResult,
                    signature = if (hasTrustworthyMetadata) signature else null,
                    importPast = importPast,
                    appSettings = appSettings,
                    generation = generation
                )
            }
        }
    }

    private fun applySyncSuccess(
        parseResult: PennyWiseParseResult.Success,
        signature: String?,
        importPast: Boolean,
        appSettings: AppSettings,
        generation: Int
    ): PennyWiseSyncOutcome {
        val fuelLogManager = FuelLogManager.getInstance(context)
        val maintenanceManager = MaintenanceManager.getInstance(context)

        val hadBaseline: Boolean
        val plan: PennyWiseSyncPlan
        val petrolPrice = appSettings.petrolPricePerLiter.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val currentOdo = maintenanceManager.status.value.totalOdometerKm
        var addedCount = 0
        val preExistingIds: Set<String>

        // Snapshot + filter + persist seen_ids under one lock; importFuelEntries acquires only stateLock after reading latest ignoredIds
        synchronized(this) {
            if (configGeneration.get() != generation) {
                return PennyWiseSyncOutcome.SkippedBusy
            }
            hadBaseline = prefs.getBoolean(KEY_BASELINE_DONE, false)
            val seenIds = HashSet(prefs.getStringSet(KEY_SEEN_IDS, emptySet()) ?: emptySet())
            val ignoredIds = HashSet(prefs.getStringSet(KEY_IGNORED_IDS, emptySet()) ?: emptySet())
            preExistingIds = fuelLogManager.entries.value.mapTo(HashSet()) { it.id }

            plan = PennyWiseBackupParser.planSync(
                matches = parseResult.matches,
                hasCompletedBaseline = hadBaseline,
                seenIds = seenIds,
                ignoredIds = ignoredIds,
                existingEntryIds = preExistingIds,
                importPastEntries = importPast
            )

            if (plan.toImport.isNotEmpty()) {
                val newFuelEntries = plan.toImport.map { tx ->
                    val liters = PennyWiseBackupParser.computeLiters(tx.amount, petrolPrice)
                    FuelEntry(
                        id = tx.stableId,
                        timestampMs = tx.timestampMs,
                        odometerKm = currentOdo,
                        liters = liters,
                        totalCostInr = tx.amount,
                        calculatedKmpl = null,
                        isFullTank = false,
                        pricePerLiter = petrolPrice,
                        fillType = FuelFillType.PARTIAL
                    )
                }
                addedCount = fuelLogManager.importFuelEntries(newFuelEntries)
            }

            prefs.edit()
                .putBoolean(KEY_BASELINE_DONE, plan.nextHasCompletedBaseline)
                .putStringSet(KEY_SEEN_IDS, HashSet(plan.updatedSeenIds))
                .apply()
        }

        val statusMessage = when {
            !hadBaseline && !importPast -> {
                "Baseline ready (${plan.baselinedCount} past fuel tx skipped)"
            }
            addedCount > 0 && importPast && plan.toImport.size > 1 -> {
                "Imported $addedCount past fuel entries — adjust ODO"
            }
            addedCount > 0 -> {
                "Added $addedCount new fuel ${if (addedCount == 1) "entry" else "entries"}"
            }
            else -> {
                "Up to date (${parseResult.matches.size} matched)"
            }
        }
        saveResult(signature = signature, statusMessage = statusMessage, generation = generation)
        Log.i(
            TAG,
            "Synced: +$addedCount, baselined=${plan.baselinedCount}, scanned=${parseResult.totalTransactionsScanned}"
        )

        if (addedCount > 0) {
            val isBulkHistorical = importPast && plan.toImport.size > 1
            if (isBulkHistorical) {
                postSummaryNotification(addedCount)
            } else {
                val createdSet = plan.toImport.filter { it.stableId !in preExistingIds }.take(addedCount)
                val toNotify = createdSet.take(MAX_INDIVIDUAL_NOTIFS_PER_SYNC)
                val currSymbol = appSettings.currentCurrencySymbol
                for (tx in toNotify) {
                    val liters = PennyWiseBackupParser.computeLiters(tx.amount, petrolPrice)
                    postFuelMatchNotification(tx, liters, currSymbol)
                }
                if (createdSet.size > MAX_INDIVIDUAL_NOTIFS_PER_SYNC) {
                    postSummaryNotification(createdSet.size - MAX_INDIVIDUAL_NOTIFS_PER_SYNC, more = true)
                }
            }
        }

        return if (!hadBaseline && !importPast) {
            PennyWiseSyncOutcome.Baselined(plan.baselinedCount, parseResult.totalTransactionsScanned)
        } else {
            PennyWiseSyncOutcome.Imported(addedCount, plan.baselinedCount, parseResult.totalTransactionsScanned)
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

    private data class BackupFileCandidate(
        val documentId: String,
        val displayName: String,
        val lastModified: Long,
        val sizeBytes: Long,
        val isCsv: Boolean
    )

    private fun findLatestBackupFile(treeUri: Uri): BackupFileCandidate? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri)
        )
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        var newest: BackupFileCandidate? = null

        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            if (idIdx < 0 || nameIdx < 0) return null

            while (cursor.moveToNext()) {
                val mime = if (mimeIdx >= 0 && !cursor.isNull(mimeIdx)) cursor.getString(mimeIdx) else ""
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue

                val docId = cursor.getString(idIdx) ?: continue
                val name = cursor.getString(nameIdx) ?: continue
                val lowerName = name.lowercase(Locale.US)
                val isBackup = lowerName.endsWith(".pennywisebackup")
                val isCsv = !isBackup && lowerName.endsWith(".csv")
                if (!isBackup && !isCsv) continue

                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else -1L
                // Skip confirmed 0-byte files so an in-progress empty file does not mask the previous valid backup
                if (size == 0L) continue

                val lastMod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                val candidate = BackupFileCandidate(docId, name, lastMod, size, isCsv)
                if (newest == null || isNewer(candidate, newest!!)) {
                    newest = candidate
                }
            }
        }
        return newest
    }

    private fun isNewer(candidate: BackupFileCandidate, current: BackupFileCandidate): Boolean {
        if (candidate.lastModified != current.lastModified) {
            return candidate.lastModified > current.lastModified
        }
        // On equal timestamp, prefer native .pennywisebackup over .csv
        if (candidate.isCsv != current.isCsv) {
            return !candidate.isCsv
        }
        return candidate.displayName.lowercase(Locale.US) > current.displayName.lowercase(Locale.US)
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

    private fun failWith(message: String, generation: Int): PennyWiseSyncOutcome.Failed {
        saveResult(signature = null, statusMessage = message, generation = generation)
        return PennyWiseSyncOutcome.Failed(message)
    }

    private fun saveResult(signature: String?, statusMessage: String, generation: Int) {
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
            statusMessage = status
        )
    }
}
