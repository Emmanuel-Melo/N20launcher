package com.tvbox.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Observa ACTION_HDMI_AUDIO_PLUG. Se o Modo TV estiver ativo e o cabo for desconectado
 * (transição conectado → desconectado durante a execução), restaura a resolução original.
 */
object HdmiMonitor {

    private const val TAG = "HdmiMonitor"

    @Volatile
    var hdmiConnected: Boolean? = null
        private set

    private var registered = false

    @Synchronized
    fun register(context: Context) {
        if (registered) return
        registered = true
        val app = context.applicationContext
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != AudioManager.ACTION_HDMI_AUDIO_PLUG) return
                val state = intent.getIntExtra(AudioManager.EXTRA_AUDIO_PLUG_STATE, -1)
                val previous = hdmiConnected
                hdmiConnected = state == 1
                if (isInitialStickyBroadcast) return
                if (previous == true && state == 0 &&
                    Prefs.isAutoRestore(app) && Prefs.isTvModeActive(app)
                ) {
                    Thread {
                        val result = DisplayModeManager.restore(app)
                        Log.i(TAG, "HDMI desconectado → restauração: ${result.message}")
                    }.start()
                }
            }
        }
        ContextCompat.registerReceiver(
            app,
            receiver,
            IntentFilter(AudioManager.ACTION_HDMI_AUDIO_PLUG),
            ContextCompat.RECEIVER_EXPORTED
        )
    }
}
