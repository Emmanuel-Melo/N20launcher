package com.tvbox.launcher

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.media.AudioManager
import android.os.Build
import org.json.JSONException
import org.json.JSONObject

/**
 * Interpreta os comandos JSON vindos do painel web.
 *
 * Coordenadas chegam normalizadas (0..1) em relação à imagem e são convertidas para os
 * pixels reais da tela na rotação atual.
 *
 * Formatos:
 *  {"t":"tap","x":0.5,"y":0.5}
 *  {"t":"longpress","x":..,"y":..,"d":700}
 *  {"t":"swipe","x1":..,"y1":..,"x2":..,"y2":..,"d":300}
 *  {"t":"key","k":"back|home|recents|notifications|quick|power|keyboard"}
 *  {"t":"text","v":"abc"} {"t":"backspace"} {"t":"clear"} {"t":"enter"}
 *  {"t":"vol","a":"up|down|mute"}
 *  {"t":"bright","a":"min|restore"}
 *  {"t":"lock"}
 *  {"t":"display","a":"tv|restore"}
 *  {"t":"cfg","q":60,"fps":15,"size":1280}
 *  {"t":"status"}
 */
class CommandHandler(
    private val context: Context,
    private val capturer: () -> ScreenCapturer?
) {

    fun handle(raw: String): JSONObject? {
        val o = try {
            JSONObject(raw)
        } catch (e: JSONException) {
            return status(false, "Comando inválido")
        }
        return try {
            dispatch(o)
        } catch (t: Throwable) {
            status(false, "Erro: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun dispatch(o: JSONObject): JSONObject? = when (o.optString("t")) {
        "status" -> info()
        "tap" -> withAccessibility { svc ->
            val (x, y) = map(o.optDouble("x"), o.optDouble("y"))
            svc.tap(x, y)
            null
        }
        "longpress" -> withAccessibility { svc ->
            val (x, y) = map(o.optDouble("x"), o.optDouble("y"))
            svc.longPress(x, y, o.optLong("d", 700L))
            null
        }
        "swipe" -> withAccessibility { svc ->
            val (x1, y1) = map(o.optDouble("x1"), o.optDouble("y1"))
            val (x2, y2) = map(o.optDouble("x2"), o.optDouble("y2"))
            svc.swipe(x1, y1, x2, y2, o.optLong("d", 300L))
            null
        }
        "key" -> key(o.optString("k"))
        "text" -> withAccessibility { svc -> status(svc.typeText(o.optString("v"))) }
        "backspace" -> withAccessibility { svc -> status(svc.backspace()) }
        "clear" -> withAccessibility { svc -> status(svc.clearText()) }
        "enter" -> withAccessibility { svc -> status(svc.pressEnter()) }
        "vol" -> volume(o.optString("a"))
        "bright" -> brightness(o.optString("a"))
        "lock" -> withAccessibility { svc ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                svc.global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                status(true, "Tela bloqueada")
            } else {
                status(false, "Bloqueio remoto requer Android 9+")
            }
        }
        "display" -> display(o.optString("a"))
        "cfg" -> cfg(o)
        else -> status(false, "Comando desconhecido")
    }

    private inline fun withAccessibility(
        block: (RemoteControlAccessibilityService) -> JSONObject?
    ): JSONObject? {
        val svc = RemoteControlAccessibilityService.instance
            ?: return status(false, "Serviço de Acessibilidade desativado no celular")
        return block(svc)
    }

    private fun map(nx: Double, ny: Double): Pair<Float, Float> {
        val real = ScreenInfo.real(context)
        val sx = if (nx.isNaN()) 0.5 else nx.coerceIn(0.0, 1.0)
        val sy = if (ny.isNaN()) 0.5 else ny.coerceIn(0.0, 1.0)
        return (sx * (real.width - 1)).toFloat() to (sy * (real.height - 1)).toFloat()
    }

    private fun key(k: String): JSONObject? {
        if (k == "keyboard") return withAccessibility { svc -> status(svc.showKeyboard()) }
        val action = when (k) {
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            "quick" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            "power" -> AccessibilityService.GLOBAL_ACTION_POWER_DIALOG
            else -> return status(false, "Tecla desconhecida: $k")
        }
        return withAccessibility { svc ->
            svc.global(action)
            null
        }
    }

    private fun volume(a: String): JSONObject {
        val am = context.getSystemService(AudioManager::class.java)
        val direction = when (a) {
            "up" -> AudioManager.ADJUST_RAISE
            "down" -> AudioManager.ADJUST_LOWER
            "mute" -> AudioManager.ADJUST_TOGGLE_MUTE
            else -> return status(false, "Ação de volume inválida")
        }
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
        val muted = am.isStreamMute(AudioManager.STREAM_MUSIC)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        return status(true, if (muted) "Volume: mudo" else "Volume: $cur/$maxVol")
    }

    private fun brightness(a: String): JSONObject = when (a) {
        "min" -> status(BrightnessController.setMinimum(context))
        "restore" -> status(BrightnessController.restore(context))
        else -> status(false, "Ação de brilho inválida")
    }

    private fun display(a: String): JSONObject {
        val result = when (a) {
            "tv" -> DisplayModeManager.applyTvMode(context)
            "restore" -> DisplayModeManager.restore(context)
            else -> return status(false, "Ação de tela inválida")
        }
        capturer()?.requestReconfigure()
        return status(result.success, result.message)
    }

    private fun cfg(o: JSONObject): JSONObject {
        val c = capturer() ?: return status(false, "Captura inativa")
        if (o.has("q")) c.jpegQuality = o.optInt("q", 60).coerceIn(10, 95)
        if (o.has("fps")) c.maxFps = o.optInt("fps", 15).coerceIn(1, 30)
        if (o.has("size")) {
            c.maxLongSide = o.optInt("size", 1280).coerceIn(320, 2400)
            c.requestReconfigure()
        }
        return status(true, "Qualidade ${c.jpegQuality}% • ${c.maxFps} fps • até ${c.maxLongSide}px")
    }

    fun info(): JSONObject {
        val real = ScreenInfo.real(context)
        val c = capturer()
        return JSONObject()
            .put("type", "info")
            .put("w", real.width)
            .put("h", real.height)
            .put("dpi", real.densityDpi)
            .put("acc", RemoteControlAccessibilityService.instance != null)
            .put("bright", BrightnessController.canWrite(context))
            .put("tv", DisplayModeManager.isTvResolutionActive(context))
            .put("capW", c?.captureWidth ?: 0)
            .put("capH", c?.captureHeight ?: 0)
            .put("q", c?.jpegQuality ?: 0)
            .put("fps", c?.maxFps ?: 0)
    }

    private fun status(result: Pair<Boolean, String>): JSONObject = status(result.first, result.second)

    private fun status(ok: Boolean, msg: String): JSONObject =
        JSONObject().put("type", "status").put("ok", ok).put("msg", msg)
}
