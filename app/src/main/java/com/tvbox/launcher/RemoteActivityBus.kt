package com.tvbox.launcher

import android.os.Handler
import android.os.Looper
import org.json.JSONObject

/**
 * Avisa a tela inicial quando o controle remoto web envia um comando, para reiniciar o
 * temporizador do protetor de tela (e fechá-lo, se estiver ativo).
 * O keep-alive periódico do painel ({"t":"status"}) e o "ping" não contam como atividade.
 */
object RemoteActivityBus {

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var listener: (() -> Unit)? = null

    fun setListener(callback: (() -> Unit)?) {
        listener = callback
    }

    fun onRemoteCommand(raw: String) {
        if (isKeepAlive(raw)) return
        mainHandler.post { listener?.invoke() }
    }

    private fun isKeepAlive(raw: String): Boolean {
        if (raw == "ping") return true
        return try {
            JSONObject(raw).optString("t") == "status"
        } catch (_: Exception) {
            false
        }
    }
}
