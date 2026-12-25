package com.onyxdrive.proxy

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Quiet foreground service watching Android Auto's live projection state via
 * `content://androidx.car.app.connection` and `CAR_CONNECTION_UPDATED`.
 *
 * Edge-triggers [ScreenDimmer] when projection starts/stops and wakes the dimmed phone screen
 * on [Intent.ACTION_USER_PRESENT] / [Intent.ACTION_SCREEN_ON].
 *
 * Ported & modernized from `refs/MyCar/CarConnectionWatcher.kt`.
 */
class CarConnectionWatcher : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var preferencesRepository: ProxyPreferencesRepository

    private var connectionReceiver: BroadcastReceiver? = null
    private var unlockReceiver: BroadcastReceiver? = null
    private var wasConnected: Boolean = false
    private var dimEnabled: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        preferencesRepository = ProxyPreferencesRepository(this)
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        scope.launch {
            preferencesRepository.settingsFlow.collect { settings ->
                dimEnabled = settings.dimPhoneScreen
                ScreenDimmer.onSettingChanged(this@CarConnectionWatcher, dimEnabled)
            }
        }

        connectionReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                queryConnection()
            }
        }
        ContextCompat.registerReceiver(
            this,
            connectionReceiver,
            IntentFilter(ACTION_CAR_CONNECTION_UPDATED),
            ContextCompat.RECEIVER_EXPORTED
        )

        unlockReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                ScreenDimmer.onUserTouch(this@CarConnectionWatcher)
                if (readyForInteraction(this@CarConnectionWatcher)) {
                    queryConnection()
                }
            }
        }
        ContextCompat.registerReceiver(
            this,
            unlockReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_ON)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        ScreenDimmer.restoreIfIdle(this)
        queryConnection()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        connectionReceiver?.let { runCatching { unregisterReceiver(it) } }
        connectionReceiver = null
        unlockReceiver?.let { runCatching { unregisterReceiver(it) } }
        unlockReceiver = null
        scope.cancel()
        _isProjectingFlow.value = false
        ScreenDimmer.onDisconnected(this)
        super.onDestroy()
    }

    private fun queryConnection() {
        val connected = isProjecting(this)
        _isProjectingFlow.value = connected
        val previous = wasConnected
        wasConnected = connected
        when {
            connected && !previous -> {
                Log.i(TAG, "Android Auto projection started")
                ScreenDimmer.onConnected(this, enabled = dimEnabled)
            }

            !connected && previous -> {
                Log.i(TAG, "Android Auto projection ended")
                ScreenDimmer.onDisconnected(this)
            }
        }
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager?.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.onyx_watcher_channel_name),
                NotificationManager.IMPORTANCE_MIN
            )
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_onyx_proxy_notification)
            .setContentTitle(getString(R.string.onyx_watcher_notification_title))
            .setContentText(getString(R.string.onyx_watcher_notification_text))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }

    companion object {
        private const val TAG = "OnyxCarConnWatcher"
        private const val CHANNEL_ID = "onyx_car_connection"
        private const val NOTIFICATION_ID = 4202

        const val ACTION_CAR_CONNECTION_UPDATED =
            "androidx.car.app.connection.action.CAR_CONNECTION_UPDATED"
        private const val COLUMN_STATE = "CarConnectionState"
        const val CONNECTION_NOT_CONNECTED = 0
        const val CONNECTION_NATIVE = 1
        const val CONNECTION_PROJECTION = 2

        private val CONNECTION_URI: Uri =
            Uri.Builder().scheme("content").authority("androidx.car.app.connection").build()

        private val _isProjectingFlow = MutableStateFlow(false)
        val isProjectingFlow: StateFlow<Boolean> = _isProjectingFlow.asStateFlow()

        fun connectionState(context: Context): Int = runCatching {
            context.contentResolver
                .query(CONNECTION_URI, arrayOf(COLUMN_STATE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getInt(0) else CONNECTION_NOT_CONNECTED
                }
        }.getOrNull() ?: CONNECTION_NOT_CONNECTED

        fun isProjecting(context: Context): Boolean =
            connectionState(context) == CONNECTION_PROJECTION

        fun readyForInteraction(context: Context): Boolean {
            val power = context.getSystemService(PowerManager::class.java)
            val keyguard = context.getSystemService(KeyguardManager::class.java)
            val interactive = power?.isInteractive ?: true
            val locked = keyguard?.isKeyguardLocked ?: false
            return interactive && !locked
        }

        fun start(context: Context) {
            val appCtx = context.applicationContext
            ContextCompat.startForegroundService(appCtx, Intent(appCtx, CarConnectionWatcher::class.java))
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            appCtx.stopService(Intent(appCtx, CarConnectionWatcher::class.java))
        }
    }
}
