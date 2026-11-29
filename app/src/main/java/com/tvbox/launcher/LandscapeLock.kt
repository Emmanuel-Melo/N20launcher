package com.tvbox.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/**
 * Trava de paisagem global: uma View invisível de 0x0 px anexada ao WindowManager como
 * TYPE_APPLICATION_OVERLAY com screenOrientation = LANDSCAPE. Enquanto ela existir, o
 * sistema mantém a tela na horizontal mesmo quando o app em primeiro plano pede retrato.
 *
 * Requer a permissão "Sobrepor a outros apps" (SYSTEM_ALERT_WINDOW), concedida pelo botão
 * da Top Shelf ou por: adb shell appops set com.tvbox.launcher SYSTEM_ALERT_WINDOW allow
 *
 * Também grava accelerometer_rotation=0 / user_rotation=1 (requer WRITE_SETTINGS), para que
 * a rotação do sistema já fique na horizontal quando a trava não puder ser aplicada.
 */
object LandscapeLock {

    private const val TAG = "LandscapeLock"
    private const val KEY_SAVED = "rotation_saved"
    private const val KEY_ACCEL = "rotation_accel"
    private const val KEY_USER = "rotation_user"

    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var view: View? = null

    val isAttached: Boolean get() = view != null

    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun permissionIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Anexa a trava (pode ser chamado de qualquer thread; idempotente). */
    fun enable(context: Context) {
        val app = context.applicationContext
        main.post { attach(app) }
        setSystemRotation(app, landscape = true)
    }

    /** Remove a trava e devolve a rotação do sistema como estava. */
    fun disable(context: Context) {
        val app = context.applicationContext
        main.post { detach(app) }
        setSystemRotation(app, landscape = false)
    }

    /** Reanexa a trava se o Modo TV estiver ativo (processo recriado, serviço reconectado…). */
    fun ensure(context: Context) {
        if (Prefs.isTvModeActive(context)) {
            val app = context.applicationContext
            main.post { attach(app) }
        }
    }

    private fun attach(context: Context) {
        if (view != null) return
        if (!canDrawOverlays(context)) {
            Log.w(TAG, "Sem permissão SYSTEM_ALERT_WINDOW; trava de paisagem não aplicada")
            return
        }
        val params = WindowManager.LayoutParams(
            0, 0,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            screenOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            title = "TvBoxLandscapeLock"
        }
        val v = View(context)
        try {
            context.getSystemService(WindowManager::class.java).addView(v, params)
            view = v
            Log.i(TAG, "Trava de paisagem ativa")
        } catch (t: Throwable) {
            Log.e(TAG, "Falha ao anexar a trava de paisagem", t)
        }
    }

    private fun detach(context: Context) {
        val v = view ?: return
        try {
            context.getSystemService(WindowManager::class.java).removeView(v)
        } catch (_: Throwable) {
        }
        view = null
    }

    private fun setSystemRotation(context: Context, landscape: Boolean) {
        if (!Settings.System.canWrite(context)) return
        val cr = context.contentResolver
        val prefs = Prefs.of(context)
        try {
            if (landscape) {
                if (!prefs.getBoolean(KEY_SAVED, false)) {
                    prefs.edit()
                        .putInt(KEY_ACCEL, Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 1))
                        .putInt(KEY_USER, Settings.System.getInt(cr, Settings.System.USER_ROTATION, 0))
                        .putBoolean(KEY_SAVED, true)
                        .apply()
                }
                Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0)
                Settings.System.putInt(cr, Settings.System.USER_ROTATION, 1) // Surface.ROTATION_90
            } else if (prefs.getBoolean(KEY_SAVED, false)) {
                Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, prefs.getInt(KEY_ACCEL, 1))
                Settings.System.putInt(cr, Settings.System.USER_ROTATION, prefs.getInt(KEY_USER, 0))
                prefs.edit().putBoolean(KEY_SAVED, false).apply()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Não foi possível ajustar a rotação do sistema", t)
        }
    }
}
