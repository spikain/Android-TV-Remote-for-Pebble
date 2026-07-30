package com.spikain.androidtvremoteforpebble

import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/**
 * One-time pairing flow:
 *  1. User enters the TV's local IP address (Settings > Network on the
 *     Google TV device, or check your router's DHCP client list).
 *  2. We open a pairing connection; the TV shows a 6-digit PIN.
 *  3. User types that PIN in here to finish pairing.
 *  4. We open the persistent remote-control connection and save the host.
 */
class PairingActivity : AppCompatActivity() {

    private lateinit var hostInput: EditText
    private lateinit var pinInput: EditText
    private lateinit var statusText: TextView
    private lateinit var startPairingButton: Button
    private lateinit var finishPairingButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_pairing)

        hostInput = findViewById(R.id.hostInput)
        pinInput = findViewById(R.id.pinInput)
        statusText = findViewById(R.id.pairingStatusText)
        startPairingButton = findViewById(R.id.startPairingButton)
        finishPairingButton = findViewById(R.id.finishPairingButton)

        Prefs.getHost(this)?.let { hostInput.setText(it) }

        finishPairingButton.isEnabled = false

        startPairingButton.setOnClickListener { onStartPairing() }
        finishPairingButton.setOnClickListener { onFinishPairing() }
    }

    private fun onStartPairing() {
        val host = hostInput.text.toString().trim()
        if (host.isEmpty()) {
            statusText.text = getString(R.string.enter_tv_ip_first)
            return
        }
        statusText.text = getString(R.string.starting_pairing)
        startPairingButton.isEnabled = false

        lifecycleScope.launch {
            val initOk = TvRemoteBridge.init(this@PairingActivity, host)
            val pairingStarted = initOk && TvRemoteBridge.startPairing()
            if (pairingStarted) {
                Prefs.setHost(this@PairingActivity, host)
                statusText.text = getString(R.string.enter_pin_shown_on_tv)
                finishPairingButton.isEnabled = true
            } else {
                statusText.text = getString(R.string.could_not_reach_tv)
                startPairingButton.isEnabled = true
            }
        }
    }

    private fun onFinishPairing() {
        val pin = pinInput.text.toString().trim()
        if (pin.isEmpty()) {
            statusText.text = getString(R.string.enter_pin_first)
            return
        }
        statusText.text = getString(R.string.finishing_pairing)
        finishPairingButton.isEnabled = false

        lifecycleScope.launch {
            val paired = TvRemoteBridge.finishPairing(pin)
            if (paired) {
                Prefs.setPaired(this@PairingActivity, true)
                // Start the background connection service immediately
                // rather than waiting for the user to happen to reopen
                // MainActivity later - it calls ensureConnected() itself,
                // so there's no need to also call TvRemoteBridge.connect()
                // here (that would just mean connecting twice in a row).
                TvConnectionService.start(this@PairingActivity)
                statusText.text = getString(R.string.paired_successfully)
                finish()
            } else {
                statusText.text = getString(R.string.pairing_failed_wrong_pin)
                finishPairingButton.isEnabled = true
            }
        }
    }
}
