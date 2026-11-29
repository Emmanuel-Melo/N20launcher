package com.tvbox.launcher

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log

/**
 * Oculta a barra de navegação inferior dentro de qualquer app enquanto o Modo TV está ativo.
 * Requer WRITE_SECURE_SETTINGS (adb shell pm grant com.tvbox.launcher android.permission.WRITE_SECURE_SETTINGS).
 *
 * - Android 10 ou anterior: Settings.Global "policy_control" = "immersive.navigation=*".
 * - Android 11+ (inclui o Note 20 com Android 13): o "policy_control" foi removido do sistema
 *   e é ignorado. O equivalente que funciona na One UI é a navegação por gestos da Samsung
 *   sem a "dica de gesto": Settings.Global navigation_bar_gesture_while_hidden=1 e
 *   navigation_bar_gesture_hint=0. A barra some em todos os apps e o deslize de baixo para
 *   cima continua funcionando como Home/Voltar.
 *
 * Os valores anteriores são guardados e voltam em [restore].
 */
object NavBarHider {

    private const val TAG = "NavBarHider"

    private const val POLICY_CONTROL = "policy_control"
    private const val POLICY_IMMERSIVE_NAV = "immersive.navigation=*"

    private const val SAMSUNG_GESTURES = "navigation_bar_gesture_while_hidden"
    private const val SAMSUNG_HINT = "navigation_bar_gesture_hint"

    private const val KEY_SAVED = "navbar_saved"
    private const val KEY_GESTURES = "navbar_gestures"
    private const val KEY_HINT = "navbar_hint"

    private const val REAPPLY_INTERVAL_MS = 1000L

    @Volatile
    private var lastReapply = 0L

    fun apply(context: Context): Boolean {
        if (!DisplayModeManager.hasSecurePermission(context)) return false
        val cr = context.contentResolver
        val prefs = Prefs.of(context)
        return try {
            // Mantido como pedido; só tem efeito até o Android 10.
            Settings.Global.putString(cr, POLICY_CONTROL, POLICY_IMMERSIVE_NAV)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                if (!prefs.getBoolean(KEY_SAVED, false)) {
                    prefs.edit()
                        .putString(KEY_GESTURES, Settings.Global.getString(cr, SAMSUNG_GESTURES))
                        .putString(KEY_HINT, Settings.Global.getString(cr, SAMSUNG_HINT))
                        .putBoolean(KEY_SAVED, true)
                        .apply()
                }
                putIfDifferent(context, SAMSUNG_GESTURES, "1")
                putIfDifferent(context, SAMSUNG_HINT, "0")
            }
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Falha ao ocultar a barra de navegação", t)
            false
        }
    }

    /** Chamado pelo AccessibilityService a cada troca de janela, com limite de 1x por segundo. */
    fun reapplyIfTvMode(context: Context) {
        if (!Prefs.isTvModeActive(context)) return
        val now = System.currentTimeMillis()
        if (now - lastReapply < REAPPLY_INTERVAL_MS) return
        lastReapply = now
        apply(context)
    }

    fun restore(context: Context) {
        if (!DisplayModeManager.hasSecurePermission(context)) return
        val cr = context.contentResolver
        val prefs = Prefs.of(context)
        try {
            Settings.Global.putString(cr, POLICY_CONTROL, null)
            if (prefs.getBoolean(KEY_SAVED, false)) {
                Settings.Global.putString(cr, SAMSUNG_GESTURES, prefs.getString(KEY_GESTURES, null))
                Settings.Global.putString(cr, SAMSUNG_HINT, prefs.getString(KEY_HINT, null))
                prefs.edit().putBoolean(KEY_SAVED, false).apply()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Falha ao restaurar a barra de navegação", t)
        }
    }

    private fun putIfDifferent(context: Context, key: String, value: String) {
        val cr = context.contentResolver
        if (Settings.Global.getString(cr, key) != value) {
            Settings.Global.putString(cr, key, value)
        }
    }
}
