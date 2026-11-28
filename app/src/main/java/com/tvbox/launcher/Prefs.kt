package com.tvbox.launcher

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private const val FILE = "tvbox_prefs"

    const val KEY_TV_MODE = "tv_mode_active"
    const val KEY_AUTO_RESTORE = "auto_restore_on_hdmi_unplug"
    const val KEY_BRIGHT_SAVED = "brightness_saved"
    const val KEY_BRIGHT_VALUE = "brightness_value"
    const val KEY_BRIGHT_MODE = "brightness_mode"

    fun of(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun isTvModeActive(context: Context): Boolean = of(context).getBoolean(KEY_TV_MODE, false)

    fun setTvModeActive(context: Context, active: Boolean) {
        of(context).edit().putBoolean(KEY_TV_MODE, active).apply()
    }

    fun isAutoRestore(context: Context): Boolean = of(context).getBoolean(KEY_AUTO_RESTORE, true)
}
