package com.spikain.androidtvremoteforpebble

import android.content.Context
import android.util.Log
import com.chaquo.python.Python
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Thin Kotlin wrapper around src/main/python/remote_bridge.py, which wraps
 * the androidtvremote2 library. We delegate the actual Android TV Remote v2
 * protocol (TLS pairing handshake + key-event wire format) to that real,
 * maintained implementation rather than a hand-rolled Kotlin port of the
 * pairing crypto - see remote_bridge.py for the reasoning.
 *
 * Everything here does blocking network/socket work, so it's dispatched
 * onto Dispatchers.IO. Never call the underlying Python module from the
 * main thread directly.
 *
 * Every function logs under the "AndroidTvRemoteForPebble" tag on both the success
 * and failure path, so "no log line at all" always means "this function
 * was never called" rather than "it failed silently."
 */
object TvRemoteBridge {

    private const val TAG = "AndroidTvRemoteForPebble"

    // Host we last successfully init()+connect()'d for, so ensureConnected()
    // below can skip redundant work instead of tearing down and recreating
    // the live connection every time it's called (which is what happened
    // before - MainActivity.onResume() used to call init()+connect()
    // unconditionally on every resume, discarding a perfectly good
    // connection and its reconnect-loop task each time).
    @Volatile
    private var connectedHost: String? = null

    private fun module() = Python.getInstance().getModule("remote_bridge")

    private fun certDir(context: Context): String =
        File(context.filesDir, "tv_remote_certs").absolutePath

    /**
     * Idempotent: does init()+connect() only if we're not already set up
     * for this host. Safe to call from anywhere, anytime - the foreground
     * connection service calls this on startup and whenever WiFi comes
     * back, and PebbleListenerService calls it defensively before every
     * send in case the process was restarted without the service running.
     */
    suspend fun ensureConnected(context: Context, host: String): Boolean {
        if (connectedHost == host) {
            Log.d(TAG, "ensureConnected: already connected to $host, skipping")
            return true
        }
        val initOk = init(context, host)
        if (!initOk) {
            return false
        }
        val connectOk = connect()
        connectedHost = if (connectOk) host else null
        return connectOk
    }

    /** Call if a send fails, so the next ensureConnected() actually retries
     *  instead of assuming the (possibly now-dead) connection is fine. */
    fun forgetConnection() {
        connectedHost = null
    }

    /** Must be called (once per process) before any of the functions below. */
    suspend fun init(context: Context, host: String): Boolean = withContext(Dispatchers.IO) {
        Log.d(TAG, "TvRemoteBridge.init() called, host=$host")
        runCatching {
            module().callAttr("init", certDir(context), host).toBoolean()
        }.onSuccess {
            Log.d(TAG, "TvRemoteBridge.init() succeeded, result=$it")
        }.onFailure {
            Log.e(TAG, "TvRemoteBridge.init() threw", it)
        }.getOrDefault(false)
    }

    /** Tells the TV to display a pairing PIN on screen. */
    suspend fun startPairing(): Boolean = withContext(Dispatchers.IO) {
        Log.d(TAG, "TvRemoteBridge.startPairing() called")
        runCatching {
            module().callAttr("start_pairing").toBoolean()
        }.onSuccess {
            Log.d(TAG, "TvRemoteBridge.startPairing() succeeded, result=$it")
        }.onFailure {
            Log.e(TAG, "TvRemoteBridge.startPairing() threw", it)
        }.getOrDefault(false)
    }

    /** Completes pairing using the PIN the user read off the TV screen. */
    suspend fun finishPairing(pin: String): Boolean = withContext(Dispatchers.IO) {
        Log.d(TAG, "TvRemoteBridge.finishPairing() called")
        runCatching {
            module().callAttr("finish_pairing", pin).toBoolean()
        }.onSuccess {
            Log.d(TAG, "TvRemoteBridge.finishPairing() succeeded, result=$it")
        }.onFailure {
            Log.e(TAG, "TvRemoteBridge.finishPairing() threw", it)
        }.getOrDefault(false)
    }

    /** Opens (and keeps alive) the persistent remote-control connection. */
    suspend fun connect(): Boolean = withContext(Dispatchers.IO) {
        Log.d(TAG, "TvRemoteBridge.connect() called")
        runCatching {
            module().callAttr("connect").toBoolean()
        }.onSuccess {
            Log.d(TAG, "TvRemoteBridge.connect() succeeded, result=$it")
        }.onFailure {
            Log.e(TAG, "TvRemoteBridge.connect() threw", it)
        }.getOrDefault(false)
    }

    /** Sends a single key event, e.g. sendKey("KEYCODE_DPAD_UP"). */
    suspend fun sendKey(keyCode: String, direction: String = "SHORT"): Boolean =
        withContext(Dispatchers.IO) {
            Log.d(TAG, "TvRemoteBridge.sendKey() called, keyCode=$keyCode direction=$direction")
            runCatching {
                module().callAttr("send_key", keyCode, direction).toBoolean()
            }.onSuccess {
                Log.d(TAG, "TvRemoteBridge.sendKey() succeeded, result=$it")
                if (it != true) {
                    // send_key() returning false means _remote was null,
                    // i.e. we're not really connected - let the next
                    // ensureConnected() call retry instead of skipping.
                    forgetConnection()
                }
            }.onFailure {
                Log.e(TAG, "TvRemoteBridge.sendKey() threw", it)
                forgetConnection()
            }.getOrDefault(false)
        }

    /** Sends a full text string to whatever field is focused on the TV
     *  right now (e.g. a search box), via the TV's IME-injection protocol
     *  instead of simulating per-character D-pad presses. See
     *  remote_bridge.py's send_text() for the underlying call. */
    suspend fun sendText(text: String): Boolean =
        withContext(Dispatchers.IO) {
            Log.d(TAG, "TvRemoteBridge.sendText() called, length=${text.length}")
            runCatching {
                module().callAttr("send_text", text).toBoolean()
            }.onSuccess {
                Log.d(TAG, "TvRemoteBridge.sendText() succeeded, result=$it")
                if (it != true) {
                    forgetConnection()
                }
            }.onFailure {
                Log.e(TAG, "TvRemoteBridge.sendText() threw", it)
                forgetConnection()
            }.getOrDefault(false)
        }

    /** Launches an app on the TV by Android package name, e.g.
     *  "com.google.android.youtube.tv" - the app-shortcuts feature's only
     *  entry point into the TV connection. See remote_bridge.py's
     *  send_launch_app() for the underlying call. */
    suspend fun launchApp(packageName: String): Boolean =
        withContext(Dispatchers.IO) {
            Log.d(TAG, "TvRemoteBridge.launchApp() called, packageName=$packageName")
            runCatching {
                module().callAttr("send_launch_app", packageName).toBoolean()
            }.onSuccess {
                Log.d(TAG, "TvRemoteBridge.launchApp() succeeded, result=$it")
                if (it != true) {
                    forgetConnection()
                }
            }.onFailure {
                Log.e(TAG, "TvRemoteBridge.launchApp() threw", it)
                forgetConnection()
            }.getOrDefault(false)
        }
}
