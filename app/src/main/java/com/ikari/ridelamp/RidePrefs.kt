package com.ikari.ridelamp

import android.content.Context

class RidePrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var gloveMode: Boolean
        get() = prefs.getBoolean(KEY_GLOVE, false)
        set(value) = prefs.edit().putBoolean(KEY_GLOVE, value).apply()

    var forceLandscape: Boolean
        get() = prefs.getBoolean(KEY_LANDSCAPE, false)
        set(value) = prefs.edit().putBoolean(KEY_LANDSCAPE, value).apply()

    var keepScreenOn: Boolean
        get() = prefs.getBoolean(KEY_SCREEN_ON, true)
        set(value) = prefs.edit().putBoolean(KEY_SCREEN_ON, value).apply()

    var lampAddress: String?
        get() = prefs.getString(KEY_LAMP_ADDRESS, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit().putString(KEY_LAMP_ADDRESS, value).apply()

    var lampName: String?
        get() = prefs.getString(KEY_LAMP_NAME, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit().putString(KEY_LAMP_NAME, value).apply()

    fun rememberLamp(address: String, name: String) {
        prefs.edit()
            .putString(KEY_LAMP_ADDRESS, address)
            .putString(KEY_LAMP_NAME, name)
            .apply()
    }

    companion object {
        private const val PREFS = "ride_prefs"
        private const val KEY_GLOVE = "glove_mode"
        private const val KEY_LANDSCAPE = "force_landscape"
        private const val KEY_SCREEN_ON = "keep_screen_on"
        private const val KEY_LAMP_ADDRESS = "lamp_address"
        private const val KEY_LAMP_NAME = "lamp_name"
    }
}
