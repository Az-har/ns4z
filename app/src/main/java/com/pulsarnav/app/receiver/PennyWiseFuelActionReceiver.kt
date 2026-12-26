package com.pulsarnav.app.receiver

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pulsarnav.app.data.AppSettings
import com.pulsarnav.app.maintenance.FuelEconomyCalculator
import com.pulsarnav.app.maintenance.FuelFillType
import com.pulsarnav.app.maintenance.FuelLogManager
import com.pulsarnav.app.maintenance.PennyWiseBackupParser
import com.pulsarnav.app.maintenance.PennyWiseFuelSyncManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Handles quick-action buttons on PennyWise auto-logged fuel notifications:
 * - Not NS400Z: deletes the imported entry and permanently ignores its PennyWise ID
 * - Full Tank / At Reserve: updates the entry's fill type and recalculates mileage/DTE
 */
class PennyWiseFuelActionReceiver : BroadcastReceiver() {

    companion object {
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        val appCtx = context?.applicationContext ?: return
        val action = intent?.action ?: return
        val entryId = intent.getStringExtra(PennyWiseFuelSyncManager.EXTRA_FUEL_ENTRY_ID)
        if (!PennyWiseBackupParser.isValidPennyWiseEntryId(entryId)) return
        val validEntryId = entryId!!

        val pendingResult = goAsync()
        receiverScope.launch {
            try {
                handleAction(appCtx, action, validEntryId)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun handleAction(appCtx: Context, action: String, validEntryId: String) {
        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val fuelLogManager = FuelLogManager.getInstance(appCtx)
        val syncManager = PennyWiseFuelSyncManager.getInstance(appCtx)
        val settings = AppSettings.getInstance(appCtx)

        when (action) {
            PennyWiseFuelSyncManager.ACTION_MARK_OTHER_VEHICLE -> {
                fuelLogManager.deleteFuelEntry(validEntryId, commitSync = true)
                syncManager.markIgnored(validEntryId, commitSync = true)
                settings.lastSyncedTimestampMs = System.currentTimeMillis()
                nm?.cancel(validEntryId, PennyWiseFuelSyncManager.NOTIF_ID_ENTRY_TAGGED)
            }
            PennyWiseFuelSyncManager.ACTION_SET_FULL_TANK,
            PennyWiseFuelSyncManager.ACTION_SET_RESERVE -> {
                val targetType = if (action == PennyWiseFuelSyncManager.ACTION_SET_FULL_TANK) {
                    FuelFillType.FULL_TANK
                } else {
                    FuelFillType.FROM_RESERVE
                }
                val existing = fuelLogManager.entries.value.firstOrNull { it.id == validEntryId }
                if (existing != null && existing.effectiveFillType() != targetType) {
                    val updated = fuelLogManager.updateFuelEntry(
                        id = existing.id,
                        odometerKm = existing.odometerKm,
                        liters = existing.liters,
                        totalCostInr = existing.totalCostInr,
                        isFullTank = targetType == FuelFillType.FULL_TANK,
                        pricePerLiter = existing.effectivePricePerLiter(),
                        fillType = targetType,
                        timestampMs = existing.timestampMs,
                        commitSync = true
                    )
                    if (updated != null &&
                        updated.liters > 0.0 &&
                        fuelLogManager.entries.value.firstOrNull()?.id == updated.id
                    ) {
                        val profile = settings.getActiveBikeProfile()
                        val tankMax = profile.tankCapacityLiters.coerceAtLeast(1.0f)
                        val reserveL = profile.reserveCapacityLiters.coerceIn(0.5f, tankMax)
                        val fuelState = FuelEconomyCalculator.computeFuelStateAfterRefuel(
                            currentLiters = settings.fuelLevelLiters,
                            addedLiters = updated.liters,
                            fillType = targetType,
                            tankCapacityLiters = tankMax,
                            reserveLiters = reserveL,
                            avgKmpl = fuelLogManager.stats.value.averageKmpl
                        )
                        settings.fuelLevelLiters = fuelState.newLiters
                        settings.fuelLevelPercent = fuelState.newPercent
                        settings.projectedDteKm = fuelState.newDteKm
                    }
                    settings.lastSyncedTimestampMs = System.currentTimeMillis()
                }
                nm?.cancel(validEntryId, PennyWiseFuelSyncManager.NOTIF_ID_ENTRY_TAGGED)
            }
        }
    }
}
