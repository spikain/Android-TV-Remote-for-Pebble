package com.spikain.androidtvremoteforpebble

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Starts TvConnectionService right after the phone finishes booting, so
 * the watch remote works again without you needing to open the app first
 * (a plain reboot would otherwise leave everything dormant until then).
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) {
            return
        }
        if (Prefs.getHost(context) == null || !Prefs.isPaired(context)) {
            Log.d(TAG, "onReceive: not paired yet, not starting the service")
            return
        }
        Log.d(TAG, "onReceive: boot completed, starting TvConnectionService")
        TvConnectionService.start(context)
    }

    companion object {
        private const val TAG = "AndroidTvRemoteForPebble"
    }
}
