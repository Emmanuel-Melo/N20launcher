package com.tvbox.launcher

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.view.Display
import androidx.core.content.ContextCompat
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.InvocationTargetException

/**
 * Equivalente a "wm size 1080x1920 / wm density 213" e "wm size reset / wm density reset".
 *
 * O "wm size" é sempre informado na orientação natural do aparelho (retrato no Note 20):
 * 1080x1920 em retrato vira 1920x1080 quando a tela gira para a horizontal, que é o que a
 * [LandscapeLock] garante. Com 213 dpi a menor largura fica em ~811 dp, então os apps
 * carregam o layout de tablet/TV em vez do layout estreito de celular.
 *
 * Ordem de tentativa:
 *  1. Reflexão em IWindowManager (exige WRITE_SECURE_SETTINGS concedida via adb).
 *  2. Execução de "wm" pelo shell do app, com verificação do resultado.
 *  3. Gravação direta em Settings.Global/Secure (aplicada pelo sistema no próximo boot).
 *
 * Deve ser chamado fora da thread principal.
 */
object DisplayModeManager {

    const val TV_WIDTH = 1080
    const val TV_HEIGHT = 1920
    /** tvdpi (213), a densidade oficial do Android TV 720p/1080p. */
    const val TV_DENSITY = 213

    data class Result(val success: Boolean, val method: String, val message: String)

    private val INT: Class<*> = Int::class.javaPrimitiveType!!

    fun hasSecurePermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    fun isTvResolutionActive(context: Context): Boolean {
        val r = ScreenInfo.real(context)
        return maxOf(r.width, r.height) == TV_HEIGHT && minOf(r.width, r.height) == TV_WIDTH &&
            r.densityDpi == TV_DENSITY
    }

    fun applyTvMode(context: Context): Result {
        val result = change(context, enable = true)
        if (!result.success) return result
        Prefs.setTvModeActive(context, true)
        val nav = NavBarHider.apply(context)
        LandscapeLock.enable(context)
        val extras = buildList {
            if (!nav) add("barra de navegação não ocultada (falta WRITE_SECURE_SETTINGS)")
            if (!LandscapeLock.canDrawOverlays(context)) {
                add("trava de paisagem inativa (permita \"Sobrepor a outros apps\")")
            }
        }
        return if (extras.isEmpty()) result
        else result.copy(message = result.message + "\nAviso: " + extras.joinToString("; "))
    }

    fun restore(context: Context): Result {
        val result = change(context, enable = false)
        // Barra e rotação voltam ao normal mesmo se o "wm reset" falhar.
        NavBarHider.restore(context)
        LandscapeLock.disable(context)
        if (result.success) Prefs.setTvModeActive(context, false)
        return result
    }

    private fun change(context: Context, enable: Boolean): Result {
        val errors = mutableListOf<String>()
        val label = if (enable) "Modo TV ${TV_HEIGHT}x$TV_WIDTH @${TV_DENSITY}dpi ativado"
        else "Tela original restaurada"

        // 1) Reflexão IWindowManager
        if (hasSecurePermission(context)) {
            try {
                if (enable) reflectApply() else reflectClear()
                return Result(true, "IWindowManager", label)
            } catch (t: Throwable) {
                errors += "IWindowManager: ${rootMessage(t)}"
            }
        } else {
            errors += "WRITE_SECURE_SETTINGS não concedida"
        }

        // 2) Shell "wm"
        val commands = if (enable) {
            listOf("wm size ${TV_WIDTH}x$TV_HEIGHT", "wm density $TV_DENSITY")
        } else {
            listOf("wm size reset", "wm density reset")
        }
        val shell = runShell(commands)
        if (shell.first) {
            Thread.sleep(500)
            val applied = isTvResolutionActive(context)
            if (applied == enable) return Result(true, "shell", label)
            errors += "Shell executado, mas a tela não mudou"
        } else {
            errors += "Shell: ${shell.second}"
        }

        // 3) Settings (persistente, efetivo após reinicialização)
        if (hasSecurePermission(context)) {
            try {
                val cr = context.contentResolver
                Settings.Global.putString(
                    cr, "display_size_forced",
                    if (enable) "$TV_WIDTH,$TV_HEIGHT" else ""
                )
                Settings.Secure.putString(
                    cr, "display_density_forced",
                    if (enable) TV_DENSITY.toString() else ""
                )
                return Result(
                    true, "Settings",
                    "$label (gravado em Settings; reinicie o aparelho se não mudar na hora)"
                )
            } catch (t: Throwable) {
                errors += "Settings: ${rootMessage(t)}"
            }
        }

        return Result(false, "nenhum", errors.joinToString("\n"))
    }

    private fun windowManagerService(): Any {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            HiddenApiBypass.addHiddenApiExemptions("L")
        }
        val global = Class.forName("android.view.WindowManagerGlobal")
        return global.getMethod("getWindowManagerService").invoke(null)
            ?: throw IllegalStateException("IWindowManager indisponível")
    }

    private fun userId(): Int = Process.myUserHandle().hashCode()

    private fun reflectApply() {
        val wm = windowManagerService()
        val iface = Class.forName("android.view.IWindowManager")
        iface.getMethod("setForcedDisplaySize", INT, INT, INT)
            .invoke(wm, Display.DEFAULT_DISPLAY, TV_WIDTH, TV_HEIGHT)
        iface.getMethod("setForcedDisplayDensityForUser", INT, INT, INT)
            .invoke(wm, Display.DEFAULT_DISPLAY, TV_DENSITY, userId())
    }

    private fun reflectClear() {
        val wm = windowManagerService()
        val iface = Class.forName("android.view.IWindowManager")
        iface.getMethod("clearForcedDisplaySize", INT)
            .invoke(wm, Display.DEFAULT_DISPLAY)
        iface.getMethod("clearForcedDisplayDensityForUser", INT, INT)
            .invoke(wm, Display.DEFAULT_DISPLAY, userId())
    }

    private fun runShell(commands: List<String>): Pair<Boolean, String> {
        val out = StringBuilder()
        var ok = true
        for (cmd in commands) {
            try {
                val process = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
                val text = process.inputStream.bufferedReader().use { it.readText() }.trim()
                val code = process.waitFor()
                if (code != 0 || text.contains("exception", ignoreCase = true) ||
                    text.contains("error", ignoreCase = true)
                ) {
                    ok = false
                    out.append(cmd).append(" → [").append(code).append("] ").append(text).append('\n')
                }
            } catch (t: Throwable) {
                ok = false
                out.append(cmd).append(" → ").append(t.message).append('\n')
            }
        }
        return ok to out.toString().trim()
    }

    private fun rootMessage(t: Throwable): String {
        var cause: Throwable = t
        if (cause is InvocationTargetException && cause.targetException != null) {
            cause = cause.targetException
        }
        while (cause.cause != null && cause.cause !== cause) cause = cause.cause!!
        return "${cause.javaClass.simpleName}: ${cause.message ?: "sem detalhes"}"
    }
}
