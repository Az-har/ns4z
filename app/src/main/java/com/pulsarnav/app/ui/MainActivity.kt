package com.pulsarnav.app.ui

import android.app.DatePickerDialog
import android.app.Dialog
import android.view.WindowManager
import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import androidx.core.graphics.ColorUtils
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import com.pulsarnav.app.data.VehicleCatalog
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Gravity
import androidx.core.widget.NestedScrollView
import com.google.android.material.checkbox.MaterialCheckBox
import kotlin.math.roundToInt
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.android.material.snackbar.Snackbar
import com.pulsarnav.app.data.DataVaultManager
import com.pulsarnav.app.data.VaultPassphraseRequiredException
import com.pulsarnav.app.safety.EmergencySosMessenger
import com.pulsarnav.app.safety.SosDispatchResult
import com.pulsarnav.app.maintenance.FuelEconomyCalculator
import com.pulsarnav.app.maintenance.FuelEntry
import com.pulsarnav.app.maintenance.FuelFillType
import com.pulsarnav.app.maintenance.FuelPromptType
import com.pulsarnav.app.maintenance.GloveboxDocumentStatus
import com.pulsarnav.app.maintenance.GloveboxExpiryEvaluator
import com.pulsarnav.app.maintenance.MaintenanceMath
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import android.text.Editable
import android.text.TextWatcher
import android.text.TextUtils
import android.view.inputmethod.EditorInfo
import android.widget.ProgressBar
import com.pulsarnav.app.wifi.TftMapMathAndParser
import android.webkit.MimeTypeMap
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.pulsarnav.app.R
import com.pulsarnav.app.ble.BajajBleManager
import com.pulsarnav.app.ble.BleConnectionState
import com.pulsarnav.app.ble.DiscoveredBike
import com.pulsarnav.app.data.AppSettings
import com.pulsarnav.app.databinding.ActivityMainBinding
import com.pulsarnav.app.debug.DebugFilter
import com.pulsarnav.app.debug.DebugLogRepository
import com.pulsarnav.app.location.ParkingManager
import com.pulsarnav.app.maintenance.FuelLogManager
import com.pulsarnav.app.maintenance.MaintenanceManager
import com.pulsarnav.app.media.MediaControlManager
import com.pulsarnav.app.model.Maneuver
import com.pulsarnav.app.navigation.NavigationIntentLauncher
import com.pulsarnav.app.protocol.CallState
import com.pulsarnav.app.service.BikeBleForegroundService
import com.pulsarnav.app.service.GoogleMapsNotificationListener
import com.pulsarnav.app.telemetry.PhoneTelemetryManager
import com.pulsarnav.app.telephony.CallManager
import com.pulsarnav.app.wifi.TftMirrorSource
import com.pulsarnav.app.wifi.TftMirrorStatus
import com.pulsarnav.app.wifi.TftNavigationMapEngine
import com.pulsarnav.app.wifi.TftPasswordGenerator
import com.pulsarnav.app.wifi.TftWifiMirrorManager
import com.pulsarnav.app.wifi.TftWifiProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val sharedEmphasizedDecelerate = PathInterpolator(0.2f, 0f, 0f, 1f)
internal val sharedEmphasizedAccelerate = PathInterpolator(0.3f, 0f, 1f, 1f)
internal val sharedOvershootPop = OvershootInterpolator(1.5f)

@SuppressLint("ClickableViewAccessibility")
internal fun attachPressScale(view: View, pressedScale: Float = 0.95f) {
    view.setOnTouchListener { v, event ->
        val animEnabled = ValueAnimator.areAnimatorsEnabled()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!animEnabled || !v.isEnabled) return@setOnTouchListener false
                v.animate().cancel()
                v.animate()
                    .scaleX(pressedScale)
                    .scaleY(pressedScale)
                    .setDuration(90L)
                    .setInterpolator(sharedEmphasizedAccelerate)
                    .start()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                v.animate().cancel()
                if (animEnabled) {
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(190L)
                        .setInterpolator(sharedOvershootPop)
                        .start()
                } else {
                    v.scaleX = 1f
                    v.scaleY = 1f
                }
            }
        }
        false
    }
}

class MainActivity : AppCompatActivity() {

    private companion object {
        private const val MAX_VAULT_IMPORT_BYTES = 5 * 1024 * 1024
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var bleManager: BajajBleManager
    private lateinit var callManager: CallManager
    private lateinit var telemetryManager: PhoneTelemetryManager
    private lateinit var appSettings: AppSettings
    private lateinit var parkingManager: ParkingManager
    private lateinit var maintenanceManager: MaintenanceManager
    private lateinit var fuelLogManager: FuelLogManager
    private lateinit var pennyWiseSyncManager: com.pulsarnav.app.maintenance.PennyWiseFuelSyncManager
    private lateinit var mediaControlManager: MediaControlManager
    private var isBindingPennyWiseToggle: Boolean = false
    private var openedEditFuelFromIntent: Boolean = false

    private var currentTheme: CockpitTheme = getThemeDefinition(AppSettings.THEME_WINE_RED, isLightMode = false)

    private var pendingDocType: String? = null
    private val docUploadSeq = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicLong>()
    private var isBindingToggles: Boolean = false
    private var activeGloveboxSheet: BottomSheetDialog? = null
    private var activeGloveboxView: View? = null
    private var activeServiceHistoryDialog: AlertDialog? = null
    private var roundaboutTestState = 0
    private var lastRenderedBikesSignature: String? = null
    private var activeNavHubSpeechCallback: ((String) -> Unit)? = null
    @Volatile
    private var pendingCastDestinationQuery: String? = null

    private val speechSearchLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
            if (!spoken.isNullOrBlank()) {
                activeNavHubSpeechCallback?.invoke(spoken)
            }
        }
    }
    private val documentPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val docType = pendingDocType
        pendingDocType = null
        uri?.let { saveUploadedDocument(it, docType) }
    }

    private val vaultFilePicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { importVaultFromUri(it) }
    }

    private val vaultGetContentPicker = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let { importVaultFromUri(it) }
    }

    private val pennyWiseFolderPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        uri?.let { treeUri ->
            val oldUri = pennyWiseSyncManager.syncState.value.folderUri?.let { raw ->
                try { Uri.parse(raw) } catch (_: Exception) { null }
            }
            try {
                contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
                showFeedback("Could not persist folder permission", isAlert = true)
                return@let
            }
            if (oldUri != null && oldUri != treeUri) {
                try {
                    contentResolver.releasePersistableUriPermission(oldUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: SecurityException) {}
            }
            pennyWiseSyncManager.setFolderUri(treeUri)
            val missingNotif = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            showFeedback(
                if (missingNotif) "Folder linked — allow Notifications for fuel quick actions"
                else "PennyWise backup folder linked"
            )
        }
    }

    private var lastPennyWiseManualFileUri: Uri? = null

    private val pennyWiseFilePicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { fileUri ->
            importPennyWiseFile(fileUri)
        }
    }

    private val tftScreenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        val queuedDest = pendingCastDestinationQuery
        pendingCastDestinationQuery = null
        if (result.resultCode == android.app.Activity.RESULT_OK && data != null) {
            appSettings.primaryNavMode = AppSettings.NAV_MODE_SCREEN_MIRROR
            if (appSettings.isTftCastForceLandscapeEnabled) {
                requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
            BikeBleForegroundService.startForTftLiveCast(this, result.resultCode, data)
            val shouldOpenMapsFirst = appSettings.isTftCastAutoOpenMapsEnabled || !queuedDest.isNullOrBlank()
            if (shouldOpenMapsFirst) {
                showFeedback(
                    if (!queuedDest.isNullOrBlank()) "Opening Google Maps route on TFT cast..."
                    else "Opening Google Maps first for TFT screen cast..."
                )
                mainUiHandler.postDelayed({ launchGoogleMapsForCastScreenFirst(queuedDest) }, 150L)
            } else {
                showFeedback("Starting 800×480 live screen cast to TFT cluster...")
            }
        } else {
            showFeedback("Live screen cast cancelled")
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val btGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions[Manifest.permission.BLUETOOTH_SCAN] == true &&
                    permissions[Manifest.permission.BLUETOOTH_CONNECT] == true
        } else {
            permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true
        }

        if (permissions[Manifest.permission.READ_PHONE_STATE] == true) {
            callManager.initialize()
            telemetryManager.initialize()
        }

        updateHardwareReadinessUi()
        updateTelephonyPermissionsUi()
        if (btGranted) {
            bleManager.startAutoConnect(force = true)
        } else {
            showFeedback("Bluetooth permissions are required to connect to your bike", isAlert = true)
        }
    }

    private val telephonyPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        telemetryManager.initialize()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
            callManager.initialize()
        }
        updateTelephonyPermissionsUi()
        val remaining = getMissingTelephonyPermissions()
        if (remaining.isEmpty()) {
            showFeedback("Call log, contacts, dial & SMS permissions granted")
        } else {
            showFeedback("Some telephony/POI permissions remain disabled (${remaining.size} left)", isAlert = true)
        }
        bleManager.syncPhonebookAndCalls()
        bleManager.dispatchPlaylistInfoOnBle()
    }

    private var pendingTftWifiAction: (() -> Unit)? = null
    private val tftWifiPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val action = pendingTftWifiAction
        pendingTftWifiAction = null
        if (getMissingTftWifiPermissions().isEmpty()) {
            action?.invoke()
        } else {
            showFeedback("Grant Nearby Wi-Fi / Location permission to start TFT Wi-Fi mirroring", isAlert = true)
        }
    }

    private var pendingNavLocationAction: (() -> Unit)? = null
    private val navLocationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        updateHardwareReadinessUi()
        val action = pendingNavLocationAction
        pendingNavLocationAction = null
        action?.invoke()
    }

    private fun isDeviceLocationEnabled(): Boolean {
        val lm = getSystemService(LOCATION_SERVICE) as? LocationManager ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lm.isLocationEnabled
        } else {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }
    }

    private fun hasAnyLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun ensureLocationReadyForNavigation(onReady: () -> Unit) {
        if (!hasAnyLocationPermission()) {
            pendingNavLocationAction = {
                if (hasAnyLocationPermission()) {
                    TftNavigationMapEngine.getInstance(this).startLocationTracking()
                    if (!isDeviceLocationEnabled()) {
                        showFeedback("Turn ON phone Location (GPS) for live routing", isAlert = true)
                    }
                } else {
                    showFeedback("Location permission needed for live GPS routing", isAlert = true)
                }
                onReady()
            }
            navLocationPermissionLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
            return
        }
        if (!isDeviceLocationEnabled()) {
            MaterialAlertDialogBuilder(this, R.style.ObsidianAlertDialog)
                .setTitle("Turn On Location (GPS)")
                .setMessage("NS4Z needs phone Location turned ON for Open TFT Map tracking and route directions.")
                .setPositiveButton("Location Settings") { _, _ ->
                    try {
                        startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                    } catch (_: Exception) {}
                }
                .setNegativeButton("Continue") { _, _ -> onReady() }
                .show()
            return
        }
        onReady()
    }

    private var pendingSosAction: (() -> Unit)? = null
    private val sosPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        val action = pendingSosAction
        pendingSosAction = null
        action?.invoke()
    }

    private var wasLiveCastActive = false
    private enum class PendingWifiActionType { NONE, MIRROR_HUD, LIVE_CAST, CONFIG_DIALOG }
    private var pendingWifiActionType = PendingWifiActionType.NONE
    private var pendingWifiAction: (() -> Unit)? = null
    private val wifiSettingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        val action = pendingWifiAction
        val actionType = pendingWifiActionType
        pendingWifiAction = null
        pendingWifiActionType = PendingWifiActionType.NONE
        if (isWifiEnabled()) {
            showFeedback("Wi-Fi enabled")
            if (action != null) {
                action.invoke()
            } else {
                when (actionType) {
                    PendingWifiActionType.MIRROR_HUD -> startTftHudMirror()
                    PendingWifiActionType.LIVE_CAST -> checkLandscapeAndLaunchCast()
                    PendingWifiActionType.CONFIG_DIALOG -> showTftWifiConfigDialog()
                    PendingWifiActionType.NONE -> {}
                }
            }
        } else {
            showFeedback("Wi-Fi is still turned off. Wi-Fi is required to connect to cluster.", isAlert = true)
        }
    }

    private val statusDotAnimators = java.util.WeakHashMap<View, android.animation.ObjectAnimator>()

    private fun startStatusDotPulse(dotView: View) {
        if (!areMotionAnimationsEnabled()) {
            stopStatusDotPulse(dotView)
            return
        }
        val existing = statusDotAnimators[dotView]
        if (existing != null && existing.isRunning) return
        existing?.cancel()
        statusDotAnimators[dotView] = android.animation.ObjectAnimator.ofFloat(dotView, View.ALPHA, 0.35f, 1.0f).apply {
            duration = 800L
            repeatMode = android.animation.ValueAnimator.REVERSE
            repeatCount = android.animation.ValueAnimator.INFINITE
            start()
        }
    }

    private fun stopStatusDotPulse(dotView: View) {
        statusDotAnimators.remove(dotView)?.cancel()
        dotView.alpha = 1.0f
    }

    private fun stopAllStatusDotPulses() {
        val entries = statusDotAnimators.entries.toList()
        statusDotAnimators.clear()
        for ((view, animator) in entries) {
            animator.cancel()
            view.alpha = 1.0f
        }
    }

    private fun syncStatusDotPulses(state: BleConnectionState = bleManager.connectionState.value) {
        val pulsing = state is BleConnectionState.Scanning || state is BleConnectionState.Connecting
        if (pulsing) {
            startStatusDotPulse(binding.viewTopConnectionDot)
            if (currentActiveTabId == R.id.nav_home) {
                startStatusDotPulse(binding.tabCockpit.viewStatusDot)
            } else {
                stopStatusDotPulse(binding.tabCockpit.viewStatusDot)
            }
        } else {
            stopStatusDotPulse(binding.tabCockpit.viewStatusDot)
            stopStatusDotPulse(binding.viewTopConnectionDot)
        }
    }

    private var activeDebugFilter: DebugFilter = DebugFilter.ALL
    private var isDebugLogPaused: Boolean = false
    private var fullscreenTftDialog: Dialog? = null
    private var fullscreenTftImageView: ImageView? = null
    private var fullscreenTftMetricsView: TextView? = null
    private var fullscreenTftTouchView: TextView? = null
    private val isAccountTabVisible = kotlinx.coroutines.flow.MutableStateFlow(false)
    private var currentActiveTabId: Int = R.id.nav_home
    private var lastHeaderTabId: Int = 0
    private var lastDockIconRes: Int = 0
    private var isRestoringTabSelection = false
    private var fuelListThemeDirty = true
    private var lastFuelListSignature: String? = null
    private var lastPrimaryModeStyleKey: String? = null
    private var cachedSyncTimeFormat: SimpleDateFormat? = null
    private var cachedSyncTimeLocale: Locale? = null
    private var cachedSyncTimeZoneId: String? = null
    private var pendingDockIconFinalize: Runnable? = null
    private val pressScaleViews = ArrayList<View>(38)
    private val viewTargetVisibility = java.util.WeakHashMap<View, Boolean>()
    private val pendingHideActions = java.util.WeakHashMap<View, () -> Unit>()
    private val mainUiHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var renderLogJob: kotlinx.coroutines.Job? = null
    private var lastRenderedLogText: String? = null
    private val previewDecodeLock = Any()
    private val previewBitmapSlots = arrayOfNulls<Bitmap>(3)
    private var previewBitmapSlotIdx = 0
    private var lastDecodedFrameIndex = -1L
    private val fullscreenBitmapSlots = arrayOfNulls<Bitmap>(3)
    private var fullscreenBitmapSlotIdx = 0
    private var lastFullscreenFrameIndex = -1L

    override fun onCreate(savedInstanceState: Bundle?) {
        appSettings = AppSettings.getInstance(this)
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
            if (appSettings.isDarkMode) androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
            else androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
        )
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupEdgeToEdgeInsets()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentActiveTabId != R.id.nav_home) {
                    binding.bottomNav.selectedItemId = R.id.nav_home
                } else {
                    if (::bleManager.isInitialized) {
                        TftWifiMirrorManager.getInstance(this@MainActivity).stopMirroring()
                        com.pulsarnav.app.service.GoogleTurnByTurnService.clearSessionState()
                        bleManager.disconnect()
                    }
                    BikeBleForegroundService.stop(this@MainActivity)
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        // Initialize Managers
        bleManager = BajajBleManager.getInstance(this)
        callManager = CallManager.getInstance(this)
        telemetryManager = PhoneTelemetryManager.getInstance(this)
        parkingManager = ParkingManager.getInstance(this)
        maintenanceManager = MaintenanceManager.getInstance(this)
        fuelLogManager = FuelLogManager.getInstance(this)
        pennyWiseSyncManager = com.pulsarnav.app.maintenance.PennyWiseFuelSyncManager.getInstance(this)
        mediaControlManager = MediaControlManager.getInstance(this)

        telemetryManager.initialize()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
            callManager.initialize()
        }

        // Setup UI Sections
        setupBottomNavigation()
        setupListeners()
        setupClusterRecalibrate()
        updateBikeInfoDisplay()
        updateDocumentsSummary()
        updateServiceHistorySummary()
        lastRenderedBikesSignature = null
        updateDeviceList(bleManager.discoveredBikes.value)
        updateNavAppSelectionUi()
        updateHeroRangeDisplay()
        updateBikeIssuesSummary()
        updateEmergencyHomeCard()
        updateTelephonyPermissionsUi()
        updateSmsRejectUi()
        setupSupportAndAccountDialogs()
        setupFeatureToggles()
        setupThemeSelector()
        setupQuickNav()

        // Apply saved theme
        applyTheme(appSettings.appTheme)

        // Restore active tab (handles theme recreation / configuration changes)
        val savedKey = savedInstanceState?.getString("active_tab_key")
            ?: appSettings.activeTabKey
        val savedAccountScrollY = savedInstanceState?.getInt("account_scroll_y", 0) ?: 0
        restoreActiveTab(tabKeyToId(savedKey), preservedAccountScrollY = savedAccountScrollY)

        // Observers
        observeBleState()
        observeTftWifiMirror()
        setupTftAndLogDebugger()
        observeNavigation()
        observeTelephonyAndAlerts()
        observeMaintenance()
        observeFuelLog()

        // Handle quick action intents
        intent?.let { handleIntentActions(it) }

        // Initial scan if permissions are ready
        checkAndStartScan(silent = true)

        // Show introduction / vehicle setup on first launch if not configured yet
        updateQuickNavButtons()
        updateFuelPriceUi()
        binding.tabSettings.tvAppVersionTitle.text = "NS4Z • v${com.pulsarnav.app.BuildConfig.VERSION_NAME}"

        binding.root.post {
            if (!appSettings.isSetupCompleted && !openedEditFuelFromIntent) {
                showVehicleSetupBottomSheet()
            }
        }
    }

    private val hardwareStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action
            if (action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                when (state) {
                    BluetoothAdapter.STATE_ON -> {
                        updateHardwareReadinessUi()
                        bleManager.onBluetoothEnabled()
                    }
                    BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                        updateHardwareReadinessUi()
                        bleManager.onBluetoothDisabled()
                    }
                    else -> updateHardwareReadinessUi()
                }
            } else {
                updateHardwareReadinessUi()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(LocationManager.PROVIDERS_CHANGED_ACTION)
            addAction(android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                addAction(LocationManager.MODE_CHANGED_ACTION)
            }
        }
        ContextCompat.registerReceiver(
            this,
            hardwareStateReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        updateHardwareReadinessUi()
        TftWifiMirrorManager.getInstance(this).setDebugPreviewVisible(
            isAccountTabVisible.value || fullscreenTftDialog?.isShowing == true
        )
    }

    override fun onStop() {
        stopAllStatusDotPulses()
        flushPendingDockIcon()
        TftWifiMirrorManager.getInstance(this).setDebugPreviewVisible(false)
        try {
            unregisterReceiver(hardwareStateReceiver)
        } catch (_: Exception) {}
        if (!isChangingConfigurations) {
            TftWifiMirrorManager.getInstance(this).stopLocalDebugPreview()
        }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        DataVaultManager.getInstance(this).pruneExportCache()
        updateNotificationAccessUi()
        updateBatteryOptimizationUi()
        updateHardwareReadinessUi()
        updateTelephonyPermissionsUi()
        updateSmsRejectUi()
        updateBikeInfoDisplay()
        updateQuickNavButtons()
        updateFuelPriceUi()
        updateBikeIssuesSummary()
        updateNavAppSelectionUi()
        pennyWiseSyncManager.syncIfDueAsync()

        // Auto-connect when returning to the app if Bluetooth is active and not connected
        if (bleManager.connectionState.value is BleConnectionState.Disconnected) {
            checkAndStartScan(silent = true)
        }
    }

    override fun onDestroy() {
        renderLogJob?.cancel()
        renderLogJob = null
        pendingDockIconFinalize = null
        mainUiHandler.removeCallbacksAndMessages(null)
        stopAllStatusDotPulses()
        viewTargetVisibility.clear()
        pendingHideActions.clear()
        for (view in pressScaleViews) {
            view.animate().cancel()
        }
        pressScaleViews.clear()
        if (::binding.isInitialized) {
            binding.tabCockpit.root.animate().cancel()
            binding.tabFuel.root.animate().cancel()
            binding.tabFuel.layoutFuelList.animate().cancel()
            binding.tabSupport.root.animate().cancel()
            binding.tabSettings.root.animate().cancel()
            binding.btnDockAction.animate().cancel()
            binding.tvTopGreeting.animate().cancel()
            binding.tabCockpit.cardActiveTftNavigation.animate().cancel()
            binding.tabCockpit.cardNotificationPermissionBanner.animate().cancel()
            binding.tabCockpit.layoutDeviceList.animate().cancel()
        }
        activeGloveboxSheet?.dismiss()
        activeGloveboxSheet = null
        activeGloveboxView = null
        activeServiceHistoryDialog?.dismiss()
        activeServiceHistoryDialog = null
        fullscreenTftDialog?.dismiss()
        fullscreenTftDialog = null
        fullscreenTftImageView = null
        fullscreenTftMetricsView = null
        fullscreenTftTouchView = null
        if (::binding.isInitialized) {
            binding.tabSettings.labsTftDebug.ivTftDebugPreview.setImageDrawable(null)
        }
        synchronized(previewDecodeLock) {
            previewBitmapSlots.fill(null)
            fullscreenBitmapSlots.fill(null)
        }
        if (!isChangingConfigurations) {
            TftWifiMirrorManager.getInstance(this).apply {
                setDebugPreviewVisible(false)
                stopLocalDebugPreview()
            }
        }
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent?.let { handleIntentActions(it) }
    }

    private fun handleIntentActions(intent: Intent) {
        val action = intent.action ?: return
        when (action) {
            "com.pulsarnav.action.NAV_HOME" -> {
                navigateToSavedQuickTarget(appSettings.homeAddress, appSettings.homeLat, appSettings.homeLng, "Home")
            }
            "com.pulsarnav.action.NAV_WORK" -> {
                navigateToSavedQuickTarget(appSettings.workAddress, appSettings.workLat, appSettings.workLng, "Work")
            }
            "com.pulsarnav.action.FIND_BIKE" -> {
                openParkedBikeLocation()
            }
            "com.pulsarnav.action.LOG_REFUEL" -> {
                showRefuelBottomSheet()
            }
            com.pulsarnav.app.maintenance.PennyWiseFuelSyncManager.ACTION_EDIT_FUEL_ENTRY -> {
                val entryId = intent.getStringExtra(com.pulsarnav.app.maintenance.PennyWiseFuelSyncManager.EXTRA_FUEL_ENTRY_ID)
                restoreActiveTab(R.id.nav_fuel)
                val target = if (com.pulsarnav.app.maintenance.PennyWiseBackupParser.isValidPennyWiseEntryId(entryId)) {
                    fuelLogManager.entries.value.firstOrNull { it.id == entryId }
                } else {
                    null
                }
                if (target != null) {
                    openedEditFuelFromIntent = true
                    showRefuelBottomSheet(target)
                } else {
                    showFeedback("Fuel entry no longer exists", isAlert = true)
                }
            }
            Intent.ACTION_SEND -> {
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                    ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
                if (!sharedText.isNullOrBlank()) {
                    startTftRouteFromSharedInput(sharedText)
                }
            }
            Intent.ACTION_VIEW -> {
                intent.data?.let { uri ->
                    if (uri.scheme.equals("geo", ignoreCase = true) ||
                        uri.scheme.equals("google.navigation", ignoreCase = true)
                    ) {
                        startTftRouteFromSharedInput(uri.toString())
                    } else {
                        showExternalVaultImportConfirmation(uri)
                    }
                }
            }
        }
        // Consume intent so it does not re-trigger on activity recreation (e.g. rotation, theme changes)
        intent.action = null
        intent.data = null
        intent.removeExtra(Intent.EXTRA_TEXT)
        intent.removeExtra(Intent.EXTRA_SUBJECT)
        intent.removeExtra(com.pulsarnav.app.maintenance.PennyWiseFuelSyncManager.EXTRA_FUEL_ENTRY_ID)
        setIntent(Intent(this, MainActivity::class.java))
    }

    private fun openParkedBikeLocation() {
        val primaryIntent = parkingManager.getWalkingDirectionsIntent()
        val fallbackIntent = parkingManager.getFallbackWalkingDirectionsIntent()
        val parked = parkingManager.lastParkedLocation.value
        if (primaryIntent == null || parked == null) {
            showFeedback("No parked bike location saved yet")
            return
        }
        try {
            startActivity(primaryIntent)
            showFeedback("Walking directions to ${parked.address}")
        } catch (_: Exception) {
            if (fallbackIntent != null) {
                try {
                    startActivity(fallbackIntent)
                    showFeedback("Opening parked location: ${parked.address}")
                } catch (_: Exception) {
                    showFeedback("Unable to open Maps for parked location", isAlert = true)
                }
            }
        }
    }

    private fun parseDecimal(raw: CharSequence?): Double? =
        raw?.toString()?.trim()?.replace(',', '.')?.toDoubleOrNull()

    private fun formatDecimal(value: Number, decimals: Int = 1): String =
        String.format(Locale.US, "%.${decimals}f", value.toDouble())

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val tabKey = tabIdToKey(currentActiveTabId)
        outState.putString("active_tab_key", tabKey)
        outState.putString("key_pending_wifi_action", pendingWifiActionType.name)
        outState.putString("key_pending_doc_type", pendingDocType)
        if (::binding.isInitialized) {
            outState.putInt("account_scroll_y", binding.tabSettings.root.scrollY)
        }
        if (::appSettings.isInitialized) {
            appSettings.activeTabKey = tabKey
        }
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        val savedKey = savedInstanceState.getString("active_tab_key")
        val savedPendingAction = savedInstanceState.getString("key_pending_wifi_action")
        pendingDocType = savedInstanceState.getString("key_pending_doc_type")
        if (savedPendingAction != null) {
            try {
                pendingWifiActionType = PendingWifiActionType.valueOf(savedPendingAction)
            } catch (_: Exception) {}
        }
        val savedTab = if (savedKey != null) tabKeyToId(savedKey) else currentActiveTabId
        val savedAccountScrollY = savedInstanceState.getInt("account_scroll_y", 0)
        if (savedTab != currentActiveTabId) {
            restoreActiveTab(savedTab, preservedAccountScrollY = savedAccountScrollY)
        } else if (savedTab == R.id.nav_account && savedAccountScrollY > 0) {
            binding.tabSettings.root.post { binding.tabSettings.root.scrollTo(0, savedAccountScrollY) }
        }
    }

    private fun setupEdgeToEdgeInsets() {
        val baseTopLeft = binding.layoutTopBar.paddingLeft
        val baseTopTop = binding.layoutTopBar.paddingTop
        val baseTopRight = binding.layoutTopBar.paddingRight
        val baseTopBottom = binding.layoutTopBar.paddingBottom

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { root, insets ->
            val sysBars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout()
            )
            val imeVisible = insets.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime())
            val imeInsets = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime())

            binding.layoutTopBar.setPadding(
                baseTopLeft + sysBars.left,
                baseTopTop + sysBars.top,
                baseTopRight + sysBars.right,
                baseTopBottom
            )

            if (imeVisible) {
                if (binding.layoutNavDock.visibility != View.GONE) {
                    binding.layoutNavDock.visibility = View.GONE
                }
                root.setPadding(0, 0, 0, imeInsets.bottom)
            } else {
                if (binding.layoutNavDock.visibility != View.VISIBLE) {
                    binding.layoutNavDock.visibility = View.VISIBLE
                }
                binding.layoutNavDock.setPadding(
                    dpToPx(16) + sysBars.left,
                    dpToPx(6),
                    dpToPx(16) + sysBars.right,
                    dpToPx(12) + sysBars.bottom
                )
                root.setPadding(0, 0, 0, 0)
            }
            insets
        }
        androidx.core.view.ViewCompat.requestApplyInsets(binding.root)
    }

    private fun tabIdToKey(tabId: Int): String = when (tabId) {
        R.id.nav_fuel -> AppSettings.TAB_FUEL
        R.id.nav_support -> AppSettings.TAB_SUPPORT
        R.id.nav_account -> AppSettings.TAB_ACCOUNT
        else -> AppSettings.TAB_HOME
    }

    private fun tabKeyToId(key: String?): Int = when (AppSettings.normalizeTabKey(key)) {
        AppSettings.TAB_FUEL -> R.id.nav_fuel
        AppSettings.TAB_SUPPORT -> R.id.nav_support
        AppSettings.TAB_ACCOUNT -> R.id.nav_account
        else -> R.id.nav_home
    }

    private fun areMotionAnimationsEnabled(): Boolean = ValueAnimator.areAnimatorsEnabled()

    private fun setTextIfChanged(tv: TextView, newText: CharSequence) {
        if (!TextUtils.equals(tv.text, newText)) {
            tv.text = newText
        }
    }

    private fun setVisibleAnimated(
        view: View,
        visible: Boolean,
        offsetDp: Float = 8f,
        onHidden: (() -> Unit)? = null
    ) {
        val desiredVis = if (visible) View.VISIBLE else View.GONE
        val prevTarget = viewTargetVisibility[view]
        if (visible) {
            pendingHideActions.remove(view)
        } else if (prevTarget == false) {
            if (view.visibility == View.GONE) {
                onHidden?.invoke()
            } else if (onHidden != null) {
                pendingHideActions[view] = onHidden
            }
            return
        }
        if (prevTarget == visible && (!visible || view.visibility == View.VISIBLE)) return
        if (prevTarget == null && view.visibility == desiredVis) {
            viewTargetVisibility[view] = visible
            view.alpha = 1f
            view.translationY = 0f
            if (!visible) onHidden?.invoke()
            return
        }
        viewTargetVisibility[view] = visible
        view.animate().cancel()
        val parentShown = (view.parent as? View)?.isShown == true
        if (!areMotionAnimationsEnabled() || !view.isAttachedToWindow || !parentShown) {
            pendingHideActions.remove(view)
            view.alpha = 1f
            view.translationY = 0f
            view.visibility = desiredVis
            if (!visible) onHidden?.invoke()
            return
        }
        if (visible) {
            if (view.visibility != View.VISIBLE) {
                view.alpha = 0f
                view.translationY = offsetDp * resources.displayMetrics.density
                view.visibility = View.VISIBLE
            }
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(220L)
                .setInterpolator(sharedEmphasizedDecelerate)
                .withEndAction {
                    if (viewTargetVisibility[view] == true) {
                        view.alpha = 1f
                        view.translationY = 0f
                    }
                }
                .start()
        } else {
            if (view.visibility != View.VISIBLE) {
                pendingHideActions.remove(view)
                view.alpha = 1f
                view.translationY = 0f
                view.visibility = View.GONE
                onHidden?.invoke()
                return
            }
            if (onHidden != null) {
                pendingHideActions[view] = onHidden
            }
            view.animate()
                .alpha(0f)
                .translationY(-(offsetDp * 0.5f) * resources.displayMetrics.density)
                .setDuration(140L)
                .setInterpolator(sharedEmphasizedAccelerate)
                .withEndAction {
                    if (viewTargetVisibility[view] == false) {
                        view.visibility = View.GONE
                        view.alpha = 1f
                        view.translationY = 0f
                        pendingHideActions.remove(view)?.invoke()
                    }
                }
                .start()
        }
    }

    private fun tabIndexOf(view: View): Int = when (view) {
        binding.tabFuel.root -> 1
        binding.tabSupport.root -> 2
        binding.tabSettings.root -> 3
        else -> 0
    }

    private fun tabIdOf(view: View): Int = when (view) {
        binding.tabFuel.root -> R.id.nav_fuel
        binding.tabSupport.root -> R.id.nav_support
        binding.tabSettings.root -> R.id.nav_account
        else -> R.id.nav_home
    }

    private fun setupBottomNavigation() {
        binding.bottomNav.setOnItemSelectedListener { item ->
            if (isRestoringTabSelection) return@setOnItemSelectedListener true
            provideHapticFeedback()
            if (item.itemId == currentActiveTabId) return@setOnItemSelectedListener true
            currentActiveTabId = item.itemId
            if (::appSettings.isInitialized) {
                appSettings.activeTabKey = tabIdToKey(item.itemId)
            }
            when (item.itemId) {
                R.id.nav_home -> switchTab(binding.tabCockpit.root, animate = true)
                R.id.nav_fuel -> switchTab(binding.tabFuel.root, animate = true)
                R.id.nav_support -> switchTab(binding.tabSupport.root, animate = true)
                R.id.nav_account -> switchTab(binding.tabSettings.root, animate = true)
                else -> false
            }
        }
        binding.bottomNav.setOnItemReselectedListener { item ->
            provideHapticFeedback()
            val activeScroll = when (item.itemId) {
                R.id.nav_fuel -> binding.tabFuel.root
                R.id.nav_support -> binding.tabSupport.root
                R.id.nav_account -> binding.tabSettings.root
                else -> binding.tabCockpit.root
            }
            if (activeScroll.scrollY > 0) {
                activeScroll.smoothScrollTo(0, 0)
            }
        }
    }

    private fun restoreActiveTab(tabId: Int, preservedAccountScrollY: Int = 0) {
        val targetView = when (tabId) {
            R.id.nav_fuel -> binding.tabFuel.root
            R.id.nav_support -> binding.tabSupport.root
            R.id.nav_account -> binding.tabSettings.root
            else -> binding.tabCockpit.root
        }
        val normalizedId = tabIdOf(targetView)
        currentActiveTabId = normalizedId
        if (binding.bottomNav.selectedItemId != normalizedId) {
            isRestoringTabSelection = true
            try {
                binding.bottomNav.selectedItemId = normalizedId
            } finally {
                isRestoringTabSelection = false
            }
        }
        switchTab(
            targetView,
            resetAccountScrollToTop = (normalizedId == R.id.nav_account && preservedAccountScrollY == 0),
            animate = false
        )
        if (normalizedId == R.id.nav_account && preservedAccountScrollY > 0) {
            binding.tabSettings.root.post { binding.tabSettings.root.scrollTo(0, preservedAccountScrollY) }
        }
    }

    private fun switchTab(
        targetView: View,
        resetAccountScrollToTop: Boolean = true,
        animate: Boolean = false
    ): Boolean {
        val allTabs = listOf(
            binding.tabCockpit.root,
            binding.tabFuel.root,
            binding.tabSupport.root,
            binding.tabSettings.root
        )
        val visibleCount = allTabs.count { it.visibility == View.VISIBLE }
        val outgoing = allTabs.firstOrNull {
            it !== targetView && tabIdOf(it) == lastHeaderTabId && it.visibility == View.VISIBLE
        } ?: allTabs.firstOrNull { it !== targetView && it.visibility == View.VISIBLE }
        val alreadyVisible = targetView.visibility == View.VISIBLE && visibleCount == 1
        val targetTabId = tabIdOf(targetView)
        val shouldAnimate = animate && !alreadyVisible && outgoing != null &&
            areMotionAnimationsEnabled() && targetView.isAttachedToWindow

        val isAccount = targetView === binding.tabSettings.root
        isAccountTabVisible.value = isAccount
        val mirrorMgr = TftWifiMirrorManager.getInstance(this)
        mirrorMgr.setDebugPreviewVisible(isAccount || fullscreenTftDialog?.isShowing == true)
        if (isAccount) {
            if (!alreadyVisible && resetAccountScrollToTop) {
                binding.tabSettings.root.scrollTo(0, 0)
            }
            if (lastRenderedLogText == null) {
                renderDebugLogsUi(DebugLogRepository.entries.value, forceRender = true)
            }
        } else if (fullscreenTftDialog?.isShowing != true) {
            if (mirrorMgr.isLocalPreviewActiveFlow.value) {
                mirrorMgr.stopLocalDebugPreview()
            }
        }

        val deferFuelListRefresh = shouldAnimate &&
            targetView === binding.tabFuel.root &&
            fuelListThemeDirty &&
            ::fuelLogManager.isInitialized
        if (!deferFuelListRefresh &&
            targetView === binding.tabFuel.root &&
            fuelListThemeDirty &&
            ::fuelLogManager.isInitialized
        ) {
            fuelListThemeDirty = false
            updateFuelList(fuelLogManager.entries.value)
        }

        if (!alreadyVisible) {
            for (tab in allTabs) {
                tab.animate().cancel()
                if (tab !== targetView && tab !== outgoing) {
                    tab.visibility = View.GONE
                    tab.alpha = 1f
                    tab.translationX = 0f
                }
            }
            if (targetView !== binding.tabFuel.root) {
                binding.tabFuel.layoutFuelList.animate().cancel()
                binding.tabFuel.layoutFuelList.alpha = 1f
            } else if (deferFuelListRefresh && lastFuelListSignature == null && binding.tabFuel.layoutFuelList.childCount > 0) {
                binding.tabFuel.layoutFuelList.removeAllViews()
            }
            val animOutgoing = if (shouldAnimate) outgoing else null
            if (animOutgoing != null) {
                val forward = tabIndexOf(targetView) >= tabIndexOf(animOutgoing)
                val slidePx = dpToPx(22).toFloat()
                val outTabId = tabIdOf(animOutgoing)
                animOutgoing.animate()
                    .alpha(0f)
                    .translationX(if (forward) -slidePx * 0.65f else slidePx * 0.65f)
                    .setDuration(130L)
                    .setInterpolator(sharedEmphasizedAccelerate)
                    .withEndAction {
                        if (currentActiveTabId != outTabId) {
                            animOutgoing.visibility = View.GONE
                        }
                        animOutgoing.alpha = 1f
                        animOutgoing.translationX = 0f
                    }
                    .start()

                targetView.bringToFront()
                if (targetView.visibility != View.VISIBLE) {
                    targetView.alpha = 0f
                    targetView.translationX = if (forward) slidePx else -slidePx
                    targetView.visibility = View.VISIBLE
                }
                targetView.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .setDuration(230L)
                    .setInterpolator(sharedEmphasizedDecelerate)
                    .withEndAction {
                        if (currentActiveTabId == targetTabId) {
                            targetView.alpha = 1f
                            targetView.translationX = 0f
                            if (deferFuelListRefresh && fuelListThemeDirty && ::fuelLogManager.isInitialized) {
                                val wasEmpty = binding.tabFuel.layoutFuelList.childCount == 0
                                fuelListThemeDirty = false
                                updateFuelList(fuelLogManager.entries.value)
                                if (wasEmpty && binding.tabFuel.layoutFuelList.childCount > 0 && areMotionAnimationsEnabled()) {
                                    binding.tabFuel.layoutFuelList.animate().cancel()
                                    binding.tabFuel.layoutFuelList.alpha = 0f
                                    binding.tabFuel.layoutFuelList.animate()
                                        .alpha(1f)
                                        .setDuration(140L)
                                        .setInterpolator(sharedEmphasizedDecelerate)
                                        .start()
                                }
                            }
                        }
                    }
                    .start()
            } else {
                for (tab in allTabs) {
                    tab.alpha = 1f
                    tab.translationX = 0f
                    tab.visibility = if (tab === targetView) View.VISIBLE else View.GONE
                }
            }
        }
        updateDockAndHeaderForTab(targetView, animate = shouldAnimate)
        if (::bleManager.isInitialized && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            syncStatusDotPulses()
        }
        return true
    }

    private fun registerPressScale(view: View, pressedScale: Float = 0.95f) {
        pressScaleViews.add(view)
        attachPressScale(view, pressedScale)
    }

    private fun flushPendingDockIcon() {
        val pending = pendingDockIconFinalize ?: return
        mainUiHandler.removeCallbacks(pending)
        pendingDockIconFinalize = null
        if (::binding.isInitialized && lastDockIconRes != 0 && !isFinishing && !isDestroyed) {
            binding.btnDockAction.setIconResource(lastDockIconRes)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupDockActionMorph() {
        val radiusPressed = dpToPx(12)
        val radiusDefault = dpToPx(20)
        binding.btnDockAction.setOnTouchListener { view, event ->
            val btn = view as? MaterialButton ?: return@setOnTouchListener false
            val targetRadius: Int? = when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> if (btn.isEnabled) radiusPressed else null
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> radiusDefault
                else -> null
            }
            if (targetRadius != null) {
                val isPress = event.actionMasked == MotionEvent.ACTION_DOWN
                btn.animate().cancel()
                if (btn.cornerRadius != targetRadius) {
                    btn.cornerRadius = targetRadius
                }
                if (areMotionAnimationsEnabled()) {
                    btn.animate()
                        .scaleX(if (isPress) 0.91f else 1f)
                        .scaleY(if (isPress) 0.91f else 1f)
                        .setDuration(if (isPress) 90L else 200L)
                        .setInterpolator(if (isPress) sharedEmphasizedAccelerate else sharedOvershootPop)
                        .start()
                } else {
                    btn.scaleX = 1f
                    btn.scaleY = 1f
                }
            }
            false
        }

        // Top bar & Cockpit tab primary actions
        registerPressScale(binding.btnTopSos, pressedScale = 0.93f)
        registerPressScale(binding.tabCockpit.layoutSearchBar, pressedScale = 0.975f)
        registerPressScale(binding.tabCockpit.cardQuickHome, pressedScale = 0.92f)
        registerPressScale(binding.tabCockpit.cardQuickWork, pressedScale = 0.92f)
        registerPressScale(binding.tabCockpit.cardQuickFuel, pressedScale = 0.92f)
        registerPressScale(binding.tabCockpit.cardQuickSos, pressedScale = 0.92f)
        registerPressScale(binding.tabCockpit.btnRecalibrateCluster, pressedScale = 0.95f)
        registerPressScale(binding.tabCockpit.btnScan, pressedScale = 0.95f)
        registerPressScale(binding.tabCockpit.btnModeBluetoothMap, pressedScale = 0.95f)
        registerPressScale(binding.tabCockpit.btnToggleTftHudMirror, pressedScale = 0.95f)
        registerPressScale(binding.tabCockpit.btnCastLiveScreen, pressedScale = 0.95f)
        registerPressScale(binding.tabCockpit.btnConfigureTftWifi, pressedScale = 0.94f)
        registerPressScale(binding.tabCockpit.cardActiveTftNavigation, pressedScale = 0.98f)
        registerPressScale(binding.tabCockpit.btnActiveNavReroute, pressedScale = 0.94f)
        registerPressScale(binding.tabCockpit.btnActiveNavStop, pressedScale = 0.94f)
        registerPressScale(binding.tabCockpit.btnEnableNotificationAccess, pressedScale = 0.95f)
        registerPressScale(binding.tabCockpit.btnEmergencyHospitals, pressedScale = 0.95f)
        registerPressScale(binding.tabCockpit.btnEmergencyAmbulance, pressedScale = 0.95f)

        // Fuel tab primary actions
        registerPressScale(binding.tabFuel.btnFuelAction, pressedScale = 0.94f)
        registerPressScale(binding.tabFuel.btnAddFuel, pressedScale = 0.96f)
        registerPressScale(binding.tabFuel.btnFindPumps, pressedScale = 0.95f)
        registerPressScale(binding.tabFuel.btnPennyWisePickFolder, pressedScale = 0.95f)
        registerPressScale(binding.tabFuel.btnPennyWiseSyncNow, pressedScale = 0.95f)
        registerPressScale(binding.tabFuel.btnPennyWisePullFile, pressedScale = 0.95f)
        registerPressScale(binding.tabFuel.btnPennyWiseDiag, pressedScale = 0.95f)

        // Care & Service tab primary actions
        registerPressScale(binding.tabSupport.cardServiceHistory, pressedScale = 0.98f)
        registerPressScale(binding.tabSupport.btnMarkChainLubed, pressedScale = 0.95f)
        registerPressScale(binding.tabSupport.btnMarkServiced, pressedScale = 0.95f)
        registerPressScale(binding.tabSupport.btnSetServiceTarget, pressedScale = 0.95f)
        registerPressScale(binding.tabSupport.cardBikeIssues, pressedScale = 0.98f)
        registerPressScale(binding.tabSupport.btnSupportIssue, pressedScale = 0.95f)

        // Garage & Setup tab primary actions
        registerPressScale(binding.tabSettings.cardProfile, pressedScale = 0.98f)
        registerPressScale(binding.tabSettings.cardMyBike, pressedScale = 0.98f)
        registerPressScale(binding.tabSettings.btnSetupBikeModel, pressedScale = 0.95f)
        registerPressScale(binding.tabSettings.btnEditBikeInfo, pressedScale = 0.95f)
        registerPressScale(binding.tabSettings.btnEditOdo, pressedScale = 0.95f)
        registerPressScale(binding.tabSettings.btnModeDark, pressedScale = 0.95f)
        registerPressScale(binding.tabSettings.btnModeLight, pressedScale = 0.95f)
        registerPressScale(binding.tabSettings.btnNavChooseGmaps, pressedScale = 0.95f)
        registerPressScale(binding.tabSettings.btnNavChooseWaze, pressedScale = 0.95f)
        registerPressScale(binding.tabSettings.labsTftDebug.btnRunSelfTests, pressedScale = 0.95f)
        registerPressScale(binding.tabSettings.labsTftDebug.btnLabPennyWiseDiag, pressedScale = 0.95f)
    }

    private fun updateDockAndHeaderForTab(targetView: View, animate: Boolean = false) {
        val tabId = tabIdOf(targetView)
        val shouldPulse = animate && lastHeaderTabId != 0 && lastHeaderTabId != tabId && areMotionAnimationsEnabled()
        lastHeaderTabId = tabId

        val greeting: String
        val iconRes: Int
        val desc: String
        when (targetView) {
            binding.tabFuel.root -> {
                greeting = "FUEL & MILEAGE"
                iconRes = R.drawable.ic_add
                desc = "Log Refuel"
                binding.btnDockAction.setOnClickListener {
                    provideHapticFeedback()
                    showRefuelBottomSheet()
                }
            }
            binding.tabSupport.root -> {
                greeting = "CARE & SERVICE"
                iconRes = R.drawable.ic_checklist
                desc = "Bike Issues & Service Checklist"
                binding.btnDockAction.setOnClickListener {
                    provideHapticFeedback()
                    showBikeIssuesChecklistDialog()
                }
            }
            binding.tabSettings.root -> {
                greeting = "GARAGE & SETUP"
                iconRes = R.drawable.ic_health_shield
                desc = "Emergency SOS"
                binding.btnDockAction.setOnClickListener {
                    provideHapticFeedback()
                    showEmergencyQuickActionsSheet()
                }
            }
            else -> {
                greeting = "RIDE COCKPIT"
                iconRes = R.drawable.ic_search
                desc = "Search Destination & Route"
                binding.btnDockAction.setOnClickListener {
                    provideHapticFeedback()
                    showNavigationHubBottomSheet()
                }
            }
        }
        setTextIfChanged(binding.tvTopGreeting, greeting)
        val previousIconRes = lastDockIconRes
        if (previousIconRes != iconRes) {
            lastDockIconRes = iconRes
            pendingDockIconFinalize?.let { mainUiHandler.removeCallbacks(it) }
            pendingDockIconFinalize = null
            if (shouldPulse && previousIconRes != 0) {
                val oldDrawable = ContextCompat.getDrawable(this, previousIconRes)?.mutate()
                val newDrawable = ContextCompat.getDrawable(this, iconRes)?.mutate()
                if (oldDrawable != null && newDrawable != null) {
                    val transition = android.graphics.drawable.TransitionDrawable(
                        arrayOf(oldDrawable, newDrawable)
                    ).apply {
                        isCrossFadeEnabled = true
                    }
                    binding.btnDockAction.icon = transition
                    transition.startTransition(180)
                    val finalize = Runnable {
                        pendingDockIconFinalize = null
                        if (!isFinishing && !isDestroyed && lastDockIconRes == iconRes) {
                            binding.btnDockAction.setIconResource(iconRes)
                        }
                    }
                    pendingDockIconFinalize = finalize
                    mainUiHandler.postDelayed(finalize, 200L)
                } else {
                    binding.btnDockAction.setIconResource(iconRes)
                }
            } else {
                binding.btnDockAction.setIconResource(iconRes)
            }
        }
        binding.btnDockAction.contentDescription = desc
        if (shouldPulse) {
            binding.tvTopGreeting.animate().cancel()
            binding.tvTopGreeting.alpha = 0f
            binding.tvTopGreeting.translationY = 4f * resources.displayMetrics.density
            binding.tvTopGreeting.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(190L)
                .setInterpolator(sharedEmphasizedDecelerate)
                .start()

            binding.btnDockAction.animate().cancel()
            binding.btnDockAction.scaleX = 0.86f
            binding.btnDockAction.scaleY = 0.86f
            binding.btnDockAction.animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(230L)
                .setInterpolator(sharedOvershootPop)
                .start()
        }
    }

    private fun setupClusterRecalibrate() {
        binding.btnTopSos.setOnClickListener {
            provideHapticFeedback()
            showEmergencyQuickActionsSheet()
        }
        binding.tabCockpit.btnRecalibrateCluster.setOnClickListener {
            provideHapticFeedback()
            showClusterRecalibrateBottomSheet()
        }
        binding.tabCockpit.layoutProjectedRange.setOnClickListener {
            provideHapticFeedback()
            showClusterRecalibrateBottomSheet()
        }
        binding.tabCockpit.layoutHomeOdometer.setOnClickListener {
            provideHapticFeedback()
            showClusterRecalibrateBottomSheet()
        }
        binding.tabSettings.btnEditOdo.setOnClickListener {
            provideHapticFeedback()
            showClusterRecalibrateBottomSheet()
        }
    }

    private fun recordSyncTime() {
        appSettings.lastSyncedTimestampMs = System.currentTimeMillis()
        updateSyncTimeDisplay()
    }

    private fun updateSyncTimeDisplay() {
        val syncMs = appSettings.lastSyncedTimestampMs
        if (syncMs <= 0L) {
            setTextIfChanged(binding.tabCockpit.tvSyncTimeSubtext, "Not synced yet • Tap Recalibrate")
            return
        }
        val elapsedMinutes = ((System.currentTimeMillis() - syncMs) / (60 * 1000)).coerceAtLeast(0)
        val text = when {
            elapsedMinutes < 1 -> "Synced just now"
            elapsedMinutes < 60 -> "Synced ${elapsedMinutes}m ago"
            else -> {
                val locale = Locale.getDefault()
                val timeZone = java.util.TimeZone.getDefault()
                val sdf = cachedSyncTimeFormat?.takeIf {
                    cachedSyncTimeLocale == locale && cachedSyncTimeZoneId == timeZone.id
                } ?: SimpleDateFormat("hh:mm a", locale).also {
                    it.timeZone = timeZone
                    cachedSyncTimeFormat = it
                    cachedSyncTimeLocale = locale
                    cachedSyncTimeZoneId = timeZone.id
                }
                "Synced at ${sdf.format(Date(syncMs))}"
            }
        }
        setTextIfChanged(binding.tabCockpit.tvSyncTimeSubtext, text)
    }

    private fun updateHeroRangeDisplay() {
        val dteKm = appSettings.projectedDteKm
        val fuelPercent = appSettings.fuelLevelPercent
        val fuelLiters = appSettings.fuelLevelLiters
        val model = appSettings.getActiveBikeProfile()
        val tankMax = model.tankCapacityLiters
        val reserveMax = model.reserveCapacityLiters

        if (dteKm <= 0 && fuelPercent <= 0) {
            setTextIfChanged(binding.tabCockpit.tvProjectedRange, "--")
            setTextIfChanged(binding.tabCockpit.tvDteSubtext, "Tap to sync")
            setTextIfChanged(binding.tabCockpit.tvFuelLevelText, "0% Tank Level • 0.0L / ${formatDecimal(tankMax)}L")
            binding.tabCockpit.progressFuelLevel.setProgressCompat(0, areMotionAnimationsEnabled())
        } else {
            setTextIfChanged(binding.tabCockpit.tvProjectedRange, if (dteKm > 0) dteKm.toString() else "--")
            setTextIfChanged(binding.tabCockpit.tvDteSubtext, "~${formatDecimal(fuelLiters.toDouble())}L in tank")
            setTextIfChanged(binding.tabCockpit.tvFuelLevelText, "${fuelPercent}% Tank Level • ${formatDecimal(fuelLiters.toDouble())}L / ${formatDecimal(tankMax)}L")
            binding.tabCockpit.progressFuelLevel.setProgressCompat(fuelPercent, areMotionAnimationsEnabled())
        }

        // Unified Odometer & Mileage metrics across Home and Account tabs
        val totalOdo = maintenanceManager.status.value.totalOdometerKm
        val formattedOdo = formatDecimal(totalOdo)
        setTextIfChanged(binding.tabCockpit.tvHomeOdometer, formattedOdo)
        setTextIfChanged(binding.tabSettings.tvAccountOdometer, "$formattedOdo km")

        val fuelStats = fuelLogManager.stats.value
        val homeMileageText = if (fuelStats.averageKmpl > 0.0) {
            val prefix = if (fuelStats.isEstimatedMileage) "~" else ""
            val suffix = if (fuelStats.isEstimatedMileage) "km/l est." else "km/l avg"
            "$prefix${formatDecimal(fuelStats.averageKmpl)} $suffix"
        } else {
            "-- km/l"
        }
        setTextIfChanged(binding.tabCockpit.tvHomeMileage, homeMileageText)

        setTextIfChanged(binding.tabFuel.tvTankSpecs, "${formatDecimal(tankMax)}L Tank Capacity • ${formatDecimal(reserveMax)}L Res")
        setTextIfChanged(binding.tabCockpit.tvTankReserveNote, "Reserve triggers below ${formatDecimal(reserveMax)}L")
        updateSyncTimeDisplay()
    }

    private fun updateBikeInfoDisplay() {
        val model = appSettings.getActiveBikeProfile()
        val country = appSettings.getActiveCountryProfile()
        val localizedName = VehicleCatalog.getLocalizedBikeName(model, country)

        binding.tabSettings.tvBikeName.text = localizedName
        val reg = if (appSettings.bikeRegNumber.isNotBlank()) appSettings.bikeRegNumber else "Add Number Plate"
        binding.tabSettings.tvBikeReg.text = "$reg • ${country.labelTag} ${country.name}"
        binding.tabSettings.tvProfileName.text = appSettings.riderName.ifBlank { "Rider Profile" }
        binding.tabFuel.tvTankSpecs.text = "${formatDecimal(model.tankCapacityLiters)}L Tank Capacity • ${formatDecimal(model.reserveCapacityLiters)}L Res"
    }

    private fun updateDocumentsSummary() {
        val rc = appSettings.docRcNumber.ifBlank { "No RC" }
        val ins = appSettings.docInsuranceExpiry.ifBlank { "No Ins" }
        val puc = appSettings.docPucExpiry.ifBlank { "No PUC" }
        val hasRc = appSettings.docRcPath.isNotBlank() && File(appSettings.docRcPath).exists()
        val hasIns = appSettings.docInsurancePath.isNotBlank() && File(appSettings.docInsurancePath).exists()
        val hasPuc = appSettings.docPucPath.isNotBlank() && File(appSettings.docPucPath).exists()
        val uploadedCount = listOf(hasRc, hasIns, hasPuc).count { it }

        binding.tabSettings.tvDocumentsSubtext.text = if (appSettings.docRcNumber.isNotBlank() || uploadedCount > 0) {
            "RC ($rc) • Ins ($ins) • PUC ($puc)"
        } else {
            "Upload RC, Insurance & PUC certificates"
        }
        val insStatus = GloveboxExpiryEvaluator.evaluate(hasIns, appSettings.docInsuranceExpiry)
        val pucStatus = GloveboxExpiryEvaluator.evaluate(hasPuc, appSettings.docPucExpiry)
        binding.tabSettings.tvDocumentsBadge.text = when {
            insStatus == GloveboxDocumentStatus.EXPIRED || pucStatus == GloveboxDocumentStatus.EXPIRED ->
                "$uploadedCount • EXPIRED"
            insStatus == GloveboxDocumentStatus.EXPIRING_SOON || pucStatus == GloveboxDocumentStatus.EXPIRING_SOON ->
                "$uploadedCount • EXPIRING"
            uploadedCount > 0 -> "$uploadedCount Uploaded"
            else -> "0 Uploaded"
        }
    }

    private fun updateBikeInvestmentDisplay(precomputedServiceSpent: Double? = null) {
        val currency = appSettings.currentCurrencySymbol
        val fuelSpent = fuelLogManager.stats.value.totalSpentInr
        val serviceSpent = precomputedServiceSpent ?: maintenanceManager.getTotalServiceCost()
        val totalSpent = fuelSpent + serviceSpent
        val entries = fuelLogManager.entries.value

        binding.tabFuel.tvTotalInvestment.text = "%s%.0f".format(currency, totalSpent)
        binding.tabFuel.tvInvestmentSubtext.text = "%s%.0f Fuel • %s%.0f Service".format(currency, fuelSpent, currency, serviceSpent)
        binding.tabFuel.tvFuelEntriesCount.text = "${entries.size} refill(s) logged"

        val fuelRatio = if (totalSpent > 0.0) ((fuelSpent / totalSpent) * 100).toInt().coerceIn(0, 100) else 0
        binding.tabFuel.progressFuelInvestment.setProgressCompat(fuelRatio, areMotionAnimationsEnabled())
        binding.tabFuel.tvFuelRatioCaption.text = if (totalSpent > 0.0) {
            "Fuel refills account for $fuelRatio% of total bike expenses"
        } else {
            "Expense distribution across fuel refills and maintenance"
        }
    }

    private fun updateServiceHistorySummary() {
        val records = maintenanceManager.getServiceHistory()
        val totalServiceSpent = records.sumOf { it.getNumericCost() }
        val currency = appSettings.currentCurrencySymbol
        val maint = maintenanceManager.status.value
        val serviceInterval = if (maint.nextServiceTargetOdoKm <= 750.0) 500.0 else MaintenanceManager.SERVICE_INTERVAL_KM

        binding.tabSupport.tvSupportTotalInvested.text = String.format(Locale.US, "%s%.0f", currency, totalServiceSpent)
        binding.tabSupport.tvSupportServiceRecordsCount.text = String.format(Locale.US, "%d service(s) logged", records.size)

        if (maint.isServiceOverdue) {
            binding.tabSupport.tvSupportServiceRemaining.text = "OVERDUE"
            binding.tabSupport.tvSupportServiceRemainingUnit.visibility = View.GONE
            binding.tabSupport.tvSupportServiceRemaining.setTextColor(ContextCompat.getColor(this, R.color.status_disconnected))
            binding.tabSupport.tvServiceHistorySummary.text = String.format(
                Locale.US,
                "Target %.0f km overdue by %.0f km",
                maint.nextServiceTargetOdoKm,
                maint.serviceOverdueKm
            )
            binding.tabSupport.progressSupportService.setProgressCompat(100, areMotionAnimationsEnabled())
            binding.tabSupport.tvSupportHealthNote.text = "Schedule periodic service to maintain engine longevity"
        } else {
            binding.tabSupport.tvSupportServiceRemaining.text = String.format(Locale.US, "%.0f", maint.serviceRemainingKm.coerceAtLeast(0.0))
            binding.tabSupport.tvSupportServiceRemainingUnit.visibility = View.VISIBLE
            binding.tabSupport.tvSupportServiceRemaining.setTextColor(currentTheme.accentColor)

            val serviceElapsed = (serviceInterval - maint.serviceRemainingKm.coerceIn(0.0, serviceInterval))
            val serviceProgress = ((serviceElapsed / serviceInterval) * 100).toInt().coerceIn(0, 100)
            binding.tabSupport.progressSupportService.setProgressCompat(serviceProgress, areMotionAnimationsEnabled())
            binding.tabSupport.tvServiceHistorySummary.text = "Periodic Service • $serviceProgress% of cycle elapsed"
            binding.tabSupport.tvSupportHealthNote.text = String.format(Locale.US, "Next routine service due in %.0f km", maint.serviceRemainingKm.coerceAtLeast(0.0))
        }
        binding.tabSupport.tvSupportChainRemaining.text = String.format(Locale.US, "Chain Lube: %.0f km left", maint.chainLubeRemainingKm.coerceAtLeast(0.0))
        binding.tabSupport.tvSupportServiceStatusPill.text = String.format(Locale.US, "%,.0f km Cycle", serviceInterval)

        updateBikeInvestmentDisplay(totalServiceSpent)
    }

    @SuppressLint("InflateParams")
    private fun showClusterRecalibrateBottomSheet() {
        val dialog = BottomSheetDialog(this, R.style.ObsidianBottomSheetDialog)
        @Suppress("DEPRECATION")
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val sheetView = layoutInflater.inflate(R.layout.bottom_sheet_recalibrate_cluster, null)
        dialog.setContentView(sheetView)

        val model = appSettings.getActiveBikeProfile()
        val tankMax = model.tankCapacityLiters.toFloat().coerceAtLeast(1.0f)
        val reserveL = model.reserveCapacityLiters.toFloat().coerceIn(0.5f, tankMax)
        val quarterL = (tankMax * 0.25f)
        val halfL = (tankMax * 0.50f)
        val threeQuarterL = (tankMax * 0.75f)
        val estMileage = fuelLogManager.stats.value.averageKmpl.takeIf { it > 0.0 } ?: 35.0

        val etDte = sheetView.findViewById<EditText>(R.id.etRecalibrateDte)
        val etOdo = sheetView.findViewById<EditText>(R.id.etRecalibrateOdo)
        val etFuel = sheetView.findViewById<EditText>(R.id.etRecalibrateFuelLiters)
        val tvFuelSub = sheetView.findViewById<TextView>(R.id.tvRecalibrateFuelSubtitle)
        listOfNotNull(etDte, etOdo, etFuel).forEach { applyThemeToEditText(it) }
        val chipReserve = sheetView.findViewById<MaterialButton>(R.id.chipPresetReserve)
        val chipQuarter = sheetView.findViewById<MaterialButton>(R.id.chipPresetQuarter)
        val chipHalf = sheetView.findViewById<MaterialButton>(R.id.chipPresetHalf)
        val chipThreeQuarter = sheetView.findViewById<MaterialButton>(R.id.chipPresetThreeQuarter)
        val chipFull = sheetView.findViewById<MaterialButton>(R.id.chipPresetFull)
        val btnSave = sheetView.findViewById<MaterialButton>(R.id.btnSaveRecalibration)

        tvFuelSub?.text = "Quick select from cluster fuel bars or enter liters (Total ${formatDecimal(tankMax.toDouble())}L)"
        chipReserve?.text = "Res\n${formatDecimal(reserveL.toDouble())}L"
        chipQuarter?.text = "1/4\n${formatDecimal(quarterL.toDouble())}L"
        chipHalf?.text = "1/2\n${formatDecimal(halfL.toDouble())}L"
        chipThreeQuarter?.text = "3/4\n${formatDecimal(threeQuarterL.toDouble())}L"
        chipFull?.text = "Full\n${formatDecimal(tankMax.toDouble())}L"

        val currentOdo = maintenanceManager.status.value.totalOdometerKm
        val currentDte = appSettings.projectedDteKm
        if (currentDte > 0) {
            etDte?.setText(currentDte.toString())
        } else {
            etDte?.setText("")
        }
        etOdo?.setText(formatDecimal(currentOdo))
        etFuel?.setText(formatDecimal(appSettings.fuelLevelLiters.toDouble()))

        btnSave?.backgroundTintList = ColorStateList.valueOf(currentTheme.primaryColor)
        btnSave?.setTextColor(currentTheme.onPrimaryColor)

        val updatePresetChips = { selectedLiters: Float ->
            val presets = listOf(
                chipReserve to reserveL,
                chipQuarter to quarterL,
                chipHalf to halfL,
                chipThreeQuarter to threeQuarterL,
                chipFull to tankMax
            )
            for ((chip, lit) in presets) {
                if (chip != null) {
                    val isSelected = Math.abs(selectedLiters - lit) < 0.15f
                    if (isSelected) {
                        chip.backgroundTintList = ColorStateList.valueOf(currentTheme.subtleColor)
                        chip.strokeColor = ColorStateList.valueOf(currentTheme.accentColor)
                        chip.setTextColor(currentTheme.accentColor)
                    } else {
                        chip.backgroundTintList = ColorStateList.valueOf(currentTheme.cardColor)
                        chip.strokeColor = ColorStateList.valueOf(currentTheme.cardBorderColor)
                        chip.setTextColor(currentTheme.textSecondaryColor)
                    }
                }
            }
        }

        updatePresetChips(appSettings.fuelLevelLiters)

        val autoFillDteIfEmpty = { litersSelected: Float ->
            val current = etDte?.text?.toString()?.trim().orEmpty()
            if (current.isEmpty() || current == "0") {
                etDte?.setText((litersSelected * estMileage).roundToInt().toString())
            }
        }

        chipReserve?.setOnClickListener {
            provideHapticFeedback()
            etFuel?.setText(formatDecimal(reserveL.toDouble()))
            autoFillDteIfEmpty(reserveL)
            updatePresetChips(reserveL)
        }
        chipQuarter?.setOnClickListener {
            provideHapticFeedback()
            etFuel?.setText(formatDecimal(quarterL.toDouble()))
            autoFillDteIfEmpty(quarterL)
            updatePresetChips(quarterL)
        }
        chipHalf?.setOnClickListener {
            provideHapticFeedback()
            etFuel?.setText(formatDecimal(halfL.toDouble()))
            autoFillDteIfEmpty(halfL)
            updatePresetChips(halfL)
        }
        chipThreeQuarter?.setOnClickListener {
            provideHapticFeedback()
            etFuel?.setText(formatDecimal(threeQuarterL.toDouble()))
            autoFillDteIfEmpty(threeQuarterL)
            updatePresetChips(threeQuarterL)
        }
        chipFull?.setOnClickListener {
            provideHapticFeedback()
            etFuel?.setText(formatDecimal(tankMax.toDouble()))
            autoFillDteIfEmpty(tankMax)
            updatePresetChips(tankMax)
        }

        btnSave?.setOnClickListener {
            provideHapticFeedback()
            val enteredDte = (etDte?.text?.toString()?.trim()?.toIntOrNull() ?: appSettings.projectedDteKm).coerceAtLeast(0)
            val enteredOdo = (parseDecimal(etOdo?.text)?.takeIf { it.isFinite() } ?: currentOdo).coerceAtLeast(0.0)
            val enteredLiters = (parseDecimal(etFuel?.text)?.toFloat()?.takeIf { it.isFinite() } ?: appSettings.fuelLevelLiters).coerceIn(0.0f, tankMax)
            val percent = ((enteredLiters / tankMax) * 100f).roundToInt().coerceIn(0, 100)

            appSettings.projectedDteKm = enteredDte
            appSettings.fuelLevelPercent = percent
            appSettings.fuelLevelLiters = enteredLiters
            maintenanceManager.setOdometer(enteredOdo)
            recordSyncTime()
            updateHeroRangeDisplay()
            if (currentActiveTabId == R.id.nav_fuel) {
                updateFuelList(fuelLogManager.entries.value)
            } else {
                fuelListThemeDirty = true
            }

            dialog.dismiss()
            showFeedback("Cluster synced: $enteredDte km DTE • ${formatDecimal(enteredOdo)} km ODO")
        }

        dialog.show()
    }

    private fun setupListeners() {
        // BLE Scan / Disconnect Button
        binding.tabCockpit.btnScan.setOnClickListener {
            provideHapticFeedback()
            when (bleManager.connectionState.value) {
                is BleConnectionState.Connected -> {
                    bleManager.disconnect()
                    val mirrorStatus = TftWifiMirrorManager.getInstance(this).mirrorState.value.status
                    val mirrorActive = mirrorStatus != TftMirrorStatus.IDLE && mirrorStatus != TftMirrorStatus.ERROR
                    val navActive = TftNavigationMapEngine.getInstance(this).uiState.value.routeActive
                    if (!mirrorActive && !navActive) {
                        BikeBleForegroundService.stop(this)
                    }
                }
                is BleConnectionState.Scanning -> bleManager.stopScan()
                else -> checkAndStartScan(silent = false)
            }
        }

        // Ordered Cluster Map & Display Controls:
        // 1) Bluetooth Mapping, 2) TFT Mapping (Default), 3) Screen Mirroring (Last)
        binding.tabCockpit.btnConfigureTftWifi.setOnClickListener {
            provideHapticFeedback()
            showTftWifiConfigDialog()
        }
        binding.tabCockpit.btnModeBluetoothMap.setOnClickListener {
            provideHapticFeedback()
            onBluetoothMappingModeClicked()
        }
        binding.tabCockpit.btnToggleTftHudMirror.setOnClickListener {
            provideHapticFeedback()
            val wifiMgr = TftWifiMirrorManager.getInstance(this)
            val mirrorState = wifiMgr.mirrorState.value
            val isSessionActive = mirrorState.status != TftMirrorStatus.IDLE && mirrorState.status != TftMirrorStatus.ERROR
            appSettings.primaryNavMode = AppSettings.NAV_MODE_TFT_MAP
            appSettings.tftMirrorMode = AppSettings.TFT_MODE_LIVE_MAP
            refreshPrimaryModeButtons()
            if (isSessionActive && mirrorState.source != TftMirrorSource.LIVE_MAP) {
                requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                wifiMgr.switchHeadlessModeIfActive(AppSettings.TFT_MODE_LIVE_MAP)
                if (mirrorState.source == TftMirrorSource.LIVE_SCREEN_CAST) {
                    BikeBleForegroundService.dropMediaProjection(this, keepWifiMirror = true)
                    wifiMgr.startPreferredHeadlessMirroring()
                }
                showFeedback("Switched to Open TFT Map (Default • 800×480)")
            } else if (isSessionActive) {
                BikeBleForegroundService.stopTftMirror(this)
                showFeedback("Open TFT Map mirror stopped")
            } else {
                ensureWifiEnabled {
                    val missingWifi = getMissingTftWifiPermissions()
                    if (missingWifi.isNotEmpty()) {
                        pendingTftWifiAction = { startTftHudMirror() }
                        tftWifiPermissionLauncher.launch(missingWifi.toTypedArray())
                    } else {
                        startTftHudMirror()
                    }
                }
            }
        }
        binding.tabCockpit.btnCastLiveScreen.setOnClickListener {
            provideHapticFeedback()
            val activeLabel = TftNavigationMapEngine.getInstance(this).uiState.value
                .takeIf { it.routeActive && it.destinationLabel.isNotBlank() }
                ?.destinationLabel
            onScreenMirroringClicked(destinationQuery = activeLabel)
        }

        // Notification Access & Maps TBT Troubleshooting
        binding.tabCockpit.btnEnableNotificationAccess.setOnClickListener {
            provideHapticFeedback()
            openNotificationListenerSettings()
        }
        binding.tabSettings.rowNotificationAccess.setOnClickListener {
            provideHapticFeedback()
            if (isNotificationAccessGranted()) {
                showMapsTbtTroubleshooterDialog()
            } else {
                openNotificationListenerSettings()
            }
        }
        binding.tabSettings.tvMapsTbtFixLink.setOnClickListener {
            provideHapticFeedback()
            showMapsTbtTroubleshooterDialog()
        }
        binding.tabSettings.rowBatteryOptimization.setOnClickListener {
            provideHapticFeedback()
            requestIgnoreBatteryOptimization()
        }

        // Active TFT Live Navigation Dashboard Card
        binding.tabCockpit.cardActiveTftNavigation.setOnClickListener {
            provideHapticFeedback()
            showNavigationHubBottomSheet()
        }
        binding.tabCockpit.btnActiveNavReroute.setOnClickListener {
            provideHapticFeedback()
            TftNavigationMapEngine.getInstance(this).triggerManualReroute()
            showFeedback("Recalculating route...")
        }
        binding.tabCockpit.btnActiveNavStop.setOnClickListener {
            provideHapticFeedback()
            TftNavigationMapEngine.getInstance(this).clearActiveRoute()
            showFeedback("NS4Z Live Map route cleared")
        }

        // Search Bar click -> Built-in Lock-Proof TFT Route OR Google Maps
        binding.tabCockpit.layoutSearchBar.setOnClickListener {
            provideHapticFeedback()
            showNavigationHubBottomSheet()
        }

        // Expressive Shortcut Tiles (Refuel + SOS Pin; Home & Work wired below)
        binding.tabCockpit.cardQuickFuel.setOnClickListener {
            provideHapticFeedback()
            showRefuelBottomSheet()
        }
        binding.tabCockpit.cardQuickSos.setOnClickListener {
            provideHapticFeedback()
            showEmergencyQuickActionsSheet()
        }
        setupDockActionMorph()
        updateDockAndHeaderForTab(binding.tabCockpit.root)

        // Quick Nearby Fuel on Fuel Tab
        binding.tabFuel.btnFindPumps.setOnClickListener {
            launchNearbyFuelPumps()
        }

        // Turn simulation test bench (Continuous ~800ms stream to motorcycle cluster)
        binding.tabSettings.btnTestLeft.setOnClickListener {
            provideHapticFeedback()
            if (bleManager.isSimulationRunning.value && bleManager.currentActiveManeuver.value == Maneuver.TURN_LEFT) {
                bleManager.stopSimulation()
                showFeedback("Turn simulation stopped")
            } else {
                bleManager.startSimulation(Maneuver.TURN_LEFT, 250, "Left onto MG Road")
                updateNavDisplay(Maneuver.TURN_LEFT, "250 m", "Left onto MG Road", "14 min ETA")
                showFeedback("Simulating Left Turn on Cluster (~800ms stream)")
            }
        }
        binding.tabSettings.btnTestStraight.setOnClickListener {
            provideHapticFeedback()
            if (bleManager.isSimulationRunning.value && bleManager.currentActiveManeuver.value == Maneuver.STRAIGHT) {
                bleManager.stopSimulation()
                showFeedback("Turn simulation stopped")
            } else {
                bleManager.startSimulation(Maneuver.STRAIGHT, 750, "Western Express Highway")
                updateNavDisplay(Maneuver.STRAIGHT, "750 m", "Western Express Highway", "11 min ETA")
                showFeedback("Simulating Straight on Cluster (~800ms stream)")
            }
        }
        binding.tabSettings.btnTestRight.setOnClickListener {
            provideHapticFeedback()
            if (bleManager.isSimulationRunning.value && bleManager.currentActiveManeuver.value == Maneuver.TURN_RIGHT) {
                bleManager.stopSimulation()
                showFeedback("Turn simulation stopped")
            } else {
                bleManager.startSimulation(Maneuver.TURN_RIGHT, 150, "Right onto Link Road")
                updateNavDisplay(Maneuver.TURN_RIGHT, "150 m", "Right onto Link Road", "8 min ETA")
                showFeedback("Simulating Right Turn on Cluster (~800ms stream)")
            }
        }
        binding.tabSettings.btnTestRoundabout.setOnClickListener {
            provideHapticFeedback()
            if (bleManager.isSimulationRunning.value && (bleManager.currentActiveManeuver.value == Maneuver.ROUNDABOUT_LEFT || bleManager.currentActiveManeuver.value == Maneuver.ROUNDABOUT_RIGHT)) {
                if (roundaboutTestState == 1) {
                    roundaboutTestState = 2
                    bleManager.startSimulation(Maneuver.ROUNDABOUT_LEFT, 200, "Exit 2 • Ring Road", roundaboutExit = 2)
                    updateNavDisplay(Maneuver.ROUNDABOUT_LEFT, "200 m", "Exit 2 • Ring Road", "7 min ETA", roundaboutExit = 2)
                    binding.tabSettings.btnTestRoundabout.text = "↺  Testing Exit 2 (Tap to Stop)"
                    showFeedback("Simulating Roundabout Exit 2 (OTC byte 7 = 0x02)")
                } else {
                    roundaboutTestState = 0
                    bleManager.stopSimulation()
                    binding.tabSettings.btnTestRoundabout.text = "↺  Test Roundabout (Safe / Exit 2)"
                    showFeedback("Roundabout simulation stopped")
                }
            } else {
                roundaboutTestState = 1
                bleManager.startSimulation(Maneuver.ROUNDABOUT_LEFT, 200, "Roundabout • Ring Road", roundaboutExit = 0)
                updateNavDisplay(Maneuver.ROUNDABOUT_LEFT, "200 m", "Roundabout • Ring Road", "7 min ETA")
                binding.tabSettings.btnTestRoundabout.text = "↺  Testing Safe Exit 0 (Tap for Exit 2)"
                showFeedback("Simulating Safe Roundabout (Exit 0: No exit number misdirection)")
            }
        }
        binding.tabSettings.btnStopSimulation.setOnClickListener {
            provideHapticFeedback()
            roundaboutTestState = 0
            binding.tabSettings.btnTestRoundabout.text = "↺  Test Roundabout (Safe / Exit 2)"
            bleManager.stopSimulation()
            bleManager.stopNavigation()
            binding.tabSettings.tvDistance.text = "-- m"
            binding.tabSettings.tvStreetName.text = "Navigation stopped"
            binding.tabSettings.tvManeuverIcon.text = "⏹"
            binding.tabSettings.tvEtaBadge.text = "Idle"
            showFeedback("Simulation Stopped & Cluster Cleared")
        }

        // Call & WhatsApp simulation
        binding.tabSettings.btnSimulateCall.setOnClickListener {
            provideHapticFeedback()
            if (callManager.callInfo.value.state == CallState.NO_CALL) {
                callManager.simulateIncomingCall("Dad (Mobile)", "+91 98765 43210")
                showFeedback("Simulating Incoming Call to Cluster (tap again to end)")
            } else {
                callManager.simulateEndCall()
                showFeedback("Call Ended / Idle")
            }
        }

        binding.tabSettings.btnSimulateWhatsApp.setOnClickListener {
            provideHapticFeedback()
            val sampleSender = "Rahul Sharma"
            bleManager.sendWhatsAppAlert(sampleSender, com.pulsarnav.app.protocol.AlertType.WHATSAPP)
            binding.tabSettings.tvWhatsAppAlertBanner.text = "WhatsApp Alert: $sampleSender (Showing 6s)"
            binding.tabSettings.tvWhatsAppAlertBanner.setTextColor(currentTheme.accentColor)
            showFeedback("WhatsApp alert sent to cluster (6s preview)")
        }

        binding.tabSettings.btnSimulateSms.setOnClickListener {
            provideHapticFeedback()
            val sampleSender = "Vikram (+91 98765)"
            bleManager.sendWhatsAppAlert(sampleSender, com.pulsarnav.app.protocol.AlertType.SMS)
            binding.tabSettings.tvWhatsAppAlertBanner.text = "SMS Alert: $sampleSender (Showing 6s)"
            binding.tabSettings.tvWhatsAppAlertBanner.setTextColor(currentTheme.accentColor)
            showFeedback("SMS alert (0410 type=1) sent to cluster (6s preview)")
        }

        binding.tabSettings.btnSimulateMissedCall.setOnClickListener {
            provideHapticFeedback()
            callManager.simulateMissedCall("Mom", "+91 98765 12345")
            showFeedback("Simulating Missed Call Alert on Cluster")
        }

        binding.tabSettings.btnSyncPhonebookCalls.setOnClickListener {
            provideHapticFeedback()
            if (bleManager.isLinkReady) {
                bleManager.syncPhonebookAndCalls()
                bleManager.dispatchPlaylistInfoOnBle()
                showFeedback("Syncing Favs, Call Log & Playlist to NS400Z TFT...")
            } else {
                showFeedback("Connect to your NS400Z TFT via Bluetooth first", isAlert = true)
            }
        }

        binding.tabSettings.btnGrantTelephonyPerms.setOnClickListener {
            provideHapticFeedback()
            requestTelephonyAndClusterPermissions()
        }

        // Edit Odometer
        binding.tabSettings.btnEditOdo.setOnClickListener {
            provideHapticFeedback()
            showClusterRecalibrateBottomSheet()
        }

        // Mark Chain Lubed
        binding.tabSupport.btnMarkChainLubed.setOnClickListener {
            provideHapticFeedback()
            maintenanceManager.markChainLubed()
            recordSyncTime()
            showFeedback("Chain marked cleaned & lubed (500 km reset)")
        }

        // Mark Serviced
        binding.tabSupport.btnMarkServiced.setOnClickListener {
            provideHapticFeedback()
            maintenanceManager.markServiceDone()
            recordSyncTime()
            val target = maintenanceManager.status.value.nextServiceTargetOdoKm
            showFeedback("Service recorded. Next service target: %.0f km".format(target))
        }

        // Add Refuel Entry
        binding.tabFuel.btnAddFuel.setOnClickListener {
            provideHapticFeedback()
            showRefuelBottomSheet()
        }
        binding.tabFuel.btnFuelAction.setOnClickListener {
            provideHapticFeedback()
            showRefuelBottomSheet()
        }
        binding.tabFuel.layoutFuelInvestment.setOnClickListener {
            provideHapticFeedback()
            showServiceHistoryDialog()
        }
        binding.tabFuel.layoutFuelMileage.setOnClickListener {
            provideHapticFeedback()
            showClusterRecalibrateBottomSheet()
        }


        // Emergency & Medical Assistance
        binding.tabCockpit.btnEmergencyHospitals.setOnClickListener {
            launchEmergencyHospitals()
        }
        binding.tabCockpit.btnEmergencyAmbulance.setOnClickListener {
            provideHapticFeedback()
            showEmergencyQuickActionsSheet()
        }
        binding.tabCockpit.layoutEmergencyRiderInfo.setOnClickListener {
            showEmergencyMedicalDialog()
        }
    }

    private fun launchGoogleMapsRide() {
        if (!isNotificationAccessGranted()) {
            showNotificationAccessDialog { proceedWithGoogleMapsLaunch() }
            return
        }
        proceedWithGoogleMapsLaunch()
    }

    private fun proceedWithGoogleMapsLaunch() {
        if (bleManager.isLinkReady) {
            BikeBleForegroundService.start(this)
        }
        if (appSettings.preferredNavApp == AppSettings.NAV_APP_WAZE) {
            try {
                val launchIntent = packageManager.getLaunchIntentForPackage("com.waze")?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                }
                if (launchIntent != null) {
                    startActivity(launchIntent)
                    return
                }
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("waze://?navigate=yes")).apply {
                    setPackage("com.waze")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
                return
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://waze.com/ul?navigate=yes")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                    return
                } catch (_: Exception) {}
            }
        }
        try {
            // Bring existing Google Maps navigation to front cleanly without resetting an active trip
            val launchIntent = packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            }
            if (launchIntent != null) {
                startActivity(launchIntent)
                return
            }
            val mapIntent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=maps")).apply {
                setPackage("com.google.android.apps.maps")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(mapIntent)
        } catch (e: Exception) {
            try {
                val travelMode = if (appSettings.isTwoWheelerMode) "two_wheeler" else "driving"
                startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com?travelmode=$travelMode")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            } catch (e2: Exception) {
                showFeedback("Could not open navigation app", isAlert = true)
            }
        }
    }

    private fun launchNearbyFuelPumps() {
        provideHapticFeedback()
        if (appSettings.preferredNavApp == AppSettings.NAV_APP_WAZE) {
            try {
                val uri = Uri.parse("waze://?q=gas+station&navigate=yes")
                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                    setPackage("com.waze")
                }
                startActivity(intent)
                return
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://waze.com/ul?q=gas+station&navigate=yes")))
                    return
                } catch (_: Exception) {}
            }
        }
        val mode = if (appSettings.isTwoWheelerMode) "l" else "d"
        try {
            val uri = Uri.parse("google.navigation:q=petrol+pump&mode=$mode")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.google.android.apps.maps")
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=petrol+pump")))
            } catch (e2: Exception) {
                showFeedback("Could not locate nearby petrol pumps", isAlert = true)
            }
        }
    }

    private fun setupSupportAndAccountDialogs() {
        // Service History Dialog (Editable)
        binding.tabSupport.cardServiceHistory.setOnClickListener {
            provideHapticFeedback()
            showServiceHistoryDialog()
        }
        binding.tabSupport.tvServiceHistoryAction.setOnClickListener {
            provideHapticFeedback()
            showServiceHistoryDialog()
        }
        binding.tabSupport.layoutSupportSpent.setOnClickListener {
            provideHapticFeedback()
            showServiceHistoryDialog()
        }
        binding.tabSupport.layoutSupportNextService.setOnClickListener {
            provideHapticFeedback()
            showServiceHistoryDialog()
        }

        // Roadside Assistance Dialog (24x7)
        binding.tabSupport.rowRsa.setOnClickListener {
            provideHapticFeedback()
            showRsaDialog()
        }

        // Vehicle Manual & NS400Z Specs
        binding.tabSupport.rowManual.setOnClickListener {
            provideHapticFeedback()
            showManualDialog()
        }

        // Support Issue Button
        binding.tabSupport.btnSupportIssue.setOnClickListener {
            provideHapticFeedback()
            showSupportIssueDialog()
        }


        // Digital Glovebox Documents & Uploads
        binding.tabSettings.rowDocuments.setOnClickListener {
            provideHapticFeedback()
            showDocumentsDialog()
        }

        // Edit Motorcycle Info
        binding.tabSettings.cardMyBike.setOnClickListener {
            provideHapticFeedback()
            showEditBikeInfoDialog()
        }
        binding.tabSettings.btnEditBikeInfo.setOnClickListener {
            provideHapticFeedback()
            showEditBikeInfoDialog()
        }
        binding.tabSettings.btnSetupBikeModel.setOnClickListener {
            provideHapticFeedback()
            showVehicleSetupBottomSheet()
        }

        // Hardware warning chips in top bar
        binding.chipBtWarning.setOnClickListener {
            provideHapticFeedback()
            try {
                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            } catch (_: Exception) {
                showFeedback("Open Bluetooth Settings in Android", isAlert = true)
            }
        }
        binding.chipGpsWarning.setOnClickListener {
            provideHapticFeedback()
            try {
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            } catch (_: Exception) {
                showFeedback("Open Location Settings in Android", isAlert = true)
            }
        }
        binding.chipPermWarning.setOnClickListener {
            provideHapticFeedback()
            val missing = getMissingPermissions()
            if (missing.isNotEmpty()) {
                permissionLauncher.launch(missing.toTypedArray())
            } else {
                showFeedback("All required permissions are granted")
                updateHardwareReadinessUi()
            }
        }

        // Bike Issues Checklist Card
        binding.tabSupport.cardBikeIssues.setOnClickListener {
            provideHapticFeedback()
            showBikeIssuesChecklistDialog()
        }

        // Service Target / Milestone Schedule
        binding.tabSupport.btnSetServiceTarget.setOnClickListener {
            provideHapticFeedback()
            showServiceTargetDialog()
        }

        // Fuel Price Setting Card Row
        binding.tabFuel.rowFuelPriceSetting.setOnClickListener {
            provideHapticFeedback()
            showEditPetrolPriceDialog()
        }

        // PennyWise Fuel Sync Controls
        binding.tabFuel.btnPennyWisePickFolder.setOnClickListener {
            provideHapticFeedback()
            try {
                pennyWiseFolderPicker.launch(null)
            } catch (_: android.content.ActivityNotFoundException) {
                showFeedback("No folder picker available on this device", isAlert = true)
            }
        }
        binding.tabFuel.btnPennyWiseSyncNow.setOnClickListener {
            provideHapticFeedback()
            if (!pennyWiseSyncManager.hasFolderConfigured()) {
                try {
                    pennyWiseFolderPicker.launch(null)
                } catch (_: android.content.ActivityNotFoundException) {
                    showFeedback("No folder picker available on this device", isAlert = true)
                }
                return@setOnClickListener
            }
            val activityRef = java.lang.ref.WeakReference(this)
            pennyWiseSyncManager.syncNowAsync(force = true) { outcome ->
                val act = activityRef.get() ?: return@syncNowAsync
                act.runOnUiThread {
                    if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                    act.handlePennyWiseSyncOutcome(outcome, isManualFile = false)
                }
            }
        }
        binding.tabFuel.btnPennyWisePullFile.setOnClickListener {
            provideHapticFeedback()
            launchPennyWiseFilePicker()
        }
        binding.tabFuel.btnPennyWiseDiag.setOnClickListener {
            provideHapticFeedback()
            showPennyWiseDiagnosticsDialog()
        }
        binding.tabFuel.switchPennyWiseImportPast.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingPennyWiseToggle) return@setOnCheckedChangeListener
            provideHapticFeedback()
            if (isChecked && pennyWiseSyncManager.hasFolderConfigured()) {
                MaterialAlertDialogBuilder(this)
                    .setTitle("Import Past Fuel Entries?")
                    .setMessage("Historical PennyWise transactions will be added using your current odometer and petrol price. You can edit them individually afterward.")
                    .setPositiveButton("Import") { _, _ ->
                        pennyWiseSyncManager.setImportPastEntries(true)
                    }
                    .setNegativeButton("Cancel") { _, _ ->
                        isBindingPennyWiseToggle = true
                        try {
                            binding.tabFuel.switchPennyWiseImportPast.isChecked = false
                        } finally {
                            isBindingPennyWiseToggle = false
                        }
                    }
                    .setOnCancelListener {
                        isBindingPennyWiseToggle = true
                        try {
                            binding.tabFuel.switchPennyWiseImportPast.isChecked = false
                        } finally {
                            isBindingPennyWiseToggle = false
                        }
                    }
                    .show()
            } else {
                pennyWiseSyncManager.setImportPastEntries(isChecked)
            }
        }

        // Edit Rider Profile
        binding.tabSettings.cardProfile.setOnClickListener {
            provideHapticFeedback()
            showEditRiderProfileDialog()
        }

        // Data Vault & Phone Migration
        binding.tabSettings.rowVaultQr.setOnClickListener {
            provideHapticFeedback()
            showDataVaultBottomSheet(openQrDirectly = true)
        }
        binding.tabSettings.rowVaultBackup.setOnClickListener {
            provideHapticFeedback()
            showDataVaultBottomSheet(openQrDirectly = false)
        }

        // Navigation Provider Preference in Account Tab
        binding.tabSettings.btnNavChooseGmaps.setOnClickListener {
            provideHapticFeedback()
            appSettings.preferredNavApp = AppSettings.NAV_APP_GOOGLE_MAPS
            updateNavAppSelectionUi()
            updateQuickNavButtons()
            showFeedback("Default navigation app set to Google Maps")
        }
        binding.tabSettings.btnNavChooseWaze.setOnClickListener {
            provideHapticFeedback()
            appSettings.preferredNavApp = AppSettings.NAV_APP_WAZE
            updateNavAppSelectionUi()
            updateQuickNavButtons()
            showFeedback("Default navigation app set to Waze")
        }
        binding.tabSettings.rowNativeGmapsSdk.setOnClickListener {
            provideHapticFeedback()
            val sha1 = com.pulsarnav.app.navigation.GoogleNavAvailability.getSigningSha1(this)
            MaterialAlertDialogBuilder(this)
                .setTitle("Native Google Maps SDK")
                .setMessage(com.pulsarnav.app.navigation.GoogleNavAvailability.buildSetupMessage(this))
                .setPositiveButton("Copy SHA-1") { _, _ ->
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("NS4Z SHA-1", sha1))
                    showFeedback("SHA-1 copied to clipboard")
                }
                .setNegativeButton("Close", null)
                .show()
        }
    }

    private data class M3FormFieldSpec(
        val hint: String,
        val initialText: String,
        val inputType: Int = android.text.InputType.TYPE_CLASS_TEXT,
        val minLines: Int = 1
    )

    private data class M3FormSpinnerSpec(
        val label: String,
        val options: Array<String>,
        val selectedValue: String
    )

    private data class M3InfoActionSpec(
        val label: String,
        val isHighlighted: Boolean = false,
        val onClick: () -> Unit
    )

    private fun styleM3TextInputLayout(
        til: com.google.android.material.textfield.TextInputLayout?,
        et: EditText?
    ) {
        if (til == null) return
        val hintColorList = ColorStateList.valueOf(currentTheme.textSecondaryColor)
        val strokeColorList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
            intArrayOf(currentTheme.accentColor, currentTheme.cardBorderColor)
        )
        til.setBoxStrokeColorStateList(strokeColorList)
        til.defaultHintTextColor = hintColorList
        til.boxBackgroundColor = if (currentTheme.isLight) Color.WHITE else currentTheme.cardColor
        et?.setTextColor(currentTheme.textPrimaryColor)
    }

    @SuppressLint("InflateParams")
    private fun showM3FormBottomSheet(
        icon: String,
        title: String,
        subtitle: String,
        fields: List<M3FormFieldSpec>,
        primaryLabel: String = "Save",
        spinnerSpec: M3FormSpinnerSpec? = null,
        onSubmit: (values: List<String>, spinnerValue: String?) -> Boolean
    ) {
        val dialog = BottomSheetDialog(this, R.style.ObsidianBottomSheetDialog)
        @Suppress("DEPRECATION")
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val sheetView = layoutInflater.inflate(R.layout.bottom_sheet_m3_form, null)
        sheetView.backgroundTintList = ColorStateList.valueOf(currentTheme.backgroundColor)
        dialog.setContentView(sheetView)

        sheetView.findViewById<TextView>(R.id.tvM3FormIcon)?.apply {
            text = icon
            backgroundTintList = ColorStateList.valueOf(currentTheme.subtleColor)
            setTextColor(currentTheme.accentColor)
        }
        sheetView.findViewById<TextView>(R.id.tvM3FormTitle)?.apply {
            text = title
            setTextColor(currentTheme.textPrimaryColor)
        }
        sheetView.findViewById<TextView>(R.id.tvM3FormSubtitle)?.apply {
            text = subtitle
            setTextColor(currentTheme.textSecondaryColor)
        }

        var selectedSpinnerVal = spinnerSpec?.selectedValue
        if (spinnerSpec != null) {
            sheetView.findViewById<LinearLayout>(R.id.llM3FormSpinnerRow)?.visibility = View.VISIBLE
            sheetView.findViewById<TextView>(R.id.tvM3FormSpinnerLabel)?.apply {
                text = spinnerSpec.label
                setTextColor(currentTheme.textSecondaryColor)
            }
            sheetView.findViewById<Spinner>(R.id.spM3FormSelect)?.apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, spinnerSpec.options)
                val idx = spinnerSpec.options.indexOfFirst { it.equals(spinnerSpec.selectedValue, ignoreCase = true) }
                if (idx >= 0) setSelection(idx)
                onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                        selectedSpinnerVal = spinnerSpec.options[position]
                    }
                    override fun onNothingSelected(parent: AdapterView<*>?) {}
                }
            }
        }

        val container = sheetView.findViewById<LinearLayout>(R.id.llM3FormFields)
        val editTexts = ArrayList<com.google.android.material.textfield.TextInputEditText>(fields.size)
        val density = resources.displayMetrics.density
        fields.forEachIndexed { idx, spec ->
            val til = com.google.android.material.textfield.TextInputLayout(
                this,
                null,
                com.google.android.material.R.attr.textInputOutlinedStyle
            ).apply {
                hint = spec.hint
                val r = 14f * density
                setBoxCornerRadii(r, r, r, r)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx > 0) topMargin = (10 * density).toInt()
                }
            }
            val et = com.google.android.material.textfield.TextInputEditText(til.context).apply {
                setText(spec.initialText)
                inputType = if (spec.minLines > 1) {
                    spec.inputType or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                } else {
                    spec.inputType
                }
                if (spec.minLines > 1) minLines = spec.minLines
                textSize = 14f
            }
            styleM3TextInputLayout(til, et)
            til.addView(et)
            container?.addView(til)
            editTexts.add(et)
        }

        sheetView.findViewById<MaterialButton>(R.id.btnM3FormSave)?.apply {
            text = primaryLabel
            backgroundTintList = ColorStateList.valueOf(currentTheme.accentColor)
            setTextColor(Color.WHITE)
            setOnClickListener {
                val values = editTexts.map { it.text?.toString()?.trim().orEmpty() }
                if (onSubmit(values, selectedSpinnerVal)) {
                    provideHapticFeedback()
                    dialog.dismiss()
                }
            }
        }
        sheetView.findViewById<MaterialButton>(R.id.btnM3FormCancel)?.apply {
            setTextColor(currentTheme.textSecondaryColor)
            setOnClickListener { dialog.dismiss() }
        }
        dialog.show()
    }

    @SuppressLint("InflateParams")
    private fun showM3InfoBottomSheet(
        icon: String,
        title: String,
        subtitle: String,
        bodyText: String? = null,
        actions: List<M3InfoActionSpec> = emptyList(),
        primaryLabel: String = "Close",
        onPrimaryClick: (() -> Unit)? = null,
        secondaryLabel: String? = null,
        onSecondaryClick: (() -> Unit)? = null
    ) {
        val dialog = BottomSheetDialog(this, R.style.ObsidianBottomSheetDialog)
        val sheetView = layoutInflater.inflate(R.layout.bottom_sheet_m3_info, null)
        sheetView.backgroundTintList = ColorStateList.valueOf(currentTheme.backgroundColor)
        dialog.setContentView(sheetView)

        sheetView.findViewById<TextView>(R.id.tvM3InfoIcon)?.apply {
            text = icon
            backgroundTintList = ColorStateList.valueOf(currentTheme.subtleColor)
            setTextColor(currentTheme.accentColor)
        }
        sheetView.findViewById<TextView>(R.id.tvM3InfoTitle)?.apply {
            text = title
            setTextColor(currentTheme.textPrimaryColor)
        }
        sheetView.findViewById<TextView>(R.id.tvM3InfoSubtitle)?.apply {
            text = subtitle
            setTextColor(currentTheme.textSecondaryColor)
        }

        if (!bodyText.isNullOrBlank()) {
            sheetView.findViewById<MaterialCardView>(R.id.cardM3InfoBody)?.apply {
                visibility = View.VISIBLE
                setCardBackgroundColor(currentTheme.cardColor)
                strokeColor = currentTheme.cardBorderColor
            }
            sheetView.findViewById<TextView>(R.id.tvM3InfoBody)?.apply {
                text = bodyText
                setTextColor(currentTheme.textSecondaryColor)
            }
        }

        val actionsContainer = sheetView.findViewById<LinearLayout>(R.id.llM3InfoActions)
        val density = resources.displayMetrics.density
        actions.forEachIndexed { idx, action ->
            val btn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = action.label
                isAllCaps = false
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                textSize = 13f
                cornerRadius = (14 * density).toInt()
                backgroundTintList = ColorStateList.valueOf(
                    if (action.isHighlighted) currentTheme.subtleColor else currentTheme.cardColor
                )
                strokeColor = ColorStateList.valueOf(
                    if (action.isHighlighted) currentTheme.accentColor else currentTheme.cardBorderColor
                )
                setTextColor(if (action.isHighlighted) currentTheme.accentColor else currentTheme.textPrimaryColor)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx > 0) topMargin = (8 * density).toInt()
                }
                setOnClickListener {
                    provideHapticFeedback()
                    dialog.dismiss()
                    action.onClick()
                }
            }
            actionsContainer?.addView(btn)
        }

        sheetView.findViewById<MaterialButton>(R.id.btnM3InfoPrimary)?.apply {
            text = primaryLabel
            backgroundTintList = ColorStateList.valueOf(currentTheme.accentColor)
            setTextColor(Color.WHITE)
            setOnClickListener {
                provideHapticFeedback()
                dialog.dismiss()
                onPrimaryClick?.invoke()
            }
        }

        if (!secondaryLabel.isNullOrBlank() && onSecondaryClick != null) {
            sheetView.findViewById<MaterialButton>(R.id.btnM3InfoSecondary)?.apply {
                visibility = View.VISIBLE
                text = secondaryLabel
                strokeColor = ColorStateList.valueOf(currentTheme.cardBorderColor)
                setTextColor(currentTheme.accentColor)
                setOnClickListener {
                    provideHapticFeedback()
                    dialog.dismiss()
                    onSecondaryClick()
                }
            }
        }
        dialog.show()
    }

    private fun showEditBikeInfoDialog() {
        showM3FormBottomSheet(
            icon = "🏍",
            title = "Motorcycle Details",
            subtitle = "Update bike nickname, license plate & specs",
            fields = listOf(
                M3FormFieldSpec("Motorcycle Name / Nickname", appSettings.bikeName),
                M3FormFieldSpec("Registration Number (Plate)", appSettings.bikeRegNumber),
                M3FormFieldSpec("Model & Spec Details", appSettings.bikeModelSpec)
            ),
            primaryLabel = "Save Bike Details"
        ) { values, _ ->
            val name = values[0]
            val reg = values[1]
            val spec = values[2]
            if (name.isNotBlank()) appSettings.bikeName = name
            if (reg.isNotBlank()) {
                appSettings.bikeRegNumber = reg
                appSettings.docRcNumber = reg
            }
            if (spec.isNotBlank()) appSettings.bikeModelSpec = spec
            updateBikeInfoDisplay()
            updateDocumentsSummary()
            recordSyncTime()
            showFeedback("Motorcycle details updated!")
            true
        }
    }

    private fun showEditRiderProfileDialog() {
        showM3FormBottomSheet(
            icon = "👤",
            title = "Rider Profile",
            subtitle = "Personalize rider identity for cluster & SOS alerts",
            fields = listOf(
                M3FormFieldSpec("Rider Name", appSettings.riderName),
                M3FormFieldSpec("Phone Number", appSettings.riderPhone, android.text.InputType.TYPE_CLASS_PHONE)
            ),
            primaryLabel = "Save Profile"
        ) { values, _ ->
            val name = values[0]
            val phone = values[1]
            if (name.isNotBlank()) appSettings.riderName = name
            if (phone.isNotBlank()) appSettings.riderPhone = phone
            updateBikeInfoDisplay()
            recordSyncTime()
            showFeedback("Profile updated!")
            true
        }
    }

    private fun showServiceHistoryDialog() {
        activeServiceHistoryDialog?.dismiss()
        activeServiceHistoryDialog = null

        val records = maintenanceManager.getServiceHistory()
        val odo = maintenanceManager.status.value.totalOdometerKm
        val currency = appSettings.currentCurrencySymbol
        val totalServiceSpent = maintenanceManager.getTotalServiceCost()

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 20, 40, 10)
        }

        val tvSummary = TextView(this).apply {
            text = String.format(
                Locale.US,
                "Total Maintenance Investment: %s%.0f (%d services)\nNext Due at %.0f km • Tap to edit or delete:",
                currency,
                totalServiceSpent,
                records.size,
                odo + maintenanceManager.status.value.serviceRemainingKm
            )
            setTextColor(currentTheme.textSecondaryColor)
            textSize = 12f
            setPadding(0, 0, 0, 16)
        }
        layout.addView(tvSummary)

        if (records.isEmpty()) {
            val tvEmpty = TextView(this).apply {
                text = "No service records logged yet.\nTap 'Add Service Record' below to track maintenance."
                setTextColor(currentTheme.textTertiaryColor)
                textSize = 13f
                setPadding(10, 20, 10, 30)
            }
            layout.addView(tvEmpty)
        }

        for (rec in records) {
            val card = com.google.android.material.card.MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    setMargins(0, 0, 0, 20)
                }
                setCardBackgroundColor(currentTheme.cardColor)
                strokeColor = currentTheme.cardBorderColor
                strokeWidth = dpToPx(1)
                radius = dpToPx(12).toFloat()
            }

            val cardContent = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(30, 24, 30, 24)
            }

            val rowTop = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }

            val tvTitle = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                text = rec.title
                setTextColor(currentTheme.textPrimaryColor)
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            rowTop.addView(tvTitle)

            val tvCost = TextView(this).apply {
                text = rec.cost
                setTextColor(currentTheme.accentColor)
                textSize = 13f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            rowTop.addView(tvCost)
            cardContent.addView(rowTop)

            val tvMeta = TextView(this).apply {
                text = "${rec.date} • ${formatDecimal(rec.odoKm)} km"
                setTextColor(currentTheme.textTertiaryColor)
                textSize = 11f
                setPadding(0, 4, 0, 4)
            }
            cardContent.addView(tvMeta)

            if (rec.items.isNotEmpty()) {
                val layoutItems = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, 6, 0, 4)
                }
                for (item in rec.items) {
                    val rowItem = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, 2, 0, 2)
                    }
                    val tvItemName = TextView(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        text = "• ${item.name}"
                        setTextColor(currentTheme.textSecondaryColor)
                        textSize = 12f
                    }
                    val tvItemCost = TextView(this).apply {
                        text = if (item.cost > 0.0) String.format(Locale.US, "%s%.0f", currency, item.cost) else "--"
                        setTextColor(currentTheme.accentColor)
                        textSize = 12f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                    }
                    rowItem.addView(tvItemName)
                    rowItem.addView(tvItemCost)
                    layoutItems.addView(rowItem)
                }
                cardContent.addView(layoutItems)
            }

            if (rec.notes.isNotBlank()) {
                val tvNotes = TextView(this).apply {
                    text = rec.notes
                    setTextColor(currentTheme.textTertiaryColor)
                    textSize = 11f
                    setPadding(0, 4, 0, 0)
                }
                cardContent.addView(tvNotes)
            }

            val rowActions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.END
                setPadding(0, 10, 0, 0)
            }

            val btnEdit = MaterialButton(this).apply {
                text = "Edit"
                textSize = 11f
                setTextColor(currentTheme.accentColor)
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                setOnClickListener {
                    provideHapticFeedback()
                    showAddOrEditServiceRecordDialog(rec)
                }
            }
            rowActions.addView(btnEdit)

            val btnDelete = MaterialButton(this).apply {
                text = "Delete"
                textSize = 11f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_disconnected))
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                setOnClickListener {
                    provideHapticFeedback()
                    MaterialAlertDialogBuilder(this@MainActivity, R.style.ObsidianAlertDialog)
                        .setTitle("Delete Service Record?")
                        .setMessage("Remove '${rec.title}' (${rec.date}) from your service history?")
                        .setPositiveButton("Delete") { _, _ ->
                            maintenanceManager.deleteServiceRecord(rec.id)
                            recordSyncTime()
                            updateServiceHistorySummary()
                            updateBikeInvestmentDisplay()
                            showFeedback("Record deleted")
                            showServiceHistoryDialog()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }
            rowActions.addView(btnDelete)

            cardContent.addView(rowActions)
            card.addView(cardContent)
            layout.addView(card)
        }

        val scrollView: View = ScrollView(this).apply { addView(layout) }

        activeServiceHistoryDialog = MaterialAlertDialogBuilder(this)
            .setTitle("Service History & Records")
            .setView(scrollView)
            .setPositiveButton("Add Service Record") { _, _ ->
                provideHapticFeedback()
                showAddOrEditServiceRecordDialog(null)
            }
            .setNegativeButton("Close", null)
            .create()
            .apply {
                setOnDismissListener {
                    if (activeServiceHistoryDialog === this) {
                        activeServiceHistoryDialog = null
                    }
                }
                show()
            }
    }

    private fun showAddOrEditServiceRecordDialog(existing: com.pulsarnav.app.maintenance.ServiceRecord?) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 20, 48, 10)
        }

        val isEdit = existing != null

        // Title
        val tvTitleLabel = TextView(this).apply {
            text = "Service Title / Type:"
            setTextColor(currentTheme.textPrimaryColor)
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        layout.addView(tvTitleLabel)

        val etTitle = createThemedEditText(
            hintText = "e.g. 4th Paid Service, Synthetic Oil Flush",
            initialText = existing?.title ?: "Periodic Maintenance"
        )
        layout.addView(etTitle)

        // Date
        val tvDateLabel = TextView(this).apply {
            text = "\nService Date:"
            setTextColor(currentTheme.textPrimaryColor)
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        layout.addView(tvDateLabel)

        val today = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date())
        val etDate = createThemedEditText(
            hintText = "Select Service Date",
            initialText = existing?.date ?: today
        ).apply {
            isFocusable = false
            isClickable = true
            isCursorVisible = false
            setCompoundDrawablesWithIntrinsicBounds(0, 0, R.drawable.ic_trips, 0)
            compoundDrawablePadding = dpToPx(8)
            setOnClickListener {
                provideHapticFeedback()
                val cal = Calendar.getInstance()
                try {
                    val parsed = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).parse(text.toString().trim())
                    if (parsed != null) cal.time = parsed
                } catch (_: Exception) {}

                val dpd = DatePickerDialog(
                    this@MainActivity,
                    { _, y, m, d ->
                        cal.set(y, m, d)
                        setText(SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(cal.time))
                    },
                    cal.get(Calendar.YEAR),
                    cal.get(Calendar.MONTH),
                    cal.get(Calendar.DAY_OF_MONTH)
                )
                dpd.show()
            }
        }
        layout.addView(etDate)

        // Odometer
        val currentOdo = maintenanceManager.status.value.totalOdometerKm
        val tvOdoLabel = TextView(this).apply {
            text = "\nOdometer Reading (km):"
            setTextColor(currentTheme.textPrimaryColor)
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        layout.addView(tvOdoLabel)

        val etOdo = createThemedEditText(
            hintText = "e.g. 14250.0",
            initialText = if (isEdit) formatDecimal(existing!!.odoKm) else formatDecimal(currentOdo),
            inputTypeFlags = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        )
        layout.addView(etOdo)

        // Total Bill Cost (Editable, auto-sums items)
        val tvCostLabel = TextView(this).apply {
            text = "\nTotal Bill Cost (%s):".format(appSettings.currentCurrencySymbol)
            setTextColor(currentTheme.textPrimaryColor)
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        layout.addView(tvCostLabel)

        val etCost = createThemedEditText(
            hintText = "e.g. %s550".format(appSettings.currentCurrencySymbol),
            initialText = existing?.cost ?: "%s0".format(appSettings.currentCurrencySymbol)
        )
        layout.addView(etCost)

        // Repaired & Replaced Parts Itemized List (Custom Editable Rows)
        val rowHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, dpToPx(16), 0, dpToPx(6))
        }

        val tvPartsLabel = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = "PARTS & LABOUR (ITEMIZED):"
            setTextColor(currentTheme.textPrimaryColor)
            textSize = 12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        rowHeader.addView(tvPartsLabel)

        val btnAddItem = MaterialButton(this).apply {
            text = "+ Add Item"
            textSize = 11f
            setTextColor(currentTheme.accentColor)
            strokeColor = ColorStateList.valueOf(currentTheme.borderColor)
            strokeWidth = dpToPx(1)
            backgroundTintList = ColorStateList.valueOf(currentTheme.subtleColor)
            cornerRadius = dpToPx(12)
            setPadding(dpToPx(10), 0, dpToPx(10), 0)
        }
        rowHeader.addView(btnAddItem)
        layout.addView(rowHeader)

        val itemsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dpToPx(4), 0, dpToPx(8))
        }
        layout.addView(itemsContainer)

        data class ServiceRowHolder(val rowView: View, val etName: EditText, val etItemCost: EditText)
        val rowHolders = mutableListOf<ServiceRowHolder>()

        var isCostManuallyEdited = false
        var isUpdatingCostFromItems = false
        val existingCostVal = MaintenanceMath.parseCurrencyAmount(existing?.cost)
        val existingItemsSum = existing?.items?.sumOf { it.cost } ?: 0.0
        if (existing != null && existingCostVal != null &&
            existingCostVal > 0.0 &&
            kotlin.math.abs(existingCostVal - existingItemsSum) >= 0.01
        ) {
            isCostManuallyEdited = true
        }
        etCost.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                if (!isUpdatingCostFromItems) {
                    isCostManuallyEdited = true
                }
            }
        })

        fun recalculateTotalCost() {
            if (isCostManuallyEdited) return
            val sum = rowHolders.sumOf {
                parseDecimal(it.etItemCost.text) ?: 0.0
            }
            if (sum > 0.0 || (existing == null && rowHolders.isNotEmpty())) {
                isUpdatingCostFromItems = true
                try {
                    etCost.setText(
                        "%s%s".format(
                            appSettings.currentCurrencySymbol,
                            MaintenanceMath.formatCurrencyAmount(sum)
                        )
                    )
                } finally {
                    isUpdatingCostFromItems = false
                }
            }
        }

        fun addItemRow(name: String = "", itemCost: Double = 0.0) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, dpToPx(4), 0, dpToPx(4))
            }

            val etName = createThemedEditText(
                hintText = "Item / Part / Labour",
                initialText = name,
                inputTypeFlags = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.8f).apply {
                    marginEnd = dpToPx(6)
                }
            }

            val etItemCost = createThemedEditText(
                hintText = "Cost (%s)".format(appSettings.currentCurrencySymbol),
                initialText = if (itemCost > 0.0) MaintenanceMath.formatCurrencyAmount(itemCost) else "",
                inputTypeFlags = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.1f).apply {
                    marginEnd = dpToPx(6)
                }
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun afterTextChanged(s: android.text.Editable?) {
                        recalculateTotalCost()
                    }
                })
            }

            val btnRemove = TextView(this).apply {
                text = "✕"
                textSize = 15f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_disconnected))
                setPadding(dpToPx(8), dpToPx(8), dpToPx(8), dpToPx(8))
                isClickable = true
                isFocusable = true
            }

            val holder = ServiceRowHolder(row, etName, etItemCost)
            rowHolders.add(holder)

            btnRemove.setOnClickListener {
                itemsContainer.removeView(row)
                rowHolders.remove(holder)
                recalculateTotalCost()
            }

            row.addView(etName)
            row.addView(etItemCost)
            row.addView(btnRemove)
            itemsContainer.addView(row)
        }

        btnAddItem.setOnClickListener {
            provideHapticFeedback()
            addItemRow()
        }

        if (existing != null && existing.items.isNotEmpty()) {
            for (item in existing.items) {
                addItemRow(item.name, item.cost)
            }
        } else if (existing != null && existing.notes.isNotBlank()) {
            val parts = existing.notes.replace("Replaced:", "").replace("Notes:", "").split(",", "\n").map { it.trim() }.filter { it.isNotBlank() }
            if (parts.isNotEmpty()) {
                for (p in parts) {
                    addItemRow(p, 0.0)
                }
            } else {
                addItemRow()
            }
        } else {
            // New record: populate 2 starter rows
            addItemRow()
            addItemRow()
        }

        // Additional Custom Notes
        val tvNotesLabel = TextView(this).apply {
            text = "\nAdditional Remarks / Mechanic Notes:"
            setTextColor(currentTheme.textPrimaryColor)
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        layout.addView(tvNotesLabel)

        val etNotes = createThemedEditText(
            hintText = "e.g. Done at local workshop, warranty details",
            initialText = existing?.notes.orEmpty()
        )
        layout.addView(etNotes)

        val scrollView: View = ScrollView(this).apply { addView(layout) }

        MaterialAlertDialogBuilder(this)
            .setTitle(if (isEdit) "Edit Service Record" else "Add Service Record")
            .setView(scrollView)
            .setPositiveButton("Save Record") { _, _ ->
                val title = etTitle.text.toString().trim()
                val date = etDate.text.toString().trim()
                val odoVal = parseDecimal(etOdo.text) ?: currentOdo

                val parsedItems = rowHolders.mapNotNull {
                    val name = it.etName.text.toString().trim()
                    val c = parseDecimal(it.etItemCost.text) ?: 0.0
                    if (name.isNotBlank()) com.pulsarnav.app.maintenance.ServiceItem(name, c) else null
                }
                val costStr = etCost.text.toString().trim().ifBlank {
                    val sum = parsedItems.sumOf { it.cost }
                    "%s%s".format(
                        appSettings.currentCurrencySymbol,
                        MaintenanceMath.formatCurrencyAmount(sum)
                    )
                }
                val extraNotes = etNotes.text.toString().trim()
                val resolvedDate = date.ifBlank { today }
                val resolvedWorkshop = existing?.workshop?.takeIf { it.isNotBlank() } ?: "Self / Workshop"

                val rec = existing?.copy(
                    title = if (title.isNotBlank()) title else "Periodic Service",
                    date = resolvedDate,
                    odoKm = odoVal,
                    workshop = resolvedWorkshop,
                    cost = costStr,
                    notes = extraNotes,
                    items = parsedItems
                ) ?: com.pulsarnav.app.maintenance.ServiceRecord(
                    title = if (title.isNotBlank()) title else "Periodic Service",
                    date = resolvedDate,
                    odoKm = odoVal,
                    workshop = resolvedWorkshop,
                    cost = costStr,
                    notes = extraNotes,
                    items = parsedItems
                )

                if (isEdit) {
                    maintenanceManager.updateServiceRecord(rec)
                    showFeedback("Service record updated")
                } else {
                    maintenanceManager.addServiceRecord(rec)
                    showFeedback("Service record added")
                }

                recordSyncTime()
                updateServiceHistorySummary()
                updateBikeInvestmentDisplay()
                provideHapticFeedback()
                showServiceHistoryDialog()
            }
            .setNegativeButton("Cancel", null)
            .create()
            .apply {
                @Suppress("DEPRECATION")
                window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                show()
            }
    }

    @SuppressLint("InflateParams")
    private fun showDocumentsDialog() {
        val sheet = BottomSheetDialog(this, R.style.ObsidianBottomSheetDialog)
        val view = layoutInflater.inflate(R.layout.bottom_sheet_digital_glovebox, null)
        sheet.setContentView(view)

        activeGloveboxSheet = sheet
        activeGloveboxView = view
        sheet.setOnDismissListener {
            if (activeGloveboxSheet === sheet) {
                activeGloveboxSheet = null
                activeGloveboxView = null
            }
        }

        bindGloveboxData(view, sheet)
        sheet.show()
    }

    private fun bindGloveboxData(view: View, sheet: BottomSheetDialog) {
        // --- RC Document ---
        val rcNumber = appSettings.docRcNumber.ifBlank { "Not set" }
        val hasRcFile = appSettings.docRcPath.isNotBlank() && File(appSettings.docRcPath).exists()
        val rcFileName = if (hasRcFile) File(appSettings.docRcPath).name else "No document attached"

        view.findViewById<TextView>(R.id.tvRcNumber)?.text = rcNumber
        view.findViewById<TextView>(R.id.tvRcFileName)?.text = rcFileName
        view.findViewById<TextView>(R.id.badgeRcStatus)?.apply {
            if (hasRcFile) {
                text = "ATTACHED"
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_connected))
                backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this@MainActivity, R.color.status_connected_subtle))
            } else {
                text = "NO FILE"
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_tertiary))
                backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this@MainActivity, R.color.surface_elevated))
            }
        }
        view.findViewById<View>(R.id.btnViewRc)?.apply {
            isEnabled = hasRcFile
            alpha = if (hasRcFile) 1.0f else 0.4f
            setOnClickListener {
                if (hasRcFile) {
                    provideHapticFeedback()
                    viewDocument(appSettings.docRcPath, "Registration Certificate (RC)")
                }
            }
        }
        view.findViewById<View>(R.id.btnUploadRc)?.setOnClickListener {
            provideHapticFeedback()
            pendingDocType = "rc"
            try {
                documentPicker.launch(arrayOf("image/*", "application/pdf"))
            } catch (e: Exception) {
                showFeedback("Could not open file picker: ${e.message}", isAlert = true)
            }
        }
        view.findViewById<View>(R.id.btnEditRc)?.setOnClickListener {
            provideHapticFeedback()
            showEditDocumentDetailsDialog("rc", "Registration Certificate (RC)", appSettings.docRcNumber, null)
        }

        // --- Insurance Document ---
        val insPolicy = appSettings.docInsurancePolicy.ifBlank { "Not set" }
        val insExpiry = appSettings.docInsuranceExpiry.ifBlank { "Expiry not set" }
        val hasInsFile = appSettings.docInsurancePath.isNotBlank() && File(appSettings.docInsurancePath).exists()

        view.findViewById<TextView>(R.id.tvInsurancePolicy)?.text = insPolicy
        view.findViewById<TextView>(R.id.tvInsuranceExpiry)?.text = insExpiry
        applyGloveboxStatusBadge(
            badge = view.findViewById(R.id.badgeInsuranceStatus),
            hasFile = hasInsFile,
            rawExpiry = appSettings.docInsuranceExpiry,
            validLabel = "ACTIVE"
        )
        view.findViewById<View>(R.id.btnViewInsurance)?.apply {
            isEnabled = hasInsFile
            alpha = if (hasInsFile) 1.0f else 0.4f
            setOnClickListener {
                if (hasInsFile) {
                    provideHapticFeedback()
                    viewDocument(appSettings.docInsurancePath, "Comprehensive Insurance")
                }
            }
        }
        view.findViewById<View>(R.id.btnUploadInsurance)?.setOnClickListener {
            provideHapticFeedback()
            pendingDocType = "insurance"
            try {
                documentPicker.launch(arrayOf("image/*", "application/pdf"))
            } catch (e: Exception) {
                showFeedback("Could not open file picker: ${e.message}", isAlert = true)
            }
        }
        view.findViewById<View>(R.id.btnEditInsurance)?.setOnClickListener {
            provideHapticFeedback()
            showEditDocumentDetailsDialog("insurance", "Comprehensive Insurance", appSettings.docInsurancePolicy, appSettings.docInsuranceExpiry)
        }

        // --- PUC Document ---
        val pucCert = appSettings.docPucCert.ifBlank { "Not set" }
        val pucExpiry = appSettings.docPucExpiry.ifBlank { "Expiry not set" }
        val hasPucFile = appSettings.docPucPath.isNotBlank() && File(appSettings.docPucPath).exists()

        view.findViewById<TextView>(R.id.tvPucNumber)?.text = pucCert
        view.findViewById<TextView>(R.id.tvPucExpiry)?.text = pucExpiry
        applyGloveboxStatusBadge(
            badge = view.findViewById(R.id.badgePucStatus),
            hasFile = hasPucFile,
            rawExpiry = appSettings.docPucExpiry,
            validLabel = "VALID"
        )
        view.findViewById<View>(R.id.btnViewPuc)?.apply {
            isEnabled = hasPucFile
            alpha = if (hasPucFile) 1.0f else 0.4f
            setOnClickListener {
                if (hasPucFile) {
                    provideHapticFeedback()
                    viewDocument(appSettings.docPucPath, "Pollution Certificate (PUC)")
                }
            }
        }
        view.findViewById<View>(R.id.btnUploadPuc)?.setOnClickListener {
            provideHapticFeedback()
            pendingDocType = "puc"
            try {
                documentPicker.launch(arrayOf("image/*", "application/pdf"))
            } catch (e: Exception) {
                showFeedback("Could not open file picker: ${e.message}", isAlert = true)
            }
        }
        view.findViewById<View>(R.id.btnEditPuc)?.setOnClickListener {
            provideHapticFeedback()
            showEditDocumentDetailsDialog("puc", "Pollution Under Control (PUC)", appSettings.docPucCert, appSettings.docPucExpiry)
        }

        // Apply theme to glovebox cards and action buttons
        val docCards = listOf(
            view.findViewById<MaterialCardView>(R.id.cardGloveboxRc),
            view.findViewById<MaterialCardView>(R.id.cardGloveboxInsurance),
            view.findViewById<MaterialCardView>(R.id.cardGloveboxPuc)
        )
        for (c in docCards) {
            c?.setCardBackgroundColor(currentTheme.cardColor)
            c?.strokeColor = currentTheme.cardBorderColor
        }
        val actionButtons = listOf(
            view.findViewById<MaterialButton>(R.id.btnViewRc),
            view.findViewById<MaterialButton>(R.id.btnViewInsurance),
            view.findViewById<MaterialButton>(R.id.btnViewPuc)
        )
        for (btn in actionButtons) {
            btn?.setTextColor(currentTheme.accentColor)
            btn?.iconTint = ColorStateList.valueOf(currentTheme.accentColor)
            btn?.strokeColor = ColorStateList.valueOf(currentTheme.borderColor)
        }
        val secondaryButtons = listOf(
            view.findViewById<MaterialButton>(R.id.btnUploadRc),
            view.findViewById<MaterialButton>(R.id.btnUploadInsurance),
            view.findViewById<MaterialButton>(R.id.btnUploadPuc),
            view.findViewById<MaterialButton>(R.id.btnEditRc),
            view.findViewById<MaterialButton>(R.id.btnEditInsurance),
            view.findViewById<MaterialButton>(R.id.btnEditPuc)
        )
        for (btn in secondaryButtons) {
            btn?.strokeColor = ColorStateList.valueOf(currentTheme.cardBorderColor)
        }
        view.findViewById<MaterialButton>(R.id.btnGloveboxClose)?.apply {
            backgroundTintList = ColorStateList.valueOf(currentTheme.primaryColor)
            setTextColor(currentTheme.onPrimaryColor)
        }

        view.findViewById<View>(R.id.btnGloveboxClose)?.setOnClickListener {
            sheet.dismiss()
        }
    }

    private fun showEditDocumentDetailsDialog(
        docType: String,
        title: String,
        currentNum: String,
        currentExpiry: String?
    ) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 20, 48, 10)
        }

        val tvNumLabel = TextView(this).apply {
            text = if (docType == "insurance") "Policy Name / Number:" else "Document / Plate Number:"
            setTextColor(currentTheme.textPrimaryColor)
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        layout.addView(tvNumLabel)

        val etNum = createThemedEditText(initialText = currentNum.ifBlank { numberOrPolicy(docType) })
        layout.addView(etNum)

        val etExpiry = if (expiryRequired(docType)) {
            val tvExpLabel = TextView(this).apply {
                text = "\nExpiry Date:"
                setTextColor(currentTheme.textPrimaryColor)
                textSize = 13f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            layout.addView(tvExpLabel)

            val et = createThemedEditText(hintText = "e.g. 15 Nov 2027", initialText = currentExpiry ?: "")
            layout.addView(et)

            val btnPickExpiry = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Pick Date from Calendar"
                textSize = 12f
                setTextColor(currentTheme.accentColor)
                strokeColor = ColorStateList.valueOf(currentTheme.borderColor)
                setOnClickListener {
                    provideHapticFeedback()
                    val cal = Calendar.getInstance()
                    GloveboxExpiryEvaluator.parseExpiryDate(et.text.toString())?.let { existingDate ->
                        cal.set(existingDate.year, existingDate.monthValue - 1, existingDate.dayOfMonth)
                    }
                    DatePickerDialog(
                        this@MainActivity,
                        { _, y, m, d ->
                            cal.set(y, m, d)
                            et.setText(SimpleDateFormat("dd MMM yyyy", Locale.ENGLISH).format(cal.time))
                        },
                        cal.get(Calendar.YEAR),
                        cal.get(Calendar.MONTH),
                        cal.get(Calendar.DAY_OF_MONTH)
                    ).show()
                }
            }
            layout.addView(btnPickExpiry)
            et
        } else null

        MaterialAlertDialogBuilder(this)
            .setTitle("Edit $title")
            .setView(layout)
            .setPositiveButton("Save") { _, _ ->
                val newNum = etNum.text.toString().trim()
                val newExp = etExpiry?.text?.toString()?.trim()

                when (docType) {
                    "rc" -> {
                        if (newNum.isNotBlank()) {
                            appSettings.docRcNumber = newNum
                            appSettings.bikeRegNumber = newNum
                        }
                    }
                    "insurance" -> {
                        if (newNum.isNotBlank()) appSettings.docInsurancePolicy = newNum
                        if (newExp != null) appSettings.docInsuranceExpiry = newExp
                    }
                    "puc" -> {
                        if (newNum.isNotBlank()) appSettings.docPucCert = newNum
                        if (newExp != null) appSettings.docPucExpiry = newExp
                    }
                }

                updateDocumentsSummary()
                updateBikeInfoDisplay()
                recordSyncTime()
                activeGloveboxView?.let { v -> activeGloveboxSheet?.let { s -> bindGloveboxData(v, s) } }
                showFeedback("$title updated!")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun applyGloveboxStatusBadge(
        badge: TextView?,
        hasFile: Boolean,
        rawExpiry: String?,
        validLabel: String
    ) {
        badge ?: return
        val status = GloveboxExpiryEvaluator.evaluate(hasFile, rawExpiry)
        val (label, textColorRes, bgColorRes) = when (status) {
            GloveboxDocumentStatus.VALID ->
                Triple(validLabel, R.color.status_connected, R.color.status_connected_subtle)
            GloveboxDocumentStatus.EXPIRING_SOON ->
                Triple("EXPIRING", R.color.status_scanning, R.color.status_scanning_subtle)
            GloveboxDocumentStatus.EXPIRED ->
                Triple("EXPIRED", R.color.status_disconnected, R.color.status_disconnected_subtle)
            GloveboxDocumentStatus.ATTACHED_NO_EXPIRY ->
                Triple("ATTACHED", R.color.text_secondary, R.color.surface_elevated)
            GloveboxDocumentStatus.NO_FILE ->
                Triple("NO FILE", R.color.text_tertiary, R.color.surface_elevated)
        }
        badge.text = label
        badge.setTextColor(ContextCompat.getColor(this, textColorRes))
        badge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, bgColorRes))
    }

    private fun numberOrPolicy(docType: String): String {
        return when (docType) {
            "rc" -> appSettings.docRcNumber
            "insurance" -> appSettings.docInsurancePolicy
            else -> appSettings.docPucCert
        }
    }

    private fun expiryRequired(docType: String): Boolean {
        return docType == "insurance" || docType == "puc"
    }

    private fun saveUploadedDocument(uri: Uri, docType: String?) {
        if (docType != "rc" && docType != "insurance" && docType != "puc") return
        val uploadSeq = docUploadSeq.getOrPut(docType) { java.util.concurrent.atomic.AtomicLong(0L) }.incrementAndGet()
        val maxBytes = 20L * 1024L * 1024L
        lifecycleScope.launch {
            var targetFile: File? = null
            try {
                val createdFile = withContext(Dispatchers.IO) {
                    val mime = contentResolver.getType(uri) ?: "application/octet-stream"
                    val displayNameExt = try {
                        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { c ->
                                if (c.moveToFirst()) {
                                    c.getString(0)?.substringAfterLast('.', "")?.lowercase(Locale.US)?.takeIf { it.length in 2..5 }
                                } else null
                            }
                    } catch (_: Exception) {
                        null
                    }
                    val mappedExt = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
                    var extension = when {
                        mime.contains("pdf", ignoreCase = true) -> "pdf"
                        mime.contains("png", ignoreCase = true) -> "png"
                        mime.contains("webp", ignoreCase = true) -> "webp"
                        !mappedExt.isNullOrBlank() && mappedExt.length <= 5 && mappedExt != "bin" -> mappedExt.lowercase(Locale.US)
                        displayNameExt in setOf("pdf", "png", "webp", "jpg", "jpeg") -> displayNameExt!!
                        else -> "jpg"
                    }
                    val docsDir = File(filesDir, "documents").apply { mkdirs() }
                    val tmpFile = File(docsDir, "${docType}_${System.currentTimeMillis()}_${uploadSeq}.tmp")
                    targetFile = tmpFile

                    val input = contentResolver.openInputStream(uri)
                        ?: throw java.io.IOException("Unable to read selected document")
                    var isPdfMagic = false
                    input.use { stream ->
                        tmpFile.outputStream().use { output ->
                            val buf = ByteArray(16 * 1024)
                            var total = 0L
                            var checkedMagic = false
                            while (true) {
                                val read = stream.read(buf)
                                if (read < 0) break
                                if (!checkedMagic && read >= 4) {
                                    checkedMagic = true
                                    isPdfMagic = buf[0] == '%'.code.toByte() && buf[1] == 'P'.code.toByte() &&
                                        buf[2] == 'D'.code.toByte() && buf[3] == 'F'.code.toByte()
                                }
                                total += read
                                if (total > maxBytes) {
                                    throw java.io.IOException("Document exceeds 20 MB limit")
                                }
                                output.write(buf, 0, read)
                            }
                        }
                    }
                    if (isPdfMagic) extension = "pdf"
                    val finalFile = File(docsDir, "${docType}_${System.currentTimeMillis()}.$extension")
                    if (tmpFile.renameTo(finalFile)) {
                        targetFile = finalFile
                        finalFile
                    } else {
                        tmpFile
                    }
                }

                val isLatest = uploadSeq == docUploadSeq[docType]?.get()
                if (isDestroyed || isFinishing || !isLatest) {
                    withContext(Dispatchers.IO) { createdFile.takeIf { it.exists() }?.delete() }
                    return@launch
                }
                val oldPath = when (docType) {
                    "rc" -> appSettings.docRcPath.also { appSettings.docRcPath = createdFile.absolutePath }
                    "insurance" -> appSettings.docInsurancePath.also { appSettings.docInsurancePath = createdFile.absolutePath }
                    "puc" -> appSettings.docPucPath.also { appSettings.docPucPath = createdFile.absolutePath }
                    else -> null
                }

                if (!oldPath.isNullOrBlank() && oldPath != createdFile.absolutePath) {
                    withContext(Dispatchers.IO) {
                        File(oldPath).takeIf { it.exists() }?.delete()
                    }
                }

                recordSyncTime()
                updateDocumentsSummary()
                activeGloveboxView?.let { v ->
                    activeGloveboxSheet?.takeIf { it.isShowing }?.let { s -> bindGloveboxData(v, s) }
                }
                provideHapticFeedback()
                showFeedback("Document uploaded successfully!")
            } catch (ce: kotlinx.coroutines.CancellationException) {
                targetFile?.takeIf { it.exists() }?.delete()
                throw ce
            } catch (e: Exception) {
                targetFile?.takeIf { it.exists() }?.delete()
                if (!isDestroyed && !isFinishing) {
                    showFeedback("Failed to upload document: ${e.message}", isAlert = true)
                }
            }
        }
    }

    private fun viewDocument(path: String, title: String) {
        val file = File(path)
        if (!file.exists()) {
            showFeedback("Document file not found on device", isAlert = true)
            return
        }

        try {
            val fileUri: Uri = androidx.core.content.FileProvider.getUriForFile(
                this,
                "${applicationContext.packageName}.fileprovider",
                file
            )

            val mimeType = if (file.name.endsWith(".pdf", ignoreCase = true)) {
                "application/pdf"
            } else {
                "image/*"
            }

            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(fileUri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "View $title"))
        } catch (e: Exception) {
            showFeedback("Could not open document viewer: ${e.message}", isAlert = true)
        }
    }

    private fun showRsaDialog() {
        val country = appSettings.getActiveCountryProfile()
        val entries = linkedMapOf<String, String>()
        if (country.roadsideAssistance.isNotBlank()) {
            entries[country.roadsideAssistance] = "Roadside Assistance • ${country.roadsideAssistance}"
        }
        if (country.ambulanceNumber.isNotBlank()) {
            entries.putIfAbsent(country.ambulanceNumber, "Ambulance / Medical • ${country.ambulanceNumber}")
        }
        if (country.policeNumber.isNotBlank()) {
            entries.putIfAbsent(country.policeNumber, "Police • ${country.policeNumber}")
        }
        if (country.sosNumber.isNotBlank()) {
            entries.putIfAbsent(country.sosNumber, "${country.name} Emergency SOS • ${country.sosNumber}")
        }
        val actions = entries.entries.mapIndexed { idx, (phone, label) ->
            M3InfoActionSpec(label, isHighlighted = idx == 0) {
                dialEmergencyNumber(phone)
            }
        }
        showM3InfoBottomSheet(
            icon = "🛠",
            title = "Roadside Assistance",
            subtitle = "Quick-dial emergency & RSA services (${country.name} ${country.labelTag})",
            actions = actions,
            primaryLabel = "Close"
        )
    }

    private fun showManualDialog() {
        val model = appSettings.getActiveBikeProfile()
        val country = appSettings.getActiveCountryProfile()
        val bikeTitle = VehicleCatalog.getLocalizedBikeName(model, country)
        val body =
            "ENGINE & TRANSMISSION\n" +
                "• ${model.engineSpec}\n\n" +
                "COLD TIRE PRESSURES\n" +
                "• Front: ${model.coldTireFrontPsiSolo} PSI (Solo) • ${model.coldTireFrontPsiPillion} PSI (Pillion) — ${model.tireFrontSize}\n" +
                "• Rear: ${model.coldTireRearPsiSolo} PSI (Solo) • ${model.coldTireRearPsiPillion} PSI (Pillion) — ${model.tireRearSize}\n\n" +
                "FLUIDS & DRIVETRAIN\n" +
                "• Engine Oil: ${model.engineOilSpec}\n" +
                "• Coolant: ${model.coolantSpec}\n" +
                "• Brake Fluid: DOT 4\n" +
                "• Chain Slack: ${model.chainSlackMm}\n" +
                "• Spark Plugs: ${model.sparkPlugSpec}\n" +
                "• Fuel Tank: ${model.tankCapacityLiters} L (Reserve: ${model.reserveCapacityLiters} L)\n\n" +
                "HELPLINES (${country.name} ${country.labelTag})\n" +
                "• SOS: ${country.sosNumber} • Ambulance: ${country.ambulanceNumber} • RSA: ${country.roadsideAssistance}"

        showM3InfoBottomSheet(
            icon = "📖",
            title = bikeTitle,
            subtitle = "Quick Owner's Handbook & Service Specs",
            bodyText = body,
            primaryLabel = "Got It",
            secondaryLabel = "Region & Nav",
            onSecondaryClick = { showVehicleSetupBottomSheet() }
        )
    }

    private fun showSupportIssueDialog() {
        showM3InfoBottomSheet(
            icon = "🛟",
            title = "Support & Issue Tracker",
            subtitle = "NS4Z diagnostics & GitHub issue tracker",
            bodyText = "BLE, TFT navigation, and telemetry logs are stored locally on your phone with masked PII. You can report an issue on GitHub or open SOS / emergency services.",
            actions = listOf(
                M3InfoActionSpec("Report Issue on GitHub (Az-har/ns4z)", isHighlighted = true) {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Az-har/ns4z/issues")))
                    } catch (e: Exception) {
                        showFeedback("No browser available: ${e.message}", isAlert = true)
                    }
                },
                M3InfoActionSpec("Open Emergency SOS & ICE SMS") {
                    showEmergencyQuickActionsSheet()
                }
            ),
            primaryLabel = "Close"
        )
    }


    private fun setupFeatureToggles() {
        // Auto-Connect Switch
        binding.tabSettings.switchAutoConnect.isChecked = bleManager.isAutoConnectEnabled
        binding.tabSettings.switchAutoConnect.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingToggles) return@setOnCheckedChangeListener
            bleManager.isAutoConnectEnabled = isChecked
            if (isChecked) {
                checkAndStartScan(silent = true)
            }
        }
        binding.tabSettings.rowAutoConnect.setOnClickListener {
            provideHapticFeedback()
            binding.tabSettings.switchAutoConnect.toggle()
        }

        // Two-Wheeler Mode Switch
        binding.tabSettings.switchTwoWheeler.isChecked = appSettings.isTwoWheelerMode
        binding.tabSettings.switchTwoWheeler.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingToggles) return@setOnCheckedChangeListener
            appSettings.isTwoWheelerMode = isChecked
        }
        binding.tabSettings.rowTwoWheeler.setOnClickListener {
            provideHapticFeedback()
            binding.tabSettings.switchTwoWheeler.toggle()
        }

        // Auto Park Switch
        binding.tabSettings.switchAutoPark.isChecked = appSettings.isAutoParkEnabled
        binding.tabSettings.switchAutoPark.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingToggles) return@setOnCheckedChangeListener
            appSettings.isAutoParkEnabled = isChecked
        }
        binding.tabSettings.rowAutoPark.setOnClickListener {
            provideHapticFeedback()
            binding.tabSettings.switchAutoPark.toggle()
        }

        // Ride Tracking Switch
        binding.tabSettings.switchRideTracking.isChecked = appSettings.isRideTrackingEnabled
        binding.tabSettings.switchRideTracking.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingToggles) return@setOnCheckedChangeListener
            appSettings.isRideTrackingEnabled = isChecked
        }
        binding.tabSettings.rowRideTracking.setOnClickListener {
            provideHapticFeedback()
            binding.tabSettings.switchRideTracking.toggle()
        }

        // Media Control Switch
        binding.tabSettings.switchMediaControl.isChecked = appSettings.isMediaControlEnabled
        binding.tabSettings.switchMediaControl.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingToggles) return@setOnCheckedChangeListener
            appSettings.isMediaControlEnabled = isChecked
        }
        binding.tabSettings.rowMediaControl.setOnClickListener {
            provideHapticFeedback()
            binding.tabSettings.switchMediaControl.toggle()
        }

        // WhatsApp Alerts Switch
        binding.tabSettings.switchWhatsAppAlerts.isChecked = appSettings.isWhatsAppAlertsEnabled
        binding.tabSettings.switchWhatsAppAlerts.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingToggles) return@setOnCheckedChangeListener
            appSettings.isWhatsAppAlertsEnabled = isChecked
        }
        binding.tabSettings.rowWhatsAppAlerts.setOnClickListener {
            provideHapticFeedback()
            binding.tabSettings.switchWhatsAppAlerts.toggle()
        }

        // Telemetry Switch
        binding.tabSettings.switchTelemetry.isChecked = appSettings.isTelemetrySyncEnabled
        binding.tabSettings.switchTelemetry.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingToggles) return@setOnCheckedChangeListener
            appSettings.isTelemetrySyncEnabled = isChecked
        }
        binding.tabSettings.rowTelemetry.setOnClickListener {
            provideHapticFeedback()
            binding.tabSettings.switchTelemetry.toggle()
        }

        // Headunit Cluster Skip Switch
        binding.tabSettings.switchSkipHeadunitNav.isChecked = appSettings.isSkipClusterNavWhenHeadunit
        binding.tabSettings.switchSkipHeadunitNav.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingToggles) return@setOnCheckedChangeListener
            provideHapticFeedback()
            appSettings.isSkipClusterNavWhenHeadunit = isChecked
            showFeedback(
                if (isChecked) "Cluster Nav quiet mode: active (Headunit only)"
                else "Cluster Nav mirror mode: active (Cluster + Headunit)"
            )
        }
        binding.tabSettings.rowSkipHeadunitNav.setOnClickListener {
            provideHapticFeedback()
            binding.tabSettings.switchSkipHeadunitNav.toggle()
        }

        // Reject-with-SMS Auto-Reply Switch & Template
        updateSmsRejectUi()
        binding.tabSettings.switchSmsReject.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingToggles) return@setOnCheckedChangeListener
            appSettings.isSmsRejectEnabled = isChecked
            updateSmsRejectUi()
            if (isChecked && ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
                showFeedback("Grant SEND_SMS permission in Settings to auto-reply from switchgear", isAlert = true)
            }
        }
        binding.tabSettings.rowSmsReject.setOnClickListener {
            provideHapticFeedback()
            binding.tabSettings.switchSmsReject.toggle()
        }
        binding.tabSettings.btnEditSmsRejectMsg.setOnClickListener {
            provideHapticFeedback()
            showEditSmsRejectTemplateDialog()
        }

        // Cluster Phonebook, Call Log, Dialback & SMS Permissions Row
        binding.tabSettings.rowTelephonyPermissions.setOnClickListener {
            provideHapticFeedback()
            requestTelephonyAndClusterPermissions()
        }
    }

    private fun getThemeDefinition(themeKey: String, isLightMode: Boolean? = null): CockpitTheme {
        val isLight = isLightMode ?: if (::appSettings.isInitialized) !appSettings.isDarkMode else false
        return CockpitThemePalette.getThemeDefinition(themeKey, isLight)
    }

    private fun setupThemeSelector() {
        binding.tabSettings.btnModeDark.setOnClickListener {
            provideHapticFeedback()
            if (!appSettings.isDarkMode) {
                appSettings.isDarkMode = true
                appSettings.activeTabKey = AppSettings.TAB_ACCOUNT
                androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES)
            } else {
                applyTheme(appSettings.appTheme)
                showFeedback("Dark mode active")
            }
        }
        binding.tabSettings.btnModeLight.setOnClickListener {
            provideHapticFeedback()
            if (appSettings.isDarkMode) {
                appSettings.isDarkMode = false
                appSettings.activeTabKey = AppSettings.TAB_ACCOUNT
                androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO)
            } else {
                applyTheme(appSettings.appTheme)
                showFeedback("Light mode active")
            }
        }
    }

    private fun applyTheme(themeKey: String) {
        val theme = getThemeDefinition(themeKey)
        currentTheme = theme
        appSettings.appTheme = themeKey

        // 1. System Navigation & Status Bars (Edge-to-Edge transparent bars + light/dark icon appearance)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = theme.isLight
            isAppearanceLightNavigationBars = theme.isLight
        }
        @Suppress("DEPRECATION")
        run {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
        }

        // 2. Root Canvases, ScrollViews & Editorial Header
        binding.rootLayout.setBackgroundColor(theme.backgroundColor)
        binding.layoutTopBar.setBackgroundColor(theme.backgroundColor)
        binding.layoutContentFrame.setBackgroundColor(theme.backgroundColor)
        binding.tabCockpit.root.setBackgroundColor(theme.backgroundColor)
        binding.tabFuel.root.setBackgroundColor(theme.backgroundColor)
        binding.tabSupport.root.setBackgroundColor(theme.backgroundColor)
        binding.tabSettings.root.setBackgroundColor(theme.backgroundColor)
        binding.tvTopGreeting.setTextColor(theme.textTertiaryColor)
        binding.tvTopBarTitle.setTextColor(theme.textPrimaryColor)

        // Appearance Mode Buttons
        if (theme.isLight) {
            binding.tabSettings.btnModeLight.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
            binding.tabSettings.btnModeLight.strokeColor = ColorStateList.valueOf(theme.accentColor)
            binding.tabSettings.btnModeLight.setTextColor(theme.accentColor)
            binding.tabSettings.btnModeLight.strokeWidth = dpToPx(2)

            binding.tabSettings.btnModeDark.backgroundTintList = ColorStateList.valueOf(theme.cardColor)
            binding.tabSettings.btnModeDark.strokeColor = ColorStateList.valueOf(theme.cardBorderColor)
            binding.tabSettings.btnModeDark.setTextColor(theme.textSecondaryColor)
            binding.tabSettings.btnModeDark.strokeWidth = dpToPx(1)
        } else {
            binding.tabSettings.btnModeDark.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
            binding.tabSettings.btnModeDark.strokeColor = ColorStateList.valueOf(theme.accentColor)
            binding.tabSettings.btnModeDark.setTextColor(theme.accentColor)
            binding.tabSettings.btnModeDark.strokeWidth = dpToPx(2)

            binding.tabSettings.btnModeLight.backgroundTintList = ColorStateList.valueOf(theme.cardColor)
            binding.tabSettings.btnModeLight.strokeColor = ColorStateList.valueOf(theme.cardBorderColor)
            binding.tabSettings.btnModeLight.setTextColor(theme.textSecondaryColor)
            binding.tabSettings.btnModeLight.strokeWidth = dpToPx(1)
        }

        // Themed Icons across all Tabs
        val allThemedIcons = listOf(
            binding.tabCockpit.ivIconHome,
            binding.tabCockpit.ivIconWork,
            binding.tabFuel.ivFuelHeaderIcon,
            binding.tabSupport.ivRsaIcon,
            binding.tabSupport.ivManualIcon,
            binding.tabSupport.ivIssuesIcon,
            binding.tabSettings.ivProfileAvatar,
            binding.tabSettings.ivMyBikeIcon,
            binding.tabSettings.ivGloveboxIcon,
            binding.tabSettings.ivVaultQrIcon,
            binding.tabSettings.ivVaultBackupIcon,
            binding.tabSettings.ivNavAppPrefIcon,
            binding.tabSettings.ivInterceptorIcon,
            binding.tabSettings.ivBatteryOptIcon,
            binding.tabSettings.ivSmsRejectIcon,
            binding.tabSettings.ivTelephonyPermsIcon
        )
        for (icon in allThemedIcons) {
            icon.imageTintList = ColorStateList.valueOf(theme.accentColor)
        }

        // 3. Content Cards across all Tabs (PennyWise flat tonal surfaces: hairline border dark, borderless light)
        val contentCards = listOf(
            binding.tabCockpit.cardHeroRange,
            binding.tabCockpit.cardConnection,
            binding.tabCockpit.cardTftWifiMirror,
            binding.tabCockpit.cardEmergencyHome,
            binding.tabFuel.cardNearbyPumps,
            binding.tabFuel.cardAddFuel,
            binding.tabFuel.cardFuelBreakdown,
            binding.tabFuel.cardPennyWiseSync,
            binding.tabFuel.cardFuelLog,
            binding.tabSupport.cardServiceHistory,
            binding.tabSupport.cardChainLube,
            binding.tabSupport.cardService,
            binding.tabSupport.cardSupportOptions,
            binding.tabSupport.cardBikeIssues,
            binding.tabSettings.cardProfile,
            binding.tabSettings.cardMyBike,
            binding.tabSettings.cardOwnership,
            binding.tabSettings.cardDataVault,
            binding.tabSettings.cardNavPreference,
            binding.tabSettings.cardHudMirror,
            binding.tabSettings.cardCallerId,
            binding.tabSettings.labsTftDebug.cardTftScreenDebugger,
            binding.tabSettings.labsTftDebug.cardDebugLogConsole,
            binding.tabSettings.cardToggles,
            binding.tabSettings.cardQuickDestinations,
            binding.tabSettings.cardAboutLegal
        )
        for (card in contentCards) {
            card.setCardBackgroundColor(theme.cardColor)
            card.cardElevation = 0f
            card.strokeWidth = if (theme.isLight) 0 else dpToPx(1)
            card.strokeColor = theme.cardBorderColor
        }

        // 4. Cockpit Elements
        binding.btnTopSos.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.btnTopSos.strokeColor = ColorStateList.valueOf(theme.borderColor)
        binding.btnTopSos.setTextColor(theme.accentColor)

        binding.tabCockpit.tvProjectedRange.setTextColor(theme.textPrimaryColor)
        binding.tabCockpit.tvDteSubtext.setTextColor(theme.accentColor)
        binding.tabCockpit.btnRecalibrateCluster.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabCockpit.btnRecalibrateCluster.strokeColor = ColorStateList.valueOf(theme.borderColor)
        binding.tabCockpit.btnRecalibrateCluster.setTextColor(theme.accentColor)
        binding.tabCockpit.progressFuelLevel.setIndicatorColor(theme.primaryColor)
        binding.tabCockpit.progressFuelLevel.trackColor = theme.cardBorderColor

        // 4-Column PennyWise Expressive Shortcut Tiles
        listOf(
            binding.tabCockpit.cardQuickHome,
            binding.tabCockpit.cardQuickWork,
            binding.tabCockpit.cardQuickFuel,
            binding.tabCockpit.cardQuickSos
        ).forEach { tile ->
            tile.setCardBackgroundColor(Color.TRANSPARENT)
            tile.strokeWidth = 0
            tile.cardElevation = 0f
        }
        binding.tabCockpit.ivShortcutBgHome.imageTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabCockpit.ivIconHome.imageTintList = ColorStateList.valueOf(theme.accentColor)
        binding.tabCockpit.ivShortcutBgWork.imageTintList = ColorStateList.valueOf(
            if (theme.isLight) Color.parseColor("#E8EEF7") else Color.parseColor("#141824")
        )
        binding.tabCockpit.ivIconWork.imageTintList = ColorStateList.valueOf(theme.textPrimaryColor)
        binding.tabCockpit.ivShortcutBgFuel.imageTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, R.color.status_connected_subtle)
        )
        binding.tabCockpit.ivIconQuickFuel.imageTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, R.color.status_connected)
        )
        binding.tabCockpit.ivShortcutBgSos.imageTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, R.color.status_scanning_subtle)
        )
        binding.tabCockpit.ivIconQuickSos.imageTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, R.color.status_scanning)
        )
        binding.tabCockpit.tvQuickHomeTitle.setTextColor(theme.textPrimaryColor)
        binding.tabCockpit.tvQuickWorkTitle.setTextColor(theme.textPrimaryColor)
        binding.tabCockpit.tvQuickFuelTitle.setTextColor(theme.textPrimaryColor)
        binding.tabCockpit.tvQuickSosTitle.setTextColor(theme.textPrimaryColor)

        val searchBg = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(28).toFloat()
            setColor(theme.cardColor)
            setStroke(dpToPx(1), theme.cardBorderColor)
        }
        binding.tabCockpit.layoutSearchBar.background = searchBg
        binding.tabCockpit.layoutSearchBar.elevation = if (theme.isLight) dpToPx(2).toFloat() else 0f
        binding.tabCockpit.tvConnectionStatus.setTextColor(theme.textPrimaryColor)
        binding.tabCockpit.tvSubStatus.setTextColor(theme.textSecondaryColor)

        binding.tabSettings.layoutManeuverIcon.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabSettings.tvManeuverIcon.setTextColor(theme.accentColor)
        binding.tabSettings.tvDistance.setTextColor(theme.accentColor)
        binding.tabSettings.tvMapsTbtFixLink.setTextColor(theme.accentColor)
        binding.tabSettings.tvEtaBadge.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabSettings.tvEtaBadge.setTextColor(theme.accentColor)

        // Active TFT Live Navigation Dashboard Card
        binding.tabCockpit.cardActiveTftNavigation.setCardBackgroundColor(theme.cardColor)
        binding.tabCockpit.cardActiveTftNavigation.strokeColor = theme.primaryColor
        binding.tabCockpit.tvActiveNavNextTurn.setTextColor(theme.textPrimaryColor)
        binding.tabCockpit.tvActiveNavTripSummary.setTextColor(theme.textSecondaryColor)
        binding.tabCockpit.tvActiveNavStatusBadge.setTextColor(theme.accentColor)
        binding.tabCockpit.tvActiveNavStatusBadge.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabCockpit.btnActiveNavReroute.strokeColor = ColorStateList.valueOf(theme.cardBorderColor)
        binding.tabCockpit.btnActiveNavReroute.setTextColor(theme.textSecondaryColor)
        binding.tabCockpit.btnActiveNavStop.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabCockpit.btnActiveNavStop.strokeColor = ColorStateList.valueOf(theme.borderColor)
        binding.tabCockpit.btnActiveNavStop.setTextColor(theme.accentColor)

        // Emergency Assistance Card
        binding.tabCockpit.tvEmergencyBadge.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabCockpit.tvEmergencyBadge.setTextColor(theme.accentColor)
        binding.tabCockpit.btnEmergencyHospitals.backgroundTintList = ColorStateList.valueOf(theme.surfaceColor)
        binding.tabCockpit.btnEmergencyHospitals.strokeColor = ColorStateList.valueOf(theme.cardBorderColor)
        binding.tabCockpit.btnEmergencyHospitals.setTextColor(theme.textPrimaryColor)
        binding.tabCockpit.btnEmergencyAmbulance.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabCockpit.btnEmergencyAmbulance.strokeColor = ColorStateList.valueOf(theme.borderColor)
        binding.tabCockpit.btnEmergencyAmbulance.setTextColor(theme.accentColor)
        binding.tabCockpit.tvBloodGroupBadge.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabCockpit.tvBloodGroupBadge.setTextColor(theme.accentColor)
        binding.tabCockpit.tvEditMedicalLink.setTextColor(theme.accentColor)

        binding.tabCockpit.btnEnableNotificationAccess.backgroundTintList = ColorStateList.valueOf(theme.primaryColor)
        binding.tabCockpit.btnEnableNotificationAccess.setTextColor(theme.onPrimaryColor)
        binding.tabCockpit.cardNotificationPermissionBanner.strokeColor = theme.cardBorderColor

        binding.tabFuel.btnFindPumps.backgroundTintList = ColorStateList.valueOf(theme.primaryColor)
        binding.tabFuel.btnFindPumps.setTextColor(theme.onPrimaryColor)
        binding.tabFuel.tvNearbyPumpsSubtext.setTextColor(theme.accentColor)
        binding.tabFuel.tvTankSpecs.setTextColor(theme.textPrimaryColor)

        if (bleManager.connectionState.value !is BleConnectionState.Connected) {
            binding.tabCockpit.btnScan.backgroundTintList = ColorStateList.valueOf(theme.primaryColor)
            binding.tabCockpit.btnScan.setTextColor(theme.onPrimaryColor)
        } else {
            binding.tabCockpit.btnScan.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
            binding.tabCockpit.btnScan.setTextColor(theme.accentColor)
        }

        binding.tabCockpit.btnConfigureTftWifi.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabCockpit.btnConfigureTftWifi.strokeColor = ColorStateList.valueOf(theme.borderColor)
        binding.tabCockpit.btnConfigureTftWifi.setTextColor(theme.accentColor)
        refreshPrimaryModeButtons(theme)

        // Status Banners
        binding.tabSettings.tvMediaBanner.setTextColor(theme.accentColor)
        binding.tabSettings.tvCallerStatus.setTextColor(theme.accentColor)
        binding.tabSettings.tvWhatsAppAlertBanner.setTextColor(theme.accentColor)
        binding.tabSettings.tvClusterActionStatus.setTextColor(theme.accentColor)

        // Streamlined Metrics
        binding.tabCockpit.tvHomeOdometer.setTextColor(theme.textPrimaryColor)
        binding.tabCockpit.tvHomeMileage.setTextColor(ContextCompat.getColor(this, R.color.status_connected))
        binding.tabSettings.tvAccountOdometer.setTextColor(theme.accentColor)
        binding.tabSettings.btnEditOdo.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabSettings.btnEditOdo.setTextColor(theme.accentColor)
        binding.tabSettings.btnEditOdo.strokeColor = ColorStateList.valueOf(theme.borderColor)

        // Support Tab
        binding.tabSupport.tvServiceHistoryAction.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabSupport.tvServiceHistoryAction.strokeColor = ColorStateList.valueOf(theme.borderColor)
        binding.tabSupport.tvServiceHistoryAction.setTextColor(theme.accentColor)
        binding.tabSupport.tvSupportTotalInvested.setTextColor(theme.accentColor)
        binding.tabSupport.tvSupportServiceRemaining.setTextColor(theme.accentColor)
        binding.tabSupport.progressSupportService.setIndicatorColor(theme.primaryColor)
        binding.tabSupport.progressSupportService.trackColor = theme.cardBorderColor
        binding.tabSupport.tvIssuesAction.setTextColor(theme.accentColor)
        binding.tabSupport.tvServiceRemaining.setTextColor(theme.accentColor)
        binding.tabSupport.progressService.setIndicatorColor(theme.primaryColor)
        binding.tabSupport.progressService.trackColor = theme.cardBorderColor
        binding.tabSupport.btnMarkServiced.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabSupport.btnMarkServiced.strokeColor = ColorStateList.valueOf(theme.borderColor)
        binding.tabSupport.btnMarkServiced.setTextColor(theme.accentColor)

        binding.tabSupport.btnSetServiceTarget.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabSupport.btnSetServiceTarget.strokeColor = ColorStateList.valueOf(theme.borderColor)
        binding.tabSupport.btnSetServiceTarget.setTextColor(theme.accentColor)

        binding.tabSupport.tvChainRemaining.setTextColor(theme.accentColor)
        binding.tabSupport.progressChain.setIndicatorColor(theme.primaryColor)
        binding.tabSupport.progressChain.trackColor = theme.cardBorderColor

        binding.tabSupport.btnMarkChainLubed.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabSupport.btnMarkChainLubed.strokeColor = ColorStateList.valueOf(theme.borderColor)
        binding.tabSupport.btnMarkChainLubed.setTextColor(theme.accentColor)

        // Fuel Tab
        binding.tabFuel.btnFuelAction.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabFuel.btnFuelAction.strokeColor = ColorStateList.valueOf(theme.borderColor)
        binding.tabFuel.btnFuelAction.setTextColor(theme.accentColor)
        binding.tabFuel.btnAddFuel.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabFuel.btnAddFuel.strokeColor = ColorStateList.valueOf(theme.borderColor)
        binding.tabFuel.btnAddFuel.setTextColor(theme.accentColor)
        binding.tabFuel.tvTotalInvestment.setTextColor(theme.accentColor)
        binding.tabFuel.progressFuelInvestment.setIndicatorColor(theme.primaryColor)
        binding.tabFuel.progressFuelInvestment.trackColor = theme.cardBorderColor

        val fuelPriceBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(12).toFloat()
            setColor(if (theme.isLight) Color.parseColor("#F1F3F7") else theme.surfaceColor)
            setStroke(dpToPx(1), theme.cardBorderColor)
        }
        binding.tabFuel.rowFuelPriceSetting.background = fuelPriceBg
        binding.tabFuel.tvFuelPriceTitle.setTextColor(theme.textPrimaryColor)
        binding.tabFuel.tvFuelPriceCountrySubtitle.setTextColor(theme.textSecondaryColor)
        binding.tabFuel.tvEditFuelPriceAction.setTextColor(theme.accentColor)
        binding.tabFuel.tvPennyWiseSyncStatus.setTextColor(theme.textPrimaryColor)
        binding.tabFuel.tvPennyWiseSyncMeta.setTextColor(theme.textSecondaryColor)
        binding.tabFuel.btnPennyWisePickFolder.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabFuel.btnPennyWisePickFolder.strokeColor = ColorStateList.valueOf(theme.borderColor)
        binding.tabFuel.btnPennyWisePickFolder.setTextColor(theme.accentColor)
        binding.tabFuel.btnPennyWiseSyncNow.backgroundTintList = ColorStateList.valueOf(theme.surfaceColor)
        binding.tabFuel.btnPennyWiseSyncNow.strokeColor = ColorStateList.valueOf(theme.cardBorderColor)
        binding.tabFuel.btnPennyWiseSyncNow.setTextColor(theme.textPrimaryColor)
        binding.tabFuel.btnPennyWisePullFile.backgroundTintList = ColorStateList.valueOf(theme.surfaceColor)
        binding.tabFuel.btnPennyWisePullFile.strokeColor = ColorStateList.valueOf(theme.cardBorderColor)
        binding.tabFuel.btnPennyWisePullFile.setTextColor(theme.textPrimaryColor)
        binding.tabFuel.btnPennyWiseDiag.backgroundTintList = ColorStateList.valueOf(theme.surfaceColor)
        binding.tabFuel.btnPennyWiseDiag.strokeColor = ColorStateList.valueOf(theme.cardBorderColor)
        binding.tabFuel.btnPennyWiseDiag.setTextColor(theme.textSecondaryColor)

        // Account Tab
        binding.tabSettings.ivProfileAvatar.imageTintList = ColorStateList.valueOf(theme.accentColor)
        binding.tabSettings.btnEditBikeInfo.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabSettings.btnEditBikeInfo.setTextColor(theme.accentColor)
        binding.tabSettings.btnSetupBikeModel.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabSettings.btnSetupBikeModel.setTextColor(theme.accentColor)
        binding.tabSettings.tvDocumentsBadge.setTextColor(theme.accentColor)
        binding.tabSettings.tvVaultQrAction.setTextColor(theme.accentColor)
        binding.tabSettings.tvVaultBackupAction.setTextColor(theme.accentColor)
        val compactOutlinedBtns = listOf(
            binding.tabSettings.btnConfigHome,
            binding.tabSettings.btnConfigWork,
            binding.tabSettings.btnConfigFavPlace,
            binding.tabSettings.btnEditSmsRejectMsg
        )
        for (btn in compactOutlinedBtns) {
            btn.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
            btn.strokeColor = ColorStateList.valueOf(theme.borderColor)
            btn.strokeWidth = dpToPx(1)
            btn.setTextColor(theme.accentColor)
        }

        fun applyRoundedSurfaceBox(view: View, fillColor: Int, strokeColor: Int, radiusDp: Float = 10f) {
            val pl = view.paddingLeft
            val pt = view.paddingTop
            val pr = view.paddingRight
            val pb = view.paddingBottom
            view.backgroundTintList = null
            view.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(radiusDp.toInt()).toFloat()
                setColor(fillColor)
                setStroke(dpToPx(1), strokeColor)
            }
            view.setPadding(pl, pt, pr, pb)
        }

        val innerBoxFill = theme.surfaceColor
        val innerBoxStroke = theme.cardBorderColor
        listOf(
            binding.tabSettings.tvPacketHex,
            binding.tabSettings.tvPacketDecoded,
            binding.tabSettings.tvWhatsAppAlertBanner,
            binding.tabSettings.tvClusterActionStatus,
            binding.tabCockpit.layoutEmergencyRiderInfo,
            binding.tabSettings.labsTftDebug.tvBleDiagBanner,
            binding.tabSettings.labsTftDebug.tvTftDbgTouchInfo,
            binding.tabSettings.labsTftDebug.scrollDebugLogs
        ).forEach { applyRoundedSurfaceBox(it, innerBoxFill, innerBoxStroke, 12f) }
        (binding.viewTopConnectionDot.parent as? View)?.let { pill ->
            applyRoundedSurfaceBox(pill, theme.cardColor, theme.cardBorderColor, 100f)
        }
        binding.tabCockpit.cardConnection.findViewWithTag<View>("connection_icon_badge")?.let { badge ->
            applyRoundedSurfaceBox(badge, theme.subtleColor, theme.borderColor, 100f)
        }
        binding.tabCockpit.cardConnection.findViewWithTag<ImageView>("connection_icon_img")?.imageTintList =
            ColorStateList.valueOf(theme.accentColor)

        binding.tabSettings.tvPacketHex.setTextColor(theme.textSecondaryColor)
        binding.tabSettings.tvPacketDecoded.setTextColor(theme.textSecondaryColor)
        binding.tabSettings.labsTftDebug.tvBleDiagBanner.setTextColor(theme.textPrimaryColor)
        binding.tabSettings.labsTftDebug.tvTftDbgTouchInfo.setTextColor(theme.textSecondaryColor)
        binding.tabSettings.labsTftDebug.tvTftDbgMetrics.setTextColor(theme.textSecondaryColor)
        binding.tabSettings.labsTftDebug.tvDebugLogStats.setTextColor(theme.textSecondaryColor)
        binding.tabSettings.labsTftDebug.tvDebugLogOutput.setTextColor(theme.textSecondaryColor)
        applyRoundedSurfaceBox(binding.tabSettings.tvMissedCallBadge, theme.subtleColor, theme.borderColor, 16f)
        binding.tabSettings.tvMissedCallBadge.setTextColor(theme.accentColor)
        applyRoundedSurfaceBox(binding.tabSettings.labsTftDebug.tvTftDbgStatus, theme.subtleColor, theme.borderColor, 16f)
        if (binding.tabSettings.labsTftDebug.tvTftDbgStatus.text == "IDLE") {
            binding.tabSettings.labsTftDebug.tvTftDbgStatus.setTextColor(theme.textSecondaryColor)
        }

        val testButtons = listOf(
            binding.tabSettings.btnTestLeft, binding.tabSettings.btnTestStraight, binding.tabSettings.btnTestRight, binding.tabSettings.btnTestRoundabout,
            binding.tabSettings.btnSimulateCall, binding.tabSettings.btnSimulateWhatsApp, binding.tabSettings.btnSimulateSms, binding.tabSettings.btnSimulateMissedCall,
            binding.tabSettings.btnSyncPhonebookCalls, binding.tabSettings.btnGrantTelephonyPerms,
            binding.tabSettings.labsTftDebug.btnTftDbgFullscreen, binding.tabSettings.labsTftDebug.btnTftDbgNavV2Test,
            binding.tabSettings.labsTftDebug.btnTftDbgRecenter, binding.tabSettings.labsTftDebug.btnTftDbgDaylight,
            binding.tabSettings.labsTftDebug.btnTftDbgMotion, binding.tabSettings.labsTftDebug.btnTftDbgHitboxes,
            binding.tabSettings.labsTftDebug.btnLogPauseResume, binding.tabSettings.labsTftDebug.btnLogCopy,
            binding.tabSettings.labsTftDebug.btnLogShare, binding.tabSettings.labsTftDebug.btnLogClear,
            binding.tabSettings.labsTftDebug.btnRunSelfTests, binding.tabSettings.labsTftDebug.btnLabPennyWiseDiag
        )
        for (btn in testButtons) {
            btn.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
            btn.strokeColor = ColorStateList.valueOf(theme.borderColor)
            btn.setTextColor(theme.accentColor)
        }
        binding.tabSettings.labsTftDebug.pbTftJpegBudget.progressTintList = ColorStateList.valueOf(theme.primaryColor)
        binding.tabSettings.labsTftDebug.btnTftDbgTogglePreview.backgroundTintList = ColorStateList.valueOf(theme.primaryColor)
        binding.tabSettings.labsTftDebug.btnTftDbgTogglePreview.setTextColor(theme.onPrimaryColor)
        updateDebugFilterChipsUi()
        binding.tabSettings.btnStopSimulation.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
        binding.tabSettings.btnStopSimulation.strokeColor = ColorStateList.valueOf(theme.borderColor)
        binding.tabSettings.btnStopSimulation.setTextColor(theme.textSecondaryColor)
        updateSimulationUiState(bleManager.isSimulationRunning.value, bleManager.currentActiveManeuver.value)

        // Switches
        val switches = listOf(
            binding.tabSettings.switchAutoConnect,
            binding.tabSettings.switchTwoWheeler,
            binding.tabSettings.switchAutoPark,
            binding.tabSettings.switchRideTracking,
            binding.tabSettings.switchMediaControl,
            binding.tabSettings.switchWhatsAppAlerts,
            binding.tabSettings.switchTelemetry,
            binding.tabSettings.switchSkipHeadunitNav,
            binding.tabSettings.switchSmsReject,
            binding.tabFuel.switchPennyWiseImportPast
        )
        val switchStates = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(-android.R.attr.state_checked)
        )
        val trackColors = intArrayOf(
            theme.primaryColor,
            theme.cardBorderColor
        )
        val thumbColors = intArrayOf(
            theme.onPrimaryColor,
            theme.textTertiaryColor
        )
        val trackTintList = ColorStateList(switchStates, trackColors)
        val thumbTintList = ColorStateList(switchStates, thumbColors)

        for (sw in switches) {
            sw.trackTintList = trackTintList
            sw.thumbTintList = thumbTintList
        }

        // Floating PennyWise Pill NavDock & Docked Squircle Action Button
        val dockBg = if (theme.isLight) Color.parseColor("#FFFFFF") else Color.parseColor("#11131B")
        binding.cardBottomNavDock.setCardBackgroundColor(dockBg)
        binding.cardBottomNavDock.strokeWidth = if (theme.isLight) 0 else dpToPx(1)
        binding.cardBottomNavDock.strokeColor = theme.cardBorderColor
        binding.cardBottomNavDock.cardElevation = if (theme.isLight) dpToPx(6).toFloat() else dpToPx(4).toFloat()

        binding.bottomNav.setBackgroundColor(Color.TRANSPARENT)
        binding.bottomNav.itemActiveIndicatorColor = ColorStateList.valueOf(theme.subtleColor)
        val navStates = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(-android.R.attr.state_checked)
        )
        val navColors = intArrayOf(
            theme.accentColor,
            theme.textTertiaryColor
        )
        val navColorList = ColorStateList(navStates, navColors)
        binding.bottomNav.itemIconTintList = navColorList
        binding.bottomNav.itemTextColor = navColorList

        binding.btnDockAction.backgroundTintList = ColorStateList.valueOf(theme.primaryColor)
        binding.btnDockAction.iconTint = ColorStateList.valueOf(theme.onPrimaryColor)

        // Dynamic Lists (defer off-screen Fuel list inflation until tab becomes visible)
        if (currentActiveTabId == R.id.nav_fuel) {
            fuelListThemeDirty = false
            try {
                updateFuelList(fuelLogManager.entries.value)
            } catch (_: Exception) {}
        } else {
            fuelListThemeDirty = true
            lastFuelListSignature = null
            if (binding.tabFuel.root.visibility != View.VISIBLE) {
                binding.tabFuel.layoutFuelList.removeAllViews()
            }
        }

        lastRenderedBikesSignature = null
        updateDeviceList(bleManager.discoveredBikes.value)
        updateNavAppSelectionUi()
        updateHeroRangeDisplay()
        updateBikeIssuesSummary()
    }

    private fun createThemedInputDrawable(): Drawable {
        val fillColor = if (currentTheme.isLight) Color.parseColor("#FFFFFF") else currentTheme.surfaceColor
        val normalBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(12).toFloat()
            setColor(fillColor)
            setStroke(dpToPx(1), currentTheme.cardBorderColor)
        }
        val focusedBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(12).toFloat()
            setColor(fillColor)
            setStroke(dpToPx(2), currentTheme.accentColor)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focusedBg)
            addState(intArrayOf(), normalBg)
        }
    }

    private fun applyThemeToEditText(editText: EditText) {
        editText.setTextColor(currentTheme.textPrimaryColor)
        editText.setHintTextColor(currentTheme.textTertiaryColor)
        editText.highlightColor = ColorUtils.setAlphaComponent(currentTheme.accentColor, 60)
        editText.background = createThemedInputDrawable()
        editText.setPadding(dpToPx(14), dpToPx(12), dpToPx(14), dpToPx(12))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            editText.textCursorDrawable = null
            editText.textSelectHandle?.setTint(currentTheme.accentColor)
            editText.textSelectHandleLeft?.setTint(currentTheme.accentColor)
            editText.textSelectHandleRight?.setTint(currentTheme.accentColor)
        }
    }

    private fun createThemedEditText(
        hintText: String? = null,
        initialText: String? = null,
        inputTypeFlags: Int? = null
    ): EditText {
        return EditText(this).apply {
            if (!hintText.isNullOrEmpty()) hint = hintText
            if (!initialText.isNullOrEmpty()) setText(initialText)
            if (inputTypeFlags != null) inputType = inputTypeFlags
            applyThemeToEditText(this)
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    private fun setupQuickNav() {
        updateQuickNavButtons()

        binding.tabCockpit.cardQuickHome.setOnClickListener {
            provideHapticFeedback()
            navigateToSavedQuickTarget(appSettings.homeAddress, appSettings.homeLat, appSettings.homeLng, "Home")
        }
        binding.tabCockpit.cardQuickHome.setOnLongClickListener {
            provideHapticFeedback()
            showSetAddressDialog("Home", 0)
            true
        }

        binding.tabCockpit.cardQuickWork.setOnClickListener {
            provideHapticFeedback()
            navigateToSavedQuickTarget(appSettings.workAddress, appSettings.workLat, appSettings.workLng, "Work")
        }
        binding.tabCockpit.cardQuickWork.setOnLongClickListener {
            provideHapticFeedback()
            showSetAddressDialog("Work", 1)
            true
        }

        binding.tabSettings.btnConfigHome.setOnClickListener {
            provideHapticFeedback()
            showSetAddressDialog("Home", 0)
        }

        binding.tabSettings.btnConfigWork.setOnClickListener {
            provideHapticFeedback()
            showSetAddressDialog("Work", 1)
        }

        binding.tabSettings.btnConfigFavPlace.setOnClickListener {
            provideHapticFeedback()
            showSetAddressDialog("Favorite", 2)
        }
    }

    private fun updateNavAppSelectionUi() {
        val isWaze = appSettings.preferredNavApp == AppSettings.NAV_APP_WAZE
        if (isWaze) {
            binding.tabSettings.tvNavAppCurrentStatus.text = "Currently: Waze (Turn-by-turn routing active)"
            binding.tabSettings.btnNavChooseWaze.backgroundTintList = ColorStateList.valueOf(currentTheme.subtleColor)
            binding.tabSettings.btnNavChooseWaze.setTextColor(currentTheme.accentColor)
            binding.tabSettings.btnNavChooseWaze.strokeColor = ColorStateList.valueOf(currentTheme.borderColor)

            binding.tabSettings.btnNavChooseGmaps.backgroundTintList = ColorStateList.valueOf(currentTheme.cardColor)
            binding.tabSettings.btnNavChooseGmaps.setTextColor(currentTheme.textSecondaryColor)
            binding.tabSettings.btnNavChooseGmaps.strokeColor = ColorStateList.valueOf(currentTheme.cardBorderColor)
        } else {
            binding.tabSettings.tvNavAppCurrentStatus.text = "Currently: Google Maps (Two-Wheeler routing active)"
            binding.tabSettings.btnNavChooseGmaps.backgroundTintList = ColorStateList.valueOf(currentTheme.subtleColor)
            binding.tabSettings.btnNavChooseGmaps.setTextColor(currentTheme.accentColor)
            binding.tabSettings.btnNavChooseGmaps.strokeColor = ColorStateList.valueOf(currentTheme.borderColor)

            binding.tabSettings.btnNavChooseWaze.backgroundTintList = ColorStateList.valueOf(currentTheme.cardColor)
            binding.tabSettings.btnNavChooseWaze.setTextColor(currentTheme.textSecondaryColor)
            binding.tabSettings.btnNavChooseWaze.strokeColor = ColorStateList.valueOf(currentTheme.cardBorderColor)
        }
        val nativeReady = com.pulsarnav.app.navigation.GoogleNavAvailability.isConfigured()
        binding.tabSettings.tvNativeGmapsSdkStatus.text = if (nativeReady) {
            "Active • Embedded Google Maps & Turn-by-Turn enabled"
        } else {
            "Needs MAPS_API_KEY • Tap for SHA-1 & setup"
        }
        binding.tabSettings.tvNativeGmapsSdkStatus.setTextColor(
            if (nativeReady) ContextCompat.getColor(this, R.color.status_connected)
            else currentTheme.textSecondaryColor
        )
        binding.tabSettings.tvNativeGmapsSdkAction.text = if (nativeReady) "Details →" else "Setup →"
        binding.tabSettings.tvNativeGmapsSdkAction.setTextColor(currentTheme.accentColor)
    }

    private fun updateQuickNavButtons() {
        val home = appSettings.homeAddress
        val work = appSettings.workAddress
        val isWaze = appSettings.preferredNavApp == AppSettings.NAV_APP_WAZE
        val defaultHomeLabel = if (isWaze) "Waze Saved Home" else "Google Maps Saved Home"
        val defaultWorkLabel = if (isWaze) "Waze Saved Work" else "Google Maps Saved Work"

        binding.tabCockpit.tvQuickHomeTitle.text = "Home"
        binding.tabCockpit.tvQuickWorkTitle.text = "Work"

        val displayHome = if (home.isNotBlank() && !home.equals("Home", ignoreCase = true)) home else defaultHomeLabel
        val displayWork = if (work.isNotBlank() && !work.equals("Work", ignoreCase = true)) work else defaultWorkLabel
        val fav = appSettings.favPlaceAddress.trim()
        val displayFav = fav.ifBlank { "Not configured (optional 3rd cluster favorite)" }
        binding.tabSettings.tvSettingsHome.text = "Home: $displayHome"
        binding.tabSettings.tvSettingsWork.text = "Work: $displayWork"
        binding.tabSettings.tvSettingsFavPlace.text = "Favorite: $displayFav"
    }

    private fun provideHapticFeedback() {
        try {
            val performed = window.decorView.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            if (!performed) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val vibratorManager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? android.os.VibratorManager
                    vibratorManager?.defaultVibrator?.vibrate(
                        android.os.VibrationEffect.createPredefined(android.os.VibrationEffect.EFFECT_CLICK)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
                    vibrator?.vibrate(android.os.VibrationEffect.createOneShot(20, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
                }
            }
        } catch (_: Exception) {}
    }

    private fun showFeedback(
        message: String,
        actionText: String? = null,
        isAlert: Boolean = false,
        onAction: (() -> Unit)? = null
    ) {
        try {
            val snackbar = Snackbar.make(
                binding.root,
                message,
                if (actionText != null) Snackbar.LENGTH_LONG else Snackbar.LENGTH_SHORT
            )
            snackbar.anchorView = binding.layoutNavDock
            snackbar.setBackgroundTint(
                if (isAlert) currentTheme.cardColor
                else currentTheme.surfaceColor
            )
            snackbar.setTextColor(
                if (isAlert) ContextCompat.getColor(this, R.color.status_disconnected)
                else currentTheme.textPrimaryColor
            )
            if (actionText != null && onAction != null) {
                snackbar.setActionTextColor(currentTheme.accentColor)
                snackbar.setAction(actionText) {
                    provideHapticFeedback()
                    onAction()
                }
            }
            snackbar.show()
        } catch (_: Exception) {}
    }

    private fun dialEmergencyNumber(number: String) {
        val cleanNumber = number.filter { it.isDigit() || it == '+' || it == '#' }
        try {
            val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(cleanNumber)}"))
            startActivity(intent)
        } catch (e: Exception) {
            showFeedback("Could not open dialer for $cleanNumber", isAlert = true)
        }
    }

    @SuppressLint("InflateParams", "SetTextI18n")
    private fun showEmergencyQuickActionsSheet() {
        val dialog = BottomSheetDialog(this, R.style.ObsidianBottomSheetDialog)
        val sheetView = layoutInflater.inflate(R.layout.bottom_sheet_emergency, null)
        sheetView.backgroundTintList = ColorStateList.valueOf(currentTheme.backgroundColor)
        dialog.setContentView(sheetView)

        val cardSosSendSms = sheetView.findViewById<MaterialCardView>(R.id.cardSosSendSms)
        val tvSheetSmsIceTitle = sheetView.findViewById<TextView>(R.id.tvSheetSmsIceTitle)
        val tvSheetSmsIceSubtitle = sheetView.findViewById<TextView>(R.id.tvSheetSmsIceSubtitle)
        val btnSheetSendSmsAction = sheetView.findViewById<TextView>(R.id.btnSheetSendSmsAction)
        val tvSheetSmsPreview = sheetView.findViewById<TextView>(R.id.tvSheetSmsPreview)

        val cardSos108 = sheetView.findViewById<MaterialCardView>(R.id.cardSos108)
        val cardSos112 = sheetView.findViewById<MaterialCardView>(R.id.cardSos112)
        val cardSosIce = sheetView.findViewById<MaterialCardView>(R.id.cardSosIce)
        val cardFindHospitals = sheetView.findViewById<MaterialCardView>(R.id.cardFindHospitals)
        val cardMedicalProfile = sheetView.findViewById<MaterialCardView>(R.id.cardMedicalProfile)
        val tvSheetIceSubtitle = sheetView.findViewById<TextView>(R.id.tvSheetIceSubtitle)
        val tvSheetBloodGroup = sheetView.findViewById<TextView>(R.id.tvSheetBloodGroup)
        val tvSheetMedicalNotes = sheetView.findViewById<TextView>(R.id.tvSheetMedicalNotes)
        val btnEditMedicalProfile = sheetView.findViewById<TextView>(R.id.btnEditMedicalProfile)

        listOf(cardSos108, cardSos112, cardSosIce, cardFindHospitals, cardMedicalProfile).forEach { card ->
            card?.setCardBackgroundColor(currentTheme.cardColor)
            card?.strokeColor = currentTheme.cardBorderColor
        }
        cardSosSendSms?.setCardBackgroundColor(currentTheme.subtleColor)
        cardSosSendSms?.strokeColor = currentTheme.accentColor
        btnSheetSendSmsAction?.backgroundTintList = ColorStateList.valueOf(currentTheme.accentColor)
        btnSheetSendSmsAction?.setTextColor(Color.WHITE)

        val country = appSettings.getActiveCountryProfile()
        val icePhone = appSettings.emergencyContactPhone
        val iceName = appSettings.emergencyContactName
        val hasIce = EmergencySosMessenger.isValidIceRecipient(icePhone, country.sosNumber)
        if (hasIce) {
            tvSheetIceSubtitle?.text = "$iceName • $icePhone"
        } else {
            tvSheetIceSubtitle?.text = "Tap to configure ICE emergency contact"
        }

        val (sosPreviewText, hasGpsFix) = EmergencySosMessenger.buildSosMessageFromAppState(this, appSettings)
        val locStatusTag = if (hasGpsFix) "GPS pin ready" else "No GPS fix yet"
        if (hasIce) {
            tvSheetSmsIceTitle?.text = "SOS SMS + GPS Pin"
            tvSheetSmsIceSubtitle?.text = "To $iceName ($icePhone) • $locStatusTag"
            btnSheetSendSmsAction?.text = if (EmergencySosMessenger.hasSendSmsPermission(this)) "SEND SOS" else "SMS / DRAFT"
            tvSheetSmsPreview?.text = sosPreviewText.replace("\n", " • ")
        } else {
            tvSheetSmsIceTitle?.text = "Send SOS Alert SMS + GPS Pin"
            tvSheetSmsIceSubtitle?.text = "Tap to set a personal ICE phone number first"
            btnSheetSendSmsAction?.text = "SETUP ICE"
            tvSheetSmsPreview?.text = "Once set, sends live Google Maps location, blood group & medical notes."
        }
        tvSheetSmsIceTitle?.setTextColor(currentTheme.textPrimaryColor)
        tvSheetSmsIceSubtitle?.setTextColor(currentTheme.textSecondaryColor)
        tvSheetSmsPreview?.setTextColor(currentTheme.textTertiaryColor)

        val blood = if (appSettings.riderBloodGroup.isNotBlank() && appSettings.riderBloodGroup != "Not Specified") "Blood Group: ${appSettings.riderBloodGroup}" else "Blood Group --"
        tvSheetBloodGroup?.text = blood
        tvSheetBloodGroup?.backgroundTintList = ColorStateList.valueOf(currentTheme.subtleColor)
        tvSheetBloodGroup?.setTextColor(currentTheme.accentColor)

        btnEditMedicalProfile?.setTextColor(currentTheme.accentColor)

        val med = appSettings.medicalNotes
        tvSheetMedicalNotes?.text = if (med.isNotBlank() && med != "No known allergies") med else "No allergies or medical notes recorded. Tap Edit to update."

        val tvAmbTitle = sheetView.findViewById<TextView>(R.id.tvSosAmbulanceTitle)
        val tvAmbSub = sheetView.findViewById<TextView>(R.id.tvSosAmbulanceSubtitle)
        val tvNatTitle = sheetView.findViewById<TextView>(R.id.tvSosNationalTitle)
        val tvNatSub = sheetView.findViewById<TextView>(R.id.tvSosNationalSubtitle)

        tvAmbTitle?.text = "${country.ambulanceNumber} — Ambulance / Medical"
        tvAmbSub?.text = "First Responders (${country.name} ${country.labelTag})"

        tvNatTitle?.text = "${country.sosNumber} — National Emergency SOS"
        tvNatSub?.text = "Police & Emergency Response (${country.name})"

        cardSosSendSms?.setOnClickListener {
            provideHapticFeedback()
            if (!hasIce) {
                dialog.dismiss()
                showFeedback("Add a personal ICE phone number to enable SOS SMS", isAlert = true)
                showEmergencyMedicalDialog()
                return@setOnClickListener
            }

            val (freshPreview, _) = EmergencySosMessenger.buildSosMessageFromAppState(this, appSettings)
            var isSosDispatching = false
            val appCtx = applicationContext
            val dispatchDirectOrFallback = {
                if (!isSosDispatching) {
                    isSosDispatching = true
                    cardSosSendSms.isEnabled = false
                    lifecycleScope.launch {
                        val result = try {
                            withContext(Dispatchers.IO) {
                                EmergencySosMessenger.sendSosToIce(appCtx, appSettings)
                            }
                        } finally {
                            isSosDispatching = false
                            if (!isDestroyed && !isFinishing) {
                                cardSosSendSms.isEnabled = true
                            }
                        }
                        if (isDestroyed || isFinishing) return@launch
                        when (result) {
                            is SosDispatchResult.SentDirect -> {
                                if (dialog.isShowing) dialog.dismiss()
                                val gpsNote = if (result.hasLocationFix) "with GPS pin" else "without GPS lock"
                                showFeedback("SOS SMS sent $gpsNote to $iceName (${result.destinationPhone})")
                            }
                            is SosDispatchResult.FallbackComposerOpened -> {
                                if (dialog.isShowing) dialog.dismiss()
                                showFeedback(result.reason)
                            }
                            is SosDispatchResult.Failed -> {
                                showFeedback(result.reason, isAlert = true)
                            }
                        }
                    }
                }
            }

            MaterialAlertDialogBuilder(this)
                .setTitle("Send SOS SMS to $iceName?")
                .setMessage("Recipient: $icePhone\n\n$freshPreview")
                .setPositiveButton("Send SOS Now") { _, _ ->
                    val neededPerms = mutableListOf<String>()
                    if (!EmergencySosMessenger.hasSendSmsPermission(this)) {
                        neededPerms.add(Manifest.permission.SEND_SMS)
                    }
                    if (!EmergencySosMessenger.hasLocationPermission(this)) {
                        neededPerms.add(Manifest.permission.ACCESS_FINE_LOCATION)
                    }
                    if (neededPerms.isNotEmpty()) {
                        pendingSosAction = { dispatchDirectOrFallback() }
                        sosPermissionLauncher.launch(neededPerms.toTypedArray())
                    } else {
                        dispatchDirectOrFallback()
                    }
                }
                .setNeutralButton("Messages App") { _, _ ->
                    if (EmergencySosMessenger.openSmsComposer(this, icePhone, freshPreview)) {
                        dialog.dismiss()
                    } else {
                        showFeedback("Could not open Messages app", isAlert = true)
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        cardSos108?.setOnClickListener {
            provideHapticFeedback()
            dialEmergencyNumber(country.ambulanceNumber)
        }

        cardSos112?.setOnClickListener {
            provideHapticFeedback()
            dialEmergencyNumber(country.sosNumber)
        }

        cardSosIce?.setOnClickListener {
            provideHapticFeedback()
            if (hasIce) {
                dialEmergencyNumber(icePhone)
            } else {
                dialog.dismiss()
                showFeedback("Please configure your ICE contact details")
                showEmergencyMedicalDialog()
            }
        }

        cardFindHospitals?.setOnClickListener {
            provideHapticFeedback()
            launchEmergencyHospitals()
        }

        btnEditMedicalProfile?.setOnClickListener {
            provideHapticFeedback()
            dialog.dismiss()
            showEmergencyMedicalDialog()
        }

        cardMedicalProfile?.setOnClickListener {
            provideHapticFeedback()
            dialog.dismiss()
            showEmergencyMedicalDialog()
        }

        dialog.show()
    }

    @SuppressLint("InflateParams")
    private fun showDataVaultBottomSheet(openQrDirectly: Boolean = false) {
        val dialog = BottomSheetDialog(this, R.style.ObsidianBottomSheetDialog)
        val sheetView = layoutInflater.inflate(R.layout.bottom_sheet_data_vault, null)
        dialog.setContentView(sheetView)

        val layoutQr = sheetView.findViewById<LinearLayout>(R.id.layoutQrContainer)
        val ivQr = sheetView.findViewById<ImageView>(R.id.ivVaultQrCode)
        val btnShowQr = sheetView.findViewById<MaterialButton>(R.id.btnSheetShowQr)
        val btnScanQr = sheetView.findViewById<MaterialButton>(R.id.btnSheetScanQr)
        val btnExportVault = sheetView.findViewById<MaterialButton>(R.id.btnSheetExportVault)
        val btnImportVault = sheetView.findViewById<MaterialButton>(R.id.btnSheetImportVault)

        btnExportVault?.backgroundTintList = ColorStateList.valueOf(currentTheme.primaryColor)
        btnExportVault?.setTextColor(currentTheme.onPrimaryColor)
        btnScanQr?.backgroundTintList = ColorStateList.valueOf(currentTheme.subtleColor)
        btnScanQr?.setTextColor(currentTheme.accentColor)

        fun loadAndShowQr(includeSensitiveProfile: Boolean = false, passphrase: String? = null) {
            lifecycleScope.launch {
                try {
                    val bitmap = withContext(Dispatchers.Default) {
                        DataVaultManager.getInstance(this@MainActivity).generateSetupQrBitmap(
                            width = 600,
                            height = 600,
                            includeSensitiveProfile = includeSensitiveProfile,
                            passphrase = passphrase
                        )
                    }
                    if (!dialog.isShowing) return@launch
                    ivQr?.setImageBitmap(bitmap)
                    layoutQr?.visibility = View.VISIBLE
                } catch (e: Exception) {
                    showFeedback("QR Generation failed: ${e.message}", isAlert = true)
                }
            }
        }

        if (openQrDirectly) {
            layoutQr?.visibility = View.VISIBLE
            dialog.setOnShowListener { loadAndShowQr(includeSensitiveProfile = false, passphrase = null) }
        }

        btnShowQr?.setOnClickListener {
            provideHapticFeedback()
            if (layoutQr?.visibility == View.VISIBLE) {
                layoutQr.visibility = View.GONE
            } else {
                MaterialAlertDialogBuilder(this)
                    .setTitle("Migration QR Privacy")
                    .setMessage(
                        "Choose whether to generate a safe Bike & Theme QR (no personal/medical details) " +
                            "or an AES-256-GCM Encrypted Full Profile QR."
                    )
                    .setPositiveButton("Bike Settings Only") { _, _ ->
                        loadAndShowQr(includeSensitiveProfile = false, passphrase = null)
                    }
                    .setNeutralButton("Full Encrypted QR") { _, _ ->
                        val layout = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(48, 20, 48, 10)
                        }
                        val etPass = createThemedEditText(
                            hintText = "QR Encryption Passphrase",
                            inputTypeFlags = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                        )
                        layout.addView(etPass)
                        MaterialAlertDialogBuilder(this)
                            .setTitle("Encrypt Migration QR")
                            .setView(layout)
                            .setPositiveButton("Generate Encrypted QR") { _, _ ->
                                val pass = etPass.text.toString().trim()
                                if (pass.isBlank()) {
                                    showFeedback("Enter a passphrase to encrypt full profile QR.", isAlert = true)
                                } else {
                                    loadAndShowQr(includeSensitiveProfile = true, passphrase = pass)
                                }
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }

        btnScanQr?.setOnClickListener {
            provideHapticFeedback()
            dialog.dismiss()
            launchGoogleCodeScanner()
        }

        btnExportVault?.setOnClickListener {
            provideHapticFeedback()
            dialog.dismiss()
            binding.rootLayout.postDelayed({
                if (!isFinishing && !isDestroyed) {
                    showExportVaultPassphraseDialog()
                }
            }, 250)
        }

        btnImportVault?.setOnClickListener {
            provideHapticFeedback()
            dialog.dismiss()
            binding.rootLayout.postDelayed({
                if (isFinishing || isDestroyed) return@postDelayed
                try {
                    vaultGetContentPicker.launch("*/*")
                } catch (e: Exception) {
                    try {
                        vaultFilePicker.launch(arrayOf("*/*"))
                    } catch (e2: Exception) {
                        showFeedback("File picker unavailable: ${e2.message}", isAlert = true)
                    }
                }
            }, 250)
        }

        dialog.show()
    }

    private fun showExportVaultPassphraseDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 20, 48, 10)
        }
        val tvDesc = TextView(this).apply {
            text = "Recommended: enter a strong passphrase to encrypt your .pnav backup with AES-256-GCM before sharing."
            setTextColor(currentTheme.textSecondaryColor)
            textSize = 12f
            setPadding(0, 0, 0, 14)
        }
        val etPassphrase = createThemedEditText(
            hintText = "Encryption passphrase",
            inputTypeFlags = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        layout.addView(tvDesc)
        layout.addView(etPassphrase)

        MaterialAlertDialogBuilder(this)
            .setTitle("Export Data Vault")
            .setView(layout)
            .setPositiveButton("Export") { _, _ ->
                val rawPass = etPassphrase.text.toString().trim()
                if (rawPass.isNotEmpty()) {
                    exportVaultFile(passphrase = rawPass, allowUnencrypted = false)
                } else {
                    MaterialAlertDialogBuilder(this)
                        .setTitle("Export Unencrypted Backup?")
                        .setMessage(
                            "Without a passphrase, the exported .pnav.json file stores emergency contacts, medical notes, " +
                                "home/work addresses, parked coordinates, and service history in plaintext."
                        )
                        .setPositiveButton("Encrypt Instead") { _, _ ->
                            showExportVaultPassphraseDialog()
                        }
                        .setNeutralButton("Export Plaintext") { _, _ ->
                            exportVaultFile(passphrase = null, allowUnencrypted = true)
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun exportVaultFile(passphrase: String? = null, allowUnencrypted: Boolean = false) {
        lifecycleScope.launch {
            try {
                android.util.Log.i("PulsarNav", "Exporting vault file...")
                val manager = DataVaultManager.getInstance(this@MainActivity)
                val file = withContext(Dispatchers.IO) {
                    manager.exportVaultToFile(passphrase, allowUnencrypted = allowUnencrypted)
                }
                android.util.Log.i("PulsarNav", "Vault file created (${file.length()} bytes)")
                val chooser = manager.createVaultShareIntent(file)
                startActivity(chooser)
                showFeedback(if (passphrase != null) "Encrypted .pnav vault exported" else "Plaintext .pnav.json vault exported")
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                android.util.Log.e("PulsarNav", "Export failed: ${e.javaClass.simpleName}")
                showFeedback("Export failed: ${e.message}", isAlert = true)
            }
        }
    }

    private fun readBoundedText(stream: java.io.InputStream): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n <= 0) break
            total += n
            if (total > MAX_VAULT_IMPORT_BYTES) {
                throw IllegalArgumentException("Vault file exceeds ${MAX_VAULT_IMPORT_BYTES / (1024 * 1024)} MB limit")
            }
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private suspend fun readTextFromUriSafe(uri: Uri): String? = withContext(Dispatchers.IO) {
        android.util.Log.i("PulsarNav", "Reading vault text (scheme=${uri.scheme})")
        try {
            contentResolver.openInputStream(uri)?.use { stream ->
                val content = readBoundedText(stream)
                if (content.isNotBlank()) return@withContext content
            }
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("PulsarNav", "openInputStream failed: ${e.javaClass.simpleName}")
        }

        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            val filePath = uri.path
            if (!filePath.isNullOrBlank()) {
                try {
                    val file = File(filePath)
                    if (file.exists() && file.canRead()) {
                        file.inputStream().use { stream ->
                            val content = readBoundedText(stream)
                            if (content.isNotBlank()) return@withContext content
                        }
                    }
                } catch (e: IllegalArgumentException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("PulsarNav", "Direct file read failed: ${e.javaClass.simpleName}")
                }
            }
        }

        try {
            contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                java.io.FileInputStream(pfd.fileDescriptor).use { stream ->
                    val content = readBoundedText(stream)
                    if (content.isNotBlank()) return@withContext content
                }
            }
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("PulsarNav", "openFileDescriptor failed: ${e.message}")
        }

        null
    }

    private fun showExternalVaultImportConfirmation(uri: Uri) {
        val fileName = try {
            uri.lastPathSegment?.substringAfterLast('/') ?: "Data Vault Backup"
        } catch (_: Exception) {
            "Data Vault Backup"
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Restore Data Vault?")
            .setMessage("Do you want to restore motorcycle settings, trips, and fuel logs from '$fileName' into PulsarNav?")
            .setPositiveButton("Restore") { _, _ ->
                importVaultFromUri(uri)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showDecryptVaultPassphraseDialog(rawContent: String) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 20, 48, 10)
        }
        val tvDesc = TextView(this).apply {
            text = "This .pnav backup is encrypted. Enter your passphrase to restore:"
            setTextColor(currentTheme.textSecondaryColor)
            textSize = 12f
            setPadding(0, 0, 0, 14)
        }
        val etPassphrase = createThemedEditText(
            hintText = "Passphrase",
            inputTypeFlags = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        layout.addView(tvDesc)
        layout.addView(etPassphrase)

        val unlockDialog = MaterialAlertDialogBuilder(this)
            .setTitle("Unlock Encrypted Vault")
            .setView(layout)
            .setPositiveButton("Unlock & Restore", null)
            .setNegativeButton("Cancel", null)
            .create()
        unlockDialog.setOnShowListener {
            val btn = unlockDialog.getButton(AlertDialog.BUTTON_POSITIVE)
            btn.setOnClickListener {
                val pass = etPassphrase.text.toString().trim()
                if (pass.isEmpty()) {
                    etPassphrase.error = "Enter passphrase"
                    return@setOnClickListener
                }
                btn.isEnabled = false
                lifecycleScope.launch {
                    val result = withContext(Dispatchers.Default) {
                        DataVaultManager.getInstance(this@MainActivity).importVaultFromInput(rawContent, pass)
                    }
                    if (isDestroyed || isFinishing) return@launch
                    btn.isEnabled = true
                    result.onSuccess { summary ->
                        unlockDialog.dismiss()
                        val name = summary.riderName.ifBlank { summary.bikeName.ifBlank { "Bike" } }
                        showFeedback("Vault Restored: ${summary.tripsImported} trips, ${summary.fuelEntriesImported} fuel logs for $name")
                        try {
                            refreshAllUiAfterVaultImport()
                        } catch (e: Exception) {
                            android.util.Log.e("PulsarNav", "Error refreshing UI after vault import", e)
                        }
                    }.onFailure { err ->
                        etPassphrase.error = err.message ?: "Incorrect passphrase"
                    }
                }
            }
        }
        unlockDialog.show()
    }

    private fun executeVaultImport(rawContent: String, passphrase: String?) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.Default) {
                DataVaultManager.getInstance(this@MainActivity).importVaultFromInput(rawContent, passphrase)
            }
            if (isDestroyed || isFinishing) return@launch
            result.onSuccess { summary ->
                val name = summary.riderName.ifBlank { summary.bikeName.ifBlank { "Bike" } }
                showFeedback("Vault Restored: ${summary.tripsImported} trips, ${summary.fuelEntriesImported} fuel logs for $name")
                try {
                    refreshAllUiAfterVaultImport()
                } catch (e: Exception) {
                    android.util.Log.e("PulsarNav", "Error refreshing UI after vault import", e)
                }
            }.onFailure { err ->
                if (err is VaultPassphraseRequiredException) {
                    showDecryptVaultPassphraseDialog(rawContent)
                } else {
                    android.util.Log.e("PulsarNav", "Vault import failed", err)
                    showFeedback("Import failed: ${err.message ?: "Invalid vault file"}", isAlert = true)
                }
            }
        }
    }

    private fun importVaultFromUri(uri: Uri) {
        lifecycleScope.launch {
            try {
                android.util.Log.i("PulsarNav", "Importing vault from selected URI (scheme=${uri.scheme})")
                val rawContent = readTextFromUriSafe(uri)
                if (!rawContent.isNullOrBlank()) {
                    executeVaultImport(rawContent, passphrase = null)
                } else {
                    showFeedback("Could not read backup file. Please select the file using 'Import File'.", isAlert = true)
                }
            } catch (e: Exception) {
                android.util.Log.e("PulsarNav", "Error importing vault", e)
                showFeedback("Import error: ${e.message}", isAlert = true)
            }
        }
    }

    private fun executeQrImport(rawValue: String, passphrase: String? = null) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.Default) {
                DataVaultManager.getInstance(this@MainActivity).importFromQrPayload(rawValue, passphrase)
            }
            if (isDestroyed || isFinishing) return@launch
            result.onSuccess { msg ->
                showFeedback(msg)
                refreshAllUiAfterVaultImport()
            }.onFailure { err ->
                if (err is VaultPassphraseRequiredException) {
                    showDecryptQrPassphraseDialog(rawValue)
                } else {
                    showFeedback("QR Error: ${err.message}", isAlert = true)
                }
            }
        }
    }

    private fun showDecryptQrPassphraseDialog(rawQrPayload: String) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 20, 48, 10)
        }
        val tvDesc = TextView(this).apply {
            text = "This migration QR is encrypted. Enter its passphrase to restore:"
            setTextColor(currentTheme.textSecondaryColor)
            textSize = 12f
            setPadding(0, 0, 0, 14)
        }
        val etPass = createThemedEditText(
            hintText = "QR Passphrase",
            inputTypeFlags = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        layout.addView(tvDesc)
        layout.addView(etPass)

        val qrDialog = MaterialAlertDialogBuilder(this)
            .setTitle("Unlock Migration QR")
            .setView(layout)
            .setPositiveButton("Unlock", null)
            .setNegativeButton("Cancel", null)
            .create()
        qrDialog.setOnShowListener {
            val btn = qrDialog.getButton(AlertDialog.BUTTON_POSITIVE)
            btn.setOnClickListener {
                val pass = etPass.text.toString().trim()
                if (pass.isEmpty()) {
                    etPass.error = "Enter passphrase"
                    return@setOnClickListener
                }
                btn.isEnabled = false
                lifecycleScope.launch {
                    val result = withContext(Dispatchers.Default) {
                        DataVaultManager.getInstance(this@MainActivity).importFromQrPayload(rawQrPayload, pass)
                    }
                    if (isDestroyed || isFinishing) return@launch
                    btn.isEnabled = true
                    result.onSuccess { msg ->
                        qrDialog.dismiss()
                        showFeedback(msg)
                        refreshAllUiAfterVaultImport()
                    }.onFailure { err ->
                        etPass.error = err.message ?: "Incorrect passphrase"
                    }
                }
            }
        }
        qrDialog.show()
    }

    private fun launchGoogleCodeScanner() {
        try {
            val scanner = GmsBarcodeScanning.getClient(this)
            scanner.startScan()
                .addOnSuccessListener { barcode: Barcode ->
                    val rawValue = barcode.rawValue
                    if (!rawValue.isNullOrBlank()) {
                        executeQrImport(rawValue)
                    }
                }
                .addOnFailureListener { e: Exception ->
                    showFeedback("Scan cancelled: ${e.message}", isAlert = true)
                }
        } catch (e: Exception) {
            showFeedback("Google Code Scanner not available: ${e.message}", isAlert = true)
        }
    }

    private fun refreshAllUiAfterVaultImport() {
        isBindingToggles = true
        try {
            binding.tabSettings.switchAutoConnect.isChecked = appSettings.isAutoConnectEnabled
            binding.tabSettings.switchTwoWheeler.isChecked = appSettings.isTwoWheelerMode
            binding.tabSettings.switchAutoPark.isChecked = appSettings.isAutoParkEnabled
            binding.tabSettings.switchRideTracking.isChecked = appSettings.isRideTrackingEnabled
            binding.tabSettings.switchMediaControl.isChecked = appSettings.isMediaControlEnabled
            binding.tabSettings.switchWhatsAppAlerts.isChecked = appSettings.isWhatsAppAlertsEnabled
            binding.tabSettings.switchTelemetry.isChecked = appSettings.isTelemetrySyncEnabled
            binding.tabSettings.switchSkipHeadunitNav.isChecked = appSettings.isSkipClusterNavWhenHeadunit
            binding.tabSettings.switchSmsReject.isChecked = appSettings.isSmsRejectEnabled
        } finally {
            isBindingToggles = false
        }
        val desiredNightMode = if (appSettings.isDarkMode) {
            androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
        } else {
            androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
        }
        if (androidx.appcompat.app.AppCompatDelegate.getDefaultNightMode() != desiredNightMode) {
            androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(desiredNightMode)
            return
        }
        updateFuelPriceUi()
        updateBikeInfoDisplay()
        updateDocumentsSummary()
        updateServiceHistorySummary()
        lastRenderedBikesSignature = null
        updateDeviceList(bleManager.discoveredBikes.value)
        updateNavAppSelectionUi()
        updateHeroRangeDisplay()
        updateBikeIssuesSummary()
        updateEmergencyHomeCard()
        updateQuickNavButtons()
        updateTelephonyPermissionsUi()
        updateSmsRejectUi()
        applyTheme(appSettings.appTheme)
    }

    private fun launchNavigationTo(destination: String, lat: Double = 0.0, lng: Double = 0.0) {
        val usesNativeSdk = appSettings.preferredNavApp == AppSettings.NAV_APP_GOOGLE_MAPS &&
            NavigationIntentLauncher.hasValidCoordinates(lat, lng) &&
            com.pulsarnav.app.navigation.GoogleNavAvailability.isConfigured()
        if (!usesNativeSdk && !isNotificationAccessGranted()) {
            showNotificationAccessDialog { proceedWithNavigationLaunch(destination, lat, lng) }
            return
        }
        proceedWithNavigationLaunch(destination, lat, lng)
    }

    private fun proceedWithNavigationLaunch(destination: String, lat: Double = 0.0, lng: Double = 0.0) {
        if (!NavigationIntentLauncher.launchNavigation(this, destination, lat, lng)) {
            showFeedback("Could not open navigation app", isAlert = true)
        }
    }

    private fun isNotificationAccessGranted(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        return flat != null && flat.contains(packageName)
    }

    private fun openNotificationListenerSettings() {
        provideHapticFeedback()
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (e: Exception) {
            showFeedback("Unable to open Notification Settings: ${e.message}", isAlert = true)
        }
    }

    private fun updateNotificationAccessUi() {
        val granted = isNotificationAccessGranted()
        val diag = GoogleMapsNotificationListener.diagnostics.value
        setVisibleAnimated(binding.tabCockpit.cardNotificationPermissionBanner, !granted)
        binding.tabSettings.tvNotificationAccessStatus.text = when {
            !granted -> "Action Required (Tap to Enable)"
            diag.mapsActiveInShade -> "Active • Live Maps notification detected"
            else -> "Listener ON • Tap for Maps channel & TBT fix"
        }
        binding.tabSettings.tvNotificationAccessStatus.setTextColor(
            ContextCompat.getColor(this, if (granted) R.color.mint_accent else R.color.amber_accent)
        )
    }

    private fun isBatteryOptimizationIgnored(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        return pm?.isIgnoringBatteryOptimizations(packageName) ?: true
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimization() {
        val pm = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        if (pm != null && !pm.isIgnoringBatteryOptimizations(packageName)) {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } catch (e: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                } catch (_: Exception) {
                    showFeedback("Set Battery to 'Unrestricted' in App Info -> Battery", isAlert = true)
                }
            }
        } else {
            showFeedback("Background execution is already unrestricted")
        }
    }

    private fun updateBatteryOptimizationUi() {
        val isUnrestricted = isBatteryOptimizationIgnored()
        binding.tabSettings.tvBatteryOptimizationStatus.text = if (isUnrestricted) {
            "Unrestricted (Protected in background)"
        } else {
            "Optimized (Tap to allow unrestricted background)"
        }
        binding.tabSettings.tvBatteryOptimizationStatus.setTextColor(
            ContextCompat.getColor(
                this,
                if (isUnrestricted) R.color.mint_accent else R.color.amber_accent
            )
        )
    }

    private fun showNotificationAccessDialog(onContinueAnyway: (() -> Unit)? = null) {
        MaterialAlertDialogBuilder(this, R.style.ObsidianAlertDialog)
            .setTitle("Navigation Interceptor Access")
            .setMessage("Android requires Notification Access for NS4Z so it can intercept turn-by-turn navigation arrows from Google Maps, Waze, and Android Auto and stream them directly to your Pulsar NS400Z TFT cluster.\n\nPlease enable NS4Z on the next screen.")
            .setPositiveButton("Open Settings") { _, _ ->
                openNotificationListenerSettings()
            }
            .setNegativeButton("Continue Anyway") { _, _ ->
                onContinueAnyway?.invoke()
            }
            .show()
    }

    @SuppressLint("InflateParams")
    private fun showSetAddressDialog(label: String, slot: Int) {
        val sheet = BottomSheetDialog(this, R.style.ObsidianBottomSheetDialog)
        val sheetView = layoutInflater.inflate(R.layout.bottom_sheet_set_destination, null)
        sheet.setContentView(sheetView)

        val ivIcon = sheetView.findViewById<ImageView>(R.id.ivSheetIcon)
        val tvTitle = sheetView.findViewById<TextView>(R.id.tvSheetTitle)
        val tvOptionMapsTitle = sheetView.findViewById<TextView>(R.id.tvOptionMapsTitle)
        val cardOptionMapsSaved = sheetView.findViewById<MaterialCardView>(R.id.cardOptionMapsSaved)
        val cardOptionPinGps = sheetView.findViewById<MaterialCardView>(R.id.cardOptionPinGps)
        val cardOptionCustom = sheetView.findViewById<MaterialCardView>(R.id.cardOptionCustom)
        val etCustom = sheetView.findViewById<EditText>(R.id.etCustomAddress)
        etCustom?.let { applyThemeToEditText(it) }
        val btnSaveCustom = sheetView.findViewById<MaterialButton>(R.id.btnSaveCustomAddress)
        val btnDismiss = sheetView.findViewById<MaterialButton>(R.id.btnDismissSheet)

        ivIcon?.setImageResource(if (slot == 0) R.drawable.ic_home else R.drawable.ic_work)
        tvTitle.text = "Set $label Destination"
        val isWaze = appSettings.preferredNavApp == AppSettings.NAV_APP_WAZE
        tvOptionMapsTitle.text = if (isWaze) "Waze Saved $label" else "Google Maps Saved $label"

        val current = when (slot) {
            0 -> appSettings.homeAddress
            1 -> appSettings.workAddress
            else -> appSettings.favPlaceAddress
        }
        if (current.isNotBlank() && current != "Home" && current != "Work") {
            etCustom.setText(current)
        }

        btnSaveCustom.backgroundTintList = ColorStateList.valueOf(currentTheme.primaryColor)
        btnSaveCustom.setTextColor(currentTheme.onPrimaryColor)
        ivIcon?.imageTintList = ColorStateList.valueOf(currentTheme.accentColor)
        listOf(cardOptionMapsSaved, cardOptionPinGps, cardOptionCustom).forEach { card ->
            card.setCardBackgroundColor(currentTheme.cardColor)
            card.strokeColor = currentTheme.cardBorderColor
        }

        cardOptionMapsSaved.setOnClickListener {
            provideHapticFeedback()
            when (slot) {
                0 -> {
                    appSettings.homeAddress = "Home"
                    appSettings.homeLat = 0.0
                    appSettings.homeLng = 0.0
                }
                1 -> {
                    appSettings.workAddress = "Work"
                    appSettings.workLat = 0.0
                    appSettings.workLng = 0.0
                }
                else -> {
                    appSettings.favPlaceAddress = ""
                    appSettings.favPlaceLat = 0.0
                    appSettings.favPlaceLng = 0.0
                }
            }
            updateQuickNavButtons()
            showFeedback(if (slot == 2) "Cleared Favorite spot" else "Linked to Google Maps $label")
            sheet.dismiss()
        }

        cardOptionPinGps.setOnClickListener {
            provideHapticFeedback()
            pinCurrentLocationAs(label, slot)
            sheet.dismiss()
        }

        btnSaveCustom.setOnClickListener {
            provideHapticFeedback()
            val text = etCustom.text.toString().trim()
            if (text.isNotBlank()) {
                when (slot) {
                    0 -> {
                        appSettings.homeAddress = text
                        appSettings.homeLat = 0.0
                        appSettings.homeLng = 0.0
                    }
                    1 -> {
                        appSettings.workAddress = text
                        appSettings.workLat = 0.0
                        appSettings.workLng = 0.0
                    }
                    else -> {
                        appSettings.favPlaceAddress = text
                        appSettings.favPlaceLat = 0.0
                        appSettings.favPlaceLng = 0.0
                    }
                }
                updateQuickNavButtons()
                showFeedback("$label address saved")
                sheet.dismiss()
            } else {
                showFeedback("Please enter an address or landmark", isAlert = true)
            }
        }

        btnDismiss.setOnClickListener {
            sheet.dismiss()
        }

        sheet.show()
    }

    @SuppressLint("MissingPermission")
    private fun pinCurrentLocationAs(label: String, slot: Int) {
        val hasLoc = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasLoc) {
            showFeedback("Grant Location permission to pin current GPS", isAlert = true)
            return
        }
        val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        var location: Location? = null
        try {
            if (lm?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true) {
                location = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            }
            if (location == null && lm?.isProviderEnabled(LocationManager.NETWORK_PROVIDER) == true) {
                location = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            }
        } catch (_: Exception) {}

        if (location != null) {
            val lat = location.latitude
            val lng = location.longitude
            val addr = "%.5f,%.5f".format(java.util.Locale.US, lat, lng)
            when (slot) {
                0 -> {
                    appSettings.homeAddress = addr
                    appSettings.homeLat = lat
                    appSettings.homeLng = lng
                }
                1 -> {
                    appSettings.workAddress = addr
                    appSettings.workLat = lat
                    appSettings.workLng = lng
                }
                else -> {
                    appSettings.favPlaceAddress = addr
                    appSettings.favPlaceLat = lat
                    appSettings.favPlaceLng = lng
                }
            }
            updateQuickNavButtons()
            showFeedback("Pinned GPS as $label")
        } else {
            showFeedback("Unable to get current GPS location", isAlert = true)
        }
    }

    @SuppressLint("InflateParams", "SetTextI18n")
    private fun showRefuelBottomSheet(existingEntry: FuelEntry? = null) {
        val isEdit = existingEntry != null
        val dialog = BottomSheetDialog(this, R.style.ObsidianBottomSheetDialog)
        @Suppress("DEPRECATION")
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val sheetView = layoutInflater.inflate(R.layout.bottom_sheet_log_refuel, null)
        dialog.setContentView(sheetView)

        val currentOdo = maintenanceManager.status.value.totalOdometerKm
        val currSymbol = appSettings.currentCurrencySymbol
        val model = appSettings.getActiveBikeProfile()
        val tankMax = model.tankCapacityLiters.coerceAtLeast(1.0f)
        val reserveL = model.reserveCapacityLiters.coerceIn(0.5f, tankMax)
        val defaultRate = existingEntry?.effectivePricePerLiter()?.takeIf { it > 0.0 }
            ?: appSettings.petrolPricePerLiter
        var selectedTimestampMs = existingEntry?.timestampMs ?: System.currentTimeMillis()
        var selectedFillType = existingEntry?.effectiveFillType() ?: FuelFillType.FULL_TANK

        sheetView.backgroundTintList = ColorStateList.valueOf(currentTheme.backgroundColor)

        val tvTitle = sheetView.findViewById<TextView>(R.id.tvRefuelSheetTitle)
        val tvSubtitle = sheetView.findViewById<TextView>(R.id.tvRefuelSheetSubtitle)
        val btnDate = sheetView.findViewById<MaterialButton>(R.id.btnRefuelDate)
        val chip1 = sheetView.findViewById<MaterialButton>(R.id.chipFuelPreset1)
        val chip2 = sheetView.findViewById<MaterialButton>(R.id.chipFuelPreset2)
        val chip3 = sheetView.findViewById<MaterialButton>(R.id.chipFuelPreset3)
        val chipHalf = sheetView.findViewById<MaterialButton>(R.id.chipFuelPresetHalf)
        val chipThreeQuarter = sheetView.findViewById<MaterialButton>(R.id.chipFuelPresetThreeQuarter)
        val chipFull = sheetView.findViewById<MaterialButton>(R.id.chipFuelPresetFull)

        val tilRate = sheetView.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.tilRefuelRate)
        val tilCost = sheetView.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.tilRefuelCost)
        val tilLiters = sheetView.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.tilRefuelLiters)
        val tilOdo = sheetView.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.tilRefuelOdo)

        val etRate = sheetView.findViewById<EditText>(R.id.etRefuelRate)
        val etCost = sheetView.findViewById<EditText>(R.id.etRefuelCost)
        val etLiters = sheetView.findViewById<EditText>(R.id.etRefuelLiters)
        val etOdo = sheetView.findViewById<EditText>(R.id.etRefuelOdo)
        val tvOdoWarning = sheetView.findViewById<TextView>(R.id.tvRefuelOdoWarning)
        val tvFillLabel = sheetView.findViewById<TextView>(R.id.tvRefuelFillLabel)
        val toggleFillType = sheetView.findViewById<com.google.android.material.button.MaterialButtonToggleGroup>(R.id.toggleRefuelType)
        val btnFull = sheetView.findViewById<MaterialButton>(R.id.btnFillFullTank)
        val btnReserve = sheetView.findViewById<MaterialButton>(R.id.btnFillReserve)
        val btnPartial = sheetView.findViewById<MaterialButton>(R.id.btnFillPartial)
        val tvFillHint = sheetView.findViewById<TextView>(R.id.tvRefuelTypeHint)
        val btnSave = sheetView.findViewById<MaterialButton>(R.id.btnSaveRefuel)
        val btnDelete = sheetView.findViewById<MaterialButton>(R.id.btnDeleteRefuel)

        tvTitle?.text = if (isEdit) "Edit Refuel" else "Log Refuel"
        tvTitle?.setTextColor(currentTheme.textPrimaryColor)
        tvSubtitle?.text = if (isEdit) {
            "Changes automatically recalculate your mileage history"
        } else {
            "Type cost or litres — live petrol rate syncs both"
        }
        tvSubtitle?.setTextColor(currentTheme.textSecondaryColor)
        tvFillLabel?.setTextColor(currentTheme.textPrimaryColor)
        tvFillHint?.setTextColor(currentTheme.textTertiaryColor)

        val dateFormat = SimpleDateFormat("dd MMM", Locale.getDefault())
        val updateDateLabel = {
            btnDate?.text = dateFormat.format(Date(selectedTimestampMs))
        }
        updateDateLabel()
        btnDate?.setTextColor(currentTheme.accentColor)
        btnDate?.strokeColor = ColorStateList.valueOf(currentTheme.cardBorderColor)
        btnDate?.setOnClickListener {
            provideHapticFeedback()
            val cal = Calendar.getInstance().apply { timeInMillis = selectedTimestampMs }
            DatePickerDialog(
                this,
                { _, year, month, dayOfMonth ->
                    val chosen = Calendar.getInstance().apply {
                        timeInMillis = selectedTimestampMs
                        set(Calendar.YEAR, year)
                        set(Calendar.MONTH, month)
                        set(Calendar.DAY_OF_MONTH, dayOfMonth)
                    }
                    selectedTimestampMs = chosen.timeInMillis
                    updateDateLabel()
                },
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH),
                cal.get(Calendar.DAY_OF_MONTH)
            ).show()
        }

        listOfNotNull(tilRate, tilCost, tilLiters, tilOdo).forEachIndexed { i, til ->
            val et = listOfNotNull(etRate, etCost, etLiters, etOdo).getOrNull(i)
            styleM3TextInputLayout(til, et)
        }
        tilRate?.hint = "Local Petrol Rate ($currSymbol / L)"
        tilCost?.hint = "Total Paid ($currSymbol)"

        btnSave?.backgroundTintList = ColorStateList.valueOf(currentTheme.accentColor)
        btnSave?.text = if (isEdit) "Save Changes" else "Save Refuel"

        val updateToggleAppearance = {
            listOf(
                btnFull to FuelFillType.FULL_TANK,
                btnReserve to FuelFillType.FROM_RESERVE,
                btnPartial to FuelFillType.PARTIAL
            ).forEach { (btn, type) ->
                val checked = selectedFillType == type
                btn?.backgroundTintList = ColorStateList.valueOf(if (checked) currentTheme.subtleColor else currentTheme.cardColor)
                btn?.strokeColor = ColorStateList.valueOf(if (checked) currentTheme.accentColor else currentTheme.cardBorderColor)
                btn?.setTextColor(if (checked) currentTheme.accentColor else currentTheme.textSecondaryColor)
            }
            tvFillHint?.text = when (selectedFillType) {
                FuelFillType.FULL_TANK -> "Full Tank: calculates exact tank-to-tank mileage & resets DTE to full (${formatDecimal(tankMax)}L)."
                FuelFillType.FROM_RESERVE -> "At Reserve: calculates exact reserve-to-reserve mileage (${formatDecimal(reserveL)}L + fuel added)."
                FuelFillType.PARTIAL -> "Partial Fill: updates rolling estimated mileage & adds litres to your current tank."
            }
        }

        when (selectedFillType) {
            FuelFillType.FULL_TANK -> toggleFillType?.check(R.id.btnFillFullTank)
            FuelFillType.FROM_RESERVE -> toggleFillType?.check(R.id.btnFillReserve)
            FuelFillType.PARTIAL -> toggleFillType?.check(R.id.btnFillPartial)
        }
        updateToggleAppearance()

        toggleFillType?.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            provideHapticFeedback()
            selectedFillType = when (checkedId) {
                R.id.btnFillReserve -> FuelFillType.FROM_RESERVE
                R.id.btnFillPartial -> FuelFillType.PARTIAL
                else -> FuelFillType.FULL_TANK
            }
            updateToggleAppearance()
        }

        // Initial field values
        var isSyncing: Boolean
        val initialRate = defaultRate.coerceAtLeast(1.0)
        val initialCost = existingEntry?.totalCostInr ?: 500.0
        val initialLiters = existingEntry?.liters ?: FuelEconomyCalculator.litersFromCost(initialCost, initialRate)
        val initialOdo = existingEntry?.odometerKm ?: currentOdo
        etRate?.setText(formatDecimal(initialRate, 2))
        etCost?.setText(String.format(Locale.US, "%.0f", initialCost))
        etLiters?.setText(formatDecimal(initialLiters, 2))
        etOdo?.setText(formatDecimal(initialOdo))
        isSyncing = false

        var lastEditedWasLiters = existingEntry != null
        val activeRate = {
            (parseDecimal(etRate?.text) ?: defaultRate).takeIf { it > 0.0 } ?: defaultRate
        }

        val refreshPresetLabels = {
            val rate = activeRate()
            chip1?.text = "+2L\n$currSymbol${(rate * 2).roundToInt()}"
            chip2?.text = "+5L\n$currSymbol${(rate * 5).roundToInt()}"
            chip3?.text = "+10L\n$currSymbol${(rate * 10).roundToInt()}"
            chipFull?.text = "Full\n${formatDecimal(tankMax)}L"
            listOfNotNull(chip1, chip2, chip3, chipFull).forEach { chip ->
                chip.backgroundTintList = ColorStateList.valueOf(currentTheme.cardColor)
                chip.strokeColor = ColorStateList.valueOf(currentTheme.cardBorderColor)
                chip.setTextColor(currentTheme.textSecondaryColor)
            }
        }
        refreshPresetLabels()

        etCost?.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                if (isSyncing) return
                lastEditedWasLiters = false
                if (s.isNullOrBlank()) {
                    isSyncing = true
                    etLiters?.setText("")
                    isSyncing = false
                    return
                }
                val cost = parseDecimal(s) ?: return
                isSyncing = true
                val lit = FuelEconomyCalculator.litersFromCost(cost, activeRate())
                etLiters?.setText(if (lit > 0.0) formatDecimal(lit, 2) else "")
                isSyncing = false
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        etLiters?.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                if (isSyncing) return
                lastEditedWasLiters = true
                if (s.isNullOrBlank()) {
                    isSyncing = true
                    etCost?.setText("")
                    isSyncing = false
                    return
                }
                val lit = parseDecimal(s) ?: return
                isSyncing = true
                val cost = FuelEconomyCalculator.costFromLiters(lit, activeRate())
                etCost?.setText(if (cost > 0.0) String.format(Locale.US, "%.0f", cost) else "")
                isSyncing = false
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        etRate?.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                if (isSyncing) return
                refreshPresetLabels()
                val rate = parseDecimal(s)?.takeIf { it > 0.0 } ?: return
                isSyncing = true
                if (lastEditedWasLiters) {
                    val lit = parseDecimal(etLiters?.text)
                    if (lit != null && lit > 0.0) {
                        etCost?.setText(String.format(Locale.US, "%.0f", FuelEconomyCalculator.costFromLiters(lit, rate)))
                    }
                } else {
                    val cost = parseDecimal(etCost?.text)
                    if (cost != null && cost > 0.0) {
                        etLiters?.setText(formatDecimal(FuelEconomyCalculator.litersFromCost(cost, rate), 2))
                    }
                }
                isSyncing = false
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        val latestLoggedOdo = fuelLogManager.entries.value.maxOfOrNull { it.odometerKm }
        val refreshOdoWarning = {
            val entered = parseDecimal(etOdo?.text) ?: 0.0
            val warning = FuelEconomyCalculator.validateOdometerInput(entered, latestLoggedOdo, currentOdo, isEditing = isEdit)
            if (warning != null) {
                tvOdoWarning?.text = warning
                tvOdoWarning?.visibility = View.VISIBLE
            } else {
                tvOdoWarning?.visibility = View.GONE
            }
        }
        refreshOdoWarning()
        etOdo?.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { refreshOdoWarning() }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        val applyVolumePreset = { liters: Double, targetType: FuelFillType? ->
            provideHapticFeedback()
            val rate = activeRate()
            isSyncing = true
            etLiters?.setText(formatDecimal(liters, 2))
            etCost?.setText(String.format(Locale.US, "%.0f", FuelEconomyCalculator.costFromLiters(liters, rate)))
            isSyncing = false
            lastEditedWasLiters = true
            if (targetType != null) {
                selectedFillType = targetType
                when (targetType) {
                    FuelFillType.FULL_TANK -> toggleFillType?.check(R.id.btnFillFullTank)
                    FuelFillType.FROM_RESERVE -> toggleFillType?.check(R.id.btnFillReserve)
                    FuelFillType.PARTIAL -> toggleFillType?.check(R.id.btnFillPartial)
                }
                updateToggleAppearance()
            }
        }
        val halfTankL = (tankMax * 0.50).toDouble()
        val threeQuarterTankL = (tankMax * 0.75).toDouble()
        chipHalf?.text = "1/2 (${formatDecimal(halfTankL)}L)"
        chipThreeQuarter?.text = "3/4 (${formatDecimal(threeQuarterTankL)}L)"
        chipFull?.text = "Full (${formatDecimal(tankMax.toDouble())}L)"
        chip1?.setOnClickListener { applyVolumePreset(2.0, null) }
        chip2?.setOnClickListener { applyVolumePreset(5.0, null) }
        chip3?.setOnClickListener { applyVolumePreset(10.0, null) }
        chipHalf?.setOnClickListener { applyVolumePreset(halfTankL, null) }
        chipThreeQuarter?.setOnClickListener { applyVolumePreset(threeQuarterTankL, null) }
        chipFull?.setOnClickListener { applyVolumePreset(tankMax.toDouble(), FuelFillType.FULL_TANK) }

        if (isEdit && existingEntry != null) {
            btnDelete?.visibility = View.VISIBLE
            btnDelete?.setOnClickListener {
                MaterialAlertDialogBuilder(this)
                    .setTitle("Delete Fuel Entry?")
                    .setMessage("Delete refuel record from ${existingEntry.formattedDate}? This cannot be undone.")
                    .setPositiveButton("Delete") { _, _ ->
                        fuelLogManager.deleteFuelEntry(existingEntry.id)
                        if (existingEntry.id.startsWith(com.pulsarnav.app.maintenance.PennyWiseBackupParser.ID_PREFIX)) {
                            pennyWiseSyncManager.markIgnored(existingEntry.id)
                        }
                        recordSyncTime()
                        updateHeroRangeDisplay()
                        provideHapticFeedback()
                        dialog.dismiss()
                        showFeedback("Refuel entry deleted")
                    }
                    .setNegativeButton("Keep", null)
                    .show()
            }
        }

        btnSave?.setOnClickListener {
            val odo = parseDecimal(etOdo?.text)
            val liters = parseDecimal(etLiters?.text)
            val cost = parseDecimal(etCost?.text)
            val enteredRate = parseDecimal(etRate?.text)?.takeIf { it > 0.0 } ?: activeRate()

            if (odo == null || !odo.isFinite() || odo <= 0.0 ||
                liters == null || !liters.isFinite() || liters <= 0.0 ||
                cost == null || !cost.isFinite() || cost < 0.0
            ) {
                showFeedback("Enter valid Odometer, Litres (> 0), and Cost.", isAlert = true)
                return@setOnClickListener
            }

            val isFull = selectedFillType == FuelFillType.FULL_TANK
            val savedEntry: FuelEntry?
            if (isEdit && existingEntry != null) {
                savedEntry = fuelLogManager.updateFuelEntry(
                    id = existingEntry.id,
                    odometerKm = odo,
                    liters = liters,
                    totalCostInr = cost,
                    isFullTank = isFull,
                    pricePerLiter = enteredRate,
                    fillType = selectedFillType,
                    timestampMs = selectedTimestampMs
                )
            } else {
                savedEntry = fuelLogManager.addFuelEntry(
                    odometerKm = odo,
                    liters = liters,
                    totalCostInr = cost,
                    isFullTank = isFull,
                    pricePerLiter = enteredRate,
                    fillType = selectedFillType,
                    timestampMs = selectedTimestampMs
                )
            }

            val topIdAfterSave = fuelLogManager.entries.value.firstOrNull()?.id
            if (savedEntry?.id == topIdAfterSave) {
                if (enteredRate > 0.0) {
                    appSettings.petrolPricePerLiter = enteredRate
                    updateFuelPriceUi()
                }
                val fuelState = FuelEconomyCalculator.computeFuelStateAfterRefuel(
                    currentLiters = appSettings.fuelLevelLiters,
                    addedLiters = liters,
                    fillType = selectedFillType,
                    tankCapacityLiters = tankMax,
                    reserveLiters = reserveL,
                    avgKmpl = fuelLogManager.stats.value.averageKmpl
                )
                appSettings.fuelLevelLiters = fuelState.newLiters
                appSettings.fuelLevelPercent = fuelState.newPercent
                appSettings.projectedDteKm = fuelState.newDteKm
            }

            recordSyncTime()
            updateHeroRangeDisplay()
            provideHapticFeedback()
            dialog.dismiss()

            val kmplMsg = when {
                savedEntry?.calculatedKmpl != null -> " • Mileage: ${formatDecimal(savedEntry.calculatedKmpl)} km/l"
                selectedFillType == FuelFillType.PARTIAL -> " (${selectedFillType.displayLabel} saved)"
                else -> " (Baseline locked)"
            }
            val verb = if (isEdit) "Updated" else "Logged"
            showFeedback("$verb ${formatDecimal(liters, 2)}L ($currSymbol${String.format(Locale.US, "%.0f", cost)})$kmplMsg")
        }

        dialog.show()
    }

    private fun updateFuelPriceUi() {
        val currSymbol = appSettings.currentCurrencySymbol
        binding.tabFuel.tvFuelPriceTitle.text = String.format(Locale.US, "Fuel Price: %s%.2f / L", currSymbol, appSettings.petrolPricePerLiter)
        binding.tabFuel.tvFuelPriceCountrySubtitle.text = "Tap to update default ${appSettings.currentCurrencyCode} rate"
        binding.tabFuel.tvFuelPriceTitle.setTextColor(currentTheme.textPrimaryColor)
        binding.tabFuel.tvFuelPriceCountrySubtitle.setTextColor(currentTheme.textSecondaryColor)
        binding.tabFuel.tvEditFuelPriceAction.setTextColor(currentTheme.accentColor)
    }

    private fun showEditPetrolPriceDialog() {
        val currSymbol = appSettings.currentCurrencySymbol
        showM3FormBottomSheet(
            icon = "⛽",
            title = "Local Petrol Rate",
            subtitle = "Used for live Cost ↔ Litres conversion (${appSettings.currentCurrencyCode} / Litre)",
            fields = listOf(
                M3FormFieldSpec(
                    hint = "Price in $currSymbol / Litre",
                    initialText = formatDecimal(appSettings.petrolPricePerLiter, 2),
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                )
            ),
            primaryLabel = "Save Rate"
        ) { values, _ ->
            val p = parseDecimal(values.firstOrNull())
            if (p != null && p > 0.0) {
                appSettings.petrolPricePerLiter = p
                updateFuelPriceUi()
                updateHeroRangeDisplay()
                showFeedback("Fuel price set to $currSymbol${formatDecimal(p, 2)}/L")
                true
            } else {
                showFeedback("Enter a valid fuel price above 0", isAlert = true)
                false
            }
        }
    }

    private fun isWifiEnabled(): Boolean {
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
        return wm?.isWifiEnabled == true
    }

    private fun promptEnableWifi(
        actionType: PendingWifiActionType = PendingWifiActionType.NONE,
        onWifiReady: (() -> Unit)? = null
    ) {
        pendingWifiActionType = actionType
        pendingWifiAction = onWifiReady
        MaterialAlertDialogBuilder(this)
            .setTitle("Turn On Wi-Fi")
            .setMessage("Wi-Fi is currently turned off on your phone. To cast navigation maps to your motorcycle TFT cluster, Wi-Fi must be enabled.")
            .setPositiveButton("Turn On") { _, _ ->
                val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    try {
                        Intent(android.provider.Settings.Panel.ACTION_WIFI)
                    } catch (_: Exception) {
                        Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)
                    }
                } else {
                    Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)
                }
                try {
                    wifiSettingsLauncher.launch(intent)
                } catch (e: Exception) {
                    showFeedback("Unable to open Wi-Fi settings: ${e.message}", isAlert = true)
                }
            }
            .setNegativeButton("Cancel") { _, _ ->
                pendingWifiAction = null
                pendingWifiActionType = PendingWifiActionType.NONE
            }
            .setOnCancelListener {
                pendingWifiAction = null
                pendingWifiActionType = PendingWifiActionType.NONE
            }
            .show()
    }

    private fun ensureWifiEnabled(onReady: () -> Unit) {
        if (!isWifiEnabled()) {
            promptEnableWifi(PendingWifiActionType.NONE, onReady)
        } else {
            onReady()
        }
    }

    private fun startTftHudMirror() {
        if (!isWifiEnabled()) {
            promptEnableWifi(PendingWifiActionType.MIRROR_HUD) { startTftHudMirror() }
            return
        }
        val mirrorModeLabel = if (appSettings.tftMirrorMode == AppSettings.TFT_MODE_HUD) {
            "Cockpit HUD"
        } else {
            "800×480 Live Map (Maps-Only, Lock-Proof)"
        }
        TftWifiMirrorManager.getInstance(this).stopLocalDebugPreview()
        BikeBleForegroundService.startForTftCockpitMirror(this)
        showFeedback("Connecting to TFT Wi-Fi for $mirrorModeLabel...")
    }

    private fun checkLandscapeAndLaunchCast() {
        if (!isWifiEnabled()) {
            promptEnableWifi(PendingWifiActionType.LIVE_CAST) { checkLandscapeAndLaunchCast() }
            return
        }
        if (appSettings.isTftCastForceLandscapeEnabled && !android.provider.Settings.System.canWrite(this)) {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("Allow Auto-Landscape")
                .setMessage("To automatically rotate your screen and navigation apps into landscape during TFT Live Cast, NS4Z needs the 'Modify system settings' permission.")
                .setPositiveButton("Allow") { _, _ ->
                    try {
                        startActivity(
                            Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                                data = Uri.parse("package:$packageName")
                            }
                        )
                    } catch (_: Exception) {
                        launchTftScreenCapture()
                    }
                }
                .setNegativeButton("Continue Anyway") { _, _ ->
                    launchTftScreenCapture()
                }
                .show()
        } else {
            launchTftScreenCapture()
        }
    }

    private fun navigateToSavedQuickTarget(
        savedAddress: String,
        savedLat: Double,
        savedLng: Double,
        fallbackLabel: String
    ) {
        val cleanAddr = savedAddress.trim()
        val hasCoords = NavigationIntentLauncher.hasValidCoordinates(savedLat, savedLng)
        val label = if (cleanAddr.isNotBlank() && !cleanAddr.equals(fallbackLabel, ignoreCase = true)) {
            cleanAddr
        } else {
            fallbackLabel
        }
        val tftInput = if (hasCoords) {
            String.format(Locale.US, "%.6f,%.6f (%s)", savedLat, savedLng, label)
        } else {
            label
        }

        when (appSettings.primaryNavMode) {
            AppSettings.NAV_MODE_BLUETOOTH -> {
                if (appSettings.preferredNavApp == AppSettings.NAV_APP_WAZE &&
                    (cleanAddr.isBlank() || cleanAddr.equals(fallbackLabel, ignoreCase = true))
                ) {
                    try {
                        val favKey = if (fallbackLabel.equals("Work", ignoreCase = true)) "work" else "home"
                        startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse("waze://?favorite=$favKey&navigate=yes")).apply {
                                setPackage("com.waze")
                            }
                        )
                        return
                    } catch (_: Exception) {}
                }
                launchNavigationTo(
                    destination = if (cleanAddr.isNotBlank()) cleanAddr else label,
                    lat = if (hasCoords) savedLat else 0.0,
                    lng = if (hasCoords) savedLng else 0.0
                )
            }
            AppSettings.NAV_MODE_SCREEN_MIRROR -> {
                val mirrorDest = if (hasCoords) String.format(Locale.US, "%.6f,%.6f", savedLat, savedLng) else label
                onScreenMirroringClicked(destinationQuery = mirrorDest)
            }
            else -> {
                // Default: Open TFT Map (primary navigation engine)
                startTftRouteFromSharedInput(tftInput)
            }
        }
    }

    private fun onBluetoothMappingModeClicked(destinationQuery: String? = null) {
        val wifiMgr = TftWifiMirrorManager.getInstance(this)
        val mirrorState = wifiMgr.mirrorState.value
        val isStreaming = mirrorState.status != TftMirrorStatus.IDLE && mirrorState.status != TftMirrorStatus.ERROR

        appSettings.primaryNavMode = AppSettings.NAV_MODE_BLUETOOTH
        refreshPrimaryModeButtons()

        if (destinationQuery.isNullOrBlank() && isStreaming && mirrorState.source == TftMirrorSource.COCKPIT_HUD) {
            BikeBleForegroundService.stopTftMirror(this)
            showFeedback("Bluetooth HUD mirror stopped")
            return
        }

        if (isStreaming && mirrorState.source != TftMirrorSource.COCKPIT_HUD) {
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            appSettings.tftMirrorMode = AppSettings.TFT_MODE_HUD
            wifiMgr.switchHeadlessModeIfActive(AppSettings.TFT_MODE_HUD)
            if (mirrorState.source == TftMirrorSource.LIVE_SCREEN_CAST) {
                BikeBleForegroundService.dropMediaProjection(this, keepWifiMirror = true)
                wifiMgr.startPreferredHeadlessMirroring()
            }
        }

        BikeBleForegroundService.start(this)
        if (!destinationQuery.isNullOrBlank()) {
            launchNavigationTo(destinationQuery)
        } else {
            launchGoogleMapsRide()
        }
    }

    private fun onScreenMirroringClicked(destinationQuery: String? = null) {
        val wifiMgr = TftWifiMirrorManager.getInstance(this)
        val mirrorState = wifiMgr.mirrorState.value
        val isCasting = mirrorState.source == TftMirrorSource.LIVE_SCREEN_CAST &&
            mirrorState.status != TftMirrorStatus.IDLE &&
            mirrorState.status != TftMirrorStatus.ERROR

        if (isCasting && destinationQuery.isNullOrBlank()) {
            BikeBleForegroundService.stopTftMirror(this)
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            showFeedback("Live TFT screen mirroring stopped")
            return
        }

        pendingCastDestinationQuery = destinationQuery?.trim()?.takeIf { it.isNotBlank() }
        appSettings.primaryNavMode = AppSettings.NAV_MODE_SCREEN_MIRROR
        refreshPrimaryModeButtons()

        if (isCasting && !pendingCastDestinationQuery.isNullOrBlank()) {
            val dest = pendingCastDestinationQuery
            pendingCastDestinationQuery = null
            launchGoogleMapsForCastScreenFirst(dest)
            return
        }

        ensureWifiEnabled {
            val missingWifi = getMissingTftWifiPermissions()
            if (missingWifi.isNotEmpty()) {
                pendingTftWifiAction = { checkLandscapeAndLaunchCast() }
                tftWifiPermissionLauncher.launch(missingWifi.toTypedArray())
            } else {
                checkLandscapeAndLaunchCast()
            }
        }
    }

    private fun launchGoogleMapsForCastScreenFirst(destinationQuery: String?) {
        val dest = destinationQuery?.trim().orEmpty()
        if (dest.isNotEmpty()) {
            val twoWheelerMode = if (appSettings.isTwoWheelerMode) "l" else "d"
            val targetUri = if (appSettings.preferredNavApp == AppSettings.NAV_APP_WAZE) {
                "waze://?q=${Uri.encode(dest)}&navigate=yes"
            } else {
                "google.navigation:q=${Uri.encode(dest)}&mode=$twoWheelerMode"
            }
            val pkg = if (appSettings.preferredNavApp == AppSettings.NAV_APP_WAZE) "com.waze" else "com.google.android.apps.maps"
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUri)).apply {
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            }
            try {
                startActivity(intent)
                return
            } catch (_: Exception) {}
        }
        proceedWithGoogleMapsLaunch()
    }

    private fun refreshPrimaryModeButtons(theme: CockpitTheme = currentTheme, updateMeta: Boolean = true) {
        val wifiMgr = TftWifiMirrorManager.getInstance(this)
        val mirror = wifiMgr.mirrorState.value
        val active = mirror.status != TftMirrorStatus.IDLE && mirror.status != TftMirrorStatus.ERROR
        val selectedMode = when {
            active && mirror.source == TftMirrorSource.LIVE_SCREEN_CAST -> AppSettings.NAV_MODE_SCREEN_MIRROR
            active && mirror.source == TftMirrorSource.COCKPIT_HUD -> AppSettings.NAV_MODE_BLUETOOTH
            active && mirror.source == TftMirrorSource.LIVE_MAP -> AppSettings.NAV_MODE_TFT_MAP
            else -> appSettings.primaryNavMode
        }

        val styleKey = "$selectedMode:${theme.primaryColor}:${theme.onPrimaryColor}:${theme.subtleColor}:${theme.cardColor}:${theme.cardBorderColor}:${theme.accentColor}:${theme.textPrimaryColor}:${theme.textSecondaryColor}"
        if (styleKey != lastPrimaryModeStyleKey) {
            lastPrimaryModeStyleKey = styleKey

            fun stylePrimary(btn: MaterialButton) {
                btn.backgroundTintList = ColorStateList.valueOf(theme.primaryColor)
                btn.strokeWidth = 0
                btn.setTextColor(theme.onPrimaryColor)
                btn.iconTint = ColorStateList.valueOf(theme.onPrimaryColor)
            }

            fun styleSecondary(btn: MaterialButton, subtleHighlight: Boolean) {
                btn.backgroundTintList = ColorStateList.valueOf(if (subtleHighlight) theme.subtleColor else theme.cardColor)
                btn.strokeWidth = dpToPx(1)
                btn.strokeColor = ColorStateList.valueOf(if (subtleHighlight) theme.primaryColor else theme.cardBorderColor)
                val fg = if (subtleHighlight) theme.accentColor else theme.textPrimaryColor
                btn.setTextColor(fg)
                btn.iconTint = ColorStateList.valueOf(if (subtleHighlight) theme.accentColor else theme.textSecondaryColor)
            }

            if (selectedMode == AppSettings.NAV_MODE_BLUETOOTH) {
                stylePrimary(binding.tabCockpit.btnModeBluetoothMap)
            } else {
                styleSecondary(binding.tabCockpit.btnModeBluetoothMap, subtleHighlight = false)
            }

            // 2) TFT Mapping stays prominent when default/active; subtle border when temporarily switched
            if (selectedMode == AppSettings.NAV_MODE_TFT_MAP) {
                stylePrimary(binding.tabCockpit.btnToggleTftHudMirror)
            } else {
                styleSecondary(binding.tabCockpit.btnToggleTftHudMirror, subtleHighlight = true)
            }

            if (selectedMode == AppSettings.NAV_MODE_SCREEN_MIRROR) {
                stylePrimary(binding.tabCockpit.btnCastLiveScreen)
            } else {
                styleSecondary(binding.tabCockpit.btnCastLiveScreen, subtleHighlight = false)
            }
        }

        if (updateMeta) {
            val metaText = when (selectedMode) {
                AppSettings.NAV_MODE_BLUETOOTH -> "BLE TBT active • Streams turn-by-turn arrows from Google Maps"
                AppSettings.NAV_MODE_SCREEN_MIRROR -> "Mirror active • Casts phone screen directly to TFT cluster"
                else -> "Open TFT Map active • Streams 800×480 live GPS map even locked"
            }
            setTextIfChanged(binding.tabCockpit.tvTftWifiMeta, metaText)
        }
    }

    private fun launchTftScreenCapture() {
        val mpm = getSystemService(android.media.projection.MediaProjectionManager::class.java)
        if (mpm == null) {
            showFeedback("Screen capture unsupported on this device", isAlert = true)
            return
        }
        try {
            val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                mpm.createScreenCaptureIntent(
                    android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay()
                )
            } else {
                mpm.createScreenCaptureIntent()
            }
            tftScreenCaptureLauncher.launch(captureIntent)
        } catch (e: Exception) {
            showFeedback("Unable to start screen capture: ${e.message}", isAlert = true)
        }
    }

    private fun getMissingBlePermissions(): List<String> {
        val required = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            required.add(Manifest.permission.BLUETOOTH_SCAN)
            required.add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            required.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return required.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
    }

    private fun getMissingTftWifiPermissions(): List<String> {
        val required = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            required.add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }
        return required.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
    }

    private fun getMissingPermissions(): List<String> {
        val required = getMissingBlePermissions().toMutableList()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            required.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                required.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED) {
                required.add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
        }
        return required
    }

    private fun getMissingTelephonyPermissions(): List<String> {
        val required = mutableListOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.SEND_SMS,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ANSWER_PHONE_CALLS
        )
        return required.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestTelephonyAndClusterPermissions() {
        val missing = getMissingTelephonyPermissions()
        if (missing.isEmpty()) {
            showFeedback("All Call Log, Contacts, Dialback, SMS & POI permissions granted")
            bleManager.syncPhonebookAndCalls()
            bleManager.dispatchPlaylistInfoOnBle()
            updateTelephonyPermissionsUi()
        } else {
            telephonyPermissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun updateTelephonyPermissionsUi() {
        val missing = getMissingTelephonyPermissions()
        if (missing.isEmpty()) {
            binding.tabSettings.tvTelephonyPermsStatus.text = "All Granted (Favs, Recents, Dialback, SMS, POI GPS)"
            binding.tabSettings.tvTelephonyPermsStatus.setTextColor(ContextCompat.getColor(this, R.color.mint_accent))
        } else {
            val shortNames = missing.joinToString(", ") { it.substringAfterLast('.') }
            binding.tabSettings.tvTelephonyPermsStatus.text = "Tap to grant: $shortNames"
            binding.tabSettings.tvTelephonyPermsStatus.setTextColor(ContextCompat.getColor(this, R.color.amber_accent))
        }
    }

    private fun updateSmsRejectUi() {
        binding.tabSettings.switchSmsReject.isChecked = appSettings.isSmsRejectEnabled
        val msg = appSettings.smsRejectMessage.trim().ifBlank { com.pulsarnav.app.data.AppSettings.DEFAULT_REJECT_SMS_TEMPLATE }
        binding.tabSettings.tvSmsRejectSummary.text = if (appSettings.isSmsRejectEnabled) {
            "Reply: \"$msg\""
        } else {
            "Off (Template: \"$msg\")"
        }
    }

    private fun showEditSmsRejectTemplateDialog() {
        val currentMsg = appSettings.smsRejectMessage.trim().ifBlank { com.pulsarnav.app.data.AppSettings.DEFAULT_REJECT_SMS_TEMPLATE }
        showM3FormBottomSheet(
            icon = "💬",
            title = "Call Reject Auto-Reply",
            subtitle = "Sent when rejecting an incoming call from cluster switchgear (max 160 chars)",
            fields = listOf(
                M3FormFieldSpec(
                    hint = "Auto-reply SMS template",
                    initialText = currentMsg,
                    minLines = 2
                )
            ),
            primaryLabel = "Save Template"
        ) { values, _ ->
            val text = values.firstOrNull().orEmpty()
            if (text.isNotEmpty()) {
                appSettings.smsRejectMessage = text.take(160)
                updateSmsRejectUi()
                showFeedback("Reject-with-SMS template saved")
                true
            } else {
                showFeedback("Template cannot be empty", isAlert = true)
                false
            }
        }
    }

    private fun updateHardwareReadinessUi() {
        val btAdapter = (getSystemService(BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        val isBtOn = btAdapter?.isEnabled == true
        val isGpsOn = isDeviceLocationEnabled()
        val isGpsRequiredForBle = Build.VERSION.SDK_INT < Build.VERSION_CODES.S

        val missingBle = getMissingBlePermissions()
        val hasBlePerms = missingBle.isEmpty()
        val hasPerms = getMissingPermissions().isEmpty()

        binding.chipBtWarning.visibility = if (!isBtOn) View.VISIBLE else View.GONE
        binding.chipGpsWarning.visibility = if (!isGpsOn) View.VISIBLE else View.GONE
        binding.chipPermWarning.visibility = if (!hasPerms) View.VISIBLE else View.GONE

        val isConnected = bleManager.connectionState.value is BleConnectionState.Connected
        if (!isConnected) {
            when {
                !hasBlePerms -> {
                    binding.tabCockpit.tvSubStatus.text = "Permissions needed: Tap PERMS above"
                    binding.tabCockpit.tvSubStatus.setTextColor(ContextCompat.getColor(this, R.color.amber_accent))
                }
                !isBtOn && isGpsRequiredForBle && !isGpsOn -> {
                    binding.tabCockpit.tvSubStatus.text = "Turn ON Bluetooth & GPS in Quick Settings"
                    binding.tabCockpit.tvSubStatus.setTextColor(ContextCompat.getColor(this, R.color.amber_accent))
                }
                !isBtOn -> {
                    binding.tabCockpit.tvSubStatus.text = "Turn ON Bluetooth in Quick Settings"
                    binding.tabCockpit.tvSubStatus.setTextColor(ContextCompat.getColor(this, R.color.amber_accent))
                }
                isGpsRequiredForBle && !isGpsOn -> {
                    binding.tabCockpit.tvSubStatus.text = "Turn ON Location (GPS) in Quick Settings"
                    binding.tabCockpit.tvSubStatus.setTextColor(ContextCompat.getColor(this, R.color.amber_accent))
                }
                else -> {
                    binding.tabCockpit.tvSubStatus.text = if (bleManager.isAutoConnectEnabled) {
                        "Auto-connect active • waiting for bike"
                    } else {
                        "Auto-connect paused • tap Scan to connect"
                    }
                    binding.tabCockpit.tvSubStatus.setTextColor(currentTheme.textTertiaryColor)
                }
            }
        }
    }

    private fun checkAndStartScan(silent: Boolean = false) {
        val btAdapter = (getSystemService(BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        val isBtOn = btAdapter?.isEnabled == true
        val locManager = getSystemService(LOCATION_SERVICE) as? LocationManager
        val isGpsOn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            locManager?.isLocationEnabled == true
        } else {
            locManager?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true
        }
        val isGpsRequiredForBle = Build.VERSION.SDK_INT < Build.VERSION_CODES.S

        updateHardwareReadinessUi()

        val missingBle = getMissingBlePermissions()
        val btGranted = missingBle.isEmpty()
        if (!btGranted) {
            if (!silent) {
                showFeedback("Grant required permissions to connect to your bike console", isAlert = true)
                permissionLauncher.launch(getMissingPermissions().toTypedArray())
            }
            return
        }

        if (!isBtOn) {
            if (!silent) {
                showFeedback("Bluetooth is OFF. Turn ON Bluetooth to scan for your bike console.", isAlert = true)
                try {
                    startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                } catch (_: Exception) {}
            }
            return
        }

        if (isGpsRequiredForBle && !isGpsOn) {
            if (!silent) {
                showFeedback("Location (GPS) is OFF. Android requires Location to scan for Bluetooth devices.", isAlert = true)
                try {
                    startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                } catch (_: Exception) {}
            }
            return
        }

        bleManager.startAutoConnect(force = !silent)
    }

    @SuppressLint("InflateParams")
    private fun showVehicleSetupBottomSheet() {
        val sheet = BottomSheetDialog(this, R.style.ObsidianBottomSheetDialog)
        val sheetView = layoutInflater.inflate(R.layout.bottom_sheet_vehicle_setup, null)
        sheet.setContentView(sheetView)

        val spinnerCountry = sheetView.findViewById<Spinner>(R.id.spinnerCountry)
        val btnNavGmaps = sheetView.findViewById<MaterialButton>(R.id.btnNavGoogleMaps)
        val btnNavWaze = sheetView.findViewById<MaterialButton>(R.id.btnNavWaze)
        val tvPreviewTitle = sheetView.findViewById<TextView>(R.id.tvPreviewTitle)
        val tvPreviewEngine = sheetView.findViewById<TextView>(R.id.tvPreviewEngine)
        val tvPreviewFrontTire = sheetView.findViewById<TextView>(R.id.tvPreviewFrontTire)
        val tvPreviewRearTire = sheetView.findViewById<TextView>(R.id.tvPreviewRearTire)
        val tvPreviewTank = sheetView.findViewById<TextView>(R.id.tvPreviewTank)
        val tvPreviewSos = sheetView.findViewById<TextView>(R.id.tvPreviewSos)
        val btnSave = sheetView.findViewById<MaterialButton>(R.id.btnSaveVehicleSetup)

        btnSave?.backgroundTintList = ColorStateList.valueOf(currentTheme.primaryColor)
        btnSave?.setTextColor(currentTheme.onPrimaryColor)

        // Setup Country Spinner
        val countryNames = VehicleCatalog.COUNTRIES.map {
            "${it.labelTag} ${it.name} (SOS: ${it.sosNumber})"
        }
        val countryAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, countryNames)
        spinnerCountry?.adapter = countryAdapter

        val activeCountryIndex = VehicleCatalog.COUNTRIES.indexOfFirst {
            it.code.equals(appSettings.selectedCountryCode, ignoreCase = true)
        }.coerceAtLeast(0)
        spinnerCountry?.setSelection(activeCountryIndex)

        // Setup Nav App Selection
        var selectedNavApp = appSettings.preferredNavApp
        fun updateNavAppButtons() {
            if (selectedNavApp == AppSettings.NAV_APP_WAZE) {
                btnNavWaze?.backgroundTintList = ColorStateList.valueOf(currentTheme.subtleColor)
                btnNavWaze?.setTextColor(currentTheme.accentColor)
                btnNavWaze?.strokeColor = ColorStateList.valueOf(currentTheme.accentColor)

                btnNavGmaps?.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.surface_card))
                btnNavGmaps?.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
                btnNavGmaps?.strokeColor = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.surface_border))
            } else {
                btnNavGmaps?.backgroundTintList = ColorStateList.valueOf(currentTheme.subtleColor)
                btnNavGmaps?.setTextColor(currentTheme.accentColor)
                btnNavGmaps?.strokeColor = ColorStateList.valueOf(currentTheme.accentColor)

                btnNavWaze?.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.surface_card))
                btnNavWaze?.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
                btnNavWaze?.strokeColor = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.surface_border))
            }
        }
        updateNavAppButtons()

        btnNavGmaps?.setOnClickListener {
            provideHapticFeedback()
            selectedNavApp = AppSettings.NAV_APP_GOOGLE_MAPS
            updateNavAppButtons()
        }

        btnNavWaze?.setOnClickListener {
            provideHapticFeedback()
            selectedNavApp = AppSettings.NAV_APP_WAZE
            updateNavAppButtons()
        }

        // Function to refresh the live NS400Z preview card
        fun refreshPreview() {
            val cIdx = (spinnerCountry?.selectedItemPosition ?: 0).coerceIn(0, VehicleCatalog.COUNTRIES.lastIndex)
            val country = VehicleCatalog.COUNTRIES[cIdx]
            val model = VehicleCatalog.NS400Z
            val bikeDisplayName = VehicleCatalog.getLocalizedBikeName(model, country)

            tvPreviewTitle?.text = "$bikeDisplayName Specs Preview"
            tvPreviewTitle?.setTextColor(currentTheme.accentColor)
            tvPreviewEngine?.text = model.engineSpec
            tvPreviewFrontTire?.text = "${model.coldTireFrontPsiSolo} PSI (Solo) • ${model.coldTireFrontPsiPillion} PSI (Pillion)\n${model.tireFrontSize}"
            tvPreviewRearTire?.text = "${model.coldTireRearPsiSolo} PSI (Solo) • ${model.coldTireRearPsiPillion} PSI (Pillion)\n${model.tireRearSize}"
            tvPreviewTank?.text = "${model.tankCapacityLiters} L (Reserve: ${model.reserveCapacityLiters} L)"
            tvPreviewSos?.text = "${country.sosNumber} (${country.name} SOS)"
        }

        val listener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p0: AdapterView<*>?, p1: View?, p2: Int, p3: Long) {
                refreshPreview()
            }
            override fun onNothingSelected(p0: AdapterView<*>?) {}
        }
        spinnerCountry?.onItemSelectedListener = listener
        refreshPreview()

        btnSave?.setOnClickListener {
            provideHapticFeedback()
            val cIdx = (spinnerCountry?.selectedItemPosition ?: 0).coerceIn(0, VehicleCatalog.COUNTRIES.lastIndex)
            val country = VehicleCatalog.COUNTRIES[cIdx]
            val model = VehicleCatalog.NS400Z

            appSettings.applyBikeAndCountrySelection(model.id, country.code)
            appSettings.preferredNavApp = selectedNavApp

            updateHeroRangeDisplay()
            updateBikeInfoDisplay()
            updateQuickNavButtons()
            updateNavAppSelectionUi()
            val bikeDisplayName = VehicleCatalog.getLocalizedBikeName(model, country)
            showFeedback("Configured for $bikeDisplayName (${country.name})")
            sheet.dismiss()
        }

        sheet.show()
    }

    private fun observeBleState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                bleManager.connectionState.collectLatest { state ->
                syncStatusDotPulses(state)
                when (state) {
                    is BleConnectionState.Disconnected -> {
                        binding.tabCockpit.viewStatusDot.backgroundTintList = ColorStateList.valueOf(currentTheme.accentColor)
                        binding.tabCockpit.tvConnectionStatus.text = "Disconnected"
                        binding.tabCockpit.tvConnectionStatus.setTextColor(currentTheme.textPrimaryColor)
                        binding.tabCockpit.tvSubStatus.text = if (bleManager.isAutoConnectEnabled) {
                            "Auto-connect active • waiting for bike"
                        } else {
                            "Auto-connect paused • tap Scan to connect"
                        }
                        binding.tabCockpit.tvSubStatus.setTextColor(currentTheme.textSecondaryColor)
                        binding.tabCockpit.btnScan.text = "Scan"
                        binding.tabCockpit.btnScan.backgroundTintList = ColorStateList.valueOf(currentTheme.primaryColor)
                        binding.tabCockpit.btnScan.setTextColor(currentTheme.onPrimaryColor)
                        setVisibleAnimated(binding.tabCockpit.layoutDeviceList, bleManager.discoveredBikes.value.isNotEmpty())

                        binding.viewTopConnectionDot.backgroundTintList = ContextCompat.getColorStateList(this@MainActivity, R.color.status_disconnected)
                        binding.tvTopConnectionStatus.text = "OFFLINE"
                        binding.tvTopConnectionStatus.setTextColor(currentTheme.textTertiaryColor)
                    }
                    is BleConnectionState.Scanning -> {
                        binding.tabCockpit.viewStatusDot.backgroundTintList = ContextCompat.getColorStateList(this@MainActivity, R.color.status_scanning)
                        binding.tabCockpit.tvConnectionStatus.text = "Searching for bike..."
                        binding.tabCockpit.tvConnectionStatus.setTextColor(currentTheme.textPrimaryColor)
                        binding.tabCockpit.tvSubStatus.text = "Auto-scanning • ensure bike ignition is ON"
                        binding.tabCockpit.tvSubStatus.setTextColor(currentTheme.textSecondaryColor)
                        binding.tabCockpit.btnScan.text = "Stop"
                        binding.tabCockpit.btnScan.backgroundTintList = ColorStateList.valueOf(currentTheme.primaryColor)
                        binding.tabCockpit.btnScan.setTextColor(currentTheme.onPrimaryColor)
                        setVisibleAnimated(binding.tabCockpit.layoutDeviceList, bleManager.discoveredBikes.value.isNotEmpty())

                        binding.viewTopConnectionDot.backgroundTintList = ContextCompat.getColorStateList(this@MainActivity, R.color.status_scanning)
                        binding.tvTopConnectionStatus.text = "SEARCHING"
                        binding.tvTopConnectionStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_scanning))
                    }
                    is BleConnectionState.Connecting -> {
                        binding.tabCockpit.viewStatusDot.backgroundTintList = ContextCompat.getColorStateList(this@MainActivity, R.color.status_scanning)
                        binding.tabCockpit.tvConnectionStatus.text = "Connecting..."
                        binding.tabCockpit.tvConnectionStatus.setTextColor(currentTheme.textPrimaryColor)
                        binding.tabCockpit.tvSubStatus.text = state.deviceName
                        binding.tabCockpit.tvSubStatus.setTextColor(currentTheme.textSecondaryColor)
                        binding.tabCockpit.btnScan.text = "Cancel"
                        binding.tabCockpit.btnScan.backgroundTintList = ColorStateList.valueOf(currentTheme.subtleColor)
                        binding.tabCockpit.btnScan.setTextColor(currentTheme.accentColor)

                        binding.viewTopConnectionDot.backgroundTintList = ContextCompat.getColorStateList(this@MainActivity, R.color.status_scanning)
                        binding.tvTopConnectionStatus.text = "CONNECTING"
                        binding.tvTopConnectionStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_scanning))
                    }
                    is BleConnectionState.Connected -> {
                        BikeBleForegroundService.start(this@MainActivity)
                        binding.tabCockpit.viewStatusDot.backgroundTintList = ContextCompat.getColorStateList(this@MainActivity, R.color.status_connected)
                        binding.tabCockpit.tvConnectionStatus.text = "Connected (TFT) • ${state.deviceName}"
                        binding.tabCockpit.tvConnectionStatus.setTextColor(currentTheme.textPrimaryColor)
                        binding.tabCockpit.tvSubStatus.text = "NS400Z TFT synced (${state.address})"
                        binding.tabCockpit.tvSubStatus.setTextColor(currentTheme.textSecondaryColor)
                        binding.tabCockpit.btnScan.text = "Disconnect"
                        binding.tabCockpit.btnScan.backgroundTintList = ColorStateList.valueOf(currentTheme.subtleColor)
                        binding.tabCockpit.btnScan.setTextColor(currentTheme.accentColor)
                        setVisibleAnimated(binding.tabCockpit.layoutDeviceList, false)
                        binding.tabSettings.btnSyncPhonebookCalls.visibility = View.VISIBLE

                        binding.viewTopConnectionDot.backgroundTintList = ContextCompat.getColorStateList(this@MainActivity, R.color.status_connected)
                        binding.tvTopConnectionStatus.text = "TFT CONNECTED"
                        binding.tvTopConnectionStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_connected))

                        recordSyncTime()
                    }
                    is BleConnectionState.Error -> {
                        binding.tabCockpit.viewStatusDot.backgroundTintList = ColorStateList.valueOf(currentTheme.accentColor)
                        binding.tabCockpit.tvConnectionStatus.text = state.message
                        binding.tabCockpit.btnScan.text = "Scan"
                        binding.tabCockpit.btnScan.backgroundTintList = ColorStateList.valueOf(currentTheme.primaryColor)
                        binding.tabCockpit.btnScan.setTextColor(currentTheme.onPrimaryColor)

                        binding.viewTopConnectionDot.backgroundTintList = ContextCompat.getColorStateList(this@MainActivity, R.color.status_disconnected)
                        binding.tvTopConnectionStatus.text = "OFFLINE"
                        binding.tvTopConnectionStatus.setTextColor(currentTheme.textTertiaryColor)
                    }
                }
            }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                bleManager.discoveredBikes.collectLatest { bikes ->
                    updateDeviceList(bikes)
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                bleManager.lastSentPacket.collectLatest { packet ->
                    if (packet != null) {
                        val compactHex = DebugLogRepository.toCompactHex(packet, maxBytes = 12)
                        binding.tabSettings.tvPacketHex.text = "Last Frame (${packet.size}B): $compactHex • payload redacted"
                        binding.tabSettings.tvPacketDecoded.text = "Decoded: ${DebugLogRepository.summarizeBlePacket(packet)}"
                    } else {
                        binding.tabSettings.tvPacketHex.text = "Last BLE Packet: None"
                        binding.tabSettings.tvPacketDecoded.text = "Decoded: Waiting for BLE frame..."
                    }
                }
            }
        }
    }

    private fun observeTftWifiMirror() {
        val mirrorManager = TftWifiMirrorManager.getInstance(this)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                var lastTftDotRes = 0
                var lastHandshakeColorRes = 0
                var lastKeepScreenOn: Boolean? = null
                mirrorManager.mirrorState.collectLatest { mirror ->
                val active = mirror.status != TftMirrorStatus.IDLE && mirror.status != TftMirrorStatus.ERROR
                val dotRes = when (mirror.status) {
                    TftMirrorStatus.STREAMING, TftMirrorStatus.TCP_CONNECTED_IDLE -> R.color.status_connected
                    TftMirrorStatus.CONNECTING_WIFI, TftMirrorStatus.WIFI_CONNECTED_WAITING_TCP -> R.color.status_scanning
                    TftMirrorStatus.IDLE, TftMirrorStatus.ERROR -> R.color.status_disconnected
                }
                if (dotRes != lastTftDotRes) {
                    lastTftDotRes = dotRes
                    binding.tabCockpit.viewTftWifiDot.backgroundTintList = ContextCompat.getColorStateList(this@MainActivity, dotRes)
                }

                val targetSsid = mirror.ssid.ifBlank {
                    appSettings.tftWifiSsid.ifBlank {
                        TftPasswordGenerator.deriveDefaultSsid(bleManager.getConnectedClusterName(), appSettings.tftWifiVin)
                    }
                }
                setTextIfChanged(
                    binding.tabCockpit.tvTftWifiStatus,
                    when (mirror.status) {
                        TftMirrorStatus.IDLE -> "Idle • Target $targetSsid (800×480)"
                        TftMirrorStatus.CONNECTING_WIFI -> "Joining SoftAP $targetSsid..."
                        TftMirrorStatus.WIFI_CONNECTED_WAITING_TCP -> "Wi-Fi linked (${mirror.clusterHost}) • Waiting for TCP 5558"
                        TftMirrorStatus.TCP_CONNECTED_IDLE -> "Cluster TCP ready (${mirror.clusterHost}) • Idle"
                        TftMirrorStatus.STREAMING -> {
                            val modeLabel = when (mirror.source) {
                                TftMirrorSource.LIVE_MAP -> "Live Map"
                                TftMirrorSource.COCKPIT_HUD -> "HUD Mirror"
                                TftMirrorSource.LIVE_SCREEN_CAST -> "Live Cast"
                            }
                            String.format(
                                java.util.Locale.US,
                                "%s • %.1f fps • %s:%d",
                                modeLabel,
                                mirror.fps,
                                mirror.clusterHost,
                                com.pulsarnav.app.wifi.TftWifiProtocol.UDP_PORT
                            )
                        }
                        TftMirrorStatus.ERROR -> "Error • Check Wi-Fi / VIN config"
                    }
                )

                setTextIfChanged(
                    binding.tabCockpit.tvTftWifiMeta,
                    when {
                        !mirror.errorMessage.isNullOrBlank() -> mirror.errorMessage
                        active && mirror.framesSent > 0 -> {
                            val parkTag = if (mirror.isBikeStationary) "Stationary" else "Moving"
                            val touchTag = if (mirror.lastTouchInfo.isNotBlank()) " • ${mirror.lastTouchInfo}" else ""
                            "${mirror.framesSent} frames • ${mirror.lastFrameBytes}B (Q=${mirror.jpegQuality}) • $parkTag$touchTag"
                        }
                        else -> {
                            val credHint = if (appSettings.tftWifiVin.isNotBlank() || appSettings.tftWifiPassphrase.isNotBlank()) {
                                "SoftAP credentials saved for $targetSsid."
                            } else {
                                "Tap Config to enter VIN/WPA2 password or set orientation."
                            }
                            val prefLabel = when (appSettings.primaryNavMode) {
                                AppSettings.NAV_MODE_BLUETOOTH -> "1) Bluetooth Mapping (Google Maps BLE TBT)"
                                AppSettings.NAV_MODE_SCREEN_MIRROR -> "3) Screen Mirroring (Google Maps Cast First)"
                                else -> "2) TFT Mapping Default (Open TFT Map 800×480 • Lock-Proof)"
                            }
                            "$prefLabel. $credHint"
                        }
                    }
                )

                val isHandshaking = mirror.status == TftMirrorStatus.CONNECTING_WIFI ||
                    mirror.status == TftMirrorStatus.WIFI_CONNECTED_WAITING_TCP
                val handshakeVis = if (isHandshaking) View.VISIBLE else View.GONE
                if (binding.tabCockpit.progressTftHandshake.visibility != handshakeVis) {
                    binding.tabCockpit.progressTftHandshake.visibility = handshakeVis
                }
                if (isHandshaking) {
                    val handshakeColorRes = if (mirror.status == TftMirrorStatus.CONNECTING_WIFI) {
                        R.color.amber_accent
                    } else {
                        R.color.mint_accent
                    }
                    if (handshakeColorRes != lastHandshakeColorRes) {
                        lastHandshakeColorRes = handshakeColorRes
                        binding.tabCockpit.progressTftHandshake.setIndicatorColor(
                            ContextCompat.getColor(this@MainActivity, handshakeColorRes)
                        )
                    }
                }

                val isScreenCastActive = active && mirror.source == TftMirrorSource.LIVE_SCREEN_CAST
                val isHudActive = active && mirror.source == TftMirrorSource.COCKPIT_HUD
                val isLiveMapActive = active && mirror.source == TftMirrorSource.LIVE_MAP

                setTextIfChanged(
                    binding.tabCockpit.btnModeBluetoothMap,
                    when {
                        isHudActive -> "1) Bluetooth Mapping  •  Stop HUD Mirror"
                        isLiveMapActive || isScreenCastActive -> "1) Bluetooth Mapping  •  Switch to GMap BLE / HUD"
                        else -> "1) Bluetooth Mapping  •  Google Maps BLE TBT"
                    }
                )
                setTextIfChanged(
                    binding.tabCockpit.btnToggleTftHudMirror,
                    when {
                        isLiveMapActive -> "2) TFT Mapping (Active)  •  Tap to Stop Open TFT Map"
                        isScreenCastActive || isHudActive -> "2) TFT Mapping (Default)  •  Switch to Open TFT Map"
                        else -> "2) TFT Mapping (Default)  •  Open TFT Map (Lock-Proof)"
                    }
                )
                setTextIfChanged(
                    binding.tabCockpit.btnCastLiveScreen,
                    when {
                        isScreenCastActive -> "3) Screen Mirroring (Active)  •  Tap to Stop Cast"
                        isLiveMapActive || isHudActive -> "3) Screen Mirroring  •  Switch to GMap Cast First"
                        else -> "3) Screen Mirroring  •  Google Maps Cast (Opens GMap First)"
                    }
                )
                binding.tabCockpit.btnModeBluetoothMap.isEnabled = !isHandshaking
                binding.tabCockpit.btnToggleTftHudMirror.isEnabled = !isHandshaking
                binding.tabCockpit.btnCastLiveScreen.isEnabled = !isHandshaking
                refreshPrimaryModeButtons(updateMeta = false)

                val isLiveCast = active && mirror.source == TftMirrorSource.LIVE_SCREEN_CAST
                if (isLiveCast != lastKeepScreenOn) {
                    lastKeepScreenOn = isLiveCast
                    if (isLiveCast) {
                        wasLiveCastActive = true
                        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        if (wasLiveCastActive && requestedOrientation != android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                            wasLiveCastActive = false
                            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                        }
                    }
                }
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupTftAndLogDebugger() {
        val wifiMgr = TftWifiMirrorManager.getInstance(this)
        val dbg = binding.tabSettings.labsTftDebug

        attachTftTouchMapper(dbg.ivTftDebugPreview) { x, y ->
            val live = wifiMgr.mirrorState.value.status != TftMirrorStatus.IDLE &&
                wifiMgr.mirrorState.value.status != TftMirrorStatus.ERROR
            if (!wifiMgr.isLocalPreviewActiveFlow.value && !live) {
                showFeedback("Tap 'Start Preview' first to interact with the cluster")
                return@attachTftTouchMapper
            }
            wifiMgr.simulateClusterTouch(9, x, y)
            dbg.tvTftDbgTouchInfo.text = "Touch mapped @ ($x, $y) on 800×480"
        }

        dbg.btnTftDbgTogglePreview.setOnClickListener {
            provideHapticFeedback()
            if (wifiMgr.isLocalPreviewActiveFlow.value) {
                wifiMgr.stopLocalDebugPreview()
            } else {
                wifiMgr.startLocalDebugPreview()
                showFeedback("800×480 Local TFT Preview started")
            }
        }

        dbg.btnTftDbgFullscreen.setOnClickListener {
            provideHapticFeedback()
            if (!wifiMgr.isLocalPreviewActiveFlow.value &&
                wifiMgr.mirrorState.value.status == TftMirrorStatus.IDLE
            ) {
                wifiMgr.startLocalDebugPreview()
            }
            showFullscreenTftDebuggerDialog()
        }

        dbg.btnTftDbgNavV2Test.setOnClickListener {
            provideHapticFeedback()
            wifiMgr.runNavV2LoopbackDiagnostics()
            showFeedback("NAV_V2 loopback suite queued — check Log Console")
        }

        dbg.btnTftDbgRecenter.setOnClickListener {
            provideHapticFeedback()
            wifiMgr.startLocalDebugPreview()
            wifiMgr.simulateHandlebarRecenter()
        }

        dbg.btnTftDbgDaylight.setOnClickListener {
            provideHapticFeedback()
            wifiMgr.startLocalDebugPreview()
            val highContrast = wifiMgr.toggleDebugDaylightContrast()
            dbg.btnTftDbgDaylight.text = if (highContrast) "🌙 Night UI" else "☀ Daylight"
        }

        dbg.btnTftDbgMotion.setOnClickListener {
            provideHapticFeedback()
            wifiMgr.startLocalDebugPreview()
            val stationary = wifiMgr.toggleDebugStationaryMode()
            dbg.btnTftDbgMotion.text = if (stationary) "PARK ✓" else "RIDE ✓"
        }

        dbg.btnTftDbgHitboxes.setOnClickListener {
            provideHapticFeedback()
            wifiMgr.startLocalDebugPreview()
            val guides = wifiMgr.toggleDebugHitboxOverlay()
            dbg.btnTftDbgHitboxes.text = if (guides) "⊞ Guides ON" else "⊞ Guides"
        }

        // Yield smoothly back to outer NestedScrollView when inner log console cannot scroll in drag direction
        var lastLogTouchY = 0f
        dbg.scrollDebugLogs.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastLogTouchY = event.y
                    val canScroll = v.canScrollVertically(1) || v.canScrollVertically(-1)
                    v.parent?.requestDisallowInterceptTouchEvent(canScroll)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = event.y - lastLogTouchY
                    lastLogTouchY = event.y
                    val canConsume = when {
                        dy > 0f -> v.canScrollVertically(-1)
                        dy < 0f -> v.canScrollVertically(1)
                        else -> v.canScrollVertically(1) || v.canScrollVertically(-1)
                    }
                    v.parent?.requestDisallowInterceptTouchEvent(canConsume)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.parent?.requestDisallowInterceptTouchEvent(false)
            }
            false
        }

        val filterButtons = listOf(
            dbg.btnLogFilterAll to DebugFilter.ALL,
            dbg.btnLogFilterBle to DebugFilter.BLE,
            dbg.btnLogFilterWifi to DebugFilter.WIFI_NAV_V2,
            dbg.btnLogFilterCall to DebugFilter.TELEPHONY,
            dbg.btnLogFilterMaps to DebugFilter.MAPS,
            dbg.btnLogFilterSync to DebugFilter.SYNC,
            dbg.btnLogFilterErr to DebugFilter.ERRORS
        )
        for ((btn, filter) in filterButtons) {
            btn.setOnClickListener {
                provideHapticFeedback()
                activeDebugFilter = filter
                updateDebugFilterChipsUi()
                renderDebugLogsUi(DebugLogRepository.entries.value, forceRender = true)
            }
        }

        dbg.btnLogPauseResume.setOnClickListener {
            provideHapticFeedback()
            isDebugLogPaused = !isDebugLogPaused
            dbg.btnLogPauseResume.text = if (isDebugLogPaused) "▶ Resume" else "⏸ Pause"
            if (!isDebugLogPaused) {
                renderDebugLogsUi(DebugLogRepository.entries.value, forceRender = true)
            }
        }

        dbg.btnLogCopy.setOnClickListener {
            provideHapticFeedback()
            lifecycleScope.launch {
                val (count, payload) = withContext(Dispatchers.Default) {
                    val filtered = DebugLogRepository.filterEntries(DebugLogRepository.entries.value, activeDebugFilter)
                    val formatted = DebugLogRepository.formatLogsForExport(
                        filtered,
                        headerInfo = "${bleManager.getDebugDiagnosticsSummary()} • Model=NS400Z_TFT"
                    )
                    filtered.size to formatted
                }
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("NS4Z Logs", payload))
                showFeedback("Copied $count filtered log entries")
            }
        }

        dbg.btnLogShare.setOnClickListener {
            provideHapticFeedback()
            shareDebugLogText()
        }

        dbg.btnLogClear.setOnClickListener {
            provideHapticFeedback()
            DebugLogRepository.clear()
            renderDebugLogsUi(emptyList(), forceRender = true)
            showFeedback("Debug log buffer cleared")
        }

        dbg.btnRunSelfTests.setOnClickListener {
            provideHapticFeedback()
            showSelfTestSuiteDialog()
        }

        dbg.btnLabPennyWiseDiag.setOnClickListener {
            provideHapticFeedback()
            showPennyWiseDiagnosticsDialog()
        }

        suspend fun renderFrameIfVisible(
            frame: com.pulsarnav.app.wifi.TftDebugFrame?,
            mirrorState: com.pulsarnav.app.wifi.TftMirrorState,
            anyActive: Boolean,
            accountVisible: Boolean
        ) {
            if (frame != null && anyActive) {
                val fullscreenVisible = fullscreenTftDialog?.isShowing == true
                if (accountVisible && frame.frameIndex != lastDecodedFrameIndex) {
                    val targetSlot = (previewBitmapSlotIdx + 1) % previewBitmapSlots.size
                    val bmp = decodeSlotBitmap(frame, previewBitmapSlots, targetSlot)
                    if (bmp != null && isAccountTabVisible.value && !isDestroyed && !isFinishing) {
                        dbg.ivTftDebugPreview.setImageBitmap(bmp)
                        dbg.layoutTftDebugEmpty.visibility = View.GONE
                        previewBitmapSlotIdx = targetSlot
                        lastDecodedFrameIndex = frame.frameIndex
                    }
                }
                if (fullscreenVisible && frame.frameIndex != lastFullscreenFrameIndex) {
                    val targetFullSlot = (fullscreenBitmapSlotIdx + 1) % fullscreenBitmapSlots.size
                    val fullBmp = decodeSlotBitmap(frame, fullscreenBitmapSlots, targetFullSlot)
                    val ivFull = fullscreenTftImageView
                    if (fullBmp != null && ivFull != null && fullscreenTftDialog?.isShowing == true) {
                        ivFull.setImageBitmap(fullBmp)
                        fullscreenBitmapSlotIdx = targetFullSlot
                        lastFullscreenFrameIndex = frame.frameIndex
                    }
                }
                if (accountVisible || fullscreenVisible) {
                    val kb = frame.byteSize / 1024f
                    val motionBadge = if (mirrorState.isBikeStationary) "PARK" else "RIDE"
                    val metricsText = String.format(
                        Locale.US,
                        "%dx%d • %.1f KB / 30 KB • Q=%d • #%d • %s",
                        frame.width,
                        frame.height,
                        kb,
                        frame.quality,
                        frame.frameIndex,
                        motionBadge
                    )
                    if (accountVisible) {
                        dbg.tvTftDbgMetrics.text = metricsText
                        dbg.pbTftJpegBudget.progress =
                            frame.byteSize.coerceIn(0, TftWifiProtocol.UDP_MAX_JPEG_BYTES)
                    }
                    fullscreenTftMetricsView?.text = metricsText
                }
            } else if (!anyActive) {
                lastDecodedFrameIndex = -1L
                lastFullscreenFrameIndex = -1L
                dbg.layoutTftDebugEmpty.visibility = View.VISIBLE
                dbg.pbTftJpegBudget.progress = 0
                dbg.tvTftDbgMetrics.text = "800×480 • Idle • JPEG budget <= 30 KB"
            }
        }

        // Collect 800x480 TFT controls/stats and frame decodes independently so 1s FPS updates do not cancel bitmap decodes
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(
                        wifiMgr.mirrorState,
                        wifiMgr.isLocalPreviewActiveFlow
                    ) { mirrorState, localActive ->
                        mirrorState to localActive
                    }.collect { (mirrorState, localActive) ->
                        val liveWifi = mirrorState.status != TftMirrorStatus.IDLE &&
                            mirrorState.status != TftMirrorStatus.ERROR
                        val anyActive = liveWifi || localActive

                        dbg.btnTftDbgTogglePreview.text = when {
                            liveWifi -> "Live Wi-Fi Active"
                            localActive -> "⏹ Stop Preview"
                            else -> "▶ Start Preview"
                        }

                        dbg.tvTftDbgStatus.text = when {
                            liveWifi -> "LIVE WI-FI"
                            localActive -> "LOCAL PREVIEW"
                            else -> "IDLE"
                        }
                        dbg.tvTftDbgStatus.setTextColor(
                            if (anyActive) ContextCompat.getColor(this@MainActivity, R.color.status_connected)
                            else currentTheme.textSecondaryColor
                        )

                        val touchSummary = mirrorState.lastTouchInfo.ifBlank { "None" }
                        dbg.tvTftDbgTouchInfo.text = "Last Cluster Input: $touchSummary"
                        fullscreenTftTouchView?.text = "Input: $touchSummary"

                        if (!anyActive) {
                            renderFrameIfVisible(null, mirrorState, anyActive = false, accountVisible = isAccountTabVisible.value)
                        }
                    }
                }

                launch {
                    combine(
                        wifiMgr.latestDebugFrame,
                        isAccountTabVisible,
                        wifiMgr.isLocalPreviewActiveFlow
                    ) { frame, accountVisible, localActive ->
                        Triple(frame, accountVisible, localActive)
                    }.collectLatest { (frame, accountVisible, localActive) ->
                        val mirrorState = wifiMgr.mirrorState.value
                        val liveWifi = mirrorState.status != TftMirrorStatus.IDLE &&
                            mirrorState.status != TftMirrorStatus.ERROR
                        val anyActive = liveWifi || localActive
                        renderFrameIfVisible(frame, mirrorState, anyActive, accountVisible)
                    }
                }

                // Automatically refresh local 800x480 TFT bench whenever Labs sims / Maps / Call / Media change
                launch {
                    combine(
                        GoogleMapsNotificationListener.currentNavStep,
                        bleManager.simulatedNavStep,
                        bleManager.simulatedAlert,
                        callManager.callInfo
                    ) { _, _, _, _ -> Unit }.collectLatest {
                        if (wifiMgr.isLocalPreviewActiveFlow.value) {
                            wifiMgr.refreshDebugCockpitFrame()
                        }
                    }
                }

                // Collect live protocol & system logs + BLE diagnostics banner
                launch {
                    DebugLogRepository.entries.collectLatest { entries ->
                        renderDebugLogsUi(entries, forceRender = false)
                    }
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachTftTouchMapper(imageView: ImageView, onMappedTouch: (Int, Int) -> Unit) {
        val touchSlop = android.view.ViewConfiguration.get(imageView.context).scaledTouchSlop.toFloat()
        var downX = 0f
        var downY = 0f
        var movedBeyondSlop = false

        imageView.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    movedBeyondSlop = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!movedBeyondSlop &&
                        kotlin.math.hypot(event.x - downX, event.y - downY) > touchSlop
                    ) {
                        movedBeyondSlop = true
                    }
                    !movedBeyondSlop
                }
                MotionEvent.ACTION_UP -> {
                    if (movedBeyondSlop) return@setOnTouchListener false
                    val w = v.width
                    val h = v.height
                    if (w <= 0 || h <= 0 || event.x < 0f || event.x >= w || event.y < 0f || event.y >= h) {
                        return@setOnTouchListener false
                    }
                    val x = ((event.x / w.toFloat()) * TftWifiProtocol.TFT_WIDTH).roundToInt()
                        .coerceIn(0, TftWifiProtocol.TFT_WIDTH - 1)
                    val y = ((event.y / h.toFloat()) * TftWifiProtocol.TFT_HEIGHT).roundToInt()
                        .coerceIn(0, TftWifiProtocol.TFT_HEIGHT - 1)
                    provideHapticFeedback()
                    onMappedTouch(x, y)
                    v.performClick()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    movedBeyondSlop = true
                    false
                }
                else -> false
            }
        }
    }

    private suspend fun decodeSlotBitmap(
        frame: com.pulsarnav.app.wifi.TftDebugFrame,
        slots: Array<Bitmap?>,
        targetSlot: Int
    ): Bitmap? = withContext(Dispatchers.Default) {
        synchronized(previewDecodeLock) {
            val reusable = slots[targetSlot]
            val opts = BitmapFactory.Options().apply {
                inMutable = true
                inPreferredConfig = Bitmap.Config.ARGB_8888
                if (reusable != null && !reusable.isRecycled &&
                    reusable.width == frame.width && reusable.height == frame.height
                ) {
                    inBitmap = reusable
                }
            }
            val decoded = try {
                BitmapFactory.decodeByteArray(frame.jpegBytes, 0, frame.jpegBytes.size, opts)
            } catch (_: IllegalArgumentException) {
                opts.inBitmap = null
                BitmapFactory.decodeByteArray(frame.jpegBytes, 0, frame.jpegBytes.size, opts)
            }
            if (decoded != null) {
                slots[targetSlot] = decoded
            }
            decoded
        }
    }

    private fun showFullscreenTftDebuggerDialog() {
        fullscreenTftDialog?.dismiss()
        val wifiMgr = TftWifiMirrorManager.getInstance(this)
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.window?.setWindowAnimations(R.style.ObsidianDialogAnimation)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#080B10"))
            setPadding(dpToPx(12), dpToPx(12), dpToPx(12), dpToPx(12))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tvTitle = TextView(this).apply {
            text = "800×480 TFT LIVE BENCH"
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvTouch = TextView(this).apply {
            text = "Tap display to inspect touch (x,y)"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, dpToPx(8), 0)
        }
        val btnClose = MaterialButton(this).apply {
            text = "Close"
            insetTop = 0
            insetBottom = 0
            minWidth = 0
            minimumWidth = 0
            maxLines = 1
            setPadding(dpToPx(12), dpToPx(6), dpToPx(12), dpToPx(6))
            setTextColor(Color.WHITE)
            backgroundTintList = ColorStateList.valueOf(Color.parseColor("#1E293B"))
            setOnClickListener { dialog.dismiss() }
        }
        topBar.addView(tvTitle)
        topBar.addView(tvTouch)
        topBar.addView(btnClose)
        root.addView(topBar)

        val previewFrame = androidx.constraintlayout.widget.ConstraintLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply {
                topMargin = dpToPx(8)
                bottomMargin = dpToPx(8)
            }
        }
        val ivFull = ImageView(this).apply {
            id = View.generateViewId()
            scaleType = ImageView.ScaleType.FIT_XY
            setBackgroundColor(Color.parseColor("#0F172A"))
            layoutParams = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams(0, 0).apply {
                startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                endToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                topToTop = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                dimensionRatio = "5:3"
            }
        }
        previewFrame.addView(ivFull)
        root.addView(previewFrame)

        val tvMetrics = TextView(this).apply {
            text = binding.tabSettings.labsTftDebug.tvTftDbgMetrics.text
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, 0, dpToPx(6))
        }
        root.addView(tvMetrics)

        val actionBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        fun addBarBtn(label: String, onClick: () -> Unit) {
            val b = MaterialButton(this).apply {
                text = label
                textSize = 11f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                insetTop = 0
                insetBottom = 0
                minWidth = 0
                minimumWidth = 0
                minimumHeight = 0
                setPadding(dpToPx(4), 0, dpToPx(4), 0)
                setTextColor(Color.WHITE)
                backgroundTintList = ColorStateList.valueOf(Color.parseColor("#1E293B"))
                layoutParams = LinearLayout.LayoutParams(0, dpToPx(40), 1f).apply {
                    marginEnd = dpToPx(4)
                }
                setOnClickListener {
                    provideHapticFeedback()
                    onClick()
                }
            }
            actionBar.addView(b)
        }
        addBarBtn("Recenter") { wifiMgr.simulateHandlebarRecenter() }
        addBarBtn("Day/Night") { wifiMgr.toggleDebugDaylightContrast() }
        addBarBtn("Park/Ride") { wifiMgr.toggleDebugStationaryMode() }
        addBarBtn("Guides") { wifiMgr.toggleDebugHitboxOverlay() }
        addBarBtn("NAV_V2") { wifiMgr.runNavV2LoopbackDiagnostics() }
        root.addView(actionBar)

        attachTftTouchMapper(ivFull) { x, y ->
            wifiMgr.simulateClusterTouch(9, x, y)
            tvTouch.text = "Touch @ ($x, $y)"
        }

        // Seed currently cached frame asynchronously using the fullscreen bitmap pool
        wifiMgr.latestDebugFrame.value?.let { frame ->
            lifecycleScope.launch {
                val targetFullSlot = (fullscreenBitmapSlotIdx + 1) % fullscreenBitmapSlots.size
                val seeded = decodeSlotBitmap(frame, fullscreenBitmapSlots, targetFullSlot)
                if (seeded != null && dialog.isShowing && ivFull === fullscreenTftImageView) {
                    ivFull.setImageBitmap(seeded)
                    fullscreenBitmapSlotIdx = targetFullSlot
                    lastFullscreenFrameIndex = frame.frameIndex
                }
            }
        }

        fullscreenTftImageView = ivFull
        fullscreenTftMetricsView = tvMetrics
        fullscreenTftTouchView = tvTouch
        fullscreenTftDialog = dialog
        wifiMgr.setDebugPreviewVisible(true)

        dialog.setOnDismissListener {
            if (fullscreenTftDialog === dialog) {
                fullscreenTftDialog = null
                fullscreenTftImageView = null
                fullscreenTftMetricsView = null
                fullscreenTftTouchView = null
                lastFullscreenFrameIndex = -1L
                wifiMgr.setDebugPreviewVisible(isAccountTabVisible.value)
                if (!isAccountTabVisible.value && wifiMgr.isLocalPreviewActiveFlow.value) {
                    wifiMgr.stopLocalDebugPreview()
                }
            }
        }
        dialog.setContentView(root)
        dialog.show()
    }

    private fun updateDebugFilterChipsUi() {
        val theme = currentTheme
        val dbg = binding.tabSettings.labsTftDebug
        val chips = listOf(
            dbg.btnLogFilterAll to DebugFilter.ALL,
            dbg.btnLogFilterBle to DebugFilter.BLE,
            dbg.btnLogFilterWifi to DebugFilter.WIFI_NAV_V2,
            dbg.btnLogFilterCall to DebugFilter.TELEPHONY,
            dbg.btnLogFilterMaps to DebugFilter.MAPS,
            dbg.btnLogFilterSync to DebugFilter.SYNC,
            dbg.btnLogFilterErr to DebugFilter.ERRORS
        )
        for ((btn, filter) in chips) {
            val selected = activeDebugFilter == filter
            if (selected) {
                btn.backgroundTintList = ColorStateList.valueOf(theme.primaryColor)
                btn.strokeColor = ColorStateList.valueOf(theme.primaryColor)
                btn.setTextColor(theme.onPrimaryColor)
            } else {
                btn.backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
                btn.strokeColor = ColorStateList.valueOf(theme.cardBorderColor)
                btn.setTextColor(theme.textSecondaryColor)
            }
        }
    }

    private fun renderDebugLogsUi(entries: List<com.pulsarnav.app.debug.DebugLogEntry>, forceRender: Boolean) {
        if (!forceRender && !isAccountTabVisible.value) return
        val dbg = binding.tabSettings.labsTftDebug
        dbg.tvBleDiagBanner.text = bleManager.getDebugDiagnosticsSummary()
        val filterSnapshot = activeDebugFilter
        val errCount = DebugLogRepository.errorCount.value

        if (isDebugLogPaused && !forceRender) {
            dbg.tvDebugLogStats.text = "PAUSED • ${entries.size} total • $errCount err"
            return
        }

        renderLogJob?.cancel()
        renderLogJob = lifecycleScope.launch {
            val (statsText, formattedText) = withContext(Dispatchers.Default) {
                val filtered = DebugLogRepository.filterEntries(entries, filterSnapshot)
                val pauseTag = if (isDebugLogPaused) " • PAUSED" else ""
                val stats = "${filtered.size}/${entries.size} • $errCount err$pauseTag"
                val recent = if (filtered.size > 140) filtered.takeLast(140) else filtered
                val body = if (recent.isEmpty()) {
                    "No entries matching '${filterSnapshot.label}'. Trigger BLE, TFT preview, or NAV_V2 test."
                } else {
                    recent.joinToString("\n") { DebugLogRepository.formatEntryLine(it) }
                }
                stats to body
            }

            if (isDestroyed || isFinishing) return@launch
            dbg.tvDebugLogStats.text = statsText

            if (formattedText != lastRenderedLogText) {
                val isFirstRender = lastRenderedLogText == null
                val inner = dbg.scrollDebugLogs.getChildAt(0)
                val wasNearBottom = inner == null ||
                    !dbg.scrollDebugLogs.canScrollVertically(1) ||
                    (inner.bottom - (dbg.scrollDebugLogs.height + dbg.scrollDebugLogs.scrollY) < dpToPx(24))
                lastRenderedLogText = formattedText
                dbg.tvDebugLogOutput.text = formattedText

                // Only auto-scroll INSIDE scrollDebugLogs using focus-safe scrollTo() when user is already
                // pinned at bottom on an explicit log append — never call fullScroll(FOCUS_DOWN), which
                // hijacks focus up to outer scrollSettings and yanks the Account page to the bottom.
                if (!isFirstRender && !isDebugLogPaused && wasNearBottom) {
                    dbg.scrollDebugLogs.post {
                        val content = dbg.scrollDebugLogs.getChildAt(0) ?: return@post
                        val targetY = (content.height - dbg.scrollDebugLogs.height).coerceAtLeast(0)
                        dbg.scrollDebugLogs.scrollTo(0, targetY)
                    }
                }
            }
        }
    }

    private fun importPennyWiseFile(fileUri: Uri) {
        lastPennyWiseManualFileUri = fileUri
        val activityRef = java.lang.ref.WeakReference(this)
        pennyWiseSyncManager.importFromFileUri(fileUri) { outcome ->
            val act = activityRef.get() ?: return@importFromFileUri
            act.runOnUiThread {
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                act.handlePennyWiseSyncOutcome(outcome, isManualFile = true)
            }
        }
    }

    private fun launchPennyWiseFilePicker() {
        try {
            pennyWiseFilePicker.launch(arrayOf("*/*"))
        } catch (_: android.content.ActivityNotFoundException) {
            showFeedback("No file picker available on this device", isAlert = true)
        }
    }

    private fun handlePennyWiseSyncOutcome(
        outcome: com.pulsarnav.app.maintenance.PennyWiseSyncOutcome,
        isManualFile: Boolean
    ) {
        when (outcome) {
            is com.pulsarnav.app.maintenance.PennyWiseSyncOutcome.Imported -> {
                val msg = if (outcome.count > 0) {
                    "Pulled +${outcome.count} fuel ${if (outcome.count == 1) "entry" else "entries"} (${outcome.matched} matched / ${outcome.scanned} tx)"
                } else {
                    val reasons = buildList {
                        if (outcome.skippedExisting > 0) add("${outcome.skippedExisting} already logged")
                        if (outcome.skippedSeen > 0) add("${outcome.skippedSeen} baselined/seen")
                        if (outcome.skippedIgnored > 0) add("${outcome.skippedIgnored} ignored")
                    }.joinToString(", ")
                    if (outcome.matched == 0) {
                        "No Petrol/Fuel tx found in ${outcome.scanned} scanned"
                    } else if (reasons.isNotEmpty()) {
                        "Up to date: ${outcome.matched} fuel matched ($reasons)"
                    } else {
                        "PennyWise fuel log is up to date"
                    }
                }
                showFeedback(msg, isAlert = false)
            }
            is com.pulsarnav.app.maintenance.PennyWiseSyncOutcome.Baselined -> {
                showFeedback("Baseline set (${outcome.count} past fuel tx skipped)", isAlert = false)
                if (isManualFile && outcome.count > 0 && !pennyWiseSyncManager.syncState.value.importPastEntries) {
                    MaterialAlertDialogBuilder(this)
                        .setTitle("Historical Fuel Entries Found")
                        .setMessage("Found ${outcome.count} past Petrol/Fuel entries in ${outcome.fileName.ifBlank { "this backup" }}. Turn on 'Import past entries' to add them now, or keep them skipped so only future fills are logged.")
                        .setPositiveButton("Import Past Now") { _, _ ->
                            pennyWiseSyncManager.setImportPastEntries(true, triggerSync = false)
                            val savedUri = lastPennyWiseManualFileUri
                            if (savedUri != null) {
                                importPennyWiseFile(savedUri)
                            } else {
                                launchPennyWiseFilePicker()
                            }
                        }
                        .setNegativeButton("Keep Skipped", null)
                        .show()
                }
            }
            is com.pulsarnav.app.maintenance.PennyWiseSyncOutcome.Failed -> {
                showFeedback(outcome.reason, isAlert = true)
            }
            com.pulsarnav.app.maintenance.PennyWiseSyncOutcome.SkippedBusy -> {
                showFeedback("Sync already running...", isAlert = false)
            }
            com.pulsarnav.app.maintenance.PennyWiseSyncOutcome.SkippedUnconfigured -> {
                showFeedback("Pick a folder or tap Pull File", isAlert = false)
            }
            com.pulsarnav.app.maintenance.PennyWiseSyncOutcome.SkippedUnchanged -> {
                showFeedback("Backup unchanged since last check", isAlert = false)
            }
        }
    }

    private fun buildMonospaceReportView(text: String): View {
        val tv = TextView(this).apply {
            this.text = text
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 11f
            setTextColor(currentTheme.textPrimaryColor)
            setTextIsSelectable(true)
            val pad = dpToPx(16)
            setPadding(pad, dpToPx(12), pad, dpToPx(12))
        }
        return androidx.core.widget.NestedScrollView(this).apply {
            addView(tv)
        }
    }

    private fun showPennyWiseDiagnosticsDialog() {
        lifecycleScope.launch {
            val report = withContext(Dispatchers.IO) {
                pennyWiseSyncManager.buildDiagnosticsReport()
            }
            if (isFinishing || isDestroyed) return@launch
            MaterialAlertDialogBuilder(this@MainActivity)
                .setTitle("PennyWise Sync Diagnostics")
                .setView(buildMonospaceReportView(report))
                .setPositiveButton("Pull File") { _, _ ->
                    launchPennyWiseFilePicker()
                }
                .setNeutralButton("Copy") { _, _ ->
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("PennyWise Sync Diagnostics", report))
                    showFeedback("Sync diagnostics copied")
                }
                .setNegativeButton("Reset Cache") { _, _ ->
                    MaterialAlertDialogBuilder(this@MainActivity)
                        .setTitle("Reset Sync Cache?")
                        .setMessage("Clears last file signature, baseline flag, and seen IDs so the next Pull re-evaluates backups. Ignored IDs and existing Fuel Log entries are preserved.")
                        .setPositiveButton("Reset") { _, _ ->
                            pennyWiseSyncManager.resetSyncCache()
                            showFeedback("Sync cache reset — tap Pull Now or Pull File")
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
                .show()
        }
    }

    private fun showSelfTestSuiteDialog() {
        lifecycleScope.launch {
            val (checks, report) = withContext(Dispatchers.Default) {
                val results = com.pulsarnav.app.debug.DiagnosticTestSuite.runCoreSelfTests()
                val notifGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                val locGranted = ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                val btConnectGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                    ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                val pwState = pennyWiseSyncManager.syncState.value
                val envLines = listOf(
                    "Version: NS4Z ${com.pulsarnav.app.BuildConfig.VERSION_NAME} (${com.pulsarnav.app.BuildConfig.VERSION_CODE})",
                    "MAPS_API_KEY configured: ${com.pulsarnav.app.navigation.GoogleNavAvailability.isConfigured()}",
                    "Notifications: $notifGranted • Listener: ${isNotificationAccessGranted()}",
                    "Location: $locGranted • BT_CONNECT: $btConnectGranted",
                    "PennyWise folder: ${pwState.isConfigured} (${pwState.folderLabel})",
                    "BLE: ${bleManager.getDebugDiagnosticsSummary()}",
                    "Wi-Fi TFT: ${TftWifiMirrorManager.getInstance(this@MainActivity).mirrorState.value.status.name}"
                )
                val passCount = results.count { it.passed }
                val totalMs = results.sumOf { it.durationMs }
                DebugLogRepository.sync("SelfTest", "$passCount/${results.size} PASSED (${totalMs}ms)")
                for (r in results) {
                    if (!r.passed) {
                        DebugLogRepository.error("SelfTest", "FAIL ${r.id}: ${r.detail}")
                    }
                }
                results to com.pulsarnav.app.debug.DiagnosticTestSuite.formatReport(results, envLines)
            }
            if (isFinishing || isDestroyed) return@launch
            val passedCount = checks.count { it.passed }
            MaterialAlertDialogBuilder(this@MainActivity)
                .setTitle("Test Suite: $passedCount/${checks.size} Passed")
                .setView(buildMonospaceReportView(report))
                .setPositiveButton("Copy Report") { _, _ ->
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("NS4Z Test Suite Report", report))
                    showFeedback("Test suite report copied")
                }
                .setNegativeButton("Close", null)
                .show()
        }
    }

    private fun shareDebugLogText() {
        val entriesSnapshot = DebugLogRepository.entries.value
        val filterSnapshot = activeDebugFilter
        val header = "NS4Z v${com.pulsarnav.app.BuildConfig.VERSION_NAME} • Model=NS400Z_TFT • ${bleManager.getDebugDiagnosticsSummary()}"
        lifecycleScope.launch {
            try {
                val uri = withContext(Dispatchers.IO) {
                    val filtered = DebugLogRepository.filterEntries(entriesSnapshot, filterSnapshot)
                    val payload = DebugLogRepository.formatLogsForExport(filtered, headerInfo = header)
                    val dir = File(cacheDir, "debug_logs").apply { mkdirs() }
                    val logFile = File(dir, "ns4z-log.txt")
                    logFile.writeText(payload, Charsets.UTF_8)
                    FileProvider.getUriForFile(
                        this@MainActivity,
                        "${applicationContext.packageName}.fileprovider",
                        logFile
                    )
                }
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "NS4Z Diagnostic Log (${activeDebugFilter.label})")
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri("NS4Z Diagnostic Log", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(sendIntent, "Share NS4Z Diagnostic Log"))
            } catch (e: Exception) {
                showFeedback("Unable to open Share sheet: ${e.message}", isAlert = true)
            }
        }
    }

    private fun showTftWifiConfigDialog() {
        var configDialog: AlertDialog? = null
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = dpToPx(20)
            setPadding(pad, dpToPx(12), pad, 0)
        }

        if (!isWifiEnabled()) {
            val wifiWarningCard = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                val padH = dpToPx(12)
                val padV = dpToPx(8)
                setPadding(padH, padV, padH, padV)
                val amberColor = ContextCompat.getColor(this@MainActivity, R.color.amber_accent)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpToPx(8).toFloat()
                    setColor(ColorUtils.setAlphaComponent(amberColor, 35))
                    setStroke(dpToPx(1), amberColor)
                }
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dpToPx(12)) }
            }
            val tvWarn = android.widget.TextView(this).apply {
                text = "⚠️ Wi-Fi is turned off on your phone. Turn on Wi-Fi to connect and cast to your cluster."
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.amber_accent))
                layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val btnEnable = com.google.android.material.button.MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                text = "Turn On"
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.amber_accent))
                setOnClickListener {
                    configDialog?.dismiss()
                    promptEnableWifi(PendingWifiActionType.CONFIG_DIALOG) { showTftWifiConfigDialog() }
                }
            }
            wifiWarningCard.addView(tvWarn)
            wifiWarningCard.addView(btnEnable)
            container.addView(wifiWarningCard)
        }

        val infoText = android.widget.TextView(this).apply {
            text = "For Bajaj NS400Z / TFT clusters. Leave SSID blank to auto-use the connected PULSAR device name. If you enter your 17-char VIN, NS4Z derives the OEM SoftAP WPA2 password automatically."
            textSize = 12f
            setTextColor(currentTheme.textSecondaryColor)
        }
        container.addView(infoText)

        val etSsid = createThemedEditText("Custom Wi-Fi SSID (optional, e.g. PULSAR1854)").apply {
            setText(appSettings.tftWifiSsid)
        }
        container.addView(etSsid)

        val etVin = createThemedEditText("17-char Bike VIN (for auto WPA2 password)").apply {
            setText(appSettings.tftWifiVin)
        }
        container.addView(etVin)

        val etPass = createThemedEditText("Or manual WPA2 passphrase (optional)").apply {
            setText(appSettings.tftWifiPassphrase)
        }
        container.addView(etPass)

        val tvPreview = android.widget.TextView(this).apply {
            textSize = 11f
            setTextColor(currentTheme.accentColor)
            setPadding(0, dpToPx(8), 0, 0)
        }
        fun refreshPreview() {
            val vin = etVin.text.toString().trim()
            val manual = etPass.text.toString().trim()
            tvPreview.text = when {
                manual.isNotEmpty() -> "Using custom WPA2 passphrase (${manual.length} chars)"
                vin.isNotEmpty() -> "Derived OEM PSK: ${TftPasswordGenerator.deriveSoftApPassword(vin)}"
                else -> "Tip: Joining PULSAR Wi-Fi manually in Android Settings works without VIN too."
            }
        }
        refreshPreview()
        etVin.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { refreshPreview() }
        })
        etPass.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { refreshPreview() }
        })
        container.addView(tvPreview)

        val tvModeHeader = android.widget.TextView(this).apply {
            text = "Primary Map & Display Priority:"
            textSize = 12f
            setPadding(0, dpToPx(12), 0, dpToPx(4))
            setTextColor(currentTheme.textPrimaryColor)
        }
        container.addView(tvModeHeader)

        val rgMirrorMode = android.widget.RadioGroup(this).apply {
            orientation = android.widget.RadioGroup.VERTICAL
        }
        val rbBluetoothMap = android.widget.RadioButton(this).apply {
            text = "1) Bluetooth Mapping (Google Maps BLE TBT / Cockpit HUD)"
            setTextColor(currentTheme.textSecondaryColor)
            textSize = 12f
        }
        val rbLiveMap = android.widget.RadioButton(this).apply {
            text = "2) TFT Mapping (Default • Open TFT Map 800×480 • Lock-Proof)"
            setTextColor(currentTheme.textSecondaryColor)
            textSize = 12f
        }
        val rbScreenMirror = android.widget.RadioButton(this).apply {
            text = "3) Screen Mirroring (Last • Live Google Maps Cast)"
            setTextColor(currentTheme.textSecondaryColor)
            textSize = 12f
        }
        rgMirrorMode.addView(rbBluetoothMap)
        rgMirrorMode.addView(rbLiveMap)
        rgMirrorMode.addView(rbScreenMirror)
        when (appSettings.primaryNavMode) {
            AppSettings.NAV_MODE_BLUETOOTH -> rbBluetoothMap.isChecked = true
            AppSettings.NAV_MODE_SCREEN_MIRROR -> rbScreenMirror.isChecked = true
            else -> rbLiveMap.isChecked = true
        }
        container.addView(rgMirrorMode)

        val tvCastHeader = android.widget.TextView(this).apply {
            text = "Google Maps Screen Mirroring Layout:"
            textSize = 12f
            setPadding(0, dpToPx(10), 0, dpToPx(4))
            setTextColor(currentTheme.textPrimaryColor)
        }
        container.addView(tvCastHeader)

        val rgCastLayout = android.widget.RadioGroup(this).apply {
            orientation = android.widget.RadioGroup.VERTICAL
        }
        val rbCastFill = android.widget.RadioButton(this).apply {
            text = "Fill Fluid Viewport (Default • Crisp GMap Fill)"
            setTextColor(currentTheme.textSecondaryColor)
            textSize = 12f
        }
        val rbCastFit = android.widget.RadioButton(this).apply {
            text = "Fit Entire Screen (Uncropped Letterbox)"
            setTextColor(currentTheme.textSecondaryColor)
            textSize = 12f
        }
        val rbCastRot90 = android.widget.RadioButton(this).apply {
            text = "Auto-Panorama (Full 784px Top Strip)"
            setTextColor(currentTheme.textSecondaryColor)
            textSize = 12f
        }
        rgCastLayout.addView(rbCastFill)
        rgCastLayout.addView(rbCastFit)
        rgCastLayout.addView(rbCastRot90)
        when (appSettings.tftCastLayoutMode) {
            AppSettings.CAST_LAYOUT_FIT -> rbCastFit.isChecked = true
            AppSettings.CAST_LAYOUT_ROT90 -> rbCastRot90.isChecked = true
            else -> rbCastFill.isChecked = true
        }
        container.addView(rgCastLayout)

        val cbAutoOpenMaps = android.widget.CheckBox(this).apply {
            text = "Auto-open Google Maps when starting Live Cast"
            isChecked = appSettings.isTftCastAutoOpenMapsEnabled
            setTextColor(currentTheme.textSecondaryColor)
            textSize = 12f
            setPadding(0, dpToPx(8), 0, 0)
        }
        container.addView(cbAutoOpenMaps)

        val cbAlignLeft = android.widget.CheckBox(this).apply {
            text = "Reposition Cast to Left (Split Cockpit • Anti-Tachometer)"
            isChecked = appSettings.isTftCastAlignLeftEnabled
            setTextColor(currentTheme.textSecondaryColor)
            textSize = 12f
        }
        container.addView(cbAlignLeft)

        val canWriteRotation = android.provider.Settings.System.canWrite(this)
        val cbForceLandscape = android.widget.CheckBox(this).apply {
            text = if (canWriteRotation) {
                "Auto-lock phone to Landscape during Live Cast"
            } else {
                "Auto-lock phone to Landscape during Cast (tap to allow)"
            }
            isChecked = appSettings.isTftCastForceLandscapeEnabled
            setTextColor(currentTheme.textSecondaryColor)
            textSize = 12f
            setOnClickListener {
                if (isChecked && !android.provider.Settings.System.canWrite(this@MainActivity)) {
                    try {
                        startActivity(
                            Intent(
                                android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS,
                                Uri.parse("package:$packageName")
                            )
                        )
                    } catch (_: Exception) {}
                }
            }
        }
        container.addView(cbForceLandscape)

        val scrollWrapper = android.widget.ScrollView(this).apply {
            addView(container)
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("TFT Wi-Fi & Display Config")
            .setView(scrollWrapper)
            .setPositiveButton("Save") { _, _ ->
                appSettings.tftWifiSsid = etSsid.text.toString().trim()
                appSettings.tftWifiVin = etVin.text.toString().trim()
                appSettings.tftWifiPassphrase = etPass.text.toString().trim()
                val nextPrimaryMode = when {
                    rbBluetoothMap.isChecked -> AppSettings.NAV_MODE_BLUETOOTH
                    rbScreenMirror.isChecked -> AppSettings.NAV_MODE_SCREEN_MIRROR
                    else -> AppSettings.NAV_MODE_TFT_MAP
                }
                appSettings.primaryNavMode = nextPrimaryMode
                val nextMode = if (nextPrimaryMode == AppSettings.NAV_MODE_BLUETOOTH) {
                    AppSettings.TFT_MODE_HUD
                } else {
                    AppSettings.TFT_MODE_LIVE_MAP
                }
                appSettings.tftMirrorMode = nextMode
                appSettings.tftCastLayoutMode = when {
                    rbCastFit.isChecked -> AppSettings.CAST_LAYOUT_FIT
                    rbCastRot90.isChecked -> AppSettings.CAST_LAYOUT_ROT90
                    else -> AppSettings.CAST_LAYOUT_FILL
                }
                appSettings.isTftCastAutoOpenMapsEnabled = cbAutoOpenMaps.isChecked
                appSettings.isTftCastAlignLeftEnabled = cbAlignLeft.isChecked
                appSettings.isTftCastForceLandscapeEnabled = cbForceLandscape.isChecked
                TftWifiMirrorManager.getInstance(this).switchHeadlessModeIfActive(nextMode)
                refreshPrimaryModeButtons()
                if (!isWifiEnabled()) {
                    showFeedback("TFT settings saved • Remember to turn on Wi-Fi before casting", isAlert = true)
                } else {
                    showFeedback("TFT settings saved")
                }
            }
            .setNeutralButton("Clear Wi-Fi") { _, _ ->
                appSettings.tftWifiSsid = ""
                appSettings.tftWifiVin = ""
                appSettings.tftWifiPassphrase = ""
                showFeedback("TFT Wi-Fi credentials cleared")
            }
            .setNegativeButton("Cancel", null)
            .create()
            .also {
                configDialog = it
                it.show()
            }
    }

    private fun startTftRouteFromSharedInput(rawInput: String) {
        ensureLocationReadyForNavigation {
            showNavigationHubBottomSheet(initialInput = rawInput, autoStart = true)
        }
    }

    private fun showDestinationSearchAndRouteDialog() {
        ensureLocationReadyForNavigation {
            showNavigationHubBottomSheet()
        }
    }

    @SuppressLint("InflateParams")
    private fun showNavigationHubBottomSheet(initialInput: String? = null, autoStart: Boolean = false) {
        val mapEngine = TftNavigationMapEngine.getInstance(this)
        mapEngine.startLocationTracking()
        val dialog = BottomSheetDialog(this, R.style.ObsidianBottomSheetDialog)
        @Suppress("DEPRECATION")
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val sheetView = layoutInflater.inflate(R.layout.bottom_sheet_navigation_hub, null)
        dialog.setContentView(sheetView)

        val etInput = sheetView.findViewById<EditText>(R.id.etNavDestination)
        val pbSearch = sheetView.findViewById<ProgressBar>(R.id.pbNavSearch)
        val ivClear = sheetView.findViewById<ImageView>(R.id.ivNavClearInput)
        val ivVoiceSearch = sheetView.findViewById<ImageView>(R.id.ivNavVoiceSearch)
        val ivDismiss = sheetView.findViewById<ImageView>(R.id.ivDismissNavHub)
        val cardClipboard = sheetView.findViewById<MaterialCardView>(R.id.cardClipboardSuggestion)
        val tvClipboardLabel = sheetView.findViewById<TextView>(R.id.tvClipboardPinLabel)
        val tvClipboardAction = sheetView.findViewById<TextView>(R.id.tvClipboardRouteAction)
        val cardSearchResults = sheetView.findViewById<MaterialCardView>(R.id.cardSearchResults)
        val layoutSearchResults = sheetView.findViewById<LinearLayout>(R.id.layoutSearchResults)
        val layoutRecentSection = sheetView.findViewById<View>(R.id.layoutRecentSection)
        val cardPreview = sheetView.findViewById<MaterialCardView>(R.id.cardNavPreview)
        val pbResolving = sheetView.findViewById<ProgressBar>(R.id.pbNavResolving)
        val tvPreviewTitle = sheetView.findViewById<TextView>(R.id.tvNavPreviewTitle)
        val tvPreviewCoords = sheetView.findViewById<TextView>(R.id.tvNavPreviewCoords)
        val tvPreviewStats = sheetView.findViewById<TextView>(R.id.tvNavPreviewStats)
        val ivPreviewRouteMap = sheetView.findViewById<ImageView>(R.id.ivNavPreviewRouteMap)
        val btnVerifyInGoogleMaps = sheetView.findViewById<MaterialButton>(R.id.btnVerifyInGoogleMaps)
        val btnStart = sheetView.findViewById<MaterialButton>(R.id.btnStartTftRoute)
        val btnMaps = sheetView.findViewById<MaterialButton>(R.id.btnLaunchGoogleMaps)
        val btnScreenMirror = sheetView.findViewById<MaterialButton>(R.id.btnStartScreenMirrorRoute)
        val btnStop = sheetView.findViewById<MaterialButton>(R.id.btnStopTftRoute)
        val layoutRecentList = sheetView.findViewById<LinearLayout>(R.id.layoutRecentList)

        val theme = currentTheme
        sheetView.findViewById<View>(R.id.layoutNavHubRoot)?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            val r = dpToPx(24).toFloat()
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            setColor(theme.surfaceColor)
            setStroke(dpToPx(1), theme.cardBorderColor)
        }
        sheetView.findViewById<ImageView>(R.id.ivNavHubIcon)?.apply {
            backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
            imageTintList = ColorStateList.valueOf(theme.accentColor)
        }
        sheetView.findViewById<View>(R.id.layoutNavSearchBox)?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(14).toFloat()
            setColor(theme.cardColor)
            setStroke(dpToPx(1), theme.cardBorderColor)
        }
        etInput.setTextColor(theme.textPrimaryColor)
        etInput.setHintTextColor(theme.textSecondaryColor)
        ivVoiceSearch?.imageTintList = ColorStateList.valueOf(theme.accentColor)
        cardClipboard?.apply {
            setCardBackgroundColor(theme.subtleColor)
            strokeColor = theme.borderColor
        }
        tvClipboardLabel?.setTextColor(theme.textPrimaryColor)
        tvClipboardAction?.setTextColor(theme.accentColor)
        cardSearchResults?.apply {
            setCardBackgroundColor(theme.cardColor)
            strokeColor = theme.cardBorderColor
        }
        cardPreview.setCardBackgroundColor(theme.cardColor)
        cardPreview.strokeColor = theme.cardBorderColor
        tvPreviewCoords?.setTextColor(theme.textSecondaryColor)
        btnVerifyInGoogleMaps?.apply {
            strokeColor = ColorStateList.valueOf(theme.cardBorderColor)
            setTextColor(theme.textSecondaryColor)
            iconTint = ColorStateList.valueOf(theme.textSecondaryColor)
        }
        btnStart.backgroundTintList = ColorStateList.valueOf(theme.primaryColor)
        btnStart.setTextColor(theme.onPrimaryColor)
        btnStart.iconTint = ColorStateList.valueOf(theme.onPrimaryColor)
        btnMaps.strokeColor = ColorStateList.valueOf(theme.cardBorderColor)
        btnMaps.setTextColor(theme.textPrimaryColor)
        btnMaps.iconTint = ColorStateList.valueOf(theme.textSecondaryColor)
        btnScreenMirror.strokeColor = ColorStateList.valueOf(theme.cardBorderColor)
        btnScreenMirror.setTextColor(theme.textSecondaryColor)
        btnScreenMirror.iconTint = ColorStateList.valueOf(theme.textSecondaryColor)
        btnStop.strokeColor = ColorStateList.valueOf(theme.borderColor)
        btnStop.setTextColor(theme.accentColor)

        val savedQuickPlaces = buildList {
            if (NavigationIntentLauncher.hasValidCoordinates(appSettings.homeLat, appSettings.homeLng)) {
                val lbl = appSettings.homeAddress.trim().ifBlank { "Home" }
                add(com.pulsarnav.app.wifi.PlaceSuggestion("Home", lbl, appSettings.homeLat, appSettings.homeLng, source = "saved"))
            }
            if (NavigationIntentLauncher.hasValidCoordinates(appSettings.workLat, appSettings.workLng)) {
                val lbl = appSettings.workAddress.trim().ifBlank { "Work" }
                add(com.pulsarnav.app.wifi.PlaceSuggestion("Work", lbl, appSettings.workLat, appSettings.workLng, source = "saved"))
            }
            if (NavigationIntentLauncher.hasValidCoordinates(appSettings.favPlaceLat, appSettings.favPlaceLng)) {
                val lbl = appSettings.favPlaceAddress.trim().ifBlank { "Favorite" }
                add(com.pulsarnav.app.wifi.PlaceSuggestion(lbl, "Saved favorite", appSettings.favPlaceLat, appSettings.favPlaceLng, source = "saved"))
            }
        }

        var searchJob: kotlinx.coroutines.Job? = null
        var selectedExactTarget: com.pulsarnav.app.wifi.PlaceSuggestion? = null
        var suppressNextSearch = false
        var verifiedReadyQuery: String? = null
        var verifiedDestCoords: Pair<Double, Double>? = null
        var verifiedDestLabel: String? = null

        fun refreshPreviewMapAndCoords(subtitleHint: String? = null) {
            val state = mapEngine.uiState.value
            val lat = state.destLat ?: selectedExactTarget?.lat
            val lng = state.destLng ?: selectedExactTarget?.lng
            if (lat != null && lng != null && NavigationIntentLauncher.hasValidCoordinates(lat, lng)) {
                verifiedDestCoords = lat to lng
                verifiedDestLabel = state.destinationLabel.ifBlank { selectedExactTarget?.title ?: etInput.text.toString().trim() }
                val sub = subtitleHint?.takeIf { it.isNotBlank() } ?: selectedExactTarget?.subtitle?.takeIf { it.isNotBlank() }
                val coordsStr = String.format(Locale.US, "%.4f, %.4f", lat, lng)
                tvPreviewCoords?.text = if (sub != null) "$sub • $coordsStr" else coordsStr
                tvPreviewCoords?.visibility = View.VISIBLE
                btnVerifyInGoogleMaps?.visibility = View.VISIBLE
            } else {
                verifiedDestCoords = null
                tvPreviewCoords?.visibility = View.GONE
                btnVerifyInGoogleMaps?.visibility = View.GONE
            }
            val bmp = mapEngine.renderRoutePreviewBitmap(dpToPx(320), dpToPx(112), nightMode = true)
            if (bmp != null) {
                ivPreviewRouteMap?.setImageBitmap(bmp)
                ivPreviewRouteMap?.visibility = View.VISIBLE
            } else {
                ivPreviewRouteMap?.visibility = View.GONE
            }
        }

        ivDismiss.setOnClickListener { dialog.dismiss() }
        dialog.setOnDismissListener {
            searchJob?.cancel()
            activeNavHubSpeechCallback = null
        }

        fun ensureTftMirrorReadyForRoute() {
            val wifiMgr = TftWifiMirrorManager.getInstance(this@MainActivity)
            appSettings.primaryNavMode = AppSettings.NAV_MODE_TFT_MAP
            appSettings.tftMirrorMode = AppSettings.TFT_MODE_LIVE_MAP
            refreshPrimaryModeButtons()
            BikeBleForegroundService.startForLocationNavigation(this@MainActivity)
            if (wifiMgr.mirrorState.value.status == TftMirrorStatus.IDLE) {
                if (bleManager.isLinkReady && isWifiEnabled() && getMissingTftWifiPermissions().isEmpty()) {
                    startTftHudMirror()
                } else if (isAccountTabVisible.value || fullscreenTftDialog?.isShowing == true) {
                    wifiMgr.startLocalDebugPreview()
                }
            }
        }

        fun onRouteResolvedUi(ok: Boolean, fallbackLabel: String, message: String, autoDismissSheet: Boolean, subtitleHint: String? = null) {
            runOnUiThread {
                if (isDestroyed || isFinishing || !dialog.isShowing) return@runOnUiThread
                pbResolving.visibility = View.GONE
                btnStart.isEnabled = true
                if (ok) {
                    val state = mapEngine.uiState.value
                    tvPreviewTitle.text = state.destinationLabel.ifBlank { fallbackLabel }
                    val statsText = listOfNotNull(
                        state.remainingDistanceText.ifBlank { null },
                        state.remainingEtaText.ifBlank { null }
                    ).joinToString(" • ").ifBlank { "Route ready" }
                    tvPreviewStats.text = if (autoDismissSheet) {
                        statsText
                    } else {
                        "$statsText • Check route & tap Confirm to open TFT Map"
                    }
                    refreshPreviewMapAndCoords(subtitleHint)
                    verifiedReadyQuery = etInput.text.toString().trim()
                    if (!autoDismissSheet) {
                        btnStart.text = "Confirm & Open TFT Map"
                    }
                    btnStop.visibility = View.VISIBLE
                    showFeedback(message)
                    if (autoDismissSheet) {
                        lifecycleScope.launch {
                            kotlinx.coroutines.delay(650)
                            if (dialog.isShowing) dialog.dismiss()
                        }
                    }
                } else {
                    verifiedReadyQuery = null
                    ivPreviewRouteMap?.visibility = View.GONE
                    btnVerifyInGoogleMaps?.visibility = View.GONE
                    tvPreviewCoords?.visibility = View.GONE
                    btnStart.text = "2) TFT Mapping (Default) — Open TFT Map"
                    tvPreviewStats.text = message
                    showFeedback(message, isAlert = true)
                }
            }
        }

        fun performStartExactTarget(place: com.pulsarnav.app.wifi.PlaceSuggestion, autoDismissSheet: Boolean = true) {
            selectedExactTarget = place
            suppressNextSearch = true
            verifiedReadyQuery = null
            etInput.setText(place.title)
            etInput.setSelection(place.title.length)
            cardSearchResults?.visibility = View.GONE
            layoutRecentSection?.visibility = View.VISIBLE
            cardPreview.visibility = View.VISIBLE
            pbResolving.visibility = View.VISIBLE
            tvPreviewTitle.text = place.title
            tvPreviewCoords?.text = String.format(Locale.US, "%s • %.4f, %.4f", place.subtitle, place.lat, place.lng)
            tvPreviewCoords?.visibility = View.VISIBLE
            ivPreviewRouteMap?.visibility = View.GONE
            btnVerifyInGoogleMaps?.visibility = View.GONE
            tvPreviewStats.text = "Calculating Open TFT Map route..."
            btnStart.isEnabled = false
            btnStop.visibility = View.GONE

            ensureTftMirrorReadyForRoute()
            mapEngine.startRouteToExactCoordinates(place.lat, place.lng, place.title) { ok, message ->
                onRouteResolvedUi(ok, place.title, message, autoDismissSheet, place.subtitle)
            }
        }

        fun performStartRoute(targetInput: String, autoDismissSheet: Boolean = autoStart) {
            val q = targetInput.trim()
            if (q.isBlank()) {
                showFeedback("Please enter a destination or address", isAlert = true)
                return
            }
            val exact = selectedExactTarget
            if (exact != null && exact.title.equals(q, ignoreCase = true)) {
                performStartExactTarget(exact, autoDismissSheet)
                return
            }
            cardSearchResults?.visibility = View.GONE
            layoutRecentSection?.visibility = View.VISIBLE
            val parsedPreview = TftMapMathAndParser.parseSharedMapInput(q)
            val displayLabel = parsedPreview?.label?.takeIf {
                it.isNotBlank() && !it.startsWith("http", ignoreCase = true)
            } ?: q.take(40)

            verifiedReadyQuery = null
            cardPreview.visibility = View.VISIBLE
            pbResolving.visibility = View.VISIBLE
            tvPreviewTitle.text = displayLabel
            tvPreviewCoords?.visibility = View.GONE
            ivPreviewRouteMap?.visibility = View.GONE
            btnVerifyInGoogleMaps?.visibility = View.GONE
            tvPreviewStats.text = if (parsedPreview?.urlToResolve != null) {
                "Extracting exact Google Maps pin..."
            } else {
                "Resolving coordinates over mobile data..."
            }
            btnStart.isEnabled = false
            btnStop.visibility = View.GONE

            ensureTftMirrorReadyForRoute()
            mapEngine.startRouteFromInput(q) { ok, message ->
                onRouteResolvedUi(ok, displayLabel, message, autoDismissSheet)
            }
        }

        fun renderSuggestionRows(results: List<com.pulsarnav.app.wifi.PlaceSuggestion>) {
            layoutSearchResults ?: return
            layoutSearchResults.removeAllViews()
            if (results.isEmpty()) {
                cardSearchResults?.visibility = View.GONE
                layoutRecentSection?.visibility = View.VISIBLE
                return
            }
            cardSearchResults?.visibility = View.VISIBLE
            layoutRecentSection?.visibility = View.GONE
            results.take(5).forEachIndexed { index, item ->
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    minimumHeight = dpToPx(50)
                    isClickable = true
                    isFocusable = true
                    setBackgroundResource(R.drawable.rounded_box)
                    backgroundTintList = ColorStateList.valueOf(theme.surfaceColor)
                    setPadding(dpToPx(12), dpToPx(9), dpToPx(12), dpToPx(9))
                    setOnClickListener {
                        provideHapticFeedback()
                        performStartExactTarget(item, autoDismissSheet = false)
                    }
                }
                val iconRes = when (item.source) {
                    "saved" -> R.drawable.ic_home
                    "recent" -> R.drawable.ic_trips
                    else -> R.drawable.ic_navigation
                }
                val icon = ImageView(this@MainActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(dpToPx(18), dpToPx(18))
                    setImageResource(iconRes)
                    imageTintList = ColorStateList.valueOf(theme.accentColor)
                }
                val textCol = LinearLayout(this@MainActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dpToPx(10)
                        marginEnd = dpToPx(8)
                    }
                    orientation = LinearLayout.VERTICAL
                }
                val tvTitle = TextView(this@MainActivity).apply {
                    text = item.title
                    textSize = 13.5f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(theme.textPrimaryColor)
                }
                val tvSub = TextView(this@MainActivity).apply {
                    text = item.subtitle
                    textSize = 11f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(theme.textSecondaryColor)
                }
                textCol.addView(tvTitle)
                textCol.addView(tvSub)

                row.addView(icon)
                row.addView(textCol)

                val distText = item.distanceMeters?.let { d ->
                    TftMapMathAndParser.formatDistanceMeters(d.toInt())
                }
                if (!distText.isNullOrBlank()) {
                    val tvDist = TextView(this@MainActivity).apply {
                        text = distText
                        textSize = 11f
                        setTypeface(null, android.graphics.Typeface.BOLD)
                        setTextColor(theme.accentColor)
                        setPadding(dpToPx(8), dpToPx(3), dpToPx(8), dpToPx(3))
                        setBackgroundResource(R.drawable.pill_badge)
                        backgroundTintList = ColorStateList.valueOf(theme.subtleColor)
                    }
                    row.addView(tvDist)
                }
                layoutSearchResults.addView(row)
                if (index < results.take(5).lastIndex) {
                    layoutSearchResults.addView(View(this@MainActivity).apply {
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(5))
                    })
                }
            }
        }

        fun scheduleLivePlaceSearch(rawText: String) {
            searchJob?.cancel()
            val q = rawText.trim()
            val looksLikeRawUrl = q.startsWith("http", ignoreCase = true) ||
                q.startsWith("geo:", ignoreCase = true) ||
                q.startsWith("google.navigation:", ignoreCase = true)
            if (q.isEmpty() || looksLikeRawUrl) {
                pbSearch?.visibility = View.GONE
                cardSearchResults?.visibility = View.GONE
                layoutRecentSection?.visibility = View.VISIBLE
                return
            }
            searchJob = lifecycleScope.launch {
                if (q.length < 2) {
                    val recents = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        TftMapMathAndParser.parseRecentDests(appSettings.navV2RecentDestsJson)
                    }
                    val quick = mapEngine.searchPlaces(q, savedQuickPlaces, recents, limit = 5)
                    pbSearch?.visibility = View.GONE
                    renderSuggestionRows(quick)
                    return@launch
                }
                pbSearch?.visibility = View.VISIBLE
                kotlinx.coroutines.delay(280L)
                val recents = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    TftMapMathAndParser.parseRecentDests(appSettings.navV2RecentDestsJson)
                }
                val results = mapEngine.searchPlaces(q, savedQuickPlaces, recents, limit = 6)
                pbSearch?.visibility = View.GONE
                if (dialog.isShowing && etInput.text.toString().trim() == q) {
                    renderSuggestionRows(results)
                }
            }
        }

        activeNavHubSpeechCallback = { spoken ->
            if (dialog.isShowing) {
                selectedExactTarget = null
                suppressNextSearch = false
                etInput.setText(spoken)
                etInput.setSelection(spoken.length)
            }
        }

        ivVoiceSearch?.setOnClickListener {
            provideHapticFeedback()
            try {
                val speechIntent = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Say your destination...")
                }
                speechSearchLauncher.launch(speechIntent)
            } catch (_: Exception) {
                showFeedback("Voice search unavailable on this device", isAlert = true)
            }
        }

        // Smart Clipboard Banner: detect copied Google Maps share links or lat,lng coordinates
        if (initialInput.isNullOrBlank()) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            val desc = cm?.primaryClipDescription
            val isSensitive = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                desc?.extras?.getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE) == true
            val clipText = try {
                if (!isSensitive && desc?.hasMimeType("text/*") == true) {
                    cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            }
            val parsedClip = if (!clipText.isNullOrBlank() && (
                    clipText.contains("maps.app.goo.gl", ignoreCase = true) ||
                        clipText.contains("google.com/maps", ignoreCase = true) ||
                        clipText.startsWith("geo:", ignoreCase = true) ||
                        Regex("""^\s*-?\d+\.\d+\s*,\s*-?\d+\.\d+\s*$""").matches(clipText)
                    )
            ) {
                TftMapMathAndParser.parseSharedMapInput(clipText)
            } else null

            if (parsedClip != null && !parsedClip.label.equals(mapEngine.uiState.value.destinationLabel, ignoreCase = true)) {
                cardClipboard?.visibility = View.VISIBLE
                tvClipboardLabel?.text = parsedClip.label.ifBlank { "Copied Map Pin" }
                cardClipboard?.setOnClickListener {
                    provideHapticFeedback()
                    cardClipboard.visibility = View.GONE
                    if (parsedClip.lat != null && parsedClip.lng != null) {
                        performStartExactTarget(
                            com.pulsarnav.app.wifi.PlaceSuggestion(
                                title = parsedClip.label,
                                subtitle = "Copied pin",
                                lat = parsedClip.lat,
                                lng = parsedClip.lng,
                                source = "saved"
                            ),
                            autoDismissSheet = true
                        )
                    } else {
                        performStartRoute(clipText!!, autoDismissSheet = true)
                    }
                }
            }
        }

        etInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                ivClear.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
            }
            override fun afterTextChanged(s: Editable?) {
                val text = s?.toString().orEmpty()
                if (suppressNextSearch) {
                    suppressNextSearch = false
                    return
                }
                if (selectedExactTarget != null && !selectedExactTarget!!.title.equals(text.trim(), ignoreCase = true)) {
                    selectedExactTarget = null
                }
                if (verifiedReadyQuery != null && !verifiedReadyQuery.equals(text.trim(), ignoreCase = true)) {
                    verifiedReadyQuery = null
                    btnStart.text = "2) TFT Mapping (Default) — Open TFT Map"
                }
                scheduleLivePlaceSearch(text)
            }
        })
        ivClear.setOnClickListener {
            selectedExactTarget = null
            verifiedReadyQuery = null
            btnStart.text = "2) TFT Mapping (Default) — Open TFT Map"
            etInput.setText("")
        }

        val currentState = mapEngine.uiState.value
        val isAlreadyRunning = currentState.routeActive || mapEngine.hasPendingRoute()

        if (isAlreadyRunning) {
            cardPreview.visibility = View.VISIBLE
            tvPreviewTitle.text = currentState.destinationLabel.ifBlank { "Active Route" }
            tvPreviewStats.text = listOfNotNull(
                currentState.remainingDistanceText.ifBlank { null },
                currentState.remainingEtaText.ifBlank { null }
            ).joinToString(" • ").ifBlank { "Active on TFT Cluster" }
            refreshPreviewMapAndCoords()
            btnStop.visibility = View.VISIBLE
        }

        btnVerifyInGoogleMaps?.setOnClickListener {
            provideHapticFeedback()
            val coords = verifiedDestCoords
            if (coords != null) {
                val uri = Uri.parse(
                    String.format(
                        Locale.US,
                        "geo:%.6f,%.6f?q=%.6f,%.6f(%s)",
                        coords.first,
                        coords.second,
                        coords.first,
                        coords.second,
                        Uri.encode(verifiedDestLabel ?: "Destination")
                    )
                )
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage("com.google.android.apps.maps"))
                }.onFailure {
                    launchGoogleMapsForCastScreenFirst(String.format(Locale.US, "%.6f,%.6f", coords.first, coords.second))
                }
            }
        }

        fun refreshRecentList() {
            layoutRecentList.removeAllViews()
            val recents = TftMapMathAndParser.parseRecentDests(appSettings.navV2RecentDestsJson)
            if (recents.isEmpty()) {
                val emptyTv = TextView(this@MainActivity).apply {
                    text = "No recent trips yet. Search above or tap Share → NS4Z in Google Maps."
                    textSize = 12f
                    setTextColor(theme.textSecondaryColor)
                    setPadding(0, dpToPx(4), 0, dpToPx(8))
                }
                layoutRecentList.addView(emptyTv)
            } else {
                for (dest in recents.take(5)) {
                    val row = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dpToPx(44)
                        )
                        isClickable = true
                        isFocusable = true
                        setBackgroundResource(R.drawable.rounded_box)
                        backgroundTintList = ColorStateList.valueOf(theme.cardColor)
                        setPadding(dpToPx(12), dpToPx(8), dpToPx(12), dpToPx(8))
                        setOnClickListener {
                            provideHapticFeedback()
                            if (NavigationIntentLauncher.hasValidCoordinates(dest.lat, dest.lng)) {
                                performStartExactTarget(
                                    com.pulsarnav.app.wifi.PlaceSuggestion(
                                        title = dest.name,
                                        subtitle = "Recent trip",
                                        lat = dest.lat,
                                        lng = dest.lng,
                                        source = "recent"
                                    ),
                                    autoDismissSheet = true
                                )
                            } else {
                                suppressNextSearch = true
                                etInput.setText(dest.name)
                                etInput.setSelection(dest.name.length)
                                performStartRoute(dest.name, autoDismissSheet = true)
                            }
                        }
                    }
                    val icon = ImageView(this@MainActivity).apply {
                        layoutParams = LinearLayout.LayoutParams(dpToPx(20), dpToPx(20))
                        setImageResource(R.drawable.ic_trips)
                        imageTintList = ColorStateList.valueOf(theme.accentColor)
                    }
                    val label = TextView(this@MainActivity).apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginStart = dpToPx(10)
                        }
                        text = dest.name
                        textSize = 13f
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(theme.textPrimaryColor)
                    }
                    val arrow = ImageView(this@MainActivity).apply {
                        layoutParams = LinearLayout.LayoutParams(dpToPx(16), dpToPx(16))
                        setImageResource(R.drawable.ic_navigation)
                        imageTintList = ColorStateList.valueOf(theme.textSecondaryColor)
                        rotation = 45f
                    }
                    row.addView(icon)
                    row.addView(label)
                    row.addView(arrow)
                    layoutRecentList.addView(row)
                    layoutRecentList.addView(View(this@MainActivity).apply {
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(6))
                    })
                }
            }
        }
        refreshRecentList()

        // Quick shortcut chips
        sheetView.findViewById<View>(R.id.chipNavHome).setOnClickListener {
            provideHapticFeedback()
            if (NavigationIntentLauncher.hasValidCoordinates(appSettings.homeLat, appSettings.homeLng)) {
                val lbl = appSettings.homeAddress.trim().ifBlank { "Home" }
                performStartExactTarget(
                    com.pulsarnav.app.wifi.PlaceSuggestion("Home", lbl, appSettings.homeLat, appSettings.homeLng, source = "saved"),
                    autoDismissSheet = true
                )
            } else {
                val addr = appSettings.homeAddress.ifBlank { "Home" }
                suppressNextSearch = addr != "Home"
                etInput.setText(addr)
                etInput.setSelection(etInput.text.length)
                if (addr != "Home") performStartRoute(addr, autoDismissSheet = true)
            }
        }
        sheetView.findViewById<View>(R.id.chipNavWork).setOnClickListener {
            provideHapticFeedback()
            if (NavigationIntentLauncher.hasValidCoordinates(appSettings.workLat, appSettings.workLng)) {
                val lbl = appSettings.workAddress.trim().ifBlank { "Work" }
                performStartExactTarget(
                    com.pulsarnav.app.wifi.PlaceSuggestion("Work", lbl, appSettings.workLat, appSettings.workLng, source = "saved"),
                    autoDismissSheet = true
                )
            } else {
                val addr = appSettings.workAddress.ifBlank { "Work" }
                suppressNextSearch = addr != "Work"
                etInput.setText(addr)
                etInput.setSelection(etInput.text.length)
                if (addr != "Work") performStartRoute(addr, autoDismissSheet = true)
            }
        }
        sheetView.findViewById<View>(R.id.chipNavPetrol).setOnClickListener {
            provideHapticFeedback()
            etInput.setText("Petrol Pump")
            etInput.setSelection(etInput.text.length)
        }
        sheetView.findViewById<View>(R.id.chipNavHospital).setOnClickListener {
            provideHapticFeedback()
            etInput.setText("Hospital")
            etInput.setSelection(etInput.text.length)
        }
        sheetView.findViewById<View>(R.id.chipNavService).setOnClickListener {
            provideHapticFeedback()
            etInput.setText("Bajaj Service Center")
            etInput.setSelection(etInput.text.length)
        }
        sheetView.findViewById<View>(R.id.chipNavGmapPin)?.setOnClickListener {
            provideHapticFeedback()
            dialog.dismiss()
            showFeedback("Search or drop a pin in Maps, then tap Share → NS4Z")
            launchGoogleMapsForCastScreenFirst(etInput.text.toString().trim().ifBlank { null })
        }

        val chipHighwayBias = sheetView.findViewById<MaterialCardView>(R.id.chipNavHighwayBias)
        val tvHighwayBias = sheetView.findViewById<TextView>(R.id.tvNavHighwayBias)
        val ivHighwayBias = sheetView.findViewById<ImageView>(R.id.ivNavHighwayBias)
        fun refreshHighwayBiasUi() {
            val enabled = appSettings.routePreferHighways
            tvHighwayBias?.text = if (enabled) "Highway Bias: ON" else "Highway Bias: OFF"
            tvHighwayBias?.setTextColor(if (enabled) theme.accentColor else theme.textSecondaryColor)
            ivHighwayBias?.imageTintList = ColorStateList.valueOf(if (enabled) theme.accentColor else theme.textSecondaryColor)
            chipHighwayBias?.setCardBackgroundColor(if (enabled) theme.subtleColor else theme.cardColor)
            chipHighwayBias?.strokeColor = if (enabled) theme.accentColor else theme.cardBorderColor
        }
        refreshHighwayBiasUi()
        chipHighwayBias?.setOnClickListener {
            provideHapticFeedback()
            val next = !appSettings.routePreferHighways
            appSettings.routePreferHighways = next
            refreshHighwayBiasUi()
            val coords = verifiedDestCoords
            if (coords != null) {
                val lbl = verifiedDestLabel ?: etInput.text.toString().trim().ifBlank { "Destination" }
                performStartExactTarget(
                    com.pulsarnav.app.wifi.PlaceSuggestion(lbl, tvPreviewCoords?.text?.toString().orEmpty(), coords.first, coords.second, source = "search"),
                    autoDismissSheet = false
                )
            } else {
                showFeedback(if (next) "Highway / Main-Road bias enabled" else "Fastest route mode enabled")
            }
        }

        btnStart.setOnClickListener {
            val currentText = etInput.text.toString().trim()
            if (verifiedReadyQuery != null && verifiedReadyQuery.equals(currentText, ignoreCase = true) && mapEngine.uiState.value.routeActive) {
                ensureTftMirrorReadyForRoute()
                dialog.dismiss()
            } else {
                performStartRoute(currentText, autoDismissSheet = true)
            }
        }

        etInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_SEARCH) {
                performStartRoute(etInput.text.toString(), autoDismissSheet = false)
                true
            } else false
        }

        btnMaps.setOnClickListener {
            val q = verifiedDestCoords?.let { (la, ln) -> String.format(Locale.US, "%.6f,%.6f", la, ln) }
                ?: etInput.text.toString().trim().ifBlank { null }
            dialog.dismiss()
            onBluetoothMappingModeClicked(destinationQuery = q)
        }

        btnScreenMirror.setOnClickListener {
            val q = verifiedDestCoords?.let { (la, ln) -> String.format(Locale.US, "%.6f,%.6f", la, ln) }
                ?: etInput.text.toString().trim().ifBlank {
                    currentState.takeIf { it.routeActive && it.destinationLabel.isNotBlank() }?.destinationLabel
                }
            dialog.dismiss()
            onScreenMirroringClicked(destinationQuery = q)
        }

        btnStop.setOnClickListener {
            mapEngine.clearActiveRoute()
            verifiedReadyQuery = null
            verifiedDestCoords = null
            btnStart.text = "2) TFT Mapping (Default) — Open TFT Map"
            cardPreview.visibility = View.GONE
            btnStop.visibility = View.GONE
            showFeedback("NS4Z Live Map route cleared")
        }

        if (!initialInput.isNullOrBlank()) {
            val parsedShared = TftMapMathAndParser.parseSharedMapInput(initialInput)
            val cleanFieldText = parsedShared?.label?.takeIf {
                it.isNotBlank() && !it.startsWith("http", ignoreCase = true)
            } ?: initialInput
            suppressNextSearch = true
            etInput.setText(cleanFieldText)
            etInput.setSelection(cleanFieldText.length)
            if (autoStart) {
                performStartRoute(initialInput, autoDismissSheet = true)
            }
        } else {
            etInput.requestFocus()
            dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }

        dialog.show()
    }

    private fun showMapsTbtTroubleshooterDialog() {
        val granted = isNotificationAccessGranted()
        val diag = GoogleMapsNotificationListener.diagnostics.value
        val activeRoute = TftNavigationMapEngine.getInstance(this).uiState.value

        val statusLines = buildString {
            append("• Notification Access: ${if (granted) "GRANTED" else "MISSING"}\n")
            append("• Listener Service: ${if (diag.isConnected) "CONNECTED" else "DISCONNECTED"}\n")
            append("• Maps Notif in Shade: ${if (diag.mapsActiveInShade) "DETECTED" else "NOT FOUND"}\n")
            if (diag.lastNavSummary.isNotBlank()) {
                append("• Last TBT: ${diag.lastNavSummary}\n")
            }
            if (activeRoute.routeActive) {
                append("• Built-in Live Map Route: ${activeRoute.destinationLabel} (${activeRoute.remainingDistanceText})\n")
            }
            append("\nIf Google Maps is in mini PiP window with NO notification in the top shade (common on ColorOS / OxygenOS / RealmeUI):\n")
            append("1. Tap \"Maps Notifs\" below and turn ON Notifications -> \"Navigation\".\n")
            append("2. Tap \"Maps Battery\" and set to Unrestricted / Allow background activity.\n")
            append("3. Or inside Google Maps, tap Share -> NS4Z to route directly on our 800×480 Live Map (works locked & needs zero Maps notification).")
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("Google Maps TBT Diagnostics")
            .setMessage(statusLines)
            .setPositiveButton("Maps Notifs") { _, _ ->
                openAppNotificationSettings("com.google.android.apps.maps")
            }
            .setNeutralButton("Maps Battery") { _, _ ->
                openAppDetailsSettings("com.google.android.apps.maps")
            }
            .setNegativeButton("Route in App") { _, _ ->
                showDestinationSearchAndRouteDialog()
            }
            .show()
    }

    private fun openAppNotificationSettings(targetPackage: String) {
        try {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, targetPackage)
            }
            startActivity(intent)
        } catch (_: Exception) {
            openAppDetailsSettings(targetPackage)
        }
    }

    private fun openAppDetailsSettings(targetPackage: String) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$targetPackage")
            }
            startActivity(intent)
        } catch (e: Exception) {
            showFeedback("Unable to open settings: ${e.message}", isAlert = true)
        }
    }

    private fun updateDeviceList(bikes: List<DiscoveredBike>) {
        val signature = if (bikes.isEmpty()) "" else bikes.joinToString("|") { "${it.address}:${it.name}:${it.rssi}" }
        if (signature == lastRenderedBikesSignature) {
            return
        }
        lastRenderedBikesSignature = signature
        if (bikes.isEmpty()) {
            setVisibleAnimated(binding.tabCockpit.layoutDeviceList, false) {
                binding.tabCockpit.layoutDeviceList.removeAllViews()
            }
            return
        }
        binding.tabCockpit.layoutDeviceList.removeAllViews()
        val shouldShow = bleManager.connectionState.value !is BleConnectionState.Connected
        setVisibleAnimated(binding.tabCockpit.layoutDeviceList, shouldShow)
        val inflater = LayoutInflater.from(this)
        for (bike in bikes) {
            val itemView = inflater.inflate(R.layout.item_device, binding.tabCockpit.layoutDeviceList, false)
            (itemView as? MaterialCardView)?.apply {
                setCardBackgroundColor(currentTheme.cardColor)
                strokeColor = currentTheme.cardBorderColor
            }
            itemView.findViewById<TextView>(R.id.tvDeviceName).apply {
                text = bike.name
                setTextColor(currentTheme.textPrimaryColor)
            }
            itemView.findViewById<TextView>(R.id.tvDeviceAddress).apply {
                text = "${bike.address}  •  ${bike.rssi} dBm"
                setTextColor(currentTheme.textSecondaryColor)
            }
            itemView.findViewById<MaterialButton>(R.id.btnConnectDevice).apply {
                backgroundTintList = ColorStateList.valueOf(currentTheme.primaryColor)
                setTextColor(currentTheme.onPrimaryColor)
                setOnClickListener {
                    bleManager.connect(bike.device)
                }
            }
            binding.tabCockpit.layoutDeviceList.addView(itemView)
        }
    }

    private fun observeNavigation() {
        val mapEngine = TftNavigationMapEngine.getInstance(this@MainActivity)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    var lastNotifDiagKey: Pair<Boolean, Boolean>? = null
                    combine(
                        combine(
                            com.pulsarnav.app.service.GoogleTurnByTurnService.activeStep,
                            GoogleMapsNotificationListener.currentNavStep
                        ) { nativeStep, extStep -> nativeStep ?: extStep },
                        GoogleMapsNotificationListener.diagnostics,
                        mapEngine.uiState
                    ) { mergedStep, diag, mapUi ->
                        Triple(mergedStep, diag, mapUi)
                    }.collectLatest { (mergedStep, diag, mapUi) ->
                        val step = mergedStep ?: mapEngine.getCurrentStepForHud()
                        if (step != null) {
                            val dist = step.rawDistanceText.ifBlank { "${step.distanceMeters} m" }
                            val maneuverDesc = if (step.roundaboutExit > 0) {
                                "Roundabout (Exit ${step.roundaboutExit})"
                            } else {
                                step.maneuver.description
                            }
                            val street = if (step.roundaboutExit > 0 && step.streetName.isNotBlank()) {
                                "Exit ${step.roundaboutExit} • ${step.streetName}"
                            } else {
                                step.streetName.ifBlank { maneuverDesc }
                            }
                            val etaStr = if (step.etaHour > 0) {
                                val ampm = if (step.etaIsAm) "AM" else "PM"
                                "ETA %d:%02d %s".format(step.etaHour, step.etaMinute, ampm)
                            } else {
                                mapUi.remainingEtaText.ifBlank { "Active Route" }
                            }
                            updateNavDisplay(step.maneuver, dist, street, etaStr, step.roundaboutExit)
                        } else if (!bleManager.isSimulationRunning.value) {
                            setTextIfChanged(binding.tabSettings.tvDistance, "-- m")
                            setTextIfChanged(
                                binding.tabSettings.tvStreetName,
                                if (!isNotificationAccessGranted()) {
                                    "Enable Notification Access or tap Search"
                                } else if (!diag.mapsActiveInShade) {
                                    "Waiting for Maps Notif (tap Maps Fix ›)"
                                } else {
                                    "Waiting for Google Maps..."
                                }
                            )
                            setTextIfChanged(binding.tabSettings.tvManeuverIcon, "⬆")
                            setTextIfChanged(binding.tabSettings.tvEtaBadge, "-- min ETA")
                        }
                        val diagKey = diag.isConnected to diag.mapsActiveInShade
                        if (diagKey != lastNotifDiagKey) {
                            lastNotifDiagKey = diagKey
                            updateNotificationAccessUi()
                        }

                        // Update Active TFT Live Navigation Dashboard Card
                        val isTftNavRunning = mapUi.routeActive || mapUi.isLoadingRoute || mapUi.isRerouting
                        setVisibleAnimated(binding.tabCockpit.cardActiveTftNavigation, isTftNavRunning)
                        if (isTftNavRunning) {
                            when {
                                mapUi.isRerouting -> {
                                    setTextIfChanged(binding.tabCockpit.tvActiveNavNextTurn, "Rerouting...")
                                    setTextIfChanged(binding.tabCockpit.tvActiveNavTripSummary, "Recalculating route to ${mapUi.destinationLabel}...")
                                    setTextIfChanged(binding.tabCockpit.tvActiveNavStatusBadge, "REROUTING")
                                    binding.tabCockpit.btnActiveNavReroute.isEnabled = false
                                }
                                mapUi.isLoadingRoute -> {
                                    setTextIfChanged(binding.tabCockpit.tvActiveNavNextTurn, "Calculating Route")
                                    setTextIfChanged(binding.tabCockpit.tvActiveNavTripSummary, "Looking up ${mapUi.destinationLabel}...")
                                    setTextIfChanged(binding.tabCockpit.tvActiveNavStatusBadge, "CALCULATING")
                                    binding.tabCockpit.btnActiveNavReroute.isEnabled = false
                                }
                                else -> {
                                    binding.tabCockpit.btnActiveNavReroute.isEnabled = true
                                    val turnTitle = if (step != null) {
                                        val dist = step.rawDistanceText.ifBlank { "${step.distanceMeters} m" }
                                        val street = step.streetName.ifBlank { step.maneuver.description }
                                        "$dist • $street"
                                    } else {
                                        mapUi.destinationLabel.ifBlank { "TFT Live Navigation" }
                                    }
                                    setTextIfChanged(binding.tabCockpit.tvActiveNavNextTurn, turnTitle)
                                    val stats = listOfNotNull(
                                        mapUi.remainingDistanceText.ifBlank { null },
                                        mapUi.remainingEtaText.ifBlank { null }
                                    ).joinToString(" • ")
                                    setTextIfChanged(binding.tabCockpit.tvActiveNavTripSummary, stats.ifBlank { "Active on TFT Cluster" })
                                    setTextIfChanged(binding.tabCockpit.tvActiveNavStatusBadge, "TFT LIVE")
                                }
                            }
                        }
                    }
                }

                launch {
                    combine(bleManager.isSimulationRunning, bleManager.currentActiveManeuver) { running, maneuver ->
                        Pair(running, maneuver)
                    }.collectLatest { (running, maneuver) ->
                        updateSimulationUiState(running, maneuver)
                    }
                }
            }
        }
    }

    private fun updateNavDisplay(m: Maneuver, distText: String, street: String, etaText: String, roundaboutExit: Int = 0) {
        setTextIfChanged(binding.tabSettings.tvDistance, distText)
        setTextIfChanged(binding.tabSettings.tvStreetName, street)
        setTextIfChanged(
            binding.tabSettings.tvManeuverIcon,
            if (roundaboutExit > 0 && (m == Maneuver.ROUNDABOUT_LEFT || m == Maneuver.ROUNDABOUT_RIGHT)) {
                "${getArrowForManeuver(m)}$roundaboutExit"
            } else {
                getArrowForManeuver(m)
            }
        )
        setTextIfChanged(binding.tabSettings.tvEtaBadge, etaText)
    }

    private fun updateSimulationUiState(running: Boolean, maneuver: Maneuver?) {
        val theme = currentTheme
        val defaultSubtle = ColorStateList.valueOf(theme.subtleColor)
        val defaultBorder = ColorStateList.valueOf(theme.borderColor)
        val defaultText = theme.accentColor

        val activeTint = ColorStateList.valueOf(theme.primaryColor)
        val activeText = theme.onPrimaryColor

        if (running && maneuver == Maneuver.TURN_LEFT) {
            binding.tabSettings.btnTestLeft.backgroundTintList = activeTint
            binding.tabSettings.btnTestLeft.setTextColor(activeText)
        } else {
            binding.tabSettings.btnTestLeft.backgroundTintList = defaultSubtle
            binding.tabSettings.btnTestLeft.strokeColor = defaultBorder
            binding.tabSettings.btnTestLeft.setTextColor(defaultText)
        }

        if (running && maneuver == Maneuver.STRAIGHT) {
            binding.tabSettings.btnTestStraight.backgroundTintList = activeTint
            binding.tabSettings.btnTestStraight.setTextColor(activeText)
        } else {
            binding.tabSettings.btnTestStraight.backgroundTintList = defaultSubtle
            binding.tabSettings.btnTestStraight.strokeColor = defaultBorder
            binding.tabSettings.btnTestStraight.setTextColor(defaultText)
        }

        if (running && maneuver == Maneuver.TURN_RIGHT) {
            binding.tabSettings.btnTestRight.backgroundTintList = activeTint
            binding.tabSettings.btnTestRight.setTextColor(activeText)
        } else {
            binding.tabSettings.btnTestRight.backgroundTintList = defaultSubtle
            binding.tabSettings.btnTestRight.strokeColor = defaultBorder
            binding.tabSettings.btnTestRight.setTextColor(defaultText)
        }

        if (running && (maneuver == Maneuver.ROUNDABOUT_LEFT || maneuver == Maneuver.ROUNDABOUT_RIGHT)) {
            binding.tabSettings.btnTestRoundabout.backgroundTintList = activeTint
            binding.tabSettings.btnTestRoundabout.setTextColor(activeText)
        } else {
            binding.tabSettings.btnTestRoundabout.backgroundTintList = defaultSubtle
            binding.tabSettings.btnTestRoundabout.strokeColor = defaultBorder
            binding.tabSettings.btnTestRoundabout.setTextColor(defaultText)
        }

        if (running) {
            binding.tabSettings.btnStopSimulation.strokeColor = ColorStateList.valueOf(theme.accentColor)
            binding.tabSettings.btnStopSimulation.setTextColor(theme.accentColor)
        } else {
            binding.tabSettings.btnStopSimulation.strokeColor = defaultBorder
            binding.tabSettings.btnStopSimulation.setTextColor(theme.textSecondaryColor)
        }
    }

    private fun observeTelephonyAndAlerts() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    callManager.callInfo.collectLatest { call ->
                        when (call.state) {
                            CallState.INCOMING_CALL -> {
                                binding.tabSettings.tvCallerStatus.text = "Incoming Call: ${call.callerName ?: "Unknown"} (${call.callerNumber.orEmpty()})"
                                binding.tabSettings.tvCallerStatus.setTextColor(currentTheme.accentColor)
                                binding.tabSettings.btnSimulateCall.text = "End Call"
                            }
                            CallState.ACTIVE_CALL -> {
                                binding.tabSettings.tvCallerStatus.text = "Active Call: ${call.callerName ?: "In Call"}"
                                binding.tabSettings.tvCallerStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_connected))
                                binding.tabSettings.btnSimulateCall.text = "End Call"
                            }
                            CallState.OUTGOING_CALL -> {
                                binding.tabSettings.tvCallerStatus.text = "Outgoing Call: ${call.callerName ?: "Dialing..."}"
                                binding.tabSettings.tvCallerStatus.setTextColor(currentTheme.accentColor)
                                binding.tabSettings.btnSimulateCall.text = "End Call"
                            }
                            else -> {
                                binding.tabSettings.tvCallerStatus.text = "Phone Idle • No incoming call"
                                binding.tabSettings.tvCallerStatus.setTextColor(currentTheme.textPrimaryColor)
                                binding.tabSettings.btnSimulateCall.text = "Call"
                            }
                        }
                        binding.tabSettings.tvMissedCallBadge.text = "${call.missedCallCount} Missed"
                    }
                }

                launch {
                    mediaControlManager.lastMediaEvent.collectLatest { event ->
                        if (event != null) {
                            binding.tabSettings.tvMediaBanner.text = "Media Control: $event"
                            binding.tabSettings.tvMediaBanner.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_connected))
                        } else {
                            binding.tabSettings.tvMediaBanner.text = "Handlebar Button: Click = Play/Pause • Hold = Next • Click+Hold = Prev"
                            binding.tabSettings.tvMediaBanner.setTextColor(currentTheme.accentColor)
                        }
                    }
                }

                launch {
                    GoogleMapsNotificationListener.lastWhatsAppAlert.collectLatest { alert ->
                        if (alert != null) {
                            val label = if (alert.alertType == com.pulsarnav.app.protocol.AlertType.SMS) {
                                "SMS Alert"
                            } else {
                                "WhatsApp Alert"
                            }
                            binding.tabSettings.tvWhatsAppAlertBanner.text = "$label: ${alert.sender} (Showing on cluster)"
                            binding.tabSettings.tvWhatsAppAlertBanner.setTextColor(currentTheme.accentColor)
                        } else {
                            binding.tabSettings.tvWhatsAppAlertBanner.text = "Messaging Alerts: Listening (WhatsApp & SMS)"
                            binding.tabSettings.tvWhatsAppAlertBanner.setTextColor(currentTheme.textSecondaryColor)
                        }
                    }
                }

                launch {
                    bleManager.lastClusterAction.collectLatest { action ->
                        if (action != null) {
                            binding.tabSettings.tvClusterActionStatus.text = "Cluster Action: $action"
                            binding.tabSettings.tvClusterActionStatus.setTextColor(currentTheme.accentColor)
                        } else {
                            binding.tabSettings.tvClusterActionStatus.text = "Cluster Action: Waiting for switchgear / phonebook sync"
                            binding.tabSettings.tvClusterActionStatus.setTextColor(currentTheme.textSecondaryColor)
                        }
                    }
                }
            }
        }
    }

    private fun showServiceTargetDialog() {
        provideHapticFeedback()
        val status = maintenanceManager.status.value
        val currentOdo = status.totalOdometerKm
        val currentTarget = status.nextServiceTargetOdoKm

        val actions = mutableListOf(
            M3InfoActionSpec("1st Service • 500 km (Break-in)") {
                maintenanceManager.setNextServiceTargetOdo(500.0)
                recordSyncTime()
                showFeedback("Next service target set to 500 km (1st Service)")
            },
            M3InfoActionSpec("2nd Service • 5,000 km") {
                maintenanceManager.setNextServiceTargetOdo(5000.0)
                recordSyncTime()
                showFeedback("Next service target set to 5,000 km (2nd Service)")
            },
            M3InfoActionSpec("3rd Service • 10,000 km") {
                maintenanceManager.setNextServiceTargetOdo(10000.0)
                recordSyncTime()
                showFeedback("Next service target set to 10,000 km (3rd Service)")
            },
            M3InfoActionSpec("Periodic (+5,000 km from current ODO)", isHighlighted = !status.isServiceOverdue) {
                val target = currentOdo + MaintenanceManager.SERVICE_INTERVAL_KM
                maintenanceManager.setNextServiceTargetOdo(target)
                recordSyncTime()
                showFeedback(String.format(Locale.US, "Next service target set to %.0f km", target))
            }
        )
        if (status.isServiceOverdue) {
            actions.add(
                M3InfoActionSpec("Overdue Extension (+500 km)") {
                    maintenanceManager.rescheduleNextService(500.0)
                    recordSyncTime()
                    showFeedback("Service rescheduled. Extended by 500 km.")
                }
            )
            actions.add(
                M3InfoActionSpec("Mark Service Completed Today", isHighlighted = true) {
                    maintenanceManager.markServiceDone()
                    recordSyncTime()
                    showFeedback(String.format(Locale.US, "Service marked completed. Next target: %.0f km", maintenanceManager.status.value.nextServiceTargetOdoKm))
                }
            )
        }
        actions.add(
            M3InfoActionSpec("Custom Target Odometer…") {
                showCustomServiceTargetDialog()
            }
        )

        val subtitleText = if (status.isServiceOverdue) {
            "OVERDUE by %.0f km (Current target: %.0f km)".format(status.serviceOverdueKm, currentTarget)
        } else {
            "%.0f km remaining • Target: %.0f km".format(status.serviceRemainingKm, currentTarget)
        }

        showM3InfoBottomSheet(
            icon = "🔧",
            title = "Service Interval Target",
            subtitle = subtitleText,
            actions = actions,
            primaryLabel = "Cancel"
        )
    }

    private fun showCustomServiceTargetDialog() {
        showM3FormBottomSheet(
            icon = "🔧",
            title = "Custom Service Target",
            subtitle = "Set the odometer threshold for your next maintenance reminder",
            fields = listOf(
                M3FormFieldSpec(
                    hint = "Target Odometer (km)",
                    initialText = String.format(Locale.US, "%.0f", maintenanceManager.status.value.nextServiceTargetOdoKm),
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                )
            ),
            primaryLabel = "Save Target"
        ) { values, _ ->
            val target = parseDecimal(values.firstOrNull())
            if (target != null && target > 0) {
                maintenanceManager.setNextServiceTargetOdo(target)
                recordSyncTime()
                showFeedback(String.format(Locale.US, "Next service target set to %.0f km", target))
                true
            } else {
                showFeedback("Invalid odometer value", isAlert = true)
                false
            }
        }
    }

    private fun updateBikeIssuesSummary() {
        val issues = appSettings.getBikeIssues()
        val openCount = issues.count { !it.isResolved }
        if (openCount > 0) {
            binding.tabSupport.tvIssuesCountBadge.text = "$openCount Open"
            binding.tabSupport.tvIssuesCountBadge.backgroundTintList = ColorStateList.valueOf(currentTheme.subtleColor)
            binding.tabSupport.tvIssuesCountBadge.setTextColor(currentTheme.accentColor)
        } else {
            binding.tabSupport.tvIssuesCountBadge.text = "0 Pending"
            binding.tabSupport.tvIssuesCountBadge.backgroundTintList = ColorStateList.valueOf(if (currentTheme.isLight) Color.parseColor("#EAECEF") else Color.parseColor("#0B1E16"))
            binding.tabSupport.tvIssuesCountBadge.setTextColor(ContextCompat.getColor(this, R.color.status_connected))
        }
    }

    private fun showBikeIssuesChecklistDialog() {
        provideHapticFeedback()
        val dialog = BottomSheetDialog(this, R.style.ObsidianBottomSheetDialog)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 40, 48, 48)
            setBackgroundColor(currentTheme.cardColor)
        }

        val title = TextView(this).apply {
            text = "Bike Issues & Repair Checklist"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(currentTheme.textPrimaryColor)
        }
        val subtitle = TextView(this).apply {
            text = "Track mechanical symptoms and parts needing attention before your next service."
            textSize = 12f
            setTextColor(currentTheme.textTertiaryColor)
            setPadding(0, 8, 0, 24)
        }
        root.addView(title)
        root.addView(subtitle)

        // Input row
        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 24)
        }
        val etNewIssue = createThemedEditText(
            hintText = "Add issue (e.g. front brake squeal)..."
        ).apply {
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnAdd = MaterialButton(this).apply {
            text = "Add"
            textSize = 12f
            backgroundTintList = ColorStateList.valueOf(currentTheme.primaryColor)
            setTextColor(currentTheme.onPrimaryColor)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = 16
            }
        }
        inputRow.addView(etNewIssue)
        inputRow.addView(btnAdd)
        root.addView(inputRow)

        val scrollView = NestedScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(300))
        }
        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scrollView.addView(listContainer)
        root.addView(scrollView)

        fun renderIssues() {
            listContainer.removeAllViews()
            val issues = appSettings.getBikeIssues()
            if (issues.isEmpty()) {
                val emptyTv = TextView(this).apply {
                    text = "No issues logged. Your bike is running in top condition."
                    textSize = 13f
                    setTextColor(currentTheme.textTertiaryColor)
                    setPadding(0, 32, 0, 32)
                    gravity = Gravity.CENTER
                }
                listContainer.addView(emptyTv)
                return
            }

            for (issue in issues) {
                val itemRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 16, 0, 16)
                }
                val chk = MaterialCheckBox(this).apply {
                    isChecked = issue.isResolved
                    buttonTintList = ColorStateList.valueOf(currentTheme.accentColor)
                    setOnCheckedChangeListener { _, _ ->
                        provideHapticFeedback()
                        appSettings.toggleBikeIssue(issue.id)
                        updateBikeIssuesSummary()
                        renderIssues()
                    }
                }
                val textLayout = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setPadding(8, 0, 8, 0)
                }
                val tvDesc = TextView(this).apply {
                    text = issue.title
                    textSize = 14f
                    if (issue.isResolved) {
                        paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                        setTextColor(currentTheme.textTertiaryColor)
                    } else {
                        setTextColor(currentTheme.textPrimaryColor)
                    }
                }
                val tvDate = TextView(this).apply {
                    text = if (issue.isResolved) "Resolved • ${issue.dateLogged}" else "Added • ${issue.dateLogged}"
                    textSize = 10f
                    setTextColor(currentTheme.textTertiaryColor)
                }
                textLayout.addView(tvDesc)
                textLayout.addView(tvDate)

                val btnDel = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = "Del"
                    textSize = 10f
                    setPadding(0, 0, 0, 0)
                    minWidth = 0
                    minimumWidth = 0
                    layoutParams = LinearLayout.LayoutParams(dpToPx(44), dpToPx(32))
                    setOnClickListener {
                        provideHapticFeedback()
                        appSettings.deleteBikeIssue(issue.id)
                        updateBikeIssuesSummary()
                        renderIssues()
                    }
                }

                itemRow.addView(chk)
                itemRow.addView(textLayout)
                itemRow.addView(btnDel)
                listContainer.addView(itemRow)
            }
        }

        btnAdd.setOnClickListener {
            provideHapticFeedback()
            val desc = etNewIssue.text.toString().trim()
            if (desc.isNotBlank()) {
                appSettings.addBikeIssue(desc)
                etNewIssue.text?.clear()
                updateBikeIssuesSummary()
                renderIssues()
            }
        }

        renderIssues()
        dialog.setContentView(root)
        dialog.show()
    }

    @SuppressLint("SetTextI18n")
    private fun observeMaintenance() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                maintenanceManager.status.collectLatest { s ->
                    updateHeroRangeDisplay()
                    binding.tabSupport.tvChainRemaining.text = String.format(Locale.US, "%.0f km left", s.chainLubeRemainingKm)
                    binding.tabSupport.progressChain.setProgressCompat(s.chainLubePercent, areMotionAnimationsEnabled())
                    binding.tabSupport.tvSupportChainRemaining.text = String.format(Locale.US, "Chain Lube: %.0f km left", s.chainLubeRemainingKm.coerceAtLeast(0.0))

                    if (s.isServiceOverdue) {
                        binding.tabSupport.tvSupportServiceRemaining.text = "OVERDUE"
                        binding.tabSupport.tvSupportServiceRemainingUnit.visibility = View.GONE
                        binding.tabSupport.tvSupportServiceRemaining.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_disconnected))
                        binding.tabSupport.tvServiceHistorySummary.text = "Service Overdue • Immediate maintenance required"
                        binding.tabSupport.progressSupportService.setProgressCompat(100, areMotionAnimationsEnabled())
                        binding.tabSupport.tvSupportHealthNote.text = "Schedule periodic service to maintain engine longevity"
                        binding.tabSupport.tvServiceRemaining.text = String.format(Locale.US, "OVERDUE by %.0f km", s.serviceOverdueKm)
                        binding.tabSupport.tvServiceRemaining.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_disconnected))
                        binding.tabSupport.progressService.setProgressCompat(100, areMotionAnimationsEnabled())
                    } else {
                        binding.tabSupport.tvSupportServiceRemaining.text = String.format(Locale.US, "%.0f", s.serviceRemainingKm.coerceAtLeast(0.0))
                        binding.tabSupport.tvSupportServiceRemainingUnit.visibility = View.VISIBLE
                        binding.tabSupport.tvSupportServiceRemaining.setTextColor(currentTheme.accentColor)
                        val serviceInterval = if (s.nextServiceTargetOdoKm <= 750.0) 500.0 else MaintenanceManager.SERVICE_INTERVAL_KM
                        val serviceElapsed = (serviceInterval - s.serviceRemainingKm.coerceIn(0.0, serviceInterval))
                        val serviceProgress = ((serviceElapsed / serviceInterval) * 100).toInt().coerceIn(0, 100)
                        binding.tabSupport.progressSupportService.setProgressCompat(serviceProgress, areMotionAnimationsEnabled())
                        binding.tabSupport.tvServiceHistorySummary.text = "Periodic Service • $serviceProgress% of cycle elapsed"
                        binding.tabSupport.tvSupportHealthNote.text = String.format(Locale.US, "Next routine service due in %.0f km", s.serviceRemainingKm.coerceAtLeast(0.0))
                        binding.tabSupport.tvServiceRemaining.text = String.format(Locale.US, "%.0f km left (Target: %.0f km)", s.serviceRemainingKm, s.nextServiceTargetOdoKm)
                        binding.tabSupport.tvServiceRemaining.setTextColor(if (s.isServiceDue) ContextCompat.getColor(this@MainActivity, R.color.amber_accent) else currentTheme.accentColor)
                        binding.tabSupport.progressService.setProgressCompat(s.servicePercent, areMotionAnimationsEnabled())
                    }

                    if (s.isChainLubeDue) {
                        binding.tabSupport.tvChainRemaining.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_scanning))
                    } else {
                        binding.tabSupport.tvChainRemaining.setTextColor(currentTheme.accentColor)
                    }
                }
            }
        }
    }

    @SuppressLint("SetTextI18n")
    private fun observeFuelLog() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    fuelLogManager.stats.collectLatest { stats ->
                        updateHeroRangeDisplay()
                        updateBikeInvestmentDisplay()
                        if (stats.averageKmpl > 0.0) {
                            binding.tabFuel.tvAvgMileage.text = if (stats.isEstimatedMileage) {
                                "~${formatDecimal(stats.averageKmpl)}"
                            } else {
                                formatDecimal(stats.averageKmpl)
                            }
                            binding.tabFuel.tvAvgMileageUnit.text = if (stats.isEstimatedMileage) "km/l est." else "km/l"
                            binding.tabFuel.tvAvgMileageUnit.visibility = View.VISIBLE
                        } else {
                            binding.tabFuel.tvAvgMileage.text = "--"
                            binding.tabFuel.tvAvgMileageUnit.text = "km/l"
                            binding.tabFuel.tvAvgMileageUnit.visibility = View.VISIBLE
                        }
                        if (stats.costPerKm > 0.0) {
                            binding.tabFuel.tvCostPerKm.text = String.format(Locale.US, "Cost: %s%.2f / km", appSettings.currentCurrencySymbol, stats.costPerKm)
                        } else {
                            binding.tabFuel.tvCostPerKm.text = "Cost: -- / km"
                        }
                    }
                }
                launch {
                    fuelLogManager.entries.collectLatest { entries ->
                        if (currentActiveTabId == R.id.nav_fuel) {
                            fuelListThemeDirty = false
                            updateFuelList(entries)
                        } else {
                            fuelListThemeDirty = true
                        }
                    }
                }
                launch {
                    pennyWiseSyncManager.syncState.collectLatest { state ->
                        binding.tabFuel.tvPennyWiseSyncStatus.text = state.statusMessage
                        val metaSuffix = if (state.isSyncing) {
                            "Syncing..."
                        } else if (state.lastSyncMs > 0L) {
                            val ago = android.text.format.DateUtils.getRelativeTimeSpanString(
                                state.lastSyncMs,
                                System.currentTimeMillis(),
                                android.text.format.DateUtils.MINUTE_IN_MILLIS
                            )
                            "Last checked $ago"
                        } else {
                            "Matches Petrol & Fuel"
                        }
                        val filePart = state.lastFileName.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                        val countPart = if (state.lastScannedCount > 0 || state.lastMatchedCount > 0) {
                            " (${state.lastScannedCount}tx/${state.lastMatchedCount}fuel/+${state.lastAddedCount})"
                        } else {
                            ""
                        }
                        setTextIfChanged(binding.tabFuel.tvPennyWiseSyncMeta, "${state.folderLabel} • $metaSuffix$filePart$countPart")
                        binding.tabFuel.btnPennyWiseSyncNow.isEnabled = !state.isSyncing
                        binding.tabFuel.btnPennyWiseSyncNow.alpha = if (state.isSyncing) 0.5f else 1.0f
                        binding.tabFuel.btnPennyWisePullFile.isEnabled = !state.isSyncing
                        binding.tabFuel.btnPennyWisePullFile.alpha = if (state.isSyncing) 0.5f else 1.0f
                        binding.tabFuel.btnPennyWisePickFolder.text = if (state.isConfigured) "Change Folder" else "Pick Folder"
                        isBindingPennyWiseToggle = true
                        try {
                            if (binding.tabFuel.switchPennyWiseImportPast.isChecked != state.importPastEntries) {
                                binding.tabFuel.switchPennyWiseImportPast.isChecked = state.importPastEntries
                            }
                        } finally {
                            isBindingPennyWiseToggle = false
                        }
                    }
                }
            }
        }
    }

    @SuppressLint("SetTextI18n")
    private fun updateFuelList(entries: List<com.pulsarnav.app.maintenance.FuelEntry>) {
        val prompt = FuelEconomyCalculator.evaluateRiderFuelPrompt(
            bikeOdoKm = maintenanceManager.status.value.totalOdometerKm,
            fuelLiters = appSettings.fuelLevelLiters,
            reserveLiters = appSettings.getActiveBikeProfile().reserveCapacityLiters,
            projectedDteKm = appSettings.projectedDteKm,
            lastSyncedTimestampMs = appSettings.lastSyncedTimestampMs,
            nowMs = System.currentTimeMillis(),
            entries = entries,
            stats = fuelLogManager.stats.value
        )
        val currSymbol = appSettings.currentCurrencySymbol
        val signature = buildString(128 + entries.size * 64) {
            val fs = '\u001F'
            val rs = '\u001E'
            append(currentTheme.cardColor).append(fs)
            append(currentTheme.cardBorderColor).append(fs)
            append(currentTheme.accentColor).append(fs)
            append(currentTheme.subtleColor).append(fs)
            append(currentTheme.textPrimaryColor).append(fs)
            append(currentTheme.textSecondaryColor).append(fs)
            append(currentTheme.textTertiaryColor).append(rs)
            append(currSymbol).append(rs)
            append(prompt.type.name).append(fs).append(prompt.title).append(fs).append(prompt.message).append(fs).append(prompt.ctaLabel)
            for (entry in entries) {
                append(rs).append(entry.id)
                append(fs).append(entry.timestampMs)
                append(fs).append(entry.formattedDate)
                append(fs).append(entry.odometerKm)
                append(fs).append(entry.liters)
                append(fs).append(entry.totalCostInr)
                append(fs).append(entry.calculatedKmpl)
                append(fs).append(entry.isFullTank)
                append(fs).append(entry.tankBarsAfter)
                append(fs).append(entry.effectiveFillType().name)
                append(fs).append(entry.effectivePricePerLiter())
            }
        }
        if (signature == lastFuelListSignature && binding.tabFuel.layoutFuelList.childCount > 0) {
            return
        }
        lastFuelListSignature = signature

        val inflater = LayoutInflater.from(this)
        binding.tabFuel.layoutFuelList.removeAllViews()

        if (prompt.type != FuelPromptType.NONE) {
            val promptView = inflater.inflate(R.layout.item_fuel_prompt, binding.tabFuel.layoutFuelList, false)
            (promptView as? com.google.android.material.card.MaterialCardView)?.let { card ->
                card.setCardBackgroundColor(currentTheme.subtleColor)
                card.strokeColor = currentTheme.accentColor
            }
            promptView.findViewById<TextView>(R.id.tvFuelPromptTitle).apply {
                text = prompt.title
                setTextColor(currentTheme.textPrimaryColor)
            }
            promptView.findViewById<TextView>(R.id.tvFuelPromptMessage).apply {
                text = prompt.message
                setTextColor(currentTheme.textSecondaryColor)
            }
            promptView.findViewById<MaterialButton>(R.id.btnFuelPromptAction).apply {
                text = prompt.ctaLabel
                backgroundTintList = ColorStateList.valueOf(currentTheme.accentColor)
                setTextColor(Color.WHITE)
                setOnClickListener {
                    provideHapticFeedback()
                    if (prompt.ctaLabel == "Sync Now") {
                        showClusterRecalibrateBottomSheet()
                    } else {
                        showRefuelBottomSheet()
                    }
                }
            }
            binding.tabFuel.layoutFuelList.addView(promptView)
        }

        if (entries.isEmpty()) {
            val emptyView = TextView(this).apply {
                text = "No refuel records yet. Tap 'Log Refueling' above to track fuel & economy."
                setTextColor(currentTheme.textTertiaryColor)
                textSize = 13f
                setPadding(10, 20, 10, 20)
            }
            binding.tabFuel.layoutFuelList.addView(emptyView)
            return
        }
        for (entry in entries) {
            val view = inflater.inflate(R.layout.item_fuel, binding.tabFuel.layoutFuelList, false)
            (view as? com.google.android.material.card.MaterialCardView)?.let { card ->
                card.setCardBackgroundColor(currentTheme.cardColor)
                card.strokeColor = currentTheme.cardBorderColor
                card.isClickable = true
                card.isFocusable = true
                card.setOnClickListener {
                    provideHapticFeedback()
                    showRefuelBottomSheet(entry)
                }
            }
            view.findViewById<TextView>(R.id.tvFuelDate).apply {
                text = entry.formattedDate
                setTextColor(currentTheme.textPrimaryColor)
            }
            view.findViewById<TextView>(R.id.tvFuelFillTag)?.apply {
                val fill = entry.effectiveFillType()
                text = "• ${fill.displayLabel}"
                setTextColor(if (fill == FuelFillType.PARTIAL) currentTheme.textTertiaryColor else currentTheme.accentColor)
            }
            val effRate = entry.effectivePricePerLiter()
            val rateSuffix = if (effRate > 0.0) " @ $currSymbol${formatDecimal(effRate, 1)}/L" else ""
            view.findViewById<TextView>(R.id.tvFuelOdo).apply {
                text = "Odo: ${formatDecimal(entry.odometerKm)} km • ${formatDecimal(entry.liters, 2)} L$rateSuffix"
                setTextColor(currentTheme.textSecondaryColor)
            }
            val tvCost = view.findViewById<TextView>(R.id.tvFuelCost)
            tvCost.text = String.format(Locale.US, "%s%.0f", currSymbol, entry.totalCostInr)
            tvCost.setTextColor(currentTheme.accentColor)
            val mileageView = view.findViewById<TextView>(R.id.tvFuelMileage)
            val kmpl = entry.calculatedKmpl
            if (kmpl != null) {
                mileageView.text = "${formatDecimal(kmpl)} km/l"
                mileageView.visibility = View.VISIBLE
            } else {
                mileageView.visibility = View.GONE
            }
            binding.tabFuel.layoutFuelList.addView(view)
        }
    }

    private fun launchEmergencyHospitals() {
        provideHapticFeedback()
        val uri = Uri.parse("geo:0,0?q=hospitals+emergency+near+me")
        val mapIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage("com.google.android.apps.maps")
        }
        try {
            startActivity(mapIntent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/hospitals+emergency+near+me")))
            } catch (_: Exception) {
                showFeedback("Could not open Maps for nearest hospitals", isAlert = true)
            }
        }
    }


    private fun showEmergencyMedicalDialog() {
        provideHapticFeedback()
        val bloodGroups = arrayOf("O+ Positive", "O- Negative", "A+ Positive", "A- Negative", "B+ Positive", "B- Negative", "AB+ Positive", "AB- Negative")
        showM3FormBottomSheet(
            icon = "🩺",
            title = "Medical & ICE Profile",
            subtitle = "Attached to Emergency SOS SMS messages and your Home Medical ID",
            spinnerSpec = M3FormSpinnerSpec(
                label = "Rider Blood Group",
                options = bloodGroups,
                selectedValue = appSettings.riderBloodGroup
            ),
            fields = listOf(
                M3FormFieldSpec("ICE Contact Name / Relation", appSettings.emergencyContactName),
                M3FormFieldSpec("ICE Phone Number", appSettings.emergencyContactPhone, android.text.InputType.TYPE_CLASS_PHONE),
                M3FormFieldSpec("Medical Allergies / Notes", appSettings.medicalNotes, minLines = 2)
            ),
            primaryLabel = "Save Medical Profile"
        ) { values, spinnerVal ->
            appSettings.riderBloodGroup = spinnerVal ?: appSettings.riderBloodGroup
            appSettings.emergencyContactName = values[0].ifBlank { "Family / ICE" }
            appSettings.emergencyContactPhone = values[1].ifBlank { appSettings.getActiveCountryProfile().sosNumber }
            appSettings.medicalNotes = values[2].ifBlank { "No known allergies" }
            updateEmergencyHomeCard()
            recordSyncTime()
            showFeedback("Emergency medical profile saved!")
            true
        }
    }

    private fun updateEmergencyHomeCard() {
        val blood = if (appSettings.riderBloodGroup.isNotBlank() && appSettings.riderBloodGroup != "Not Specified") "${appSettings.riderBloodGroup}" else "Blood Group --"
        binding.tabCockpit.tvBloodGroupBadge.text = blood
        val icePhone = appSettings.emergencyContactPhone
        binding.tabCockpit.tvEmergencyContactName.text = if (icePhone.isNotBlank()) "ICE: $icePhone" else "ICE: Not Configured"
        val iceName = appSettings.emergencyContactName
        val med = appSettings.medicalNotes
        binding.tabCockpit.tvEmergencyMedicalNotes.text = when {
            iceName.isNotBlank() && med.isNotBlank() -> "$iceName • $med"
            iceName.isNotBlank() -> iceName
            med.isNotBlank() -> med
            else -> "Tap to configure ICE emergency contact & info"
        }
    }

    private fun getArrowForManeuver(m: Maneuver): String {
        return when (m) {
            Maneuver.TURN_LEFT, Maneuver.KEEP_LEFT, Maneuver.FORK_LEFT, Maneuver.RAMP_LEFT -> "⬅"
            Maneuver.TURN_RIGHT, Maneuver.KEEP_RIGHT, Maneuver.FORK_RIGHT, Maneuver.RAMP_RIGHT -> "➡"
            Maneuver.TURN_SHARP_LEFT -> "↙"
            Maneuver.TURN_SHARP_RIGHT -> "↘"
            Maneuver.TURN_SLIGHT_LEFT -> "↖"
            Maneuver.TURN_SLIGHT_RIGHT -> "↗"
            Maneuver.U_TURN_LEFT -> "↩"
            Maneuver.U_TURN_RIGHT -> "↪"
            Maneuver.ROUNDABOUT_LEFT -> "↺"
            Maneuver.ROUNDABOUT_RIGHT -> "↻"
            Maneuver.DESTINATION_REACHED -> "ARRIVED"
            else -> "⬆"
        }
    }
}
