package com.spikain.androidtvremoteforpebble

import android.util.Log
import io.rebble.pebblekit2.client.BasePebbleListenerService
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import io.rebble.pebblekit2.common.model.ReceiveResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import java.util.UUID

/**
 * Receives AppMessages from the watchapp (see pebble-watchapp/) via
 * PebbleKitAndroid2's bound-service mechanism and forwards them to the TV
 * over the (already-paired) androidtvremote2 connection.
 */
class PebbleListenerService : BasePebbleListenerService() {

    // Must match the "uuid" field in pebble-watchapp/package.json. This is
    // whatever UUID your CloudPebble/pebble-tool project actually generated
    // - check the log line showing "AppMessagePush(uuid=...)" if you ever
    // regenerate the watchapp project and get a new one.
    private val watchAppUuid: UUID = UUID.fromString("5f01d08b-858f-463a-9baf-65d66339d791")

    // Default key-numbers pebble-tool assigns to package.json's
    // "messageKeys": ["Command", "Direction"] array, in order (10000,
    // 10001, ...). Verify both against
    // pebble-watchapp/build/message_keys.auto.h after `pebble build` -
    // if Direction's messages seem to always default to "SHORT" even on
    // a real hold, this number is the first thing to double-check.
    private val keyCommand: UInt = 10000u
    private val keyDirection: UInt = 10001u

    // Appended at the END of package.json's "messageKeys" array (after
    // RequestWeather), specifically so Command/Direction above keep their
    // existing numbers - pebble-tool assigns these sequentially in array
    // order, so inserting anywhere else would silently renumber
    // everything after it. Only LaunchApp matters here; the Shortcut*
    // fields (10015-10022) are Clay settings consumed entirely on the
    // watch side (main.c) and never sent to this app.
    private val keyLaunchApp: UInt = 10014u

    override suspend fun onMessageReceived(
        watchappUUID: UUID,
        data: PebbleDictionary,
        watch: WatchIdentifier
    ): ReceiveResult {
        // Unconditional entry log - if this line never shows up in Logcat,
        // the message never reached our service at all (a companion-app /
        // binding problem upstream of us), as opposed to reaching us and
        // being dropped for some other reason.
        Log.d(TAG, "onMessageReceived: uuid=$watchappUUID watch=$watch data=$data")

        if (watchappUUID != watchAppUuid) {
            Log.w(TAG, "onMessageReceived: UUID mismatch, expected=$watchAppUuid got=$watchappUUID")
            return ReceiveResult.Nack
        }

        // App-shortcuts screen sends a distinct string key instead of
        // Command/Direction when a quadrant is tapped (see
        // send_launch_app() in main.c) - check for it first so a launch
        // request never falls through to the "no Command key" Nack path
        // below. Strings arrive as PebbleDictionaryItem.Text, not UInt32/
        // Int32 - see BasePebbleListenerService's model classes.
        val launchPackage = when (val item = data[keyLaunchApp]) {
            is PebbleDictionaryItem.Text -> item.value
            else -> null
        }
        if (launchPackage != null) {
            Prefs.getHost(applicationContext)?.let { host ->
                TvConnectionService.start(applicationContext)
                TvRemoteBridge.ensureConnected(applicationContext, host)
            }
            Log.d(TAG, "onMessageReceived: launchApp package=$launchPackage")
            val sent = TvRemoteBridge.launchApp(launchPackage)
            Log.d(TAG, "onMessageReceived: TvRemoteBridge.launchApp($launchPackage) returned $sent")
            return if (sent) ReceiveResult.Ack else ReceiveResult.Nack
        }

        // Numbers always arrive as UInt32/Int32 regardless of the width
        // they were sent as from the watch - see BasePebbleListenerService's
        // own doc comment. We send a uint8 from the C side, so match UInt32
        // here, not UInt8.
        val command = when (val item = data[keyCommand]) {
            is PebbleDictionaryItem.UInt32 -> item.value.toInt()
            is PebbleDictionaryItem.Int32 -> item.value
            else -> {
                Log.w(TAG, "Unexpected dictionary item for Command key: $item")
                null
            }
        }

        if (command == null) {
            return ReceiveResult.Nack
        }

        val keyCode = CommandMap.keyCodeFor(command)
        if (keyCode == null) {
            Log.w(TAG, "Unknown command code: $command")
            return ReceiveResult.Nack
        }

        // Direction is optional/best-effort - if it's missing or an
        // unrecognized value, DirectionMap falls back to "SHORT" rather
        // than dropping the whole command.
        val directionValue = when (val item = data[keyDirection]) {
            is PebbleDictionaryItem.UInt32 -> item.value.toInt()
            is PebbleDictionaryItem.Int32 -> item.value
            else -> null
        }
        val direction = DirectionMap.directionFor(directionValue)

        // Self-healing: make sure the background connection service is
        // running (harmless/no-op if it already is), and confirm we're
        // actually connected before sending. Covers the case where this
        // whole process (including the foreground service) got killed and
        // just restarted purely to deliver this one watch message - a
        // scenario the foreground service alone can't fully rule out, just
        // make much less likely.
        Prefs.getHost(applicationContext)?.let { host ->
            TvConnectionService.start(applicationContext)
            TvRemoteBridge.ensureConnected(applicationContext, host)
        }

        Log.d(TAG, "onMessageReceived: command=$command -> keyCode=$keyCode, direction=$direction, sending to TV")
        val sent = TvRemoteBridge.sendKey(keyCode, direction)
        Log.d(TAG, "onMessageReceived: TvRemoteBridge.sendKey($keyCode, $direction) returned $sent")
        return if (sent) ReceiveResult.Ack else ReceiveResult.Nack
    }

    companion object {
        private const val TAG = "AndroidTvRemoteForPebble"
    }
}
