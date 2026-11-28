package com.tvbox.launcher

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * Brilho mínimo / economia AMOLED: zera Settings.System.SCREEN_BRIGHTNESS no painel do
 * celular. O sinal HDMI enviado à TV não depende do brilho do painel interno.
 */
object BrightnessController {

    fun canWrite(context: Context): Boolean = Settings.System.canWrite(context)

    fun permissionIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
            .setData(Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun setMinimum(context: Context): Pair<Boolean, String> {
        if (!canWrite(context)) {
            return false to "Permissão \"Modificar configurações do sistema\" não concedida no celular"
        }
        val cr = context.contentResolver
        val prefs = Prefs.of(context)
        if (!prefs.getBoolean(Prefs.KEY_BRIGHT_SAVED, false)) {
            val current = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128)
            val mode = Settings.System.getInt(
                cr, Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            prefs.edit()
                .putInt(Prefs.KEY_BRIGHT_VALUE, current)
                .putInt(Prefs.KEY_BRIGHT_MODE, mode)
                .putBoolean(Prefs.KEY_BRIGHT_SAVED, true)
                .apply()
        }
        Settings.System.putInt(
            cr, Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        )
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, 0)
        return true to "Brilho do celular no mínimo (0) – imagem na TV mantida"
    }

    fun restore(context: Context): Pair<Boolean, String> {
        if (!canWrite(context)) {
            return false to "Permissão \"Modificar configurações do sistema\" não concedida no celular"
        }
        val cr = context.contentResolver
        val prefs = Prefs.of(context)
        val value = prefs.getInt(Prefs.KEY_BRIGHT_VALUE, 128).coerceIn(1, 255)
        val mode = prefs.getInt(Prefs.KEY_BRIGHT_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, value)
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, mode)
        prefs.edit().putBoolean(Prefs.KEY_BRIGHT_SAVED, false).apply()
        return true to "Brilho restaurado ($value)"
    }
}
