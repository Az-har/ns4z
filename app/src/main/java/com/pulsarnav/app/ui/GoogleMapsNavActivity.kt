package com.pulsarnav.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.lang.ref.WeakReference
import com.google.android.libraries.navigation.NavigationApi
import com.google.android.libraries.navigation.NavigationView
import com.google.android.libraries.navigation.Navigator
import com.google.android.libraries.navigation.RoutingOptions
import com.google.android.libraries.navigation.Waypoint
import com.google.android.material.button.MaterialButton
import com.pulsarnav.app.R
import com.pulsarnav.app.ble.BajajBleManager
import com.pulsarnav.app.data.AppSettings
import com.pulsarnav.app.navigation.GoogleNavAvailability
import com.pulsarnav.app.navigation.NavigationIntentLauncher
import com.pulsarnav.app.service.BikeBleForegroundService
import com.pulsarnav.app.service.GoogleTurnByTurnService

/**
 * Embedded native Google Maps Platform Navigation SDK activity.
 * Requires a valid `MAPS_API_KEY` at build time; streams exact Turn-by-Turn `NavInfo` frames
 * to `GoogleTurnByTurnService` -> `BajajBleManager` for accurate NS400Z TFT arrow opcodes.
 */
class GoogleMapsNavActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "GoogleMapsNavActivity"
        private const val EXTRA_DEST_LAT = "extra_dest_lat"
        private const val EXTRA_DEST_LNG = "extra_dest_lng"
        private const val EXTRA_DEST_LABEL = "extra_dest_label"

        fun createIntent(context: Context, lat: Double, lng: Double, label: String): Intent {
            return Intent(context, GoogleMapsNavActivity::class.java).apply {
                putExtra(EXTRA_DEST_LAT, lat)
                putExtra(EXTRA_DEST_LNG, lng)
                putExtra(EXTRA_DEST_LABEL, label)
            }
        }
    }

    private lateinit var navView: NavigationView
    private var navigator: Navigator? = null
    private var tbtServiceRegistered = false
    private var destLat: Double = 0.0
    private var destLng: Double = 0.0
    private var destLabel: String = "Destination"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!GoogleNavAvailability.isConfigured()) {
            Toast.makeText(this, "Configure MAPS_API_KEY to enable native Google Maps", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val hasLocation = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasLocation) {
            Toast.makeText(this, "Grant Location permission before starting navigation", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        destLat = intent.getDoubleExtra(EXTRA_DEST_LAT, 0.0)
        destLng = intent.getDoubleExtra(EXTRA_DEST_LNG, 0.0)
        destLabel = intent.getStringExtra(EXTRA_DEST_LABEL)?.trim().orEmpty().ifBlank { "Destination" }
        if (!NavigationIntentLauncher.hasValidCoordinates(destLat, destLng)) {
            Toast.makeText(this, "Invalid destination coordinates", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_google_maps_nav)

        navView = findViewById(R.id.googleNavigationView)
        navView.onCreate(savedInstanceState)

        val controlsBar = findViewById<View>(R.id.nativeNavControlsBar)
        val baseBottomMargin = (controlsBar.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin ?: 0
        val baseStartMargin = (controlsBar.layoutParams as? ViewGroup.MarginLayoutParams)?.marginStart ?: 0
        ViewCompat.setOnApplyWindowInsetsListener(controlsBar) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val lp = v.layoutParams as? ViewGroup.MarginLayoutParams
            if (lp != null) {
                lp.bottomMargin = baseBottomMargin + bars.bottom
                lp.marginStart = baseStartMargin + bars.left
                v.layoutParams = lp
            }
            insets
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                stopGuidanceAndFinish()
            }
        })

        val btnBack = findViewById<MaterialButton>(R.id.btnNativeNavBack)
        val btnStop = findViewById<MaterialButton>(R.id.btnNativeNavStop)
        attachPressScale(btnBack, pressedScale = 0.94f)
        attachPressScale(btnStop, pressedScale = 0.94f)
        btnBack.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            stopGuidanceAndFinish()
        }
        btnStop.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            stopGuidanceAndFinish()
        }

        initializeNavigator()
    }

    @SuppressLint("MissingPermission")
    private fun initializeNavigator() {
        val activityRef = WeakReference(this)
        NavigationApi.getNavigator(
            this,
            object : NavigationApi.NavigatorListener {
                override fun onNavigatorReady(readyNavigator: Navigator) {
                    val activity = activityRef.get() ?: return
                    if (activity.isFinishing || activity.isDestroyed) return
                    activity.navigator = readyNavigator
                    activity.startGuidanceToDestination(readyNavigator)
                }

                @Suppress("DEPRECATION")
                override fun onError(@NavigationApi.ErrorCode errorCode: Int) {
                    val activity = activityRef.get() ?: return
                    if (activity.isFinishing || activity.isDestroyed) return
                    val message = when (errorCode) {
                        NavigationApi.ErrorCode.NOT_AUTHORIZED -> "Google Maps API key not authorized for Navigation SDK"
                        NavigationApi.ErrorCode.TERMS_NOT_ACCEPTED -> "Google Navigation terms must be accepted first"
                        NavigationApi.ErrorCode.NETWORK_ERROR -> "Network error starting Google Maps navigation"
                        NavigationApi.ErrorCode.LOCATION_PERMISSION_MISSING -> "Location permission required"
                        else -> "Google Maps Navigation error ($errorCode)"
                    }
                    Log.e(TAG, message)
                    Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
                    GoogleTurnByTurnService.clearSessionState()
                    activity.finish()
                }
            }
        )
    }

    private fun startGuidanceToDestination(nav: Navigator) {
        val settings = AppSettings.getInstance(this)
        val waypoint = try {
            Waypoint.builder()
                .setLatLng(destLat, destLng)
                .setTitle(destLabel)
                .build()
        } catch (e: Exception) {
            Log.e(TAG, "Invalid waypoint: ${e.message}")
            Toast.makeText(this, "Invalid destination waypoint", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val routingOptions = RoutingOptions().apply {
            travelMode(
                if (settings.isTwoWheelerMode) {
                    RoutingOptions.TravelMode.TWO_WHEELER
                } else {
                    RoutingOptions.TravelMode.DRIVING
                }
            )
        }

        val pendingRoute = nav.setDestination(waypoint, routingOptions)
        pendingRoute.setOnResultListener { code ->
            if (isFinishing || isDestroyed) {
                try {
                    nav.clearDestinations()
                } catch (_: Exception) {}
                return@setOnResultListener
            }
            if (code == Navigator.RouteStatus.OK) {
                try {
                    BikeBleForegroundService.start(applicationContext)
                } catch (_: Exception) {}
                val registered = try {
                    nav.registerServiceForNavUpdates(
                        packageName,
                        GoogleTurnByTurnService::class.java.name,
                        0
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "Failed registering TurnByTurnService: ${e.message}")
                    false
                }
                tbtServiceRegistered = registered
                if (!registered) {
                    Log.w(TAG, "TurnByTurnService registration returned false; BLE updates may be unavailable")
                }
                GoogleTurnByTurnService.beginSession()
                nav.setAudioGuidance(Navigator.AudioGuidance.VOICE_ALERTS_AND_GUIDANCE)
                nav.startGuidance()
            } else {
                Log.w(TAG, "setDestination failed with status=$code")
                GoogleTurnByTurnService.clearSessionState()
                Toast.makeText(this, "Google Maps route failed ($code)", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun stopGuidanceAndFinish() {
        if (isFinishing) return
        navigator?.let { nav ->
            try {
                nav.stopGuidance()
                nav.clearDestinations()
                if (tbtServiceRegistered) {
                    nav.unregisterServiceForNavUpdates()
                    tbtServiceRegistered = false
                }
            } catch (_: Exception) {}
        }
        GoogleTurnByTurnService.clearSessionState()
        BajajBleManager.getInstance(applicationContext).stopNavigation()
        finish()
    }

    override fun onStart() {
        super.onStart()
        if (::navView.isInitialized) navView.onStart()
    }

    override fun onResume() {
        super.onResume()
        if (::navView.isInitialized) navView.onResume()
    }

    override fun onPause() {
        if (::navView.isInitialized) navView.onPause()
        super.onPause()
    }

    override fun onStop() {
        if (::navView.isInitialized) navView.onStop()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::navView.isInitialized) navView.onSaveInstanceState(outState)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::navView.isInitialized) navView.onTrimMemory(level)
    }

    override fun onDestroy() {
        findViewById<View>(R.id.btnNativeNavBack)?.animate()?.cancel()
        findViewById<View>(R.id.btnNativeNavStop)?.animate()?.cancel()
        if (::navView.isInitialized) navView.onDestroy()
        super.onDestroy()
    }
}
