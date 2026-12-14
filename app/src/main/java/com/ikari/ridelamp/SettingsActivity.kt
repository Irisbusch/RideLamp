package com.ikari.ridelamp

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.ikari.ridelamp.databinding.ActivitySettingsBinding

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var prefs: RidePrefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemInsets()
        prefs = RidePrefs(this)

        binding.switchGlove.isChecked = prefs.gloveMode
        binding.switchLandscape.isChecked = prefs.forceLandscape
        binding.switchScreenOn.isChecked = prefs.keepScreenOn

        binding.btnBack.setOnClickListener { finish() }
        binding.btnLampDebug.setOnClickListener {
            startActivity(Intent(this, LampDebugActivity::class.java))
            UiMotion.openForward(this)
        }
        binding.switchGlove.setOnCheckedChangeListener { _, checked ->
            prefs.gloveMode = checked
        }
        binding.switchLandscape.setOnCheckedChangeListener { _, checked ->
            prefs.forceLandscape = checked
        }
        binding.switchScreenOn.setOnCheckedChangeListener { _, checked ->
            prefs.keepScreenOn = checked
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

    override fun finish() {
        super.finish()
        UiMotion.closeBack(this)
    }
}
