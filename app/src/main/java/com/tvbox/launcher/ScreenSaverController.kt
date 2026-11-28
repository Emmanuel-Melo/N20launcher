package com.tvbox.launcher

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import kotlin.random.Random

/**
 * Protetor de tela anti-burn-in para AMOLED.
 *
 * - Após [IDLE_TIMEOUT_MS] sem interação (temporizador pausado em onPause), cobre a tela
 *   com preto puro e mostra um relógio cinza (#666666) que muda de posição a cada
 *   [MOVE_INTERVAL_MS], com animação de [MOVE_DURATION_MS].
 * - Reduz o brilho: sempre via brilho da janela e, se WRITE_SETTINGS estiver concedido,
 *   também via Settings.System (restaurado ao sair).
 * - Qualquer toque, tecla ou comando do controle remoto web chama [onUserActivity],
 *   que fecha o protetor e reinicia a contagem.
 */
class ScreenSaverController(
    private val activity: Activity,
    private val overlay: View,
    private val clockBox: View
) {

    companion object {
        const val IDLE_TIMEOUT_MS = 300_000L
        const val MOVE_INTERVAL_MS = 30_000L
        const val MOVE_DURATION_MS = 1_500L
        private const val FADE_IN_MS = 600L
        private const val SAFE_MARGIN_X = 0.08f
        private const val SAFE_MARGIN_Y = 0.10f
    }

    private val handler = Handler(Looper.getMainLooper())
    private val interpolator = AccelerateDecelerateInterpolator()

    var isActive = false
        private set

    private var resumed = false
    private var changedSystemBrightness = false

    private val idleRunnable = Runnable { show() }

    private val moveRunnable = object : Runnable {
        override fun run() {
            moveClock(animated = true)
            handler.postDelayed(this, MOVE_INTERVAL_MS)
        }
    }

    fun onResume() {
        resumed = true
        restartTimer()
    }

    fun onPause() {
        resumed = false
        handler.removeCallbacks(idleRunnable)
        if (isActive) hide()
    }

    /** Toque, tecla ou comando remoto: fecha o protetor (se ativo) e reinicia os 5 minutos. */
    fun onUserActivity() {
        if (isActive) hide()
        restartTimer()
    }

    fun release() {
        handler.removeCallbacksAndMessages(null)
        if (isActive) hide()
    }

    /** Ativa imediatamente (botão "Descanso" ou fim dos 5 minutos). */
    fun show() {
        if (isActive) return
        isActive = true
        handler.removeCallbacks(idleRunnable)

        overlay.animate().cancel()
        overlay.alpha = 0f
        overlay.visibility = View.VISIBLE
        overlay.animate().alpha(1f).setDuration(FADE_IN_MS).start()
        overlay.post { moveClock(animated = false) }

        dimScreen()
        handler.removeCallbacks(moveRunnable)
        handler.postDelayed(moveRunnable, MOVE_INTERVAL_MS)
    }

    private fun hide() {
        if (!isActive) return
        isActive = false
        handler.removeCallbacks(moveRunnable)
        clockBox.animate().cancel()
        overlay.animate().cancel()
        overlay.visibility = View.GONE
        restoreScreen()
    }

    private fun restartTimer() {
        handler.removeCallbacks(idleRunnable)
        if (resumed && !isActive) handler.postDelayed(idleRunnable, IDLE_TIMEOUT_MS)
    }

    private fun moveClock(animated: Boolean) {
        val w = overlay.width
        val h = overlay.height
        val cw = clockBox.width
        val ch = clockBox.height
        if (w == 0 || h == 0 || cw == 0 || ch == 0) {
            if (isActive) handler.postDelayed({ moveClock(animated) }, 50)
            return
        }
        val minX = w * SAFE_MARGIN_X
        val minY = h * SAFE_MARGIN_Y
        val maxX = (w - cw - minX).coerceAtLeast(minX)
        val maxY = (h - ch - minY).coerceAtLeast(minY)
        val x = minX + Random.nextFloat() * (maxX - minX)
        val y = minY + Random.nextFloat() * (maxY - minY)
        if (animated) {
            clockBox.animate().x(x).y(y)
                .setDuration(MOVE_DURATION_MS)
                .setInterpolator(interpolator)
                .start()
        } else {
            clockBox.x = x
            clockBox.y = y
        }
    }

    private fun dimScreen() {
        val lp = activity.window.attributes
        lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_OFF
        activity.window.attributes = lp

        // Não interfere se o brilho mínimo já foi ligado manualmente pelo painel web.
        val manualMinActive = Prefs.of(activity).getBoolean(Prefs.KEY_BRIGHT_SAVED, false)
        if (BrightnessController.canWrite(activity) && !manualMinActive) {
            changedSystemBrightness = try {
                BrightnessController.setMinimum(activity).first
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun restoreScreen() {
        val lp = activity.window.attributes
        lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        activity.window.attributes = lp

        if (changedSystemBrightness) {
            try {
                BrightnessController.restore(activity)
            } catch (_: Exception) {
            }
            changedSystemBrightness = false
        }
    }
}
