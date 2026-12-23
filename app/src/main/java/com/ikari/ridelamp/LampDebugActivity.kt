package com.ikari.ridelamp

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.ikari.ridelamp.databinding.ActivityLampDebugBinding

class LampDebugActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLampDebugBinding
    private lateinit var lampClient: LampBleClient

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityLampDebugBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemInsets()

        val prefs = RidePrefs(this)
        lampClient = LampBleClient(
            this,
            prefs,
            onState = { state -> runOnUiThread { binding.tvLampState.text = labelFor(state) } },
            onNeedPick = {
                runOnUiThread {
                    if (!lampClient.hasRememberedLamp()) {
                        binding.tvLampState.text = getString(R.string.lamp_debug_need_pick)
                    }
                }
            },
            allowPick = false,
        )

        binding.btnBack.setOnClickListener { finish() }
        binding.btnLeft.setOnClickListener { sendGuidance(amapIcon = 2, meters = 100, label = "左转") }
        binding.btnRight.setOnClickListener { sendGuidance(amapIcon = 3, meters = 100, label = "右转") }
        binding.btnStraight.setOnClickListener { sendGuidance(amapIcon = 9, meters = 100, label = "直行") }
        binding.btnArrive.setOnClickListener {
            val bytes = LampProtocol.arrivedPacket()
            lampClient.write(bytes)
            binding.tvLastHex.text = getString(R.string.lamp_debug_hex_fmt, "到达", LampProtocol.toHex(bytes))
        }

        if (!LampBleClient.hasBlePermissions(this)) {
            binding.tvLampState.text = getString(R.string.lamp_need_permission)
        } else if (!lampClient.hasRememberedLamp()) {
            binding.tvLampState.text = getString(R.string.lamp_debug_need_pick)
        } else {
            lampClient.start()
        }
    }

    private fun applySystemInsets() {
        val base = resources.getDimensionPixelSize(R.dimen.screen_padding)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            view.updatePadding(
                left = base,
                top = bars.top + base / 2,
                right = base,
                bottom = bars.bottom + base / 2
            )
            insets
        }
    }

    private fun sendGuidance(amapIcon: Int, meters: Int, label: String) {
        val bytes = LampProtocol.guidance(amapIcon, meters)
        lampClient.write(bytes)
        binding.tvLastHex.text = getString(R.string.lamp_debug_hex_fmt, label, LampProtocol.toHex(bytes))
    }

    private fun labelFor(state: LampState): String {
        return when (state) {
            LampState.NeedPermission -> getString(R.string.lamp_need_permission)
            LampState.BluetoothOff -> getString(R.string.lamp_bluetooth_off)
            LampState.Scanning -> getString(R.string.lamp_scanning)
            LampState.Connecting -> getString(R.string.lamp_connecting)
            LampState.Connected -> getString(R.string.lamp_connected)
            LampState.Reconnecting -> getString(R.string.lamp_reconnecting)
            LampState.Disconnected -> getString(R.string.lamp_disconnected)
            LampState.ConnectFailed -> getString(R.string.lamp_connect_failed)
        }
    }

    override fun finish() {
        super.finish()
        UiMotion.closeBack(this)
    }

    override fun onDestroy() {
        lampClient.stop()
        super.onDestroy()
    }
}
