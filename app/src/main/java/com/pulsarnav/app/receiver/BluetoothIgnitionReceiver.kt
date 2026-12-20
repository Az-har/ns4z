package com.pulsarnav.app.receiver

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.pulsarnav.app.ble.BajajBleManager
import com.pulsarnav.app.data.AppSettings
import com.pulsarnav.app.service.BikeBleForegroundService

/**
 * Automates motorcycle connection lifecycle when the bike's ignition turns ON or OFF.
 */
class BluetoothIgnitionReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "IgnitionReceiver"
    }

    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != BluetoothDevice.ACTION_ACL_CONNECTED && action != BluetoothDevice.ACTION_ACL_DISCONNECTED) {
            return
        }
        val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        } ?: return

        val canReadBt = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
        if (!canReadBt) return

        val deviceName = try { device.name } catch (_: Exception) { null } ?: ""
        val deviceAddress = device.address ?: ""

        Log.d(TAG, "Event: $action | Device: '$deviceName' [$deviceAddress]")

        val isBike = isBikeDevice(deviceName, deviceAddress, context)
        if (!isBike) return

        val settings = AppSettings.getInstance(context)
        val bleManager = BajajBleManager.getInstance(context)

        when (action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                bleManager.onSystemAclConnected()
                if (!settings.isAutoConnectEnabled) {
                    Log.d(TAG, "Auto-connect disabled by user; ignoring ACL_CONNECTED for '$deviceName'")
                    return
                }
                Log.i(TAG, "Cluster Ignition ON ($deviceName)! Starting Keep-Alive BLE Service & Auto-Connect...")
                BikeBleForegroundService.start(context)
                val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                val canRunScan = BikeBleForegroundService.isRunning() ||
                    pm?.isIgnoringBatteryOptimizations(context.packageName) == true
                if (canRunScan) {
                    bleManager.startAutoConnect(force = true)
                } else {
                    Log.w(TAG, "Skipping background auto-connect scan: FGS not started and battery optimization not exempted")
                }
            }

            BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                Log.i(TAG, "Cluster ACL_DISCONNECTED ($deviceName) — scheduling debounced trip/parking check...")
                bleManager.onSystemAclDisconnected()
                if (!bleManager.isLinkReady) {
                    try {
                        BikeBleForegroundService.stopTftMirror(context)
                    } catch (_: Exception) {}
                }
            }
        }
    }

    private fun isBikeDevice(name: String, address: String, context: Context): Boolean {
        val savedMac = AppSettings.getInstance(context).lastConnectedBikeMac.ifBlank {
            context.getSharedPreferences("pulsarnav_prefs", Context.MODE_PRIVATE)
                .getString("last_connected_bike_address", null).orEmpty()
        }
        if (savedMac.isNotBlank() && address.equals(savedMac, ignoreCase = true)) {
            return true
        }
        val lower = name.lowercase()
        return lower.contains("bajaj") || lower.contains("pulsar") || lower.contains("rouser") || lower.contains("ns400") || lower.contains("1854")
    }
}
