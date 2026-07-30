package com.spikain.androidtvremoteforpebble

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var keyboardInput: EditText
    private lateinit var keyboardButtonRow: View
    private lateinit var sendTextButton: Button
    private lateinit var voiceInputButton: Button

    // Registered as a field (not inside onCreate's body after other setup)
    // per ActivityResultLauncher's own requirement - it must be registered
    // unconditionally before the activity reaches STARTED, or it throws.
    //
    // This launches Android's own built-in speech-to-text UI (the same
    // "Speak now" flow any normal app's mic button uses) and hands back
    // whatever it transcribed. Deliberately NOT the watch's own
    // dictation_session_create() API - this runs entirely phone-side via
    // Android's system recognizer (on-device or Google-handled depending
    // on the phone), so it doesn't touch Pebble/Rebble's paid ASR at all.
    private val voiceInputLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val spoken = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
        if (spoken.isNullOrEmpty()) {
            Toast.makeText(this, R.string.voice_input_failed, Toast.LENGTH_SHORT).show()
        } else {
            // Land it in the text field rather than sending immediately -
            // same reasoning as typed text: a quick look (and a chance to
            // fix a misheard word) before it actually goes to the TV.
            keyboardInput.setText(spoken)
            keyboardInput.setSelection(spoken.length)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        val pairButton = findViewById<Button>(R.id.pairButton)
        keyboardInput = findViewById(R.id.keyboardInput)
        keyboardButtonRow = findViewById(R.id.keyboardButtonRow)
        sendTextButton = findViewById(R.id.sendTextButton)
        voiceInputButton = findViewById(R.id.voiceInputButton)

        pairButton.setOnClickListener {
            startActivity(Intent(this, PairingActivity::class.java))
        }
        sendTextButton.setOnClickListener { onSendText() }
        voiceInputButton.setOnClickListener { onVoiceInput() }

        requestNotificationPermissionIfNeeded()
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        val host = Prefs.getHost(this)
        val paired = Prefs.isPaired(this)
        statusText.text = when {
            host == null -> getString(R.string.status_not_configured)
            !paired -> getString(R.string.status_not_paired, host)
            else -> getString(R.string.status_paired, host)
        }

        // The keyboard row only makes sense once there's an actual TV to
        // send text to - hidden the rest of the time rather than shown
        // disabled, so a not-yet-paired user isn't looking at a dead
        // control on first launch.
        val keyboardVisibility = if (host != null && paired) View.VISIBLE else View.GONE
        keyboardInput.visibility = keyboardVisibility
        keyboardButtonRow.visibility = keyboardVisibility

        // Make sure the background connection service is running whenever
        // this screen is shown - it's the one thing actually responsible
        // for calling TvRemoteBridge.ensureConnected() now (see
        // TvConnectionService for why: it also has to happen after a
        // reboot or a killed-process restart, not just when this activity
        // happens to be visible).
        if (host != null && paired) {
            TvConnectionService.start(this)
        }
    }

    private fun onSendText() {
        val text = keyboardInput.text.toString()
        if (text.isEmpty()) {
            Toast.makeText(this, R.string.enter_text_first, Toast.LENGTH_SHORT).show()
            return
        }
        val host = Prefs.getHost(this) ?: return

        sendTextButton.isEnabled = false
        lifecycleScope.launch {
            // Same self-healing connect-before-send pattern
            // PebbleListenerService uses for key commands - covers the
            // case where the background service died and hasn't
            // reconnected yet.
            TvRemoteBridge.ensureConnected(this@MainActivity, host)
            val sent = TvRemoteBridge.sendText(text)
            sendTextButton.isEnabled = true
            if (sent) {
                keyboardInput.setText("")
                Toast.makeText(this@MainActivity, R.string.text_sent_to_tv, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this@MainActivity, R.string.could_not_send_text, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun onVoiceInput() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.voice_input_prompt))
        }
        // Not every phone has a speech-recognition app installed (rare,
        // but happens on some stripped-down/no-Google-app builds) -
        // resolveActivity() lets us fail with a clear message instead of
        // a crash from launching an intent nothing can handle.
        if (intent.resolveActivity(packageManager) == null) {
            Toast.makeText(this, R.string.voice_input_not_available, Toast.LENGTH_SHORT).show()
            return
        }
        voiceInputLauncher.launch(intent)
    }

    private fun requestNotificationPermissionIfNeeded() {
        // Android 13+ requires runtime permission to show the connection
        // service's persistent notification. The service still runs fine
        // without it - the notification (and therefore the little bit of
        // extra "don't kill me" priority it buys us) just won't show.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_NOTIFICATION_PERMISSION
            )
        }
    }

    companion object {
        private const val REQUEST_NOTIFICATION_PERMISSION = 1
    }
}
