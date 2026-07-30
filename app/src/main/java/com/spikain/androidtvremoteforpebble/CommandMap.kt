package com.spikain.androidtvremoteforpebble

/**
 * Command codes sent by the watchapp over AppMessage - see
 * pebble-watchapp/src/c/main.c (the RemoteCommand enum) and its
 * "messageKeys": ["Command"] entry in package.json. Keep this in sync with
 * that file if you ever change the command set on the watch side.
 */
object CommandMap {
    private val KEY_CODES = mapOf(
        1 to "KEYCODE_DPAD_UP",
        2 to "KEYCODE_DPAD_DOWN",
        3 to "KEYCODE_DPAD_LEFT",
        4 to "KEYCODE_DPAD_RIGHT",
        5 to "KEYCODE_DPAD_CENTER",
        6 to "KEYCODE_BACK",
        7 to "KEYCODE_MEDIA_PLAY_PAUSE",
        8 to "KEYCODE_VOLUME_UP",
        9 to "KEYCODE_VOLUME_DOWN",
        10 to "KEYCODE_HOME",
        // The Android TV Remote protocol has two distinct mute codes:
        // KEYCODE_MUTE mutes the microphone, KEYCODE_VOLUME_MUTE mutes the
        // speaker. We want the latter for a physical "mute" button.
        11 to "KEYCODE_VOLUME_MUTE",
        12 to "KEYCODE_POWER",
    )

    fun keyCodeFor(command: Int): String? = KEY_CODES[command]
}

/**
 * Direction codes sent alongside Command in the watchapp's "Direction"
 * AppMessage key - see the RemoteDirection enum in main.c. These map
 * directly to the "direction" strings androidtvremote2's
 * send_key_command() expects (see TvRemoteBridge.kt / remote_bridge.py):
 * a real key-down/key-up pair for holds, or a plain instantaneous tap.
 */
object DirectionMap {
    private val DIRECTIONS = mapOf(
        0 to "SHORT",
        1 to "START_LONG",
        2 to "END_LONG",
    )

    /** Defaults to "SHORT" for anything unrecognized, so a missing or odd
     *  Direction value never blocks the Command from being sent. */
    fun directionFor(value: Int?): String = DIRECTIONS[value] ?: "SHORT"
}
