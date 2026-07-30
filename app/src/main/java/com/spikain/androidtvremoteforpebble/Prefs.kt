package com.spikain.androidtvremoteforpebble

import android.content.Context

/** Tiny SharedPreferences wrapper - just the TV's IP and whether we've paired. */
object Prefs {
    private const val FILE = "pebble_tv_remote_prefs"
    private const val KEY_HOST = "tv_host"
    private const val KEY_PAIRED = "paired"

    private fun prefs(context: Context) =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun getHost(context: Context): String? = prefs(context).getString(KEY_HOST, null)

    fun setHost(context: Context, host: String) {
        prefs(context).edit().putString(KEY_HOST, host).apply()
    }

    fun isPaired(context: Context): Boolean = prefs(context).getBoolean(KEY_PAIRED, false)

    fun setPaired(context: Context, paired: Boolean) {
        prefs(context).edit().putBoolean(KEY_PAIRED, paired).apply()
    }
}
