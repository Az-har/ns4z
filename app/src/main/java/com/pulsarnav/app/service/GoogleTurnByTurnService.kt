package com.pulsarnav.app.service

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.util.Log
import com.google.android.libraries.mapsplatform.turnbyturn.TurnByTurnManager
import com.google.android.libraries.mapsplatform.turnbyturn.model.NavInfo
import com.google.android.libraries.mapsplatform.turnbyturn.model.NavState
import com.pulsarnav.app.ble.BajajBleManager
import com.pulsarnav.app.navigation.GoogleTurnByTurnManeuverMapper
import com.pulsarnav.app.parser.ParsedNavigationStep
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

/**
 * Receives exact Turn-by-Turn `NavInfo` frames from the embedded Google Maps Platform Navigation SDK
 * via `TurnByTurnManager` and streams mapped Bajaj/NS400Z opcodes directly over BLE.
 */
class GoogleTurnByTurnService : Service() {

    companion object {
        private const val TAG = "GoogleTbtService"

        private val _activeStep = MutableStateFlow<ParsedNavigationStep?>(null)
        val activeStep: StateFlow<ParsedNavigationStep?> = _activeStep.asStateFlow()

        @Volatile
        private var nativeSessionActive = false

        @Volatile
        private var acceptingUpdates = false

        fun isNativeGoogleNavActive(): Boolean = nativeSessionActive

        fun beginSession() {
            acceptingUpdates = true
        }

        fun clearSessionState() {
            acceptingUpdates = false
            nativeSessionActive = false
            _activeStep.value = null
        }
    }

    private lateinit var messenger: Messenger

    override fun onCreate() {
        super.onCreate()
        messenger = Messenger(IncomingNavHandler(this))
    }

    override fun onBind(intent: Intent?): IBinder? = messenger.binder

    override fun onDestroy() {
        if (nativeSessionActive) {
            val bleManager = BajajBleManager.getInstance(applicationContext)
            clearSessionState()
            bleManager.stopNavigation()
        } else {
            clearSessionState()
        }
        super.onDestroy()
    }

    private fun handleNavInfo(navInfo: NavInfo) {
        val bleManager = BajajBleManager.getInstance(applicationContext)
        when (navInfo.navState) {
            NavState.ENROUTE -> {
                if (!acceptingUpdates) return
                val step = navInfo.currentStep ?: return
                val parsed = GoogleTurnByTurnManeuverMapper.toParsedNavigationStep(
                    googleManeuverCode = step.maneuver,
                    stepDistanceMeters = navInfo.distanceToCurrentStepMeters ?: 0,
                    totalDistanceMeters = navInfo.distanceToFinalDestinationMeters ?: 0,
                    timeToFinalDestinationSeconds = navInfo.timeToFinalDestinationSeconds ?: 0,
                    instructionText = step.fullInstructionText,
                    roadName = step.fullRoadName,
                    roundaboutTurnNumber = step.roundaboutTurnNumber
                )
                if (!acceptingUpdates) return
                nativeSessionActive = true
                _activeStep.value = parsed
                bleManager.updateNavigationStep(parsed)
            }
            NavState.REROUTING -> {
                if (!acceptingUpdates) return
                nativeSessionActive = true
                Log.d(TAG, "Native Google Maps rerouting...")
            }
            NavState.STOPPED -> {
                if (nativeSessionActive) {
                    clearSessionState()
                    bleManager.stopNavigation()
                }
            }
            else -> {}
        }
    }

    private class IncomingNavHandler(
        service: GoogleTurnByTurnService
    ) : Handler(Looper.getMainLooper()) {
        private val serviceRef = WeakReference(service)
        private val turnByTurnManager = TurnByTurnManager.createInstance()

        override fun handleMessage(msg: Message) {
            if (msg.what == TurnByTurnManager.MSG_NAV_INFO) {
                val svc = serviceRef.get() ?: return
                val data = msg.data ?: return
                val navInfo = try {
                    turnByTurnManager.readNavInfoFromBundle(data)
                } catch (e: Exception) {
                    Log.w(TAG, "Unable to decode NavInfo bundle: ${e.message}")
                    null
                } ?: return
                svc.handleNavInfo(navInfo)
            } else {
                super.handleMessage(msg)
            }
        }
    }
}
