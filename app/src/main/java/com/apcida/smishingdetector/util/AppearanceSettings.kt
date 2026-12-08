package com.apcida.smishingdetector.util

import android.content.Context
import android.content.res.Configuration

object AppearanceSettings {
    private const val KEY = "appearance_mode"
    enum class Mode(val value: String) {
        SYSTEM("system"), LIGHT("light"), DARK("dark")
    }

    fun mode(context: Context): Mode {
        val saved = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY, Mode.SYSTEM.value)
        return Mode.entries.firstOrNull { it.value == saved } ?: Mode.SYSTEM
    }

    fun isLight(context: Context): Boolean = when (mode(context)) {
        Mode.LIGHT -> true
        Mode.DARK -> false
        Mode.SYSTEM -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK !=
            Configuration.UI_MODE_NIGHT_YES
    }

    fun setMode(context: Context, mode: Mode) {
        context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY, mode.value).apply()
    }
}
