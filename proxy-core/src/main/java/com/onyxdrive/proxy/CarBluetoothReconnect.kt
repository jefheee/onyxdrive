package com.onyxdrive.proxy

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Recovers dropped classic Bluetooth audio profiles (A2DP + HFP) for the user's car head unit
 * (e.g. `myChevrolet`) when [ProxySettings.autoConnectBluetooth] is enabled.
 *
 * Ported & modernized from `refs/ft-app/CarBluetoothReconnect.kt`.
 */
@SuppressLint("MissingPermission")
class CarBluetoothReconnect(
    context: Context,
    private val preferencesRepository: ProxyPreferencesRepository = ProxyPreferencesRepository(context),
    private val adapter: BluetoothAdapter? =
        context.applicationContext.getSystemService(BluetoothManager::class.java)?.adapter,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val hasPermission: () -> Boolean = { hasBluetoothPermissions(context.applicationContext) },
    private val projectionAudio: () -> Boolean = { false },
    private val requestConnection: (BluetoothProfile, BluetoothDevice) -> Boolean = { proxy, device ->
        proxy.javaClass.getMethod("connect", BluetoothDevice::class.java).invoke(proxy, device) == true
    }
) : AutoCloseable {

    private val appContext = context.applicationContext
    private val profiles = mutableMapOf<Int, BluetoothProfile>()
    private val listeners = mutableMapOf<Int, BluetoothProfile.ServiceListener>()
    private val unavailableProfiles = mutableSetOf<Int>()
    private var activeRoundProfiles = emptySet<Int>()
    private val connected = mutableSetOf<Int>()
    private val missing = mutableSetOf<Int>()
    private val attempts = mutableMapOf<Int, Int>()
    private val stableConnections = mutableMapOf<Int, Job>()

    private var settingsJob: Job? = null
    private var recoveryJob: Job? = null
    private var generation = 0
    private var foundDeferred: CompletableDeferred<Unit>? = null
    private var ownDiscovery = false
    private var registered = false
    private var started = false
    private var closed = false

    private var currentSettings: ProxySettings = ProxySettings()
    private var targetAddress: String = ""
    private var projectionAudioActive = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            intent ?: return
            try {
                when (intent.action) {
                    BluetoothAdapter.ACTION_STATE_CHANGED -> refresh()
                    BluetoothDevice.ACTION_FOUND -> extractDevice(intent)?.let(::onDeviceFound)
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> extractDevice(intent)?.let { car ->
                        if (isTarget(car)) {
                            connected.toList().forEach { id ->
                                onConnectionChanged(
                                    id,
                                    car,
                                    BluetoothProfile.STATE_DISCONNECTED,
                                    BluetoothProfile.STATE_CONNECTED
                                )
                            }
                        }
                    }

                    BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
                    BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> extractDevice(intent)?.let { car ->
                        val profileId = if (intent.action == BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED) {
                            BluetoothProfile.A2DP
                        } else {
                            BluetoothProfile.HEADSET
                        }
                        onConnectionChanged(
                            profileId,
                            car,
                            intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1),
                            intent.getIntExtra(BluetoothProfile.EXTRA_PREVIOUS_STATE, -1)
                        )
                    }
                }
            } catch (_: SecurityException) {
                cancelRecovery()
                Log.w(TAG, "Bluetooth permission missing while handling broadcast; pausing recovery")
            }
        }
    }

    fun start() {
        if (started || closed) return
        started = true
        settingsJob = scope.launch {
            targetAddress = preferencesRepository.getLastCarAddress().orEmpty()
            preferencesRepository.settingsFlow.collect { settings ->
                currentSettings = settings
                resolveBondedTargetIfBlank(settings.targetBluetoothName)
                refresh()
            }
        }
    }

    internal fun refresh() {
        if (closed) return
        if (!currentSettings.autoConnectBluetooth) {
            disable()
            return
        }
        if (!registered) {
            runCatching {
                ContextCompat.registerReceiver(
                    appContext,
                    receiver,
                    IntentFilter().apply {
                        addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                        addAction(BluetoothDevice.ACTION_FOUND)
                        addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
                        addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
                        addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
                    },
                    ContextCompat.RECEIVER_EXPORTED
                )
                registered = true
            }.onFailure {
                Log.w(TAG, "Failed to register Bluetooth receiver: ${it.javaClass.simpleName}")
            }
        }
        if (!available()) {
            cancelRecovery()
            resetAttempts()
            releaseProfiles()
            connected.clear()
            return
        }
        for (profileId in PROFILE_IDS) {
            if (profileId in listeners) continue
            val listener = object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    if (closed || !currentSettings.autoConnectBluetooth || listeners[profileId] !== this) {
                        runCatching { adapter?.closeProfileProxy(profile, proxy) }
                        return
                    }
                    unavailableProfiles.remove(profileId)
                    profiles.put(profileId, proxy)?.takeIf { it !== proxy }?.let { old ->
                        runCatching { adapter?.closeProfileProxy(profileId, old) }
                    }
                    reconcileConnectedDevices(profileId, proxy)
                    updateRecovery()
                }

                override fun onServiceDisconnected(profile: Int) {
                    if (listeners[profileId] !== this) return
                    unavailableProfiles.add(profileId)
                    stableConnections.remove(profileId)?.cancel()
                    updateRecovery()
                }
            }
            listeners[profileId] = listener
            val ok = runCatching {
                adapter?.getProfileProxy(appContext, listener, profileId)
            }.getOrNull() == true
            if (!ok) listeners.remove(profileId)
        }
        val audioActive = projectionAudio()
        if (audioActive != projectionAudioActive) {
            projectionAudioActive = audioActive
            Log.i(
                TAG,
                if (audioActive) "Projection carries media; pausing A2DP recovery (HFP stays active)"
                else "Projection released media route; A2DP recovery re-enabled"
            )
        }
        updateRecovery()
    }

    private fun resolveBondedTargetIfBlank(targetName: String) {
        if (!available() || targetName.isBlank()) return
        val matched = runCatching {
            adapter?.bondedDevices?.firstOrNull { device ->
                device.name?.contains(targetName, ignoreCase = true) == true
            }
        }.getOrNull() ?: return
        if (!targetAddress.equals(matched.address, ignoreCase = true)) {
            cancelRecovery()
            resetAttempts()
            connected.clear()
            targetAddress = matched.address
            scope.launch { preferencesRepository.updateLastCarAddress(matched.address) }
        }
    }

    private fun reconcileConnectedDevices(id: Int, proxy: BluetoothProfile) {
        runCatching {
            proxy.connectedDevices.forEach { device ->
                onConnectionChanged(id, device, BluetoothProfile.STATE_CONNECTED, -1)
            }
        }
    }

    internal fun onConnectionChanged(id: Int, car: BluetoothDevice, state: Int, previous: Int) {
        if (closed || !currentSettings.autoConnectBluetooth || !available()) return
        if (state == BluetoothProfile.STATE_CONNECTED) rememberCar(car)
        if (!isTarget(car)) return

        when (state) {
            BluetoothProfile.STATE_CONNECTED -> {
                val newlyConnected = connected.add(id)
                missing.remove(id)
                updateRecovery()
                if ((newlyConnected || stableConnections[id] == null) && attempts.getOrDefault(id, 0) > 0) {
                    stableConnections[id] = scope.launch {
                        delay(STABLE_CONNECTION_MS)
                        attempts.remove(id)
                        stableConnections.remove(id)
                        Log.i(TAG, "${profileName(id)} stable; recovery attempt budget reset")
                    }
                }
            }

            BluetoothProfile.STATE_DISCONNECTED -> {
                stableConnections.remove(id)?.cancel()
                val wasConnected = connected.remove(id)
                if (wasConnected || previous == BluetoothProfile.STATE_CONNECTED) {
                    if (attempts.getOrDefault(id, 0) < MAX_ATTEMPTS) {
                        missing.add(id)
                    } else {
                        Log.w(TAG, "Paused ${profileName(id)} recovery after $MAX_ATTEMPTS attempts")
                    }
                    updateRecovery()
                }
            }
        }
    }

    private fun rememberCar(car: BluetoothDevice) {
        val known = isTarget(car)
        val targetName = currentSettings.targetBluetoothName
        val named = targetName.isNotBlank() &&
            car.name?.contains(targetName, ignoreCase = true) == true
        val automotive = car.bluetoothClass?.deviceClass == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO
        if (car.bondState == BluetoothDevice.BOND_BONDED && (known || named || automotive)) {
            if (!known) {
                cancelRecovery()
                resetAttempts()
                connected.clear()
                targetAddress = car.address
                scope.launch { preferencesRepository.updateLastCarAddress(car.address) }
            }
        }
    }

    internal fun onDeviceFound(car: BluetoothDevice) {
        if (!closed && currentSettings.autoConnectBluetooth &&
            isTarget(car) && car.bondState == BluetoothDevice.BOND_BONDED
        ) {
            foundDeferred?.complete(Unit)
        }
    }

    private fun isTarget(car: BluetoothDevice): Boolean =
        targetAddress.isNotBlank() && car.address.equals(targetAddress, ignoreCase = true)

    private fun available(): Boolean = runCatching {
        !closed && currentSettings.autoConnectBluetooth && hasPermission() && adapter?.isEnabled == true
    }.getOrDefault(false)

    private fun profileAllowed(id: Int): Boolean =
        id != BluetoothProfile.A2DP || !projectionAudio()

    private fun usableProfile(id: Int): BluetoothProfile? =
        profiles[id]?.takeUnless { id in unavailableProfiles }

    private fun pendingProfiles(): List<Int> = PROFILE_IDS.filter { id ->
        id in missing &&
            profileAllowed(id) &&
            usableProfile(id) != null &&
            attempts.getOrDefault(id, 0) < MAX_ATTEMPTS
    }

    private fun updateRecovery() {
        val active = activeRoundProfiles.any { id ->
            id in missing && profileAllowed(id) && usableProfile(id) != null
        }
        if (pendingProfiles().isEmpty() && !active) {
            cancelRecovery(clearMissing = false)
        } else {
            recover()
        }
    }

    private fun recover() {
        if (recoveryJob?.isActive == true || pendingProfiles().isEmpty() || !available() || !registered) return
        val address = targetAddress
        val car = runCatching {
            adapter?.bondedDevices?.firstOrNull { it.address.equals(address, ignoreCase = true) }
        }.getOrNull() ?: return

        val ticket = ++generation
        recoveryJob = scope.launch {
            try {
                var firstRound = true
                while (true) {
                    activeRoundProfiles = emptySet()
                    delay(if (firstRound) 3_000L else 15_000L)
                    firstRound = false
                    if (!available() || targetAddress != address) break
                    refresh()
                    currentCoroutineContext().ensureActive()

                    PROFILE_IDS.filter { id ->
                        id in missing && usableProfile(id)?.getConnectionState(car) == BluetoothProfile.STATE_CONNECTED
                    }.forEach { id ->
                        onConnectionChanged(id, car, BluetoothProfile.STATE_CONNECTED, -1)
                    }
                    currentCoroutineContext().ensureActive()

                    val pending = pendingProfiles()
                    if (pending.isEmpty() || car.bondState != BluetoothDevice.BOND_BONDED) break
                    activeRoundProfiles = pending.toSet()
                    for (id in pending) {
                        attempts[id] = attempts.getOrDefault(id, 0) + 1
                    }
                    if (!awaitCarDiscovery(pending)) continue
                    requestProfiles(pending, car)
                    delay(8_000L)
                    if (pendingProfiles().isEmpty()) break
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Bluetooth recovery loop stopped: ${e.javaClass.simpleName}")
            } finally {
                if (ticket == generation) {
                    activeRoundProfiles = emptySet()
                    foundDeferred = null
                    stopDiscovery()
                    recoveryJob = null
                }
            }
        }
    }

    private suspend fun awaitCarDiscovery(pending: List<Int>): Boolean {
        val sighting = CompletableDeferred<Unit>()
        foundDeferred = sighting
        if (adapter?.isDiscovering != true) {
            ownDiscovery = runCatching { adapter?.startDiscovery() == true }.getOrDefault(false)
        }
        Log.i(TAG, "Scanning for bonded car to recover ${pending.joinToString { profileName(it) }}")
        val seen = withTimeoutOrNull(15_000L) {
            sighting.await()
            true
        } == true
        foundDeferred = null
        stopDiscovery()
        repeat(20) {
            if (adapter?.isDiscovering == true) delay(100L)
        }
        return seen
    }

    private fun requestProfiles(pending: List<Int>, car: BluetoothDevice) {
        if (pending.isEmpty() || !available() || !isTarget(car) ||
            car.bondState != BluetoothDevice.BOND_BONDED || adapter?.isDiscovering == true
        ) {
            return
        }
        for (id in pending) {
            if (id !in missing || !profileAllowed(id)) continue
            val proxy = usableProfile(id) ?: continue
            val state = proxy.getConnectionState(car)
            if (state == BluetoothProfile.STATE_CONNECTED || state == BluetoothProfile.STATE_CONNECTING) continue
            val accepted = runCatching { requestConnection(proxy, car) }.getOrDefault(false)
            Log.i(TAG, "Requested ${profileName(id)} reconnect: accepted=$accepted")
        }
    }

    private fun stopDiscovery() {
        if (ownDiscovery) runCatching { adapter?.cancelDiscovery() }
        ownDiscovery = false
    }

    private fun cancelRecovery(clearMissing: Boolean = true) {
        generation++
        recoveryJob?.cancel()
        recoveryJob = null
        activeRoundProfiles = emptySet()
        foundDeferred = null
        if (clearMissing) missing.clear()
        stopDiscovery()
    }

    private fun resetAttempts() {
        stableConnections.values.forEach { it.cancel() }
        stableConnections.clear()
        attempts.clear()
    }

    private fun releaseProfiles() {
        listeners.clear()
        profiles.toMap().forEach { (id, proxy) ->
            runCatching { adapter?.closeProfileProxy(id, proxy) }
        }
        profiles.clear()
        unavailableProfiles.clear()
    }

    private fun disable() {
        cancelRecovery()
        resetAttempts()
        connected.clear()
        releaseProfiles()
        if (registered) runCatching { appContext.unregisterReceiver(receiver) }
        registered = false
    }

    override fun close() {
        if (closed) return
        closed = true
        settingsJob?.cancel()
        settingsJob = null
        disable()
        scope.cancel()
    }

    @Suppress("DEPRECATION")
    private fun extractDevice(intent: Intent): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

    companion object {
        private const val TAG = "OnyxBtReconnect"
        private const val MAX_ATTEMPTS = 3
        private const val STABLE_CONNECTION_MS = 60_000L
        private val PROFILE_IDS = listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET)

        private fun profileName(id: Int): String = when (id) {
            BluetoothProfile.A2DP -> "A2DP"
            BluetoothProfile.HEADSET -> "HFP"
            else -> "profile($id)"
        }

        fun hasBluetoothPermissions(context: Context): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
                    context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
            } else {
                context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            }
    }
}
