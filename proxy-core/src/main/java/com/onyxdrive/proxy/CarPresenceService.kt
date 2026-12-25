package com.onyxdrive.proxy

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * CompanionDeviceService listening for the paired car head unit (`myChevrolet` or user-configured
 * Bluetooth device) appearing/disappearing and automatically starting/stopping [ProxyService]
 * plus triggering [AaStarterAccessibilityService] when Head Unit Server auto-start is enabled.
 *
 * Ported & modernized from `refs/aa-proxy-wireless/CarPresenceService.kt`.
 */
@RequiresApi(Build.VERSION_CODES.S)
class CarPresenceService : CompanionDeviceService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onDeviceAppeared(address: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
        handlePresence(address = address, displayName = null, appeared = true)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onDeviceDisappeared(address: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
        handlePresence(address = address, displayName = null, appeared = false)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        handlePresence(
            address = associationInfo.deviceMacAddress?.toString(),
            displayName = associationInfo.displayName?.toString(),
            appeared = true
        )
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onDeviceDisappeared(associationInfo: AssociationInfo) {
        handlePresence(
            address = associationInfo.deviceMacAddress?.toString(),
            displayName = associationInfo.displayName?.toString(),
            appeared = false
        )
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun handlePresence(address: String?, displayName: String?, appeared: Boolean) {
        val repo = ProxyPreferencesRepository(this)
        scope.launch {
            val settings = repo.currentSettings()
            val savedMac = repo.getLastCarAddress()
            val matches = CarBluetoothMatcher.matches(
                deviceName = displayName,
                deviceAddress = address,
                targetBluetoothName = settings.targetBluetoothName,
                savedMacAddress = savedMac
            )
            if (!matches) return@launch

            if (appeared) {
                Log.i(TAG, "Companion car appeared: name=$displayName")
                if (!address.isNullOrBlank()) repo.updateLastCarAddress(address)
                triggerCarConnected(this@CarPresenceService, settings)
            } else {
                Log.i(TAG, "Companion car disappeared: name=$displayName")
                ProxyService.notifyCarAbsent(this@CarPresenceService)
            }
        }
    }

    companion object {
        private const val TAG = "OnyxCarPresence"

        internal fun triggerCarConnected(context: Context, settings: ProxySettings) {
            val appCtx = context.applicationContext
            if (settings.autoStartHeadUnitServer &&
                AaStarterAccessibilityService.isAccessibilityEnabled(appCtx) &&
                !AaStarterAccessibilityService.isHeadUnitServerRunning()
            ) {
                AaStarterAccessibilityService.requestAutoStart(appCtx)
            }
            if (settings.autoConnectBluetooth) {
                ProxyServiceController.startWirelessProxy(appCtx)
            }
        }
    }
}

/**
 * Pure Kotlin helper matching incoming Bluetooth devices against the configured target name
 * (default `"myChevrolet"`) or previously learned MAC address.
 */
internal object CarBluetoothMatcher {
    fun matches(
        deviceName: String?,
        deviceAddress: String?,
        targetBluetoothName: String,
        savedMacAddress: String?
    ): Boolean {
        val target = targetBluetoothName.trim()
        val nameMatch = target.isNotEmpty() &&
            !deviceName.isNullOrBlank() &&
            deviceName.contains(target, ignoreCase = true)
        val macMatch = !savedMacAddress.isNullOrBlank() &&
            !deviceAddress.isNullOrBlank() &&
            deviceAddress.equals(savedMacAddress, ignoreCase = true)
        return nameMatch || macMatch
    }
}

/**
 * Manifest-registered receiver catching classic Bluetooth ACL connect/disconnect broadcasts
 * for `myChevrolet` (or user-configured device) across Android 9–17 / Samsung One UI.
 */
class CarBluetoothReceiver : BroadcastReceiver() {

    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appCtx = context.applicationContext

        if (action == Intent.ACTION_BOOT_COMPLETED) {
            ScreenDimmer.restoreIfIdle(appCtx)
            return
        }

        if (action != BluetoothDevice.ACTION_ACL_CONNECTED &&
            action != BluetoothDevice.ACTION_ACL_DISCONNECTED
        ) {
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            appCtx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        @Suppress("DEPRECATION")
        val device: BluetoothDevice = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        } ?: return

        val pendingResult = goAsync()
        val repo = ProxyPreferencesRepository(appCtx)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val settings = repo.currentSettings()
                val savedMac = repo.getLastCarAddress()
                val deviceName = runCatching { device.name }.getOrNull()
                val deviceAddress = runCatching { device.address }.getOrNull()
                val matches = CarBluetoothMatcher.matches(
                    deviceName = deviceName,
                    deviceAddress = deviceAddress,
                    targetBluetoothName = settings.targetBluetoothName,
                    savedMacAddress = savedMac
                )
                if (!matches) return@launch

                if (action == BluetoothDevice.ACTION_ACL_CONNECTED) {
                    Log.i(TAG, "Bluetooth ACL connected to target car: $deviceName")
                    if (!deviceAddress.isNullOrBlank()) repo.updateLastCarAddress(deviceAddress)
                    CarPresenceService.triggerCarConnected(appCtx, settings)
                } else {
                    Log.i(TAG, "Bluetooth ACL disconnected from target car: $deviceName")
                    ProxyService.notifyCarAbsent(appCtx)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        const val TAG = "OnyxCarBtReceiver"
    }
}
