package com.spikain.androidtvremoteforpebble

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps the androidtvremote2 connection alive in the background, so watch
 * taps work without you having to open the app first.
 *
 * Without this, the only place that called TvRemoteBridge.init()+connect()
 * was MainActivity.onResume() - meaning if Android killed the app process
 * while you were out of the house (which it still can, even with battery
 * optimization off - that setting only affects Doze/App Standby
 * throttling, not the system's normal "reclaim memory from background
 * apps" behavior) and a watch message arrived before you next opened the
 * app, PebbleListenerService would wake up in a fresh process where
 * TvRemoteBridge was never initialized, and the tap would silently go
 * nowhere.
 *
 * Running as a foreground service (with a visible, permanent notification)
 * makes the process much less likely to be killed in the first place, and
 * re-runs ensureConnected() every time WiFi reconnects (e.g. after coming
 * back home) as well as once on its own startup.
 */
class TvConnectionService : Service() {

    private val scope = CoroutineScope(Dispatchers.IO + Job())
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        super.onCreate()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        )
        connectIfConfigured()
        registerNetworkCallback()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        connectIfConfigured()
        // START_STICKY: if Android kills this process anyway, ask it to
        // recreate the service (with a null intent) once resources free up,
        // rather than leaving it dead until the user opens the app again.
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        networkCallback?.let { callback ->
            (getSystemService(ConnectivityManager::class.java))?.unregisterNetworkCallback(callback)
        }
        networkCallback = null
        scope.cancel()
        super.onDestroy()
    }

    private fun connectIfConfigured() {
        val host = Prefs.getHost(this)
        if (host == null || !Prefs.isPaired(this)) {
            Log.d(TAG, "connectIfConfigured: not paired yet, nothing to do")
            return
        }
        scope.launch {
            val ok = TvRemoteBridge.ensureConnected(applicationContext, host)
            Log.d(TAG, "connectIfConfigured: ensureConnected($host) -> $ok")
        }
    }

    private fun registerNetworkCallback() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                Log.d(TAG, "WiFi became available - re-checking TV connection")
                connectIfConfigured()
            }
        }
        cm.registerNetworkCallback(request, callback)
        networkCallback = callback
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        manager?.createNotificationChannel(channel)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        private const val TAG = "AndroidTvRemoteForPebble"
        private const val CHANNEL_ID = "tv_remote_connection"
        private const val NOTIFICATION_ID = 1001

        /** Safe to call repeatedly (e.g. every MainActivity.onResume(),
         *  right after pairing, or on every boot) - starting an
         *  already-running service just re-delivers onStartCommand(). */
        fun start(context: Context) {
            val intent = Intent(context, TvConnectionService::class.java)
            context.startForegroundService(intent)
        }
    }
}
