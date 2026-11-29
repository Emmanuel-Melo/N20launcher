package com.tvbox.launcher

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Executa no aparelho os comandos recebidos pelo WebSocket: gestos reais (dispatchGesture),
 * ações globais (performGlobalAction) e digitação no campo focado.
 */
class RemoteControlAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: RemoteControlAccessibilityService? = null
            private set

        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val me = ComponentName(context, RemoteControlAccessibilityService::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        // O serviço de acessibilidade mantém o processo vivo: reanexa a trava de paisagem.
        LandscapeLock.ensure(this)
        NavBarHider.reapplyIfTvMode(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // A cada app/janela aberto, reaplica a ocultação da barra e a trava de paisagem
        // enquanto o Modo TV estiver ativo.
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            NavBarHider.reapplyIfTvMode(this)
            LandscapeLock.ensure(this)
        }
    }

    override fun onInterrupt() {
        // Sem feedback contínuo para interromper.
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------- Gestos

    fun tap(x: Float, y: Float) {
        val path = Path().apply { moveTo(x.coerceAtLeast(0f), y.coerceAtLeast(0f)) }
        dispatch(path, 60L)
    }

    fun longPress(x: Float, y: Float, durationMs: Long) {
        val path = Path().apply { moveTo(x.coerceAtLeast(0f), y.coerceAtLeast(0f)) }
        dispatch(path, durationMs.coerceIn(500L, 3000L))
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) {
        val path = Path().apply {
            moveTo(x1.coerceAtLeast(0f), y1.coerceAtLeast(0f))
            lineTo(x2.coerceAtLeast(0f), y2.coerceAtLeast(0f))
        }
        dispatch(path, durationMs.coerceIn(50L, 3000L))
    }

    private fun dispatch(path: Path, durationMs: Long) {
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()
        mainHandler.post { dispatchGesture(gesture, null, null) }
    }

    fun global(action: Int) {
        mainHandler.post { performGlobalAction(action) }
    }

    // ---------------------------------------------------------------- Teclado / texto

    private fun focusedInput(): AccessibilityNodeInfo? {
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && focused.isEditable) return focused
        val root = rootInActiveWindow ?: return null
        return findFocusedEditable(root, 0)
    }

    private fun findFocusedEditable(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth > 40) return null
        if (node.isEditable && node.isFocused) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findFocusedEditable(child, depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun currentText(node: AccessibilityNodeInfo): String =
        if (node.isShowingHintText) "" else node.text?.toString().orEmpty()

    private fun setText(node: AccessibilityNodeInfo, value: String): Boolean {
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        val selection = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, value.length)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, value.length)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selection)
        return ok
    }

    fun showKeyboard(): Pair<Boolean, String> {
        softKeyboardController.setShowMode(AccessibilityService.SHOW_MODE_AUTO)
        val node = focusedInput()
            ?: return false to "Nenhum campo de texto focado. Toque em um campo na tela primeiro."
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        return true to "Teclado aberto no campo focado – digite no painel abaixo"
    }

    fun typeText(text: String): Pair<Boolean, String> {
        if (text.isEmpty()) return false to "Texto vazio"
        val node = focusedInput()
            ?: return false to "Nenhum campo de texto focado. Toque em um campo na tela primeiro."
        val ok = setText(node, currentText(node) + text)
        return ok to (if (ok) "Texto enviado" else "O campo recusou o texto")
    }

    fun backspace(): Pair<Boolean, String> {
        val node = focusedInput() ?: return false to "Nenhum campo de texto focado"
        val current = currentText(node)
        if (current.isEmpty()) return true to "Campo vazio"
        val ok = setText(node, current.dropLast(1))
        return ok to (if (ok) "Apagado" else "Falha ao apagar")
    }

    fun clearText(): Pair<Boolean, String> {
        val node = focusedInput() ?: return false to "Nenhum campo de texto focado"
        val ok = setText(node, "")
        return ok to (if (ok) "Campo limpo" else "Falha ao limpar")
    }

    fun pressEnter(): Pair<Boolean, String> {
        val node = focusedInput() ?: return false to "Nenhum campo de texto focado"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val ok = node.performAction(
                AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id
            )
            return ok to (if (ok) "Enter enviado" else "O campo não aceitou Enter")
        }
        return false to "Enter remoto requer Android 11+"
    }
}
