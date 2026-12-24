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
            onState = { state ->
                runOnUiThread { binding.tvLampState.text = labelFor(state) }
            },
            onNeedPick = {
                runOnUiThread {
                    if (!lampClient.hasRememberedLamp()) {
                        binding.tvLampState.text = getString(R.string.lamp_debug_need_pick)
                    }
                }
            },
            allowPick = false,
            onStatus = { status ->
                runOnUiThread { binding.tvLampStatusDetail.text = statusText(status) }
            },
        )

        binding.btnBack.setOnClickListener { finish() }
        bindCommand(binding.btnOn, LampProtocol.Command.ON)
        bindCommand(binding.btnOff, LampProtocol.Command.OFF)
        bindCommand(binding.btnLeft, LampProtocol.Command.LEFT)
        bindCommand(binding.btnRight, LampProtocol.Command.RIGHT)
        bindCommand(binding.btnHazard, LampProtocol.Command.HAZARD)
        bindCommand(binding.btnStop, LampProtocol.Command.STOP)
        bindCommand(binding.btnLight1, LampProtocol.Command.LIGHT1)
        bindCommand(binding.btnLight0, LampProtocol.Command.LIGHT0)
        bindCommand(binding.btnRed1, LampProtocol.Command.RED1)
        bindCommand(binding.btnRed2, LampProtocol.Command.RED2)
        bindCommand(binding.btnRed0, LampProtocol.Command.RED0)

        if (!LampBleClient.hasBlePermissions(this)) {
            binding.tvLampState.text = getString(R.string.lamp_need_permission)
        } else if (!lampClient.hasRememberedLamp()) {
            binding.tvLampState.text = getString(R.string.lamp_debug_need_pick)
        } else {
            lampClient.start()
        }
    }

    private fun bindCommand(
        button: android.view.View,
        command: LampProtocol.Command,
    ) {
        button.setOnClickListener {
            val sent = lampClient.send(command)
            val hex = LampProtocol.toHex(command.bytes())
            binding.tvLastHex.text = if (sent) {
                getString(R.string.lamp_debug_hex_fmt, command.label, hex)
            } else {
                getString(R.string.lamp_debug_not_ready)
            }
        }
    }

    private fun statusText(status: LampProtocol.Status?): String {
        if (status == null) return getString(R.string.lamp_debug_status_idle)
        val head = if (status.head) "开启" else "关闭"
        return "主灯 $head · 尾灯 ${status.redLabel()} · 转向 ${status.turnLabel()}"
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
